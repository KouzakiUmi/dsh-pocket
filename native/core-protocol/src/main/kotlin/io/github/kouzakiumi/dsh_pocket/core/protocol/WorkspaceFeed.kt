package io.github.kouzakiumi.dsh_pocket.core.protocol

import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.putJsonObject

/** Materialized state of one `workspace/follow` update. */
data class WorkspaceSnapshot(
    val workspaces: List<Workspace>,
    val pinnedIds: List<String>,
    val archivedIds: Set<String>,
    /** Optional, inert until the drawer starts watching. Retired with this login's access baseline. */
    val autoResume: SessionAutoResume? = null,
    val environments: Map<String, WorkspaceEnvironment> = emptyMap(),
)

/**
 * Follows `workspace/follow` through dedicated physical links on [carrier].
 *
 * The flow is cold: each physical generation opens one link, starts it, and
 * opens one workspace stream with the exact empty arguments envelope. The
 * drawer may attach a separate [SessionAutoResume] read stream. This flow never
 * opens `$events` or `session/follow`, performs no writes, and therefore has no
 * write retry or replay path. As in Dart, a stream end, physical link loss, or
 * transport failure resubscribes after a short delay; the next baseline is the
 * authoritative fresh generation. Host business errors, unauthorized or
 * forbidden HTTP refusal, carrier refusal, and closure still propagate to the
 * collector; other connection and protocol transport failures are retried.
 * Cancelling collection cancels the current logical stream, closes its link,
 * and stops any pending resubscription. [onReset] retires actions owned by a
 * previous baseline on link loss or access replacement, even for identical IDs.
 *
 * Reduction mirrors Dart's workspace controller: `baseline` and access-change
 * `replace` frames swap the whole state, `upsert` rows enter at the front until
 * an `order` frame arrives, `pinned`/`archived` replace their complete sets,
 * and a removed workspace cannot be resurrected by a later upsert on the same
 * collection. Workspace membership remains the Host's `sessionIds` list. In
 * particular, a live session created with a bare `cwd` inside a workspace folder
 * is not grouped locally; Dart only attaches it when `session/create` carries
 * the workspace id (falling back to `cwd` after `workspace/not-found`).
 */
fun workspaceFeed(carrier: DshCarrier, onReset: () -> Unit = {}): Flow<WorkspaceSnapshot> =
    workspaceFeedWithResubscribeDelay(carrier, DEFAULT_RESUBSCRIBE_DELAY_MS, onReset)

internal fun workspaceFeedWithResubscribeDelay(
    carrier: DshCarrier,
    resubscribeDelayMillis: Long,
    onReset: () -> Unit = {},
): Flow<WorkspaceSnapshot> {
    require(resubscribeDelayMillis > 0) { "resubscribeDelayMillis must be positive" }
    return flow {
        val reducer = WorkspaceFeedReducer(onReset)
        while (true) {
            try {
                followWorkspaceLink(carrier, reducer) { emit(it) }
            } catch (failure: DshException) {
                if (failure.isFatalWorkspaceFeedFailure()) throw failure
            }
            delay(resubscribeDelayMillis)
        }
    }
}

private suspend fun followWorkspaceLink(
    carrier: DshCarrier,
    reducer: WorkspaceFeedReducer,
    emit: suspend (WorkspaceSnapshot) -> Unit,
) {
    val frames = Channel<Pair<JsonElement?, SessionAutoResume?>>(Channel.UNLIMITED)
    val link = carrier.openLink()
    val streamId = newRpcId()
    val recovery = AtomicReference<SessionAutoResume?>()
    fun finish(failure: Throwable? = null) {
        recovery.getAndSet(null)?.retire()
        frames.close(failure)
    }
    try {
        link.start(
            onFrame = { frame ->
                if (frame.stringValue("streamId") == streamId) {
                    when (frame.stringValue("type")) {
                        "item" -> {
                            val value = frame["value"]
                            val kind = (value as? JsonObject)?.stringValue("type")
                            if (kind == "baseline" || kind == "replace") {
                                // Revoke any queued decision immediately, before the UI processes the new baseline.
                                recovery.getAndSet(SessionAutoResume(carrier, link))?.retire()
                            }
                            frames.trySend(value to recovery.get())
                        }
                        "end" -> finish()
                        "error" -> finish(workspaceStreamError(frame["error"]))
                    }
                } else recovery.get()?.receive(frame)
            },
            onLost = { failure, _ -> finish(failure) },
        )
        link.open(
            streamId,
            ENDPOINT_WORKSPACE_FOLLOW,
            buildJsonObject {
                putJsonObject("args") {}
            },
        )

        for ((value, owner) in frames) {
            reducer.apply(value)?.let { emit(it.copy(autoResume = owner)) }
        }
    } finally {
        finish()
        reducer.reset()
        runCatching { link.cancel(streamId) }
        withContext(NonCancellable) {
            runCatching { link.close(1000, "workspace feed closed") }
        }
    }
}

private val TRANSIENT_STARTUP_REMOTE_CODES = setOf(
    "gateway/not-ready", "gateway/service-unavailable", "gateway/unavailable", "unavailable", "not-ready",
)

private fun DshException.isFatalWorkspaceFeedFailure(): Boolean = when {
    this is DshRemoteException -> code !in TRANSIENT_STARTUP_REMOTE_CODES
    this is DshCarrierRefusedException -> true
    this is DshClosedException -> true
    this is DshHttpException -> requiresSignIn
    else -> false
}

private const val ENDPOINT_WORKSPACE_FOLLOW = "workspace/follow"
private const val DEFAULT_RESUBSCRIBE_DELAY_MS = 500L

private class WorkspaceFeedReducer(private val onReset: () -> Unit) {
    private var ready = false
    private val rows = LinkedHashMap<String, Workspace>()
    private val environments = mutableMapOf<String, WorkspaceEnvironment>()
    private var order = emptyList<String>()
    private val removed = HashSet<String>()
    private var pinnedIds = emptyList<String>()
    private var archivedIds = emptySet<String>()

    fun reset() {
        if (!ready) return
        ready = false
        onReset()
    }

    fun apply(value: JsonElement?): WorkspaceSnapshot? {
        val frame = value as? JsonObject ?: return null
        val type = frame.stringValue("type")
        if (!ready && type != "baseline" && type != "replace") return null
        when (type) {
            "baseline", "replace" -> {
                reset()
                val full = frame.objectValue("value") ?: invalidBaseline()
                val items = full.arrayValue("items")?.map { Workspace.fromJson(it) } ?: invalidBaseline()
                if (items.any { it.workspaceId.isBlank() }) invalidBaseline()
                rows.clear()
                environments.clear()
                val seen = hashSetOf<String>()
                for (row in full.arrayValue("environments").orEmpty()) {
                    val id = (row as? JsonObject)?.environmentId() ?: continue
                    val parsed = WorkspaceEnvironment.fromJson(row)
                    if (seen.add(id) && parsed != null) environments[id] = parsed else environments.remove(id)
                }
                for (workspace in items) rows[workspace.workspaceId] = workspace
                removed.removeAll(rows.keys)
                order = rows.keys.toList()
                pinnedIds = full.baselineIds("pinnedSessionIds")
                archivedIds = full.baselineIds("archivedSessionIds").toSet()
                ready = true
            }
            "environment" -> {
                val row = frame.objectValue("environment") ?: return null
                val id = row.environmentId() ?: return null
                val parsed = WorkspaceEnvironment.fromJson(row)
                if (parsed != null) environments[id] = parsed else environments.remove(id)
            }
            "environmentRemoved" -> environments.remove(frame.environmentId() ?: return null)
            "upsert" -> {
                val workspace = Workspace.fromJson(frame["workspace"])
                if (workspace.workspaceId.isBlank() || workspace.workspaceId in removed) return null
                rows[workspace.workspaceId] = workspace
                if (!order.contains(workspace.workspaceId)) {
                    order = listOf(workspace.workspaceId) + order
                }
            }
            "remove" -> {
                val workspaceId = frame.stringValue("workspaceId").orEmpty()
                removed.add(workspaceId)
                rows.remove(workspaceId)
                order = order.filterNot { it == workspaceId }
            }
            "order" -> order = frame.ids("workspaceIds") ?: return null
            "archived" -> archivedIds = frame.ids("archivedSessionIds")?.toSet() ?: return null
            "pinned" -> pinnedIds = frame.ids("pinnedSessionIds") ?: return null
            else -> return null
        }
        return snapshot()
    }

    private fun snapshot(): WorkspaceSnapshot {
        val workspaces = buildList {
            for (workspaceId in order) rows[workspaceId]?.let { add(it) }
            for (workspace in rows.values) {
                if (!order.contains(workspace.workspaceId)) add(workspace)
            }
        }
        return WorkspaceSnapshot(workspaces, pinnedIds.toList(), archivedIds.toSet(), environments = environments.toMap())
    }
}

internal fun workspaceStreamError(json: JsonElement?): DshRemoteException {
    val map = json as? JsonObject ?: JsonObject(emptyMap())
    return DshRemoteException(
        code = map.stringValue("code") ?: "unknown",
        message = map.stringValue("message") ?: "Host returned an error without a message",
        details = map.objectValue("details"),
    )
}

// Retrying the same incompatible registry forever would leave management disabled with no explanation.
private fun invalidBaseline(): Nothing =
    throw DshCarrierRefusedException("workspace/invalid-baseline", "invalid workspace baseline")

private fun JsonObject.baselineIds(key: String): List<String> =
    if (key in this) ids(key) ?: invalidBaseline() else emptyList()

private fun JsonObject.ids(key: String): List<String>? {
    val values = arrayValue(key) ?: return null
    return values.map {
        (it as? JsonPrimitive)?.takeIf { id -> id.isString && id.content.isNotBlank() }?.content ?: return null
    }.distinct()
}

private fun JsonObject.objectValue(key: String): JsonObject? = this[key] as? JsonObject

private fun JsonObject.arrayValue(key: String): JsonArray? = this[key] as? JsonArray

private fun JsonObject.stringValue(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

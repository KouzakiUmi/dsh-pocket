package io.github.kouzakiumi.dsh_pocket.core.protocol

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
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
)

/**
 * Opens one dedicated `workspace/follow` stream for [carrier].
 *
 * The flow is cold: collection opens one physical link, starts it, and opens a
 * single logical stream with the exact empty arguments envelope. It never opens
 * `$events` or `session/follow`, performs no writes, and therefore has no write
 * retry or replay path. A stream `end`, stream error, or physical link loss
 * terminates this collection; generation/reconnect policy and user-facing retry
 * belong to the caller. Cancelling collection cancels the logical stream and
 * closes the dedicated link.
 *
 * Reduction mirrors Dart's workspace controller: `baseline` and access-change
 * `replace` frames swap the whole state, `upsert` rows enter at the front until
 * an `order` frame arrives, `pinned`/`archived` replace their complete sets,
 * and a removed workspace cannot be resurrected by a later upsert on the same
 * collection. Workspace membership remains the Host's `sessionIds` list. In
 * particular, a session created with a bare `cwd` inside a workspace folder is
 * not grouped locally; Dart only attaches it when `session/create` carries the
 * workspace id (falling back to `cwd` after `workspace/not-found`).
 */
fun workspaceFeed(carrier: DshCarrier): Flow<WorkspaceSnapshot> = flow {
    val frames = Channel<JsonElement?>(Channel.UNLIMITED)
    val link = carrier.openLink()
    val streamId = newRpcId()
    try {
        link.start(
            onFrame = { frame ->
                if (frame.stringValue("streamId") == streamId) {
                    when (frame.stringValue("type")) {
                        "item" -> frames.trySend(frame["value"])
                        "end" -> frames.close()
                        "error" -> frames.close(remoteError(frame["error"]))
                    }
                }
            },
            onLost = { failure, _ -> frames.close(failure) },
        )
        link.open(
            streamId,
            ENDPOINT_WORKSPACE_FOLLOW,
            buildJsonObject {
                putJsonObject("args") {}
            },
        )

        val reducer = WorkspaceFeedReducer()
        for (value in frames) {
            reducer.apply(value)?.let { emit(it) }
        }
    } finally {
        frames.close()
        runCatching { link.cancel(streamId) }
        withContext(NonCancellable) {
            runCatching { link.close(1000, "workspace feed closed") }
        }
    }
}

private const val ENDPOINT_WORKSPACE_FOLLOW = "workspace/follow"

private class WorkspaceFeedReducer {
    private val rows = LinkedHashMap<String, Workspace>()
    private var order = emptyList<String>()
    private val removed = HashSet<String>()
    private var pinnedIds = emptyList<String>()
    private var archivedIds = emptySet<String>()

    fun apply(value: JsonElement?): WorkspaceSnapshot? {
        val frame = value as? JsonObject ?: return null
        when (frame.stringValue("type")) {
            "baseline", "replace" -> {
                val full = frame.objectValue("value") ?: JsonObject(emptyMap())
                val items = (full.arrayValue("items") ?: JsonArray(emptyList())).map { Workspace.fromJson(it) }
                rows.clear()
                for (workspace in items) rows[workspace.workspaceId] = workspace
                order = items.map { it.workspaceId }
                pinnedIds = stringListOrEmpty(full["pinnedSessionIds"])
                archivedIds = stringListOrEmpty(full["archivedSessionIds"]).toSet()
            }
            "upsert" -> {
                val workspace = Workspace.fromJson(frame["workspace"])
                if (workspace.workspaceId.isNotEmpty() && workspace.workspaceId !in removed) {
                    rows[workspace.workspaceId] = workspace
                    if (!order.contains(workspace.workspaceId)) {
                        order = listOf(workspace.workspaceId) + order
                    }
                }
            }
            "remove" -> {
                val workspaceId = frame.stringValue("workspaceId").orEmpty()
                removed.add(workspaceId)
                rows.remove(workspaceId)
                order = order.filterNot { it == workspaceId }
            }
            "order" -> order = stringListOrEmpty(frame["workspaceIds"])
            "archived" -> archivedIds = stringListOrEmpty(frame["archivedSessionIds"]).toSet()
            "pinned" -> pinnedIds = stringListOrEmpty(frame["pinnedSessionIds"])
            else -> return null
        }
        return snapshot()
    }

    private fun snapshot(): WorkspaceSnapshot {
        val workspaces = buildList {
            for (workspaceId in order) rows[workspaceId]?.let(::add)
            for (workspace in rows.values) {
                if (!order.contains(workspace.workspaceId)) add(workspace)
            }
        }
        return WorkspaceSnapshot(workspaces, pinnedIds.toList(), archivedIds.toSet())
    }
}

private fun remoteError(json: JsonElement?): DshRemoteException {
    val map = json as? JsonObject ?: JsonObject(emptyMap())
    return DshRemoteException(
        code = map.stringValue("code") ?: "unknown",
        message = map.stringValue("message") ?: "Host returned an error without a message",
        details = map.objectValue("details"),
    )
}

private fun stringListOrEmpty(json: JsonElement?): List<String> =
    (json as? JsonArray)?.mapNotNull { element ->
        (element as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
    } ?: emptyList()

private fun JsonObject.objectValue(key: String): JsonObject? = this[key] as? JsonObject

private fun JsonObject.arrayValue(key: String): JsonArray? = this[key] as? JsonArray

private fun JsonObject.stringValue(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

package io.github.kouzakiumi.dsh_pocket.core.protocol

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.*

private const val WATCH = "sessionAutoResume/watch"
private const val DECIDE = "sessionAutoResume/decide"

class SessionAutoResumeItem internal constructor(
    val sessionId: String,
    val status: String,
    val title: String?,
    val error: String?,
    val errorCode: String?,
)

class SessionAutoResumeEarlierRun internal constructor(
    val runId: String,
    val startedAt: Long,
    val items: List<SessionAutoResumeItem>,
)

/** Only a decision made from the last whole view on this login may be submitted. */
class SessionAutoResumeDecision internal constructor(
    internal val view: SessionAutoResumeView,
    internal val args: JsonObject,
)

class SessionAutoResumeView internal constructor(
    val previousRun: String,
    val selectionLimit: Int,
    val items: List<SessionAutoResumeItem>,
    val earlierRuns: List<SessionAutoResumeEarlierRun>,
) {
    val waiting = items.filter { it.status == "awaiting-decision" }
    val others = items.filterNot { it.status == "awaiting-decision" }
    val earlier = earlierRuns.flatMap { it.items }
    val visible = items.isNotEmpty() || earlier.isNotEmpty()
    val moving = items.count { it.status == "queued" || it.status == "resuming" }
    val resumed = count("resumed")
    val failed = count("failed")
    val canClear = waiting.isEmpty() && moving == 0 && (resumed > 0 || failed > 0 || earlierRuns.isNotEmpty())
    private val waitingIds = waiting.map { it.sessionId }
    private fun count(status: String) = items.count { it.status == status } + earlier.count { it.status == status }

    fun initialSelection() = waitingIds.take(selectionLimit).toSet()

    // The shortcut leaves overflow pending. Confirming a choice in Details explicitly lets the rest go.
    fun resumeAll() = decision(resume = waitingIds.take(selectionLimit))
    fun letGo() = decision(dismiss = waitingIds)
    fun chosen(ids: Set<String>): SessionAutoResumeDecision? {
        if (ids.isEmpty() || ids.size > selectionLimit || !waitingIds.containsAll(ids)) return null
        return decision(resume = ids.toList(), dismiss = waitingIds.filterNot { it in ids })
    }

    fun clear(): SessionAutoResumeDecision? {
        if (!canClear) return null
        return decision(
            dismiss = items.filter { it.status == "resumed" || it.status == "failed" }.map { it.sessionId },
            acknowledge = earlierRuns.map { it.runId },
        )
    }

    private fun decision(
        resume: List<String> = emptyList(), dismiss: List<String> = emptyList(), acknowledge: List<String>? = null,
    ): SessionAutoResumeDecision? {
        if (resume.isEmpty() && dismiss.isEmpty() && acknowledge.isNullOrEmpty()) return null
        return SessionAutoResumeDecision(this, buildJsonObject {
            putJsonObject("decision") {
                putJsonArray("resume") { resume.forEach { add(it) } }
                putJsonArray("dismiss") { dismiss.forEach { add(it) } }
                if (acknowledge != null) putJsonArray("acknowledge") { acknowledge.forEach { add(it) } }
            }
        })
    }
}

private fun invalid(field: String): Nothing = throw DshProtocolException("sessionAutoResume: invalid $field")

private fun JsonElement?.record(field: String) = this as? JsonObject ?: invalid(field)
private fun JsonObject.required(key: String) = text(key)?.takeIf { it.isNotBlank() } ?: invalid(key)
private fun JsonObject.records(key: String) = get(key) as? JsonArray ?: invalid(key)
private fun JsonObject.number(key: String) =
    (get(key) as? JsonPrimitive)?.takeUnless { it.isString } ?: invalid(key)

private fun JsonObject.reportItems(): List<SessionAutoResumeItem> {
    val ids = HashSet<String>()
    return records("items").map {
        val item = it.record("item")
        val id = item.required("sessionId")
        if (!ids.add(id)) invalid("sessionId")
        SessionAutoResumeItem(id, item.required("status"), item.text("title"), item.text("error"), item.text("errorCode"))
    }
}

private fun parseRecovery(value: JsonElement?): SessionAutoResumeView {
    val view = value.record("view")
    val runIds = HashSet<String>()
    return SessionAutoResumeView(
        view.required("previousRun"),
        view.number("selectionLimit").intOrNull?.takeIf { it >= 0 } ?: invalid("selectionLimit"),
        view.reportItems(),
        view.records("earlierRuns").map {
            val run = it.record("earlier run")
            val id = run.required("runId")
            if (!runIds.add(id)) invalid("runId")
            SessionAutoResumeEarlierRun(id, run.number("startedAt").longOrNull ?: invalid("startedAt"), run.reportItems())
        },
    )
}

/**
 * Drawer-scoped logical stream on the workspace link. Replacement of the access baseline, loss
 * of the link and disposal of the drawer each invalidate the old report, even for identical ids.
 * Reconnection is owned by workspaceFeed. Decisions are single unary calls with no replay.
 */
class SessionAutoResume internal constructor(private val carrier: DshCarrier, private val link: DshMuxLink) {
    private class Watch {
        val id = newRpcId()
        val values = Channel<JsonObject>(Channel.UNLIMITED)
        var pending: JsonObject? = null
        var latest: SessionAutoResumeView? = null
        var ended = false
    }

    private var retired = false
    private var watcher: Watch? = null
    private var submitting = false

    @Synchronized
    internal fun receive(frame: JsonObject) {
        val owner = watcher ?: return
        if (retired || owner.ended || owner.id != frame.text("streamId")) return
        when (frame.text("type")) {
            "item" -> {
                // Invalidate on the socket callback, before Compose can process the queued report.
                owner.latest = null
                owner.pending = frame
                owner.values.trySend(frame)
            }
            "end", "error" -> {
                owner.ended = true
                owner.latest = null
                owner.values.close(if (frame.text("type") == "error") workspaceStreamError(frame["error"]) else null)
            }
        }
    }

    @Synchronized
    internal fun retire() {
        retired = true
        watcher?.values?.close()
    }

    @Synchronized
    fun current(view: SessionAutoResumeView) = !retired && watcher?.latest === view

    fun watch(): Flow<SessionAutoResumeView?> = flow<SessionAutoResumeView?> {
        if (!carrier.allowsEndpoint(WATCH)) {
            emit(null)
            return@flow
        }
        val owner = Watch()
        synchronized(this@SessionAutoResume) {
            if (retired) return@flow
            // A layout change can mount the persistent drawer before the overlay is disposed.
            watcher?.values?.close()
            watcher = owner
        }
        try {
            link.open(owner.id, WATCH, buildJsonObject { putJsonObject("args") {} })
            for (frame in owner.values) {
                val view = parseRecovery(frame["value"])
                val active = synchronized(this@SessionAutoResume) {
                    if (owner.pending === frame && !owner.ended) owner.latest = view
                    !retired && watcher === owner
                }
                if (!active) break
                emit(view)
            }
        } finally {
            val cancel = synchronized(this@SessionAutoResume) {
                if (watcher === owner) watcher = null
                !owner.ended
            }
            owner.values.cancel()
            if (cancel) runCatching { link.cancel(owner.id) }
        }
    }.catch { failure ->
        if (failure !is DshException || failure !is DshClosedException && !failure.absent(WATCH)) throw failure
        emit(null)
    }

    /** False means that the optional endpoint is absent or the report has already been replaced. */
    suspend fun decide(decision: SessionAutoResumeDecision): Boolean {
        currentCoroutineContext().ensureActive()
        if (!carrier.allowsEndpoint(DECIDE)) return false
        synchronized(this) {
            if (submitting || !current(decision.view)) return false
            submitting = true
        }
        try {
            when (val result = carrier.call(DECIDE, decision.args)) {
                is DshRpcResult.Error -> throw result.error
                is DshRpcResult.Ok -> {
                    // A successful void reply is acceptance, not proof that any session has resumed.
                    synchronized(this) { if (current(decision.view)) watcher?.latest = null }
                    return true
                }
            }
        } catch (failure: DshException) {
            if (!failure.absent(DECIDE)) throw failure
            return false
        } finally {
            synchronized(this) { submitting = false }
        }
    }

    private fun DshException.absent(endpoint: String): Boolean =
        this is DshHttpException && statusCode == 404 ||
            this is DshRemoteException && details?.let { evidence ->
                evidence.text("endpoint") == endpoint &&
                    (code == "gateway/invocation-unavailable" || code == "METHOD_NOT_ALLOWED" &&
                        carrier.kind == "remote-relay" && evidence["remote"] == JsonPrimitive(true))
            } == true
}

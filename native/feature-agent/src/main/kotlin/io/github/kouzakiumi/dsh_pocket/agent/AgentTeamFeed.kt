package io.github.kouzakiumi.dsh_pocket.agent

import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.serialization.json.*

/** Each baseline starts a fresh sequence space. A missing resident session is a cold read, not
 * an empty team. Keep the last good board until a seed or a live value takes its place. */
internal class TeamProjection(private val lead: String) {
    private val keys = setOf("agentTeam", "subagentCatalog", "title")
    private val latest = mutableMapOf<String, Long>()
    private var baseline = false
    private var query = 0L
    var values = JsonObject(emptyMap())
        private set
    var ready = false
        private set

    fun beginRead() = ++query

    fun seed(ticket: Long, result: SessionProjections?): Boolean {
        if (query != ticket) return false
        val seq = result?.asOfSeq?.toLong() ?: -1L
        val next = values.toMutableMap()
        for (key in keys) {
            if (seq <= (latest[key] ?: Long.MIN_VALUE)) continue
            val value = result?.values?.get(key)
            if (value == null) next.remove(key) else next[key] = value
            latest[key] = seq
        }
        values = JsonObject(next)
        ready = true
        return true
    }

    fun unresolved(ticket: Long) = query == ticket && !ready

    enum class Action { NONE, BOARD, DIRECTORY, SEED }

    fun update(frame: JsonObject, members: Set<String>): Action {
        if (frame.text("type") == "baseline") {
            val sessions = (frame["value"] as? JsonObject)?.get("projections") as? JsonObject ?: return Action.NONE
            val mine = sessions[lead] as? JsonObject
            val fields = mine?.get("values") as? JsonObject
            val previouslyLive = baseline
            baseline = true
            latest.clear()
            if (fields == null || "agentTeam" !in fields) {
                // Share an in-flight initial seed, retire any request from a prior generation.
                if (!previouslyLive && !ready) return Action.NONE
                query++
                return Action.SEED
            }
            query++
            val seq = mine?.long("asOfSeq") ?: -1L
            values = JsonObject(fields.filterKeys { it in keys })
            for (key in values.keys) latest[key] = seq
            ready = true
            return Action.DIRECTORY
        }
        if (!baseline) return Action.NONE
        val id = frame.text("sessionId") ?: return Action.NONE
        if (id != lead && id !in members) return Action.NONE
        val seq = frame.long("seq")?.takeIf { it >= 0 } ?: return Action.NONE
        val changes = frame["changes"] as? JsonArray
        val updates = if (changes == null) {
            val key = frame.text("key") ?: return Action.NONE
            if ("value" !in frame) return Action.NONE
            mapOf(key to frame.getValue("value"))
        } else changes.filterIsInstance<JsonObject>().mapNotNull { change ->
            val key = change.text("key") ?: return@mapNotNull null
            key to (change["val"] ?: return@mapNotNull null)
        }.toMap()
        var action = Action.NONE
        for ((key, value) in updates) {
            if (id == lead && key in keys) {
                if (seq <= (latest[key] ?: -1L)) continue
                latest[key] = seq
                values = JsonObject(values + (key to value))
                if (key == "agentTeam") ready = true
                if (action == Action.NONE) action = Action.BOARD
                if (key == "subagentCatalog") action = Action.DIRECTORY
            } else if (key in activityKeys) action = Action.DIRECTORY
        }
        return action
    }

    private companion object {
        val activityKeys = setOf("subagent", "subagentTiming", "sessionListMetadata", "modelSelection",
            "inbox", "tokenUsage", "running")
    }
}

/** This route pauses the shell's main reader. Never acquire host requests or activate a member.
 * A failed control socket leaves the independent HTTP read usable. */
internal suspend fun observeTeam(
    carrier: DshCarrier, lead: String, current: () -> Boolean, waitForDirectory: Boolean = false,
    update: (TeamBoard?, Boolean) -> Unit,
) = coroutineScope {
    val directory = SessionDirectory.from(carrier)
    val projection = TeamProjection(lead)
    val refresh = Channel<Unit>(Channel.CONFLATED)
    var sessions: Map<String, SessionSummary> = emptyMap()
    var displayed: TeamBoard? = null
    var seeded = false
    // A new destination has no cached directory yet. Don't mistake its temporary
    // "unknown" member mode for a change of identity on a verified visit.
    var pendingDirectory = waitForDirectory && carrier.allowsEndpoint("session/list")
    var seedJob: Job? = null
    var revision = 0L
    fun publish() {
        if (!projection.ready || !current()) return
        if (pendingDirectory) {
            refresh.trySend(Unit)
            return
        }
        val result = teamBoard(lead, projection.values, sessions)
        if (!seeded || displayed != result) {
            val changed = (seeded || !waitForDirectory) && displayed?.members?.map { it.id } != result?.members?.map { it.id }
            displayed = result
            seeded = true
            update(result, false)
            if (changed && result != null) refresh.trySend(Unit)
        }
    }
    fun seed() {
        seedJob?.cancel()
        val ticket = projection.beginRead()
        seedJob = launch {
            if (!current()) return@launch
            try {
                val result = readWhenReady(current) { directory.projections(lead) }
                ensureActive()
                if (current() && projection.seed(ticket, result)) publish()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (current() && projection.unresolved(ticket)) update(null, true)
            }
        }
    }
    seed()
    launch {
        // session/list is the source of running, updatedAt and the model. Coalesce signals just
        // as the session list does. Never open a second host-event subscription to collect them.
        while (isActive && current()) {
            if (displayed?.members.isNullOrEmpty()) refresh.receive()
            else withTimeoutOrNull(10_000) { refresh.receive() }
            if (sessions.isNotEmpty()) delay(400)
            if (!current() || !carrier.allowsEndpoint("session/list")) return@launch
            val cut = revision
            try {
                val rows = readWhenReady(current) { directory.listSessions() }
                ensureActive()
                if (cut == revision && current()) {
                    pendingDirectory = false
                    sessions = rows.groupBy { it.sessionId }.mapNotNull { (id, rows) ->
                        rows.singleOrNull()?.let { id to it }
                    }.toMap()
                    publish()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Keep usable cards when a refresh fails. Every writer separately verifies the live roster.
                if (pendingDirectory && current()) update(null, true)
            }
        }
    }
    if (!carrier.allowsEndpoint("session/control")) return@coroutineScope
    var wait = 500L
    while (isActive && current()) {
        try {
            teamControlLink(carrier) { frame ->
                if (current()) {
                    if (frame.text("type") == "baseline") {
                        revision++
                        wait = 500L
                    }
                    val members = displayed?.members.orEmpty().mapTo(mutableSetOf()) { it.id }
                    when (projection.update(frame, members)) {
                        TeamProjection.Action.NONE -> Unit
                        TeamProjection.Action.BOARD -> publish()
                        TeamProjection.Action.SEED -> {
                            seed()
                            refresh.trySend(Unit)
                        }
                        TeamProjection.Action.DIRECTORY -> {
                            publish()
                            refresh.trySend(Unit)
                        }
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            if (error is DshClosedException || error is DshCarrierRefusedException ||
                error is DshRemoteException || (error is DshHttpException && error.requiresSignIn)) break
        }
        delay(wait)
        wait = (wait * 2).coerceAtMost(15_000L)
    }
}

private suspend fun teamControlLink(carrier: DshCarrier, update: (JsonObject) -> Unit) {
    val id = UUID.randomUUID().toString()
    val incoming = Channel<JsonObject>(128)
    val link = carrier.openLink()
    try {
        link.start(onFrame = { frame ->
            if (frame.text("streamId") == id) when (frame.text("type")) {
                "item" -> {
                    val item = frame["value"] as? JsonObject
                    if (item == null || !incoming.trySend(item).isSuccess) incoming.close()
                }
                "end" -> incoming.close()
                "error" -> incoming.close(DshRemoteException("session/control", "Team control unavailable"))
            }
        }, onLost = { failure, _ -> incoming.close(failure) })
        currentCoroutineContext().ensureActive()
        link.open(id, "session/control", buildJsonObject { putJsonObject("args") {} })
        for (frame in incoming) update(frame)
    } finally {
        incoming.cancel()
        runCatching { link.cancel(id) }
        withContext(NonCancellable) { runCatching { link.close() } }
    }
}

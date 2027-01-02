package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.NativeChatProgress
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*

internal data class ProgressGoalRef(val id: String, val revision: Long) {
    companion object {
        fun parse(row: JsonObject?): ProgressGoalRef? {
            val id = row?.get("id").presetString()?.takeIf { it.isNotBlank() } ?: return null
            val revision = row?.get("revision").presetNumber()?.takeIf { it > 0 } ?: return null
            return ProgressGoalRef(id, revision)
        }
    }
}

internal enum class GoalAction(val endpoint: String) {
    Edit("goals/edit"), Pause("goals/pause"), Resume("goals/resume"), Clear("goals/clear"),
}

internal data class ProgressGoal(
    val ref: ProgressGoalRef?,
    val objective: String,
    val phase: String,
    val rounds: Long,
    val maxRounds: Long?,
    val blockedReason: String?,
    val activation: String? = null,
) {
    val disarmed get() = phase == "active" && activation == "disarmed"
    val editable get() = ref != null && phase in setOf("active", "paused", "blocked")
    fun allows(action: GoalAction) = editable && when (action) {
        GoalAction.Edit, GoalAction.Clear -> true
        GoalAction.Pause -> phase == "active" && !disarmed
        GoalAction.Resume -> phase == "paused" || disarmed
    }

    fun status(s: L10n): String = when (phase) {
        "active" -> if (disarmed) s.commonPaused else s.commonInProgress
        "paused" -> s.commonPaused
        "blocked" -> s.hubSessionBlocked
        "complete" -> s.commonCompleted
        else -> phase
    }

    companion object {
        fun parse(row: JsonObject?, rounds: Long? = null): ProgressGoal? {
            if (row == null) return null
            val phase = row["phase"].presetString()
            val blocked = row["blockedReason"] as? JsonObject
            return ProgressGoal(
                // Old projections may be readable without a usable compare-and-set token.
                ref = if (phase == null) null else ProgressGoalRef.parse(row),
                objective = row["objective"].presetString() ?: return null,
                phase = phase ?: "active",
                rounds = rounds ?: row["roundsStarted"].presetNumber() ?: 0L,
                maxRounds = row["maxGoalRounds"].presetNumber(),
                blockedReason = blocked?.get("message").presetString()?.takeIf { phase == "blocked" && it.isNotBlank() },
                activation = row["activation"].presetString()?.takeIf { it == "armed" || it == "disarmed" },
            )
        }
    }
}

internal data class ProgressTodo(val content: String, val status: String)

internal data class SessionProgress(
    val goal: ProgressGoal?,
    val planActive: Boolean,
    val planPending: Boolean,
    val todos: List<ProgressTodo>,
    private val projectedTodos: Boolean = true,
) {
    val done get() = todos.count { it.status == "completed" }
    val empty get() = goal == null && !planActive && !planPending && todos.isEmpty()

    /** Older hosts may supply todo/write events without a todos projection. An empty array is authoritative. */
    fun withLoggedTodos(log: NativeChatProgress?): SessionProgress =
        if (projectedTodos || log == null) this else copy(todos = log.todos.map { ProgressTodo(it.content, it.status) })

    companion object {
        fun parse(values: JsonObject): SessionProgress {
            val projection = values["goal"] as? JsonObject
            val plan = values["plan"] as? JsonObject
            val rows = values["todos"] as? JsonArray
            return SessionProgress(
                goal = ProgressGoal.parse(
                    projection?.get("goal") as? JsonObject, projection?.get("roundsStarted").presetNumber(),
                )?.copy(activation = null),
                planActive = plan?.get("active").presetFlag() == true,
                planPending = plan?.get("pending").presetFlag() == true,
                todos = rows.orEmpty().map { value ->
                    val row = value as? JsonObject
                    ProgressTodo(row?.get("content").presetString().orEmpty(), row?.get("status").presetString() ?: "pending")
                },
                projectedTodos = rows != null,
            )
        }
    }
}

internal fun Exception.progressMessage(s: L10n, action: GoalAction? = null): String {
    val title = when (action) {
        GoalAction.Edit -> s.commonSaveFailed
        GoalAction.Pause -> s.stateGoalPauseFailed
        GoalAction.Resume -> s.stateGoalResumeFailed
        GoalAction.Clear -> s.stateGoalClearFailed
        null -> s.commonFailedTryAgain
    }
    val reason = when (this) {
        is PresetFailure -> when (issue) {
            PresetIssue.Unavailable -> s.remoteWorkspaceErrUnsupported
            PresetIssue.Conflict -> s.stateGoalStale
            PresetIssue.Changed -> s.stateGoalChatNotReady
            else -> null
        }
        is DshRemoteException -> when (code) {
            "GOAL_STALE_REVISION" -> s.stateGoalStale
            "GOAL_NOT_FOUND" -> s.stateGoalMissing
            "GOAL_AGENT_NOT_LIVE" -> s.stateGoalChatNotReady
            "GOAL_INVALID_OBJECTIVE", "GOAL_INVALID_EDIT" -> s.stateGoalEmpty
            "GOAL_INVALID_TRANSITION" ->
                if (message.contains("exhausted")) s.stateGoalTurnsExhausted else s.stateGoalStateChanged
            "gateway/invocation-unavailable" -> s.remoteWorkspaceErrUnsupported
            else -> null
        }
        is DshTransportException, is DshCarrierLostException -> return s.stateGoalActionOffline(title)
        else -> null
    }
    return if (reason == null) title else if (action == null) reason else s.stateActionReason(title, reason)
}

/** A progress page only reads the current session. No second session/follow or activation RPC. */
internal class SessionProgressClient(private val host: PresetHost, private val sessionId: String) {
    private val directory = SessionDirectory.from(host.carrier)
    private val lock = Mutex()
    private val writing = AtomicBoolean()
    private var latest: SessionProjections? = null
    private var ahead: ProgressGoal? = null
    private var cleared: ProgressGoalRef? = null

    val writable get() = GoalAction.entries.all { host.allows(it.endpoint) } && host.live()

    suspend fun read(): SessionProgress = lock.withLock { snapshot() }

    private suspend fun projection(): SessionProgress {
        host.verify()
        if (!host.allows(SessionDirectory.ENDPOINT_SESSION_PROJECTIONS)) presetFail(PresetIssue.Unavailable)
        val next = readWhenReady(host::live) { directory.projections(sessionId) } ?: presetFail(PresetIssue.Changed)
        host.verify()
        val previous = latest
        val source = if (previous != null && next.asOfSeq < previous.asOfSeq) previous else next
        latest = source
        val state = SessionProgress.parse(source.values)
        val ref = state.goal?.ref
        val tombstone = cleared
        if (tombstone != null && ref != null && ref.id == tombstone.id && ref.revision < tombstone.revision) {
            return state.copy(goal = null)
        }
        cleared = null
        val applied = ahead
        val appliedRef = applied?.ref
        if (ref != null && appliedRef != null && appliedRef.id == ref.id && appliedRef.revision > ref.revision) {
            return state.copy(goal = applied)
        }
        ahead = null
        return state
    }

    private suspend fun snapshot(checkRef: Boolean = false): SessionProgress {
        val state = projection()
        val goal = state.goal ?: return state
        val activation = activationFor(goal, checkRef) ?: return state
        return state.copy(goal = goal.copy(activation = activation))
    }

    /** The live dock already has the durable projection via session/follow. Never re-fetch
     * it or subscribe to a second stream just to read process-local activation. */
    suspend fun activationFor(goal: ProgressGoal, checkRef: Boolean = false): String? {
        if (goal.phase != "active" || goal.ref == null || !host.allows("goals/get")) return null
        // Activation is process-local. Older hosts expose mutations without goals/get.
        val response = try {
            host.read("goals/get", buildJsonObject { put("agentId", sessionId) }, optionalRoute = true)
        } catch (failure: DshRemoteException) {
            if (failure.code != "gateway/invocation-unavailable") throw failure
            return null
        } catch (failure: DshHttpException) {
            if (failure.statusCode != 404) throw failure
            return null
        }
        val live = ProgressGoal.parse(response as? JsonObject)
        if (live == null || live.ref != goal.ref || live.objective != goal.objective || live.phase != goal.phase) {
            if (checkRef) presetFail(PresetIssue.Conflict)
            return null
        }
        return live.activation
    }

    /** Recheck the displayed revision before writing, then reconcile the acknowledgement with a
     * fresh projection. A slow projection cannot revive a cleared goal or undo an accepted edit. */
    suspend fun change(shown: ProgressGoal, action: GoalAction, input: String = ""): SessionProgress {
        if (!writing.compareAndSet(false, true)) presetFail(PresetIssue.Conflict)
        try {
            return lock.withLock {
                host.verify()
                if (!writable) presetFail(PresetIssue.Unavailable)
                val ref = shown.ref ?: presetFail(PresetIssue.Conflict)
                val text = input.trim()
                if (action == GoalAction.Edit && (text.isEmpty() || text == shown.objective.trim())) {
                    presetFail(PresetIssue.Conflict)
                }
                val current = snapshot(checkRef = true).goal
                if (current == null || current.ref != ref || current.objective != shown.objective ||
                    current.phase != shown.phase || !current.allows(action) || !shown.allows(action)
                ) presetFail(PresetIssue.Conflict)
                val ack = host.request(action.endpoint, buildJsonObject {
                    put("agentId", sessionId)
                    putJsonObject("ref") { put("id", ref.id); put("revision", ref.revision) }
                    if (action == GoalAction.Edit) putJsonObject("request") { put("objective", text) }
                }).presetObject()
                val after = ProgressGoalRef.parse(ack) ?: presetFail(PresetIssue.Malformed)
                if (after.id != ref.id || after.revision < ref.revision) presetFail(PresetIssue.Conflict)
                if (action == GoalAction.Clear) {
                    if (after.revision == ref.revision) presetFail(PresetIssue.Conflict)
                    cleared = after
                    ahead = null
                } else {
                    val view = ProgressGoal.parse(ack) ?: presetFail(PresetIssue.Malformed)
                    val sameRevision = after.revision == ref.revision
                    val expected = when (action) {
                        GoalAction.Edit -> !sameRevision && view.objective == text && view.phase == shown.phase
                        GoalAction.Pause -> !sameRevision && view.phase == "paused"
                        GoalAction.Resume -> view.phase == "active" && view.activation != "disarmed" &&
                            (!sameRevision || shown.disarmed && view.activation == "armed")
                        GoalAction.Clear -> false
                    }
                    if (!expected) presetFail(PresetIssue.Conflict)
                    ahead = view
                }
                val refreshed = snapshot()
                val goal = refreshed.goal
                if (action == GoalAction.Clear) {
                    if (goal?.ref?.id == ref.id) presetFail(PresetIssue.Conflict)
                } else if (goal == null || goal.ref != after ||
                    (action == GoalAction.Edit && goal.objective != text) ||
                    (action == GoalAction.Pause && goal.phase != "paused") ||
                    (action == GoalAction.Resume && (goal.phase != "active" || goal.disarmed))
                ) presetFail(PresetIssue.Conflict)
                refreshed
            }
        } finally {
            writing.set(false)
        }
    }

    /** The shell suspends chat while this route owns the screen. Use session/control as invalidation
     * only, so projection contents always come from the verified directory for this exact session. */
    suspend fun watch(refresh: () -> Unit) {
        if (!host.allows("session/control")) return
        host.verify()
        val id = UUID.randomUUID().toString()
        val updates = Channel<Unit>(Channel.CONFLATED)
        val link = host.carrier.openLink()
        try {
            host.verify()
            link.start({ frame ->
                if (frame["streamId"].presetString() == id) when (frame["type"].presetString()) {
                    "item" -> {
                        val delta = frame["value"] as? JsonObject
                        if (delta != null && affectsProgress(delta, sessionId)) updates.trySend(Unit)
                    }
                    "end", "error" -> updates.close(DshProtocolException("Progress watch stopped"))
                }
            }, { loss, _ -> updates.close(loss) })
            host.verify()
            link.open(id, "session/control", buildJsonObject { putJsonObject("args") {} })
            for (ignored in updates) {
                host.verify()
                refresh()
            }
        } finally {
            updates.cancel()
            runCatching { link.cancel(id) }
            withContext(NonCancellable) { runCatching { link.close() } }
        }
    }
}

private val progressKeys = setOf("goal", "plan", "todos")

internal fun affectsProgress(frame: JsonObject, sessionId: String): Boolean {
    if (frame["type"].presetString() == "baseline") return true
    if (frame["sessionId"].presetString() != sessionId) return false
    if (frame["key"].presetString() in progressKeys) return true
    return (frame["changes"] as? JsonArray).orEmpty().any { change ->
        (change as? JsonObject)?.get("key").presetString() in progressKeys
    }
}

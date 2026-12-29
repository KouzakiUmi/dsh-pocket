package io.github.kouzakiumi.dsh_pocket.nativeclient

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.json.JSONArray
import org.json.JSONObject

/** Only progress fields leave the transport queue. In particular, no raw projection or tool arguments. */
data class NativeProgressGoal(
    val id: String,
    val revision: Long,
    val objective: String,
    val phase: String,
    val rounds: Long,
    val maxRounds: Long?,
    val blockedReason: String?,
)

data class NativeProgressTodo(val content: String, val status: String)

private val retryLimit = Regex("429|rate.?limit|限流", RegexOption.IGNORE_CASE)

data class NativeChatProgress(
    val goal: NativeProgressGoal? = null,
    val todos: List<NativeProgressTodo> = emptyList(),
    val planActive: Boolean = false,
    val planPending: Boolean = false,
    val turnStartedAt: Long? = null,
    val stepStartedAt: Long? = null,
    val retry: Int? = null,
    val timeline: NativeTimelineProjection? = null,
    val compactingSince: Long? = null,
    val clockSkewMs: Long = 0,
    val rate: NativeTokenRate? = null,
    val rateLimited: Boolean = false,
    val permissionPreset: String? = null,
    val agentPreset: String? = null,
    val actionCardSeq: Int = -1,
)

/** Null means no control cut yet. A missing resident session asks for a fresh seed, while
 * a resident session with a null value explicitly cleared the tree. Never retain other keys. */
class NativeTimelineProjection(
    val asOfSeq: Int, val value: JsonObject?, val needsSeed: Boolean = false,
) {
    internal companion object {
        fun fromWire(seq: Int, raw: Any?): NativeTimelineProjection {
            val view = (raw as? JSONObject)?.let {
                runCatching { Json.parseToJsonElement(it.toString()) as? JsonObject }.getOrNull()
            }
            return NativeTimelineProjection(seq, view)
        }
    }
}

/** Each host event is a new edge, even if its value returns to the same state. */
class NativeGoalActivation internal constructor(
    val sessionId: String,
    val id: String?,
    val revision: Long?,
    val activation: String?,
) {
    internal companion object {
        fun parse(event: UnknownHostEvent): NativeGoalActivation? {
            if (event.event != "goal/activation-changed") return null
            val wire = jsonObject(event.raw)
            if (jStr(wire, "type") != "emit") return null
            val payload = jArr(wire, "args")?.optJSONObject(0)
            val session = jStr(payload, "sessionId")?.takeIf { it.isNotBlank() } ?: return null
            val goal = jObj(payload, "goal")
            return NativeGoalActivation(session, jStr(goal, "id"), jLong(goal, "revision"),
                jStr(goal, "activation")?.takeIf { it == "armed" || it == "disarmed" })
        }
    }
}

/** Seed each key independently. Older hosts omit some projections, so their corresponding
 * events must be folded even below asOfSeq. Rebuild after scrollback, replacement or resync. */
internal class NativeProgressFold(private val base: SessionProjections) {
    private val afterGoal = if (base.has("goal")) base.asOfSeq else -1
    private val afterTodos = if (base.has("todos")) base.asOfSeq else -1
    private val plan = jObj(base.values, "plan")

    var value = NativeChatProgress(
        goal = goal(jObj(base.values, "goal")),
        todos = todos(jArr(base.values, "todos")),
        planActive = jBool(plan, "active") == true,
        planPending = jBool(plan, "pending") == true,
        permissionPreset = base.permissionPreset?.takeIf { it.isNotBlank() },
        agentPreset = base.agentPreset?.takeIf { it.isNotBlank() },
        timeline = if (base.has("timeline")) NativeTimelineProjection.fromWire(
            base.asOfSeq, base.values.opt("timeline"),
        ) else null,
    )
        private set

    fun append(event: SessionLogEvent) {
        val data = event.data
        if (event.seq > value.actionCardSeq && (event.type == "action-cards/decision" ||
                event.type == "plugin:action-cards/decision" || jStr(data, "type") == "plugin:action-cards/decision")) {
            value = value.copy(actionCardSeq = event.seq)
        }
        val time = event.time.takeIf { it > 0L }
        when (event.type) {
            "todo/write" -> if (event.seq > afterTodos) value = value.copy(todos = todos(jArr(data, "todos")))
            "turn/start" -> value = value.copy(
                todos = if (event.seq > afterTodos) emptyList() else value.todos,
                turnStartedAt = time, stepStartedAt = null, retry = null, rateLimited = false,
            )
            "turn/end" -> value = value.copy(turnStartedAt = null, stepStartedAt = null, retry = null,
                rateLimited = false, compactingSince = null)
            "compaction/start" -> value = value.copy(compactingSince = time)
            "compaction/end" -> value = value.copy(compactingSince = null)
            "step/start" -> value = value.copy(stepStartedAt = time, retry = null, rateLimited = false)
            "step/end" -> value = value.copy(stepStartedAt = null, retry = null, rateLimited = false)
            "llm/retry" -> if (event is LlmRetryEvent) value = value.copy(
                retry = event.retry.takeIf { it > 0 } ?: ((value.retry ?: 0) + 1),
                rateLimited = value.rateLimited || retryLimit.containsMatchIn(event.failure?.message.orEmpty()),
            )
            "assistant/message" -> if (value.retry != null) value = value.copy(retry = null, rateLimited = false)
            "goal/change" -> if (event.seq > afterGoal) {
                val changed = if (jStr(data, "operation") == "clear") null else goal(data) ?: return
                value = value.copy(goal = changed)
            }
            "user/message" -> if (event.seq > afterGoal) {
                val current = value.goal ?: return
                val source = jObj(data, "source")
                val round = jLong(source, "round") ?: return
                if (jStr(source, "kind") == "goal" && jStr(source, "goalId") == current.id && round > current.rounds) {
                    value = value.copy(goal = current.copy(rounds = round))
                }
            }
            "plan/mode" -> if (event.seq > base.asOfSeq) value = value.copy(
                planActive = jBool(data, "active") == true, planPending = jBool(data, "pending") == true,
            )
            "permission/preset" -> if (event.seq > base.asOfSeq && event is PermissionPresetChangedEvent &&
                event.preset.isNotBlank()) value = value.copy(permissionPreset = event.preset)
        }
    }

    private fun goal(projection: JSONObject?): NativeProgressGoal? {
        val row = jObj(projection, "goal")
        val phase = jStr(row, "phase") ?: return null
        if (phase != "active" && phase != "blocked" && phase != "complete" && phase != "paused") return null
        return NativeProgressGoal(
            id = jStr(row, "id")?.takeIf { it.isNotBlank() } ?: return null,
            revision = jLong(row, "revision")?.takeIf { it > 0 } ?: return null,
            objective = jStr(row, "objective") ?: return null,
            phase = phase,
            rounds = jLong(projection, "roundsStarted") ?: 0L,
            maxRounds = jLong(row, "maxGoalRounds"),
            blockedReason = jStr(jObj(row, "blockedReason"), "message")?.takeIf { phase == "blocked" && it.isNotBlank() },
        )
    }

    private fun todos(rows: JSONArray?): List<NativeProgressTodo> = buildList {
        if (rows != null) for (i in 0 until rows.length()) {
            val row = rows.optJSONObject(i)
            val status = when (jStr(row, "status")) {
                "completed", "done", "skipped" -> "completed"
                "in_progress" -> "in_progress"
                else -> "pending"
            }
            add(NativeProgressTodo(jStr(row, "content").orEmpty(), status))
        }
    }
}

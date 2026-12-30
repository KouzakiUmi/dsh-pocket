package io.github.kouzakiumi.dsh_pocket.agent

import io.github.kouzakiumi.dsh_pocket.chat.AgentTurnBoundary
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentSessionCost
import io.github.kouzakiumi.dsh_pocket.nativeclient.ChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.NativeProgressTodo
import io.github.kouzakiumi.dsh_pocket.nativeclient.TokenUsage
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull

/** Identity only. The same wire id can be reused on the very next frame. */
class AgentWorkId

data class AgentGoal(
    val objective: String, val phase: String, val used: Long? = null, val budget: Long? = null,
    val seconds: Long? = null, val blocked: String? = null, val ticket: AgentWorkId = AgentWorkId(),
)

enum class AgentGoalAction { Set, Pause, Resume, Clear }

data class AgentTask(
    val id: String,
    val kind: String = "shell",
    val description: String = "",
    val command: String? = null,
    val status: String = "running",
    val progress: String? = null,
    val error: String? = null,
    val output: String = "",
    val started: Long? = null,
    val ended: Long? = null,
    val background: Boolean = true,
    val ref: AgentWorkId = AgentWorkId(),
    val control: AgentWorkId = ref,
) {
    val live get() = status == "running" || status == "pending"
    val name get() = description.lineSequence().firstOrNull { it.isNotBlank() }?.trim()
        ?: command?.trim()?.takeIf { it.isNotEmpty() } ?: kind
}

data class AgentLane(
    val callId: String,
    val agentId: String? = null,
    val parentAgentId: String? = null,
    val description: String = "",
    val model: String? = null,
    val kind: String? = null,
    val background: Boolean = false,
    val status: String = "running",
    val summary: String? = null,
    val lastTool: String? = null,
    val toolUses: Long? = null,
    val tokens: Long? = null,
    val durationMs: Long? = null,
    val items: List<ChatItem> = emptyList(),
    val ref: AgentWorkId = AgentWorkId(),
    val control: AgentWorkId = ref,
    val turns: List<AgentTurnBoundary> = emptyList(),
    val provider: String? = null,
) {
    val live get() = status == "running"
    val name get() = description.trim().ifEmpty { kind ?: agentId ?: callId }
}

/** Keep orphans at the root. Incomplete or cyclic ancestry must never hide a row. */
internal fun agentLaneTree(lanes: List<AgentLane>): List<Pair<AgentLane, Int>> {
    val byId = lanes.filter { it.agentId != null }.associateBy { it.agentId }
    val children = lanes.groupBy { lane -> byId[lane.parentAgentId]?.takeUnless { it === lane }?.ref }
    val visited = mutableSetOf<AgentWorkId>()
    val rows = mutableListOf<Pair<AgentLane, Int>>()
    fun visit(lane: AgentLane, depth: Int) {
        if (!visited.add(lane.ref)) return
        rows += lane to depth
        if (depth < 8) children[lane.ref]?.forEach { visit(it, depth + 1) }
    }
    children[null]?.forEach { visit(it, 0) }
    lanes.forEach { visit(it, 0) }
    return rows
}

data class AgentQueued(
    val id: String,
    val text: String,
    val steer: Boolean,
    val dropped: Boolean,
    val ref: AgentWorkId = AgentWorkId(),
)

data class AgentRateWindow(val name: String, val utilization: Double, val resetsAt: Long?)

/** A message relayed between subagents; updated in place as delivery settles. */
data class AgentRelay(
    val id: String,
    val from: String? = null,
    val to: String? = null,
    val text: String = "",
    val state: String = "unknown",
    val time: Long? = null,
)

data class AgentUsage(
    val used: Long? = null,
    val max: Long? = null,
    val cost: AgentSessionCost? = null,
    val limits: List<AgentRateWindow> = emptyList(),
    val last: TokenUsage? = null,
    val compacting: Boolean = false,
    val compactionError: String? = null,
    /** Refresh the detailed breakdown after a turn or compaction, never per text delta. */
    val revision: Long = 0,
    val accountRevision: Long = 0,
)

internal const val AGENT_OUTPUT_TAIL = 65_536

internal fun String.outputTail(limit: Int = AGENT_OUTPUT_TAIL): String {
    if (length <= limit) return this
    val offset = length - limit
    return substring(if (this[offset].isLowSurrogate()) offset + 1 else offset)
}

private fun JsonObject.id(key: String) = text(key)?.takeIf { it.isNotBlank() }
private fun JsonObject.count(key: String) = long(key)?.takeIf { it >= 0 }
private fun JsonObject.finite(key: String) =
    (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull?.takeIf { it.isFinite() }

private fun JsonObject.tokens(): TokenUsage? {
    val data = this["usage"] as? JsonObject ?: return null
    fun token(key: String) = data.count(key)?.takeIf { it <= Int.MAX_VALUE }?.toInt()
    val input = token("input")
    val output = token("output")
    if (input == null && output == null) return null
    return TokenUsage(input ?: 0, output ?: 0, token("total"), token("cacheRead"), token("cacheWrite"), token("reasoning"))
}

/** Mutable only on the timeline's owning thread. Snapshots share unchanged lists and child rows. */
internal class AgentActivityLog {
    private val jobs = linkedMapOf<String, AgentTask>()
    private val children = linkedMapOf<String, Child>()
    private val calls = mutableMapOf<String, String>()
    private val messageRelays = linkedMapOf<String, AgentRelay>()
    private var taskView: List<AgentTask>? = null
    private var laneView: List<AgentLane>? = null
    private var relayView: List<AgentRelay>? = null
    private var reportedUsage = false

    var usage = AgentUsage()
        private set
    var queue: List<AgentQueued> = emptyList()
        private set
    var goal: AgentGoal? = null
        private set
    var todos: List<NativeProgressTodo> = emptyList()
        private set

    val tasks: List<AgentTask> get() = taskView ?: jobs.values.filter { it.background }.also { taskView = it }
    val lanes: List<AgentLane> get() = laneView ?: children.values.map { it.snapshot() }.also { laneView = it }
    val relays: List<AgentRelay> get() = relayView ?: messageRelays.values.toList().also { relayView = it }

    private class Child(callId: String) {
        val timeline = AgentTimeline(lane = true)
        var lane = AgentLane(callId)
        var dirty = false

        fun snapshot(): AgentLane {
            if (dirty) {
                val snapshot = timeline.snapshot()
                lane = lane.copy(items = snapshot.items, turns = snapshot.turns)
                dirty = false
            }
            return lane
        }
    }

    fun cost(report: AgentSessionCost?) {
        // The Host reports a session total, including turns no longer in the log.
        if (report != null && report != usage.cost) usage = usage.copy(cost = report)
    }

    fun child(callId: String, event: JsonObject) {
        if (callId.isBlank()) return
        val child = children.getOrPut(callId) { Child(callId) }
        val type = event.text("type")
        if (type == "assistant.message" || type == "model.changed") {
            val model = event.id("model")?.takeUnless { it == "<synthetic>" }
            if (model != null) {
                val before = child.lane
                child.lane = before.copy(model = model,
                    provider = event.id("provider") ?: before.provider.takeIf {
                        type == "assistant.message" && before.model == model
                    })
            }
        } else if (type == "account.changed" || type == "session.reset") {
            child.lane = child.lane.copy(provider = null)
        }
        child.timeline.applyOne(event)
        child.dirty = true
        laneView = null
        if (event.text("type") == "tool.result") finishCall(event)
    }

    fun apply(type: String, event: JsonObject) {
        when (type) {
            "task.start", "task.update", "task.end", "tasks.snapshot" -> task(type, event)
            "subagent.start", "subagent.progress", "subagent.end" -> lane(type, event)
            "agent.message" -> relay(event["message"] as? JsonObject ?: return)
            "tool.result" -> finishCall(event)
            "pending.changed" -> pending(event)
            "todo.write" -> todos = (event["items"] as? JsonArray).orEmpty().mapNotNull {
                val row = it as? JsonObject ?: return@mapNotNull null
                val status = when (row.text("status")) {
                    "completed", "done", "skipped" -> "completed"
                    "in_progress" -> "in_progress"
                    else -> "pending"
                }
                NativeProgressTodo(row.text("content").orEmpty(), status)
            }
            "goal.change" -> {
                if (event.text("operation") == "clear") {
                    goal = null
                    return
                }
                val next = event["goal"] as? JsonObject ?: return
                val budget = next["budget"] as? JsonObject
                val objective = next.text("objective").orEmpty()
                val phase = next.text("phase") ?: "active"
                val same = goal?.takeIf { it.objective == objective && it.phase == phase }
                goal = AgentGoal(objective, phase, budget?.count("tokensUsed"), budget?.count("tokenBudget"),
                    budget?.count("timeUsedSeconds"), (next["blockedReason"] as? JsonObject)?.text("message"),
                    same?.ticket ?: AgentWorkId())
            }
            "user.message" -> {
                if (queue.isNotEmpty()) {
                    val id = event.text("id")
                    val text = event.text("text")?.trim()
                    queue = queue.filterNot { it.id == id || (it.dropped && it.text.trim() == text) }
                }
            }
            "session.ready", "context.capacity" -> {
                event.count("contextWindow")?.let { usage = usage.copy(max = it) }
            }
            "context.usage" -> usage = usage.copy(used = event.count("used"), max = event.count("max") ?: usage.max)
            "model.changed" -> usage = usage.copy(revision = usage.revision + 1)
            "account.changed" -> usage = usage.copy(limits = emptyList(), accountRevision = usage.accountRevision + 1)
            "rate-limit" -> {
                val info = event["info"] as? JsonObject ?: return
                val windows = info["windows"] as? JsonArray ?: return
                usage = usage.copy(limits = windows.mapNotNull { raw ->
                    val window = raw as? JsonObject ?: return@mapNotNull null
                    val fraction = window.finite("utilization") ?: return@mapNotNull null
                    AgentRateWindow(window.text("name").orEmpty(), fraction.coerceIn(0.0, 1.0), window.count("resetsAt"))
                })
            }
            "compaction.start" -> usage = usage.copy(compacting = true, compactionError = null)
            "compaction.end" -> usage = usage.copy(
                compacting = false,
                used = event.count("postTokens") ?: usage.used,
                compactionError = if (event.flag("ok") == false) event.text("error").orEmpty() else null,
                revision = usage.revision + 1,
            )
            "session.status" -> if (event.text("status") == "disposed") usage = usage.copy(compacting = false)
            "turn.start" -> reportedUsage = false
            "assistant.message", "usage" -> event.tokens()?.let {
                usage = usage.copy(last = it)
                reportedUsage = true
            }
            "turn.end", "host.state" -> {
                val report = event["cost"] as? JsonObject
                if (report != null) {
                    report.finite("amount")?.let {
                        cost(AgentSessionCost(it, report.id("currency") ?: "USD", report.text("source").orEmpty()))
                    }
                }
                if (type == "turn.end") {
                    usage = usage.copy(
                        compacting = false,
                        last = if (reportedUsage) usage.last else event.tokens() ?: usage.last,
                        revision = usage.revision + 1,
                    )
                    reportedUsage = false
                }
            }
        }
    }

    /** A replay can contain many tiny fragments. Copy the retained tail once per run. */
    fun output(events: List<JsonObject>, start: Int): Int {
        val id = events[start].id("taskId") ?: return start + 1
        var end = start + 1
        while (end < events.size) {
            val next = events[end]
            if (next.text("type") != "task.output" || next.text("taskId") != id || next.text("parentCallId") != null) break
            end++
        }
        val task = jobs[id] ?: return end
        var first = end
        var needed = AGENT_OUTPUT_TAIL
        while (first > start && needed > 0) needed -= events[--first].text("text").orEmpty().length
        val tail = buildString {
            if (needed > 0) append(task.output.takeLast(needed))
            for (i in first until end) append(events[i].text("text").orEmpty().takeLast(AGENT_OUTPUT_TAIL))
        }.outputTail()
        jobs[id] = task.copy(output = tail.dropWhile { it.isLowSurrogate() })
        taskView = null
        return end
    }

    private fun task(type: String, event: JsonObject) {
        taskView = null
        if (type == "tasks.snapshot") {
            val ids = event["taskIds"] as? JsonArray ?: return
            val live = ids.map { (it as? JsonPrimitive)?.takeIf { id -> id.isString }?.content ?: return }.toSet()
            for ((id, task) in jobs) {
                if (task.live && id !in live) jobs[id] = task.copy(status = "completed", ended = event.count("time"))
            }
            return
        }
        val id = event.id("taskId") ?: return
        if (type == "task.start") {
            jobs.remove(id)
            if (event.flag("hidden") == true) return
            jobs[id] = AgentTask(
                id,
                kind = event.id("kind") ?: "shell",
                description = event.text("description").orEmpty(),
                command = event.text("command"),
                background = event.flag("background") != false,
                started = event.count("time"),
            )
            return
        }
        val task = jobs[id] ?: return
        jobs[id] = when (type) {
            "task.update" -> {
                val patch = event["patch"] as? JsonObject ?: return
                val description = patch.text("description") ?: task.description
                val background = patch.flag("background") ?: task.background
                val status = patch.text("status") ?: task.status
                val replaced = !task.live && status != task.status
                task.copy(
                    description = description,
                    progress = patch.text("progress") ?: task.progress,
                    error = patch.text("error") ?: task.error,
                    background = background,
                    status = status,
                    // A visibility or name change revokes a pending confirmation even if
                    // a second update restores the original values in the very same batch.
                    ref = if (replaced) AgentWorkId() else task.ref,
                    control = if (replaced || description != task.description || background != task.background) {
                        AgentWorkId()
                    } else task.control,
                )
            }
            "task.end" -> task.copy(
                status = event.text("status") ?: "completed",
                progress = event.text("summary") ?: task.progress,
                ended = event.count("time"),
            )
            else -> return
        }
    }

    private fun lane(type: String, event: JsonObject) {
        val id = event.id("agentId") ?: return
        laneView = null
        if (type == "subagent.start") {
            val call = event.id("parentCallId") ?: calls[id] ?: id
            val oldCall = calls.put(id, call)
            if (oldCall != null && oldCall != call) children.remove(oldCall)
            val old = children[call]?.lane
            // Claude promotes the tool call id to a real task id. Keep its early messages.
            // A different child reusing a call must start with an empty transcript.
            if (old != null && (!old.live || (old.agentId != null && old.agentId != id && old.agentId != call))) {
                children.remove(call)
            }
            if (old?.agentId != null && old.agentId != id) calls.remove(old.agentId)
            val child = children.getOrPut(call) { Child(call) }
            val before = child.lane
            val description = event.id("description") ?: before.description
            val model = event.id("model")?.takeUnless { it == "<synthetic>" } ?: before.model
            child.lane = before.copy(
                agentId = id,
                parentAgentId = event.id("parentAgentId") ?: before.parentAgentId,
                model = model,
                provider = event.id("provider") ?: before.provider.takeIf { before.model == model },
                kind = event.id("kind") ?: before.kind,
                description = description,
                background = event.flag("background") ?: before.background,
                ref = if (id == before.agentId) before.ref else AgentWorkId(),
                control = if (id == before.agentId && description == before.description) before.control else AgentWorkId(),
            )
            return
        }
        val child = children[calls[id] ?: id] ?: return
        val lane = child.lane
        if (lane.agentId != id || !lane.live && type == "subagent.progress") return
        val counts = event["usage"] as? JsonObject
        child.lane = lane.copy(
            status = if (type == "subagent.end") event.text("status") ?: "unknown" else lane.status,
            summary = event.text("summary") ?: lane.summary,
            lastTool = event.text("lastTool") ?: lane.lastTool,
            tokens = counts?.count("total") ?: lane.tokens,
            toolUses = counts?.count("toolUses") ?: lane.toolUses,
            durationMs = counts?.count("durationMs") ?: lane.durationMs,
        )
    }

    private fun relay(message: JsonObject) {
        val id = message.id("messageId") ?: return
        val previous = messageRelays[id]
        val text = message.text("text").orEmpty()
        messageRelays[id] = AgentRelay(
            id = id,
            from = message.id("from") ?: previous?.from,
            to = message.id("to") ?: previous?.to,
            text = if (text.isNotEmpty()) text else previous?.text.orEmpty(),
            state = message.id("state") ?: previous?.state ?: "unknown",
            time = previous?.time ?: message.count("observedAt"),
        )
        relayView = null
    }

    private fun finishCall(event: JsonObject) {
        val child = children[event.id("callId") ?: return] ?: return
        // An asynchronous spawn only acknowledges the launch. Wait for its own end.
        if (child.lane.live && !child.lane.background && child.lane.parentAgentId == null) {
            child.lane = child.lane.copy(status = if (event.flag("isError") == true) "failed" else "completed")
            laneView = null
        }
    }

    private fun pending(event: JsonObject) {
        val items = event["items"] as? JsonArray ?: return
        fun ids(key: String) = (event[key] as? JsonArray).orEmpty()
            .mapNotNull { (it as? JsonPrimitive)?.takeIf { value -> value.isString }?.content }.toSet()
        val dropped = ids("dropped")
        val removed = ids("claimed") + ids("discarded")
        val previous = queue.associateBy { it.id }
        val next = items.mapNotNull {
            val item = it as? JsonObject ?: return@mapNotNull null
            val id = item.id("id")?.takeUnless { value -> value in removed } ?: return@mapNotNull null
            val text = item.text("text").orEmpty()
            val steer = item.text("placement") == "steer"
            previous[id]?.takeIf { old -> old.text == text && old.steer == steer && old.dropped == (id in dropped) }
                ?: AgentQueued(id, text, steer, id in dropped)
        }.distinctBy { it.id }
        val waiting = next.map { it.id }.toSet()
        queue = queue.filter { it.id !in waiting && it.id !in removed && (it.dropped || it.id in dropped) }
            .map { if (it.dropped) it else it.copy(dropped = true) } + next
    }
}

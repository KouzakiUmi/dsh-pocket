package io.github.kouzakiumi.dsh_pocket.shell

import io.github.kouzakiumi.dsh_pocket.phoneui.OperatorReceipt
import io.github.kouzakiumi.dsh_pocket.phoneui.PhoneOperatorRequestLog
import kotlinx.serialization.json.*

/** Local diagnostic counters only. A trace never starts a phone task. */
interface PhoneTraceHost {
    suspend fun phoneTraces(): List<PhoneTraceEntry>
    suspend fun phoneTrace(id: String): PhoneTraceReport?
}

private const val TRACE_UUID = "[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}"
private val traceId = Regex("$TRACE_UUID-[1-9][0-9]*")
private val runId = Regex("$TRACE_UUID:([0-9]+)")
private val tools = setOf("apps", "open", "intent", "calendar_list", "notify", "clipboard", "screen",
    "collect", "tap", "type", "scroll", "key", "tap_xy", "handoff", "android_shell", "diagnostics", "replay", "run", "task")
private val waits = setOf("expect", "expected", "condition", "stable", "settled", "timeout", "none")

private fun Map<*, *>.number(key: String): Long? {
    val value = this[key] ?: return null
    require(value is Int || value is Long)
    return (value as Number).toLong().also { require(it >= 0) }
}

private fun Map<*, *>.count(key: String) = requireNotNull(number(key))
private fun Map<*, *>.rows(key: String, limit: Int) = (this[key] as List<*>).also { require(it.size <= limit) }
    .map { it as Map<*, *> }

class PhoneTraceEntry private constructor(
    val id: String, val task: Long?, val callCount: Long, val start: Long, val end: Long?,
    val completed: Boolean, val callsTruncated: Boolean, val waitsTruncated: Boolean,
) {
    val elapsed get() = if (completed) checkNotNull(end) - start else null

    companion object {
        fun from(raw: Map<*, *>): PhoneTraceEntry {
            val id = raw["trace_id"] as String
            val start = raw.count("start_ms")
            val end = raw.number("end_ms")
            val done = raw["completed"] as Boolean
            require(id.length <= 64 && traceId.matches(id) && (end == null || end >= start) && (!done || end != null))
            return PhoneTraceEntry(id, raw.number("task_id"), raw.count("call_count"), start, end,
                done, raw["calls_truncated"] as Boolean, raw["waits_truncated"] as Boolean)
        }
    }
}

private class Segment(val start: Long, val end: Long) {
    val duration get() = end - start
}

private fun PhoneTraceEntry.segment(raw: Map<*, *>) = Segment(raw.count("start_ms"), raw.count("end_ms")).also {
    require(it.start >= start && it.end >= it.start && (end == null || it.end <= end))
}

private fun List<Segment>.unionLength(): Long {
    var cursor = 0L
    var total = 0L
    for (part in sortedBy { it.start }) {
        if (part.end > cursor) {
            total += part.end - maxOf(part.start, cursor)
            cursor = part.end
        }
    }
    return total
}

/** These lookup keys never enter the JSON, UI, log or saved state. */
internal class PhoneTraceTurn(val session: String, val number: Int, val callTools: Map<String, String>)

class PhoneTraceReport private constructor(
    val entry: PhoneTraceEntry,
    internal val turn: PhoneTraceTurn?,
    private val operatorRequests: List<OperatorReceipt>,
    private val body: JsonObject,
) {
    private fun duration(attempts: List<PhoneTraceAttempt>?): Long? {
        var total = 0L
        for (attempt in attempts ?: return null) {
            val interval = attempt.interval ?: return null
            if (interval > MAX_MEASURE - total) return null
            total += interval
        }
        return total
    }

    internal fun export(attempts: List<PhoneTraceAttempt>? = null): JsonObject = buildJsonObject {
        for ((key, value) in body) put(key, value)
        put("model_scope", if (attempts == null) "unknown" else "engine_turn")
        put("engine_model_ms", JsonPrimitive(duration(attempts)))
        putJsonArray("model_requests") {
            attempts?.forEachIndexed { i, row -> add(row.json(i)) }
            operatorRequests.forEachIndexed { i, row -> add(row.json(attempts.orEmpty().size + i)) }
        }
    }

    companion object {
        /** Project a closed schema instead of removing a few known private keys from an arbitrary record. */
        fun from(raw: Map<*, *>, requests: PhoneOperatorRequestLog? = null): PhoneTraceReport {
            val entry = PhoneTraceEntry.from(raw)
            require(raw.count("schema_version") == 1L && raw["source"] == "runtime_counter")
            val rows = raw.rows("calls", 1000)
            require(rows.size.toLong() == entry.callCount || entry.callsTruncated && rows.size < entry.callCount)
            val human = raw.rows("user_waits", 2000).map(entry::segment)
            val intervals = rows.map(entry::segment)
            val waited = if (entry.completed && !entry.waitsTruncated) human.unionLength() else null
            // union(calls, waits) - union(waits) counts parallel calls and overlaps only once.
            val phone = if (waited == null || entry.callsTruncated) null else (intervals + human).unionLength() - waited
            val rest = if (phone != null) checkNotNull(entry.elapsed) - phone - checkNotNull(waited) else null
            var remaining = 2000
            val keys = mutableMapOf<String, String>()
            val calls = buildJsonArray {
                rows.forEachIndexed { index, row ->
                    val span = intervals[index]
                    val wait = row.number("user_wait_ms")
                    require(if (wait == null) entry.waitsTruncated else wait <= span.duration)
                    val tool = (row["tool"] as? String)?.takeIf { it in tools } ?: "unknown"
                    val outcome = row["outcome"] as String
                    require(outcome in setOf("success", "error", "denied", "stopped"))
                    val id = (row["call_id"] as? String)?.takeIf { it.length in 1..256 }
                    if (id != null && tool != "unknown") keys[id] = tool
                    addJsonObject {
                        put("index", index)
                        put("tool", tool)
                        put("start_ms", span.start)
                        put("end_ms", span.end)
                        put("user_wait_ms", JsonPrimitive(wait.takeUnless { entry.waitsTruncated }))
                        put("outcome", outcome)
                        put("response_chars", row.count("response_chars"))
                        put("has_image", row["has_image"] as Boolean)
                        put("steps_truncated", row["steps_truncated"] as Boolean)
                        putJsonArray("steps") {
                            val steps = row.rows("steps", remaining)
                            remaining -= steps.size
                            for (step in steps) addJsonObject {
                                put("index", step.count("index"))
                                for (key in listOf("resolve_ms", "act_ms", "wait_ms", "wait_event_count", "tree_node_visits")) {
                                    put(key, JsonPrimitive(step.number(key)))
                                }
                                put("waited_for", JsonPrimitive((step["waited_for"] as? String)?.takeIf { it in waits }))
                                if ("completed" in step) put("completed", step["completed"] as Boolean)
                            }
                        }
                    }
                }
            }
            val session = (raw["session_id"] as? String)?.takeIf { it.length in 1..256 && it.none(Char::isISOControl) }
            val number = (raw["run_id"] as? String)?.let { runId.matchEntire(it)?.groupValues?.get(1)?.toIntOrNull() }
            val turn = if (session != null && number != null && entry.task != null && entry.completed &&
                !entry.callsTruncated && keys.isNotEmpty() && keys.size == rows.size) PhoneTraceTurn(session, number, keys) else null
            val receipts = entry.task?.let { requests?.peek(entry.id.substringBeforeLast('-'), it) }.orEmpty()
            return PhoneTraceReport(entry, turn, receipts, buildJsonObject {
                put("schema_version", 1)
                put("source", "runtime_counter")
                put("trace_id", entry.id)
                put("task_id", JsonPrimitive(entry.task))
                put("completed", entry.completed)
                put("calls_truncated", entry.callsTruncated)
                put("waits_truncated", entry.waitsTruncated)
                put("elapsed_scope", "native_task")
                putJsonObject("metrics") {
                    for (key in listOf("model_calls", "input_tokens", "output_tokens", "cached_input_tokens",
                        "misoperations", "main_interruptions")) put(key, JsonNull)
                }
                put("elapsed_ms", JsonPrimitive(entry.elapsed))
                put("phone_ms", JsonPrimitive(phone))
                put("user_wait_ms", JsonPrimitive(waited))
                put("model_engine_ms", JsonPrimitive(rest))
                put("model_ms", JsonNull)
                put("tool_calls", entry.callCount)
                put("calls", calls)
            })
        }
    }
}

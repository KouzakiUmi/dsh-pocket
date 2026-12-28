package io.github.kouzakiumi.dsh_pocket.shell

import io.github.kouzakiumi.dsh_pocket.chat.ChatHomeStatus
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

internal const val MAX_MEASURE = 9_007_199_254_740_991L

internal class PhoneTraceAttempt(
    private val step: Int, val interval: Long?, private val partial: Boolean,
    private val input: Long?, private val cached: Long?, private val output: Long?,
) {
    fun withInterval(value: Long?) = PhoneTraceAttempt(step, value, partial, input, cached, output)

    fun json(index: Int) = buildJsonObject {
        put("index", index)
        put("observation", "engine_attempt")
        put("step", step)
        put("input_tokens", JsonPrimitive(input))
        put("output_tokens", JsonPrimitive(output))
        put("cached_input_tokens", JsonPrimitive(cached))
        put("duration_ms", JsonNull)
        put("engine_interval_ms", JsonPrimitive(interval))
        put("partial", partial)
    }
}

private fun JsonObject.numeric(key: String) = (get(key) as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull
private fun JsonObject.index(key: String) = numeric(key)?.takeIf { it in 0..Int.MAX_VALUE.toLong() }?.toInt()
private fun JsonObject.label(key: String) = (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonObject.observation(step: Int, interval: Long?, partial: Boolean): PhoneTraceAttempt {
    val usage = this["usage"] as? JsonObject ?: (this["stream"] as? JsonArray)?.asReversed()?.firstNotNullOfOrNull {
        val record = it as? JsonObject
        val chunk = record?.get("chunk") as? JsonObject
        if (record?.label("type") == "chunk" && chunk?.label("type") == "usage") chunk["usage"] as? JsonObject else null
    }
    val fields = if (usage?.containsKey("reported") == true) usage["reported"] as? JsonObject else usage
    fun count(key: String) = fields?.numeric(key)?.takeIf {
        it in 0..MAX_MEASURE && (it != 0L || fields !== usage)
    }
    val input = count("inputTokens")
    val cached = count("cacheReadTokens")
    val written = count("cacheWriteTokens")
    val all = if (input != null && cached != null && written != null)
        (input + cached + written).takeIf { it <= MAX_MEASURE } else null
    return PhoneTraceAttempt(step, interval, partial, all, cached, count("outputTokens"))
}

/** Retain only counters and exact-match keys. Do not buffer transcript text across pages. */
private class TraceEvent(val kind: String, val time: Long, val step: Int?, val call: String?, val tool: String?,
                         val terminal: PhoneTraceAttempt?)

private fun PhoneTraceTurn.project(event: JsonObject): TraceEvent? {
    val data = event["data"] as? JsonObject ?: return null
    if (data.index("turn") != number) return null
    val kind = event.label("type") ?: return null
    val time = event.numeric("time") ?: 0L
    val step = data.index("step")
    val finish = if (kind == "assistant/message" || kind == "assistant/attempt") {
        val partial = kind != "assistant/message" || (data["interrupted"] as? JsonPrimitive)?.booleanOrNull == true
        data.observation(requireNotNull(step), null, partial)
    } else null
    return TraceEvent(kind, time, step, data.label("callId"), data.label("name"), finish)
}

private fun PhoneTraceTurn.attempts(events: List<TraceEvent>): List<PhoneTraceAttempt>? {
    val startIndex = events.indices.singleOrNull { events[it].kind == "turn/start" } ?: return null
    val endIndex = events.indices.singleOrNull { events[it].kind == "turn/end" } ?: return null
    if (endIndex <= startIndex) return null
    val matched = mutableSetOf<String>()
    val starts = mutableMapOf<Int, Long>()
    val attempts = mutableListOf<PhoneTraceAttempt>()
    for (event in events.subList(startIndex, endIndex + 1)) {
        when (event.kind) {
            "tool/call" -> {
                val tool = event.call?.let(callTools::get)
                if (tool != null) {
                    if (event.tool != "mcp__phone__$tool" || !matched.add(checkNotNull(event.call))) return null
                } else if (event.tool?.startsWith("mcp__phone__") == true) return null
            }
            "step/start", "llm/retry-started" -> starts[event.step ?: return null] = event.time
            "assistant/message", "assistant/attempt" -> {
                val start = starts.remove(event.step ?: return null)
                val interval = if (start != null && start > 0L && event.time >= start) event.time - start else null
                attempts += checkNotNull(event.terminal).withInterval(interval)
            }
        }
    }
    return attempts.takeIf { starts.isEmpty() && matched.size == callTools.size }
}

/** Only the ordinary, currently authenticated managed runtime can supply a history cut. */
internal fun ChatHostModel.traceHistory(): PhoneTraceHistory? {
    val owner = loginIdentity ?: return null
    val source = carrier ?: return null
    fun live() = owner == loginIdentity && owns(source) && managedLocal && !agentOnly && !safeMode &&
        status == ChatHomeStatus.Ready
    if (!live()) return null
    return PhoneTraceHistory(source) { id ->
        live() && sessions.any { it.sessionId == id && !it.isSubagent && !it.blank }
    }
}

internal class PhoneTraceHistory(private val source: DshCarrier, private val current: (String) -> Boolean) {
    fun eligible(turn: PhoneTraceTurn) = source.kind == "http" && current(turn.session) &&
        source.allowsSessionHistory() && source.allowsEndpoint("session/projections")

    /** Same fixed projection boundary as drawer sharing. Fail closed on gaps, duplicate calls or an incomplete turn. */
    suspend fun read(turn: PhoneTraceTurn): List<PhoneTraceAttempt>? {
        return try {
            withTimeoutOrNull(15_000L) { load(turn) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun load(turn: PhoneTraceTurn): List<PhoneTraceAttempt>? {
        fun live() = eligible(turn)
        if (!live()) return null
        val cut = SessionDirectory.from(source).projections(turn.session) ?: return null
        if (cut.values["subagent"] is JsonObject || cut.asOfSeq < 0 || cut.asOfSeq == Int.MAX_VALUE) return null
        val events = ArrayDeque<TraceEvent>()
        var before = cut.asOfSeq + 1
        var total = 0
        repeat(60) {
            currentCoroutineContext().ensureActive()
            if (!live()) return null
            val args = buildJsonObject {
                putJsonObject("request") {
                    putJsonObject("address") { put("kind", "session"); put("sessionId", turn.session) }
                    put("throughSeq", cut.asOfSeq)
                    if (total > 0) put("beforeSeq", before)
                    put("maxMessages", 500)
                }
            }
            val result = source.sessionEvents(args, current = ::live) as? DshRpcResult.Ok ?: return null
            if (!live()) return null
            val page = result.value as? JsonObject ?: return null
            val rows = page["records"] as? JsonArray ?: return null
            if (rows.isEmpty() || rows.size > before || rows.size > 10_000 - total) return null
            total += rows.size
            for (row in rows.asReversed()) {
                val event = row.jsonObject.getValue("event").jsonObject
                before--
                if (event.index("seq") != before || event.label("type").isNullOrBlank()) return null
                val observation = turn.project(event) ?: continue
                events.addFirst(observation)
            }
            if (events.any { it.kind == "turn/start" }) return turn.attempts(events).takeIf { live() }
            if (page["hasMore"]?.jsonPrimitive?.booleanOrNull != true || before <= 0) return null
        }
        return null
    }
}

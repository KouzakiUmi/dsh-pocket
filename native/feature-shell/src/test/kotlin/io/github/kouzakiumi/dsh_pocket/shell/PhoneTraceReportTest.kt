package io.github.kouzakiumi.dsh_pocket.shell

import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import io.github.kouzakiumi.dsh_pocket.phoneui.PhoneOperatorRequestLog
import kotlin.time.Duration
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class PhoneTraceReportTest {
    private val uuid = "ac079df0-aab0-4a9b-95f7-85628e82d333"
    private fun call(id: Int, tool: String, start: Int, end: Int) = mapOf(
        "call_id" to "private-$id", "tool" to tool, "start_ms" to start, "end_ms" to end,
        "user_wait_ms" to 40L, "outcome" to "success", "response_chars" to 80,
        "has_image" to false, "steps_truncated" to false, "text" to "private text",
        "steps" to listOf(mapOf("index" to 0, "waited_for" to "private", "target" to "private")),
    )
    private val trace = mapOf(
        "schema_version" to 1, "source" to "runtime_counter", "trace_id" to "$uuid-7", "task_id" to 7L,
        "session_id" to "private-session", "run_id" to "$uuid:1", "start_ms" to 100, "end_ms" to 500L,
        "completed" to true, "call_count" to 2L, "calls_truncated" to false, "waits_truncated" to false,
        "calls" to listOf(call(1, "tap", 100, 250), call(2, "screen", 200, 420)),
        "user_waits" to listOf(mapOf("start_ms" to 130, "end_ms" to 200), mapOf("start_ms" to 190, "end_ms" to 260)),
    )

    @Test fun independentIntervalsAreMergedAndOnlyAllowlistedCountersLeaveThePhone() {
        val json = PhoneTraceReport.from(trace).export()
        assertEquals(JsonPrimitive(400), json["elapsed_ms"])
        assertEquals(JsonPrimitive(130), json["user_wait_ms"])
        assertEquals(JsonPrimitive(190), json["phone_ms"])
        assertEquals(JsonPrimitive(80), json["model_engine_ms"])
        assertEquals(JsonNull, json["model_ms"])
        assertFalse(json.toString().contains("private"))
        assertTrue(json.getValue("metrics").jsonObject.values.all { it == JsonNull })
        assertEquals(JsonPrimitive("unknown"), json["model_scope"])
        assertEquals(JsonNull, PhoneTraceReport.from(trace + ("waits_truncated" to true)).export()["phone_ms"])
        val active = trace + mapOf("completed" to false, "end_ms" to null)
        assertEquals(JsonNull, PhoneTraceReport.from(active).export()["elapsed_ms"])
        assertNull(PhoneTraceReport.from(active).turn)
        assertTrue(runCatching { PhoneTraceReport.from(trace + ("end_ms" to 210)) }.isFailure)
        assertTrue(runCatching { PhoneTraceEntry.from(trace + ("trace_id" to "../$uuid-7")) }.isFailure)
    }

    @Test fun staleProcessAndStoredUntrustedModelRequestsCannotCreateAnOperatorReceipt() {
        val ledger = PhoneOperatorRequestLog("162177be-5b91-417d-bacd-49de3638f217") { 0L }
        assertNull(ledger.request(uuid, 7, uuid, 1))
        val forged = trace + ("model_requests" to listOf(mapOf("request_id" to "private")))
        val export = PhoneTraceReport.from(forged, ledger).export()
        assertTrue(export.getValue("model_requests").jsonArray.isEmpty())
        assertEquals(JsonPrimitive("unknown"), export["model_scope"])
        assertTrue(export.getValue("metrics").jsonObject.values.all { it == JsonNull })
    }

    private class History : DshCarrier {
        override var kind = "http"
        var live = true
        var loseLogin = false
        var gap = false
        var mismatch = false
        var calls = 0
        override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("No new subscription")
        override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
            calls++
            if (endpoint == "session/projections") {
                if (loseLogin) live = false
                return DshRpcResult.Ok(buildJsonObject { put("asOfSeq", 5) })
            }
            assertEquals("session/events", endpoint)
            val request = args.getValue("request").jsonObject
            assertEquals(JsonPrimitive(5), request["throughSeq"])
            val first = request["beforeSeq"] == null
            if (!first) assertEquals(JsonPrimitive(3), request["beforeSeq"])
            val rows = listOf("turn/start", "step/start", "assistant/message", "tool/call", "tool/call", "turn/end")
            val records = buildJsonArray {
                for (seq in (if (first) 3..5 else 0..2)) addJsonObject {
                    putJsonObject("event") {
                        put("seq", if (seq == 1 && gap) 0 else seq)
                        put("time", 100L + 10L * seq)
                        put("type", rows[seq])
                        putJsonObject("data") {
                            put("turn", 1)
                            put("step", 1)
                            put("content", "private")
                            if (seq == 3 || seq == 4) {
                                put("name", if (seq == 3 || mismatch) "mcp__phone__tap" else "mcp__phone__screen")
                                put("callId", if (seq == 3) "private-1" else "private-2")
                            }
                            if (seq == 2) putJsonObject("usage") {
                                putJsonObject("reported") {
                                    put("inputTokens", 100)
                                    put("cacheReadTokens", 40)
                                    put("cacheWriteTokens", 0)
                                    put("outputTokens", 15)
                                }
                            }
                        }
                    }
                }
            }
            return DshRpcResult.Ok(buildJsonObject { put("hasMore", first); put("records", records) })
        }
    }

    @Test fun onlyTheExactCompleteLocalTurnCanContributeAttempts(): Unit = runBlocking {
        val report = PhoneTraceReport.from(trace)
        val turn = checkNotNull(report.turn)
        val host = History()
        val source = PhoneTraceHistory(host) { host.live && it == "private-session" }
        val json = report.export(source.read(turn))
        assertEquals(3, host.calls)
        assertEquals(JsonPrimitive("engine_turn"), json["model_scope"])
        val observation = json.getValue("model_requests").jsonArray.single().jsonObject
        assertEquals(JsonPrimitive(140), observation["input_tokens"])
        assertEquals(JsonPrimitive(10), json["engine_model_ms"])
        assertFalse(json.toString().contains("private"))
        host.gap = true
        assertNull(source.read(turn))
        host.gap = false
        host.mismatch = true
        assertNull(source.read(turn))
        val before = host.calls
        host.kind = "relay"
        assertNull(source.read(turn))
        assertEquals(before, host.calls)
        host.kind = "http"
        host.loseLogin = true
        assertNull(source.read(turn))
        assertEquals(before + 1, host.calls)
    }
}

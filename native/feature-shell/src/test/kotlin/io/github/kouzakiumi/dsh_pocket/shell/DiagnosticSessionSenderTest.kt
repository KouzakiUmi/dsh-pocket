package io.github.kouzakiumi.dsh_pocket.shell

import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import kotlin.time.Duration
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class DiagnosticSessionSenderTest {
    private class FakeLogin : DshCarrier {
        override val kind = "fixture"
        var owner = true
        var createdPreset = DIAGNOSTIC_PRESET
        var projection = DIAGNOSTIC_PRESET
        var blocked: CompletableDeferred<Unit>? = null
        var premature = false
        var cancelled = false
        var closed = false
        val order = mutableListOf<String>()
        val entered = CompletableDeferred<Unit>()
        val stopped = CompletableDeferred<Unit>()
        private lateinit var receive: DshMuxFrameHandler
        private lateinit var stream: String

        override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
            order += endpoint
            val request = args.getValue("request").jsonObject
            if (endpoint != "session/create") assertEquals(JsonPrimitive("report"), request["sessionId"])
            return when (endpoint) {
                "session/create" -> {
                    assertEquals(setOf("cwd", "agentPreset"), request.keys)
                    assertEquals(JsonPrimitive("/root/workspace"), request["cwd"])
                    assertEquals(JsonPrimitive(DIAGNOSTIC_PRESET), request["agentPreset"])
                    DshRpcResult.Ok(buildJsonObject { put("sessionId", "report"); put("agentPreset", createdPreset) })
                }
                "session/projections" -> DshRpcResult.Ok(buildJsonObject {
                    putJsonObject("values") { put("agentPreset", projection) }
                })
                "session/rename" -> {
                    assertEquals(JsonPrimitive("Analysis"), request["title"])
                    DshRpcResult.Ok(buildJsonObject {})
                }
                "session/prompt" -> {
                    assertEquals(setOf("requestId", "sessionId", "mode", "content"), request.keys)
                    assertEquals(JsonPrimitive("facts"), request.getValue("content").jsonArray.single().jsonObject["text"])
                    entered.complete(Unit)
                    blocked?.await()
                    if (!closed) finish()
                    DshRpcResult.Ok(buildJsonObject { put("accepted", true) })
                }
                "session/cancel" -> {
                    stopped.complete(Unit)
                    DshRpcResult.Ok(buildJsonObject { put("accepted", true) })
                }
                else -> error("No approvals, global defaults or ordinary commands")
            }
        }

        private fun emit(value: JsonObject) = receive(buildJsonObject {
            put("streamId", stream)
            put("type", "item")
            put("value", value)
        })

        private fun finish() = emit(buildJsonObject {
            put("type", "event")
            putJsonObject("event") {
                put("type", "turn/end")
                putJsonObject("data") { putJsonObject("reason") { put("kind", "completed") } }
            }
        })

        override suspend fun openLink(options: DshMuxOptions) = object : DshMuxLink {
            override fun start(onFrame: DshMuxFrameHandler, onLost: DshMuxLossHandler) { receive = onFrame }
            override fun open(streamId: String, endpoint: String, payload: JsonObject) {
                order += endpoint
                assertEquals("session/follow", endpoint)
                val address = payload.getValue("args").jsonObject.getValue("request").jsonObject.getValue("address").jsonObject
                assertEquals(JsonPrimitive("report"), address["sessionId"])
                stream = streamId
                if (premature) finish() else emit(buildJsonObject {
                    put("type", "snapshot")
                    putJsonObject("header") { put("id", "report") }
                    putJsonArray("records") {}
                })
            }
            override fun cancel(streamId: String) { assertEquals(stream, streamId); cancelled = true }
            override fun endUplink(streamId: String) = error("No uplink")
            override fun sendItem(streamId: String, value: JsonElement?) = error("No uplink")
            override suspend fun close(code: Int, reason: String) { closed = true }
        }
    }

    private suspend fun FakeLogin.analyze(wait: Long = 1_000) {
        DiagnosticSessionSender(rpcWait = wait) { "Analysis" }.send(this, "facts", { owner }) {
            assertEquals("report", it)
            order += "stored"
        }
    }

    @Test fun independentNoToolsSessionRequiresSnapshotBeforeItsSinglePrompt() = runBlocking {
        val host = FakeLogin()
        host.analyze()
        assertEquals(listOf("session/create", "stored", "session/projections", "session/rename",
            "session/follow", "session/prompt"), host.order)
        assertTrue(host.closed && host.cancelled)
    }

    @Test fun rejectedPresetSubstitutionAndPrematureCompletionNeverFallBack() = runBlocking {
        val hosts = listOf(
            FakeLogin().apply { createdPreset = "ordinary" },
            FakeLogin().apply { projection = "ordinary" },
            FakeLogin().apply { premature = true },
        )
        for (host in hosts) {
            assertTrue(runCatching { host.analyze() }.isFailure)
            assertFalse("session/prompt" in host.order)
            assertFalse("session/cancel" in host.order)
        }
        assertEquals(listOf("session/create"), hosts[0].order)
        assertEquals("session/projections", hosts[1].order.last())
        assertTrue(hosts[2].closed)
    }

    @Test fun cancelWaitsForActualPromptSettlementAndOnlyUsesCapturedLogin() = runBlocking {
        val ack = CompletableDeferred<Unit>()
        val original = FakeLogin().apply { blocked = ack }
        val analysis = launch { original.analyze() }
        withTimeout(2_000) { original.entered.await() }
        original.owner = false
        analysis.cancel()
        yield()
        assertFalse("session/cancel" in original.order)
        ack.complete(Unit)
        analysis.join()
        assertEquals(1, original.order.count { it == "session/prompt" })
        assertEquals(1, original.order.count { it == "session/cancel" })
        assertTrue(original.closed)
    }

    @Test fun ambiguousTimeoutSchedulesOneLateStopAndNeverResends() = runBlocking {
        val ack = CompletableDeferred<Unit>()
        val host = FakeLogin().apply { blocked = ack }
        val result = runCatching { host.analyze(wait = 100) }
        assertTrue(result.exceptionOrNull() is DiagnosticCancellationFailed)
        assertFalse("session/cancel" in host.order)
        ack.complete(Unit)
        withTimeout(2_000) { host.stopped.await() }
        assertEquals(1, host.order.count { it == "session/cancel" })
        assertEquals(1, host.order.count { it == "session/prompt" })
    }
}

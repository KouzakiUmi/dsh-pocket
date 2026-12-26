package io.github.kouzakiumi.dsh_pocket.agent

import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import java.time.Instant
import kotlin.time.Duration
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class ChildPromptTest {
    private fun row(id: String, parent: String?, mode: String) = SessionSummary(
        id, Instant.EPOCH, false, false, true, parentSessionId = parent,
        origin = if (parent == null) null else "subagent",
        projections = SessionProjections(0, Json.parseToJsonElement(
            if (parent != null) """{"subagent":{"mode":"$mode"}}"""
            else """{"subagentCatalog":[{"id":"child","mode":"$mode"}]}""").jsonObject),
    )

    @Test fun modeAmbiguityAndParentChangesFailClosed() {
        val parent = row("root", null, "continuable")
        val child = row("child", "root", "continuable")
        assertTrue(confirmedChild("root", "child", listOf(parent, child)))
        assertFalse(confirmedChild("root", "child", listOf(parent)))
        assertFalse(confirmedChild("root", "child", listOf(parent, child, child)))
        assertFalse(confirmedChild("root", "child", listOf(parent, child.copy(parentSessionId = "elsewhere"))))
        assertFalse(confirmedChild("root", "child", listOf(parent, child.copy(origin = "session"))))
        for (mode in listOf("unknown", "one-shot", "external")) {
            assertFalse(confirmedChild("root", "child", listOf(parent, row("child", "root", mode))))
            assertFalse(confirmedChild("root", "child", listOf(row("root", null, mode), child)))
        }
    }

    @Test fun childOnlyRequestsStartAtAlphaFour() {
        for (version in listOf(null, "unknown", "0.2.2", "0.2.3-alpha.3")) assertFalse(promptByChild(version))
        for (version in listOf("0.2.3-alpha.4", "v0.2.3-alpha.10", "0.2.3-rc.1", "0.3.0+5")) {
            assertTrue(promptByChild(version))
        }
    }

    private class Host(override val hostVersion: String?) : DshCarrier {
        override val kind = "fixture"
        var onRead: () -> Unit = {}
        val prompts = mutableListOf<JsonObject>()
        var closed = false
        override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
            if (endpoint == "session/list") {
                onRead()
                return DshRpcResult.Ok(Json.parseToJsonElement("""{"items":[{"sessionId":"root"},
                    {"sessionId":"child","origin":"subagent","parentSessionId":"root",
                     "projections":{"values":{"subagent":{"mode":"continuable"}}}}]}"""))
            }
            check(endpoint == "subagents/prompt")
            prompts += args.getValue("request").jsonObject
            return DshRpcResult.Ok(JsonObject(emptyMap()))
        }
        override suspend fun openLink(options: DshMuxOptions) = object : DshMuxLink {
            lateinit var emit: DshMuxFrameHandler
            override fun start(onFrame: DshMuxFrameHandler, onLost: DshMuxLossHandler) { emit = onFrame }
            override fun open(streamId: String, endpoint: String, payload: JsonObject) {
                check(endpoint == "session/follow")
                val request = payload.getValue("args").jsonObject.getValue("request").jsonObject
                check("activate" !in request && request.getValue("address").jsonObject.text("kind") == "subagent")
                emit(buildJsonObject {
                    put("type", "item")
                    put("streamId", streamId)
                    put("value", Json.parseToJsonElement("""{"type":"snapshot","cursor":0,"records":[],
                        "header":{"id":"child","origin":"subagent","parentSession":"root"}}"""))
                })
            }
            override fun sendItem(streamId: String, value: JsonElement?) = error("unexpected uplink")
            override fun endUplink(streamId: String) = error("unexpected uplink")
            override fun cancel(streamId: String) {}
            override suspend fun close(code: Int, reason: String) { closed = true }
        }
    }

    @Test fun staleGrantAndSelectionChangeDuringRecheckCannotDispatch() = runBlocking {
        val host = Host(null)
        var current = true
        val visit = ChildVisit(host, "root", "child") { current }
        assertNull(visit.toggle(null))
        val ready = CompletableDeferred<Unit>()
        val job = launch { visit.watch().collect { ready.complete(Unit) } }
        withTimeout(5_000) { ready.await() }
        val grant = checkNotNull(visit.toggle(null))
        visit.toggle(grant)
        val fresh = checkNotNull(visit.toggle(null))
        val draft = ChildInput("message", emptyList(), PromptMode.QUEUE)
        assertFalse(visit.submit(grant, draft) { true })
        host.onRead = { current = false }
        assertFalse(visit.submit(fresh, draft) { true })
        assertTrue(host.prompts.isEmpty())
        job.cancelAndJoin()
        assertTrue(host.closed)
        assertFalse(visit.live())
    }

    @Test fun promptUsesExactAddressRequestAndDeliveryWithoutMainSessionFallback() = runBlocking {
        for (version in listOf("0.2.2", "0.3.0")) {
            val host = Host(version)
            val visit = ChildVisit(host, "root", "child") { true }
            val ready = CompletableDeferred<Unit>()
            val job = launch { visit.watch().collect { ready.complete(Unit) } }
            withTimeout(5_000) { ready.await() }
            val grant = checkNotNull(visit.toggle(null))
            val draft = ChildInput("message", listOf(PromptImage("image/png", "YQ==")), PromptMode.STEER, "request")
            assertTrue(visit.submit(grant, draft) { true })
            val request = host.prompts.single()
            assertEquals("child", request.text("childSessionId"))
            assertEquals("request", request.text("requestId"))
            assertEquals("steer", request.text("delivery"))
            assertEquals("root".takeIf { version == "0.2.2" }, request.text("parentSessionId"))
            assertEquals("continuable".takeIf { version == "0.2.2" }, request.text("mode"))
            assertEquals("YQ==", request.getValue("content").jsonArray.last().jsonObject.text("data"))
            job.cancelAndJoin()
        }
    }
}

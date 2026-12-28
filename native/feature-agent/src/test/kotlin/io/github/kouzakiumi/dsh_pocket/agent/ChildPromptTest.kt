package io.github.kouzakiumi.dsh_pocket.agent

import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.ModelSelection
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.time.Duration
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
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
        assertTrue(confirmedChild("root", "child", listOf(row("root", null, "unknown"), child), forModel = true))
        assertFalse(confirmedChild("root", "child", listOf(row("root", null, "one-shot"), child), forModel = true))
        assertFalse(confirmedChild("root", "child", listOf(parent, row("child", "elsewhere", "continuable")), forModel = true))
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
        val selections = mutableListOf<JsonObject>()
        var receipt = """{"selected":{"provider":"p","model":"m","reasoningEffort":"high"}}"""
        val stops = mutableListOf<Pair<String, JsonObject>>()
        val pages = CopyOnWriteArrayList<JsonObject>()
        var stopFailure: Exception? = null
        var page = """{"records":[{"event":{"type":"turn/start","seq":2,"data":{}}}],"hasMore":true}"""
        var tail = """"cursor":0,"records":[]"""
        lateinit var emit: (String) -> Unit
        var closed = false
        override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
            if (endpoint == "subagents/selectModelByUser") {
                selections += args
                return DshRpcResult.Ok(Json.parseToJsonElement(receipt))
            }
            if (endpoint == "session/events") {
                pages += args.getValue("request").jsonObject
                return DshRpcResult.Ok(Json.parseToJsonElement(page))
            }
            if (endpoint.startsWith("subagents/interrupt")) {
                stops += endpoint to args
                if (endpoint.endsWith("Parent")) stopFailure?.let { throw it }
                return DshRpcResult.Ok(JsonObject(emptyMap()))
            }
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
                this@Host.emit = { frame ->
                    emit(buildJsonObject {
                        put("type", "item")
                        put("streamId", streamId)
                        put("value", Json.parseToJsonElement(frame))
                    })
                }
                this@Host.emit("""{"type":"snapshot",$tail,
                        "header":{"id":"child","origin":"subagent","parentSession":"root"}}""")
            }
            override fun sendItem(streamId: String, value: JsonElement?) = error("unexpected uplink")
            override fun endUplink(streamId: String) = error("unexpected uplink")
            override fun cancel(streamId: String) {}
            override suspend fun close(code: Int, reason: String) { closed = true }
        }
    }

    @Test(timeout = 10_000) fun childModelRequiresAnOwnedContinuableVisitAndARealReceipt(): Unit = runBlocking {
        for (version in listOf(null, "0.2.3-alpha.2", "0.2.3-alpha.3", "0.4.0-rc.1")) {
            val host = Host(version)
            var current = true
            val visit = ChildVisit(host, "root", "child") { current }
            val ready = CompletableDeferred<Unit>()
            val job = launch { visit.watch().collect { ready.complete(Unit) } }
            try {
                ready.await()
                val choice = ModelSelection("p", "m", "high")
                if (version == "0.2.3-alpha.2") {
                    assertFalse(visit.canSelectModel)
                    assertTrue(runCatching { visit.selectModel(choice) }.isFailure)
                    assertTrue(host.selections.isEmpty())
                    continue
                }
                assertEquals(choice, visit.selectModel(choice))
                assertEquals(Json.parseToJsonElement("""{"request":{"childSessionId":"child","provider":"p",
                    "model":"m","reasoningEffort":"high"}}"""), host.selections.single())
                host.receipt = "{}"
                assertTrue(runCatching { visit.selectModel(choice) }.exceptionOrNull() is DshProtocolException)
                host.onRead = { current = false }
                assertTrue(runCatching { visit.selectModel(choice) }.isFailure)
                assertEquals(2, host.selections.size)
                assertTrue(host.prompts.isEmpty())
            } finally {
                job.cancelAndJoin()
            }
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

    @Test fun anOldDeliveryChoiceCannotSendIntoTheNextChildTurn() = runBlocking {
        val host = Host("0.3.0").apply {
            tail = """"cursor":0,"records":[{"event":{"type":"turn/start","seq":0,"data":{}}}]"""
        }
        val visit = ChildVisit(host, "root", "child") { true }
        val frames = Channel<ChildScreenState>(8)
        val job = launch { visit.watch().collect { frames.send(it) } }
        try {
            val first = requireNotNull(withTimeout(5_000) { frames.receive() }.inputTurn)
            val grant = requireNotNull(visit.toggle(null))
            assertTrue(visit.ownsTurn(first))
            host.emit("""{"type":"event","event":{"type":"turn/end","seq":1,"data":{}}}""")
            assertNull(withTimeout(5_000) { frames.receive() }.inputTurn)
            host.emit("""{"type":"event","event":{"type":"turn/start","seq":2,"data":{}}}""")
            val next = requireNotNull(withTimeout(5_000) { frames.receive() }.inputTurn)
            assertFalse(visit.ownsTurn(first))
            assertTrue(visit.ownsTurn(next))
            val input = ChildInput("wait", emptyList(), PromptMode.QUEUE)
            assertFalse(visit.submit(grant, input) { visit.ownsTurn(first) })
            assertTrue(host.prompts.isEmpty())
            assertTrue(visit.submit(grant, input) { visit.ownsTurn(next) })
            assertEquals("queue", host.prompts.single().text("delivery"))
        } finally {
            job.cancelAndJoin()
        }
    }

    @Test fun prefixAndLiveReceiptsUseOnePassiveChildFollow() = runBlocking {
        val host = Host("0.3.0").apply {
            tail = """"cursor":3,"records":[{"event":{"type":"user/message","seq":3,
                "data":{"role":"user","source":{"kind":"agent-message","rpcId":"other"}}}}],"hasMore":true,
                "projections":{"values":{"inbox":{"next-step":[{"source":{"kind":"user","rpcId":"queued"}}]}}}"""
        }
        val visit = ChildVisit(host, "root", "child") { true }
        val frames = Channel<ChildScreenState>(8)
        val job = launch { visit.watch().collect { frames.send(it) } }
        try {
            val first = withTimeout(5_000) { frames.receive() }
            assertEquals(setOf("queued"), first.received)
            val window = checkNotNull(first.window)
            assertEquals(ChildWindow(3, 3), window)
            host.emit("""{"type":"event","event":{"type":"user/message","seq":4,
                "data":{"role":"user","source":{"kind":"user","rpcId":"mine"}}}}""")
            visit.loadOlder(window)
            assertEquals(setOf("queued", "mine"), withTimeout(5_000) { frames.receive() }.received)
            val extended = withTimeout(5_000) { frames.receive() }
            assertEquals(ChildWindow(2, 4), extended.window)
            assertTrue("mine" in extended.received)
            val request = host.pages.single()
            assertEquals("root", request.getValue("address").jsonObject.text("parentSessionId"))
            assertEquals("child", request.getValue("address").jsonObject.text("childSessionId"))
            assertEquals("3", request["beforeSeq"].toString())
            assertEquals("3", request["throughSeq"].toString())
            assertEquals("500", request["maxMessages"].toString())
            assertEquals("50", request.getValue("turnWindow").jsonObject["minMessages"].toString())
            assertEquals("2", request.getValue("turnWindow").jsonObject["minTurns"].toString())
        } finally {
            job.cancelAndJoin()
        }
    }

    @Test fun oldPagesRejectGapsOverlapsAndRetiredReads() = runBlocking {
        val host = Host(null)
        val target = ChildWindow(3, 4)
        for (seq in listOf(-1, 1, 3, 4)) {
            host.page = """{"records":[{"event":{"type":"turn/start","seq":$seq}}]}"""
            assertTrue(runCatching { childPage(host, "root", "child", "one-shot", target) { true } }.isFailure)
        }
        host.page = """{"records":[{"event":{"type":"turn/start","seq":2}}],"hasMore":false}"""
        var calls = 0
        assertTrue(runCatching { childPage(host, "root", "child", "one-shot", target) { ++calls < 2 } }.isFailure)
        val value = childPage(host, "root", "child", "one-shot", target) { true }
        assertEquals(2, value.events.single().seq)
        assertEquals("one-shot", host.pages.last().getValue("address").jsonObject.text("mode"))
    }

    @Test fun explicitStopNeverGrantsAndOnlyAnAbsentEndpointGetsASecondAttempt() = runBlocking {
        for (error in listOf(DshHttpException(404, "absent"), DshTransportException("lost"),
            DshHttpException(403, "denied"), DshRemoteException("gateway/invocation-unavailable", "other"))) {
            val host = Host("0.3.0").apply {
                stopFailure = error
                tail = """"cursor":0,"records":[{"event":{"type":"turn/start","seq":0,"data":{}}}]"""
            }
            val visit = ChildVisit(host, "root", "child") { true }
            val ready = CompletableDeferred<Unit>()
            val job = launch { visit.watch().collect { ready.complete(Unit) } }
            try {
                withTimeout(5_000) { ready.await() }
                assertFalse(visit.submit(null, ChildInput("blocked", emptyList(), PromptMode.STEER)) { true })
                val result = runCatching { visit.submit(null, null) { true } }
                if (error is DshHttpException && error.statusCode == 404) {
                    assertTrue(result.getOrThrow())
                    assertEquals("subagents/interruptByUser", host.stops.last().first)
                    assertEquals(setOf("childSessionId"), host.stops.last().second.keys)
                } else {
                    assertTrue(result.isFailure)
                    assertEquals(1, host.stops.size)
                }
                assertEquals("root", host.stops.first().second.text("parentSessionId"))
                assertTrue(host.prompts.isEmpty())
            } finally {
                job.cancelAndJoin()
            }
        }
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

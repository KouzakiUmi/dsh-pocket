package io.github.kouzakiumi.dsh_pocket.terminal

import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrierLostException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshMuxFrameHandler
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshMuxLink
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshMuxLossHandler
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshMuxOptions
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRemoteException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRpcResult
import kotlin.time.Duration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** An in-memory Host. No process, shell or socket is touched. */
private class FakeCarrier(override val supportsUplink: Boolean = true) : DshCarrier {
    override val kind = "fake"
    val calls = mutableListOf<Pair<String, JsonObject>>()
    var listed = """[{"id":"t1","title":"bash","cols":80,"rows":24}]"""
    var suspendWrite: CompletableDeferred<Unit>? = null
    var createError: DshRemoteException? = null
    val links = mutableListOf<Link>()

    class Link : DshMuxLink {
        lateinit var onFrame: DshMuxFrameHandler
        lateinit var onLost: DshMuxLossHandler
        val opened = mutableListOf<Pair<String, String>>()
        val payloads = mutableListOf<JsonObject>()
        val sent = mutableListOf<JsonObject>()
        val cancelled = mutableListOf<String>()

        override fun start(onFrame: DshMuxFrameHandler, onLost: DshMuxLossHandler) {
            this.onFrame = onFrame
            this.onLost = onLost
        }

        override fun open(streamId: String, endpoint: String, payload: JsonObject) {
            opened.add(streamId to endpoint)
            payloads.add(payload)
        }

        override fun sendItem(streamId: String, value: JsonElement?) {
            sent.add(value as JsonObject)
        }

        override fun endUplink(streamId: String) = Unit
        override fun cancel(streamId: String) {
            cancelled.add(streamId)
        }

        override suspend fun close(code: Int, reason: String) = Unit

        /** Delivers [value] to the newest stream of [endpoint]. */
        fun item(endpoint: String, value: String) = onFrame(
            buildJsonObject {
                put("type", "item")
                put("streamId", opened.last { it.second == endpoint }.first)
                put("value", Json.parseToJsonElement(value))
            },
        )
    }

    override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
        calls.add(endpoint to args)
        if (endpoint.endsWith("/write")) suspendWrite?.await()
        if (endpoint.endsWith("/create")) createError?.let { return DshRpcResult.Error(it) }
        val reply = when {
            endpoint.endsWith("/list") -> listed
            endpoint.endsWith("/create") -> """{"id":"new","title":"sh","cols":80,"rows":24}"""
            else -> "{}"
        }
        return DshRpcResult.Ok(Json.parseToJsonElement(reply))
    }

    override suspend fun openLink(options: DshMuxOptions): DshMuxLink = Link().also { links.add(it) }
}

class TerminalControllerTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined + SupervisorJob())
    private lateinit var carrier: FakeCarrier
    private lateinit var controller: TerminalController

    @After fun tearDown() = controller.shutdown()

    private fun start(uplink: Boolean = true, setup: FakeCarrier.() -> Unit = {}) {
        carrier = FakeCarrier(uplink).apply(setup)
        controller = TerminalController(TerminalApi(carrier), "session", scope) { "new" }
        controller.load()
    }

    private val link get() = carrier.links.last()
    private val tab get() = controller.state.value.current!!
    private fun calls(endpoint: String) = carrier.calls.filter { it.first == endpoint }

    private fun snapshot(screen: String = "$ ", controllerId: String? = null) =
        """{"type":"snapshot","sequence":0,"screen":"$screen","writable":true,
            "info":{"id":"t1","title":"bash","cols":80,"rows":24${controllerId?.let { ""","controllerId":"$it"""" }.orEmpty()}}}"""

    private fun attach() {
        link.item("terminal/retain", """{"type":"retained"}""")
        link.item("terminal/attach", snapshot())
    }

    @Test fun listedTerminalsAreHeldAndTheFirstAttaches() {
        start()
        assertEquals(TerminalPhase.CONNECTING, tab.phase)
        assertEquals(listOf("terminal/retain"), link.opened.map { it.second })
        attach()
        assertEquals(TerminalPhase.LIVE, tab.phase)
        assertEquals("$", controller.state.value.lines.first().text.trim())
        assertTrue(controller.input("ls\r"))
        assertEquals("ls\r", link.sent.last().text("data"))
        assertTrue(calls("terminal/create").isEmpty())
    }

    @Test fun anEmptyListStartsOneTerminal() {
        start { listed = "[]" }
        assertEquals("new", tab.id)
        assertEquals(1, calls("terminal/create").size)
    }

    @Test fun aLimitLeavesAFailedTabThatRetriesTheSameId() {
        start {
            listed = "[]"
            createError = DshRemoteException("terminal/limit-reached", "full")
        }
        assertEquals(TerminalPhase.FAILED to TerminalFailure.LIMIT, tab.phase to tab.failure)
        carrier.createError = null
        controller.reconnect()
        val ids = calls("terminal/create").map { (it.second["request"] as JsonObject).text("id") }
        assertEquals(listOf("new", "new"), ids)
    }

    @Test fun aLostLinkNeverReplaysInput() {
        start()
        attach()
        controller.input("make deploy\r")
        val old = link
        old.onLost(DshCarrierLostException("gone"), null)
        assertEquals(TerminalPhase.DISCONNECTED, tab.phase)
        assertFalse(controller.input("lost\r"))
        controller.reconnect()
        attach()
        assertEquals(TerminalPhase.LIVE, tab.phase)
        assertTrue(link !== old && link.sent.isEmpty())
    }

    @Test fun closingEndsTheTerminalOnTheHost() {
        start()
        attach()
        controller.closeTerminal("t1")
        assertEquals("t1", calls("terminal/close").single().second.text("id"))
        assertTrue(controller.state.value.tabs.isEmpty())
        assertEquals(2, link.cancelled.size)
    }

    @Test fun anAgentTerminalIsNotTouchedUntilThePersonTypes() {
        start { listed = """[{"id":"t1","origin":"agent","control":"agent"}]""" }
        link.item("terminal/retain", """{"type":"retained"}""")
        link.item(
            "terminal/attach",
            """{"type":"snapshot","sequence":0,"screen":"","writable":true,
                "info":{"id":"t1","origin":"agent","control":"agent","cols":100,"rows":30}}""",
        )
        controller.resize(40, 20)
        link.item("terminal/attach", """{"type":"output","sequence":1,"data":"\u001b[6n"}""")
        assertTrue(link.sent.isEmpty())
    }

    @Test fun withoutAnUplinkInputGoesAsSingleCalls() {
        start(uplink = false)
        link.item("terminal/retain", """{"type":"retained"}""")
        val id = link.payloads.last().text("attachmentId")!!
        link.item("terminal/follow", snapshot(controllerId = id))
        assertEquals(TerminalPhase.LIVE, tab.phase)
        controller.input("pwd\r")
        assertEquals("pwd\r", calls("terminal/write").single().second.text("data"))
        assertTrue(tab.writable)
    }

    @Test fun followDropsWritesQueuedBehindAnUnfinishedCallWhenControlChanges() {
        val gate = CompletableDeferred<Unit>()
        start(uplink = false) { suspendWrite = gate }
        link.item("terminal/retain", """{"type":"retained"}""")
        val id = link.payloads.last().text("attachmentId")!!
        link.item("terminal/follow", snapshot(controllerId = id))
        controller.input("first")
        controller.input("stale")
        for (owner in listOf("other", id)) {
            link.item("terminal/follow", """{"type":"state","info":{"id":"t1","controllerId":"$owner"}}""")
        }
        gate.complete(Unit)
        assertEquals(listOf("first"), calls("terminal/write").map { it.second.text("data") })
    }
}

package io.github.kouzakiumi.dsh_pocket.nativeclient

import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class CarrierSessionTest {
    private class Link : DshMuxLink {
        private lateinit var frame: DshMuxFrameHandler
        private lateinit var lost: DshMuxLossHandler
        val requests = CopyOnWriteArrayList<String>()
        val streams = Channel<Pair<String, String>>(Channel.UNLIMITED)
        val closed = CompletableDeferred<Unit>()
        override fun start(onFrame: DshMuxFrameHandler, onLost: DshMuxLossHandler) {
            frame = onFrame
            lost = onLost
        }
        override fun open(streamId: String, endpoint: String, payload: JsonObject) {
            check(payload["args"] is JsonObject)
            if (endpoint == "session/follow") {
                check(payload.getValue("args").jsonObject.getValue("request").jsonObject
                    .getValue("address").jsonObject["sessionId"] == JsonPrimitive("s"))
            }
            requests += endpoint
            streams.trySend(endpoint to streamId)
        }
        override fun sendItem(streamId: String, value: JsonElement?) = error("no uplink")
        override fun endUplink(streamId: String) = error("no uplink")
        override fun cancel(streamId: String) = Unit
        override suspend fun close(code: Int, reason: String) { closed.complete(Unit) }
        fun fail() = lost(DshCarrierLostException("fixture"), null)
        fun send(id: String, json: String) = frame(buildJsonObject {
            put("type", "item")
            put("streamId", id)
            put("value", Json.parseToJsonElement(json))
        })
        suspend fun ready(client: String): String {
            val (endpoint, id) = streams.receive()
            assertEquals("\$events", endpoint)
            send(id, """{"type":"ready","clientId":"$client"}""")
            val (method, follow) = streams.receive()
            assertEquals("session/follow", method)
            send(follow, """{"type":"snapshot","header":{"id":"s"},"cursor":2,"hasMore":true,"records":[
                {"event":{"type":"user/message","seq":2,"time":5,"data":{"role":"user","source":{"kind":"user"},
                 "content":[{"type":"text","text":"later"}]}}}]}""")
            return id
        }
        fun ask(id: String) = send(id, """{"type":"waterfall","eventId":"same","agentId":"s",
            "event":"approval/request","request":{"toolName":"test"}}""")
    }

    private class Host : DshCarrier {
        override val kind = "fixture"
        val links = Channel<Link>(Channel.UNLIMITED)
        val calls = CopyOnWriteArrayList<Pair<String, JsonObject>>()
        val closed = AtomicInteger()
        var denied: String? = null
        var answer: suspend (String) -> DshRpcResult = { DshRpcResult.Ok(null) }
        override suspend fun openLink(options: DshMuxOptions): Link = Link().also { links.send(it) }
        override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
            calls += endpoint to args
            return answer(endpoint)
        }
        override fun allowsEndpoint(endpoint: String) = endpoint != denied
        override suspend fun close() { closed.incrementAndGet() }
    }

    @Test fun onlyMissingEventsCanReadTheLegacyWindowAndOnlyWhileOwned(): Unit = runBlocking {
        val args = buildJsonObject { putJsonObject("request") { put("throughSeq", 7) } }
        val host = Host()
        var live = true
        fun absent(endpoint: String) = DshRpcResult.Error(DshRemoteException("gateway/invocation-unavailable",
            "missing", buildJsonObject { put("endpoint", endpoint) }))
        host.answer = { if (it == "session/events") absent(it) else DshRpcResult.Ok(null) }
        assertTrue(host.sessionEvents(args) is DshRpcResult.Ok)
        assertEquals(listOf("session/events" to args, "session/page" to args), host.calls)
        host.calls.clear()
        host.answer = { absent("other") }
        assertTrue(host.sessionEvents(args) is DshRpcResult.Error)
        host.answer = { throw DshHttpException(403, "denied") }
        assertTrue(runCatching { host.sessionEvents(args) }.exceptionOrNull() is DshHttpException)
        host.answer = { live = false; throw DshHttpException(404, "absent") }
        assertTrue(runCatching { host.sessionEvents(args) { live } }.exceptionOrNull() is DshClosedException)
        assertEquals(List(3) { "session/events" to args }, host.calls)
    }

    private fun scenario(block: suspend CoroutineScope.(Host, NativeChatSession) -> Unit) = runBlocking {
        withTimeout(8_000) {
            val host = Host()
            NativeChatSession("s", host, 9) { it == "s" }.use { chat -> block(host, chat) }
            assertEquals(0, host.closed.get())
        }
    }

    @Test fun oneLinkFeedsLiveHistoryReceiptsAndApprovalWithoutAnHttpEndpoint() = scenario { host, chat ->
        val link = host.links.receive()
        val events = link.ready("first")
        val actions = checkNotNull(chat.state.first { it.actions != null }.actions)
        link.ask(events)
        val ticket = actions.pending.first { it.isNotEmpty() }.single()
        host.answer = { method ->
            DshRpcResult.Ok(when (method) {
                "session/events" -> Json.parseToJsonElement("""{"hasMore":false,"records":[{"event":{
                    "seq":1,"time":4,"type":"user/message","data":{"role":"user","source":{"kind":"user"},
                    "content":[{"type":"text","text":"earlier"}]}}}]}""")
                "fileUploads/upload" -> buildJsonObject { put("receiptId", "r") }
                else -> null
            })
        }
        assertTrue(chat.loadEarlier(actions, 2))
        assertEquals(listOf("earlier", "later"), chat.state.value.items.map { (it as UserChatItem).text })
        assertEquals("r", actions.commands.stageFile("test.txt", byteArrayOf(7)))
        actions.respond(ticket, HostOutcome.AllowOnce)
        assertTrue(runCatching { actions.respond(ticket, HostOutcome.AllowOnce) }.isFailure)
        assertEquals(listOf("session/events", "fileUploads/upload", "\$events/result"), host.calls.map { it.first })
        assertEquals(JsonPrimitive("first"), host.calls.last().second["clientId"])
        assertEquals(1, link.requests.count { it == "session/follow" })
        chat.close()
        link.closed.await()
    }

    @Test fun failedLinkRetiresApprovalAndLateItemsWithSameIds() = scenario { host, chat ->
        val first = host.links.receive()
        val oldId = first.ready("one")
        first.ask(oldId)
        val old = checkNotNull(chat.state.first { it.actions != null }.actions)
        val ticket = old.pending.first { it.isNotEmpty() }.single()
        first.fail()
        first.closed.await()
        val replacement = host.links.receive()
        val id = replacement.ready("two")
        val actions = checkNotNull(chat.state.first { it.actions != null && it.actions !== old }.actions)
        first.ask(oldId)
        replacement.ask(id)
        val pending = actions.pending.first { it.isNotEmpty() }.single()
        assertTrue(runCatching { actions.respond(ticket, HostOutcome.AllowOnce) }.isFailure)
        assertTrue(runCatching { old.commands.cancel() }.isFailure)
        actions.respond(pending, HostOutcome.AllowOnce)
        assertEquals(JsonPrimitive("two"), host.calls.single().second["clientId"])
    }

    @Test fun retiringACarrierCommandCancelsItWithoutReplay() = scenario { host, chat ->
        val link = host.links.receive()
        link.ready("one")
        val actions = checkNotNull(chat.state.first { it.actions != null }.actions)
        val sent = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        host.answer = {
            sent.complete(Unit)
            try { awaitCancellation() } finally { cancelled.complete(Unit) }
        }
        val command = async { runCatching { actions.commands.cancel() } }
        sent.await()
        chat.foreground(false)
        cancelled.await()
        assertTrue(command.await().exceptionOrNull() is RetiredSessionOperation)
        assertEquals(listOf("session/cancel"), host.calls.map { it.first })
        assertNull(chat.state.value.actions)
    }

    @Test fun missingFollowOrDeniedWritesDoNotDispatch() {
        val absent = Host().apply { denied = "session/follow" }
        assertThrows(IllegalArgumentException::class.java) { NativeChatSession("s", absent) { true } }
        assertTrue(absent.links.tryReceive().isFailure)
        scenario { host, chat ->
            val link = host.links.receive()
            link.ready("one")
            val actions = checkNotNull(chat.state.first { it.actions != null }.actions)
            host.denied = "session/cancel"
            assertTrue(runCatching { actions.commands.cancel() }.exceptionOrNull() is DshCarrierRefusedException)
            assertTrue(host.calls.isEmpty())
        }
    }

    @Test fun carrierFramesPreserveNullsNumbersAndStringsAndBoundNesting() {
        val value = Json.parseToJsonElement("""{"id":"0001","seq":2147483649,"null":null,"flag":true}""")
        val objectValue = value.toWireValue() as JSONObject
        assertEquals("0001", objectValue.get("id"))
        assertEquals(2147483649L, objectValue.get("seq"))
        assertSame(JSONObject.NULL, objectValue.get("null"))
        assertEquals(true, objectValue.get("flag"))
        val nested = (1..130).fold(JsonNull as JsonElement) { inner, _ -> JsonArray(listOf(inner)) }
        assertThrows(IllegalArgumentException::class.java) { nested.toWireValue() }
    }
}

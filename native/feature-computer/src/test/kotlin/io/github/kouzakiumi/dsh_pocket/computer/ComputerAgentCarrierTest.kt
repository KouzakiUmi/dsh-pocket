package io.github.kouzakiumi.dsh_pocket.computer

import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentOperations
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentPush
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentSocketChannel
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshClosedException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshMuxLink
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshMuxOptions
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRemoteException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRpcResult
import java.net.InetAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlin.time.Duration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private class AgentForward(override val agentsPort: Int, override val hasDsh: Boolean = false) : ComputerForward {
    override val id = "synthetic"
    override val localPort = agentsPort
    override val remotePort = agentsPort
    override val agentsCookie = "dsh-go-agents-auth=fixture"
    override val cookie = if (hasDsh) "dsh-auth-49111=other" else agentsCookie
    override val lost = MutableStateFlow(false)
    override fun current() = !lost.value
    override suspend fun close() { lost.value = true }
}

private class SeatDsh : DshCarrier {
    override val kind = "test"
    var closed = false
    val calls = CopyOnWriteArrayList<String>()
    override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("Unexpected DSH watch")
    override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
        calls += endpoint
        return DshRpcResult.Ok(JsonObject(emptyMap()))
    }
    override suspend fun close() { closed = true }
}

private fun MockWebServer.serveAgent(
    receive: (WebSocket, JsonElement) -> Unit,
) {
    enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            webSocket.send("""{"op":"ready","v":1}""")
        }
        override fun onMessage(webSocket: WebSocket, text: String) {
            receive(webSocket, Json.parseToJsonElement(text))
        }
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(code, reason)
        }
    }))
}

private fun WebSocket.reply(request: JsonElement, result: String) {
    send("""{"id":${request.jsonObject.getValue("id")},"ok":true,"result":$result}""")
}

private fun MockWebServer.agentRequest(path: String) = checkNotNull(takeRequest(3, TimeUnit.SECONDS)).also {
    assertEquals(path, it.requestUrl?.encodedPath)
    assertEquals("dsh-go-agents-auth=fixture", it.getHeader("Cookie"))
    assertNull(it.getHeader("Origin"))
    assertEquals("GET", it.method)
}

class ComputerAgentCarrierTest {
    private val root = "/dsh-go/v1/agent-backends"

    private fun server() = MockWebServer().apply { start(InetAddress.getByName("127.0.0.1"), 0) }

    @Test(timeout = 15_000) fun restDirectoryAndBinaryImagesUseTheAgentCookieOnly(): Unit = runBlocking {
        server().use { server ->
            val forward = AgentForward(server.port, hasDsh = true)
            val dsh = SeatDsh()
            val carrier = forward.agentCarrier(dsh)
            val channel = AgentSocketChannel(carrier)
            try {
                val ops = AgentOperations(channel)
                server.enqueue(MockResponse().setBody("""{"v":1,"backends":[{"id":"sample"}],"live":[]}"""))
                assertEquals("sample", ops.list("en", refresh = true).backends.single().id)
                val directory = checkNotNull(server.agentRequest(root).requestUrl)
                assertEquals("en", directory.queryParameter("lang"))
                assertEquals("1", directory.queryParameter("refresh"))
                server.enqueue(MockResponse().setBody("""{"v":1,"sessions":[]}"""))
                assertTrue(ops.sessions("acp:sample", "/a/b & c", "zh").isEmpty())
                val saved = checkNotNull(server.agentRequest("$root/sessions").requestUrl)
                assertEquals("acp:sample", saved.queryParameter("backend"))
                assertEquals("/a/b & c", saved.queryParameter("cwd"))
                server.enqueue(MockResponse().setBody("image"))
                assertArrayEquals("image".toByteArray(), channel.image("sample/s", "i & 1"))
                val image = checkNotNull(server.agentRequest("$root/image").requestUrl)
                assertEquals("sample/s", image.queryParameter("key"))
                assertEquals("i & 1", image.queryParameter("id"))
                assertTrue(carrier.call("session/cancel") is DshRpcResult.Ok)
                assertTrue(carrier.call("session/prompt") is DshRpcResult.Error)
                assertEquals(listOf("session/cancel"), dsh.calls)
                assertEquals(3, server.requestCount)
            } finally {
                channel.close()
                carrier.close()
            }
            assertFalse(dsh.closed)
            assertTrue(forward.current())
        }
    }

    @Test(timeout = 15_000) fun agentOnlyChannelsAndAttachmentsPreserveSnapshotBeforePush(): Unit = runBlocking {
        server().use { server ->
            val dsh = SeatDsh()
            val carrier = AgentForward(server.port).agentCarrier(dsh)
            val channel = AgentSocketChannel(carrier)
            val seen = CopyOnWriteArrayList<JsonObject>()
            server.serveAgent { socket, msg ->
                seen.add(msg.jsonObject)
                when (msg.jsonObject.text("op")) {
                    "channels" -> socket.reply(msg, """{"channels":[{"name":"Remote"}]}""")
                    "open" -> socket.reply(msg, """{"key":"agent/s"}""")
                    else -> socket.send("""{"id":${msg.jsonObject["id"]},"ok":false,"error":{"code":"unknown-op"}}""")
                }
            }
            server.serveAgent { socket, msg ->
                seen.add(msg.jsonObject)
                socket.reply(msg, """{"key":"agent/s","instanceId":"i","replayMore":true,"events":[{"type":"snapshot"}]}""")
                socket.send("""{"op":"events","key":"agent/s","instanceId":"i","replayMore":false,"events":[{"type":"tail"}]}""")
                socket.send("""{"op":"events","key":"other","events":[{"type":"wrong"}]}""")
                socket.send("""{"op":"events","key":"agent/s","events":[{"type":"new"}]}""")
            }
            try {
                assertFalse(carrier.allowsEndpoint("session/cancel"))
                assertTrue(carrier.call("session/cancel") is DshRpcResult.Error)
                assertTrue(dsh.calls.isEmpty())
                val events = async(start = CoroutineStart.UNDISPATCHED) {
                    withTimeout(6_000) { channel.pushes.first { it is AgentPush.Events } as AgentPush.Events }
                }
                val channels = channel.request("channels", buildJsonObject {})
                assertTrue(channels.toString().contains("Remote"))
                val first = AgentOperations(channel).create("agent")
                assertEquals(listOf("snapshot", "tail"), first.events.map { it.text("type") })
                assertEquals("new", events.await().events.single().text("type"))
                AgentOperations(channel).detach("agent/s")
                val failure = runCatching { channel.request("unsupported", buildJsonObject {}) }.exceptionOrNull()
                assertEquals("agent-backends/unknown-op", (failure as DshRemoteException).code)
                assertEquals(listOf("channels", "open", "attach", "unsupported"), seen.map { it.text("op") })
                assertEquals(true, seen[1].flag("feed"))
                assertEquals("agent/s", seen[2].text("key"))
                assertEquals(true, seen[2].flag("replayChunks"))
                repeat(2) { server.agentRequest("$root/channel") }
                assertEquals(2, server.requestCount)
            } finally {
                channel.close()
                carrier.close()
            }
        }
    }

    @Test(timeout = 15_000) fun hiveArraysUseTheSocketThatOwnsTheirNode(): Unit = runBlocking {
        server().use { server ->
            val carrier = AgentForward(server.port).agentCarrier()
            val channel = AgentSocketChannel(carrier)
            val node = CompletableDeferred<String>()
            val received = CompletableDeferred<JsonElement>()
            val hostFrame = Json.parseToJsonElement("""["data",5,"entry"]""")
            val phoneFrame = Json.parseToJsonElement("""["open",5,"host/hive"]""")
            server.serveAgent { socket, msg ->
                if (msg is JsonArray) received.complete(msg)
                else {
                    node.complete(msg.jsonObject.text("node").orEmpty())
                    socket.reply(msg, """{"node":"host","v":1}""")
                    socket.send(hostFrame.toString())
                }
            }
            try {
                val incoming = CompletableDeferred<JsonElement>()
                val feed = checkNotNull(channel.link("phone", { incoming.complete(it) }))
                assertEquals("phone", node.await())
                assertEquals("host", feed.host)
                assertEquals(hostFrame, incoming.await())
                feed.send(phoneFrame)
                assertEquals(phoneFrame, received.await())
                feed.close()
                assertTrue(runCatching { feed.send(phoneFrame) }.exceptionOrNull() is DshClosedException)
                server.agentRequest("$root/channel")
                assertEquals(1, server.requestCount)
            } finally {
                channel.close()
                carrier.close()
            }
        }
    }

    @Test(timeout = 15_000) fun droppedWriteIsNotReplayedOrSentToTheDshMux(): Unit = runBlocking {
        server().use { server ->
            val writes = CopyOnWriteArrayList<String>()
            server.serveAgent { socket, command ->
                writes.add(command.jsonObject.text("op").orEmpty())
                socket.close(1011, "unavailable")
            }
            val carrier = AgentForward(server.port).agentCarrier()
            val channel = AgentSocketChannel(carrier)
            try {
                val refusal = runCatching {
                    channel.request("room-say", buildJsonObject { put("text", "fixture") })
                }
                assertTrue(refusal.isFailure)
                assertEquals(listOf("room-say"), writes)
                assertEquals(1, server.requestCount)
            } finally {
                channel.close()
                carrier.close()
            }
        }
    }
}

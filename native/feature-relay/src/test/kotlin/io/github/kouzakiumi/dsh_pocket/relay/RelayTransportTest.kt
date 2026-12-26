// SPDX-FileCopyrightText: 2026 DSH Remote contributors
// SPDX-License-Identifier: MIT
// Adapted from packages/dsh_remote. See THIRD_PARTY_NOTICES.md.
package io.github.kouzakiumi.dsh_pocket.relay

import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import io.github.kouzakiumi.dsh_pocket.noise.*
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.*
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

class RelayTransportTest {
    private val source = fixture("noise-ik.json").obj().getValue("vectors").jsonArray.first().obj()
    private val keys = source["staticKeys"].obj()["responder"].obj()
    private val phone = fixedPhone()
    private val host = Device("computer", "Fixture", "host", "linux", keys.str("publicKey"))
    private val connection = "fixture-connection"
    private val codec = ControlLimits()

    private fun helloAck(paths: List<String>) = buildJsonObject {
        put("protocol", 1)
        put("serverVersion", "fixture")
        put("connectionSessionId", "test")
        put("heartbeatIntervalMs", 25_000)
        put("maxControlFrameBytes", CONTROL_BYTES)
        put("maxRelayFrameBytes", RELAY_BYTES)
        putJsonArray("capabilities") { paths.forEach { add("transport.$it") } }
    }

    @Test fun localControlNoiseAndCarrierDeliverAuthorizedResponseAndRejectReplay() = runBlocking {
        MockWebServer().use { server ->
            val api = RelayServer(server.url("/").toString())
            val secrets = MemorySecrets()
            seed(api.origin, secrets, phone)
            val account = RelayAccount(api, secrets, "2.3.23")
            val descriptor = buildJsonObject {
                host.descriptor().forEach { (name, value) -> put(name, value) }
                put("membershipId", "member")
                put("online", true)
                put("harnessVersion", "0.2.3")
            }
            server.reply(descriptor)
            server.reply(buildJsonObject { put("lane", "standard") })
            val serverNoise = NoiseIkSession(
                NoiseRole.RESPONDER, keys.str("privateKey"), host.key, phone.device.key,
                createNoisePrologue(connection, host.id, phone.device.id),
            )
            val seen = CopyOnWriteArrayList<String>()
            val replay = CompletableDeferred<() -> Unit>()
            val responder = object : WebSocketListener() {
                private var count = 0L
                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    webSocket.close(1000, "")
                }
                override fun onMessage(webSocket: WebSocket, text: String) {
                    val frame = codec.decode(text)
                    val p = frame.payload
                    fun send(type: String, data: JsonObject) { webSocket.send(codec.encode(type, data)) }
                    when (frame.type) {
                        "hello" -> send("hello.ack", helloAck(listOf("relay")))
                        "connect.request" -> send("connect.accepted", buildJsonObject { put("connectionId", connection) })
                        "transport.selected" -> seen.add(p.str("transport"))
                        "secure.handshake" -> {
                            serverNoise.readHandshake(fromBase64Url(p.str("data")))
                            send("secure.handshake", buildJsonObject {
                                put("step", 2)
                                put("data", toBase64Url(serverNoise.writeHandshake()))
                                put("connectionId", connection)
                                put("targetDeviceId", phone.device.id)
                            })
                        }
                        "relay" -> {
                            val plain = serverNoise.decrypt(fromBase64Url(p.str("ciphertext")))
                            val request = wireObject(plain.decodeToString())
                            val payload = request["payload"].obj()
                            seen.add(payload.str("method"))
                            val result = when (payload.str("method")) {
                                "harness.transport.describe" -> buildJsonObject { putJsonArray("capabilities") { add(REMOTE_V3) } }
                                else -> buildJsonObject {
                                    put("ok", true)
                                    put("value", payload["params"].obj().str("endpoint"))
                                }
                            }
                            val response = envelope("rpc.response", buildJsonObject {
                                put("requestId", request.str("id"))
                                put("result", result)
                            })
                            val reply = buildJsonObject {
                                put("connectionId", connection)
                                put("targetDeviceId", phone.device.id)
                                put("counter", count++)
                                put("ciphertext", toBase64Url(serverNoise.encrypt(response.toString().encodeToByteArray())))
                            }
                            send("relay", reply)
                            if (count == 2L) replay.complete { send("relay", reply) }
                        }
                    }
                }
            }
            server.enqueue(MockResponse().withWebSocketUpgrade(responder))
            val session = withTimeout(10_000L) {
                connectRelay(account, AuthorizedHost(host, "0.0.1", null), false, listOf("relay")) { _, _ ->
                    error("Relay-only negotiation must not open WebRTC")
                }
            }
            try {
                assertTrue(session.current())
                assertEquals(host.id, session.id)
                assertEquals("0.2.3", session.carrier.hostVersion)
                val call = session.carrier.call("models/catalog")
                assertEquals(JsonPrimitive("models/catalog"), (call as DshRpcResult.Ok).value)
                assertEquals(listOf("relay", "harness.transport.describe", "harness.remote.call"), seen.toList())
                replay.await().invoke()
                withTimeout(5_000L) { session.lost.first { it } }
                assertFalse(session.current())
                assertTrue(runCatching { session.carrier.call("session/prompt") }.isFailure)
            } finally {
                session.close()
                serverNoise.close()
            }
        }
    }

    @Test fun rtcOfferAndAnswerUseAuthorizedConnectionWithoutForwardingTokens() = runBlocking {
        MockWebServer().use { server ->
            val api = RelayServer(server.url("/").toString())
            val paths = listOf("p2p", "relay")
            val account = RelayAccount(api, MemorySecrets(), "2.3.23")
            val selected = CompletableDeferred<String>()
            server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    webSocket.close(1000, "")
                }
                override fun onMessage(webSocket: WebSocket, text: String) {
                    val frame = codec.decode(text)
                    val p = frame.payload
                    when (frame.type) {
                        "hello" -> webSocket.send(codec.encode("hello.ack", helloAck(paths)))
                        "connect.request" -> webSocket.send(codec.encode("connect.accepted",
                            buildJsonObject { put("connectionId", connection) }))
                        "signal.offer" -> webSocket.send(codec.encode("signal.answer", buildJsonObject {
                            put("connectionId", connection)
                            put("targetDeviceId", phone.device.id)
                            put("sdp", "fixture-answer")
                        }))
                        "transport.selected" -> selected.complete(p.str("transport"))
                    }
                }
            }))
            server.reply(buildJsonObject { putJsonArray("iceServers") { } })
            val peer = object : DataPeer {
                override var opened = false
                override var live = true
                override suspend fun negotiate(
                    servers: List<IceServer>, turn: Boolean, signals: Channel<RelayFrame>,
                    signal: (String, JsonObject) -> Unit,
                ): String {
                    assertFalse(turn)
                    signal("signal.offer", buildJsonObject { put("sdp", "fixture-offer") })
                    assertEquals("fixture-answer", signals.receive().payload.str("sdp"))
                    opened = true
                    return "p2p"
                }
                override suspend fun send(ciphertext: ByteArray) {}
                override fun close() { live = false }
            }
            val transport = RelayControl.connect(account, api.origin, "fixture-access-token", phone.device.id, host.id,
                paths, { _, _ -> peer }, { true })
            try {
                assertEquals("p2p", withTimeout(3000L) { selected.await() })
                assertEquals("/ws/v1/connect", server.takeRequest().path)
                val ice = server.takeRequest()
                assertEquals("/api/v1/turn/credentials?connection_id=$connection", ice.path)
                assertEquals("Bearer fixture-access-token", ice.getHeader("Authorization"))
                assertEquals("v=0\n", directSdp("v=0\na=candidate:1 1 udp 123 1.2.3.4 123 typ relay\n"))
            } finally { transport.close() }
            assertFalse(peer.live)
        }
    }
    @Test fun assignedRelayTicketOnlyGoesToDataSocketAndReadyMustMatchEpoch() = runBlocking {
        MockWebServer().use { server ->
            val api = RelayServer(server.url("/").toString())
            val account = RelayAccount(api, MemorySecrets(), "2.3.23")
            val paths = listOf("relay", "relay.attach")
            val messages = CopyOnWriteArrayList<String>()
            val ticket = "fixture-secret-attach-ticket"
            val attached = CompletableDeferred<JsonObject>()
            server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    webSocket.close(1000, "")
                }
                override fun onMessage(webSocket: WebSocket, text: String) {
                    messages.add(text)
                    when (codec.decode(text).type) {
                        "hello" -> webSocket.send(codec.encode("hello.ack", helloAck(paths)))
                        "connect.request" -> webSocket.send(codec.encode("connect.accepted", buildJsonObject {
                            put("connectionId", connection)
                            put("relayEndpoint", api.origin.replaceFirst("http", "ws") + "/data")
                            put("relayTicket", ticket)
                            put("relayNodeId", "test-node")
                            put("relayEpoch", 17)
                        }))
                    }
                }
            }))
            server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    webSocket.close(1000, "")
                }
                override fun onMessage(webSocket: WebSocket, text: String) {
                    val frame = codec.decode(text, dataSocket = true)
                    if (frame.type != "relay.attach") return
                    attached.complete(frame.payload)
                    webSocket.send(codec.encode("relay.ready", buildJsonObject {
                        put("connectionId", connection)
                        put("epoch", 18)
                    }, dataSocket = true))
                }
            }))
            val error = runCatching {
                RelayControl.connect(account, api.origin, "fixture-access-token", phone.device.id, host.id,
                    listOf("relay"), { _, _ -> error("Unexpected WebRTC") }, { true }).close()
            }.exceptionOrNull()
            assertTrue(error is DshProtocolException)
            assertEquals(ticket, withTimeout(1000L) { attached.await() }.str("ticket"))
            assertTrue(messages.none { it.contains(ticket) || it.contains("transport.selected") })
            assertEquals("/ws/v1/connect", server.takeRequest().path)
            val data = server.takeRequest()
            assertEquals("/data", data.path)
            assertNull(data.getHeader("Authorization"))
        }
    }
}

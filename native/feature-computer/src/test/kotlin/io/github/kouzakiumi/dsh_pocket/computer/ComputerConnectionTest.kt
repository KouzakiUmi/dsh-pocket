package io.github.kouzakiumi.dsh_pocket.computer

import io.github.kouzakiumi.dsh_pocket.noise.NoiseIkSession
import io.github.kouzakiumi.dsh_pocket.noise.NoiseRole
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.nio.ByteBuffer
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

private val local: InetAddress = InetAddress.getByName("127.0.0.1")

/** In-process fixture peer. Uses only synthetic desktop identities and an IPv4 loopback listener. */
private class DesktopPeer(
    private val agentsOnly: Boolean = false,
    @Volatile var changed: Boolean = false,
    private val refusal: String? = null,
    private val silent: Boolean = false,
) : Closeable {
    private val source = desktopVectors()
    private val server = ServerSocket(0, 1, local).apply { soTimeout = 8_000 }
    private val keys = source.getJSONObject("staticKeys")
    private val host = keys.getJSONObject("responder")
    val computer = PairedComputer(host.getString("publicKey"), "Office", listOf("127.0.0.1:${server.localPort}"))
    val pair = source.getJSONObject("link").getJSONObject("parsed").getString("s")
    val requests = CopyOnWriteArrayList<String>()
    val hello = CompletableDeferred<JSONObject>()
    @Volatile private var socket: Socket? = null
    @Volatile private var stopped = false
    private val result = FutureTask<Unit> {
        server.accept().use { peer ->
            socket = peer
            peer.soTimeout = 10_000
            val input = DataInputStream(peer.getInputStream())
            val output = DataOutputStream(peer.getOutputStream())
            NoiseIkSession(
                NoiseRole.RESPONDER, host.getString("privateKey"), host.getString("publicKey"),
                keys.getJSONObject("initiator").getString("publicKey"), "dsh-go-gateway/1".toByteArray(),
            ).use { noise ->
                val greeting = JSONObject(noise.readHandshake(input.readMessage()).decodeToString())
                hello.complete(greeting)
                if (silent) {
                    assertEquals(-1, input.read())
                } else {
                    val reply = if (refusal != null) """{"v":1,"error":"$refusal"}"""
                    else source.getJSONArray("handshakes").getJSONObject(0).getString("reply")
                    output.writeMessage(noise.writeHandshake(reply.toByteArray()))
                    if (refusal == null) {
                        try {
                            serve(noise, input, output)
                        } catch (_: EOFException) {
                            // User closed this login.
                        } catch (e: SocketException) {
                            if (!stopped) throw e
                        }
                    }
                }
            }
        }
    }

    init {
        Thread(result, "local-desktop-fixture").apply { isDaemon = true }.start()
    }

    private fun serve(noise: NoiseIkSession, input: DataInputStream, output: DataOutputStream) {
        fun send(frame: Frame, id: Int, data: ByteArray = byteArrayOf()) {
            output.writeMessage(noise.encrypt(encodeFrame(frame, id, data)))
        }
        assertArrayEquals(byteArrayOf(5, 0, 0, 0, 0), noise.decrypt(input.readMessage()))
        send(Frame.PONG, 0)
        val services = mutableMapOf<Int, String>()
        val partial = mutableMapOf<Int, ByteArrayOutputStream>()
        var running = false
        var login = false
        while (!stopped) {
            val plain = noise.decrypt(input.readMessage())
            val header = ByteBuffer.wrap(plain)
            val type = Frame.entries[header.get().toInt()]
            val id = header.int
            val body = plain.copyOfRange(5, plain.size)
            when (type) {
                Frame.PING -> send(Frame.PONG, 0)
                Frame.OPEN -> {
                    assertEquals(1, id and 1)
                    services[id] = JSONObject(body.decodeToString()).getString("service")
                    partial[id] = ByteArrayOutputStream()
                }
                Frame.DATA -> {
                    val request = partial.getValue(id)
                    request.write(body)
                    val text = request.toString("UTF-8")
                    if (!text.contains("\r\n\r\n")) continue
                    val size = Regex("(?i)content-length: (\\d+)").find(text)?.groupValues?.get(1)?.toInt() ?: 0
                    if (text.substringAfter("\r\n\r\n").length < size) continue
                    val line = text.substringBefore("\r\n")
                    requests.add(line)
                    val answer = when (services.getValue(id)) {
                        "agents" -> {
                            assertTrue(text.contains("Cookie: dsh-go-agents-auth=host-token\r\n"))
                            val json = when (line) {
                                "GET /dsh-go/v1/agent-host?ping=1 HTTP/1.1" -> """{"v":1}"""
                                "GET /dsh-go/v1/dsh HTTP/1.1", "POST /dsh-go/v1/dsh HTTP/1.1" -> {
                                    if (line.startsWith("POST")) {
                                        assertEquals("""{"action":"start"}""", text.substringAfter("\r\n\r\n"))
                                        running = true
                                    }
                                    val token = if (login && changed) "replacement" else "launch"
                                    when {
                                        agentsOnly -> """{"installed":false,"running":false}"""
                                        !running -> """{"installed":true,"running":false}"""
                                        else -> """{"installed":true,"running":true,"port":49111,"token":"$token"}"""
                                    }
                                }
                                else -> error("Unexpected Agent Host operation")
                            }
                            "HTTP/1.1 200 OK\r\nContent-Length: ${json.length}\r\nConnection: close\r\n\r\n$json"
                        }
                        "dsh" -> {
                            assertTrue(running)
                            assertEquals("GET /?token=launch HTTP/1.1", line)
                            assertTrue(text.contains("Host: 127.0.0.1:49111\r\n"))
                            assertFalse(text.contains("host-token"))
                            login = true
                            "HTTP/1.1 303 See Other\r\nSet-Cookie: dsh-auth-49111=authorized; HttpOnly\r\n" +
                                "Content-Length: 0\r\nConnection: close\r\n\r\n"
                        }
                        else -> error("Unexpected gateway service")
                    }
                    send(Frame.DATA, id, answer.toByteArray())
                    send(Frame.END, id)
                }
                else -> Unit
            }
        }
    }

    fun awaitClose() = result.get(5, TimeUnit.SECONDS)

    override fun close() {
        stopped = true
        socket?.release()
        server.release()
    }
}

class ComputerConnectionTest {
    private val prefs = ComputerPrefs()
    private val secrets = ComputerSecrets().apply { seedFromFixture() }
    private val store = ComputerStore(prefs, secrets)
    private val connector = ComputerConnector(store, "Phone")

    @Test fun confirmedPairingStartsAndSignsInToDshThenLossAndReleaseAreObserved() = runBlocking {
        DesktopPeer().use { peer ->
            val caller = Thread.currentThread()
            lateinit var held: ComputerForward
            assertTrue(connector.connect(peer.computer, peer.pair) {
                assertSame(caller, Thread.currentThread())
                held = it
                true
            })
            try {
                assertTrue(held.current() && held.hasDsh)
                assertEquals(peer.pair, peer.hello.await().getString("pair"))
                assertEquals("Desk", store.all().single().name)
                assertFalse(checkNotNull(prefs.string("paired_computers")).contains(peer.pair))
                assertEquals(49111, held.remotePort)
                assertNotEquals(held.agentsPort, held.localPort)
                assertEquals("dsh-auth-49111=authorized", held.cookie)
                assertEquals("dsh-go-agents-auth=host-token", held.agentsCookie)
                assertEquals(6, peer.requests.size)
                peer.close()
                withTimeout(4_000) { held.lost.first { it } }
                assertFalse(held.current())
            } finally {
                held.close()
                held.close()
            }
            peer.awaitClose()
            assertReleased(held.localPort)
            assertReleased(held.agentsPort)
        }
    }

    @Test fun hiveUsesOnlyAPairedAgentHostAndDisconnectsWhenForgotten() = runBlocking {
        DesktopPeer().use { peer ->
            val caller = Thread.currentThread()
            assertFalse(connector.connectHive(peer.computer.id) { error("Unpaired computer published") })
            assertFalse(peer.hello.isCompleted)
            store.remember(peer.computer, true)
            val before = prefs.snapshot()
            lateinit var held: ComputerForward
            assertTrue(connector.connectHive(peer.computer.id) {
                assertSame(caller, Thread.currentThread())
                held = it
                true
            })
            try {
                assertEquals(before, prefs.snapshot())
                assertTrue(held.current())
                assertFalse(held.hasDsh)
                assertFalse(peer.hello.await().has("pair"))
                assertEquals(listOf("GET /dsh-go/v1/agent-host?ping=1 HTTP/1.1"), peer.requests)
                assertEquals(held.agentsCookie, held.cookie)
                assertEquals(held.agentsPort, held.localPort)
                store.forget(peer.computer)
                withTimeout(4_000) { held.lost.first { it } }
                assertFalse(held.current())
            } finally {
                held.close()
            }
            peer.awaitClose()
            assertReleased(held.agentsPort)
        }
    }

    @Test fun hiveDeclineAndCancellationReleaseTheForwardWithoutChangingPairings() = runBlocking {
        DesktopPeer().use { peer ->
            store.remember(peer.computer, true)
            var port = 0
            assertFalse(connector.connectHive(peer.computer.id) { port = it.agentsPort; false })
            peer.awaitClose()
            assertReleased(port)
            assertEquals(listOf(peer.computer), store.all())
        }
        DesktopPeer(silent = true).use { peer ->
            store.remember(peer.computer, true)
            val work = launch { connector.connectHive(peer.computer.id) { error("Cancelled Hive published") } }
            withTimeout(4_000) { peer.hello.await() }
            withTimeout(4_000) { work.cancelAndJoin() }
            peer.awaitClose()
            assertEquals(listOf(peer.computer), store.all())
        }
    }

    @Test fun agentsOnlyAndDeclinedOwnershipReleaseTheListener() = runBlocking {
        DesktopPeer(agentsOnly = true).use { peer ->
            store.remember(peer.computer, true)
            var port = 0
            assertFalse(connector.connect(peer.computer) { forward ->
                assertFalse(forward.hasDsh)
                assertEquals(forward.agentsCookie, forward.cookie)
                assertEquals(forward.agentsPort, forward.localPort)
                assertEquals(forward.agentsPort, forward.remotePort)
                port = forward.localPort
                false
            })
            peer.awaitClose()
            assertFalse(peer.hello.await().has("pair"))
            assertEquals(2, peer.requests.size)
            assertReleased(port)
        }
    }

    @Test fun changedProcessCannotReceiveDataFromAnOldDshSocket(): Unit = runBlocking {
        DesktopPeer().use { peer ->
            store.remember(peer.computer, true)
            lateinit var held: ComputerForward
            connector.connect(peer.computer) { held = it; true }
            try {
                peer.changed = true
                Socket(local, held.localPort).use { stale ->
                    // The listener must check identity before opening a stream to DSH.
                    runCatching { stale.getOutputStream().write("GET /stale HTTP/1.1\r\n\r\n".toByteArray()) }
                    withTimeout(4_000) { held.lost.first { it } }
                    assertFalse(held.current())
                    assertEquals("GET /dsh-go/v1/dsh HTTP/1.1", peer.requests.last())
                    assertEquals(1, peer.requests.count { it.startsWith("GET /?token") })
                }
            } finally {
                held.close()
            }
            peer.awaitClose()
        }
    }

    @Test fun noPublicationIfCredentialChangedDuringLogin() {
        DesktopPeer(changed = true).use { peer ->
            store.remember(peer.computer, true)
            val failure = assertThrows(ComputerFailure::class.java) {
                runBlocking { connector.connect(peer.computer) { error("Stale login published") } }
            }
            assertEquals("changed", failure.code)
            peer.awaitClose()
        }
    }

    @Test fun authenticatedRefusalNeverPersistsTheOffer() {
        DesktopPeer(refusal = "expired").use { peer ->
            val failure = assertThrows(ComputerFailure::class.java) {
                runBlocking { connector.connect(peer.computer, peer.pair) { error("Refusal published") } }
            }
            assertEquals("expired", failure.code)
            assertTrue(store.all().isEmpty())
            peer.awaitClose()
        }
    }

    @Test fun cancelPendingHandshakeClosesSocketWithoutSavingOrPublishing() = runBlocking {
        DesktopPeer(silent = true).use { peer ->
            val work = launch { connector.connect(peer.computer, peer.pair) { error("Cancelled login published") } }
            withTimeout(4_000) { peer.hello.await() }
            withTimeout(4_000) { work.cancelAndJoin() }
            peer.awaitClose()
            assertTrue(store.all().isEmpty())
        }
    }

    @Test fun windowCreditAndHalfClosePreserveBothDirections() = runBlocking {
        ServerSocket(0, 1, local).use { server ->
            Socket(local, server.localPort).use { client ->
                client.soTimeout = 5_000
                val events = Channel<Pair<Frame, ByteArray>>(Channel.UNLIMITED)
                val pipe = GatewayStream(server.accept(), 1) { type, _, content -> events.send(type to content) }
                val job = launch(Dispatchers.IO) { pipe.serve(Service.DSH) }
                try {
                    withTimeout(5_000) {
                        assertEquals(Frame.OPEN, events.receive().first)
                        val write = launch(Dispatchers.IO) {
                            client.getOutputStream().write(ByteArray(WINDOW + 1) { 7 })
                            client.shutdownOutput()
                        }
                        var total = 0
                        while (total < WINDOW) {
                            val (type, data) = events.receive()
                            assertEquals(Frame.DATA, type)
                            assertTrue(data.size <= CHUNK)
                            total += data.size
                        }
                        assertEquals(WINDOW, total)
                        assertTrue(events.tryReceive().isFailure)
                        assertTrue(pipe.receive(Frame.CREDIT, ByteBuffer.wrap(byteArrayOf(0, 0, 0, 1))))
                        assertArrayEquals(byteArrayOf(7), events.receive().second)
                        assertEquals(Frame.END, events.receive().first)
                        write.join()
                        val answer = ByteArray(32 * 1024) { 9 }
                        assertTrue(pipe.receive(Frame.DATA, ByteBuffer.wrap(answer)))
                        assertTrue(pipe.receive(Frame.END, ByteBuffer.allocate(0)))
                        val received = ByteArray(answer.size)
                        DataInputStream(client.getInputStream()).readFully(received)
                        assertArrayEquals(answer, received)
                        assertEquals(-1, client.getInputStream().read())
                        val credit = events.receive()
                        assertEquals(Frame.CREDIT, credit.first)
                        assertEquals(answer.size, ByteBuffer.wrap(credit.second).int)
                        job.join()
                    }
                } finally {
                    pipe.close()
                }
            }
        }
    }

    private fun assertReleased(port: Int) {
        assertTrue(port in 1..65535)
        assertThrows(java.io.IOException::class.java) {
            Socket().use { it.connect(InetSocketAddress(local, port), 500) }
        }
    }
}

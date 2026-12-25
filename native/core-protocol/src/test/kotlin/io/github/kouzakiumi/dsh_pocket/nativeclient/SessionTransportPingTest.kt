package io.github.kouzakiumi.dsh_pocket.nativeclient

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SessionTransportPingTest {
    @Test fun forwardedLoopbackPingReconnectsAfterReadyWhenPeerGoesSilent() {
        sessionServer(answerFirstPings = false).use { server ->
            val published = LinkedBlockingQueue<Int>()
            SessionTransport(
                server.url,
                hostHeader = "remote.example:8443",
                remotePingIntervalMs = 150,
                retryDelayMs = 10,
            ) {
                published.add(it.transcript.cursor)
            }.use { transport ->
                transport.subscribe(SessionWatch("s"))
                assertEquals(1, published.poll(3, TimeUnit.SECONDS))
                val first = checkNotNull(server.connections.poll(3, TimeUnit.SECONDS))
                assertNotNull(server.pings.poll(3, TimeUnit.SECONDS))
                val second = checkNotNull(server.connections.poll(3, TimeUnit.SECONDS))
                assertEquals(2, published.poll(3, TimeUnit.SECONDS))
                assertEquals("remote.example:8443", first.hostHeader)
                assertEquals("remote.example:8443", second.hostHeader)
                assertEquals(2, server.connectionCount)
            }
        }
    }

    @Test fun directLoopbackDisablesPing() {
        sessionServer(answerFirstPings = true).use { server ->
            val published = LinkedBlockingQueue<Int>()
            SessionTransport(
                server.url,
                remotePingIntervalMs = 150,
                retryDelayMs = 10,
            ) {
                published.add(it.transcript.cursor)
            }.use { transport ->
                transport.subscribe(SessionWatch("s"))
                assertEquals(1, published.poll(3, TimeUnit.SECONDS))
                val connection = checkNotNull(server.connections.poll(3, TimeUnit.SECONDS))
                assertNull(server.pings.poll(500, TimeUnit.MILLISECONDS))
                val follow = checkNotNull(connection.followStream)
                connection.sendItem(follow, JSONObject().put("type", "event")
                    .put("event", JSONObject().put("type", "test").put("seq", 2)))
                assertEquals(2, published.poll(3, TimeUnit.SECONDS))
                assertEquals(1, server.connectionCount)
                assertNull(server.connections.poll(500, TimeUnit.MILLISECONDS))
            }
        }
    }

    @Test fun cancelledForwardedFollowDoesNotReconnect() {
        sessionServer(answerFirstPings = true).use { server ->
            val published = LinkedBlockingQueue<Int>()
            SessionTransport(
                server.url,
                hostHeader = "remote.example:8443",
                remotePingIntervalMs = 150,
                retryDelayMs = 10,
            ) {
                published.add(it.transcript.cursor)
            }.use { transport ->
                val watch = SessionWatch("s")
                transport.subscribe(watch)
                assertEquals(1, published.poll(3, TimeUnit.SECONDS))
                checkNotNull(server.connections.poll(3, TimeUnit.SECONDS))
                assertNotNull(server.pings.poll(3, TimeUnit.SECONDS))
                transport.cancel(watch)
                assertNull(server.connections.poll(500, TimeUnit.MILLISECONDS))
                assertEquals(1, server.connectionCount)
            }
        }
    }

    private fun sessionServer(answerFirstPings: Boolean) = RawWebSocketServer(answerFirstPings) { connection, frame ->
        when (frame.optString("endpoint")) {
            "\$events" -> connection.sendItem(
                frame.getString("streamId"),
                JSONObject().put("type", "ready").put("clientId", "test"),
            )
            "session/follow" -> {
                val id = frame.getString("streamId")
                connection.followStream = id
                if (connection.index == 1) {
                    connection.sendItem(id, JSONObject().put("type", "snapshot").put("cursor", 1))
                } else {
                    connection.sendItem(id, JSONObject().put("type", "snapshot").put("cursor", 2)
                        .put("records", JSONArray().put(JSONObject().put("type", "event")
                            .put("event", JSONObject().put("type", "test").put("seq", 2)))))
                }
            }
        }
    }

    private class RawWebSocketServer(
        private val answerFirstPings: Boolean,
        private val onText: (RawWebSocket, JSONObject) -> Unit,
    ) : Closeable {
        private val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        private val pool = Executors.newCachedThreadPool { task ->
            Thread(task, "raw-session-websocket").apply { isDaemon = true }
        }
        private val sockets = ConcurrentHashMap.newKeySet<Socket>()
        private val closed = AtomicBoolean()
        private val count = AtomicInteger()
        val connections = LinkedBlockingQueue<RawWebSocket>()
        val pings = LinkedBlockingQueue<Long>()
        val url = "http://127.0.0.1:${server.localPort}/"
        val connectionCount: Int get() = count.get()

        init {
            pool.execute {
                while (!closed.get()) {
                    val socket = try {
                        server.accept()
                    } catch (_: IOException) {
                        if (closed.get()) break
                        continue
                    }
                    sockets.add(socket)
                    val connection = RawWebSocket(socket, count.incrementAndGet())
                    connections.add(connection)
                    pool.execute { serve(connection) }
                }
            }
        }

        private fun serve(connection: RawWebSocket) {
            try {
                if (!connection.handshake()) return
                while (!closed.get()) {
                    val frame = connection.readFrame() ?: return
                    when (frame.opcode) {
                        0x1 -> {
                            val json = JSONObject(frame.payload.toString(Charsets.UTF_8))
                            onText(connection, json)
                        }
                        0x9 -> {
                            pings.add(System.nanoTime())
                            if (answerFirstPings || connection.index > 1) connection.sendFrame(0xA, frame.payload)
                        }
                        0x8 -> {
                            connection.sendFrame(0x8, frame.payload)
                            return
                        }
                    }
                }
            } catch (_: IOException) {
            } finally {
                sockets.remove(connection.socket)
                try {
                    connection.socket.close()
                } catch (_: IOException) {
                }
            }
        }

        override fun close() {
            if (!closed.compareAndSet(false, true)) return
            try {
                server.close()
            } catch (_: IOException) {
            }
            // A worker can remove the last socket between a size check and next().
            // Iterate the concurrent set directly with its weakly consistent iterator.
            for (socket in sockets) {
                try {
                    socket.close()
                } catch (_: IOException) {
                }
            }
            pool.shutdownNow()
        }
    }

    private class RawWebSocket(val socket: Socket, val index: Int) {
        private val input = BufferedInputStream(socket.getInputStream())
        private val output = BufferedOutputStream(socket.getOutputStream())
        @Volatile var hostHeader: String? = null
        @Volatile var followStream: String? = null

        fun handshake(): Boolean {
            val header = ByteArrayOutputStream()
            var matched = 0
            while (matched < 4) {
                val byte = input.read()
                if (byte < 0) return false
                header.write(byte)
                matched = when {
                    (matched == 0 || matched == 2) && byte == '\r'.code -> matched + 1
                    (matched == 1 || matched == 3) && byte == '\n'.code -> matched + 1
                    byte == '\r'.code -> 1
                    else -> 0
                }
            }
            val lines = header.toByteArray().toString(Charsets.ISO_8859_1).split("\r\n")
            val headers = lines.drop(1).mapNotNull { line ->
                val colon = line.indexOf(':')
                if (colon <= 0) null else line.substring(0, colon).trim().lowercase() to line.substring(colon + 1).trim()
            }.toMap()
            hostHeader = headers["host"]
            val key = headers["sec-websocket-key"] ?: return false
            val accept = Base64.getEncoder().encodeToString(
                MessageDigest.getInstance("SHA-1")
                    .digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray()),
            )
            val response = "HTTP/1.1 101 Switching Protocols\r\n" +
                "Upgrade: websocket\r\n" +
                "Connection: Upgrade\r\n" +
                "Sec-WebSocket-Accept: $accept\r\n\r\n"
            output.write(response.toByteArray(Charsets.ISO_8859_1))
            output.flush()
            return true
        }

        fun readFrame(): Frame? {
            val first = input.read()
            if (first < 0) return null
            val second = input.read()
            if (second < 0) return null
            val opcode = first and 0x0f
            val masked = second and 0x80 != 0
            var length = (second and 0x7f).toLong()
            if (length == 126L) {
                length = ((input.read() shl 8) or input.read()).toLong()
            } else if (length == 127L) {
                var value = 0L
                repeat(8) { value = (value shl 8) or input.read().toLong() }
                length = value
            }
            require(length <= Int.MAX_VALUE)
            val mask = if (masked) ByteArray(4).also(::readFully) else null
            val payload = ByteArray(length.toInt())
            readFully(payload)
            if (mask != null) {
                for (i in payload.indices) payload[i] = (payload[i].toInt() xor mask[i % 4].toInt()).toByte()
            }
            return Frame(opcode, payload)
        }

        private fun readFully(target: ByteArray) {
            var offset = 0
            while (offset < target.size) {
                val count = input.read(target, offset, target.size - offset)
                if (count < 0) throw IOException("Unexpected end of stream")
                offset += count
            }
        }

        fun sendItem(streamId: String, value: JSONObject) {
            sendText(JSONObject().put("type", "item").put("streamId", streamId).put("value", value).toString())
        }

        private fun sendText(text: String) = sendFrame(0x1, text.toByteArray(Charsets.UTF_8))

        fun sendFrame(opcode: Int, payload: ByteArray) {
            synchronized(output) {
                output.write(0x80 or opcode)
                when {
                    payload.size <= 125 -> output.write(payload.size)
                    payload.size <= 0xffff -> {
                        output.write(126)
                        output.write(payload.size ushr 8)
                        output.write(payload.size and 0xff)
                    }
                    else -> {
                        output.write(127)
                        for (shift in 56 downTo 0 step 8) {
                            output.write(((payload.size.toLong() ushr shift) and 0xff).toInt())
                        }
                    }
                }
                output.write(payload)
                output.flush()
            }
        }
    }

    private class Frame(val opcode: Int, val payload: ByteArray)
}

package io.github.kouzakiumi.dsh_pocket.computer

import io.github.kouzakiumi.dsh_pocket.noise.MAX_NOISE_MESSAGE_BYTES
import io.github.kouzakiumi.dsh_pocket.noise.NoiseIkSession
import io.github.kouzakiumi.dsh_pocket.noise.NoiseRole
import io.github.kouzakiumi.dsh_pocket.noise.NoiseSessionError
import io.github.kouzakiumi.dsh_pocket.noise.X25519KeyPair
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.json.JSONObject

internal const val GATEWAY_PROTOCOL = "dsh-go-gateway/1"
internal enum class Frame { OPEN, DATA, END, RESET, CREDIT, PING, PONG }
internal enum class Service(val wire: String) { AGENTS("agents"), DSH("dsh") }
private const val MAX_STREAMS = 24

internal fun encodeFrame(type: Frame, id: Int, content: ByteArray = byteArrayOf()): ByteArray =
    ByteBuffer.allocate(5 + content.size).put(type.ordinal.toByte()).putInt(id).put(content).array()

internal fun DataInputStream.readMessage(limit: Int = MAX_NOISE_MESSAGE_BYTES): ByteArray {
    val size = readUnsignedShort()
    if (size !in 1..limit) throw ComputerFailure("protocol")
    return ByteArray(size).also { readFully(it) }
}

internal fun DataOutputStream.writeMessage(message: ByteArray) {
    require(message.size in 1..MAX_NOISE_MESSAGE_BYTES)
    writeShort(message.size)
    write(message)
    flush()
}

internal fun hello(name: String, pair: String?): ByteArray = buildJsonObject {
    put("v", 1)
    put("name", name)
    put("platform", "android")
    if (pair != null) put("pair", pair)
}.toString().toByteArray()

internal class GatewayHost(val name: String, val cookie: String) {
    companion object {
        fun read(bytes: ByteArray, expectedId: String): GatewayHost {
            val json = JSONObject(bytes.decodeToString(throwOnInvalidSequence = true))
            if (json.has("error")) {
                throw ComputerFailure(when (json.opt("error")) {
                    "unknown" -> "unknown"
                    "expired" -> "expired"
                    "version" -> "version"
                    else -> "refused"
                })
            }
            if (json.opt("v") != 1) throw ComputerFailure("version")
            if (json.opt("id") != expectedId) throw ComputerFailure("identity")
            val token = json.opt("token") as? String ?: throw ComputerFailure("refused")
            if (!Regex("[A-Za-z0-9._~-]{1,512}").matches(token)) throw ComputerFailure("refused")
            return GatewayHost(computerLabel(json.opt("name") as? String ?: ""), "dsh-go-agents-auth=$token")
        }
    }
}

/** Only the explicitly selected computer's recorded addresses are eligible. No discovery broadcasts. */
internal suspend fun dialComputer(
    computer: PairedComputer,
    identity: X25519KeyPair,
    name: String,
    pair: String?,
): GatewayWire {
    for (address in computer.addresses.distinct()) {
        val target = GatewayAddress.parse(address) ?: continue
        currentCoroutineContext().ensureActive()
        val socket = Socket(Proxy.NO_PROXY)
        val noise = NoiseIkSession(
            NoiseRole.INITIATOR, identity.privateKeyBase64Url, identity.publicKeyBase64Url,
            computer.key, GATEWAY_PROTOCOL.toByteArray(),
        )
        var owned = false
        try {
            // Interrupted handshakes must close the blocking socket before joining its worker.
            val wire = withTimeoutOrNull(13_000) {
                supervisorScope {
                    val work = async(Dispatchers.IO) {
                        val destination = InetSocketAddress(target.host, target.port)
                        val ip = destination.address ?: throw IOException()
                        if (ip.isAnyLocalAddress || ip.isMulticastAddress || ip.hostAddress == "255.255.255.255") {
                            throw IOException()
                        }
                        socket.connect(destination, 3_000)
                        socket.tcpNoDelay = true
                        socket.soTimeout = 10_000
                        val input = DataInputStream(socket.getInputStream())
                        val output = DataOutputStream(socket.getOutputStream())
                        val greeting = hello(name, pair)
                        try {
                            output.writeMessage(noise.writeHandshake(greeting))
                        } finally {
                            greeting.fill(0)
                        }
                        val reply = noise.readHandshake(input.readMessage(4096))
                        val host = try {
                            GatewayHost.read(reply, computer.id)
                        } finally {
                            reply.fill(0)
                        }
                        // The Desktop host adopts a connection only upon authenticating a transport message.
                        output.writeMessage(noise.encrypt(encodeFrame(Frame.PING, 0)))
                        socket.soTimeout = 0
                        GatewayWire(host, address, socket, input, output, noise)
                    }
                    try {
                        work.await()
                    } catch (e: CancellationException) {
                        socket.release()
                        throw e
                    }
                }
            } ?: continue
            owned = true
            return wire
        } catch (e: ComputerFailure) {
            throw e // Authenticated refusals are final, especially with one-time pairing secrets.
        } catch (_: NoiseSessionError) {
            throw ComputerFailure("identity")
        } catch (_: IOException) {
            currentCoroutineContext().ensureActive()
        } finally {
            if (!owned) {
                socket.release()
                noise.close()
            }
        }
    }
    throw ComputerFailure("unreachable")
}

internal fun Closeable.release() {
    try {
        close()
    } catch (_: IOException) {
        // Already lost.
    }
}

/**
 * One encrypted wire for both service listeners. A single writer owns wire order
 * and nonce allocation. A blocked local reader can only consume its own window.
 */
internal class GatewayWire(
    val host: GatewayHost,
    val address: String,
    private val socket: Socket,
    private val input: DataInputStream,
    private val output: DataOutputStream,
    private val noise: NoiseIkSession,
) : Closeable {
    private val stopped = AtomicBoolean()
    private val streams = ConcurrentHashMap<Int, GatewayStream>()
    private val nextStream = AtomicInteger(1)
    private val queue = Channel<ByteArray>(64)
    private val lastRead = AtomicLong(System.nanoTime())
    private val writing = AtomicLong()
    private val job = SupervisorJob()
    private val scope = CoroutineScope(job + Dispatchers.IO)
    val current get() = !stopped.get()

    fun start(onLoss: () -> Unit) {
        fun worker(body: suspend () -> Unit): Job = scope.launch {
            try {
                body()
            } catch (_: Exception) {
                // Any failed or malformed transport retires this login, including all open streams.
            } finally {
                if (stop()) onLoss()
            }
        }
        worker {
            for (frame in queue) {
                writing.set(System.nanoTime())
                output.writeMessage(noise.encrypt(frame))
                writing.set(0L)
            }
        }
        worker {
            while (current) {
                val plain = noise.decrypt(input.readMessage())
                lastRead.set(System.nanoTime())
                dispatch(plain)
            }
        }
        worker {
            var pingedAt: Long? = null
            while (current) {
                delay(5_000)
                val now = System.nanoTime()
                val sending = writing.get()
                if (sending != 0L && now - sending >= 20_000_000_000L) break
                val last = lastRead.get()
                if (now - last >= 40_000_000_000L) break
                if (now - last >= 20_000_000_000L && pingedAt != last) {
                    if (!queue.trySend(encodeFrame(Frame.PING, 0)).isSuccess) break
                    pingedAt = last
                }
            }
        }
    }

    suspend fun forward(local: Socket, service: Service) {
        val stream = synchronized(streams) {
            if (!current || streams.size >= MAX_STREAMS) return local.release()
            val id = nextStream.getAndAdd(2)
            if (id <= 0) return local.release()
            GatewayStream(local, id, ::send).also { streams[id] = it }
        }
        try {
            stream.serve(service)
        } finally {
            streams.remove(stream.id)
            stream.close()
        }
    }

    private suspend fun send(type: Frame, id: Int, content: ByteArray) {
        queue.send(encodeFrame(type, id, content))
    }

    private suspend fun dispatch(plain: ByteArray) {
        if (plain.size < 5) throw ComputerFailure("protocol")
        val frame = ByteBuffer.wrap(plain)
        val type = Frame.entries.getOrNull(frame.get().toInt()) ?: throw ComputerFailure("protocol")
        val id = frame.int
        when (type) {
            Frame.PING -> send(Frame.PONG, 0, byteArrayOf())
            Frame.PONG -> Unit
            // An app never exports a service to the computer.
            Frame.OPEN -> send(Frame.RESET, id, "refused".toByteArray())
            else -> {
                val stream = streams[id] ?: return
                if (!stream.receive(type, frame)) {
                    stream.close()
                    send(Frame.RESET, id, "protocol".toByteArray())
                }
            }
        }
    }

    private fun stop(): Boolean {
        if (!stopped.compareAndSet(false, true)) return false
        socket.release()
        queue.cancel()
        synchronized(streams) { streams.values.toList() }.forEach { it.close() }
        noise.close()
        job.cancel()
        return true
    }

    override fun close() {
        stop()
    }

    suspend fun join() = job.join()
}

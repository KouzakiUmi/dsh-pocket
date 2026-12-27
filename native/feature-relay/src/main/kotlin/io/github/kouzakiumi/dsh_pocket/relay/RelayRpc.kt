// SPDX-FileCopyrightText: 2026 DSH Remote contributors
// SPDX-License-Identifier: MIT
// Adapted from packages/dsh_remote. See THIRD_PARTY_NOTICES.md.
package io.github.kouzakiumi.dsh_pocket.relay

import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import io.github.kouzakiumi.dsh_pocket.noise.*
import java.io.Closeable
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.*

internal class EncryptedPacket(val bytes: ByteArray, val counter: Long?)
internal interface RelayTransport : Closeable {
    val connectionId: String
    val mode: String
    suspend fun handshake(stepOne: ByteArray): ByteArray
    suspend fun send(ciphertext: ByteArray, counter: Long)
    suspend fun receive(): EncryptedPacket
    fun secureReady()
}

internal class RpcReply(val value: JsonElement?, val binary: ByteArray? = null)
internal interface TunnelRpc : Closeable {
    val lost: StateFlow<Boolean>
    val mode: String
    var onEvent: ((String, JsonObject, Int) -> Unit)?
    suspend fun request(method: String, params: JsonObject, timeout: Duration): RpcReply
}

internal const val SECURE_CAPABILITY = "remote.secure.16m.v1"

internal suspend fun describe(rpc: TunnelRpc, compact: Boolean): Set<String> {
    val capabilities = rpc.request("harness.transport.describe", EMPTY, 10.seconds).value.obj().capabilities()
    if ("harness.remote.v3" !in capabilities || "harness.remote.v1" in capabilities) {
        throw RelayFailure("HARNESS_VERSION_INCOMPATIBLE")
    }
    if (SECURE_CAPABILITY in capabilities) {
        val offer = buildJsonObject { put("maxMessageBytes", LARGE_SECURE_BYTES) }
        try {
            val ack = rpc.request("remote.secure.negotiate", offer, 5.seconds).value.obj()
            enforce(ack["maxMessageBytes"] == offer["maxMessageBytes"])
        } catch (e: DshRemoteException) {
            if (e.code !in setOf("METHOD_NOT_FOUND", "FEATURE_NOT_SUPPORTED")) throw e
        }
    }
    if ("remote.history.compact.v1" in capabilities) {
        val history = buildJsonObject { put("compact", compact) }
        enforce(rpc.request("remote.history.configure", history, 10.seconds).value == history)
    }
    return capabilities
}

/** One writer owns the sending nonce. A cancelled RPC may retire while queued, never
 * between two fragments once the first one is encrypted. Reader and writer fail together. */
internal class RelayRpc private constructor(
    private val transport: RelayTransport,
    private val noise: NoiseIkSession,
) : TunnelRpc {
    companion object {
        suspend fun open(transport: RelayTransport, phone: RelayIdentity, host: Device): RelayRpc {
            var session: NoiseIkSession? = null
            try {
                val noise = NoiseIkSession(
                    NoiseRole.INITIATOR, phone.privateKey, phone.device.key, host.key,
                    createNoisePrologue(transport.connectionId, host.id, phone.device.id),
                )
                session = noise
                val response = withTimeoutOrNull(10_000) { transport.handshake(noise.writeHandshake()) }
                    ?: throw RelayFailure("SECURE_CHANNEL_FAILED")
                enforce(noise.readHandshake(response).isEmpty() && noise.complete)
                transport.secureReady()
                currentCoroutineContext().ensureActive()
                return RelayRpc(transport, noise)
            } catch (failure: Throwable) {
                session?.close()
                transport.close()
                throw failure
            }
        }
    }

    private class Pending(val id: String, val method: String, val timeout: Duration) {
        private val queuedAt = System.nanoTime()
        fun expired() = System.nanoTime() - queuedAt >= timeout.inWholeNanoseconds
        val result = CompletableDeferred<RpcReply>()
    }

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val pending = mutableMapOf<String, Pending>()
    private class Outgoing(val rpc: Pending, val encoded: ByteArray)
    private val queue = Channel<Outgoing>(128)
    private var queuedBytes = 0
    private val stopped = AtomicBoolean()
    private val incoming = RelayFragments()
    private val outgoing = RelayFragments()
    @Volatile private var lastInput = System.nanoTime()
    @Volatile override var onEvent: ((String, JsonObject, Int) -> Unit)? = null
    override val lost = MutableStateFlow(false)
    override val mode get() = transport.mode

    init {
        task { readLoop() }
        task { writeLoop() }
        task {
            while (isActive) {
                delay(25_000)
                if (System.nanoTime() - lastInput < 25_000_000_000L) continue
                try { request("harness.transport.describe", EMPTY, 10.seconds) }
                catch (_: DshRemoteException) { /* A refusal still proves liveness. */ }
            }
        }
    }

    private fun task(block: suspend CoroutineScope.() -> Unit) {
        scope.launch {
            try { block() } catch (_: Exception) {
                // Callers receive a single loss notification, with no sensitive payload.
            } finally {
                close()
            }
        }
    }

    override suspend fun request(method: String, params: JsonObject, timeout: Duration): RpcReply {
        if (stopped.get()) throw DshClosedException()
        val id = uuid7()
        val body = envelope("rpc.request", buildJsonObject { put("method", method); put("params", params) }, id)
        val encoded = body.toString().encodeToByteArray()
        if (encoded.size > outgoing.limit) throw DshRemoteException("FRAME_TOO_LARGE", "FRAME_TOO_LARGE")
        if (timeout <= Duration.ZERO) throw DshTransportException("RPC_TIMEOUT")
        val rpc = Pending(id, method, timeout)
        currentCoroutineContext().ensureActive()
        synchronized(pending) {
            if (stopped.get()) throw DshClosedException()
            if (pending.size >= 128 || queuedBytes + encoded.size > 2 * LARGE_SECURE_BYTES ||
                !queue.trySend(Outgoing(rpc, encoded)).isSuccess) throw DshRemoteException("RATE_LIMITED", "RATE_LIMITED")
            queuedBytes += encoded.size
            pending[id] = rpc
        }
        try {
            return withTimeoutOrNull(timeout) { rpc.result.await() }
                ?: throw DshTransportException("RPC_TIMEOUT")
        } finally {
            synchronized(pending) { pending.remove(id) }
        }
    }

    private suspend fun writeLoop() {
        var counter = 0L
        for (message in queue) {
            val rpc = message.rpc
            val live = synchronized(pending) {
                queuedBytes -= message.encoded.size
                pending[rpc.id] === rpc
            }
            if (!live || rpc.expired()) continue
            val pace = mode == "relay" && message.encoded.size > SECURE_BYTES
            for (frame in outgoing.encode(message.encoded)) {
                val start = System.nanoTime()
                withTimeout(15_000L) { transport.send(noise.encrypt(frame), counter++) }
                if (pace) {
                    val wait = (frame.size * 1000L + RELAY_BYTES - 1) / RELAY_BYTES
                    delay((wait - (System.nanoTime() - start) / 1_000_000L).coerceAtLeast(0L))
                }
            }
        }
    }

    private suspend fun readLoop() {
        var counter = 0L
        while (!stopped.get()) {
            val packet = transport.receive()
            enforce(packet.counter == null || packet.counter == counter)
            counter++
            val bytes = incoming.decode(noise.decrypt(packet.bytes)) ?: continue
            val message = RemoteMessage.decode(bytes)
            lastInput = System.nanoTime()
            val payload = message.frame.payload
            when (message.frame.type) {
                "rpc.response", "rpc.error" -> {
                    val rpc = synchronized(pending) { pending[payload.str("requestId")] } ?: continue
                    if (message.frame.type == "rpc.error") {
                        validateError(payload, true)
                        val code = payload.str("code", 256)
                        val failure = if (CompactMethod.entries.any { it.wire == rpc.method }) {
                            CompactRefusal(code, payload["retryable"].flag() == true)
                        } else DshRemoteException(code, code, payload["details"] as? JsonObject)
                        rpc.result.completeExceptionally(failure)
                        continue
                    }
                    val value = payload["result"]
                    if (rpc.method == "remote.secure.negotiate") {
                        enforce(value.obj().num("maxMessageBytes") == LARGE_SECURE_BYTES.toLong())
                        // Raise limits before reading a synchronously following fragment.
                        incoming.enableLargeMessages()
                        outgoing.enableLargeMessages()
                    }
                    if (message.binary != null) {
                        enforce(rpc.method in setOf("workspace.read.binary.chunk", "workspace.download.chunk"))
                    }
                    rpc.result.complete(RpcReply(value, message.binary))
                }
                "event" -> {
                    val data = payload["data"] as? JsonObject ?: continue
                    onEvent?.invoke(payload.str("event"), data, bytes.size)
                }
            }
        }
    }

    override fun close() {
        if (!stopped.compareAndSet(false, true)) return
        lost.value = true
        onEvent = null
        val requests = synchronized(pending) { pending.values.toList().also { pending.clear() } }
        requests.forEach { it.result.completeExceptionally(DshCarrierLostException("TRANSPORT_CLOSED")) }
        queue.cancel()
        scope.cancel()
        noise.close()
        transport.close()
    }
}

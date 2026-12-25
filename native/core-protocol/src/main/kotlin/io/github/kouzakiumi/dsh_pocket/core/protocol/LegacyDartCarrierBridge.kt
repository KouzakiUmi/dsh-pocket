package io.github.kouzakiumi.dsh_pocket.core.protocol

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** The app owns Dart interop. No platform codec, credentials or host selection leak into the mux. */
interface LegacyDartGateway {
    val kind: String get() = "legacy-dart"
    val hostVersion: String? get() = null
    val supportsUplink: Boolean get() = true
    val peerCapabilities: Set<String>? get() = null
    fun allowsEndpoint(endpoint: String): Boolean = true

    suspend fun call(
        endpoint: String,
        args: JsonObject,
        timeout: Duration?,
    ): DshRpcResult

    suspend fun openLink(options: DshMuxOptions): LegacyDartMuxLink
    suspend fun close()
}

/**
 * JSON logical link supplied by the legacy Dart side.
 *
 * The gateway owns buffering between [openLink][LegacyDartGateway.openLink]
 * and [start]: any frame or loss raised in that interval must be replayed when
 * [start] registers these callbacks.
 */
interface LegacyDartMuxLink {
    fun start(
        onFrame: (JsonObject) -> Unit,
        onLost: (String, Throwable?) -> Unit,
    )

    fun open(streamId: String, endpoint: String, payload: JsonObject)
    fun sendItem(streamId: String, value: JsonElement?)
    fun endUplink(streamId: String)
    fun cancel(streamId: String)
    suspend fun close(code: Int, reason: String)
}

/** Adapts the legacy Dart tunnel without changing the current main subscription. */
class LegacyDartCarrierBridge(private val gateway: LegacyDartGateway) : DshCarrier {
    override val kind: String get() = gateway.kind
    override val hostVersion: String? get() = gateway.hostVersion
    override val supportsUplink: Boolean get() = gateway.supportsUplink
    override val peerCapabilities: Set<String>? get() = gateway.peerCapabilities
    override fun allowsEndpoint(endpoint: String): Boolean = gateway.allowsEndpoint(endpoint)
    private val closed = AtomicBoolean()
    private val links = ConcurrentHashMap.newKeySet<LegacyDartMuxLinkBridge>()

    override suspend fun call(
        endpoint: String,
        args: JsonObject,
        timeout: Duration?,
    ): DshRpcResult {
        checkOpen()
        requireRemoteEndpoint(endpoint)
        if (!allowsEndpoint(endpoint)) {
            return DshRpcResult.Error(DshRemoteException("METHOD_NOT_ALLOWED", "not on the allow-list"))
        }
        return gateway.call(endpoint, args.also { it.checkDartNumbers() }, timeout)
    }

    override suspend fun openLink(options: DshMuxOptions): DshMuxLink {
        checkOpen()
        val link = LegacyDartMuxLinkBridge(gateway.openLink(options), supportsUplink, gateway::allowsEndpoint) { links.remove(it) }
        links.add(link)
        if (closed.get()) {
            link.close(1001, "carrier closed")
            throw DshClosedException("LegacyDartCarrierBridge is closed")
        }
        return link
    }

    override suspend fun close() {
        if (!closed.compareAndSet(false, true)) return
        var failure: Throwable? = null
        fun record(error: Throwable) {
            val current = failure
            if (current == null) failure = error else if (current !== error) current.addSuppressed(error)
        }
        links.forEach { link ->
            try {
                link.close(1001, "carrier closed")
            } catch (error: Throwable) {
                record(error)
            }
        }
        links.clear()
        try {
            gateway.close()
        } catch (error: Throwable) {
            record(error)
        }
        failure?.let { throw it }
    }

    private fun checkOpen() {
        if (!closed.get()) return
        throw DshClosedException("LegacyDartCarrierBridge is closed")
    }
}

private class LegacyDartMuxLinkBridge(
    private val delegate: LegacyDartMuxLink,
    private val supportsUplink: Boolean,
    private val allowed: (String) -> Boolean,
    private val onClosed: (LegacyDartMuxLinkBridge) -> Unit,
) : DshMuxLink {
    private val lock = Any()
    private var started = false
    private var closed = false
    private var lost = false
    private var receive: DshMuxFrameHandler? = null

    override fun start(onFrame: DshMuxFrameHandler, onLost: DshMuxLossHandler) {
        synchronized(lock) {
            check(!started) { "DshMuxLink already started" }
            check(!closed) { "DshMuxLink is closed" }
            started = true
            receive = onFrame
        }
        delegate.start(
            onFrame = { frame ->
                synchronized(lock) {
                    if (!closed && !lost) onFrame(frame)
                }
            },
            onLost = { message, cause ->
                val failure = DshCarrierLostException(message.ifBlank { "legacy Dart link lost" })
                val deliver = synchronized(lock) {
                    if (closed || lost) false else {
                        lost = true
                        true
                    }
                }
                if (deliver) {
                    onLost(failure, cause)
                    onClosed(this)
                }
            },
        )
    }

    override fun open(streamId: String, endpoint: String, payload: JsonObject) {
        checkStarted()
        require(streamId.isNotBlank())
        requireRemoteEndpoint(endpoint)
        if (!allowed(endpoint)) {
            // As with the Dart mux, refuse this stream without dropping its neighbors.
            synchronized(lock) {
                if (!lost && !closed) receive?.invoke(buildJsonObject {
                    put("type", "error")
                    put("streamId", streamId)
                    putJsonObject("error") {
                        put("code", "METHOD_NOT_ALLOWED")
                        put("message", "not on the allow-list")
                    }
                })
            }
            return
        }
        delegate.open(streamId, endpoint, payload.also { it.checkDartNumbers() })
    }

    override fun sendItem(streamId: String, value: JsonElement?) {
        checkStarted()
        require(streamId.isNotBlank())
        if (!supportsUplink) throw UnsupportedOperationException("carrier does not support uplink")
        delegate.sendItem(streamId, value?.also { it.checkDartNumbers() })
    }

    override fun endUplink(streamId: String) {
        checkStarted()
        require(streamId.isNotBlank())
        if (supportsUplink) delegate.endUplink(streamId)
    }

    override fun cancel(streamId: String) {
        checkStarted()
        require(streamId.isNotBlank())
        delegate.cancel(streamId)
    }

    override suspend fun close(code: Int, reason: String) {
        val shouldClose = synchronized(lock) {
            if (closed) false else {
                closed = true
                receive = null
                true
            }
        }
        if (!shouldClose) return
        try {
            delegate.close(code, reason)
        } finally {
            onClosed(this)
        }
    }

    private fun checkStarted() = synchronized(lock) {
        check(started) { "DshMuxLink not started" }
        check(!closed && !lost) { "DshMuxLink is closed" }
    }
}

// Dart VM integers on this transport are signed 64-bit. Reject oversized integers
// before serialization can round them into an apparently valid host or record id.
private fun JsonElement.checkDartNumbers() {
    when (this) {
        is JsonObject -> values.forEach { it.checkDartNumbers() }
        is JsonArray -> forEach { it.checkDartNumbers() }
        is JsonPrimitive -> {
            if (isString || content in setOf("true", "false", "null")) return
            val fraction = content.any { it == '.' || it == 'e' || it == 'E' }
            val valid = if (fraction) content.toDoubleOrNull()?.isFinite() == true else content.toLongOrNull() != null
            if (!valid) throw DshProtocolException("Number outside the Dart transport range")
        }
    }
}

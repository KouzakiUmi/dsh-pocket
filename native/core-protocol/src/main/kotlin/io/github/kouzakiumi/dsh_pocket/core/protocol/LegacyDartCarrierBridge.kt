package io.github.kouzakiumi.dsh_pocket.core.protocol

import java.math.BigDecimal
import java.math.BigInteger
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Narrow boundary implemented by the legacy Dart host while native features
 * migrate. It intentionally uses ordinary maps so the app-side MethodChannel
 * codec can implement it without making `:core-protocol` depend on Flutter.
 */
interface LegacyDartGateway {
    val kind: String get() = "legacy-dart"
    val hostVersion: String? get() = null
    val supportsUplink: Boolean get() = true
    val peerCapabilities: Set<String>? get() = null
    fun allowsEndpoint(endpoint: String): Boolean = true

    suspend fun call(
        endpoint: String,
        args: Map<String, Any?>,
        timeout: Duration?,
    ): DshRpcResult

    suspend fun openLink(options: DshMuxOptions): LegacyDartMuxLink
    suspend fun close()
}

/**
 * Map-framed logical link supplied by the legacy Dart side.
 *
 * The gateway owns buffering between [openLink][LegacyDartGateway.openLink]
 * and [start]: any frame or loss raised in that interval must be replayed when
 * [start] registers these callbacks.
 */
interface LegacyDartMuxLink {
    fun start(
        onFrame: (Map<String, Any?>) -> Unit,
        onLost: (String, Throwable?) -> Unit,
    )

    fun open(streamId: String, endpoint: String, payload: Map<String, Any?>)
    fun sendItem(streamId: String, value: Any?)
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
        return gateway.call(endpoint, args.toKotlinMap(), timeout)
    }

    override suspend fun openLink(options: DshMuxOptions): DshMuxLink {
        checkOpen()
        val link = LegacyDartMuxLinkBridge(gateway.openLink(options), supportsUplink) { links.remove(it) }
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
    private val onClosed: (LegacyDartMuxLinkBridge) -> Unit,
) : DshMuxLink {
    private val lock = Any()
    private var started = false
    private var closed = false
    private var lost = false

    override fun start(onFrame: DshMuxFrameHandler, onLost: DshMuxLossHandler) {
        synchronized(lock) {
            check(!started) { "DshMuxLink already started" }
            check(!closed) { "DshMuxLink is closed" }
            started = true
        }
        delegate.start(
            onFrame = { frame ->
                val deliver = synchronized(lock) { !closed && !lost }
                if (deliver) onFrame(frame.toJsonObject())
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
        delegate.open(streamId, endpoint, payload.toKotlinMap())
    }

    override fun sendItem(streamId: String, value: JsonElement?) {
        checkStarted()
        require(streamId.isNotBlank())
        if (!supportsUplink) throw UnsupportedOperationException("carrier does not support uplink")
        delegate.sendItem(streamId, value.toKotlinValue())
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

private fun JsonObject.toKotlinMap(): Map<String, Any?> = mapValues { (_, value) -> value.toKotlinValue() }

private fun JsonElement?.toKotlinValue(): Any? = when (this) {
    null, JsonNull -> null
    is JsonObject -> toKotlinMap()
    is JsonArray -> map { it.toKotlinValue() }
    is JsonPrimitive -> when {
        isString -> content
        content == "true" -> true
        content == "false" -> false
        else -> content.toBigIntegerOrNull()?.let { number ->
            when {
                number >= BigInteger.valueOf(Int.MIN_VALUE.toLong()) &&
                    number <= BigInteger.valueOf(Int.MAX_VALUE.toLong()) -> number.intValue()
                number >= BigInteger.valueOf(Long.MIN_VALUE) &&
                    number <= BigInteger.valueOf(Long.MAX_VALUE) -> number.longValue()
                else -> throw DshProtocolException("legacy Dart JSON integer out of range: $content")
            }
        } ?: content.toDoubleOrNull()?.takeIf { it.isFinite() }
            ?: throw DshProtocolException("invalid legacy Dart JSON number: $content")
    }
}

private fun Map<String, Any?>.toJsonObject(): JsonObject = JsonObject(mapValues { (_, value) -> value.toJsonElement() })

private fun Any?.toJsonElement(): JsonElement = when (this) {
    null -> JsonNull
    is JsonElement -> this
    is String -> JsonPrimitive(this)
    is Boolean -> JsonPrimitive(this)
    is Byte -> JsonPrimitive(this)
    is Short -> JsonPrimitive(this)
    is Int -> JsonPrimitive(this)
    is Long -> JsonPrimitive(this)
    is Float -> require(isFinite()) { "JSON does not support non-finite numbers" }.let { JsonPrimitive(it) }
    is Double -> require(isFinite()) { "JSON does not support non-finite numbers" }.let { JsonPrimitive(it) }
    is BigInteger -> JsonPrimitive(this)
    is BigDecimal -> JsonPrimitive(this)
    is Map<*, *> -> {
        val objectValue = this
        JsonObject(objectValue.entries.associate { (key, value) ->
            require(key is String) { "JSON object keys must be strings" }
            key to value.toJsonElement()
        })
    }
    is List<*> -> JsonArray(map { it.toJsonElement() })
    else -> throw IllegalArgumentException("Unsupported legacy Dart JSON value: ${javaClass.name}")
}

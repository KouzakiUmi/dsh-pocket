package io.github.kouzakiumi.dsh_pocket.core.protocol

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** A failure owned by the Host, the carrier, or the wire protocol. */
sealed class DshException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** The Host answered with a business or gateway error. */
class DshRemoteException(
    val code: String,
    override val message: String,
    val details: JsonObject? = null,
) : DshException(message)

/** The HTTP carrier rejected a request before RPC dispatch. */
class DshHttpException(
    val statusCode: Int,
    override val message: String,
    val body: String = "",
) : DshException(message) {
    val requiresSignIn: Boolean get() = httpRequiresSignIn(statusCode)
}

/** The engine applies the same authentication check to HTTP calls and socket upgrades. */
internal fun httpRequiresSignIn(status: Int?): Boolean = status == 401 || status == 403

/** Socket, DNS, TLS, timeout, or executor failure. */
class DshTransportException(message: String, cause: Throwable? = null) : DshException(message, cause)

/** The peer sent a frame or envelope this client cannot interpret. */
class DshProtocolException(message: String) : DshException(message)

/** A physical multiplexed link went away. */
class DshCarrierLostException(message: String) : DshException(message)

/** Retrying cannot help until the user resolves the stated condition. */
class DshCarrierRefusedException(val code: String, override val message: String) : DshException(message)

/** The carrier or link was closed by its owner. */
class DshClosedException(message: String = "closed") : DshException(message)

/** Outcome of one unary call. Host failures are values; carrier failures throw. */
sealed class DshRpcResult {
    data class Ok(val value: JsonElement?) : DshRpcResult()
    data class Error(val error: DshRemoteException) : DshRpcResult()
}

typealias DshMuxFrameHandler = (JsonObject) -> Unit
typealias DshMuxLossHandler = (DshCarrierLostException, Throwable?) -> Unit

/** Options above one physical link. Ready/retry policy belongs to the mux. */
data class DshMuxOptions(
    val readyTimeout: Duration = 15.seconds,
    val pingInterval: Duration = 15.seconds,
    val loopbackPingInterval: Duration? = null,
) {
    init {
        require(readyTimeout > Duration.ZERO)
        require(pingInterval > Duration.ZERO)
        require(loopbackPingInterval == null || loopbackPingInterval > Duration.ZERO)
    }
}

/**
 * Transport for one Host. Implementations must be safe to call concurrently.
 *
 * This mirrors the existing Dart `DshCarrier` boundary: unary Typert Remote
 * calls plus physical links that multiplex `open/item/end/error/cancel` frames.
 * The mux owns ready handshakes, generations, reconnect backoff, and stream
 * bookkeeping; a carrier only delivers one link and reports its loss.
 */
interface DshCarrier {
    val kind: String
    val hostVersion: String? get() = null
    val supportsUplink: Boolean get() = true
    val peerCapabilities: Set<String>? get() = null

    fun allowsEndpoint(endpoint: String): Boolean = true

    suspend fun call(
        endpoint: String,
        args: JsonObject = JsonObject(emptyMap()),
        timeout: Duration? = null,
    ): DshRpcResult

    suspend fun openLink(options: DshMuxOptions = DshMuxOptions()): DshMuxLink

    /** Releases sockets and clients. Idempotent. */
    suspend fun close() {}
}

/**
 * One physical link carrying logical streams. [start] is called once before
 * any outbound operation. A requested [close] must not report a link loss;
 * an unexpected termination reports [onLost] at most once.
 */
interface DshMuxLink {
    fun start(onFrame: DshMuxFrameHandler, onLost: DshMuxLossHandler)

    fun open(streamId: String, endpoint: String, payload: JsonObject)
    fun sendItem(streamId: String, value: JsonElement?)
    fun endUplink(streamId: String)
    fun cancel(streamId: String)

    /** Closes the link. Idempotent; does not report a requested close as a loss. */
    suspend fun close(code: Int = 1000, reason: String = "")
}

private val ENDPOINT_SEGMENT = Regex("[A-Za-z0-9_$.-]+")

/** Throws unless [endpoint] is a safe Remote endpoint path. */
internal fun requireRemoteEndpoint(endpoint: String) {
    require(endpoint.isNotEmpty() && endpoint.split('/').all {
        it.isNotEmpty() && it != "." && it != ".." && ENDPOINT_SEGMENT.matches(it)
    }) { "Invalid Remote endpoint: $endpoint" }
}

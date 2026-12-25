package io.github.kouzakiumi.dsh_pocket.core.protocol

import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resumeWith
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString

/**
 * Default HTTP + WebSocket carrier for one `dsh web` Host.
 *
 * The existing Kotlin `SessionTransport` is a passive, session-follow-only
 * reader: it owns `SessionWatch` snapshots, history pages, and retry state. It
 * cannot serve arbitrary unary RPCs or caller-owned logical streams, so this
 * carrier deliberately does not wrap it or introduce a second session state
 * machine. It preserves the same transport fences instead: no cross-origin
 * redirects, no `Origin`, authority-bound `Host`, validated cookie, loopback
 * ping suppression, and the `/api/remote.mux` frame vocabulary.
 *
 * Unary calls intentionally accept JSON envelopes only. Multipart/binary unary
 * results remain on the legacy Dart path until the protocol module defines a
 * typed binary attachment contract.
 */
class HttpWsCarrier(
    baseUrl: String,
    cookie: String? = null,
    hostHeader: String? = null,
    private val connectTimeout: Duration = 10.seconds,
    private val callTimeout: Duration = 120.seconds,
) : DshCarrier {
    override val kind: String = "http"
    override val supportsUplink: Boolean = true

    private val base = baseUrl.toHttpUrl().apply {
        require(username.isEmpty() && password.isEmpty() && query == null && fragment == null)
        require(isHttps || host in LOOPBACK)
        if (hostHeader != null) {
            require(host in LOOPBACK)
            validateAuthority(hostHeader)
        }
    }
    private val credential = cookie?.also(::validateCookie)
    private val directLoopback = base.host in LOOPBACK && hostHeader == null
    private val closed = AtomicBoolean()
    private val links = ConcurrentHashMap.newKeySet<OkHttpMuxLink>()

    private val client = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(connectTimeout.inWholeMilliseconds, TimeUnit.MILLISECONDS)
        .callTimeout(callTimeout.inWholeMilliseconds, TimeUnit.MILLISECONDS)
        .build()

    init {
        require(connectTimeout > Duration.ZERO)
        require(callTimeout > Duration.ZERO)
    }

    override suspend fun call(
        endpoint: String,
        args: JsonObject,
        timeout: Duration?,
    ): DshRpcResult {
        checkOpen()
        requireRemoteEndpoint(endpoint)
        require(timeout == null || timeout > Duration.ZERO)
        val rpcId = newRpcId()
        val request = request("api/$endpoint")
            .post(DshWire.rpcRequest(rpcId, endpoint, args).toString().toRequestBody(DshWire.JSON))
            .build()
        return withOptionalTimeout(timeout, endpoint) {
            suspendCancellableCoroutine<DshRpcResult> { continuation ->
                val call = try {
                    client.newCall(request)
                } catch (e: Exception) {
                    continuation.resumeWith(Result.failure(DshTransportException("$endpoint: cannot create call", e)))
                    return@suspendCancellableCoroutine
                }
                if (timeout != null) {
                    call.timeout().timeout(timeout.inWholeMilliseconds, TimeUnit.MILLISECONDS)
                }
                continuation.invokeOnCancellation { call.cancel() }
                try {
                    call.enqueue(object : Callback {
                        override fun onFailure(call: Call, e: java.io.IOException) {
                            continuation.resumeWith(Result.failure(
                                DshTransportException("$endpoint: ${e.message ?: "transport failure"}", e),
                            ))
                        }

                        override fun onResponse(call: Call, response: Response) {
                            val result = runCatching { readRpcResponse(response, rpcId, endpoint) }
                            continuation.resumeWith(result)
                        }
                    })
                } catch (e: Exception) {
                    continuation.resumeWith(Result.failure(
                        DshTransportException("$endpoint: cannot enqueue call", e),
                    ))
                }
            }
        }
    }

    override suspend fun openLink(options: DshMuxOptions): DshMuxLink {
        checkOpen()
        val opened = CompletableDeferred<Unit>()
        val link = OkHttpMuxLink(request("api/remote.mux").build(), opened) { links.remove(it) }
        links.add(link)
        if (closed.get()) {
            links.remove(link)
            throw DshClosedException("HttpWsCarrier is closed")
        }
        val ping = if (directLoopback) options.loopbackPingInterval else options.pingInterval
        val socketClient = client.newBuilder().apply {
            callTimeout(connectTimeout.inWholeMilliseconds, TimeUnit.MILLISECONDS)
            pingInterval(ping?.inWholeMilliseconds ?: 0L, TimeUnit.MILLISECONDS)
        }.build()
        val socket = try {
            socketClient.newWebSocket(link.request, link)
        } catch (e: Exception) {
            links.remove(link)
            throw DshTransportException("cannot open /api/remote.mux", e)
        }
        link.attach(socket)
        return try {
            opened.await()
            link
        } catch (e: kotlinx.coroutines.CancellationException) {
            links.remove(link)
            socket.cancel()
            throw e
        } catch (e: DshException) {
            links.remove(link)
            socket.cancel()
            throw e
        }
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
            client.dispatcher.cancelAll()
            client.connectionPool.evictAll()
            client.dispatcher.executorService.shutdown()
        } catch (error: Throwable) {
            record(error)
        }
        failure?.let { throw it }
    }

    private fun checkOpen() {
        if (!closed.get()) return
        throw DshClosedException("HttpWsCarrier is closed")
    }

    private fun request(path: String): Request.Builder = Request.Builder()
        .url(base.newBuilder().addPathSegments(path).build())
        .apply {
            hostHeader?.let { header("Host", it) }
            credential?.let { header("Cookie", it) }
        }

    private fun readRpcResponse(response: Response, rpcId: String, endpoint: String): DshRpcResult =
        response.use {
            val body = it.body?.string().orEmpty()
            if (it.code != 200) {
                throw DshHttpException(it.code, httpRpcStatusMessage(it.code, endpoint), body)
            }
            DshWire.decodeRpcResponse(body, rpcId, endpoint)
        }

    private suspend fun <T> withOptionalTimeout(
        timeout: Duration?,
        endpoint: String,
        block: suspend () -> T,
    ): T {
        if (timeout == null) return block()
        return try {
            withTimeout(timeout.inWholeMilliseconds) { block() }
        } catch (_: TimeoutCancellationException) {
            throw DshTransportException("$endpoint: timed out after $timeout")
        }
    }

    private class OkHttpMuxLink(
        val request: Request,
        private val opened: CompletableDeferred<Unit>,
        private val onClosed: (OkHttpMuxLink) -> Unit,
    ) : WebSocketListener(), DshMuxLink {
        private val lock = Any()
        private var socket: WebSocket? = null
        private var started = false
        private var closed = false
        private var lost = false
        private val pendingFrames = mutableListOf<JsonObject>()
        private var pendingLoss: Pair<DshCarrierLostException, Throwable?>? = null
        private var frameHandler: DshMuxFrameHandler? = null
        private var lossHandler: DshMuxLossHandler? = null

        fun attach(socket: WebSocket) = synchronized(lock) {
            if (closed) {
                socket.cancel()
                opened.completeExceptionally(DshClosedException("carrier closed before WebSocket opened"))
            } else {
                this.socket = socket
            }
        }

        override fun onOpen(webSocket: WebSocket, response: Response) {
            synchronized(lock) {
                socket = webSocket
                if (closed) {
                    webSocket.cancel()
                    opened.completeExceptionally(DshClosedException("carrier closed before WebSocket opened"))
                } else {
                    opened.complete(Unit)
                }
            }
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            val status = response?.code
            val body = runCatching { response?.body?.string().orEmpty() }.getOrDefault("")
            val cause = if (status != null) {
                DshHttpException(status, httpRpcStatusMessage(status, "remote.mux"), body)
            } else {
                DshTransportException("WebSocket failure: ${t.message ?: t.javaClass.simpleName}", t)
            }
            if (!opened.isCompleted) opened.completeExceptionally(cause)
            lose(DshCarrierLostException(cause.message ?: "WebSocket failure"), cause)
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            protocolFailure(DshProtocolException("binary WebSocket message"))
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            val frame = try {
                DshWire.decodeMuxFrame(text)
            } catch (e: DshProtocolException) {
                protocolFailure(e)
                return
            }
            synchronized(lock) {
                if (closed || lost) return
                if (started) frameHandler?.onFrame(frame) else pendingFrames.add(frame)
            }
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            lose(DshCarrierLostException("WebSocket closing ($code $reason)".trim()))
            webSocket.close(code, reason)
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            lose(DshCarrierLostException("WebSocket closed ($code $reason)".trim()))
        }

        override fun start(onFrame: DshMuxFrameHandler, onLost: DshMuxLossHandler) = synchronized(lock) {
            check(!started) { "DshMuxLink already started" }
            check(!closed) { "DshMuxLink is closed" }
            started = true
            frameHandler = onFrame
            lossHandler = onLost
            pendingFrames.forEach(onFrame)
            pendingFrames.clear()
            pendingLoss?.let { (failure, cause) -> onLost(failure, cause) }
            pendingLoss = null
        }

        override fun open(streamId: String, endpoint: String, payload: JsonObject) {
            require(streamId.isNotBlank())
            requireRemoteEndpoint(endpoint)
            send(DshWire.open(streamId, endpoint, payload))
        }

        override fun sendItem(streamId: String, value: kotlinx.serialization.json.JsonElement?) {
            require(streamId.isNotBlank())
            send(DshWire.item(streamId, value))
        }

        override fun endUplink(streamId: String) {
            require(streamId.isNotBlank())
            send(DshWire.end(streamId))
        }

        override fun cancel(streamId: String) {
            require(streamId.isNotBlank())
            send(DshWire.cancel(streamId))
        }

        override suspend fun close(code: Int, reason: String) {
            val current = synchronized(lock) {
                if (closed) return
                closed = true
                pendingFrames.clear()
                pendingLoss = null
                if (!opened.isCompleted) opened.completeExceptionally(DshClosedException("link closed"))
                socket
            }
            try {
                current?.close(code, reason)
            } finally {
                onClosed(this)
            }
        }

        private fun send(frame: JsonObject) {
            val current = synchronized(lock) {
                check(started) { "DshMuxLink not started" }
                check(!closed && !lost) { "DshMuxLink is closed" }
                socket ?: error("DshMuxLink has no WebSocket")
            }
            if (!current.send(frame.toString())) {
                lose(DshCarrierLostException("WebSocket send failed"))
            }
        }

        private fun protocolFailure(cause: DshProtocolException) {
            lose(DshCarrierLostException("protocol failure: ${cause.message}"), cause)
            socket?.close(4002, "invalid Remote stream frame")
        }

        private fun lose(failure: DshCarrierLostException, cause: Throwable? = null) {
            synchronized(lock) {
                if (closed || lost) return
                lost = true
                if (started) lossHandler?.onLost(failure, cause) else pendingLoss = failure to cause
            }
            onClosed(this)
        }
    }

    private companion object {
        val LOOPBACK = setOf("127.0.0.1", "::1", "localhost")

        fun validateAuthority(value: String) {
            require(value.isNotEmpty() && value.all { it in '!'..'~' && it != '%' } && !value.endsWith(':'))
            val uri = URI.create("http://$value")
            require(uri.rawAuthority == value && uri.rawUserInfo == null && uri.host != null)
            require(uri.port == -1 || uri.port in 1..65535)
        }

        fun validateCookie(value: String) {
            require(value.isNotBlank() && value.all { it in ' '..'~' }) { "Invalid session cookie header" }
        }
    }
}

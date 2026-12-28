package io.github.kouzakiumi.dsh_pocket.nativeclient

import io.github.kouzakiumi.dsh_pocket.core.protocol.DshHost
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.core.protocol.HttpUnary
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionSender
import io.github.kouzakiumi.dsh_pocket.core.protocol.SESSION_EVENTS
import io.github.kouzakiumi.dsh_pocket.core.protocol.LEGACY_SESSION_PAGE
import io.github.kouzakiumi.dsh_pocket.core.protocol.httpRequiresSignIn
import io.github.kouzakiumi.dsh_pocket.nativeclient.SessionWatch.Action
import io.github.kouzakiumi.dsh_pocket.nativeclient.SessionWatch.Reason
import java.io.Closeable
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.Semaphore
import java.util.concurrent.ThreadLocalRandom
import java.util.concurrent.TimeUnit
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONException
import org.json.JSONObject

/**
 * A passive reader for one engine. The owner supplies the complete Cookie
 * header for that engine. All watch mutations and callbacks are serialized
 * off the UI thread. Read the transcript inside onPublish, or copy its rows.
 */
class SessionTransport(
    baseUrl: String?,
    cookie: String? = null,
    private val readyTimeoutMs: Long = 15_000,
    private val retryDelayMs: Long = 500,
    private val snapshotTimeoutMs: Long = 15_000,
    private val onStopped: (SessionWatch, Reason, String?) -> Unit = { _, _, _ -> },
    private val onAuthRequired: () -> Unit = {},
    private val onConnectionStarted: () -> Unit = {},
    private val onPageStarted: () -> Unit = {},
    private val onPageCanceled: () -> Unit = {},
    hostHeader: String? = null,
    remotePingIntervalMs: Long = 15_000,
    private val remotePageTimeoutMs: Long = 120_000,
    private val carrier: DshCarrier? = null,
    private val onPublish: (SessionWatch) -> Unit,
) : Closeable {
    init {
        require((baseUrl == null) != (carrier == null))
        require(carrier == null || (cookie == null && hostHeader == null))
    }
    private val host = baseUrl?.let { DshHost(it, hostHeader) }
    private var credential = cookie?.also(DshHost.Companion::validateCookie)
    // A loopback forwarder can lose the remote engine while remaining up locally.
    private val directLoopback = host?.directLoopback == true
    private val client = OkHttpClient.Builder()
        .apply { if (host?.loopback == true) proxy(java.net.Proxy.NO_PROXY) }
        .followRedirects(false)
        .followSslRedirects(false)
        .pingInterval(
            if (directLoopback) 0 else remotePingIntervalMs,
            TimeUnit.MILLISECONDS,
        )
        .build()

    // Share the dispatcher and pool. Keep the handshake and direct local read
    // limits unchanged. A slow page on a forwarder must not hit OkHttp's
    // default 10s idle timeout before the remote request budget expires.
    private val pageClient = client.newBuilder().apply {
        if (directLoopback) {
            callTimeout(30, TimeUnit.SECONDS)
        } else {
            require(remotePageTimeoutMs > 0)
            callTimeout(remotePageTimeoutMs, TimeUnit.MILLISECONDS)
            readTimeout(remotePageTimeoutMs, TimeUnit.MILLISECONDS)
        }
    }.build()

    // Installed before the first subscribe only by a native interactive owner.
    internal var onHostEvent: ((HostEvent?, SessionSender?, MuxStreamOpener?) -> Unit)? = null
    internal var onFollowLost: ((SessionWatch) -> Unit)? = null

    private val closed = AtomicBoolean()
    private val queue = ScheduledThreadPoolExecutor(1) { task ->
        Thread(task, "session-transport").apply { isDaemon = true }
    }.apply {
        removeOnCancelPolicy = true
        setExecuteExistingDelayedTasksAfterShutdownPolicy(false)
    }

    private class Subscription {
        var retry: ScheduledFuture<*>? = null
        var deadline: ScheduledFuture<*>? = null
        var failures = 0
        var resyncs = 0
        var opening = false

        fun clearTimers() {
            retry?.cancel(false)
            retry = null
            deadline?.cancel(false)
            deadline = null
        }
    }

    private class PendingRead(val watch: SessionWatch, val callback: (SessionWatch?) -> Unit) {
        private val done = AtomicBoolean()
        fun complete(value: SessionWatch?) {
            if (done.compareAndSet(false, true)) callback(value)
        }
    }

    private val subscriptions = mutableMapOf<SessionWatch, Subscription>()
    private val pendingReads = ConcurrentHashMap.newKeySet<PendingRead>()
    private val draining = mutableMapOf<WebSocket, ScheduledFuture<*>>()
    private var active: Connection? = null
    private var reconnect: ScheduledFuture<*>? = null
    private var failures = 0
    private var needsAuth = false

    init {
        require(readyTimeoutMs > 0 && snapshotTimeoutMs > 0 && retryDelayMs in 1..30_000 && remotePingIntervalMs > 0)
    }

    fun subscribe(watch: SessionWatch) = post {
        if (watch.terminal || watch in subscriptions) return@post
        subscriptions[watch] = Subscription()
        val connection = active
        if (connection == null) connect() else connection.subscribe(watch)
    }

    fun cancel(watch: SessionWatch) = post {
        subscriptions.remove(watch)?.clearTimers()
        active?.cancel(watch)
        if (subscriptions.isEmpty()) {
            disconnect(idle = true)
            failures = 0
        }
    }

    /**
     * Pure read on the serial transport queue; never opens or mutates a watch.
     * Callers must serialize this with [close] (the owner monitor does). The
     * close task compensates reads cancelled by Android libcore's STPE shutdown.
     */
    fun readRows(watch: SessionWatch, onRows: (SessionWatch?) -> Unit) {
        if (closed.get()) {
            onRows(null)
            return
        }
        val read = PendingRead(watch, onRows)
        pendingReads.add(read)
        try {
            queue.execute {
                pendingReads.remove(read)
                read.complete(if (!closed.get() && watch in subscriptions) watch else null)
            }
        } catch (e: RejectedExecutionException) {
            pendingReads.remove(read)
            read.complete(null)
            if (!closed.get()) throw e
        }
    }

    /** Scrollback is independent of repair. Do not stall live frames while
     * the user waits for an older turn. Complete even on shutdown. */
    internal fun history(
        watch: SessionWatch, before: Int, through: Int, mode: HistoryMode, done: (HistoryPage?) -> Unit,
    ) {
        readRows(watch) { readable ->
            val connection = active
            if (readable == null || connection == null || readable.awaitingSnapshot ||
                through > readable.transcript.cursor) {
                done(null)
            } else {
                connection.history(watch, before, through, mode, done)
            }
        }
    }

    /** Only an explicit credential refresh may restart an auth-refused connection. */
    fun resume(cookie: String) {
        require(carrier == null) { "Tunnel authentication belongs to the connection owner" }
        DshHost.validateCookie(cookie)
        post {
            if (!needsAuth) return@post
            credential = cookie
            needsAuth = false
            failures = 0
            connect()
        }
    }

    /**
     * Opens one generic Remote stream on the current socket. If no socket is active at
     * execution time the listener gets [MuxStreamListener.onLost] asynchronously. Raw
     * streams never reopen on another socket; the owning connection reports `onLost` on dispose.
     */
    internal fun openStream(endpoint: String, args: JSONObject, listener: MuxStreamListener): Closeable {
        val streamId = UUID.randomUUID().toString()
        val done = AtomicBoolean(false)
        val openArgs = JSONObject(args.toString())
        post {
            if (done.get()) return@post
            val conn = active
            if (closed.get() || conn == null) listener.onLost()
            else conn.openMux(streamId, endpoint, openArgs, listener)
        }
        return Closeable {
            if (done.compareAndSet(false, true)) post { active?.cancelMux(streamId) }
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        queue.execute {
            disconnect()
            draining.keys.forEach { it.cancel() }
            draining.clear()
            subscriptions.clear()
            pendingReads.forEach { it.complete(null) }
            pendingReads.clear()
            credential = null
            client.dispatcher.cancelAll()
            client.connectionPool.evictAll()
            client.dispatcher.executorService.shutdown()
            queue.shutdown()
        }
    }

    private fun post(run: () -> Unit) {
        if (closed.get()) return
        try {
            queue.execute { if (!closed.get()) run() }
        } catch (e: RejectedExecutionException) {
            if (!closed.get()) throw e
        }
    }

    private fun later(delay: Long, run: () -> Unit) =
        queue.schedule({ if (!closed.get()) run() }, delay, TimeUnit.MILLISECONDS)

    private fun delay(attempt: Int): Long {
        val cap = (retryDelayMs shl attempt.coerceIn(0, 14)).coerceAtMost(10_000)
        return ThreadLocalRandom.current().nextLong((cap + 1) / 2, cap + 1)
    }

    private fun connect() {
        if (subscriptions.isEmpty() || active != null || reconnect != null || needsAuth || closed.get()) return
        val connection = Connection()
        active = connection
        connection.open()
    }

    private fun disconnect(idle: Boolean = false) {
        reconnect?.cancel(false)
        reconnect = null
        val connection = active
        active = null
        connection?.dispose(idle)
        subscriptions.values.forEach { it.clearTimers() }
    }

    private fun request(path: String): Request.Builder = checkNotNull(host).request(path, credential)

    // Scrollback, forks and receipt scans must be able to progress independently.
    private data class HistoryKey(val watch: SessionWatch, val mode: HistoryMode)

    /** Every socket, page call and timer belongs to exactly one generation. */
    private inner class Connection : WebSocketListener() {
        private val rawOpener: MuxStreamOpener = { endpoint, args, listener ->
            openStream(endpoint, args, listener)
        }
        private val mux = SessionMux().also { reader ->
            onHostEvent?.let { observe ->
                // Share the connection pool and dispatcher with this reader. Credentials
                // belong to this exact socket. A resumed login creates a new Connection.
                val unary = if (carrier != null) SessionSender.Tunnel(carrier)
                else SessionSender.Http(HttpUnary(client.newBuilder().retryOnConnectionFailure(false)
                    .readTimeout(0, TimeUnit.MILLISECONDS).callTimeout(120, TimeUnit.SECONDS)
                    // The cookie may expire while the WebSocket stays open. Retire the exact
                    // socket that issued this request, including binary uploads. An RPC-level
                    // refusal inside a successful HTTP response does not expire the login.
                    .addInterceptor { chain ->
                        chain.proceed(chain.request()).also { response ->
                            val status = response.code
                            if (httpRequiresSignIn(status)) post { failed(status) }
                        }
                    }
                    .build(), checkNotNull(host), credential))
                reader.onHostEvent = { event -> observe(event, unary, if (event == null) null else rawOpener) }
            }
        }
        // OkHttp calls onMessage serially on its reader. Backpressure here
        // bounds queued JSON strings before the per-watch history buffer.
        private val incoming = Semaphore(32)
        @Volatile private var disposed = false
        private lateinit var socket: WebSocket
        private val scrollback = mutableMapOf<HistoryKey, Pair<String, (HistoryPage?) -> Unit>>()
        private val pages = mutableMapOf<String, () -> Unit>()
        private val tunnel: CarrierSessionLink? = carrier?.let { remote ->
            CarrierSessionLink(remote, readyTimeoutMs, remotePageTimeoutMs, ::post, deliver = { frame ->
                // Callbacks may be synchronous during open, so never block the serial queue.
                if (!disposed && incoming.tryAcquire()) {
                    post {
                        incoming.release()
                        if (active === this) {
                            val wire = try { frame.toWireValue() as JSONObject } catch (_: Exception) { return@post failed() }
                            receive(wire)
                        }
                    }
                } else if (!disposed) post { failed() }
            }, lost = ::failed)
        }
        private var deadline: ScheduledFuture<*>? = null

        fun open() {
            onConnectionStarted()
            // close() can win while the owner callback waits for its monitor.
            if (closed.get() || disposed) return
            if (tunnel != null) tunnel.open { if (active === this && !disposed) send(mux.opening) }
            else socket = client.newWebSocket(request("api/remote.mux").build(), this)
            deadline = later(readyTimeoutMs) { failed() }
            subscriptions.keys.forEach(::subscribe)
        }

        fun subscribe(watch: SessionWatch) {
            mux.subscribe(watch)?.let { dispatch(SessionMux.Delivery(watch, it)) }
        }

        fun cancel(watch: SessionWatch) {
            cancelHistory(watch)
            mux.cancel(watch)?.let { stop(it) }
        }

        fun openMux(streamId: String, endpoint: String, args: JSONObject, listener: MuxStreamListener) {
            if (disposed) listener.onLost() else {
                mux.openRaw(streamId, endpoint, args, listener)
                flushRawOutbound()
            }
        }

        fun cancelMux(streamId: String) {
            if (disposed) return
            mux.cancelRaw(streamId)
            flushRawOutbound()
        }

        private fun flushRawOutbound() {
            val frames = mux.takeRawOutbound()
            for (frame in frames) {
                if (active !== this || closed.get() || disposed) break
                send(frame)
            }
        }

        fun dispose(idle: Boolean) {
            disposed = true
            onHostEvent?.invoke(null, null, null)
            incoming.release() // Wake a reader even when shutdown skips queued work.
            deadline?.cancel(false)
            mux.close()
            scrollback.keys.toList().forEach(::cancelHistory)
            pages.values.forEach(::cancelPage)
            pages.clear()
            tunnel?.close()
            if (!::socket.isInitialized) return
            // Only idle sockets need to flush queued stream cancels. A new
            // subscriber never waits for this peer to acknowledge the close.
            if (idle && mux.ready && socket.close(1000, null)) {
                draining[socket] = later(1_000) {
                    draining.remove(socket)
                    socket.cancel()
                }
            } else socket.cancel()
        }

        private fun cancelPage(cancel: () -> Unit) {
            cancel()
            onPageCanceled()
        }

        private fun failed(status: Int? = null) {
            if (active !== this || closed.get()) return
            disconnect()
            if (httpRequiresSignIn(status)) {
                credential = null
                needsAuth = true
                onAuthRequired()
            } else if (status != null && status in 400..499) {
                val refused = subscriptions.keys.toList()
                refused.forEach { it.terminal = true }
                subscriptions.clear()
                refused.forEach { onStopped(it, Reason.REFUSED, null) }
            } else if (subscriptions.isNotEmpty()) {
                reconnect = later(delay(failures++)) {
                    reconnect = null
                    connect()
                }
            }
        }

        private fun send(frame: JSONObject) {
            if (active !== this) return
            if (tunnel != null) tunnel.send(frame) else if (!socket.send(frame.toString())) failed()
        }

        override fun onOpen(webSocket: WebSocket, response: Response) = post {
            send(mux.opening)
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            val status = response?.code
            post { terminated(status) }
        }

        private fun terminated(status: Int? = null) {
            draining.remove(socket)?.cancel(false)
            failed(status)
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) = post { failed() }
        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = post { terminated() }
        override fun onMessage(webSocket: WebSocket, bytes: ByteString) = post { failed() }

        override fun onMessage(webSocket: WebSocket, text: String) {
            if (disposed) return
            incoming.acquireUninterruptibly()
            post {
                incoming.release()
                if (active === this) receive(text)
            }
        }

        private fun receive(text: String) {
            val frame = try { JSONObject(text) } catch (_: JSONException) { return failed() }
            receive(frame)
        }

        private fun receive(frame: JSONObject) {
            if (jStr(frame, "streamId").isNullOrEmpty() || jStr(frame, "type") !in FRAME_TYPES) {
                return failed()
            }
            val deliveries = mux.receive(frame)
            if (mux.closed) return failed()
            if (mux.ready) {
                deadline?.cancel(false)
                deadline = null
            }
            deliveries.forEach(::dispatch)
            flushRawOutbound()
        }

        private fun stop(action: Action.Stop) {
            action.cancelRpcId?.let { pages.remove(it)?.let(::cancelPage) }
            action.cancels.forEach(::send)
        }

        private fun dispatch(delivery: SessionMux.Delivery) {
            if (active !== this || closed.get()) return
            val watch = delivery.watch ?: return
            val sub = subscriptions[watch] ?: return
            when (val action = delivery.action) {
                is Action.Send -> {
                    sub.opening = true
                    sub.deadline = later(snapshotTimeoutMs) {
                        if (active === this && subscriptions[watch] === sub) {
                            mux.cancel(watch)?.let { stopped(watch, sub, it.copy(reason = Reason.TIMEOUT)) }
                        }
                    }
                    send(action.frame)
                }
                is Action.Page -> {
                    sub.clearTimers()
                    page(action)
                }
                is Action.Publish -> {
                    // A snapshot establishes a healthy baseline. Only a
                    // subsequent clean live frame ends a sequence of gaps.
                    sub.failures = 0
                    if (!sub.opening) sub.resyncs = 0
                    sub.opening = false
                    sub.clearTimers()
                    failures = 0
                    onPublish(watch)
                }
                is Action.Stop -> stopped(watch, sub, action)
            }
        }

        private fun stopped(watch: SessionWatch, sub: Subscription, action: Action.Stop) {
            onFollowLost?.invoke(watch)
            sub.clearTimers()
            cancelHistory(watch)
            stop(action)
            if (action.publish) onPublish(watch)
            if (active !== this || closed.get()) return
            val attempt = when (action.reason) {
                Reason.RESYNC, Reason.OVERFLOW -> ++sub.resyncs
                else -> ++sub.failures
            }
            if (action.reason == Reason.REFUSED || attempt >= 6) {
                watch.terminal = true
                subscriptions.remove(watch)
                if (subscriptions.isEmpty()) disconnect(idle = true)
                onStopped(watch, action.reason, action.code)
                return
            }
            sub.retry = later(delay(attempt - 1)) {
                sub.retry = null
                if (active === this && subscriptions[watch] === sub) subscribe(watch)
            }
        }

        private fun cancelHistory(watch: SessionWatch) {
            for (mode in HistoryMode.entries) cancelHistory(HistoryKey(watch, mode))
        }

        private fun cancelHistory(key: HistoryKey) {
            val (id, done) = scrollback.remove(key) ?: return
            pages.remove(id)?.let(::cancelPage)
            done(null)
        }

        fun history(watch: SessionWatch, before: Int, through: Int, mode: HistoryMode, done: (HistoryPage?) -> Unit) {
            val key = HistoryKey(watch, mode)
            if (key in scrollback) return done(null)
            val action = watch.older(before, through, mode)
            scrollback[key] = action.rpcId to done
            page(action) { data ->
                scrollback.remove(key)
                val page = data?.let { SessionPageReply.decode(it, action.rpcId) }
                // Never merge a page with a gap, overlap or non-advancing cursor.
                val accepted = page?.takeIf {
                    // A fork needs the preceding event even on the last page.
                    if (it.events.isEmpty()) return@takeIf mode != HistoryMode.FORK && !it.hasMore
                    val first = before - it.events.size
                    first >= 0 &&
                        it.events.withIndex().all { (i, event) ->
                            event.seq == first + i && event.type.isNotEmpty() && jLong(event.wire, "time") != null
                        }
                }
                done(accepted)
            }
        }

        private fun page(action: Action.Page, historyReply: ((JSONObject?) -> Unit)? = null) {
            val id = action.rpcId
            fun completePage(status: Int?, data: JSONObject?) {
                if (active !== this || pages.remove(id) == null) return
                if (httpRequiresSignIn(status)) return failed(status)
                if (historyReply != null) historyReply(data)
                else mux.page(id, data, status)?.let(::dispatch)
            }
            onPageStarted()
            if (tunnel != null) {
                pages[id] = tunnel.page(action, ::completePage)
                return
            }
            sendPage(action, SESSION_EVENTS, ::completePage)
        }

        private fun sendPage(action: Action.Page, endpoint: String, done: (Int?, JSONObject?) -> Unit) {
            val id = action.rpcId
            val body = if (endpoint == SESSION_EVENTS) action.body else
                JSONObject(action.body.toString()).put("method", endpoint)
            val request = request("api/$endpoint").post(body.toString().toRequestBody(JSON)).build()
            val call = pageClient.newCall(request)
            pages[id] = call::cancel
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) = complete(null, null)

                override fun onResponse(call: Call, response: Response) {
                    val data = response.use {
                        if (!it.isSuccessful) null else try {
                            it.body?.string()?.let(::JSONObject)
                        } catch (_: IOException) {
                            null
                        } catch (_: JSONException) {
                            null
                        }
                    }
                    complete(response.code, data)
                }

                private fun complete(status: Int?, data: JSONObject?) = post {
                    if (active !== this@Connection || !pages.containsKey(id)) return@post
                    val result = data?.optJSONObject("result")
                    val error = result?.optJSONObject("error")
                    val absent = status == 404 || (data?.opt("type") == "server-response" && data.opt("rpcId") == id &&
                        result?.opt("ok") == false && error?.opt("code") == "gateway/invocation-unavailable" &&
                        error.optJSONObject("details")?.opt("endpoint") == SESSION_EVENTS)
                    if (endpoint == SESSION_EVENTS && absent) sendPage(action, LEGACY_SESSION_PAGE, done)
                    else done(status, data)
                }
            })
        }
    }

    private companion object {
        val JSON = "application/json; charset=utf-8".toMediaType()
        val FRAME_TYPES = setOf("item", "end", "error")
    }
}

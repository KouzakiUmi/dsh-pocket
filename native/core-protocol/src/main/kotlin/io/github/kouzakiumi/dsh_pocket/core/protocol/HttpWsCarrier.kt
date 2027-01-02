package io.github.kouzakiumi.dsh_pocket.core.protocol

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.Call
import okhttp3.Callback
import okhttp3.ConnectionPool
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okio.BufferedSink
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString

private object PluginConfigRequest

class VoiceScribeInactive : Exception("Voice settings plugin unavailable")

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
 * Workspace byte windows and Office previews accept a bounded multipart
 * attachment in addition to JSON. Other endpoints keep their JSON contract.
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

    private val host = DshHost(baseUrl, hostHeader)
    private val credential = cookie?.also(DshHost.Companion::validateCookie)
    private val directLoopback = host.directLoopback
    private val closed = AtomicBoolean()
    private val links = ConcurrentHashMap.newKeySet<OkHttpMuxLink>()
    private val execution = ConcurrentHashMap.newKeySet<ExecHostSocket>()

    private val client = OkHttpClient.Builder()
        .apply { if (host.loopback) proxy(java.net.Proxy.NO_PROXY) }
        .connectionPool(ConnectionPool(5, 4, TimeUnit.SECONDS))
        .retryOnConnectionFailure(false)
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(connectTimeout.inWholeMilliseconds, TimeUnit.MILLISECONDS)
        .readTimeout(0L, TimeUnit.MILLISECONDS)
        .callTimeout(callTimeout.inWholeMilliseconds, TimeUnit.MILLISECONDS)
        .build()

    init {
        require(connectTimeout > Duration.ZERO)
        require(callTimeout > Duration.ZERO)
    }

    private val unary = HttpUnary(client, host, credential)

    override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
        checkOpen()
        return unary.call(endpoint, args, timeout) { call, callback ->
            synchronized(closed) {
                checkOpen()
                call.enqueue(callback)
            }
        }
    }

    /** Read this login's Host release without opening a session. The caller rechecks the
     * current registration afterwards. A new registration must never inherit an old version. */
    suspend fun sessionRelease(): String? {
        if (closed.get()) return null
        val version = try {
            unary.sessionRelease { call, callback ->
                synchronized(closed) {
                    checkOpen()
                    call.enqueue(callback)
                }
            }
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            throw cancel
        } catch (_: Exception) {
            null
        }
        return version?.takeUnless { closed.get() }
    }

    /** The bundled router speaks a raw connection request instead of a Typert args object. */
    suspend fun modelWindowRequest(method: String, payload: JsonObject): JsonObject {
        checkOpen()
        return unary.modelWindowRequest(method, payload) { call, callback ->
            synchronized(closed) {
                checkOpen()
                call.enqueue(callback)
            }
        }
    }

    /** Timeline edits only exist on direct HTTP. Do not probe by writing or retry failed edits. */
    suspend fun timelineEdit(payload: JsonObject): JsonObject? {
        checkOpen()
        return unary.timelineEdit(payload) { call, callback ->
            synchronized(closed) {
                checkOpen()
                call.enqueue(callback)
            }
        }
    }

    /** The DSH Go bridge exposes plugin configuration only on the authenticated HTTP mount. */
    suspend fun pluginConfig(entryId: String? = null, update: JsonObject? = null): JsonElement? {
        checkOpen()
        return unary.pluginConfig(entryId, update) { call, callback ->
            synchronized(closed) {
                checkOpen()
                call.enqueue(callback)
            }
        }.also { checkOpen() }
    }

    /** The voice plugin owns a fixed REST mount. Check its live registration on this exact
     * authenticated carrier before every read, write and readback. Never accept a URL or raw patch. */
    suspend fun voiceScribeSettings(
        entryId: String, language: String? = null, polishPrompt: String? = null, current: () -> Boolean,
    ): JsonObject? {
        require(entryId.isNotBlank() && (language == null || polishPrompt == null))
        val prompt = polishPrompt?.trim()
        require(prompt == null || prompt.length <= 8000)
        fun verify() {
            checkOpen()
            check(credential != null && current()) { "Voice settings login changed" }
        }
        verify()
        val readOnly = language == null && prompt == null
        val endpoint = "pluginInventory/list"
        check(allowsEndpoint(endpoint))
        val inventoryResult = call(endpoint, JsonObject(emptyMap()), 15.seconds)
        if (readOnly && inventoryResult is DshRpcResult.Error &&
            inventoryResult.error.code in STARTUP_RETRY_CODES) {
            throw inventoryResult.error
        }
        val inventory = (inventoryResult as? DshRpcResult.Ok)?.value as? JsonObject
        verify()
        // A failed roster RPC does not establish that the selected plugin was removed.
        val entries = inventory?.get("entries") as? JsonArray
            ?: throw DshProtocolException("Voice plugin inventory unavailable")
        val entry = entries.filterIsInstance<JsonObject>().singleOrNull { it["entryId"] == JsonPrimitive(entryId) }
        if (readOnly && entry != null && entry["moduleName"] == JsonPrimitive("dsh-voice-scribe") &&
            entry["enabled"] == JsonPrimitive(true) && entry["fiberPhase"] == JsonPrimitive("starting")) {
            throw DshRemoteException("not-ready", "Voice plugin starting")
        }
        if (entry == null || entry["moduleName"] != JsonPrimitive("dsh-voice-scribe") ||
            entry["enabled"] != JsonPrimitive(true) || entry["fiberPhase"] != JsonPrimitive("active")) {
            throw VoiceScribeInactive()
        }
        return unary.voiceScribeSettings(language?.trim(), prompt) { call, callback ->
            synchronized(closed) {
                verify()
                call.enqueue(callback)
            }
        }.also { verify() }
    }

    /** A fresh authenticated capability read. A missing bridge never grants deletion. */
    suspend fun supportsSessionDeletion(): Boolean = sessionDeletion(null)

    suspend fun deleteSessionPermanently(id: String) {
        require(id.isNotBlank() && id.length <= 256 && id.none { it.code < 32 || it.code == 127 })
        sessionDeletion(id)
    }

    private suspend fun sessionDeletion(id: String?): Boolean {
        checkOpen()
        return unary.sessionDeletion(id) { call, callback ->
            synchronized(closed) {
                checkOpen()
                call.enqueue(callback)
            }
        }
    }

    /** DS Bot HTTP uses a plain envelope, independent of the session RPC protocol. */
    suspend fun botCall(envelope: JsonObject, timeout: Duration? = null) =
        unary.botCall(envelope, timeout) { call, callback ->
            synchronized(closed) {
                checkOpen()
                call.enqueue(callback)
            }
        }

    suspend fun watchBots(changed: () -> Unit) = watchBotEvents { _, _ -> changed() }

    /** Only complete SSE records reach the consumer. Keep both a line and a record budget:
     * a sender could otherwise stream an unbounded series of short data lines. */
    suspend fun watchBotEvents(receive: (String, JsonObject) -> Unit) = withContext(Dispatchers.IO) {
        checkOpen()
        val stream = client.newBuilder().callTimeout(0, TimeUnit.MILLISECONDS)
            .readTimeout(50, TimeUnit.SECONDS).build()
        val call = stream.newCall(request("api/bot/feed").header("Accept", "text/event-stream").build())
        val monitor = launch(start = CoroutineStart.UNDISPATCHED) {
            try { awaitCancellation() } finally { call.cancel() }
        }
        try {
            ensureActive()
            call.execute().use { response ->
                if (response.code != 200) throw DshHttpException(response.code, "DS Bot feed unavailable")
                val source = response.body?.source() ?: throw DshProtocolException("Missing Bot feed")
                var event = "message"
                val data = StringBuilder()
                while (!source.exhausted()) {
                    ensureActive()
                    checkOpen()
                    val line = source.readUtf8LineStrict(4L * 1024 * 1024)
                    if (line.isEmpty()) {
                        if (data.isNotEmpty()) {
                            val value = try {
                                kotlinx.serialization.json.Json.parseToJsonElement(data.toString()) as? JsonObject
                            } catch (_: IllegalArgumentException) { null }
                            receive(event, value ?: JsonObject(emptyMap()))
                            data.clear()
                        }
                        event = "message"
                    } else when (line.substringBefore(':')) {
                        "event" -> event = line.substringAfter(':', "").removePrefix(" ")
                        "data" -> {
                            if (data.length + line.length > 4 * 1024 * 1024) {
                                throw DshProtocolException("DS Bot feed event too large")
                            }
                            data.append(line.substringAfter(':', "").removePrefix(" ")).append('\n')
                        }
                    }
                }
            }
        } finally { monitor.cancel() }
    }

    /** The same HTTP route as packages/dsh_client/lib/src/session_export.dart, including descendants.
     * Keep the caller's private staging stream open until the reader has really stopped on cancellation. */
    suspend fun exportSessionLog(sessionId: String, output: java.io.OutputStream) = withContext(Dispatchers.IO) {
        require(sessionId.isNotBlank())
        checkOpen()
        val base = request("api/session.export").get().build()
        val url = base.url.newBuilder().addQueryParameter("sessionId", sessionId)
            .addQueryParameter("includeDescendants", "true").build()
        val call = client.newCall(base.newBuilder().url(url).build())
        call.timeout().timeout(5, TimeUnit.MINUTES)
        val monitor = launch(start = CoroutineStart.UNDISPATCHED) {
            try { awaitCancellation() } finally { call.cancel() }
        }
        try {
            ensureActive()
            call.execute().use { response ->
                if (response.code != 200) throw DshHttpException(response.code, "session.export rejected")
                val input = response.body?.byteStream() ?: throw DshProtocolException("Missing session archive")
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    checkOpen()
                    val count = input.read(buffer)
                    if (count == -1) break
                    output.write(buffer, 0, count)
                }
                output.flush()
                checkOpen()
            }
        } catch (error: java.io.IOException) {
            ensureActive()
            throw DshTransportException("session.export interrupted", error)
        } finally {
            monitor.cancel()
        }
    }

    /** The Host may prepare a DeepSeek export for minutes before its next progress line.
     * Share the login's dispatcher so close() still tears down this one-shot POST. */
    internal fun workspaceImportCall(archiveWorkspace: String?, body: RequestBody): Call {
        checkOpen()
        val route = if (archiveWorkspace == null) "account" else "archive"
        val base = request("api/deepseek-chat-import/$route")
            .header("Accept", "application/x-ndjson").post(body).build()
        val request = if (archiveWorkspace == null) base else base.newBuilder().url(
            base.url.newBuilder().addQueryParameter("workspaceId", archiveWorkspace).build(),
        ).build()
        return client.newBuilder().callTimeout(0, TimeUnit.MILLISECONDS)
            .addInterceptor { chain ->
                if (closed.get()) throw java.io.IOException("Retired import")
                chain.proceed(chain.request())
            }.build().newCall(request)
    }

    /** This route is never forwarded. The caller also owns and rechecks the actual managed run. */
    suspend fun withExecHostChannel(
        port: Int, current: () -> Boolean, run: suspend (ExecHostChannel) -> Unit,
    ) {
        checkOpen()
        val upgrade = request(EXEC_HOST_CHANNEL).build()
        require(directLoopback && credential != null &&
            upgrade.url.toString() == "http://127.0.0.1:$port/$EXEC_HOST_CHANNEL")
        val link = ExecHostSocket { !closed.get() && current() }
        synchronized(closed) { checkOpen(); execution.add(link) }
        try {
            val liveClient = client.newBuilder().callTimeout(0, TimeUnit.MILLISECONDS)
                .pingInterval(15, TimeUnit.SECONDS).build()
            link.open(liveClient, upgrade)
            run(link)
        } finally {
            execution.remove(link)
            link.stop()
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
            withOptionalTimeout(options.readyTimeout, "remote.mux") { opened.await() }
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
        synchronized(closed) { if (!closed.compareAndSet(false, true)) return }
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
        execution.forEach { it.stop() }
        execution.clear()
        try {
            // onOpen resumes the caller while OkHttp still accounts for the upgrade as a
            // running GET. Cancelling it would tear down the socket before its close frame.
            (client.dispatcher.queuedCalls() + client.dispatcher.runningCalls())
                .filter { it.request().method == "POST" || it.request().tag() === WebBoot ||
                    it.request().tag() === PluginConfigRequest ||
                    it.request().url.encodedPath.endsWith("/dsh-go/v1/sessions/deletion") ||
                    it.request().url.encodedPath.endsWith("/api/session.export") ||
                    it.request().url.encodedPath.endsWith("/api/bot/feed") }
                .forEach { it.cancel() }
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

    private fun request(path: String): Request.Builder = host.request(path, credential)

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
                when {
                    started -> frameHandler?.invoke(frame)
                    pendingFrames.size < 32 -> pendingFrames.add(frame)
                    else -> protocolFailure(DshProtocolException("too many frames before start"))
                }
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
            val queued = pendingFrames.toList()
            pendingFrames.clear()
            for (frame in queued) {
                if (closed) break
                onFrame(frame)
            }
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
                if (started) lossHandler?.invoke(failure, cause) else pendingLoss = failure to cause
            }
            onClosed(this)
        }
    }
}

/** Shared one-shot RPC codec. The owner may fence enqueue against a concurrent host switch. */
internal class HttpUnary(
    private val client: OkHttpClient,
    private val host: DshHost,
    private val credential: String?,
) {
    // The engine can retire idle HTTP/1 sockets before OkHttp probes an idle POST.
    // An Agent call may be a write (including cancel), so don't borrow a connection
    // left over from a previous request. Share authentication, dispatcher and timeouts.
    private val delivery = client.newBuilder()
        .connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS))
        .retryOnConnectionFailure(false)
        .build()

    suspend fun call(
        endpoint: String,
        args: JsonObject,
        timeout: Duration? = null,
        enqueue: (Call, Callback) -> Unit = { call, callback -> call.enqueue(callback) },
    ): DshRpcResult {
        requireRemoteEndpoint(endpoint)
        require(timeout == null || timeout > Duration.ZERO)
        val rpcId = newRpcId()
        // A 503 Retry-After response must never replay a write.
        val bytes = DshWire.rpcRequest(rpcId, endpoint, args).toString().encodeToByteArray()
        val request = host.request("api/$endpoint", credential).post(oneShot(bytes, DshWire.JSON)).build()
        return exchange(request, endpoint, timeout, enqueue) { readRpcResponse(it, rpcId, endpoint) }
    }

    suspend fun sessionRelease(enqueue: (Call, Callback) -> Unit): String? {
        val request = host.request("", credential).tag(WebBoot).get().build()
        val result = exchange(request, "session release", 1.seconds, enqueue) { response ->
            response.use {
                if (it.code != 200) return@use DshRpcResult.Ok(null)
                val body = it.body ?: return@use DshRpcResult.Ok(null)
                if (body.source().request(WebBoot.MAX_BYTES + 1L)) return@use DshRpcResult.Ok(null)
                DshRpcResult.Ok(WebBoot.release(body.source().readUtf8()))
            }
        }
        return ((result as? DshRpcResult.Ok)?.value as? JsonPrimitive)?.content
    }

    suspend fun modelWindowRequest(
        method: String,
        payload: JsonObject,
        enqueue: (Call, Callback) -> Unit,
    ): JsonObject {
        require(method in setOf("model.list", "model.params", "model.setParams", "plan.snapshot",
            "plan.setModelParams", "workbuddy.models", "workbuddy.setModelParams", "managed.models",
            "managed.setModelParams", "apikey.snapshot", "apikey.setModelParams"))
        val rpcId = newRpcId()
        val endpoint = "unified-router"
        val bytes = DshWire.connectionRequest(rpcId, endpoint, buildJsonObject {
            put("method", method)
            put("payload", payload)
        }).toString().encodeToByteArray()
        val request = host.request("api/$endpoint", credential).post(oneShot(bytes, DshWire.JSON)).build()
        val result = exchange(request, endpoint, 8.seconds, enqueue) { response ->
            response.use {
                if (it.code != 200) throw DshHttpException(it.code, "Router unavailable")
                val body = it.body ?: throw DshProtocolException("No router response")
                if (body.source().request(2L * 1024 * 1024 + 1)) throw DshProtocolException("Oversize router response")
                DshWire.decodeRpcResponse(body.source().readUtf8(), rpcId, endpoint)
            }
        }
        return when (result) {
            is DshRpcResult.Error -> throw result.error
            is DshRpcResult.Ok -> result.value as? JsonObject ?: throw DshProtocolException("No router result")
        }
    }

    suspend fun timelineEdit(payload: JsonObject, enqueue: (Call, Callback) -> Unit): JsonObject? {
        val action = payload["action"] as? JsonPrimitive
        require(action != null && action.isString && action.content.isNotBlank())
        val rpcId = newRpcId()
        val bytes = DshWire.connectionRequest(rpcId, "edit", payload).toString().encodeToByteArray()
        // The plugin owns this mount. It expects the raw edit at payload, without Typert args.
        val path = "timeline/edit"
        val request = host.request(path, credential).post(oneShot(bytes, DshWire.JSON)).build()
        val result = try {
            exchange(request, path, null, enqueue) { readRpcResponse(it, rpcId, path) }
        } catch (failure: DshHttpException) {
            if (failure.statusCode == 404) return null
            throw failure
        }
        return when (result) {
            is DshRpcResult.Error -> throw result.error
            is DshRpcResult.Ok -> (result.value as? JsonObject)?.takeIf { it["action"] == action }
                ?: throw DshProtocolException("timeline: invalid edit result action")
        }
    }

    suspend fun pluginConfig(
        entryId: String?, update: JsonObject?, enqueue: (Call, Callback) -> Unit,
    ): JsonElement? {
        val path = "dsh-go/v1/plugin-config"
        val base = host.request(path, credential).tag(PluginConfigRequest).build()
        val builder = base.newBuilder()
        if (entryId != null) {
            require(entryId.isNotBlank() && entryId.length <= 512 && entryId !in setOf(".", "..") &&
                entryId.none { it.isISOControl() })
            builder.url(base.url.newBuilder().addPathSegment(entryId).build())
        }
        if (update != null) {
            require(entryId != null && update.keys == setOf("revision", "ops") &&
                (update["revision"] as? JsonPrimitive)?.isString == true &&
                (update["ops"] as? JsonArray)?.isNotEmpty() == true)
            val bytes = update.toString().encodeToByteArray()
            require(bytes.size <= 512 * 1024)
            builder.post(oneShot(bytes, DshWire.JSON))
        }
        val result = exchange(builder.build(), path, if (update == null) 10.seconds else 60.seconds, enqueue) { response ->
            response.use {
                // The response status is authoritative even if the diagnostic body is truncated.
                if (update == null && httpRequiresSignIn(it.code)) {
                    throw DshHttpException(it.code, "Plugin configuration unavailable")
                }
                val body = it.body
                val json = if (body != null && body.contentType()?.type == "application" &&
                    body.contentType()?.subtype == "json" && !body.source().request(8L * 1024 * 1024 + 1)) {
                    runCatching { kotlinx.serialization.json.Json.parseToJsonElement(body.string()) }.getOrNull()
                } else null
                val map = json as? JsonObject
                if (it.code != 200) {
                    val error = map?.get("error") as? JsonObject ?: map
                    val code = (error?.get("code") as? JsonPrimitive)?.takeIf { c -> c.isString }?.content
                    if (entryId == null && it.code == 404 && code == null) return@use DshRpcResult.Ok(null)
                    // The bridge returns a structured 503 while configEditor or pluginManager is
                    // starting. Preserve the HTTP status for readWhenReady.
                    // Writes keep their existing business error and readback semantics.
                    if (update == null && it.code == 503 && code == "host-unavailable") {
                        throw DshHttpException(it.code, "Plugin configuration unavailable")
                    }
                    if (code != null && code.matches(Regex("[a-z][a-z0-9-]{0,79}"))) {
                        throw DshRemoteException("plugin-config/$code", "Host refused plugin configuration")
                    }
                    throw DshHttpException(it.code, "Plugin configuration unavailable")
                }
                if (entryId == null) {
                    val rows = json as? JsonArray ?: map?.get("entries") as? JsonArray
                        ?: throw DshProtocolException("Invalid plugin configuration list")
                    DshRpcResult.Ok(rows)
                } else {
                    val row = (map?.get("entry") as? JsonObject) ?: map
                    if (row == null || row["v"] != JsonPrimitive(1) || row["entryId"] != JsonPrimitive(entryId)) {
                        throw DshProtocolException("Mismatched plugin configuration")
                    }
                    DshRpcResult.Ok(row)
                }
            }
        }
        return (result as DshRpcResult.Ok).value
    }

    suspend fun voiceScribeSettings(
        language: String?, prompt: String?, enqueue: (Call, Callback) -> Unit,
    ): JsonObject? {
        val read = language == null && prompt == null
        val bytes = buildJsonObject {
            put("action", if (read) "get-settings" else "set-settings")
            if (!read) putJsonObject("patch") {
                if (language != null) put("language", language) else put("polishPrompt", checkNotNull(prompt))
            }
        }.toString().encodeToByteArray()
        val request = host.request("voice-input", checkNotNull(credential))
            .post(oneShot(bytes, DshWire.JSON)).build()
        val result = exchange(request, "voice-input", 15.seconds, enqueue) { response ->
            response.use {
                val body = it.body
                if (read && it.code in 502..504) {
                    throw DshHttpException(it.code, "Voice settings unavailable")
                }
                if (it.code != 200 || body == null || body.contentType()?.type != "application" ||
                    body.contentType()?.subtype != "json" || body.source().request(256L * 1024 + 1)) {
                    throw DshProtocolException("Voice settings response unavailable")
                }
                val data = runCatching {
                    kotlinx.serialization.json.Json.parseToJsonElement(body.string()) as? JsonObject
                }.getOrNull()
                if (data == null || data["ok"] != JsonPrimitive(true) || read && data["value"] !is JsonObject) {
                    throw DshProtocolException("Voice settings response invalid")
                }
                DshRpcResult.Ok(if (read) data["value"] else null)
            }
        }
        return (result as DshRpcResult.Ok).value as? JsonObject
    }

    /** Dedicated bridge, without the RPC envelope. Never retry an inconclusive permanent write. */
    suspend fun sessionDeletion(id: String?, enqueue: (Call, Callback) -> Unit): Boolean {
        val path = "dsh-go/v1/sessions/" + if (id == null) "deletion" else "delete"
        val builder = host.request(path, credential)
        if (id != null) {
            val body = JsonObject(mapOf("sessionId" to JsonPrimitive(id)))
            builder.post(oneShot(body.toString().encodeToByteArray(), DshWire.JSON))
        }
        val result = exchange(builder.build(), path, if (id == null) 8.seconds else 30.seconds, enqueue) { response ->
            response.use {
                if (id == null && it.code in setOf(404, 405, 501)) return@use DshRpcResult.Ok(null)
                val body = it.body
                val json = if (body != null && body.contentType()?.type == "application" &&
                    body.contentType()?.subtype == "json" && !body.source().request(8193L)) {
                    runCatching { kotlinx.serialization.json.Json.parseToJsonElement(body.string()) as? JsonObject }.getOrNull()
                } else null
                if (it.code != 200) {
                    val code = (json?.get("error") as? JsonObject)?.get("code") as? JsonPrimitive
                    if (id != null && code != null && code.isString && code.content.length in 1..80) {
                        throw DshRemoteException(code.content, "Host refused session deletion")
                    }
                    throw DshHttpException(it.code, "Session deletion unavailable")
                }
                DshRpcResult.Ok(json)
            }
        }
        val value = (result as? DshRpcResult.Ok)?.value as? JsonObject
        if (id == null) return value != null && value["version"] == JsonPrimitive(1) && value["supported"] == JsonPrimitive(true)
        if (value == null || value["sessionId"] != JsonPrimitive(id) || value["deleted"] != JsonPrimitive(true)) {
            throw DshProtocolException("Host did not confirm the requested session deletion")
        }
        return true
    }

    suspend fun botCall(envelope: JsonObject, timeout: Duration?, enqueue: (Call, Callback) -> Unit): DshRpcResult {
        val request = host.request("api/bot", credential)
            .post(oneShot(envelope.toString().encodeToByteArray(), DshWire.JSON)).build()
        return exchange(request, "bot", timeout, enqueue) { response ->
            response.use {
                if (it.code != 200) throw DshHttpException(it.code, "DS Bot request failed")
                val body = it.body ?: throw DshProtocolException("Missing DS Bot response")
                if (body.source().request(16L * 1024 * 1024 + 1)) throw DshProtocolException("DS Bot response too large")
                DshRpcResult.Ok(kotlinx.serialization.json.Json.parseToJsonElement(body.string()))
            }
        }
    }

    /** Share the authenticated mount, cookie, dispatch fence and cancellation with normal RPCs. */
    suspend fun upload(
        sessionId: String,
        name: String,
        bytes: ByteArray,
        enqueue: (Call, Callback) -> Unit,
    ): DshRpcResult {
        val endpoint = "session/uploadFileBinary"
        val base = host.request("api/$endpoint", credential).build()
        val url = base.url.newBuilder().addQueryParameter("sessionId", sessionId)
            .addQueryParameter("name", name).build()
        val request = base.newBuilder().url(url)
            .post(oneShot(bytes, "application/octet-stream".toMediaType())).build()
        return exchange(request, endpoint, 10.minutes, enqueue) { response ->
            response.use {
                if (it.code != 200) throw DshHttpException(it.code, httpRpcStatusMessage(it.code, endpoint))
                val body = it.body ?: throw DshProtocolException("Missing upload response")
                if (body.source().request(64L * 1024L + 1L)) throw DshProtocolException("Upload response too large")
                DshWire.decodeUploadResponse(body.string())
            }
        }
    }

    private fun oneShot(bytes: ByteArray, type: okhttp3.MediaType) = object : RequestBody() {
        override fun contentType() = type
        override fun contentLength() = bytes.size.toLong()
        override fun isOneShot() = true
        override fun writeTo(sink: BufferedSink) { sink.write(bytes) }
    }

    private suspend fun exchange(
        request: Request,
        endpoint: String,
        timeout: Duration?,
        enqueue: (Call, Callback) -> Unit,
        decode: (Response) -> DshRpcResult,
    ): DshRpcResult {
        val usesSharedPool = endpoint !in DELIVERY_ENDPOINTS
        val transport = if (usesSharedPool) client else delivery
        try {
            return withOptionalTimeout(timeout, endpoint) {
                suspendCancellableCoroutine<DshRpcResult> { continuation ->
                    val call = try {
                        transport.newCall(request)
                    } catch (e: Exception) {
                        continuation.resumeWith(Result.failure(DshTransportException("$endpoint: cannot create call", e)))
                        return@suspendCancellableCoroutine
                    }
                    if (timeout != null) {
                        call.timeout().timeout(timeout.inWholeMilliseconds, TimeUnit.MILLISECONDS)
                    }
                    continuation.invokeOnCancellation { call.cancel() }
                    try {
                        enqueue(call, object : Callback {
                            override fun onFailure(call: Call, e: java.io.IOException) {
                                continuation.resumeWith(Result.failure(
                                    DshTransportException("$endpoint: ${e.message ?: "transport failure"}", e),
                                ))
                            }

                            override fun onResponse(call: Call, response: Response) {
                                val result = runCatching { decode(response) }
                                continuation.resumeWith(result)
                            }
                        })
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        continuation.resumeWith(Result.failure(e))
                    } catch (e: DshException) {
                        continuation.resumeWith(Result.failure(e))
                    } catch (e: Exception) {
                        continuation.resumeWith(Result.failure(
                            DshTransportException("$endpoint: cannot enqueue call", e),
                        ))
                    }
                }
            }
        } catch (failure: Exception) {
            if (usesSharedPool && failure.isInterruptedRead()) {
                // Parallel calls can leave several sockets that the host retires together.
                // Evict only idle sockets of this login; never replay a write automatically.
                withContext(Dispatchers.IO) { client.connectionPool.evictAll() }
            }
            throw failure
        }
    }

    private fun readRpcResponse(response: Response, rpcId: String, endpoint: String): DshRpcResult =
        response.use {
            if (isWorkspaceFileEndpoint(endpoint)) return@use readWorkspaceFileResponse(it, rpcId, endpoint)
            if (it.code != 200) {
                // A truncated diagnostic body cannot turn a known HTTP refusal
                // into a broken read that would be eligible for a second request.
                val body = try { it.body?.string().orEmpty() } catch (_: java.io.IOException) { "" }
                throw DshHttpException(it.code, httpRpcStatusMessage(it.code, endpoint), body)
            }
            DshWire.decodeRpcResponse(it.body?.string().orEmpty(), rpcId, endpoint)
        }
}

private val DELIVERY_ENDPOINTS = setOf(
    "agentBackends/call", "session/prompt", "session/cancel",
    "session/attachment", "session/resumeQueue",
)

private val STARTUP_RETRY_CODES = setOf(
    "gateway/invocation-unavailable", "gateway/service-unavailable", "gateway/unavailable",
    "gateway/not-ready", "unavailable", "not-ready",
)

private suspend fun <T : Any> withOptionalTimeout(
    timeout: Duration?,
    endpoint: String,
    block: suspend () -> T,
): T {
    if (timeout == null) return block()
    return withTimeoutOrNull(timeout) { block() }
        ?: throw DshTransportException("$endpoint: timed out after $timeout")
}

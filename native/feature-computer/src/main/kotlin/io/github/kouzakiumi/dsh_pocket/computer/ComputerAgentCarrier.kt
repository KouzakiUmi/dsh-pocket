package io.github.kouzakiumi.dsh_pocket.computer

import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshClosedException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshHttpException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshMuxLink
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshMuxOptions
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshProtocolException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRemoteException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRpcResult
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshTransportException
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionCommands
import java.io.IOException
import java.net.Proxy
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/**
 * The paired Desktop Agent Host serves /dsh-go/v1/agent-backends. The DSH
 * login, when present, remains a separate owner. Hive can use it solely to
 * cancel a DSH seat. Neither the login nor the forward is closed here.
 */
fun ComputerForward.agentCarrier(dsh: DshCarrier? = null): DshCarrier =
    ComputerAgentCarrier(this, dsh?.takeIf { hasDsh })

private const val CALL = "agentBackends/call"
private const val IMAGE = "agentBackends/image"
internal const val AGENT_WATCH = "agentBackends/watch"
internal const val AGENT_LIMIT = 4 * 1024 * 1024
private const val IMAGE_LIMIT = 25 * 1024 * 1024

internal fun JsonObject.text(name: String) = (get(name) as? JsonPrimitive)?.takeIf { it.isString }?.content
internal fun JsonObject.flag(name: String) = (get(name) as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

internal fun JsonObject.fields(): JsonObject =
    get("request") as? JsonObject ?: throw DshProtocolException("Missing Agent Host request")

private fun ok(result: JsonElement): JsonObject = buildJsonObject {
    put("ok", true)
    put("result", result)
}

internal class ComputerAgentCarrier(
    private val forward: ComputerForward,
    private val dsh: DshCarrier?,
) : DshCarrier {
    private val port = forward.agentsPort.also { require(it in 1..65535) }
    private val origin = "http://127.0.0.1:$port/dsh-go/v1/agent-backends".toHttpUrl()
    private val cookie = forward.agentsCookie.also {
        require(Regex("dsh-go-agents-auth=[A-Za-z0-9._~-]{1,512}").matches(it))
    }
    private val client = OkHttpClient.Builder()
        .proxy(Proxy.NO_PROXY)
        .retryOnConnectionFailure(false)
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(15, TimeUnit.SECONDS)
        .build()
    internal val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val closed = AtomicBoolean()
    private val links = ConcurrentHashMap.newKeySet<DesktopAgentLink>()
    private val feeds = ConcurrentHashMap<String, DesktopAgentWatch>()
    private var commands: DesktopAgentSocket? = null
    override val kind = "computer"
    override val supportsUplink = false

    override fun allowsEndpoint(endpoint: String): Boolean = when (endpoint) {
        CALL, AGENT_WATCH, IMAGE -> true
        SessionCommands.ENDPOINT_CANCEL -> dsh?.allowsEndpoint(endpoint) == true
        else -> false
    }

    fun checkLive() {
        if (closed.get() || !forward.current()) throw DshClosedException("Computer connection closed")
    }

    override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
        checkLive()
        if (!allowsEndpoint(endpoint) || endpoint == AGENT_WATCH) {
            return DshRpcResult.Error(DshRemoteException("METHOD_NOT_ALLOWED", "Unavailable on Agent Host"))
        }
        if (endpoint == SessionCommands.ENDPOINT_CANCEL) return checkNotNull(dsh).call(endpoint, args, timeout)
        val request = args.fields()
        val reply = withTimeoutOrNull((timeout ?: 90.seconds).inWholeMilliseconds) {
            if (endpoint == IMAGE) image(request) else command(request)
        } ?: throw DshTransportException("Agent Host request timed out")
        checkLive()
        return DshRpcResult.Ok(reply)
    }

    private suspend fun command(request: JsonObject): JsonObject {
        val op = request.text("op") ?: throw DshProtocolException("Missing Agent Host operation")
        if ("id" in request || op == "link") throw DshProtocolException("Reserved Agent Host field")
        when (op) {
            "list", "sessions" -> if (request.flag("cached") != true) return catalog(op, request)
            "frames" -> {
                val frames = request["frames"] as? JsonArray ?: throw DshProtocolException("Missing Hive frames")
                val watch = feeds[request.text("node").orEmpty()] ?: throw DshClosedException("Hive link closed")
                watch.send(frames)
                return ok(JsonObject(emptyMap()))
            }
        }
        val socket = synchronized(this) {
            checkLive()
            commands?.takeIf { it.live } ?: DesktopAgentSocket(this, {}, {}).also {
                commands = it
                connect(it)
            }
        }
        if (withTimeoutOrNull(15_000) { socket.ready.await() } == null) {
            socket.close()
            throw DshTransportException("Agent Host greeting timed out")
        }
        // AgentSocketChannel opens a separate watch for the snapshot and pushes.
        // Avoid retaining an invisible second attachment on the command socket.
        val data = if (op == "open" || op == "attach") JsonObject(request + ("feed" to JsonPrimitive(true)))
            else request
        return socket.exchange(data)
    }

    private fun request(url: HttpUrl) = Request.Builder().url(url).header("Cookie", cookie).build()

    internal fun connect(socket: DesktopAgentSocket) {
        checkLive()
        socket.connect(client, request(origin.newBuilder().addPathSegment("channel").build()))
    }

    private suspend fun catalog(op: String, request: JsonObject): JsonObject {
        val url = origin.newBuilder()
        if (op == "sessions") {
            url.addPathSegment("sessions")
            url.addQueryParameter("backend", request.text("backend") ?: throw DshProtocolException("Missing backend"))
            request.text("cwd")?.let { url.addQueryParameter("cwd", it) }
        } else {
            if (request.flag("refresh") == true) url.addQueryParameter("refresh", "1")
            request["only"]?.let { only ->
                if (only !is JsonArray) throw DshProtocolException("Invalid backend list")
                url.addQueryParameter("only", only.toString())
            }
        }
        url.addQueryParameter("lang", request.text("lang") ?: "zh")
        val body = get(url.build(), AGENT_LIMIT)
        val json = Json.parseToJsonElement(body.decodeToString(throwOnInvalidSequence = true)) as? JsonObject
            ?: throw DshProtocolException("Invalid Agent Host directory")
        if (json[if (op == "list") "backends" else "sessions"] !is JsonArray) {
            throw DshProtocolException("Missing Agent Host directory")
        }
        return ok(json)
    }

    private suspend fun image(request: JsonObject): JsonObject {
        val url = origin.newBuilder().addPathSegment("image")
        for (field in listOf("key", "id")) {
            val value = request.text(field)?.takeIf { it.isNotBlank() } ?: throw DshProtocolException("Missing image id")
            url.addQueryParameter(field, value)
        }
        val bytes = get(url.build(), IMAGE_LIMIT)
        return buildJsonObject { put("base64", Base64.getEncoder().encodeToString(bytes)) }
    }

    private suspend fun get(url: HttpUrl, maxBytes: Int): ByteArray = suspendCancellableCoroutine { continuation ->
        val call = client.newCall(request(url))
        continuation.invokeOnCancellation { call.cancel() }
        synchronized(this) {
            checkLive()
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    continuation.resumeWith(Result.failure(DshTransportException("Agent Host unavailable", e)))
                }
                override fun onResponse(call: Call, response: Response) {
                    continuation.resumeWith(runCatching {
                        response.use {
                            if (it.code != 200) throw DshHttpException(it.code, "Agent Host refused the request")
                            val body = it.body ?: throw DshProtocolException("Missing Agent Host response")
                            val source = body.source()
                            if (body.contentLength() > maxBytes || source.request(maxBytes + 1L)) {
                                throw DshProtocolException("Agent Host response exceeds its byte limit")
                            }
                            source.readByteArray()
                        }
                    })
                }
            })
        }
    }

    override suspend fun openLink(options: DshMuxOptions): DshMuxLink = synchronized(this) {
        checkLive()
        DesktopAgentLink(this, options.readyTimeout).also { links.add(it) }
    }

    fun forget(link: DesktopAgentLink) { links.remove(link) }
    fun reserve(node: String, watch: DesktopAgentWatch) {
        if (feeds.putIfAbsent(node, watch) != null) throw DshProtocolException("Duplicate Hive node")
    }
    fun release(node: String, watch: DesktopAgentWatch) { feeds.remove(node, watch) }

    override suspend fun close() {
        val command = synchronized(this) {
            if (!closed.compareAndSet(false, true)) return
            commands.also { commands = null }
        }
        links.toList().forEach { it.close() }
        command?.close()
        feeds.clear()
        scope.cancel()
        client.dispatcher.cancelAll()
        client.connectionPool.evictAll()
        client.dispatcher.executorService.shutdown()
    }
}

package io.github.kouzakiumi.dsh_pocket.core.protocol

import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.channels.Channel
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString

/** The engine's phone-owned execution channel has no mux frames or request replay. */
interface ExecHostChannel {
    val active: Boolean
    suspend fun receive(): JsonObject
    fun send(frame: JsonObject)
}

internal const val EXEC_HOST_CHANNEL = "dsh-go/v1/exec-hosts/channel"
private const val FRAME_LIMIT = 256 * 1024

internal class ExecHostSocket(private val current: () -> Boolean) : WebSocketListener(), ExecHostChannel {
    private val frames = Channel<String>(capacity = 32)
    private val socket = AtomicReference<WebSocket?>()
    private val closed = AtomicBoolean(false)
    override val active get() = !closed.get() && current()

    fun open(client: OkHttpClient, request: Request) {
        if (!active) throw DshClosedException()
        val ws = client.newWebSocket(request, this)
        socket.set(ws)
        if (!active) ws.cancel()
    }

    override suspend fun receive(): JsonObject {
        val text = frames.receive()
        if (!active) throw DshClosedException()
        return runCatching { Json.parseToJsonElement(text) as JsonObject }
            .getOrElse { throw DshProtocolException("Invalid execution frame") }
    }

    override fun send(frame: JsonObject) {
        val text = frame.toString()
        if (text.length > FRAME_LIMIT || text.toByteArray().size > FRAME_LIMIT)
            throw DshProtocolException("Execution frame too large")
        if (!active || socket.get()?.send(text) != true) throw DshClosedException()
    }

    override fun onMessage(webSocket: WebSocket, text: String) {
        if (text.length > FRAME_LIMIT || text.toByteArray().size > FRAME_LIMIT || !frames.trySend(text).isSuccess)
            stop(DshProtocolException("Invalid execution frame"))
    }

    override fun onMessage(webSocket: WebSocket, bytes: ByteString) =
        stop(DshProtocolException("Unexpected binary frame"))

    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
        stop(response?.let { DshHttpException(it.code, "Execution channel refused") } ?: DshClosedException())
    }

    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) = stop()
    override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = stop()

    fun stop(cause: DshException = DshClosedException()) {
        if (!closed.compareAndSet(false, true)) return
        frames.close(cause)
        socket.getAndSet(null)?.cancel()
    }
}

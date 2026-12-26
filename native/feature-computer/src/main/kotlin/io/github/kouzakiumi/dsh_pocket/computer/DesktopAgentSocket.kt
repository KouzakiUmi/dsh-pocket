package io.github.kouzakiumi.dsh_pocket.computer

import io.github.kouzakiumi.dsh_pocket.core.protocol.DshClosedException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshHttpException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshProtocolException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshTransportException
import java.io.Closeable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString

/** Desktop channel JSON, matching runtime/agent-host/lib/agents/routes.js. A write is never retried. */
internal class DesktopAgentSocket(
    private val carrier: ComputerAgentCarrier,
    private val push: (JsonElement) -> Unit,
    private val lost: (DshException) -> Unit,
) : WebSocketListener(), Closeable {
    private class Pending(val receive: (JsonObject) -> Unit, val done: CompletableDeferred<JsonObject>)

    private val counter = AtomicLong()
    private val ended = AtomicBoolean()
    private val replies = ConcurrentHashMap<Long, Pending>()
    @Volatile private var socket: WebSocket? = null
    val live get() = !ended.get()
    val ready = CompletableDeferred<Unit>()

    fun connect(client: OkHttpClient, request: Request) {
        if (!live) throw DshClosedException()
        val next = try {
            client.newWebSocket(request, this)
        } catch (_: Exception) {
            val failure = DshTransportException("Agent channel unavailable")
            stop(failure)
            throw failure
        }
        socket = next
        if (!live) next.cancel()
    }

    /** The ready push may race the return from newWebSocket. */
    override fun onOpen(webSocket: WebSocket, response: Response) {
        socket = webSocket
        if (!live) webSocket.cancel()
    }

    suspend fun exchange(
        command: JsonObject,
        receive: (JsonObject) -> Unit = {},
    ): JsonObject {
        currentCoroutineContext().ensureActive()
        val id = counter.incrementAndGet()
        val reply = Pending(receive, CompletableDeferred())
        replies[id] = reply
        try {
            send(JsonObject(command + ("id" to JsonPrimitive(id))))
            return reply.done.await()
        } finally {
            replies.remove(id)
        }
    }

    fun send(data: JsonElement) {
        carrier.checkLive()
        if (!live || !ready.isCompleted) throw DshClosedException("Agent channel closed")
        val json = data.toString()
        if (json.length > AGENT_LIMIT || json.toByteArray().size > AGENT_LIMIT) {
            throw DshProtocolException("Agent Host message exceeds the frame limit")
        }
        if (socket?.send(json) != true) {
            val failure = DshTransportException("Agent channel could not send")
            stop(failure)
            throw failure
        }
    }

    override fun onMessage(webSocket: WebSocket, text: String) {
        if (!live) return
        try {
            carrier.checkLive()
            if (text.length > AGENT_LIMIT || text.toByteArray().size > AGENT_LIMIT) {
                throw DshProtocolException("Agent Host message exceeds the frame limit")
            }
            val frame = Json.parseToJsonElement(text)
            if (!ready.isCompleted) {
                if (frame !is JsonObject || frame.text("op") != "ready" || frame["v"] != JsonPrimitive(1)) {
                    throw DshProtocolException("Unexpected Agent Host greeting")
                }
                ready.complete(Unit)
                return
            }
            if (frame !is JsonObject || "id" !in frame) {
                push(frame)
                return
            }
            val id = (frame["id"] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull
                ?: throw DshProtocolException("Invalid Agent Host reply id")
            val pending = replies.remove(id) ?: return // A timed-out caller has already detached.
            try {
                if (frame.flag("ok") == null) throw DshProtocolException("Invalid Agent Host reply")
                // Deliver a snapshot on the WebSocket reader before processing the next push.
                pending.receive(frame)
                pending.done.complete(frame)
            } catch (e: Exception) {
                pending.done.completeExceptionally(e)
                throw e
            }
        } catch (error: DshException) {
            stop(error)
        } catch (_: Exception) {
            stop(DshProtocolException("Unreadable Agent Host frame"))
        }
    }

    override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
        stop(DshProtocolException("Binary Agent Host frame"))
    }

    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
        stop(DshTransportException("Agent channel closed"))
    }

    override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
        stop(DshTransportException("Agent channel closed"))
    }

    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
        val error = if (response != null) DshHttpException(response.code, "Agent channel refused")
            else DshTransportException("Agent channel lost")
        stop(error)
    }

    override fun close() = stop(null)

    private fun stop(error: DshException?) {
        if (!ended.compareAndSet(false, true)) return
        val failure = error ?: DshClosedException("Agent channel closed")
        socket?.cancel()
        ready.completeExceptionally(failure)
        replies.values.forEach { it.done.completeExceptionally(failure) }
        replies.clear()
        if (error != null) lost(error)
    }
}

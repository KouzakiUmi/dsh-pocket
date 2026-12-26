package io.github.kouzakiumi.dsh_pocket.nativeclient

import java.util.Collections
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.Assert.*

// Tests control each protocol transition, including withholding ready.
internal class SessionPeer(server: MockWebServer) : WebSocketListener() {
    private val frames = LinkedBlockingQueue<Pair<WebSocket, JSONObject>>()
    private val received = Collections.synchronizedList(mutableListOf<JSONObject>())
    private lateinit var socket: WebSocket
    private val closing = LinkedBlockingQueue<Int>()

    val receivedFrames: List<JSONObject>
        get() = synchronized(received) { received.toList() }

    init {
        server.enqueue(MockResponse().withWebSocketUpgrade(this))
    }

    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
        closing.add(code)
        webSocket.close(code, reason)
    }

    override fun onMessage(webSocket: WebSocket, text: String) {
        val frame = JSONObject(text)
        received.add(frame)
        frames.add(webSocket to frame)
    }

    fun next(): JSONObject {
        val (ws, frame) = checkNotNull(frames.poll(5, TimeUnit.SECONDS)) { "missing client frame" }
        socket = ws
        return frame
    }

    fun ready() {
        val frame = next()
        assertEquals("\$events", frame.getString("endpoint"))
        item(frame.getString("streamId"), JSONObject().put("type", "ready").put("clientId", "test"))
    }

    fun followFrame(id: String): JSONObject {
        val frame = next()
        assertEquals("session/follow", frame.getString("endpoint"))
        val request = frame.getJSONObject("payload").getJSONObject("args").getJSONObject("request")
        assertEquals(id, request.getJSONObject("address").getString("sessionId"))
        return frame
    }

    fun follow(id: String): String = followFrame(id).getString("streamId")

    fun item(id: String, value: JSONObject) {
        assertTrue(socket.send(JSONObject().put("type", "item").put("streamId", id).put("value", value).toString()))
    }

    fun snapshot(id: String, seq: Int) = item(id, JSONObject().put("type", "snapshot").put("cursor", seq))
    fun event(id: String, seq: Int) = item(id, JSONObject().put("type", "event")
        .put("event", JSONObject().put("type", "test").put("seq", seq)))

    fun end(id: String) {
        assertTrue(socket.send(JSONObject().put("type", "end").put("streamId", id).toString()))
    }

    fun refuse(id: String) {
        val error = JSONObject().put("code", "session/not-found")
        assertTrue(socket.send(JSONObject().put("type", "error").put("streamId", id).put("error", error).toString()))
    }

    fun error(id: String) {
        val error = JSONObject().put("code", "gateway/internal")
        assertTrue(socket.send(JSONObject().put("type", "error").put("streamId", id).put("error", error).toString()))
    }

    fun awaitCloseCode(): Int? = closing.poll(5, TimeUnit.SECONDS)

    fun restart() = assertTrue(socket.close(1012, "restart"))
}

package io.github.kouzakiumi.dsh_pocket.nativeclient

import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SessionTransportHistoryTest {
    private fun record(seq: Int) = JSONObject().put("type", "event").put("event", JSONObject()
        .put("seq", seq).put("type", "session/title").put("data", JSONObject().put("title", "title-$seq")))

    private data class Update(val owner: SessionWatch, val cursor: Int, val seqs: List<Int>, val title: String?)

    @Test fun reconnectRepairsGapViaHttpPageWithoutDroppingInFlightLiveEvents() {
        MockWebServer().use { server ->
            val initial = SessionPeer(server)
            val next = SessionPeer(server)
            val updates = LinkedBlockingQueue<Update>()
            val watch = SessionWatch("main")
            val other = SessionWatch("other")
            val cookie = "dsh-auth-test=temporary"
            fun take() = checkNotNull(updates.poll(5, TimeUnit.SECONDS))
            SessionTransport(server.url("/").toString(), cookie, retryDelayMs = 20) { owner ->
                val t = owner.transcript
                updates.add(Update(owner, t.cursor, t.events.map { it.seq }, t.title))
            }.use { transport ->
                transport.subscribe(watch)
                transport.subscribe(other)
                initial.ready()
                initial.snapshot(initial.follow("main"), 4)
                initial.follow("other")
                assertEquals(4, take().cursor)
                initial.restart()

                next.ready()
                val stream = next.follow("main")
                val neighbour = next.follow("other")
                next.item(stream, JSONObject().put("type", "snapshot").put("cursor", 7)
                    .put("records", JSONArray().put(record(7))))
                repeat(2) {
                    val ws = checkNotNull(server.takeRequest(5, TimeUnit.SECONDS))
                    assertEquals("/api/remote.mux", ws.path)
                    assertEquals(cookie, ws.getHeader("Cookie"))
                }
                val page = checkNotNull(server.takeRequest(5, TimeUnit.SECONDS))
                assertEquals("POST", page.method)
                assertEquals("/api/session/page", page.path)
                assertEquals(cookie, page.getHeader("Cookie"))
                val body = JSONObject(page.body.readUtf8())
                assertEquals("client-request", body.getString("type"))
                assertEquals("session/page", body.getString("method"))
                val request = body.getJSONObject("payload").getJSONObject("args").getJSONObject("request")
                assertEquals("main", request.getJSONObject("address").getString("sessionId"))
                assertEquals(7, request.getInt("throughSeq"))
                assertEquals(7, request.getInt("beforeSeq"))
                assertEquals(500, request.getInt("maxMessages"))

                // The neighbour is a barrier on the same socket. Its snapshot
                // must publish before the page reply, while seq 8 is buffered.
                next.item(stream, record(8))
                next.snapshot(neighbour, 1)
                assertSame(other, take().owner)
                val value = JSONObject().put("records", JSONArray().put(record(5)).put(record(6)))
                    .put("hasMore", false)
                val reply = JSONObject().put("type", "server-response").put("rpcId", body.getString("rpcId"))
                    .put("result", JSONObject().put("ok", true).put("value", value))
                server.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody(reply.toString()))
                assertEquals(Update(watch, 8, listOf(5, 6, 7, 8), "title-8"), take())
            }
        }
    }
}

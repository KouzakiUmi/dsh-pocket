package io.github.kouzakiumi.dsh_pocket.nativeclient

import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Loopback handshake-auth regression for [SessionTransport]: a mux upgrade
 * rejected with HTTP 401/403 must invoke onAuthRequired and pause retrying
 * until [SessionTransport.resume] supplies a fresh Cookie header, after which
 * the snapshot is received and published. Callbacks run on the transport's
 * serial background thread; every assertion stays on this test thread.
 */
class SessionTransportAuthTest {
    private fun snapshotValue(sessionId: String, cursor: Int, title: String): JSONObject = JSONObject()
        .put("type", "snapshot")
        .put(
            "header",
            JSONObject()
                .put("version", 4)
                .put("id", sessionId)
                .put("createdAt", 1000L)
                .put("cwd", "/w")
                .put("isSeeded", false),
        )
        .put("cursor", cursor)
        .put("records", JSONArray())
        .put("hasMore", false)
        .put(
            "projections",
            JSONObject()
                .put("asOfSeq", cursor)
                .put("values", JSONObject().put("title", title)),
        )
        .put("assistantStream", JSONObject().put("revision", 0))

    private fun itemFrame(streamId: String, value: JSONObject): String = JSONObject()
        .put("type", "item")
        .put("streamId", streamId)
        .put("value", value)
        .toString()

    private fun runAuthScenario(rejectCode: Int) {
        val sessionId = "s1"
        val badCookie = "dsh_session=bad"
        val goodCookie = "dsh_session=good"
        val attempts = AtomicInteger(0)
        val authRequired = CountDownLatch(1)
        val publishes = LinkedBlockingQueue<Pair<Int, String?>>()
        val wsCookies = LinkedBlockingQueue<String>()

        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.path != "/api/remote.mux") return MockResponse().setResponseCode(404)
                val cookie = request.getHeader("Cookie").orEmpty()
                wsCookies.add(cookie)
                attempts.incrementAndGet()
                // Until resume supplies the good cookie, refuse the upgrade.
                if (cookie != goodCookie) return MockResponse().setResponseCode(rejectCode)
                return MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                    override fun onMessage(webSocket: WebSocket, text: String) {
                        val frame = JSONObject(text)
                        if (frame.optString("type") != "open") return
                        val streamId = frame.getString("streamId")
                        when (frame.optString("endpoint")) {
                            "\$events" -> webSocket.send(
                                itemFrame(
                                    streamId,
                                    JSONObject()
                                        .put("type", "ready")
                                        .put("clientId", "c1")
                                        .put("host", JSONObject().put("home", "/h")),
                                ),
                            )
                            "session/follow" -> webSocket.send(
                                itemFrame(streamId, snapshotValue(sessionId, cursor = 3, title = "Resumed")),
                            )
                        }
                    }
                })
            }
        }

        val watch = SessionWatch(sessionId)
        val transport = SessionTransport(
            baseUrl = server.url("/").toString(),
            cookie = badCookie,
            readyTimeoutMs = 5_000L,
            retryDelayMs = 50L,
            onAuthRequired = { authRequired.countDown() },
            onPublish = { updated -> publishes.add(updated.transcript.cursor to updated.transcript.title) },
        )
        try {
            transport.subscribe(watch)
            assertTrue("expected onAuthRequired after HTTP $rejectCode handshake", authRequired.await(5, TimeUnit.SECONDS))

            // Retry is paused while auth is pending: no further handshake fires.
            Thread.sleep(300)
            assertEquals("retry must pause after onAuthRequired", 1, attempts.get())
            assertTrue("no snapshot may publish before resume", publishes.isEmpty())

            transport.resume(goodCookie)
            val published = publishes.poll(5, TimeUnit.SECONDS)
            assertNotNull("expected snapshot publish after resume", published)
            assertEquals(3, published!!.first)
            assertEquals("Resumed", published.second)
            assertEquals(3, watch.transcript.cursor)
            assertEquals("Resumed", watch.transcript.title)

            // The refused upgrade carried the bad cookie; the resumed one the good cookie.
            assertEquals(badCookie, wsCookies.poll(1, TimeUnit.SECONDS))
            assertEquals(goodCookie, wsCookies.poll(1, TimeUnit.SECONDS))
            assertEquals(2, attempts.get())
        } finally {
            transport.close()
            server.shutdown()
        }
    }

    @Test fun handshake401CallsOnAuthRequiredPausesRetryAndResumeSucceeds() {
        runAuthScenario(401)
    }

    @Test fun handshake403CallsOnAuthRequiredPausesRetryAndResumeSucceeds() {
        runAuthScenario(403)
    }
}
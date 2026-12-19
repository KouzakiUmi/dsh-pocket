package io.github.kouzakiumi.dsh_pocket.nativeclient

import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import okhttp3.Response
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

/** Loopback reconnect and history-repair test for [SessionTransport]. */
class SessionTransportHistoryTest {
    private data class PublishedState(val cursor: Int, val title: String?)
    private data class CapturedPageRequest(
        val method: String?,
        val path: String?,
        val cookie: String?,
        val body: JSONObject,
    )

    private fun eventBody(seq: Int, title: String): JSONObject = JSONObject()
        .put("type", "session/title")
        .put("seq", seq)
        .put("time", 1000L + seq)
        .put(
            "data",
            JSONObject()
                .put("title", title)
                .put("messageSeqs", JSONArray())
                .put("source", JSONObject().put("kind", "user")),
        )

    private fun eventRecord(seq: Int, title: String): JSONObject = JSONObject()
        .put("type", "event")
        .put("event", eventBody(seq, title))

    private fun snapshotValue(
        sessionId: String,
        cursor: Int,
        title: String,
        records: List<JSONObject> = emptyList(),
        assistantRevision: Int = 0,
    ): JSONObject = JSONObject()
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
        .put("records", JSONArray().apply { records.forEach { put(it) } })
        .put("hasMore", false)
        .put(
            "projections",
            JSONObject()
                .put("asOfSeq", cursor)
                .put("values", JSONObject().put("title", title)),
        )
        .put("assistantStream", JSONObject().put("revision", assistantRevision))

    private fun itemFrame(streamId: String, value: JSONObject): String = JSONObject()
        .put("type", "item")
        .put("streamId", streamId)
        .put("value", value)
        .toString()

    @Test
    fun reconnectRepairsGapViaHttpPageWithoutDroppingInFlightLiveEvents() {
        val cookieHeader = "dsh_session=test-cookie"
        val sessionId = "s1"
        val wsPaths = LinkedBlockingQueue<String>()
        val wsCookies = LinkedBlockingQueue<String>()
        val publishes = LinkedBlockingQueue<PublishedState>()
        val connectionCount = AtomicInteger(0)
        val firstSocket = AtomicReference<WebSocket?>()
        val secondSocket = AtomicReference<WebSocket?>()
        val secondFollowStreamId = AtomicReference<String?>()
        val capturedPage = AtomicReference<CapturedPageRequest?>()
        val pageReceived = CountDownLatch(1)
        val releasePage = CountDownLatch(1)
        val pageError = AtomicReference<Throwable?>()

        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                when (request.path) {
                    "/api/remote.mux" -> {
                        wsPaths.add(request.path.orEmpty())
                        wsCookies.add(request.getHeader("Cookie").orEmpty())
                        val connNumber = connectionCount.incrementAndGet()
                        return MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                            override fun onOpen(webSocket: WebSocket, response: Response) {
                                if (connNumber == 1) firstSocket.set(webSocket)
                                if (connNumber == 2) secondSocket.set(webSocket)
                            }

                            override fun onMessage(webSocket: WebSocket, text: String) {
                                val frame = JSONObject(text)
                                if (frame.optString("type") != "open") return
                                val streamId = frame.getString("streamId")
                                when (frame.optString("endpoint")) {
                                    "\$events" -> {
                                        webSocket.send(
                                            itemFrame(
                                                streamId,
                                                JSONObject()
                                                    .put("type", "ready")
                                                    .put("clientId", "c-$connNumber")
                                                    .put("host", JSONObject().put("home", "/h")),
                                            ),
                                        )
                                    }
                                    "session/follow" -> {
                                        if (connNumber == 1) {
                                            webSocket.send(
                                                itemFrame(
                                                    streamId,
                                                    snapshotValue(sessionId, cursor = 4, title = "Initial"),
                                                ),
                                            )
                                        } else {
                                            secondFollowStreamId.set(streamId)
                                            // Jump cursor from 4 to 7 with only record 7 so seq 5..6 require session/page.
                                            webSocket.send(
                                                itemFrame(
                                                    streamId,
                                                    snapshotValue(
                                                        sessionId = sessionId,
                                                        cursor = 7,
                                                        title = "At seven",
                                                        records = listOf(eventRecord(7, "At seven")),
                                                    ),
                                                ),
                                            )
                                        }
                                    }
                                }
                            }
                        })
                    }
                    "/api/session/page" -> {
                        val body = JSONObject(request.body.readUtf8())
                        capturedPage.set(
                            CapturedPageRequest(
                                method = request.method,
                                path = request.path,
                                cookie = request.getHeader("Cookie"),
                                body = body,
                            ),
                        )
                        pageReceived.countDown()
                        try {
                            if (!releasePage.await(5, TimeUnit.SECONDS)) {
                                return MockResponse().setResponseCode(504)
                            }
                        } catch (e: InterruptedException) {
                            pageError.set(e)
                            Thread.currentThread().interrupt()
                            return MockResponse().setResponseCode(500)
                        }
                        val rpcId = body.getString("rpcId")
                        val reply = JSONObject()
                            .put("type", "server-response")
                            .put("rpcId", rpcId)
                            .put(
                                "result",
                                JSONObject()
                                    .put("ok", true)
                                    .put(
                                        "value",
                                        JSONObject()
                                            .put(
                                                "records",
                                                JSONArray()
                                                    .put(eventRecord(5, "Gap five"))
                                                    .put(eventRecord(6, "Gap six")),
                                            )
                                            .put("hasMore", false),
                                    ),
                            )
                        return MockResponse()
                            .setResponseCode(200)
                            .setHeader("content-type", "application/json")
                            .setBody(reply.toString())
                    }
                    else -> return MockResponse().setResponseCode(404)
                }
            }
        }

        val watch = SessionWatch(sessionId)
        val transport = SessionTransport(
            baseUrl = server.url("/").toString(),
            cookie = cookieHeader,
            readyTimeoutMs = 5_000L,
            retryDelayMs = 50L,
            onPublish = { updated ->
                publishes.add(PublishedState(updated.transcript.cursor, updated.transcript.title))
            },
        )
        try {
            transport.subscribe(watch)

            val first = publishes.poll(5, TimeUnit.SECONDS)
            assertNotNull("expected initial snapshot publish", first)
            assertEquals(4, first!!.cursor)
            assertEquals("Initial", first.title)

            // Force-close the first mux socket to trigger reconnect and gap repair.
            val ws1 = firstSocket.get()
            assertNotNull("expected first websocket", ws1)
            ws1!!.cancel()

            assertTrue("expected HTTP session/page request after reconnect", pageReceived.await(5, TimeUnit.SECONDS))

            // Push a live event while session/page is still in flight; it must be buffered and applied after repair.
            val ws2 = secondSocket.get()
            val followId2 = secondFollowStreamId.get()
            assertNotNull("expected second websocket", ws2)
            assertNotNull("expected second follow streamId", followId2)
            ws2!!.send(
                itemFrame(
                    followId2!!,
                    JSONObject().put("type", "event").put("event", eventBody(8, "Live eight")),
                ),
            )

            releasePage.countDown()

            var finalState: PublishedState? = null
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
            while (System.nanoTime() < deadline) {
                val remaining = deadline - System.nanoTime()
                if (remaining <= 0L) break
                val next = publishes.poll(remaining, TimeUnit.NANOSECONDS) ?: break
                finalState = next
                if (next.cursor == 8) break
            }

            assertTrue("page handler should not be interrupted", pageError.get() == null)
            assertNotNull("expected repaired and live publish", finalState)
            assertEquals(8, finalState!!.cursor)
            assertEquals("Live eight", finalState.title)
            assertEquals(8, watch.transcript.cursor)
            assertEquals("Live eight", watch.transcript.title)

            // Verify both WebSocket upgrades used /api/remote.mux and the full Cookie header.
            val path1 = wsPaths.poll(1, TimeUnit.SECONDS)
            val path2 = wsPaths.poll(1, TimeUnit.SECONDS)
            assertEquals("/api/remote.mux", path1)
            assertEquals("/api/remote.mux", path2)
            assertEquals(cookieHeader, wsCookies.poll(1, TimeUnit.SECONDS))
            assertEquals(cookieHeader, wsCookies.poll(1, TimeUnit.SECONDS))

            // Verify HTTP session/page path, method, cookie, and request envelope.
            val pageReq = capturedPage.get()
            assertNotNull(pageReq)
            assertEquals("POST", pageReq!!.method)
            assertEquals("/api/session/page", pageReq.path)
            assertEquals(cookieHeader, pageReq.cookie)
            assertEquals("client-request", pageReq.body.getString("type"))
            assertEquals("session/page", pageReq.body.getString("method"))
            assertTrue(pageReq.body.getString("rpcId").isNotEmpty())
            val req = pageReq.body.getJSONObject("payload").getJSONObject("args").getJSONObject("request")
            assertEquals("session", req.getJSONObject("address").getString("kind"))
            assertEquals(sessionId, req.getJSONObject("address").getString("sessionId"))
            assertEquals(7, req.getInt("throughSeq"))
            assertEquals(7L, req.getLong("beforeSeq"))
        } finally {
            releasePage.countDown()
            transport.close()
            server.shutdown()
        }
    }
}

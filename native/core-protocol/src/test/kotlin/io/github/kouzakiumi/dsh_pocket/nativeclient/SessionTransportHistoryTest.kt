package io.github.kouzakiumi.dsh_pocket.nativeclient

import java.util.concurrent.CompletableFuture
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SessionTransportHistoryTest {
    private fun record(seq: Int) = JSONObject().put("type", "event").put("event", JSONObject()
        .put("seq", seq).put("type", "session/title").put("data", JSONObject().put("title", "title-$seq")))

    private data class Update(val owner: SessionWatch, val cursor: Int, val seqs: List<Int>, val title: String?)

    private class PageCall {
        val reply = CompletableFuture<MockResponse>()
    }

    @Test fun reconnectRepairsGapViaHttpPageWithoutDroppingInFlightLiveEvents() =
        runReconnectRepairsGapViaHttpPage(hostHeader = null)

    @Test fun reconnectWithLoopbackHostHeaderForwardsSameHostAndCookie() =
        runReconnectRepairsGapViaHttpPage(hostHeader = "remote.example:8443")

    private fun runReconnectRepairsGapViaHttpPage(hostHeader: String?) {
        MockWebServer().use { server ->
            val base = server.url("/")
            val expectedHost = hostHeader ?: base.toString().removePrefix("${base.scheme}://").removeSuffix("/")
            val initial = SessionPeer(server)
            val next = SessionPeer(server)
            val updates = LinkedBlockingQueue<Update>()
            val watch = SessionWatch("main")
            val other = SessionWatch("other")
            val cookie = "dsh-auth-test=temporary"
            fun take() = checkNotNull(updates.poll(5, TimeUnit.SECONDS))
            SessionTransport(base.toString(), cookie, retryDelayMs = 20, hostHeader = hostHeader) { owner ->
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
                    assertEquals(expectedHost, ws.getHeader("Host"))
                    assertEquals(cookie, ws.getHeader("Cookie"))
                }
                val page = checkNotNull(server.takeRequest(5, TimeUnit.SECONDS))
                assertEquals("POST", page.method)
                assertEquals("/api/session/events", page.path)
                assertEquals(expectedHost, page.getHeader("Host"))
                assertEquals(cookie, page.getHeader("Cookie"))
                val body = JSONObject(page.body.readUtf8())
                assertEquals("client-request", body.getString("type"))
                assertEquals("session/events", body.getString("method"))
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

    @Test fun forwardedReconnectInterruptedDuringPageKeepsHostCookieAndDropsLateReply() {
        MockWebServer().use { server ->
            val base = server.url("/")
            val expectedHost = "remote.example:8443"
            val cookie = "dsh-auth-test=temporary"
            val initial = SessionPeer(server)
            val next = SessionPeer(server)
            val resumed = SessionPeer(server)
            val upgrades = server.dispatcher
            val pageCalls = LinkedBlockingQueue<PageCall>()
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    if (request.path != "/api/session/events") return upgrades.dispatch(request)
                    val call = PageCall()
                    pageCalls.add(call)
                    return call.reply.get(5, TimeUnit.SECONDS)
                }
            }
            val updates = LinkedBlockingQueue<Update>()
            val stopped = LinkedBlockingQueue<Pair<SessionWatch, SessionWatch.Reason>>()
            val watch = SessionWatch("main")
            val other = SessionWatch("other")
            fun take() = checkNotNull(updates.poll(5, TimeUnit.SECONDS))
            fun request(path: String) = checkNotNull(server.takeRequest(5, TimeUnit.SECONDS)).also {
                assertEquals(path, it.path)
            }
            SessionTransport(
                base.toString(),
                cookie,
                retryDelayMs = 20,
                hostHeader = expectedHost,
                onStopped = { w, reason, _ -> stopped.add(w to reason) },
            ) { owner ->
                val t = owner.transcript
                updates.add(Update(owner, t.cursor, t.events.map { it.seq }, t.title))
            }.use { transport ->
                transport.subscribe(watch)
                transport.subscribe(other)
                initial.ready()
                initial.snapshot(initial.follow("main"), 4)
                initial.follow("other")
                assertEquals(4, take().cursor)
                val firstWs = request("/api/remote.mux")
                assertEquals(expectedHost, firstWs.getHeader("Host"))
                assertEquals(cookie, firstWs.getHeader("Cookie"))
                initial.restart()

                next.ready()
                val stream = next.follow("main")
                val neighbour = next.follow("other")
                val secondWs = request("/api/remote.mux")
                assertEquals(expectedHost, secondWs.getHeader("Host"))
                assertEquals(cookie, secondWs.getHeader("Cookie"))
                next.item(stream, JSONObject().put("type", "snapshot").put("cursor", 7)
                    .put("records", JSONArray().put(record(7))))

                val firstCall = checkNotNull(pageCalls.poll(5, TimeUnit.SECONDS))
                val firstPage = request("/api/session/events")
                assertEquals("POST", firstPage.method)
                assertEquals(expectedHost, firstPage.getHeader("Host"))
                assertEquals(cookie, firstPage.getHeader("Cookie"))
                val firstBody = JSONObject(firstPage.body.readUtf8())
                val firstRequest = firstBody.getJSONObject("payload").getJSONObject("args").getJSONObject("request")
                assertEquals("main", firstRequest.getJSONObject("address").getString("sessionId"))
                assertEquals(7, firstRequest.getInt("throughSeq"))
                assertEquals(7, firstRequest.getInt("beforeSeq"))

                // The neighbour is live while main's first page is in flight.
                next.snapshot(neighbour, 1)
                assertEquals(Update(other, 1, emptyList(), null), take())

                // Disconnect again before that page can answer.
                next.restart()
                resumed.ready()
                val resumedMain = resumed.follow("main")
                val resumedNeighbour = resumed.follow("other")
                val thirdWs = request("/api/remote.mux")
                assertEquals(expectedHost, thirdWs.getHeader("Host"))
                assertEquals(cookie, thirdWs.getHeader("Cookie"))
                resumed.snapshot(resumedNeighbour, 1)
                assertEquals(Update(other, 1, emptyList(), null), take())
                assertEquals(4, watch.transcript.cursor)

                // Recover on the third connection; its page also keeps forwarded headers.
                resumed.item(resumedMain, JSONObject().put("type", "snapshot").put("cursor", 8)
                    .put("records", JSONArray().put(record(8))))
                val secondCall = checkNotNull(pageCalls.poll(5, TimeUnit.SECONDS))
                val secondPage = request("/api/session/events")
                assertEquals("POST", secondPage.method)
                assertEquals(expectedHost, secondPage.getHeader("Host"))
                assertEquals(cookie, secondPage.getHeader("Cookie"))
                val secondBody = JSONObject(secondPage.body.readUtf8())
                val secondRequest = secondBody.getJSONObject("payload").getJSONObject("args").getJSONObject("request")
                assertEquals("main", secondRequest.getJSONObject("address").getString("sessionId"))
                assertEquals(8, secondRequest.getInt("throughSeq"))
                assertEquals(8, secondRequest.getInt("beforeSeq"))
                val recovered = JSONObject().put("records", JSONArray()
                    .put(record(5)).put(record(6)).put(record(7))).put("hasMore", false)
                val secondReply = JSONObject().put("type", "server-response")
                    .put("rpcId", secondBody.getString("rpcId"))
                    .put("result", JSONObject().put("ok", true).put("value", recovered))
                secondCall.reply.complete(MockResponse().setHeader("Content-Type", "application/json")
                    .setBody(secondReply.toString()))
                assertEquals(Update(watch, 8, listOf(5, 6, 7, 8), "title-8"), take())

                // The old page answers late with stale records; it must not move the new cursor or neighbour.
                val stale = JSONObject().put("records", JSONArray().put(record(5)).put(record(6))).put("hasMore", false)
                val lateReply = JSONObject().put("type", "server-response")
                    .put("rpcId", firstBody.getString("rpcId"))
                    .put("result", JSONObject().put("ok", true).put("value", stale))
                firstCall.reply.complete(MockResponse().setHeader("Content-Type", "application/json")
                    .setBody(lateReply.toString()))
                resumed.item(resumedNeighbour, record(2))
                assertEquals(Update(other, 2, listOf(2), "title-2"), take())
                assertNull(updates.poll(250, TimeUnit.MILLISECONDS))
                assertEquals(8, watch.transcript.cursor)
                assertEquals(2, other.transcript.cursor)
                assertTrue(stopped.isEmpty())
                assertEquals(5, server.requestCount)
            }
        }
    }

    @Test fun forwardedPageTimeoutCancelsRetriesAndKeepsNeighbourLive() {
        MockWebServer().use { server ->
            val base = server.url("/")
            val initial = SessionPeer(server)
            val next = SessionPeer(server)
            val updates = LinkedBlockingQueue<Update>()
            val stopped = LinkedBlockingQueue<Pair<SessionWatch, SessionWatch.Reason>>()
            val watch = SessionWatch("main")
            val other = SessionWatch("other")
            val cookie = "dsh-auth-test=temporary"
            fun take() = checkNotNull(updates.poll(5, TimeUnit.SECONDS))
            SessionTransport(
                base.toString(),
                cookie,
                retryDelayMs = 10,
                hostHeader = "remote.example:8443",
                remotePageTimeoutMs = 600,
                onStopped = { w, reason, _ -> stopped.add(w to reason) },
            ) { owner ->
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
                    assertEquals("remote.example:8443", ws.getHeader("Host"))
                    assertEquals(cookie, ws.getHeader("Cookie"))
                }
                val page = checkNotNull(server.takeRequest(5, TimeUnit.SECONDS))
                assertEquals("POST", page.method)
                assertEquals("/api/session/events", page.path)
                assertEquals("remote.example:8443", page.getHeader("Host"))
                assertEquals(cookie, page.getHeader("Cookie"))
                val body = JSONObject(page.body.readUtf8())
                val request = body.getJSONObject("payload").getJSONObject("args").getJSONObject("request")
                assertEquals("main", request.getJSONObject("address").getString("sessionId"))
                assertEquals(7, request.getInt("throughSeq"))
                server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))

                // The neighbour keeps publishing while main's page is over budget.
                next.snapshot(neighbour, 1)
                assertEquals(Update(other, 1, emptyList(), null), take())
                next.item(neighbour, record(2))
                assertEquals(Update(other, 2, listOf(2), "title-2"), take())

                val cancel = next.next()
                assertEquals("cancel", cancel.getString("type"))
                assertEquals(stream, cancel.getString("streamId"))
                val retry = next.follow("main")
                assertNotEquals(stream, retry)
                next.item(neighbour, record(3))
                assertEquals(Update(other, 3, listOf(2, 3), "title-3"), take())

                next.item(retry, JSONObject().put("type", "snapshot").put("cursor", 7)
                    .put("records", JSONArray().put(record(7))))
                val secondPage = checkNotNull(server.takeRequest(5, TimeUnit.SECONDS))
                assertEquals("POST", secondPage.method)
                assertEquals("/api/session/events", secondPage.path)
                assertEquals("remote.example:8443", secondPage.getHeader("Host"))
                val secondBody = JSONObject(secondPage.body.readUtf8())
                val value = JSONObject().put("records", JSONArray().put(record(5)).put(record(6)))
                    .put("hasMore", false)
                val reply = JSONObject().put("type", "server-response").put("rpcId", secondBody.getString("rpcId"))
                    .put("result", JSONObject().put("ok", true).put("value", value))
                server.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody(reply.toString()))
                assertEquals(Update(watch, 7, listOf(5, 6, 7), "title-7"), take())
                assertTrue(stopped.isEmpty())
            }
        }
    }

    @Test fun directLoopbackPageIgnoresShortRemotePageBudget() {
        MockWebServer().use { server ->
            val initial = SessionPeer(server)
            val next = SessionPeer(server)
            val updates = LinkedBlockingQueue<Update>()
            val stopped = LinkedBlockingQueue<Pair<SessionWatch, SessionWatch.Reason>>()
            val watch = SessionWatch("main")
            val other = SessionWatch("other")
            val cookie = "dsh-auth-test=temporary"
            fun take() = checkNotNull(updates.poll(5, TimeUnit.SECONDS))
            SessionTransport(
                server.url("/").toString(),
                cookie,
                retryDelayMs = 10,
                remotePageTimeoutMs = 80,
                onStopped = { w, reason, _ -> stopped.add(w to reason) },
            ) { owner ->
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
                next.follow("other")
                next.item(stream, JSONObject().put("type", "snapshot").put("cursor", 7)
                    .put("records", JSONArray().put(record(7))))
                repeat(2) { assertEquals("/api/remote.mux", server.takeRequest(5, TimeUnit.SECONDS)?.path) }
                val page = checkNotNull(server.takeRequest(5, TimeUnit.SECONDS))
                assertEquals("/api/session/events", page.path)
                val body = JSONObject(page.body.readUtf8())

                Thread.sleep(300)
                assertTrue(next.receivedFrames.none { it.optString("type") == "cancel" })
                assertEquals(2, next.receivedFrames.count { it.optString("endpoint") == "session/follow" })

                val value = JSONObject().put("records", JSONArray().put(record(5)).put(record(6)))
                    .put("hasMore", false)
                val reply = JSONObject().put("type", "server-response").put("rpcId", body.getString("rpcId"))
                    .put("result", JSONObject().put("ok", true).put("value", value))
                server.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody(reply.toString()))
                assertEquals(Update(watch, 7, listOf(5, 6, 7), "title-7"), take())
                assertTrue(stopped.isEmpty())
            }
        }
    }

    @Test fun transientPageFailureRetriesButMissingHistoryStopsOnlyItsOwnWatch() = refusedHistory(legacy = true)

    @Test fun anExplicitHistoryRefusalStopsWithoutConsultingTheLegacyEndpoint() = refusedHistory(legacy = false)

    private fun refusedHistory(legacy: Boolean) {
        MockWebServer().use { server ->
            val initial = SessionPeer(server)
            val next = SessionPeer(server)
            server.enqueue(MockResponse().setResponseCode(429))
            if (legacy) server.enqueue(MockResponse().setResponseCode(404))
            server.enqueue(MockResponse().setResponseCode(if (legacy) 404 else 400))
            val updates = LinkedBlockingQueue<Int>()
            val stopped = LinkedBlockingQueue<Pair<SessionWatch, SessionWatch.Reason>>()
            val main = SessionWatch("main")
            SessionTransport(server.url("/").toString(), retryDelayMs = 10,
                onStopped = { watch, reason, _ -> stopped.add(watch to reason) }) {
                updates.add(it.transcript.cursor)
            }.use { transport ->
                transport.subscribe(main)
                transport.subscribe(SessionWatch("other"))
                initial.ready()
                initial.snapshot(initial.follow("main"), 1)
                initial.follow("other")
                assertEquals(1, updates.poll(5, TimeUnit.SECONDS))
                initial.restart()
                next.ready()
                val stream = next.follow("main")
                val neighbour = next.follow("other")
                next.snapshot(stream, 4)
                assertEquals(stream, next.next().getString("streamId"))
                val retry = next.follow("main")
                next.snapshot(retry, 4)
                assertEquals(main to SessionWatch.Reason.REFUSED, stopped.poll(2, TimeUnit.SECONDS))
                assertEquals(1, main.transcript.cursor)
                next.snapshot(neighbour, 9)
                assertEquals(9, updates.poll(5, TimeUnit.SECONDS))
                val expected = listOf("/api/remote.mux", "/api/remote.mux", "/api/session/events", "/api/session/events") +
                    if (legacy) listOf("/api/session/page") else emptyList()
                assertEquals(expected, expected.map { server.takeRequest(2, TimeUnit.SECONDS)?.path })
                assertEquals(expected.size, server.requestCount)
            }
        }
    }

    private fun runCancelDuringPage(replyFor: (String) -> MockResponse) {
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
                }
                val page = checkNotNull(server.takeRequest(5, TimeUnit.SECONDS))
                assertEquals("/api/session/events", page.path)
                val rpcId = JSONObject(page.body.readUtf8()).getString("rpcId")

                transport.cancel(watch)
                val cancelFrame = next.next()
                assertEquals("cancel", cancelFrame.getString("type"))
                assertEquals(stream, cancelFrame.getString("streamId"))

                // Neighbour keeps advancing on the shared socket while the cancelled page settles.
                next.snapshot(neighbour, 1)
                assertEquals(Update(other, 1, emptyList(), null), take())
                next.item(neighbour, record(2))
                assertEquals(Update(other, 2, listOf(2), "title-2"), take())

                server.enqueue(replyFor(rpcId))

                // Use the neighbour as a serial barrier after releasing the late HTTP reply.
                next.item(neighbour, record(3))
                assertEquals(Update(other, 3, listOf(2, 3), "title-3"), take())

                assertNull(updates.poll(250, TimeUnit.MILLISECONDS))
                assertEquals(4, watch.transcript.cursor)
                assertEquals(3, server.requestCount)
            }
        }
    }

    @Test fun cancelDuringPageIgnoresLateReplyAndKeepsNeighbourAlive() = runCancelDuringPage { rpcId ->
        val value = JSONObject().put("records", JSONArray().put(record(5)).put(record(6)))
            .put("hasMore", false)
        val reply = JSONObject().put("type", "server-response").put("rpcId", rpcId)
            .put("result", JSONObject().put("ok", true).put("value", value))
        MockResponse().setHeader("Content-Type", "application/json").setBody(reply.toString())
    }

    @Test fun cancelDuringPageIgnoresFailureAndKeepsNeighbourAlive() = runCancelDuringPage {
        MockResponse().setResponseCode(500).setBody("server error")
    }
}

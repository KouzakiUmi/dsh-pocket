package io.github.kouzakiumi.dsh_pocket.nativeclient

import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SessionTransportTest {
    @Test fun handshakeClientErrorStopsInsteadOfReconnecting() {
        for (status in listOf(400, 404)) {
            MockWebServer().use { server ->
                server.enqueue(MockResponse().setResponseCode(status))
                val stopped = LinkedBlockingQueue<Pair<SessionWatch, SessionWatch.Reason>>()
                SessionTransport(server.url("/").toString(), retryDelayMs = 10,
                    onStopped = { watch, reason, _ -> stopped.add(watch to reason) }) {}.use { transport ->
                    val watch = SessionWatch("missing")
                    transport.subscribe(watch)
                    assertEquals(watch to SessionWatch.Reason.REFUSED, stopped.poll(5, TimeUnit.SECONDS))
                    assertEquals("/api/remote.mux", server.takeRequest(5, TimeUnit.SECONDS)?.path)
                    assertNull(server.takeRequest(250, TimeUnit.MILLISECONDS))
                    assertEquals(1, server.requestCount)
                }
            }
        }
    }

    @Test fun handshakeServerErrorStillReconnects() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(500))
            val peer = SessionPeer(server)
            val published = LinkedBlockingQueue<Int>()
            SessionTransport(server.url("/").toString(), retryDelayMs = 10) {
                published.add(it.transcript.cursor)
            }.use { transport ->
                transport.subscribe(SessionWatch("s"))
                peer.ready()
                peer.snapshot(peer.follow("s"), 2)
                assertEquals(2, published.poll(5, TimeUnit.SECONDS))
                repeat(2) { assertEquals("/api/remote.mux", server.takeRequest(5, TimeUnit.SECONDS)?.path) }
                assertEquals(2, server.requestCount)
            }
        }
    }

    @Test fun emittedFramesAndHttpPathsStayWithinReadOnlyWhitelist() = historyRead(false)

    @Test fun aMissingEventsExportReadsTheSameLegacyWindow() = historyRead(true)

    private fun historyRead(legacy: Boolean) {
        MockWebServer().use { server ->
            val initial = SessionPeer(server)
            val next = SessionPeer(server)
            val published = LinkedBlockingQueue<Int>()
            val watch = SessionWatch("main")
            SessionTransport(server.url("/").toString(), retryDelayMs = 10) {
                published.add(it.transcript.cursor)
            }.use { transport ->
                transport.subscribe(watch)
                initial.ready()
                val first = initial.follow("main")
                initial.snapshot(first, 1)
                assertEquals(1, published.poll(5, TimeUnit.SECONDS))
                initial.restart()

                next.ready()
                val second = next.follow("main")
                next.item(second, JSONObject().put("type", "snapshot").put("cursor", 3)
                    .put("records", JSONArray().put(
                        JSONObject().put("type", "event").put("event", JSONObject()
                            .put("type", "test").put("seq", 3)),
                    )))
                repeat(2) { assertEquals("/api/remote.mux", server.takeRequest(5, TimeUnit.SECONDS)?.path) }
                val page = checkNotNull(server.takeRequest(5, TimeUnit.SECONDS))
                assertEquals("/api/session/events", page.path)
                val body = JSONObject(page.body.readUtf8())
                assertEquals("session/events", body.getString("method"))
                if (legacy) {
                    server.enqueue(MockResponse().setResponseCode(404))
                    val old = checkNotNull(server.takeRequest(5, TimeUnit.SECONDS))
                    assertEquals("/api/session/page", old.path)
                    val fallback = JSONObject(old.body.readUtf8())
                    assertEquals("session/page", fallback.getString("method"))
                    assertEquals(body.getString("rpcId"), fallback.getString("rpcId"))
                    assertEquals(body.getJSONObject("payload").toString(), fallback.getJSONObject("payload").toString())
                }
                val value = JSONObject().put("records", JSONArray().put(
                    JSONObject().put("type", "event").put("event", JSONObject()
                        .put("type", "test").put("seq", 2)),
                )).put("hasMore", false)
                val reply = JSONObject().put("type", "server-response").put("rpcId", body.getString("rpcId"))
                    .put("result", JSONObject().put("ok", true).put("value", value))
                server.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody(reply.toString()))
                assertEquals(3, published.poll(5, TimeUnit.SECONDS))

                transport.cancel(watch)
                assertEquals("cancel", next.next().getString("type"))
                val frames = initial.receivedFrames + next.receivedFrames
                assertTrue(frames.isNotEmpty())
                for (frame in frames) {
                    when (frame.getString("type")) {
                        "open" -> assertTrue(frame.getString("endpoint") in setOf("\$events", "session/follow"))
                        "cancel" -> assertTrue(frame.has("streamId"))
                        else -> fail("Unexpected native frame: $frame")
                    }
                }
                // Cancelling the last watch already closes the transport. A server restart
                // here used to race the client's normal close and its onClosing response.
                assertEquals(1000, next.awaitCloseCode())
            }
        }
    }

    @Test fun readyDeadlineDiscardsSilentSocketAndReopensOnTheSameMount() {
        MockWebServer().use { server ->
            val silent = SessionPeer(server)
            val next = SessionPeer(server)
            val published = LinkedBlockingQueue<Int>()
            SessionTransport(server.url("/engine/").toString(), readyTimeoutMs = 500, retryDelayMs = 10) {
                published.add(it.transcript.cursor)
            }.use { transport ->
                transport.subscribe(SessionWatch("s"))
                assertEquals("\$events", silent.next().getString("endpoint"))
                next.ready()
                next.snapshot(next.follow("s"), 4)
                assertEquals(4, published.poll(5, TimeUnit.SECONDS))
                repeat(2) {
                    assertEquals("/engine/api/remote.mux", server.takeRequest(5, TimeUnit.SECONDS)?.path)
                }
            }
        }
    }

    @Test fun resyncAndCancellationStayLocalWhileAnotherSubscriptionAdvances() {
        MockWebServer().use { server ->
            val peer = SessionPeer(server)
            val a = SessionWatch("a")
            val b = SessionWatch("b")
            val published = LinkedBlockingQueue<Pair<SessionWatch, Int>>()
            SessionTransport(server.url("/").toString(), retryDelayMs = 10) {
                published.add(it to it.transcript.cursor)
            }.use { transport ->
                transport.subscribe(a)
                transport.subscribe(b)
                peer.ready()
                val first = peer.follow("a")
                val other = peer.follow("b")
                peer.snapshot(first, 1)
                peer.snapshot(other, 10)
                assertEquals(a to 1, published.poll(5, TimeUnit.SECONDS))
                assertEquals(b to 10, published.poll(5, TimeUnit.SECONDS))
                peer.event(first, 3)
                assertEquals(first, peer.next().getString("streamId"))
                val newId = peer.follow("a")
                assertNotEquals(first, newId)
                peer.event(first, 2)
                peer.snapshot(newId, 1)
                assertEquals(a to 1, published.poll(5, TimeUnit.SECONDS))
                transport.cancel(a)
                val cancel = peer.next()
                assertEquals("cancel", cancel.getString("type"))
                assertEquals(newId, cancel.getString("streamId"))
                peer.event(newId, 2)
                peer.event(other, 11)
                assertEquals(b to 11, published.poll(5, TimeUnit.SECONDS))
                assertEquals(1, server.requestCount)
            }
        }
    }

    @Test fun pageRefusalPausesTheWholeGenerationAndOnlyReopensRemainingWatches() {
        MockWebServer().use { server ->
            val initial = SessionPeer(server)
            val reconnect = SessionPeer(server)
            server.enqueue(MockResponse().setResponseCode(403))
            val resumed = SessionPeer(server)
            val a = SessionWatch("a")
            val b = SessionWatch("b")
            val published = LinkedBlockingQueue<Int>()
            SessionTransport(server.url("/").toString(), "dsh-auth-test=old", retryDelayMs = 10,
                onAuthRequired = { published.add(-1) }) {
                published.add(it.transcript.cursor)
            }.use { transport ->
                transport.subscribe(a)
                transport.subscribe(b)
                initial.ready()
                initial.snapshot(initial.follow("a"), 1)
                initial.follow("b")
                assertEquals(1, published.poll(5, TimeUnit.SECONDS))
                initial.restart()
                reconnect.ready()
                reconnect.snapshot(reconnect.follow("a"), 4)
                assertEquals(-1, published.poll(5, TimeUnit.SECONDS))
                transport.cancel(a)
                transport.resume("dsh-auth-test=fresh")
                resumed.ready()
                resumed.snapshot(resumed.follow("b"), 10)
                assertEquals(10, published.poll(5, TimeUnit.SECONDS))
                repeat(3) { assertEquals("dsh-auth-test=old", server.takeRequest(5, TimeUnit.SECONDS)?.getHeader("Cookie")) }
                assertEquals("dsh-auth-test=fresh", server.takeRequest(5, TimeUnit.SECONDS)?.getHeader("Cookie"))
            }
        }
    }

    @Test fun missingSnapshotReopensOnlyItsStreamAndIgnoresTheLateReply() {
        MockWebServer().use { server ->
            val peer = SessionPeer(server)
            val updates = LinkedBlockingQueue<Int>()
            SessionTransport(server.url("/").toString(), snapshotTimeoutMs = 500, retryDelayMs = 10) {
                updates.add(it.transcript.cursor)
            }.use { transport ->
                transport.subscribe(SessionWatch("slow"))
                transport.subscribe(SessionWatch("normal"))
                peer.ready()
                val slow = peer.follow("slow")
                val normal = peer.follow("normal")
                peer.snapshot(normal, 2)
                assertEquals(2, updates.poll(5, TimeUnit.SECONDS))
                val cancel = peer.next()
                assertEquals("cancel", cancel.getString("type"))
                assertEquals(slow, cancel.getString("streamId"))
                val replacement = peer.follow("slow")
                peer.snapshot(slow, 100)
                peer.snapshot(replacement, 4)
                peer.event(normal, 3)
                assertEquals(4, updates.poll(5, TimeUnit.SECONDS))
                assertEquals(3, updates.poll(5, TimeUnit.SECONDS))
                assertEquals(1, server.requestCount)
            }
        }
    }

    @Test fun anIdleRecoveredSnapshotResetsEarlierOpenFailures() {
        MockWebServer().use { server ->
            val peer = SessionPeer(server)
            val updates = LinkedBlockingQueue<Int>()
            SessionTransport(server.url("/").toString(), retryDelayMs = 1,
                onStopped = { _, _, _ -> updates.add(-1) }) {
                updates.add(it.transcript.cursor)
            }.use { transport ->
                transport.subscribe(SessionWatch("idle"))
                peer.ready()
                repeat(5) {
                    val id = peer.follow("idle")
                    peer.end(id)
                    assertEquals(id, peer.next().getString("streamId"))
                }
                val recovered = peer.follow("idle")
                peer.snapshot(recovered, 3)
                assertEquals(3, updates.poll(5, TimeUnit.SECONDS))
                peer.end(recovered)
                assertEquals(recovered, peer.next().getString("streamId"))
                assertNull(updates.poll(100, TimeUnit.MILLISECONDS))
                peer.snapshot(peer.follow("idle"), 3)
                assertEquals(3, updates.poll(5, TimeUnit.SECONDS))
            }
        }
    }

    @Test fun aSlowConsumerStillReceivesTheWholeBurstInOrder() {
        MockWebServer().use { server ->
            val peer = SessionPeer(server)
            val updates = LinkedBlockingQueue<Int>()
            val allow = java.util.concurrent.CountDownLatch(1)
            SessionTransport(server.url("/").toString()) {
                val cursor = it.transcript.cursor
                updates.add(cursor)
                if (cursor == 0) allow.await(5, TimeUnit.SECONDS)
            }.use { transport ->
                transport.subscribe(SessionWatch("burst"))
                peer.ready()
                val id = peer.follow("burst")
                peer.snapshot(id, 0)
                assertEquals(0, updates.poll(5, TimeUnit.SECONDS))
                try {
                    for (seq in 1..256) peer.event(id, seq)
                } finally {
                    allow.countDown()
                }
                for (seq in 1..256) assertEquals(seq, updates.poll(5, TimeUnit.SECONDS))
                assertEquals(1, server.requestCount)
            }
        }
    }

    @Test fun permanentRefusalAndRepeatedGapsRetireOnlyTheAffectedWatch() {
        MockWebServer().use { server ->
            val peer = SessionPeer(server)
            val refused = SessionWatch("missing")
            val broken = SessionWatch("broken")
            val stopped = LinkedBlockingQueue<Pair<SessionWatch, SessionWatch.Reason>>()
            val updates = LinkedBlockingQueue<Int>()
            SessionTransport(server.url("/").toString(), retryDelayMs = 1,
                onStopped = { watch, reason, _ -> stopped.add(watch to reason) }) {
                updates.add(it.transcript.cursor)
            }.use { transport ->
                transport.subscribe(refused)
                transport.subscribe(broken)
                transport.subscribe(SessionWatch("normal"))
                peer.ready()
                val missing = peer.follow("missing")
                var id = peer.follow("broken")
                val normal = peer.follow("normal")
                peer.refuse(missing)
                assertEquals(refused to SessionWatch.Reason.REFUSED, stopped.poll(5, TimeUnit.SECONDS))
                assertEquals(missing, peer.next().getString("streamId"))
                repeat(6) { attempt ->
                    if (attempt != 0) id = peer.follow("broken")
                    peer.snapshot(id, 2)
                    peer.event(id, 4)
                    assertEquals(2, updates.poll(5, TimeUnit.SECONDS))
                    assertEquals(id, peer.next().getString("streamId"))
                }
                assertEquals(broken to SessionWatch.Reason.RESYNC, stopped.poll(5, TimeUnit.SECONDS))
                peer.snapshot(normal, 17)
                assertEquals(17, updates.poll(5, TimeUnit.SECONDS))
                assertEquals(1, server.requestCount)
            }
        }
    }
}

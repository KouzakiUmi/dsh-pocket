package io.github.kouzakiumi.dsh_pocket.nativeclient

import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import javax.net.ServerSocketFactory
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.QueueDispatcher
import okhttp3.mockwebserver.SocketPolicy
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SessionOwnerTest {
    private fun <T> LinkedBlockingQueue<T>.next(): T = checkNotNull(poll(5, TimeUnit.SECONDS))
    private val published = LinkedBlockingQueue<Triple<Int, String, Int>>()
    private val auth = LinkedBlockingQueue<Int>()
    private val stopped = LinkedBlockingQueue<Triple<Int, String, SessionWatch.Reason>>()
    private fun owner(queue: LinkedBlockingQueue<() -> Unit>? = null, loopbackOnly: Boolean = true) = SessionOwner(
        publishExecutor = queue?.let { { task -> it.add(task) } },
        onPublish = { gen, session, cursor -> published.add(Triple(gen, session, cursor)) },
        onStopped = { gen, session, reason -> stopped.add(Triple(gen, session, reason)) },
        onAuthRequired = { auth.add(it) },
        loopbackOnly = loopbackOnly,
    )

    // MockWebServer 4 waits for its listener to reply to a closing handshake.
    // Keep SessionPeer unchanged; observe real close frames and TCP failures here.
    private class Peers(private val respond: Boolean = true) : QueueDispatcher() {
        val closing = LinkedBlockingQueue<WebSocket>()
        val closed = LinkedBlockingQueue<Int>()
        val failed = LinkedBlockingQueue<WebSocket>()
        val opened = LinkedBlockingQueue<WebSocket>()
        val follows = LinkedBlockingQueue<String>()
        override fun enqueueResponse(response: MockResponse) {
            val peer = response.webSocketListener
            if (peer != null) response.withWebSocketUpgrade(object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) { opened.add(webSocket) }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    val frame = JSONObject(text)
                    if (frame.optString("endpoint") == "session/follow") follows.add(frame.getString("streamId"))
                    peer.onMessage(webSocket, text)
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    closing.add(webSocket)
                    if (respond) webSocket.close(1000, null)
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { closed.add(code) }
                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { failed.add(webSocket) }
            })
            super.enqueueResponse(response)
        }
    }

    private fun server(peers: Peers = Peers()) = MockWebServer().apply { dispatcher = peers }
    private val MockWebServer.host get() = url("/").toString()
    private fun MockWebServer.request() = checkNotNull(takeRequest(5, TimeUnit.SECONDS))
    private fun SessionPeer.cancel(id: String) {
        val cancel = next()
        assertEquals("cancel", cancel.getString("type"))
        assertEquals(id, cancel.getString("streamId"))
    }

    private fun SessionPeer.baseline(): Pair<String, String> {
        ready()
        val a = follow("a")
        val b = follow("b")
        snapshot(a, 1)
        snapshot(b, 1)
        assertEquals(Triple(1, "a", 1), published.next())
        assertEquals(Triple(1, "b", 1), published.next())
        return a to b
    }

    private fun SessionOwner.gap(server: MockWebServer, initial: SessionPeer, next: SessionPeer): Pair<String, String> {
        open(server.host, "probe=old", "a")
        open(server.host, "probe=old", "b")
        initial.baseline()
        initial.restart()
        next.ready()
        val a = next.follow("a")
        val b = next.follow("b")
        next.item(a, JSONObject().put("type", "snapshot").put("cursor", 4).put("records", JSONArray().put(
            JSONObject().put("type", "event").put("event", JSONObject().put("type", "test").put("seq", 4)),
        )))
        repeat(2) { assertEquals("/api/remote.mux", server.request().path) }
        assertEquals("/api/session/page", server.request().path)
        assertEquals(1, stats()["pages"])
        return a to b
    }

    @Test fun loopbackOwnerRejectsNonLoopbackHostWithoutOpeningTransport() {
        owner().use { owner ->
            assertThrows(IllegalArgumentException::class.java) {
                owner.open("https://example.com", null, "a")
            }
            assertEquals(0, owner.stats()["generation"])
            assertTrue((owner.stats()["sessions"] as List<*>).isEmpty())
        }
    }

    @Test fun productionOwnerRejectsNonLoopbackPlainHttpWithoutOpeningTransport() {
        owner(loopbackOnly = false).use { owner ->
            assertThrows(IllegalArgumentException::class.java) {
                owner.open("http://example.com", null, "a")
            }
            assertTrue((owner.stats()["sessions"] as List<*>).isEmpty())
        }
    }

    @Test fun productionOwnerStillRejectsUrlCredentialsWithoutOpeningTransport() {
        owner(loopbackOnly = false).use { owner ->
            assertThrows(IllegalArgumentException::class.java) {
                owner.open("https://user:pass@example.com", null, "a")
            }
            assertEquals(0, owner.stats()["generation"])
            assertTrue((owner.stats()["sessions"] as List<*>).isEmpty())
        }
    }

    @Test fun productionOwnerStillAllowsLoopback() {
        server().use { server ->
            owner(loopbackOnly = false).use { owner ->
                assertEquals(1, owner.open(server.host, null, "a"))
                assertEquals(listOf("a"), owner.stats()["sessions"])
            }
        }
    }

    @Test fun repeatedInvalidProductionHostLeavesOwnerStateUnchanged() {
        owner(loopbackOnly = false).use { owner ->
            repeat(2) {
                assertThrows(IllegalArgumentException::class.java) {
                    owner.open("http://example.org", null, "a")
                }
                assertEquals(0, owner.stats()["generation"])
                assertEquals(emptyList<String>(), owner.stats()["sessions"])
                assertEquals(0, owner.stats()["connections"])
            }
        }
    }

    @Test fun invalidProductionHostCannotRetireTheCurrentSession() {
        server().use { server ->
            val peer = SessionPeer(server)
            owner(loopbackOnly = false).use { owner ->
                assertEquals(1, owner.open(server.host, null, "a"))
                peer.ready()
                val id = peer.follow("a")
                peer.snapshot(id, 1)
                assertEquals(Triple(1, "a", 1), published.next())
                val before = owner.stats()
                assertThrows(IllegalArgumentException::class.java) {
                    owner.open("http://example.org", null, "a")
                }
                assertEquals(before, owner.stats())
                peer.event(id, 2)
                assertEquals(Triple(1, "a", 2), published.next())
            }
        }
    }

    @Test fun repeatedOpenDoesNotSubscribeTwiceAndCloseCancelsOnlyItsPage() {
        val peers = Peers()
        server(peers).use { server ->
            val initial = SessionPeer(server)
            val next = SessionPeer(server)
            owner().use { owner ->
                val (a, b) = owner.gap(server, initial, next)
                assertEquals(1, owner.open(server.host, null, "a"))
                owner.close("unknown")
                owner.close("a")
                next.cancel(a)
                assertEquals(1, owner.stats()["pagesCanceled"])
                assertEquals(1, owner.stats()["subscriptions"])
                server.enqueue(MockResponse().setResponseCode(403))
                next.event(a, 5)
                next.snapshot(b, 1)
                next.event(b, 2)
                assertEquals(Triple(1, "b", 1), published.next())
                assertEquals(Triple(1, "b", 2), published.next())
                assertEquals(4, peers.follows.size)
                assertNull(auth.poll(150, TimeUnit.MILLISECONDS))
                assertTrue(published.isEmpty())
            }
        }
    }

    @Test fun backgroundFlushesBothCancelsBeforeCloseAndResumesExactlyOnce() {
        val peers = Peers()
        server(peers).use { server ->
            var peer = SessionPeer(server)
            owner().use { owner ->
                owner.open(server.host, null, "a")
                owner.open(server.host, null, "b")
                var ids = peer.baseline()
                repeat(3) { round ->
                    owner.background()
                    owner.background()
                    peer.cancel(ids.first)
                    peer.cancel(ids.second)
                    assertEquals(1000, peers.closed.next())
                    assertEquals(0, owner.stats()["subscriptions"])
                    assertEquals(listOf("a", "b"), owner.stats()["sessions"])
                    peer = SessionPeer(server)
                    owner.foreground()
                    owner.foreground()
                    ids = peer.baseline()
                    peer.event(ids.second, 2)
                    assertEquals(Triple(1, "b", 2), published.next())
                    assertEquals(2, owner.stats()["subscriptions"])
                    assertEquals(round + 2, owner.stats()["connections"])
                    assertEquals(2 * (round + 2), peers.follows.size)
                }
            }
        }
    }

    @Test fun repeatedCloseAndOpenOnlyReattachesOneSession() {
        server().use { server ->
            val peer = SessionPeer(server)
            owner().use { owner ->
                owner.open(server.host, null, "b")
                peer.ready()
                val b = peer.follow("b")
                peer.snapshot(b, 1)
                assertEquals(Triple(1, "b", 1), published.next())
                owner.open(server.host, null, "a")
                var a = peer.follow("a")
                repeat(5) {
                    owner.close("a")
                    owner.open(server.host, null, "a")
                    peer.cancel(a)
                    a = peer.follow("a")
                    peer.snapshot(a, it)
                    assertEquals(Triple(1, "a", it), published.next())
                    assertEquals(2, owner.stats()["subscriptions"])
                }
                peer.event(b, 2)
                assertEquals(Triple(1, "b", 2), published.next())
                assertEquals(1, server.requestCount)
            }
        }
    }

    @Test fun backgroundCancelsPageButRetainsBaselineForHistoryAfterForeground() {
        val peers = Peers()
        server(peers).use { server ->
            val initial = SessionPeer(server)
            val next = SessionPeer(server)
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            val resumed = SessionPeer(server)
            owner().use { owner ->
                val (a, b) = owner.gap(server, initial, next)
                owner.background()
                next.cancel(a)
                next.cancel(b)
                assertEquals(1000, peers.closed.next())
                assertEquals(1, owner.stats()["pagesCanceled"])

                owner.foreground()
                resumed.ready()
                val restored = resumed.follow("a")
                val neighbor = resumed.follow("b")
                resumed.snapshot(restored, 4)
                assertEquals("/api/remote.mux", server.request().path)
                assertEquals("/api/session/page", server.request().path)
                owner.close("a")
                resumed.cancel(restored)
                assertEquals(2, owner.stats()["pages"])
                assertEquals(2, owner.stats()["pagesCanceled"])
                server.enqueue(MockResponse().setResponseCode(403))
                resumed.snapshot(neighbor, 1)
                resumed.event(neighbor, 2)
                assertEquals(Triple(1, "b", 1), published.next())
                assertEquals(Triple(1, "b", 2), published.next())
                assertEquals(1, owner.stats()["subscriptions"])
            }
        }
    }

    @Test fun closedTransportDoesNotOpenStraySocket() {
        server().use { server ->
            val started = CountDownLatch(1)
            val release = CountDownLatch(1)
            lateinit var worker: Thread
            SessionTransport(server.host, onConnectionStarted = {
                worker = Thread.currentThread()
                started.countDown()
                release.await(5, TimeUnit.SECONDS)
            }) {}.use { transport ->
                transport.subscribe(SessionWatch("a"))
                try {
                    assertTrue(started.await(5, TimeUnit.SECONDS))
                    transport.close()
                } finally {
                    release.countDown()
                }
                // A failed cleanup task (e.g. accessing an uninitialized socket)
                // would leave the scheduled executor running after close.
                worker.join(5_000)
                assertFalse(worker.isAlive)
                assertNull(server.takeRequest(250, TimeUnit.MILLISECONDS))
                assertEquals(0, server.requestCount)
            }
        }
    }

    @Test fun switchingHostsCancelsInFlightPageAndPublishesOnlyNewSnapshot() {
        val peers = Peers()
        server(peers).use { old ->
            server().use { new ->
                val initial = SessionPeer(old)
                val next = SessionPeer(old)
                old.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
                val replacement = SessionPeer(new)
                owner().use { owner ->
                    owner.gap(old, initial, next)
                    assertEquals(0, owner.stats()["pagesCanceled"])
                    assertEquals(2, owner.open(new.host, null, "a"))
                    peers.awaitGapSocketFailure()
                    assertEquals(1, owner.stats()["pagesCanceled"])
                    replacement.ready()
                    replacement.snapshot(replacement.follow("a"), 20)
                    assertEquals(Triple(2, "a", 20), published.next())
                    assertEquals(listOf("a"), owner.stats()["sessions"])
                    assertEquals(3, owner.stats()["connections"])
                    assertEquals(1, new.requestCount)
                }
            }
        }
    }

    @Test fun switchingHostsDropsQueuedPublishAndForciblyClosesOldSocket() {
        val peers = Peers()
        server(peers).use { old ->
            server().use { new ->
                val first = SessionPeer(old)
                val second = SessionPeer(new)
                val queue = LinkedBlockingQueue<() -> Unit>()
                owner(queue).use { owner ->
                    assertEquals(1, owner.open(old.host, "probe=old", "a"))
                    first.ready()
                    val id = first.follow("a")
                    first.snapshot(id, 1)
                    val pending = queue.next()
                    assertEquals(2, owner.open(new.host, null, "a"))
                    val retired = peers.failed.next()
                    assertFalse(retired.send(JSONObject().put("type", "item").put("streamId", id).toString()))
                    pending()
                    assertEquals(1, owner.stats()["staleDrops"])
                    assertTrue(published.isEmpty())
                    second.ready()
                    assertNull(new.request().getHeader("Cookie"))
                    second.snapshot(second.follow("a"), 42)
                    queue.next().invoke()
                    assertEquals(Triple(2, "a", 42), published.next())
                    assertEquals(1, owner.stats()["publishes"])
                    assertTrue(queue.isEmpty())
                }
            }
        }
    }

    @Test fun queuedPublishCannotCrossBackgroundOrReopeningTheSameId() {
        server().use { server ->
            val initial = SessionPeer(server)
            val next = SessionPeer(server)
            val queue = LinkedBlockingQueue<() -> Unit>()
            owner(queue).use { owner ->
                owner.open(server.host, null, "a")
                initial.ready()
                initial.snapshot(initial.follow("a"), 1)
                val pending = queue.next()
                owner.background()
                owner.foreground()
                pending()
                next.ready()
                val a = next.follow("a")
                next.snapshot(a, 1)
                val pendingAgain = queue.next()
                owner.open(server.host, null, "b")
                next.follow("b")
                owner.close("a")
                owner.open(server.host, null, "a")
                pendingAgain()
                next.cancel(a)
                next.snapshot(next.follow("a"), 8)
                queue.next().invoke()
                assertEquals(Triple(1, "a", 8), published.next())
                assertEquals(2, owner.stats()["staleDrops"])
            }
        }
    }

    private fun authScenario(page: Boolean) {
        server().use { server ->
            owner().use { owner ->
                if (page) {
                    val initial = SessionPeer(server)
                    val next = SessionPeer(server)
                    server.enqueue(MockResponse().setResponseCode(403))
                    owner.gap(server, initial, next)
                } else {
                    server.enqueue(MockResponse().setResponseCode(401))
                    owner.open(server.host, "probe=old", "a")
                    owner.open(server.host, "probe=old", "b")
                    assertEquals("probe=old", server.request().getHeader("Cookie"))
                }
                assertEquals(1, auth.next())
                assertEquals(1, owner.stats()["authPauses"])
                assertEquals(0, owner.stats()["subscriptions"])
                val resumed = SessionPeer(server)
                owner.close("a")
                assertNull(server.takeRequest(650, TimeUnit.MILLISECONDS))
                owner.resume("probe=new")
                resumed.ready()
                assertEquals("probe=new", server.request().getHeader("Cookie"))
                resumed.snapshot(resumed.follow("b"), 1)
                assertEquals(Triple(1, "b", 1), published.next())
                assertEquals(listOf("b"), owner.stats()["sessions"])
                assertEquals(1, owner.stats()["subscriptions"])
                assertEquals(if (page) 3 else 2, owner.stats()["connections"])
                assertFalse(owner.stats().toString().contains("probe="))
            }
        }
    }

    @Test fun handshake401StopsRetriesUntilResume() = authScenario(false)
    @Test fun page403StopsRetriesUntilResume() = authScenario(true)

    @Test fun disposeDropsAlreadyQueuedPublish() {
        server().use { server ->
            val peer = SessionPeer(server)
            val queue = LinkedBlockingQueue<() -> Unit>()
            owner(queue).use { owner ->
                owner.open(server.host, null, "a")
                peer.ready()
                peer.snapshot(peer.follow("a"), 1)
                val pending = queue.next()
                owner.close()
                pending()
                assertEquals(1, owner.stats()["staleDrops"])
                assertEquals(0, owner.stats()["publishes"])
                assertTrue(published.isEmpty())
            }
        }
    }

    @Test fun disposeCompletesPendingRowsReadWithNullExactlyOnce() {
        server().use { server ->
            val peer = SessionPeer(server)
            val queue = LinkedBlockingQueue<() -> Unit>()
            owner(queue).use { owner ->
                owner.open(server.host, null, "a")
                peer.ready()
                peer.snapshot(peer.follow("a"), 1)
                queue.next().invoke()
                assertEquals(Triple(1, "a", 1), published.next())
                var result: Map<String, Any>? = null
                var callbacks = 0
                owner.rows("a") { callbacks++; result = it }
                val pending = queue.next()
                owner.close()
                pending()
                assertEquals(1, callbacks)
                assertNull(result)
            }
        }
    }

    private fun Peers.awaitGapSocketFailure() {
        opened.next()
        val active = opened.next()
        // The original restart may also have reported a failure. Wait for
        // the socket that actually owns the pending history call.
        if (failed.next() !== active) assertSame(active, failed.next())
    }

    @Test fun disposeCancelsPendingHistoryAndIsTerminal() {
        val peers = Peers()
        server(peers).use { server ->
            val initial = SessionPeer(server)
            val next = SessionPeer(server)
            owner().use { owner ->
                owner.gap(server, initial, next)
                owner.close()
                peers.awaitGapSocketFailure()
                server.enqueue(MockResponse().setResponseCode(403))
                val disposed = owner.stats()
                assertEquals(1, disposed["pagesCanceled"])
                assertEquals(emptyList<String>(), disposed["sessions"])
                assertEquals(0, disposed["subscriptions"])
                owner.open(server.host, null, "a")
                assertThrows(IllegalArgumentException::class.java) { owner.open(server.host + "?q=1", null, "a") }
                assertThrows(IllegalArgumentException::class.java) { owner.open("http://example.org", null, "a") }
                assertThrows(IllegalArgumentException::class.java) { owner.open(server.host, "x\ny", "a") }
                assertThrows(IllegalArgumentException::class.java) { owner.open(server.host, null, " ") }
                owner.close("b")
                owner.background()
                owner.foreground()
                assertThrows(IllegalArgumentException::class.java) { owner.resume("x\ny") }
                owner.resume("probe=new")
                owner.close()
                assertNull(server.takeRequest(200, TimeUnit.MILLISECONDS))
                assertEquals(disposed, owner.stats())
                assertTrue(published.isEmpty())
            }
        }
    }

    @Test fun backgroundOpenDefersConnectionUntilForeground() {
        server().use { server ->
            val peer = SessionPeer(server)
            owner().use { owner ->
                owner.background()
                owner.open(server.host, null, "a")
                assertEquals(listOf("a"), owner.stats()["sessions"])
                assertEquals(0, owner.stats()["subscriptions"])
                assertNull(server.takeRequest(200, TimeUnit.MILLISECONDS))
                owner.foreground()
                peer.ready()
                peer.snapshot(peer.follow("a"), 1)
                assertEquals(Triple(1, "a", 1), published.next())
            }
        }
    }

    @Test fun lastCloseAllowsImmediateReopenAndBoundsUnansweredHandshake() {
        val peers = Peers(respond = false)
        server(peers).use { server ->
            val sockets = LinkedBlockingQueue<Socket>()
            server.serverSocketFactory = object : ServerSocketFactory() {
                override fun createServerSocket() = object : ServerSocket() {
                    override fun accept(): Socket = super.accept().also { sockets.add(it) }
                }
                override fun createServerSocket(port: Int) = error("unexpected overload")
                override fun createServerSocket(port: Int, backlog: Int) = error("unexpected overload")
                override fun createServerSocket(port: Int, backlog: Int, address: InetAddress) = error("unexpected overload")
            }
            val initial = SessionPeer(server)
            val reopened = SessionPeer(server)
            owner().use { owner ->
                owner.open(server.host, null, "a")
                initial.ready()
                val a = initial.follow("a")
                val socket = sockets.next()
                owner.close("a")
                initial.cancel(a)
                val unanswered = peers.closing.next()
                try {
                    owner.open(server.host, null, "a")
                    reopened.ready()
                    reopened.snapshot(reopened.follow("a"), 3)
                    assertEquals(Triple(1, "a", 3), published.next())
                    assertEquals(2, server.requestCount)
                    // The peer has received close but never answered it. Verify
                    // the underlying TCP stream stays open briefly then hits EOF.
                    socket.soTimeout = 100
                    assertThrows(java.net.SocketTimeoutException::class.java) { socket.getInputStream().read() }
                    socket.soTimeout = 2_000
                    assertEquals(-1, socket.getInputStream().read())
                } finally {
                    unanswered.close(1000, null)
                }
            }
        }
    }

    @Test fun permanentRefusalOnlyStopsThatSession() {
        server().use { server ->
            val peer = SessionPeer(server)
            owner().use { owner ->
                owner.open(server.host, null, "a")
                owner.open(server.host, null, "b")
                val (a, b) = peer.baseline()
                peer.refuse(a)
                assertEquals(Triple(1, "a", SessionWatch.Reason.REFUSED), stopped.next())
                assertEquals(listOf("b"), owner.stats()["sessions"])
                peer.event(b, 2)
                assertEquals(Triple(1, "b", 2), published.next())
            }
        }
    }

    private fun userSnapshot(session: String, text: String, cursor: Int = 0): JSONObject = JSONObject()
        .put("type", "snapshot")
        .put("header", JSONObject().put("id", session))
        .put("cursor", cursor)
        .put("records", JSONArray().put(
            JSONObject().put("type", "event").put(
                "event",
                JSONObject().put("type", "user/message").put("seq", cursor).put("time", 1000L)
                    .put("data", JSONObject().put("id", "u$cursor").put("role", "user")
                        .put("content", JSONArray().put(JSONObject().put("type", "text").put("text", text)))
                        .put("source", JSONObject().put("kind", "user"))),
            ),
        ))

    private fun userEvent(session: String, text: String, seq: Int): JSONObject =
        userSnapshot(session, text, seq).getJSONArray("records").getJSONObject(0)

    @Test fun rowsReadTheRequestedSessionWithoutExpandingPublishedEvents() {
        server().use { server ->
            val peer = SessionPeer(server)
            owner().use { owner ->
                owner.open(server.host, null, "a")
                owner.open(server.host, null, "b")
                val (a, b) = peer.baseline()
                peer.item(a, userEvent("a", "only a", 2))
                peer.item(b, userEvent("b", "only b", 2))
                assertEquals(Triple(1, "a", 2), published.next())
                assertEquals(Triple(1, "b", 2), published.next())
                var result: Map<String, Any>? = null
                var callbackWasLockFree = false
                val completed = CountDownLatch(1)
                owner.rows("a") {
                    result = it
                    val observed = CountDownLatch(1)
                    Thread { owner.stats(); observed.countDown() }.start()
                    callbackWasLockFree = observed.await(1, TimeUnit.SECONDS)
                    completed.countDown()
                }
                assertTrue(completed.await(5, TimeUnit.SECONDS))
                assertNotNull(result)
                assertEquals(1, result!!["generation"])
                assertEquals("a", result!!["session"])
                assertEquals(true, result!!["ready"])
                assertTrue(callbackWasLockFree)
                @Suppress("UNCHECKED_CAST")
                val items = result!!["items"] as List<Map<String, Any?>>
                assertEquals("only a", items.single()["text"])
                assertTrue(published.isEmpty())
            }
        }
    }

    @Test fun rowsRejectBackgroundAndDisposedSessionsAtEntry() {
        server().use { server ->
            owner().use { owner ->
                owner.background()
                owner.open(server.host, null, "a")
                var callbacks = 0
                owner.rows("a") { assertNull(it); callbacks++ }
                assertEquals(1, callbacks)
                owner.close()
                owner.rows("a") { assertNull(it); callbacks++ }
                assertEquals(2, callbacks)
            }
        }
    }

    @Test fun rowsRejectAuthPausedSessionsAtEntry() {
        server().use { server ->
            server.enqueue(MockResponse().setResponseCode(401))
            owner().use { owner ->
                owner.open(server.host, null, "a")
                assertEquals(1, auth.next())
                var callbacks = 0
                owner.rows("a") { assertNull(it); callbacks++ }
                assertEquals(1, callbacks)
            }
        }
    }

    @Test fun rowsAreCopiedBeforeDeliveryAndFencedBySessionAndGeneration() {
        server().use { old ->
            server().use { new ->
                val first = SessionPeer(old)
                val second = SessionPeer(new)
                val queue = LinkedBlockingQueue<() -> Unit>()
                owner(queue).use { owner ->
                    owner.open(old.host, null, "a")
                    first.ready()
                    val id = first.follow("a")
                    first.item(id, userSnapshot("a", "old"))
                    queue.next().invoke()
                    assertEquals(Triple(1, "a", 0), published.next())
                    var result: Map<String, Any>? = null
                    var callbacks = 0
                    owner.rows("a") { callbacks++; result = it }
                    val pending = queue.next()
                    assertEquals(0, callbacks)
                    owner.close("a")
                    pending()
                    assertEquals(1, callbacks)
                    assertNull(result)

                    owner.open(old.host, null, "a")
                    first.cancel(id)
                    val replacement = SessionPeer(old)
                    replacement.ready()
                    val reopened = replacement.follow("a")
                    replacement.item(reopened, userSnapshot("a", "old again"))
                    queue.next().invoke()
                    assertEquals(Triple(1, "a", 0), published.next())
                    owner.rows("a") { callbacks++; result = it }
                    val staleGeneration = queue.next()
                    assertEquals(2, owner.open(new.host, null, "a"))
                    staleGeneration()
                    assertEquals(2, callbacks)
                    assertNull(result)

                    second.ready()
                    val current = second.follow("a")
                    second.item(current, userSnapshot("a", "new"))
                    queue.next().invoke()
                    assertEquals(Triple(2, "a", 0), published.next())
                    owner.rows("a") { callbacks++; result = it }
                    queue.next()()
                    assertEquals(3, callbacks)
                    assertEquals(2, result!!["generation"])
                    @Suppress("UNCHECKED_CAST")
                    val items = result!!["items"] as List<Map<String, Any?>>
                    assertEquals("new", items.single()["text"])
                }
            }
        }
    }
}

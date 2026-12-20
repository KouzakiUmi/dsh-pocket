package io.github.kouzakiumi.dsh_pocket.nativeclient

import java.io.Closeable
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
    private val publishedEvents = LinkedBlockingQueue<SessionOwner.Published>()
    private val stoppedEvents = LinkedBlockingQueue<SessionOwner.Stopped>()
    private val authEvents = LinkedBlockingQueue<Pair<Int, Int>>()
    private fun sessionOwner(queue: LinkedBlockingQueue<() -> Unit>? = null, loopbackOnly: Boolean = true) = SessionOwner(
        publishExecutor = queue?.let { { task -> it.add(task) } },
        onPublish = { publishedEvents.add(it); published.add(Triple(it.generation, it.session, it.cursor)) },
        onStopped = { stoppedEvents.add(it); stopped.add(Triple(it.generation, it.session, it.reason)) },
        onAuthRequired = { lifetime, generation -> authEvents.add(lifetime to generation); auth.add(generation) },
        loopbackOnly = loopbackOnly,
    )
    private fun owner(queue: LinkedBlockingQueue<() -> Unit>? = null, loopbackOnly: Boolean = true) =
        Legacy(sessionOwner(queue, loopbackOnly))

    /** Pre-lifetime call shape for the transport scenarios: one attached
     * lifetime, one fixed binding (hosts switch by URL), and close by the
     * session's latest registration. Lifetime tests use [SessionOwner] directly. */
    private class Legacy(val real: SessionOwner) : Closeable {
        val lifetime = real.attach().lifetime
        private val registrations = mutableMapOf<String, Int>()
        fun open(host: String, cookie: String?, session: String): Int =
            real.open(lifetime, 1, host, null, cookie, session).also { registrations[session] = it.registration }.generation
        fun close(session: String) {
            registrations.remove(session)?.let { real.close(lifetime, session, it) }
        }
        fun background() = real.background(lifetime)
        fun foreground() = real.foreground(lifetime)
        fun resume(cookie: String) = real.resume(lifetime, cookie)
        fun stats() = real.stats()
        fun rows(session: String, onRows: (Map<String, Any>?) -> Unit) = real.rows(lifetime, session, onRows)
        fun sync(session: String, sinceSeq: Int, onSync: (Map<String, Any?>?) -> Unit) {
            registrations[session]?.let { real.sync(lifetime, session, it, sinceSeq, onSync = onSync) }
        }
        override fun close() = real.close()
    }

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
    private val MockWebServer.authority get() = url("/").let { "${it.host}:${it.port}" }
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

    private fun Legacy.gap(server: MockWebServer, initial: SessionPeer, next: SessionPeer): Pair<String, String> {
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
                // Terminal: every lifetime call is stale; argument checks still run first.
                assertThrows(SessionOwner.StaleLifetimeException::class.java) { owner.open(server.host, null, "a") }
                assertThrows(IllegalArgumentException::class.java) { owner.open(server.host + "?q=1", null, "a") }
                assertThrows(IllegalArgumentException::class.java) { owner.open("http://example.org", null, "a") }
                assertThrows(IllegalArgumentException::class.java) { owner.open(server.host, "x\ny", "a") }
                assertThrows(IllegalArgumentException::class.java) { owner.open(server.host, null, " ") }
                assertThrows(SessionOwner.StaleLifetimeException::class.java) { owner.close("b") }
                assertThrows(SessionOwner.StaleLifetimeException::class.java) { owner.background() }
                assertThrows(SessionOwner.StaleLifetimeException::class.java) { owner.foreground() }
                assertThrows(IllegalArgumentException::class.java) { owner.resume("x\ny") }
                assertThrows(SessionOwner.StaleLifetimeException::class.java) { owner.resume("probe=new") }
                assertThrows(SessionOwner.StaleLifetimeException::class.java) { owner.real.stats(owner.lifetime) }
                val reattach = assertThrows(IllegalStateException::class.java) { owner.real.attach() }
                assertFalse(reattach is SessionOwner.StaleLifetimeException)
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

    @Test fun handshakeClientErrorRetiresTheSessionAsRefused() {
        server().use { server ->
            server.enqueue(MockResponse().setResponseCode(404))
            sessionOwner().use { owner ->
                val life = owner.attach().lifetime
                owner.open(life, 1, server.host, null, null, "a")
                assertEquals(
                    SessionOwner.Stopped(life, 1, "a", 1, SessionWatch.Reason.REFUSED, null),
                    stoppedEvents.next(),
                )
                assertEquals(emptyList<String>(), owner.stats()["sessions"])
                assertEquals(1, server.requestCount)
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

    private fun assertStale(call: () -> Unit) {
        assertThrows(SessionOwner.StaleLifetimeException::class.java) { call() }
    }

    @Test fun attachRetiresOldLifetimeAndDropsItsQueuedCallbacks() {
        val peers = Peers()
        server(peers).use { server ->
            val first = SessionPeer(server)
            val queue = LinkedBlockingQueue<() -> Unit>()
            sessionOwner(queue).use { owner ->
                val old = owner.attach()
                assertEquals(SessionOwner.Attached(1, 0), old)
                assertEquals(SessionOwner.Opened(1, 1), owner.open(old.lifetime, 7, server.host, null, null, "a"))
                first.ready()
                val id = first.follow("a")
                first.snapshot(id, 1)
                val pendingPublish = queue.next()
                var rows: Map<String, Any>? = mapOf()
                var rowsCallbacks = 0
                owner.rows(old.lifetime, "a") { rowsCallbacks++; rows = it }
                val pendingRows = queue.next()

                // A new bridge instance attaches: everything of lifetime 1 is retired.
                val second = SessionPeer(server)
                val current = owner.attach()
                assertEquals(SessionOwner.Attached(2, 0), current)
                assertSame(peers.opened.next(), peers.failed.next())
                assertEquals(emptyList<String>(), owner.stats()["sessions"])
                pendingPublish()
                pendingRows()
                assertTrue(publishedEvents.isEmpty())
                assertEquals(1, rowsCallbacks)
                assertNull(rows)
                assertEquals(1, owner.stats()["staleDrops"])
                assertEquals(0, owner.stats()["publishes"])

                // Every call naming the retired lifetime is rejected without running.
                assertStale { owner.open(old.lifetime, 7, server.host, null, null, "a") }
                assertStale { owner.close(old.lifetime, "a", 1) }
                assertStale { owner.background(old.lifetime) }
                assertStale { owner.foreground(old.lifetime) }
                assertStale { owner.resume(old.lifetime, "probe=new") }
                assertStale { owner.stats(old.lifetime) }
                assertStale { owner.rows(old.lifetime, "a") { rowsCallbacks++ } }
                assertStale { owner.detach(old.lifetime) }
                assertEquals(1, rowsCallbacks)
                assertEquals(true, owner.stats(current.lifetime)["foreground"])

                // The new lifetime starts like a fresh owner; only its callbacks pass.
                assertEquals(SessionOwner.Opened(1, 1), owner.open(current.lifetime, 7, server.host, null, null, "a"))
                second.ready()
                second.snapshot(second.follow("a"), 5)
                queue.next().invoke()
                assertEquals(SessionOwner.Published(2, 1, "a", 5, 1), publishedEvents.next())

                // detach is not terminal: the next attach serves again.
                owner.detach(current.lifetime)
                assertSame(peers.opened.next(), peers.failed.next())
                assertStale { owner.stats(current.lifetime) }
                assertStale { owner.open(current.lifetime, 7, server.host, null, null, "a") }
                val next = owner.attach()
                assertEquals(SessionOwner.Attached(3, 0), next)
                assertEquals(emptyList<String>(), owner.stats(next.lifetime)["sessions"])
                assertTrue(queue.isEmpty())
                assertTrue(publishedEvents.isEmpty())
            }
        }
    }

    @Test fun attachDropsQueuedAuthPauseOfRetiredLifetime() {
        server().use { server ->
            server.enqueue(MockResponse().setResponseCode(401))
            val queue = LinkedBlockingQueue<() -> Unit>()
            sessionOwner(queue).use { owner ->
                val old = owner.attach().lifetime
                owner.open(old, 1, server.host, null, "probe=old", "a")
                assertEquals("probe=old", server.request().getHeader("Cookie"))
                val pendingAuth = queue.next()
                val current = owner.attach().lifetime
                pendingAuth()
                assertTrue(authEvents.isEmpty())
                assertEquals(0, owner.stats(current)["authPauses"])
                // The new lifetime is not paused by the old 401.
                val peer = SessionPeer(server)
                owner.open(current, 1, server.host, null, "probe=new", "a")
                peer.ready()
                assertEquals("probe=new", server.request().getHeader("Cookie"))
            }
        }
    }

    @Test fun sameUrlWithNewBindingOrHostHeaderSwitchesGeneration() {
        val peers = Peers()
        server(peers).use { server ->
            val first = SessionPeer(server)
            val second = SessionPeer(server)
            sessionOwner().use { owner ->
                val life = owner.attach().lifetime
                assertEquals(SessionOwner.Opened(1, 1), owner.open(life, 1, server.host, null, "probe=old", "a"))
                first.ready()
                assertEquals("probe=old", server.request().getHeader("Cookie"))
                first.snapshot(first.follow("a"), 1)
                assertEquals(SessionOwner.Published(life, 1, "a", 1, 1), publishedEvents.next())
                // Same binding: a different cookie is not a host switch (resume refreshes it).
                assertEquals(SessionOwner.Opened(1, 2), owner.open(life, 1, server.host, null, "probe=other", "a"))
                assertEquals(1, owner.stats()["connections"])

                // Same URL, new binding (for example an engine restart on a reused port).
                assertEquals(SessionOwner.Opened(2, 3), owner.open(life, 2, server.host, null, "probe=new", "a"))
                assertSame(peers.opened.next(), peers.failed.next())
                second.ready()
                assertEquals("probe=new", server.request().getHeader("Cookie"))
                second.snapshot(second.follow("a"), 9)
                assertEquals(SessionOwner.Published(life, 2, "a", 9, 3), publishedEvents.next())
                assertEquals(listOf("a"), owner.stats()["sessions"])

                // Same URL and binding, new Host override: also a different host.
                val third = SessionPeer(server)
                assertEquals(SessionOwner.Opened(3, 4), owner.open(life, 2, server.host, "127.0.0.1:9", null, "a"))
                assertSame(peers.opened.next(), peers.failed.next())
                third.ready()
                third.snapshot(third.follow("a"), 3)
                assertEquals(SessionOwner.Published(life, 3, "a", 3, 4), publishedEvents.next())
                assertEquals(SessionOwner.Opened(3, 5), owner.open(life, 2, server.host, "127.0.0.1:9", null, "a"))
                assertEquals(3, owner.stats()["connections"])
            }
        }
    }

    @Test fun forwardedHostChangeUsesNewHostAndCookieAndNullRestoresDefault() {
        val peers = Peers()
        server(peers).use { server ->
            val first = SessionPeer(server)
            val second = SessionPeer(server)
            val third = SessionPeer(server)
            sessionOwner().use { owner ->
                val life = owner.attach().lifetime
                assertEquals(SessionOwner.Opened(1, 1), owner.open(life, 1, server.host, "one.test:8080", "probe=one", "a"))
                first.ready()
                val firstRequest = server.request()
                assertEquals("one.test:8080", firstRequest.getHeader("Host"))
                assertEquals("probe=one", firstRequest.getHeader("Cookie"))
                first.snapshot(first.follow("a"), 1)
                assertEquals(SessionOwner.Published(life, 1, "a", 1, 1), publishedEvents.next())

                assertEquals(SessionOwner.Opened(2, 2), owner.open(life, 1, server.host, "two.test:8080", "probe=two", "a"))
                assertSame(peers.opened.next(), peers.failed.next())
                second.ready()
                val secondRequest = server.request()
                assertEquals("two.test:8080", secondRequest.getHeader("Host"))
                assertEquals("probe=two", secondRequest.getHeader("Cookie"))
                second.snapshot(second.follow("a"), 2)
                assertEquals(SessionOwner.Published(life, 2, "a", 2, 2), publishedEvents.next())

                assertEquals(SessionOwner.Opened(3, 3), owner.open(life, 1, server.host, null, "probe=three", "a"))
                assertSame(peers.opened.next(), peers.failed.next())
                third.ready()
                val thirdRequest = server.request()
                assertEquals(server.authority, thirdRequest.getHeader("Host"))
                assertEquals("probe=three", thirdRequest.getHeader("Cookie"))
                third.snapshot(third.follow("a"), 3)
                assertEquals(SessionOwner.Published(life, 3, "a", 3, 3), publishedEvents.next())
                assertEquals(3, owner.stats()["connections"])
            }
        }
    }

    @Test fun invalidForwardedHostOverrideCannotReplaceTheLiveSession() {
        server().use { server ->
            val peer = SessionPeer(server)
            sessionOwner().use { owner ->
                val life = owner.attach().lifetime
                owner.open(life, 1, server.host, null, "probe=live", "a")
                peer.ready()
                val request = server.request()
                assertEquals(server.authority, request.getHeader("Host"))
                assertEquals("probe=live", request.getHeader("Cookie"))
                val id = peer.follow("a")
                peer.snapshot(id, 1)
                assertEquals(SessionOwner.Published(life, 1, "a", 1, 1), publishedEvents.next())

                val before = owner.stats()
                val invalid = listOf(
                    "example.com\r\nX-Injected: yes",
                    "example.com:",
                    "example.com:65536",
                    "example.com:-1",
                    "example.com/path",
                    "user:pass@example.com",
                    "example.com?query=1",
                    "example.com#fragment",
                )
                for (header in invalid) {
                    assertThrows("invalid Host override must be rejected: $header", IllegalArgumentException::class.java) {
                        owner.open(life, 1, server.host, header, "probe=replacement", "a")
                    }
                    assertEquals(before, owner.stats())
                }
                assertEquals(1, server.requestCount)
                peer.event(id, 2)
                assertEquals(SessionOwner.Published(life, 1, "a", 2, 1), publishedEvents.next())
            }
        }
    }

    @Test fun ipv6LoopbackHostOverrideRemainsValid() {
        server().use { server ->
            val peer = SessionPeer(server)
            sessionOwner().use { owner ->
                val life = owner.attach().lifetime
                owner.open(life, 1, server.host, "[::1]:8080", "probe=ipv6", "a")
                peer.ready()
                val request = server.request()
                assertEquals("[::1]:8080", request.getHeader("Host"))
                assertEquals("probe=ipv6", request.getHeader("Cookie"))
                peer.snapshot(peer.follow("a"), 1)
                assertEquals(SessionOwner.Published(life, 1, "a", 1, 1), publishedEvents.next())
            }
        }
    }

    @Test fun hostHeaderIsOnlyAcceptedForLoopbackAuthorities() {
        server().use { server ->
            sessionOwner(loopbackOnly = false).use { owner ->
                val life = owner.attach().lifetime
                for (header in listOf("", " ", "a b", "a/b", "user@a", "a\nb", "é")) {
                    assertThrows(IllegalArgumentException::class.java) {
                        owner.open(life, 1, server.host, header, null, "a")
                    }
                }
                assertThrows(IllegalArgumentException::class.java) {
                    owner.open(life, 1, "https://example.com", "127.0.0.1:1", null, "a")
                }
                assertEquals(0, owner.stats()["generation"])
                assertEquals(emptyList<String>(), owner.stats()["sessions"])
                SessionPeer(server)
                owner.open(life, 1, server.host, "[::1]:8080", null, "a", quiet = true)
                assertEquals(true, owner.quiet("a"))
                assertNull(owner.quiet("b"))
            }
        }
    }

    @Test fun quietCloseAndOpenReopensTheFollowWithAssistantStreamDisabled() {
        server().use { server ->
            val peer = SessionPeer(server)
            sessionOwner().use { owner ->
                val life = owner.attach().lifetime
                val a = owner.open(life, 1, server.host, null, null, "a", quiet = false)
                owner.open(life, 1, server.host, null, null, "b", quiet = false)
                peer.ready()
                val first = peer.followFrame("a")
                assertTrue(first.getJSONObject("payload").getJSONObject("args")
                    .getJSONObject("request").getBoolean("assistantStream"))
                peer.follow("b")

                assertTrue(owner.close(life, "a", a.registration))
                peer.cancel(first.getString("streamId"))
                owner.open(life, 1, server.host, null, null, "a", quiet = true)
                val quiet = peer.followFrame("a")
                assertFalse(quiet.getJSONObject("payload").getJSONObject("args")
                    .getJSONObject("request").getBoolean("assistantStream"))
                assertEquals(true, owner.quiet("a"))
                assertEquals(false, owner.quiet("b"))
            }
        }
    }

    @Test fun registrationKeepsAnOlderHolderFromClosingTheNewerOne() {
        val peers = Peers()
        server(peers).use { server ->
            val peer = SessionPeer(server)
            sessionOwner().use { owner ->
                val life = owner.attach().lifetime
                val older = owner.open(life, 1, server.host, null, null, "a")
                peer.ready()
                val id = peer.follow("a")
                peer.snapshot(id, 1)
                assertEquals(1, publishedEvents.next().registration)
                // A rebuilt controller opens again before the old one's dispose runs.
                val newer = owner.open(life, 1, server.host, null, null, "a")
                assertEquals(older.generation, newer.generation)
                assertTrue(newer.registration > older.registration)
                assertFalse(owner.close(life, "a", older.registration))
                assertFalse(owner.close(life, "unknown", newer.registration))
                assertEquals(listOf("a"), owner.stats()["sessions"])
                assertEquals(1, owner.stats()["subscriptions"])
                peer.event(id, 2)
                assertEquals(SessionOwner.Published(life, 1, "a", 2, newer.registration), publishedEvents.next())
                assertEquals(1, peers.follows.size)

                assertTrue(owner.close(life, "a", newer.registration))
                peer.cancel(id)
                assertFalse(owner.close(life, "a", newer.registration))
                assertEquals(emptyList<String>(), owner.stats()["sessions"])
            }
        }
    }

    @Test fun attemptScopedAbandonReplacesHolderAndLeavesNeighbourLive() {
        val peers = Peers()
        server(peers).use { server ->
            val peer = SessionPeer(server)
            sessionOwner().use { owner ->
                val life = owner.attach().lifetime
                val first = owner.open(life, 1, server.host, null, null, "a", attempt = 1)
                val neighbour = owner.open(life, 1, server.host, null, null, "b", attempt = 9)
                peer.ready()
                val streamA = peer.follow("a")
                val streamB = peer.follow("b")
                peer.snapshot(streamA, 1)
                peer.snapshot(streamB, 1)
                assertEquals(first.registration, publishedEvents.next().registration)
                assertEquals(neighbour.registration, publishedEvents.next().registration)

                val replacement = owner.open(life, 1, server.host, null, null, "a", attempt = 2)
                assertEquals(first.generation, replacement.generation)
                assertTrue(replacement.registration > first.registration)
                assertFalse(owner.abandon(life, "a", 1))
                assertFalse(owner.abandon(life, "a", 99))
                assertFalse(owner.abandon(life, "missing", 2))
                assertEquals(listOf("a", "b"), owner.stats()["sessions"])
                assertEquals(2, owner.stats()["subscriptions"])

                assertTrue(owner.abandon(life, "a", 2))
                peer.cancel(streamA)
                assertFalse(owner.abandon(life, "a", 2))
                assertEquals(listOf("b"), owner.stats()["sessions"])
                assertEquals(1, owner.stats()["subscriptions"])
                peer.event(streamB, 2)
                assertEquals(
                    SessionOwner.Published(life, 1, "b", 2, neighbour.registration),
                    publishedEvents.next(),
                )
            }
        }
    }

    @Test fun attemptlessOpenCannotBeCancelledByEarlierAttempt() {
        server().use { server ->
            val peer = SessionPeer(server)
            sessionOwner().use { owner ->
                val life = owner.attach().lifetime
                val first = owner.open(life, 1, server.host, null, null, "a", attempt = 1)
                peer.ready()
                val stream = peer.follow("a")
                peer.snapshot(stream, 1)
                assertEquals(first.registration, publishedEvents.next().registration)

                val replacement = owner.open(life, 1, server.host, null, null, "a")
                assertTrue(replacement.registration > first.registration)
                assertFalse(owner.abandon(life, "a", 1))
                assertEquals(listOf("a"), owner.stats()["sessions"])
                assertEquals(1, owner.stats()["subscriptions"])
                assertTrue(owner.close(life, "a", replacement.registration))
                peer.cancel(stream)
            }
        }
    }

    @Test fun abandonRejectsNonPositiveAttemptsAndStaleLifetimes() {
        server().use { server ->
            val firstPeer = SessionPeer(server)
            val secondPeer = SessionPeer(server)
            sessionOwner().use { owner ->
                val life = owner.attach().lifetime
                for (attempt in listOf(0, -1)) {
                    assertThrows(IllegalArgumentException::class.java) {
                        owner.open(life, 1, server.host, null, null, "a", attempt = attempt)
                    }
                    assertThrows(IllegalArgumentException::class.java) {
                        owner.abandon(life, "a", attempt)
                    }
                }
                assertThrows(IllegalArgumentException::class.java) { owner.abandon(life, " ", 1) }
                assertTrue(owner.stats()["sessions"].isEmpty())

                owner.open(life, 1, server.host, null, null, "a", attempt = 1)
                firstPeer.ready()
                firstPeer.follow("a")
                val nextLife = owner.attach().lifetime
                assertThrows(SessionOwner.StaleLifetimeException::class.java) {
                    owner.abandon(life, "a", 1)
                }
                assertFalse(owner.abandon(nextLife, "a", 1))
                assertEquals(emptyList<String>(), owner.stats(nextLife)["sessions"])

                owner.open(nextLife, 1, server.host, null, null, "a", attempt = 2)
                secondPeer.ready()
                secondPeer.follow("a")
                owner.detach(nextLife)
                assertThrows(SessionOwner.StaleLifetimeException::class.java) {
                    owner.abandon(nextLife, "a", 2)
                }
            }
        }
    }

    @Test fun reopenAfterTerminalRemovalDoesNotReuseTheDeadWatch() {
        val peers = Peers()
        server(peers).use { server ->
            val first = SessionPeer(server)
            val replacement = SessionPeer(server)
            sessionOwner().use { owner ->
                val life = owner.attach().lifetime
                val old = owner.open(life, 1, server.host, null, null, "a")
                first.ready()
                val stream = first.follow("a")
                first.snapshot(stream, 1)
                assertEquals(old.registration, publishedEvents.next().registration)

                val reopened = synchronized(owner) {
                    // The idle socket closes after terminal removal. Keep the owner
                    // monitor until open has run, so stopped cannot win this race.
                    first.refuse(stream)
                    peers.closing.next()
                    owner.open(life, 1, server.host, null, null, "a")
                }
                assertNotEquals(old.registration, reopened.registration)
                replacement.ready()
                replacement.snapshot(replacement.follow("a"), 2)
                assertEquals(SessionOwner.Published(life, 1, "a", 2, reopened.registration), publishedEvents.next())
                assertTrue(stoppedEvents.isEmpty())
                assertEquals(1, owner.stats()["subscriptions"])
                assertFalse(owner.close(life, "a", old.registration))
                assertTrue(owner.close(life, "a", reopened.registration))
            }
        }
    }

    @Test fun oldForegroundRefusalDoesNotStrandAResumedWatch() {
        val peers = Peers()
        server(peers).use { server ->
            val first = SessionPeer(server)
            val resumed = SessionPeer(server)
            sessionOwner().use { owner ->
                val life = owner.attach().lifetime
                val opened = owner.open(life, 1, server.host, null, null, "a")
                first.ready()
                val stream = first.follow("a")
                first.snapshot(stream, 1)
                publishedEvents.next()
                synchronized(owner) {
                    first.refuse(stream)
                    peers.closing.next()
                    owner.background(life)
                    owner.foreground(life)
                }
                resumed.ready()
                // A foreground restore keeps cursor 1. Supply its snapshot and
                // then a live row, so no history request is needed.
                val restored = resumed.follow("a")
                resumed.snapshot(restored, 1)
                assertEquals(SessionOwner.Published(life, 1, "a", 1, opened.registration), publishedEvents.next())
                resumed.event(restored, 2)
                assertEquals(SessionOwner.Published(life, 1, "a", 2, opened.registration), publishedEvents.next())
                assertEquals(0, owner.stats()["pages"])
                assertTrue(stoppedEvents.isEmpty())
                assertEquals(1, owner.stats()["subscriptions"])
            }
        }
    }

    @Test fun stoppedCarriesTheCurrentRegistrationAndRemoteCode() {
        server().use { server ->
            val peer = SessionPeer(server)
            sessionOwner().use { owner ->
                val life = owner.attach().lifetime
                owner.open(life, 1, server.host, null, null, "a")
                val reopened = owner.open(life, 1, server.host, null, null, "a").registration
                peer.ready()
                val id = peer.follow("a")
                peer.snapshot(id, 1)
                publishedEvents.next()
                peer.refuse(id)
                assertEquals(
                    SessionOwner.Stopped(life, 1, "a", reopened, SessionWatch.Reason.REFUSED, "session/not-found"),
                    stoppedEvents.next(),
                )
                assertFalse(owner.close(life, "a", reopened))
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
                assertThrows(SessionOwner.StaleLifetimeException::class.java) {
                    owner.rows("a") { callbacks++ }
                }
                assertEquals(1, callbacks)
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

    private fun awaitSync(owner: Legacy, session: String, sinceSeq: Int): Map<String, Any?>? {
        var result: Map<String, Any?>? = null
        var callbacks = 0
        val completed = CountDownLatch(1)
        owner.sync(session, sinceSeq) { callbacks++; result = it; completed.countDown() }
        assertTrue(completed.await(5, TimeUnit.SECONDS))
        assertEquals(1, callbacks)
        return result
    }

    @Suppress("UNCHECKED_CAST")
    private fun Map<String, Any?>.syncEvents(): List<Map<String, Any?>> = get("events") as List<Map<String, Any?>>

    @Suppress("UNCHECKED_CAST")
    private fun Map<String, Any?>.syncDraft(): Map<String, Any?> = get("draft") as Map<String, Any?>

    @Test
    fun syncReturnsBaselineThenContiguousEventsForOnlyTheRequestedSession() {
        server().use { server ->
            val peer = SessionPeer(server)
            owner().use { owner ->
                owner.open(server.host, null, "a")
                owner.open(server.host, null, "b")
                val (a, b) = peer.baseline()
                val baseline = checkNotNull(awaitSync(owner, "a", -1))
                assertEquals(1, baseline["generation"])
                assertEquals(1, baseline["registration"])
                assertEquals(true, baseline["baseline"])
                assertEquals(1, baseline["cursor"])
                assertTrue(baseline.syncEvents().isEmpty())
                assertEquals(1, (baseline["snapshot"] as Map<*, *>)["cursor"])

                peer.item(a, userEvent("a", "only a", 2))
                assertEquals(Triple(1, "a", 2), published.next())
                val incremental = checkNotNull(awaitSync(owner, "a", 1))
                assertEquals(false, incremental["baseline"])
                assertEquals(2, incremental["cursor"])
                assertNull(incremental["snapshot"])
                assertEquals(2, incremental.syncEvents().single()["seq"])
                assertEquals("u2", (incremental.syncEvents().single()["data"] as Map<*, *>)["id"])

                val empty = checkNotNull(awaitSync(owner, "a", 2))
                assertEquals(false, empty["baseline"])
                assertEquals(2, empty["cursor"])
                assertTrue(empty.syncEvents().isEmpty())
                peer.item(b, userEvent("b", "only b", 2))
                assertEquals(Triple(1, "b", 2), published.next())
                assertTrue(checkNotNull(awaitSync(owner, "a", 2)).syncEvents().isEmpty())
            }
        }
    }

    @Test
    fun syncCopiesDurableEventsAndTheDraftTailInOneTransportTask() {
        server().use { server ->
            val peer = SessionPeer(server)
            owner().use { owner ->
                owner.open(server.host, null, "a")
                peer.ready()
                val id = peer.follow("a")
                peer.snapshot(id, 1)
                assertEquals(Triple(1, "a", 1), published.next())
                checkNotNull(awaitSync(owner, "a", 1))
                peer.item(id, JSONObject().put("type", "assistant-stream").put("frame", JSONObject()
                    .put("type", "start").put("attemptId", "draft").put("revision", 1)
                    .put("turn", 2).put("step", 1).put("startedAfterSeq", 1)))
                peer.item(id, JSONObject().put("type", "assistant-stream").put("frame", JSONObject()
                    .put("type", "chunk").put("attemptId", "draft").put("revision", 2).put("index", 0)
                    .put("chunk", JSONObject().put("type", "text-delta").put("index", 0).put("text", "live"))))
                peer.item(id, userEvent("a", "durable", 2))
                repeat(3) { assertEquals(true, published.next().third >= 1) }
                val result = checkNotNull(awaitSync(owner, "a", 1))
                assertEquals(false, result["baseline"])
                assertEquals(1, result.syncEvents().size)
                val draft = result.syncDraft()
                assertEquals(2, draft["durableCursor"])
                assertEquals(false, draft["truncated"])
                val items = draft["items"] as List<Map<String, Any?>>
                assertEquals("live", items.single()["text"])
            }
        }
    }

    @Test
    fun syncRegistrationFencesEntryAndQueuedDeliveryExactlyOnce() {
        server().use { server ->
            val peer = SessionPeer(server)
            val queue = LinkedBlockingQueue<() -> Unit>()
            sessionOwner(queue).use { owner ->
                val life = owner.attach().lifetime
                val older = owner.open(life, 1, server.host, null, null, "a")
                peer.ready()
                val id = peer.follow("a")
                peer.snapshot(id, 1)
                queue.next().invoke()
                publishedEvents.next()
                val newer = owner.open(life, 1, server.host, null, null, "a")
                var staleCallbacks = 0
                owner.sync(life, "a", older.registration, 1) { assertNull(it); staleCallbacks++ }
                // Rejected at entry, delivery is queued just like rows.
                queue.next().invoke()
                assertEquals(1, staleCallbacks)

                peer.item(id, userEvent("a", "next", 2))
                queue.next().invoke()
                publishedEvents.next()
                var result: Map<String, Any?>? = null
                var callbacks = 0
                owner.sync(life, "a", newer.registration, 1) { callbacks++; result = it }
                val pending = queue.next()
                val current = owner.open(life, 1, server.host, null, null, "a")
                pending()
                assertEquals(1, callbacks)
                assertNull(result)

                var baseline: Map<String, Any?>? = null
                owner.sync(life, "a", current.registration, 1) { callbacks++; baseline = it }
                queue.next().invoke()
                assertEquals(2, callbacks)
                assertEquals(true, baseline!!["baseline"])
                assertEquals(2, baseline!!["cursor"])
            }
        }
    }

    @Test
    fun syncPendingAtAttachCompletesNullOnceAndOldLifetimeCallsThrow() {
        server().use { server ->
            val peer = SessionPeer(server)
            val queue = LinkedBlockingQueue<() -> Unit>()
            sessionOwner(queue).use { owner ->
                val old = owner.attach()
                owner.open(old.lifetime, 1, server.host, null, null, "a")
                peer.ready()
                val id = peer.follow("a")
                peer.snapshot(id, 1)
                queue.next().invoke()
                publishedEvents.next()
                var callbacks = 0
                owner.sync(old.lifetime, "a", 1, 1) { assertNull(it); callbacks++ }
                val pending = queue.next()
                val current = owner.attach()
                pending()
                assertEquals(1, callbacks)
                assertThrows(SessionOwner.StaleLifetimeException::class.java) {
                    owner.sync(old.lifetime, "a", 1, 1) { callbacks++ }
                }
                assertEquals(1, callbacks)
                assertEquals(emptyList<String>(), owner.stats(current.lifetime)["sessions"])
            }
        }
    }

    @Test
    fun syncRejectsBackgroundAndMissingRegistrationsWithoutHanging() {
        server().use { server ->
            owner().use { owner ->
                owner.background()
                owner.open(server.host, null, "a")
                var callbacks = 0
                owner.sync("a", -1) { assertNull(it); callbacks++ }
                assertEquals(1, callbacks)
                owner.real.sync(owner.lifetime, "missing", 1, -1) { assertNull(it); callbacks++ }
                assertEquals(2, callbacks)
                assertThrows(IllegalArgumentException::class.java) {
                    owner.real.sync(owner.lifetime, "a", 1, -2) { callbacks++ }
                }
                assertEquals(2, callbacks)
            }
        }
    }

    @Test
    fun syncRejectsAuthPausedSessionsAtEntry() {
        server().use { server ->
            server.enqueue(MockResponse().setResponseCode(401))
            owner().use { owner ->
                owner.open(server.host, "probe=old", "a")
                assertEquals(1, auth.next())
                var callbacks = 0
                owner.sync("a", -1) { assertNull(it); callbacks++ }
                assertEquals(1, callbacks)
            }
        }
    }
}

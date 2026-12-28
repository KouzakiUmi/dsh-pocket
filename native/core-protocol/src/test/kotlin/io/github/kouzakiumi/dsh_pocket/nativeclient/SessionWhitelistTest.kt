package io.github.kouzakiumi.dsh_pocket.nativeclient

import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.QueueDispatcher
import okhttp3.mockwebserver.RecordedRequest
import okio.ByteString
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * S1c frame and HTTP path allowlist test suite.
 *
 * Allowed contract (native-session-production-switch.md §3.3, §8 S1):
 * - WebSocket frames: `open` (`$events` with empty args, or `session/follow` without `activate`), `cancel`
 * - HTTP paths: `GET <mount>/api/remote.mux`, `POST <mount>/api/session/events` (RPC method `session/events`, no `activate`)
 *
 * Current status note: no runtime whitelist validator API exists on SessionWire/SessionTransport yet;
 * enforcement is currently structural (hardcoded constants only). These tests cover:
 * 1) End-to-end frame/path recording via MockWebServer + QueueDispatcher + SessionPeer.
 * 2) Direct SessionWire encoder checks.
 * 3) Local allowlist contract checks for allowed, forbidden, and boundary inputs.
 */
class SessionWhitelistTest {
    private object WireAllowlist {
        val ALLOWED_WS_OPEN_ENDPOINTS = setOf("\$events", "session/follow")
        val ALLOWED_OPEN_KEYS = setOf("type", "streamId", "endpoint", "payload")
        val ALLOWED_CANCEL_KEYS = setOf("type", "streamId")
        val ALLOWED_FOLLOW_REQUEST_KEYS = setOf("address", "assistantStream", "maxMessages", "turnWindow")
        val ALLOWED_PAGE_TOP_KEYS = setOf("type", "rpcId", "method", "payload")
        val UNWINDOWED_PAGE_KEYS = setOf("address", "throughSeq", "beforeSeq", "maxMessages")
        val ALLOWED_PAGE_REQUEST_KEYS = UNWINDOWED_PAGE_KEYS + "turnWindow"

        const val WS_PATH = "/api/remote.mux"
        const val PAGE_PATH = "/api/session/events"
        const val PAGE_METHOD = "session/events"

        private fun JSONObject.keySet(): Set<String> {
            val out = mutableSetOf<String>()
            val it = keys()
            while (it.hasNext()) {
                out.add(it.next())
            }
            return out
        }

        private fun nonBlankString(obj: JSONObject, key: String): String? {
            val value = obj.opt(key) as? String ?: return null
            return value.takeIf { it.isNotBlank() }
        }

        fun validateWsFrame(frame: JSONObject): String? {
            val type = nonBlankString(frame, "type") ?: return "missing or blank frame type"
            return when (type) {
                "open" -> validateOpenFrame(frame)
                "cancel" -> validateCancelFrame(frame)
                else -> "disallowed WS frame type: $type"
            }
        }

        private fun validateOpenFrame(frame: JSONObject): String? {
            val extraKeys = frame.keySet() - ALLOWED_OPEN_KEYS
            if (extraKeys.isNotEmpty()) return "unexpected keys in open frame: $extraKeys"
            if (nonBlankString(frame, "streamId") == null) return "missing or blank streamId"
            val endpoint = nonBlankString(frame, "endpoint") ?: return "missing or blank endpoint"
            if (endpoint !in ALLOWED_WS_OPEN_ENDPOINTS) return "disallowed WS endpoint: $endpoint"
            val payload = frame.opt("payload") as? JSONObject ?: return "missing payload object"
            val args = payload.opt("args") as? JSONObject ?: return "missing payload.args object"
            return when (endpoint) {
                "\$events" -> {
                    if (args.length() != 0) "\$events args must be empty" else null
                }
                "session/follow" -> {
                    if (args.keySet() != setOf("request")) return "unexpected session/follow args keys: ${args.keySet()}"
                    val request = args.opt("request") as? JSONObject ?: return "missing request object"
                    if (request.has("activate")) return "activate is forbidden on native session/follow"
                    val unexpected = request.keySet() - ALLOWED_FOLLOW_REQUEST_KEYS
                    if (unexpected.isNotEmpty()) "unexpected session/follow request keys: $unexpected" else null
                }
                else -> "disallowed WS endpoint: $endpoint"
            }
        }

        private fun validateCancelFrame(frame: JSONObject): String? {
            val keys = frame.keySet()
            if (keys != ALLOWED_CANCEL_KEYS) return "cancel frame keys must be $ALLOWED_CANCEL_KEYS, got $keys"
            if (nonBlankString(frame, "streamId") == null) return "missing or blank streamId"
            return null
        }

        fun validateHttpRequest(
            method: String,
            path: String,
            body: String?,
            mountPrefix: String = "",
        ): String? {
            if (path.isBlank()) return "empty or blank HTTP path"
            if (path.contains("..") || path.contains('?') || path.contains('#') || path.contains("//")) {
                return "unsafe HTTP path: $path"
            }
            val expectedWsPath = "$mountPrefix$WS_PATH"
            val expectedPagePath = "$mountPrefix$PAGE_PATH"
            return when (path) {
                expectedWsPath -> {
                    if (method != "GET") return "WS upgrade must use GET, got $method"
                    if (!body.isNullOrEmpty()) return "WS upgrade must have empty body"
                    null
                }
                expectedPagePath, "$mountPrefix/api/session/page" -> {
                    if (method != "POST") return "session/events must use POST, got $method"
                    if (body.isNullOrBlank()) return "session/events body must not be empty"
                    validatePageBody(body, if (path == expectedPagePath) PAGE_METHOD else "session/page")
                }
                else -> "disallowed HTTP path: $path"
            }
        }

        private fun validatePageBody(body: String, expected: String): String? {
            val obj = try {
                JSONObject(body)
            } catch (e: JSONException) {
                return "invalid JSON body: ${e.message}"
            }
            val extra = obj.keySet() - ALLOWED_PAGE_TOP_KEYS
            if (extra.isNotEmpty()) return "unexpected page envelope keys: $extra"
            if (nonBlankString(obj, "type") != "client-request") return "page type must be client-request"
            if (nonBlankString(obj, "rpcId") == null) return "missing or blank rpcId"
            val rpcMethod = nonBlankString(obj, "method") ?: return "missing or blank RPC method"
            if (rpcMethod != expected) return "disallowed HTTP RPC method: $rpcMethod"
            val payload = obj.opt("payload") as? JSONObject ?: return "missing payload object"
            val args = payload.opt("args") as? JSONObject ?: return "missing payload.args object"
            if (args.keySet() != setOf("request")) return "unexpected page args keys: ${args.keySet()}"
            val request = args.opt("request") as? JSONObject ?: return "missing request object"
            if (request.has("activate")) return "activate is forbidden on native session/events"
            if (request.has("turnWindow")) {
                val window = request.optJSONObject("turnWindow") ?: return "invalid page turn window"
                val minimum = when (request.keySet()) {
                    ALLOWED_PAGE_REQUEST_KEYS -> 50
                    setOf("address", "throughSeq", "turnWindow") -> 4
                    else -> return "unexpected windowed page keys"
                }
                if (window.keySet() != setOf("minMessages", "minTurns") ||
                    window.opt("minMessages") != minimum || window.opt("minTurns") != 2) {
                    return "unexpected page turn window"
                }
            } else if (request.keySet() != UNWINDOWED_PAGE_KEYS) {
                return "unexpected unwindowed page keys"
            }
            return null
        }
    }

    private class RecordingPeers : QueueDispatcher() {
        val frames = ConcurrentLinkedQueue<JSONObject>()
        val binaryFrames = AtomicInteger()

        override fun enqueueResponse(response: MockResponse) {
            val peer = response.webSocketListener
            if (peer != null) {
                response.withWebSocketUpgrade(object : WebSocketListener() {
                    override fun onMessage(webSocket: WebSocket, text: String) {
                        frames.add(JSONObject(text))
                        peer.onMessage(webSocket, text)
                    }

                    override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                        binaryFrames.incrementAndGet()
                        peer.onMessage(webSocket, bytes)
                    }

                    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                        webSocket.close(1000, null)
                    }
                })
            }
            super.enqueueResponse(response)
        }
    }

    private fun address(sessionId: String = "s1"): JSONObject = JSONObject()
        .put("kind", "session")
        .put("sessionId", sessionId)

    private fun recordEvent(seq: Int): JSONObject = JSONObject()
        .put("type", "event")
        .put(
            "event",
            JSONObject()
                .put("seq", seq)
                .put("type", "session/title")
                .put("data", JSONObject().put("title", "title-$seq")),
        )

    private fun assertAllFramesAllowed(peers: RecordingPeers) {
        assertEquals("unexpected binary frames sent", 0, peers.binaryFrames.get())
        assertTrue("expected at least one WS frame", peers.frames.isNotEmpty())
        for (frame in peers.frames) {
            assertNull("frame rejected: $frame", WireAllowlist.validateWsFrame(frame))
        }
    }

    private fun drainAndAssertAllRequestsAllowed(
        server: MockWebServer,
        mountPrefix: String = "",
    ): List<Pair<String, String>> {
        val count = server.requestCount
        assertTrue("expected at least one HTTP request", count > 0)
        val seen = mutableListOf<Pair<String, String>>()
        repeat(count) {
            val req = checkNotNull(server.takeRequest(5, TimeUnit.SECONDS))
            val method = req.method.orEmpty()
            val path = req.path.orEmpty()
            val body = req.body.readUtf8()
            val error = WireAllowlist.validateHttpRequest(method, path, body, mountPrefix)
            assertNull("HTTP request rejected ($method $path): $error", error)
            seen.add(method to path)
        }
        return seen
    }

    @Test
    fun allowlistAcceptsEverySessionWireEnvelope() {
        val events = SessionWire.events("ev-1")
        val follow = SessionWire.follow("sub-1", address())
        val quietFollow = SessionWire.follow("sub-2", address(), assistantStream = false)
        val cancel = SessionWire.cancel("sub-1")
        val page = SessionWire.page(
            "rpc-1",
            address(),
            SessionFollow.HistoryRequest(from = 1, before = 10L, through = 12),
        )

        val lookup = SessionWire.older("rpc-3", address(), before = 1, through = 1, mode = HistoryMode.FORK)
        assertNull(WireAllowlist.validateHttpRequest("POST", "/api/session/events", lookup.toString()))
        assertNotNull(WireAllowlist.validateHttpRequest("POST", "/api/session/page", lookup.toString()))
        val legacy = JSONObject(lookup.toString()).put("method", "session/page")
        assertNull(WireAllowlist.validateHttpRequest("POST", "/api/session/page", legacy.toString()))
        assertNotNull(WireAllowlist.validateHttpRequest("POST", "/api/session/events", legacy.toString()))
        val request = lookup.getJSONObject("payload").getJSONObject("args").getJSONObject("request")
        assertEquals(0, request.getInt("throughSeq"))
        request.put("beforeSeq", 1)
        assertNotNull(WireAllowlist.validateHttpRequest("POST", "/api/session/events", lookup.toString()))
        request.put("maxMessages", 500)
        assertNotNull(WireAllowlist.validateHttpRequest("POST", "/api/session/events", lookup.toString()))

        val receipts = SessionWire.older("rpc-4", address(), before = 13, through = 12, mode = HistoryMode.RECEIPTS)
        assertNull(WireAllowlist.validateHttpRequest("POST", "/api/session/events", receipts.toString()))
        val scan = receipts.getJSONObject("payload").getJSONObject("args").getJSONObject("request")
        assertEquals(13, scan.getInt("beforeSeq"))
        assertEquals(12, scan.getInt("throughSeq"))
        assertEquals(500, scan.getInt("maxMessages"))
        assertTrue(!scan.has("turnWindow"))
        for (key in WireAllowlist.UNWINDOWED_PAGE_KEYS) {
            val removed = scan.remove(key)
            assertNotNull("missing $key", WireAllowlist.validateHttpRequest("POST", "/api/session/events", receipts.toString()))
            scan.put(key, removed)
        }

        val older = SessionWire.older("rpc-2", address(), before = 10, through = 12)
        assertNull(WireAllowlist.validateHttpRequest("POST", "/api/session/events", older.toString()))
        older.getJSONObject("payload").getJSONObject("args").getJSONObject("request")
            .getJSONObject("turnWindow").put("activate", true)
        assertNotNull(WireAllowlist.validateHttpRequest("POST", "/api/session/events", older.toString()))
        assertNull(WireAllowlist.validateWsFrame(events))
        assertNull(WireAllowlist.validateWsFrame(follow))
        assertNull(WireAllowlist.validateWsFrame(quietFollow))
        assertNull(WireAllowlist.validateWsFrame(cancel))
        assertNull(WireAllowlist.validateHttpRequest("POST", "/api/session/events", page.toString()))
    }

    @Test
    fun allowlistAcceptsMountedWsAndPagePaths() {
        val page = SessionWire.page(
            "rpc-1",
            address(),
            SessionFollow.HistoryRequest(from = 0, before = 5L, through = 5),
        )
        assertNull(WireAllowlist.validateHttpRequest("GET", "/engine/api/remote.mux", "", mountPrefix = "/engine"))
        assertNull(WireAllowlist.validateHttpRequest("POST", "/engine/api/session/events", page.toString(), mountPrefix = "/engine"))
    }

    @Test
    fun allowlistRejectsWriteAndInteractiveWsEndpoints() {
        val forbidden = listOf(
            "\$events/result",
            "session/prompt",
            "session/send",
            "session/stop",
            "session/cancel",
            "session/respond",
            "session/approve",
            "session/answer",
            "session/activate",
            "workspace/follow",
            "job/follow",
        )
        for (endpoint in forbidden) {
            val frame = JSONObject()
                .put("type", "open")
                .put("streamId", "s-bad")
                .put("endpoint", endpoint)
                .put("payload", JSONObject().put("args", JSONObject()))
            assertNotNull("expected rejection for $endpoint", WireAllowlist.validateWsFrame(frame))
        }
    }

    @Test
    fun allowlistRejectsWriteAndInteractiveHttpPathsAndMethods() {
        val validPageBody = SessionWire.page(
            "rpc-1",
            address(),
            SessionFollow.HistoryRequest(from = 0, before = 2L, through = 2),
        ).toString()
        val forbiddenPaths = listOf(
            "/api/session/prompt",
            "/api/session/send",
            "/api/session/stop",
            "/api/session/respond",
            "/api/session/approve",
            "/api/session/answer",
            "/api/session/activate",
            "/api/session/create",
            "/api/events/result",
        )
        for (path in forbiddenPaths) {
            assertNotNull(
                "expected rejection for POST $path",
                WireAllowlist.validateHttpRequest("POST", path, validPageBody),
            )
        }
        assertNotNull(WireAllowlist.validateHttpRequest("POST", "/api/remote.mux", validPageBody))
        assertNotNull(WireAllowlist.validateHttpRequest("GET", "/api/session/events", ""))
        assertNotNull(WireAllowlist.validateHttpRequest("DELETE", "/api/session/events", ""))

        val wrongMethodBody = JSONObject(validPageBody).put("method", "session/prompt").toString()
        assertNotNull(WireAllowlist.validateHttpRequest("POST", "/api/session/events", wrongMethodBody))
    }

    @Test
    fun allowlistRejectsEmptyBlankUnknownAndMalformedFrames() {
        val cases = listOf(
            JSONObject(),
            JSONObject().put("type", "").put("streamId", "1"),
            JSONObject().put("type", "   ").put("streamId", "1"),
            JSONObject().put("type", "ping").put("streamId", "1"),
            JSONObject().put("type", "client-request").put("rpcId", "r1").put("method", "session/events"),
            JSONObject().put("type", "open").put("streamId", " ").put("endpoint", "\$events")
                .put("payload", JSONObject().put("args", JSONObject())),
            JSONObject().put("type", "open").put("streamId", "1").put("endpoint", "")
                .put("payload", JSONObject().put("args", JSONObject())),
            JSONObject().put("type", "open").put("streamId", "1").put("endpoint", "\$events")
                .put("payload", JSONObject().put("args", JSONObject().put("extra", true))),
            SessionWire.follow("s1", address()).put("activate", true),
            JSONObject(SessionWire.follow("s1", address()).toString()).apply {
                getJSONObject("payload").getJSONObject("args").getJSONObject("request").put("activate", true)
            },
            JSONObject(SessionWire.follow("s1", address()).toString()).apply {
                getJSONObject("payload").getJSONObject("args").getJSONObject("request").put("prompt", "hi")
            },
            SessionWire.cancel("s1").put("reason", "extra"),
            JSONObject().put("type", "cancel").put("streamId", ""),
        )
        for (frame in cases) {
            assertNotNull("expected rejection for malformed frame: $frame", WireAllowlist.validateWsFrame(frame))
        }
    }

    @Test
    fun allowlistRejectsEmptyTraversalQueryAndUnexpectedHttpPaths() {
        val validPageBody = SessionWire.page(
            "rpc-1",
            address(),
            SessionFollow.HistoryRequest(from = 0, before = 2L, through = 2),
        ).toString()
        val badPaths = listOf(
            "",
            "   ",
            "/",
            "/api/remote.mux/",
            "/api/session/events/",
            "/api/session/events/../prompt",
            "/api/session/events?x=1",
            "/api/session/events#frag",
            "/api//session/events",
            "/api/unknown",
        )
        for (path in badPaths) {
            assertNotNull(
                "expected rejection for path '$path'",
                WireAllowlist.validateHttpRequest("POST", path, validPageBody),
            )
        }
        assertNotNull(WireAllowlist.validateHttpRequest("POST", "/api/session/events", ""))
        assertNotNull(WireAllowlist.validateHttpRequest("POST", "/api/session/events", "not-json"))
        val emptyMethod = JSONObject(validPageBody).put("method", "").toString()
        assertNotNull(WireAllowlist.validateHttpRequest("POST", "/api/session/events", emptyMethod))
        val missingRpcId = JSONObject(validPageBody).apply { remove("rpcId") }.toString()
        assertNotNull(WireAllowlist.validateHttpRequest("POST", "/api/session/events", missingRpcId))
        val withActivate = JSONObject(validPageBody).apply {
            getJSONObject("payload").getJSONObject("args").getJSONObject("request").put("activate", true)
        }.toString()
        assertNotNull(WireAllowlist.validateHttpRequest("POST", "/api/session/events", withActivate))
    }

    @Test
    fun fullLifecycleEmitsOnlyAllowlistedFramesAndHttpPaths() {
        val peers = RecordingPeers()
        MockWebServer().use { server ->
            server.dispatcher = peers
            val initial = SessionPeer(server)
            val reconnect = SessionPeer(server)
            val updates = LinkedBlockingQueue<Int>()
            val watch = SessionWatch("main")

            SessionTransport(server.url("/").toString(), "dsh-auth-test=temp", retryDelayMs = 10) {
                updates.add(it.transcript.cursor)
            }.use { transport ->
                transport.subscribe(watch)
                initial.ready()
                initial.snapshot(initial.follow("main"), 4)
                assertEquals(4, updates.poll(5, TimeUnit.SECONDS))

                initial.restart()
                reconnect.ready()
                val stream = reconnect.follow("main")
                reconnect.item(
                    stream,
                    JSONObject()
                        .put("type", "snapshot")
                        .put("cursor", 7)
                        .put("records", JSONArray().put(recordEvent(7))),
                )

                val pageRequest = checkNotNull(waitForPageRequest(server))
                val pageBody = JSONObject(pageRequest.body.readUtf8())
                assertNull(WireAllowlist.validateHttpRequest("POST", pageRequest.path.orEmpty(), pageBody.toString()))

                val reply = JSONObject()
                    .put("type", "server-response")
                    .put("rpcId", pageBody.getString("rpcId"))
                    .put(
                        "result",
                        JSONObject()
                            .put("ok", true)
                            .put(
                                "value",
                                JSONObject()
                                    .put("records", JSONArray().put(recordEvent(5)).put(recordEvent(6)))
                                    .put("hasMore", false),
                            ),
                    )
                server.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody(reply.toString()))
                assertEquals(7, updates.poll(5, TimeUnit.SECONDS))

                transport.cancel(watch)
                val cancel = reconnect.next()
                assertEquals("cancel", cancel.getString("type"))
                assertEquals(stream, cancel.getString("streamId"))
            }

            assertAllFramesAllowed(peers)
            assertTrue(peers.frames.any { it.optString("endpoint") == "\$events" })
            assertTrue(peers.frames.any { it.optString("endpoint") == "session/follow" })
            assertTrue(peers.frames.any { it.optString("type") == "cancel" })
        }
    }

    @Test
    fun mountedEngineAndSubagentEmitOnlyAllowlistedFramesAndHttpPaths() {
        val peers = RecordingPeers()
        MockWebServer().use { server ->
            server.dispatcher = peers
            val initial = SessionPeer(server)
            val reconnect = SessionPeer(server)
            val updates = LinkedBlockingQueue<Int>()
            val child = SessionWatch("child", SessionWatch.Parent("parent", SessionWatch.Mode.CONTINUABLE))

            SessionTransport(server.url("/engine/").toString(), "dsh-auth-test=temp", retryDelayMs = 10) {
                updates.add(it.transcript.cursor)
            }.use { transport ->
                transport.subscribe(child)
                initial.ready()
                val first = initial.next()
                assertEquals("session/follow", first.getString("endpoint"))
                initial.snapshot(first.getString("streamId"), 2)
                assertEquals(2, updates.poll(5, TimeUnit.SECONDS))

                initial.restart()
                reconnect.ready()
                val second = reconnect.next()
                assertEquals("session/follow", second.getString("endpoint"))
                val stream = second.getString("streamId")
                reconnect.item(
                    stream,
                    JSONObject()
                        .put("type", "snapshot")
                        .put("cursor", 4)
                        .put("records", JSONArray().put(recordEvent(4))),
                )

                val pageRequest = waitForPageRequest(server, mountPrefix = "/engine")
                assertNotNull(pageRequest)
                val pageBody = JSONObject(pageRequest!!.body.readUtf8())
                assertNull(
                    WireAllowlist.validateHttpRequest(
                        "POST",
                        pageRequest.path.orEmpty(),
                        pageBody.toString(),
                        mountPrefix = "/engine",
                    ),
                )

                val reply = JSONObject()
                    .put("type", "server-response")
                    .put("rpcId", pageBody.getString("rpcId"))
                    .put(
                        "result",
                        JSONObject()
                            .put("ok", true)
                            .put(
                                "value",
                                JSONObject()
                                    .put("records", JSONArray().put(recordEvent(3)))
                                    .put("hasMore", false),
                            ),
                    )
                server.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody(reply.toString()))
                assertEquals(4, updates.poll(5, TimeUnit.SECONDS))

                transport.cancel(child)
                assertEquals("cancel", reconnect.next().getString("type"))
            }

            assertAllFramesAllowed(peers)
        }
    }

    @Test
    fun hostRequestsAfterReadyNeverTriggerAnyReplyFrame() {
        val peers = RecordingPeers()
        MockWebServer().use { server ->
            server.dispatcher = peers
            val peer = SessionPeer(server)
            val updates = LinkedBlockingQueue<Int>()
            val watch = SessionWatch("passive")

            SessionTransport(server.url("/").toString(), retryDelayMs = 10) {
                updates.add(it.transcript.cursor)
            }.use { transport ->
                transport.subscribe(watch)
                val eventsFrame = peer.next()
                val eventsId = eventsFrame.getString("streamId")
                peer.item(eventsId, JSONObject().put("type", "ready").put("clientId", "test"))
                val followId = peer.follow("passive")
                peer.snapshot(followId, 1)
                assertEquals(1, updates.poll(5, TimeUnit.SECONDS))

                peer.item(
                    eventsId,
                    JSONObject()
                        .put("type", "approval/request")
                        .put("eventId", "evt-1")
                        .put("sessionId", "passive"),
                )
                peer.item(
                    eventsId,
                    JSONObject()
                        .put("type", "question/request")
                        .put("eventId", "evt-2")
                        .put("sessionId", "passive"),
                )
                peer.event(followId, 2)
                assertEquals(2, updates.poll(5, TimeUnit.SECONDS))

                transport.cancel(watch)
                assertEquals("cancel", peer.next().getString("type"))
            }

            assertEquals(3, peers.frames.size)
            assertAllFramesAllowed(peers)
            val seen = drainAndAssertAllRequestsAllowed(server)
            assertEquals(listOf("GET" to "/api/remote.mux"), seen)
        }
    }

    @Test
    fun refusalAndProtocolCloseEmitOnlyAllowlistedFrames() {
        val peers = RecordingPeers()
        MockWebServer().use { server ->
            server.dispatcher = peers
            val peer = SessionPeer(server)
            val stopped = LinkedBlockingQueue<SessionWatch.Reason>()
            val watch = SessionWatch("missing")

            SessionTransport(
                server.url("/").toString(),
                retryDelayMs = 10,
                onStopped = { _, reason, _ -> stopped.add(reason) },
            ) {}.use { transport ->
                transport.subscribe(watch)
                peer.ready()
                val followId = peer.follow("missing")
                peer.refuse(followId)
                assertEquals(SessionWatch.Reason.REFUSED, stopped.poll(5, TimeUnit.SECONDS))
                assertEquals("cancel", peer.next().getString("type"))
            }

            assertAllFramesAllowed(peers)
            val seen = drainAndAssertAllRequestsAllowed(server)
            assertEquals(listOf("GET" to "/api/remote.mux"), seen)
        }
    }

    private fun waitForPageRequest(
        server: MockWebServer,
        mountPrefix: String = "",
    ): RecordedRequest? {
        val expectedWs = "$mountPrefix/api/remote.mux"
        val expectedPage = "$mountPrefix/api/session/events"
        repeat(4) {
            val req = server.takeRequest(5, TimeUnit.SECONDS) ?: return null
            val path = req.path.orEmpty()
            if (path == expectedPage) return req
            assertEquals(expectedWs, path)
            assertEquals("GET", req.method)
        }
        return null
    }
}

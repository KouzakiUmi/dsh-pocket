package io.github.kouzakiumi.dsh_pocket.nativeui

import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import io.github.kouzakiumi.dsh_pocket.nativeclient.SessionOwner
import io.github.kouzakiumi.dsh_pocket.nativeclient.SessionPeer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** The real plugin handler and pending Result set, without an Android runtime. */
class NativeSessionPluginTest {
    private class Result : MethodChannel.Result {
        var successes = 0
        var errors = 0
        var notImplemented = 0
        var code: String? = null
        var details: Any? = null
        var value: Any? = null

        override fun success(result: Any?) { successes++; value = result }
        override fun error(errorCode: String, errorMessage: String?, errorDetails: Any?) {
            errors++; code = errorCode; details = errorDetails
        }
        override fun notImplemented() { notImplemented++ }
    }

    private fun handle(plugin: NativeSessionPlugin, owner: SessionOwner, method: String, args: Map<String, Any?>?, result: Result) {
        val handler = NativeSessionPlugin::class.java.getDeclaredMethod(
            "handle", SessionOwner::class.java, MethodCall::class.java, MethodChannel.Result::class.java,
        ).apply { isAccessible = true }
        handler.invoke(plugin, owner, MethodCall(method, args), result)
    }

    private fun scenario(retire: String) {
        MockWebServer().use { server ->
            val queue = LinkedBlockingQueue<() -> Unit>()
            val owner = SessionOwner(publishExecutor = { queue.add(it) })
            val plugin = NativeSessionPlugin()
            val attached = Result()
            handle(plugin, owner, "attach", null, attached)
            assertEquals(1, attached.successes)
            val lifetime = (attached.value as Map<*, *>)["lifetime"] as Int
            val opened = Result()
            handle(plugin, owner, "open", mapOf(
                "lifetime" to lifetime, "binding" to 1, "host" to server.url("/").toString(), "session" to "a",
            ), opened)
            assertEquals(1, opened.successes)
            val registration = (opened.value as Map<*, *>)["registration"] as Int
            val peer = SessionPeer(server)
            peer.ready()
            val id = peer.follow("a")
            peer.snapshot(id, 1)
            queue.poll(5, TimeUnit.SECONDS)!!.invoke()

            val sync = Result()
            handle(plugin, owner, "sync", mapOf(
                "lifetime" to lifetime, "session" to "a", "registration" to registration, "sinceSeq" to 1, "baseline" to true,
            ), sync)
            val pending = queue.poll(5, TimeUnit.SECONDS)!!
            when (retire) {
                "detach" -> handle(plugin, owner, "detach", mapOf("lifetime" to lifetime), Result())
                "attach" -> handle(plugin, owner, "attach", null, Result())
                "engine" -> {
                    NativeSessionPlugin::class.java.getDeclaredField("owner").apply { isAccessible = true }.set(plugin, owner)
                    plugin.onDetachedFromEngine(PluginBinding.create())
                }
            }
            assertEquals(1, sync.errors)
            assertEquals(if (retire == "attach") "stale_lifetime" else "detached", sync.code)
            assertEquals(0, sync.successes)
            assertEquals(0, sync.notImplemented)
            pending()
            assertEquals(1, sync.errors)
            assertEquals(0, sync.successes)
            assertEquals(0, sync.notImplemented)
            owner.close()
        }
    }

    @Test fun detachAnswersPendingSyncExactlyOnce() = scenario("detach")
    @Test fun attachAnswersPendingSyncExactlyOnce() = scenario("attach")
    @Test fun engineDetachAnswersPendingSyncExactlyOnce() = scenario("engine")

    @Test
    fun successfulSyncAlsoAnswersExactlyOnce() {
        MockWebServer().use { server ->
            val queue = LinkedBlockingQueue<() -> Unit>()
            val owner = SessionOwner(publishExecutor = { queue.add(it) })
            val plugin = NativeSessionPlugin()
            val attached = Result()
            handle(plugin, owner, "attach", null, attached)
            val lifetime = (attached.value as Map<*, *>)["lifetime"] as Int
            val opened = Result()
            handle(plugin, owner, "open", mapOf(
                "lifetime" to lifetime, "binding" to 1, "host" to server.url("/").toString(), "session" to "a",
            ), opened)
            val registration = (opened.value as Map<*, *>)["registration"] as Int
            val peer = SessionPeer(server)
            peer.ready()
            val id = peer.follow("a")
            // Dart may already be connected when the native follow is still
            // waiting for the Host snapshot. The same registration recovers.
            val waiting = Result()
            handle(plugin, owner, "sync", mapOf(
                "lifetime" to lifetime, "session" to "a", "registration" to registration, "sinceSeq" to -1, "baseline" to true,
            ), waiting)
            queue.poll(5, TimeUnit.SECONDS)!!.invoke()
            assertEquals("awaiting_snapshot", waiting.code)
            assertEquals(1, waiting.errors)
            assertEquals(0, waiting.successes)
            peer.snapshot(id, 1)
            queue.poll(5, TimeUnit.SECONDS)!!.invoke()
            val sync = Result()
            handle(plugin, owner, "sync", mapOf(
                "lifetime" to lifetime, "session" to "a", "registration" to registration, "sinceSeq" to 1, "baseline" to true,
            ), sync)
            queue.poll(5, TimeUnit.SECONDS)!!.invoke()
            assertEquals(1, sync.successes)
            assertEquals(0, sync.errors)
            assertEquals(0, sync.notImplemented)
            owner.close()
        }
    }

    @Test
    fun longSessionRowsReserveDraftSlotAcrossChangesAndCommitWithoutDisturbingSync() {
        MockWebServer().use { server ->
            val peer = SessionPeer(server)
            val queue = LinkedBlockingQueue<() -> Unit>()
            SessionOwner(publishExecutor = { queue.add(it) }).use { owner ->
                val plugin = NativeSessionPlugin()
                fun call(method: String, args: Map<String, Any?>?) =
                    Result().also { handle(plugin, owner, method, args, it) }
                fun drain() = checkNotNull(queue.poll(5, TimeUnit.SECONDS)).invoke()
                fun record(seq: Int) = JSONObject().put("type", "event").put("event", JSONObject()
                    .put("type", "test").put("seq", seq).put("time", 1000 + seq))
                fun user(seq: Int) = record(seq).also {
                    it.getJSONObject("event").put("type", "user/message").put("data", JSONObject()
                        .put("id", "u$seq").put("role", "user")
                        .put("content", JSONArray().put(JSONObject().put("type", "text").put("text", "row-$seq")))
                        .put("source", JSONObject().put("kind", "user")))
                }
                fun assistant(seq: Int, text: String) = record(seq).also {
                    it.getJSONObject("event").put("type", "assistant/message").put("data", JSONObject()
                        .put("turn", 9).put("step", 1).put("message", JSONObject()
                            .put("id", "m$seq").put("role", "assistant")
                            .put("content", JSONArray().put(JSONObject().put("type", "text").put("text", text)))
                            .put("source", JSONObject().put("kind", "model"))))
                }
                fun stream(frame: JSONObject) = JSONObject().put("type", "assistant-stream").put("frame", frame)

                val life = (call("attach", null).value as Map<*, *>)["lifetime"] as Int
                val base = mapOf("lifetime" to life, "session" to "a")
                val opened = call("open", base + mapOf("binding" to 1, "host" to server.url("/").toString()))
                val registration = (opened.value as Map<*, *>)["registration"] as Int
                val holder = base + ("registration" to registration)
                fun rows(): Map<*, *> {
                    val result = call("rows", base)
                    drain()
                    assertEquals(1, result.successes)
                    assertEquals(0, result.errors)
                    return result.value as Map<*, *>
                }
                fun sync(sinceSeq: Int, baseline: Boolean = false): Map<*, *> {
                    val result = call("sync", holder + mapOf("sinceSeq" to sinceSeq, "baseline" to baseline))
                    drain()
                    assertEquals(1, result.successes)
                    assertEquals(0, result.errors)
                    return result.value as Map<*, *>
                }
                fun items(rows: Map<*, *>) = (rows["items"] as List<*>).map { it as Map<*, *> }
                fun assertWindow(
                    rows: Map<*, *>, durableLength: Int, totalLength: Int, windowStart: Int,
                    cursor: Int, revision: Int, firstKey: String, lastKey: String,
                ) {
                    val projected = items(rows)
                    assertEquals(500, projected.size)
                    assertEquals(durableLength, rows["durableLength"])
                    assertEquals(totalLength, rows["totalLength"])
                    assertEquals(windowStart, rows["windowStart"])
                    assertEquals(cursor, rows["cursor"])
                    assertEquals(revision, rows["revision"])
                    assertEquals(true, rows["ready"])
                    assertEquals(true, rows["truncated"])
                    assertEquals(firstKey, projected.first()["key"])
                    assertEquals(lastKey, projected.last()["key"])
                }

                peer.ready()
                val streamId = peer.follow("a")
                val records = JSONArray().apply { for (seq in 0..500) put(user(seq)) }
                peer.item(streamId, JSONObject().put("type", "snapshot").put("cursor", 500)
                    .put("hasMore", false).put("records", records)
                    .put("assistantStream", JSONObject().put("revision", 0)))
                drain()

                val beforeRows = sync(-1, baseline = true)
                val durable = rows()
                assertWindow(durable, 501, 501, 1, 500, 0, "u1", "u500")
                assertEquals(beforeRows, sync(-1, baseline = true))

                fun draft(frame: JSONObject) {
                    peer.item(streamId, stream(frame))
                    drain()
                }
                draft(JSONObject().put("type", "start").put("attemptId", "live")
                    .put("revision", 1).put("turn", 9).put("step", 1).put("startedAfterSeq", 500))
                draft(JSONObject().put("type", "chunk").put("attemptId", "live").put("revision", 2)
                    .put("index", 0).put("chunk", JSONObject().put("type", "text-delta")
                        .put("index", 0).put("text", "draft")))
                val withDraft = rows()
                assertWindow(withDraft, 501, 502, 2, 500, 2, "u2", "m9.1")
                assertEquals("draft", items(withDraft).last()["text"])
                assertEquals(true, items(withDraft).last()["streaming"])

                draft(JSONObject().put("type", "chunk").put("attemptId", "live").put("revision", 3)
                    .put("index", 1).put("chunk", JSONObject().put("type", "text-delta")
                        .put("index", 0).put("text", " changed")))
                val changed = rows()
                assertWindow(changed, 501, 502, 2, 500, 3, "u2", "m9.1")
                assertEquals("draft changed", items(changed).last()["text"])

                val draftSync = sync(500)
                assertEquals(false, draftSync["baseline"])
                assertEquals(500, draftSync["cursor"])
                assertTrue((draftSync["events"] as List<*>).isEmpty())
                val draftTail = draftSync["draft"] as Map<*, *>
                assertEquals(500, draftTail["durableCursor"])
                assertEquals("draft changed", items(draftTail).single()["text"])
                assertEquals(listOf(0, 1), (draftSync["pulse"] as List<*>).map { (it as Map<*, *>)["index"] })
                assertFalse(sync(500).containsKey("pulse"))

                peer.item(streamId, assistant(501, "draft changed"))
                drain()
                val committed = rows()
                assertWindow(committed, 502, 502, 2, 501, 3, "u2", "m9.1")
                assertEquals("a501", items(committed).last()["id"])
                assertEquals(false, items(committed).last()["streaming"])

                // The preceding rows read must not consume the durable sync event.
                val committedSync = sync(500)
                assertEquals(false, committedSync["baseline"])
                assertEquals(501, committedSync["cursor"])
                val event = (committedSync["events"] as List<*>).single() as Map<*, *>
                assertEquals("assistant/message", event["type"])
                assertEquals(501, event["seq"])
                val committedDraft = committedSync["draft"] as Map<*, *>
                assertEquals(501, committedDraft["durableCursor"])
                assertTrue(items(committedDraft).isEmpty())
            }
        }
    }

    @Test fun openAndAbandonValidateAttemptAndNeverCancelAnotherHolder() {
        SessionOwner().use { owner ->
            val plugin = NativeSessionPlugin()
            fun call(method: String, args: Map<String, Any?>?) =
                Result().also { handle(plugin, owner, method, args, it) }
            val life = (call("attach", null).value as Map<*, *>)["lifetime"] as Int
            owner.background(life) // Exercise the real handler without opening sockets.
            val session = mapOf("lifetime" to life, "session" to "a")
            val open = session + mapOf("binding" to 1, "host" to "http://127.0.0.1/")
            val cancel = session + ("attempt" to 1)
            assertEquals(1, call("open", open).successes)
            assertEquals(false, call("abandon", cancel).value) // Legacy holder.
            assertEquals(1, call("open", open + ("attempt" to 1L)).successes)
            assertEquals(false, call("abandon", session + ("attempt" to 2)).value)

            for (bad in listOf(0, -1, "1", 1.5, true, Long.MAX_VALUE)) {
                assertEquals("bad_args", call("open", open + ("attempt" to bad)).code)
                assertEquals("bad_args", call("abandon", session + ("attempt" to bad)).code)
            }
            for (args in listOf(session, cancel - "session", cancel - "lifetime",
                    cancel + ("extra" to 1), cancel + ("session" to " "))) {
                assertEquals("bad_args", call("abandon", args).code)
            }

            assertEquals(true, call("abandon", cancel).value)
            assertEquals(false, call("abandon", cancel).value)
            call("attach", null)
            assertEquals("stale_lifetime", call("abandon", cancel).code)
        }
    }

    @Test fun historyPrependsWhileLiveWithoutReopening() = scrollback("success")
    @Test fun historyDoesNotMergeAcrossGap() = scrollback("gap")
    @Test fun historyDisplayDoesNotIncludeConcurrentLiveAssistantMessages() = scrollback("display")
    @Test fun historyLookupReadsBeforePromptWithoutMergingIntoBaseline() = scrollback("lookup")
    @Test fun lookupRejectsEmptyFinalPage() = scrollback("emptyLookup")
    @Test fun scrollbackAcceptsEmptyFinalPage() = scrollback("emptyScrollback")
    @Test fun closeCancelsHistoryExactlyOnce() = scrollback("close")
    @Test fun simultaneousForkReceiptAndScrollbackAreRetiredTogether() = scrollback("both")
    @Test fun historyCannotReachReplacementRegistration() = scrollback("replace")
    @Test fun historyAuthFailurePausesTheSharedReader() = scrollback("auth")

    private fun scrollback(mode: String) {
        MockWebServer().use { server ->
            val peer = SessionPeer(server)
            val queue = LinkedBlockingQueue<() -> Unit>()
            val owner = SessionOwner(publishExecutor = { queue.add(it) })
            val plugin = NativeSessionPlugin()
            fun call(method: String, args: Map<String, Any?>?) =
                Result().also { handle(plugin, owner, method, args, it) }
            fun drain() = checkNotNull(queue.poll(5, TimeUnit.SECONDS)).invoke()
            fun record(seq: Int) = JSONObject().put("type", "event").put("event", JSONObject()
                .put("type", "future/test").put("seq", seq).put("time", 1000 + seq))
            fun assistant(seq: Int, screen: Boolean = false): JSONObject {
                val message = JSONObject().put("id", if (screen) "screen:$seq" else "m$seq")
                    .put("role", "assistant")
                    .put("content", JSONArray().put(JSONObject().put("type", "text").put("text", "answer-$seq")))
                    .put("source", JSONObject().put("kind", "model"))
                val data = JSONObject().put("turn", 1).put("step", seq).put("message", message)
                if (screen) data.put("saidAtUtc", 42_000L)
                return record(seq).also {
                    it.getJSONObject("event").put("type", "assistant/message").put("data", data)
                }
            }
            owner.use {
                val life = (call("attach", null).value as Map<*, *>)["lifetime"] as Int
                val base = mapOf("lifetime" to life, "session" to "a")
                val open = base + mapOf("binding" to 1, "host" to server.url("/").toString(),
                    "hostHeader" to "127.0.0.1:8080", "cookie" to "dsh-auth-test=temporary")
                val reg = (call("open", open).value as Map<*, *>)["registration"] as Int
                peer.ready()
                val stream = peer.follow("a")
                peer.item(stream, JSONObject().put("type", "snapshot").put("cursor", 3).put("hasMore", true)
                    .put("records", JSONArray().put(record(3))))
                drain()
                server.takeRequest(5, TimeUnit.SECONDS)
                val holder = base + ("registration" to reg)
                val lookup = mode == "lookup" || mode == "emptyLookup"
                val empty = mode == "emptyLookup" || mode == "emptyScrollback"
                val request = holder + mapOf("beforeSeq" to 3, "throughSeq" to 3) +
                    if (lookup) mapOf("lookupOnly" to true) else emptyMap()
                assertEquals("bad_args", call("history", request + ("beforeSeq" to 4)).code)
                if (lookup) {
                    assertEquals("bad_args", call("history", request + ("throughSeq" to 4)).code)
                    assertEquals("bad_args", call("history", request + mapOf("beforeSeq" to 2, "throughSeq" to 3)).code)
                    for (bad in listOf("true", 1, 1.5)) {
                        assertEquals("bad_args", call("history", request + ("lookupOnly" to bad)).code)
                    }
                }
                val result = call("history", request)
                val http = checkNotNull(server.takeRequest(5, TimeUnit.SECONDS))
                assertEquals("/api/session/events", http.path)
                assertEquals("127.0.0.1:8080", http.getHeader("Host"))
                assertEquals("dsh-auth-test=temporary", http.getHeader("Cookie"))
                val body = JSONObject(http.body.readUtf8())
                assertEquals("session/events", body.getString("method"))
                val wire = body.getJSONObject("payload").getJSONObject("args").getJSONObject("request")
                assertEquals("a", wire.getJSONObject("address").getString("sessionId"))
                if (lookup) {
                    assertEquals(2, wire.getInt("throughSeq"))
                    assertFalse(wire.has("beforeSeq"))
                    assertFalse(wire.has("maxMessages"))
                    assertEquals(4, wire.getJSONObject("turnWindow").getInt("minMessages"))
                    assertEquals(2, wire.getJSONObject("turnWindow").getInt("minTurns"))
                } else {
                    assertEquals(3, wire.getInt("beforeSeq"))
                    assertEquals(3, wire.getInt("throughSeq"))
                    assertEquals(500, wire.getInt("maxMessages"))
                    assertEquals(50, wire.getJSONObject("turnWindow").getInt("minMessages"))
                    assertEquals(2, wire.getJSONObject("turnWindow").getInt("minTurns"))
                }
                peer.item(stream, if (mode == "display") assistant(4) else record(4))
                drain()
                // Keep the socket alive through the late HTTP response. Otherwise
                // MockWebServer can shut down during the idle WebSocket close.
                val pendingLookup = if (mode == "both") {
                    val lookupRequest = request + ("lookupOnly" to true)
                    val pending = call("history", lookupRequest)
                    val other = checkNotNull(server.takeRequest(5, TimeUnit.SECONDS))
                    val otherBody = JSONObject(other.body.readUtf8())
                    assertNotEquals(body.getString("rpcId"), otherBody.getString("rpcId"))
                    assertEquals(2, otherBody.getJSONObject("payload").getJSONObject("args")
                        .getJSONObject("request").getInt("throughSeq"))
                    val duplicate = call("history", lookupRequest)
                    drain()
                    assertEquals("history_unavailable", duplicate.code)
                    assertEquals(0, pending.errors + result.errors)
                    pending
                } else null
                val pendingReceipt = if (pendingLookup != null) {
                    val pending = call("history", request + ("receiptLookup" to true))
                    checkNotNull(server.takeRequest(5, TimeUnit.SECONDS))
                    pending
                } else null
                val neighbour = if (mode == "close" || pendingLookup != null) {
                    call("open", open + ("session" to "b"))
                    val second = peer.follow("b")
                    assertEquals(true, call("close", holder).value)
                    drain()
                    if (pendingLookup != null) {
                        drain()
                        drain()
                        assertEquals("history_unavailable", pendingReceipt!!.code)
                        assertEquals(1, pendingReceipt.errors)
                        assertEquals("history_unavailable", pendingLookup.code)
                        assertEquals(1, pendingLookup.errors)
                    }
                    val cancel = peer.next()
                    assertEquals("cancel", cancel.getString("type"))
                    assertEquals(stream, cancel.getString("streamId"))
                    assertEquals(if (pendingLookup == null) 1 else 3, owner.stats()["pagesCanceled"])
                    second
                } else null
                val records = JSONArray()
                if (!empty) {
                    records.put(record(1))
                    if (mode != "gap") records.put(if (mode == "display") assistant(2, screen = true) else record(2))
                }
                val page = JSONObject().put("records", records).put("hasMore", false)
                val reply = JSONObject().put("type", "server-response").put("rpcId", body.getString("rpcId"))
                    .put("result", JSONObject().put("ok", true).put("value", page))
                server.enqueue(MockResponse().setResponseCode(if (mode == "auth") 401 else 200).setBody(reply.toString()))
                if (neighbour != null) {
                    if (pendingLookup != null) repeat(2) { server.enqueue(MockResponse().setResponseCode(500)) }
                    peer.snapshot(neighbour, 1)
                    drain()
                    assertEquals(listOf("b"), owner.stats()["sessions"])
                    assertNull(queue.poll(250, TimeUnit.MILLISECONDS))
                } else {
                    val pending = checkNotNull(queue.poll(5, TimeUnit.SECONDS))
                    if (mode == "replace") call("open", open)
                    pending()
                }
                if (mode == "auth") {
                    drain()
                    assertEquals(1, owner.stats()["authPauses"])
                }
                if (mode == "success" || mode == "display" || mode == "lookup" || mode == "emptyScrollback") {
                    val response = result.value as Map<*, *>
                    val events = response["events"] as List<*>
                    assertEquals(if (empty) 0 else 2, events.size)
                    assertEquals(false, response["hasMore"])
                    assertEquals(3, response["beforeSeq"])
                    assertEquals(1, result.successes)
                    if (mode == "display") {
                        val raw = events.last() as Map<*, *>
                        assertEquals(2, raw["seq"])
                        assertEquals(1002, raw["time"])
                        assertEquals(42_000, (raw["data"] as Map<*, *>)["saidAtUtc"])
                        assertEquals(
                            listOf(mapOf("seq" to 2, "time" to 42_000L, "screenLine" to true, "isFinalAnswer" to false)),
                            response["assistantDisplay"],
                        )
                    } else {
                        if (lookup) {
                            assertEquals(listOf(1, 2), events.map { (it as Map<*, *>)["seq"] })
                        }
                        assertFalse(response.containsKey("assistantDisplay"))
                    }
                } else {
                    assertEquals(1, result.errors)
                    assertEquals("history_unavailable", result.code)
                }
                if (mode == "success" || mode == "gap" || mode == "display" || lookup) {
                    val sync = call("sync", holder + mapOf("sinceSeq" to 3, "baseline" to true))
                    drain()
                    val baseline = sync.value as Map<*, *>
                    if (mode == "display") {
                        val display = baseline["assistantDisplay"] as List<*>
                        assertEquals(listOf(2, 4), display.map { (it as Map<*, *>)["seq"] })
                    }
                    val snapshot = baseline["snapshot"] as Map<*, *>
                    assertEquals(4, snapshot["cursor"])
                    assertEquals(mode == "gap" || lookup, snapshot["hasMore"])
                    val snapshotRecords = snapshot["records"] as List<*>
                    assertEquals(if (mode == "gap" || lookup) 2 else 4, snapshotRecords.size)
                    if (lookup) {
                        assertEquals(
                            listOf(3, 4),
                            snapshotRecords.map { ((it as Map<*, *>)["event"] as Map<*, *>)["seq"] },
                        )
                    }
                    assertEquals(1, owner.stats()["connections"])
                }
            }
        }
    }

    @Test fun authPauseRejectsSameBindingOpenAndValidSyncWithGeneration() {
        val allow401 = CountDownLatch(1)
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    allow401.await(5, TimeUnit.SECONDS)
                    return MockResponse().setResponseCode(401)
                }
            }
            val queue = LinkedBlockingQueue<() -> Unit>()
            val auth = LinkedBlockingQueue<Pair<Int, Int>>()
            val owner = SessionOwner(
                publishExecutor = { queue.add(it) },
                onAuthRequired = { life, gen -> auth.add(life to gen) },
            )
            val plugin = NativeSessionPlugin()
            fun call(method: String, args: Map<String, Any?>?) =
                Result().also { handle(plugin, owner, method, args, it) }
            fun settle(res: Result): Result {
                if (res.errors == 0 && res.successes == 0) queue.poll(5, TimeUnit.SECONDS)!!.invoke()
                return res
            }
            try {
                val host = server.url("/").toString()
                val life = (call("attach", null).value as Map<*, *>)["lifetime"] as Int
                val base = mapOf("lifetime" to life, "binding" to 1, "host" to host, "cookie" to "dsh-auth-test=expired")
                val openedA = call("open", base + ("session" to "a"))
                assertEquals(1, openedA.successes)
                val openValue = openedA.value as Map<*, *>
                val generation = openValue["generation"] as Int
                val regA = openValue["registration"] as Int

                // Release the 401 only after session "a" is registered and open returned.
                allow401.countDown()
                queue.poll(5, TimeUnit.SECONDS)!!.invoke()
                assertEquals(life to generation, auth.poll(5, TimeUnit.SECONDS))
                assertEquals(1, owner.stats(life)["authPauses"])

                val openedB = call("open", base + ("session" to "b"))
                assertEquals(0, openedB.successes)
                assertEquals(1, openedB.errors)
                assertEquals(0, openedB.notImplemented)
                assertEquals("auth_required", openedB.code)
                assertTrue(openedB.details is Int)
                assertEquals(generation, openedB.details)
                assertEquals(listOf("a"), owner.stats(life)["sessions"])

                val validSync = settle(call("sync", mapOf(
                    "lifetime" to life, "session" to "a", "registration" to regA, "sinceSeq" to -1, "baseline" to true,
                )))
                assertEquals(0, validSync.successes)
                assertEquals(1, validSync.errors)
                assertEquals(0, validSync.notImplemented)
                assertEquals("auth_required", validSync.code)
                assertTrue(validSync.details is Int)
                assertEquals(generation, validSync.details)

                val staleSync = settle(call("sync", mapOf(
                    "lifetime" to life, "session" to "a", "registration" to regA + 1, "sinceSeq" to -1, "baseline" to true,
                )))
                assertEquals(0, staleSync.successes)
                assertEquals(1, staleSync.errors)
                assertEquals(0, staleSync.notImplemented)
                assertEquals("no_session", staleSync.code)
                assertNull(staleSync.details)
            } finally {
                allow401.countDown()
                owner.close()
            }
        }
    }

    private inner class ReceiptWatch(val server: MockWebServer) : AutoCloseable {
        val peer = SessionPeer(server)
        val queue = LinkedBlockingQueue<() -> Unit>()
        val owner = SessionOwner(publishExecutor = { queue.add(it) })
        val plugin = NativeSessionPlugin()
        fun call(method: String, args: Map<String, Any?>?) =
            Result().also { handle(plugin, owner, method, args, it) }
        fun drain() = checkNotNull(queue.poll(5, TimeUnit.SECONDS)).invoke()
        val base = mapOf("lifetime" to (call("attach", null).value as Map<*, *>)["lifetime"], "session" to "a")
        val opened = call("open", base + mapOf(
            "binding" to 1, "host" to server.url("/").toString(),
            "hostHeader" to "127.0.0.1:8080", "cookie" to "dsh-auth-test=temporary",
        ))
        val holder = base + ("registration" to (opened.value as Map<*, *>)["registration"])
        val page = holder + mapOf("beforeSeq" to 3, "throughSeq" to 3)
        val receipt = page + ("receiptLookup" to true)
        val stream: String

        init {
            peer.ready()
            stream = peer.follow("a")
            peer.item(stream, JSONObject().put("type", "snapshot").put("cursor", 3).put("hasMore", true)
                .put("records", JSONArray().put(record(3))))
            drain()
            checkNotNull(server.takeRequest(5, TimeUnit.SECONDS))
        }

        fun record(seq: Int) = JSONObject().put("type", "event").put("event", JSONObject()
            .put("type", "future/test").put("seq", seq).put("time", 1000 + seq))

        fun response(body: JSONObject, seqs: List<Int>, more: Boolean): MockResponse {
            val records = JSONArray().apply { seqs.forEach { put(record(it)) } }
            val value = JSONObject().put("records", records).put("hasMore", more)
            val reply = JSONObject().put("type", "server-response").put("rpcId", body.getString("rpcId"))
                .put("result", JSONObject().put("ok", true).put("value", value))
            return MockResponse().setBody(reply.toString())
        }

        fun read(args: Map<String, Any?>, seqs: List<Int>, more: Boolean = false, legacy: Boolean = false): Result {
            val result = call("history", args)
            val http = checkNotNull(server.takeRequest(5, TimeUnit.SECONDS))
            assertEquals("/api/session/events", http.path)
            assertEquals("127.0.0.1:8080", http.getHeader("Host"))
            assertEquals("dsh-auth-test=temporary", http.getHeader("Cookie"))
            val body = JSONObject(http.body.readUtf8())
            assertEquals("session/events", body.getString("method"))
            if (legacy) {
                server.enqueue(MockResponse().setResponseCode(404))
                val fallback = checkNotNull(server.takeRequest(5, TimeUnit.SECONDS))
                assertEquals("/api/session/page", fallback.path)
                assertEquals(http.getHeader("Cookie"), fallback.getHeader("Cookie"))
                val old = JSONObject(fallback.body.readUtf8())
                assertEquals("session/page", old.getString("method"))
                assertEquals(body.getString("rpcId"), old.getString("rpcId"))
                assertEquals(body.getJSONObject("payload").toString(), old.getJSONObject("payload").toString())
            }
            val wire = body.getJSONObject("payload").getJSONObject("args").getJSONObject("request")
            if (args["receiptLookup"] == true) {
                assertEquals(setOf("address", "throughSeq", "beforeSeq", "maxMessages"), wire.keys().asSequence().toSet())
                assertEquals("a", wire.getJSONObject("address").getString("sessionId"))
                assertEquals(args["beforeSeq"], wire.getInt("beforeSeq"))
                assertEquals(args["throughSeq"], wire.getInt("throughSeq"))
                assertEquals(500, wire.getInt("maxMessages"))
            } else {
                assertEquals(50, wire.getJSONObject("turnWindow").getInt("minMessages"))
            }
            server.enqueue(response(body, seqs, more))
            drain()
            return result
        }

        fun checkBaseline(vararg expected: Int) {
            val sync = call("sync", holder + mapOf("sinceSeq" to 3, "baseline" to true))
            drain()
            val snapshot = (sync.value as Map<*, *>)["snapshot"] as Map<*, *>
            assertEquals(4, snapshot["cursor"])
            assertEquals(true, snapshot["hasMore"])
            assertEquals(expected.toList(),
                (snapshot["records"] as List<*>).map { ((it as Map<*, *>)["event"] as Map<*, *>)["seq"] })
        }

        override fun close() = owner.close()
    }

    private fun withReceiptWatch(block: ReceiptWatch.() -> Unit) {
        MockWebServer().use { server -> ReceiptWatch(server).use { it.block() } }
    }

    @Test fun receiptLookupValidatesArgumentsAndSendsExactWireRequest() = withReceiptWatch {
        assertEquals("bad_args", call("history", receipt + ("lookupOnly" to true)).code)
        for (bad in listOf("true", 1, 1.5, null)) {
            assertEquals("bad_args", call("history", receipt + ("receiptLookup" to bad)).code)
        }
        for ((before, through) in listOf(1 to -1, 0 to 0, 0 to 3, -1 to 3, 5 to 3)) {
            val args = receipt + mapOf("beforeSeq" to before, "throughSeq" to through)
            assertEquals("bad_args", call("history", args).code)
        }
        // Valid bounds, but the requested snapshot is ahead of the live cursor.
        val future = call("history", receipt + mapOf("beforeSeq" to Int.MAX_VALUE, "throughSeq" to Int.MAX_VALUE))
        drain()
        assertEquals("history_unavailable", future.code)
        for ((before, through) in listOf(1 to 0, 4 to 3)) {
            val args = receipt + mapOf("beforeSeq" to before, "throughSeq" to through)
            assertEquals(1, read(args, emptyList(), legacy = before == 1).successes)
        }
        assertEquals(1, read(page + ("receiptLookup" to false), emptyList()).successes)
    }

    @Test fun receiptLookupDoesNotAlterBaselineAndAllowsEmptyFinalPageOnly() = withReceiptWatch {
        peer.item(stream, record(4))
        drain()
        val result = read(receipt, listOf(1, 2))
        assertEquals(1, result.successes)
        val events = (result.value as Map<*, *>)["events"] as List<*>
        assertEquals(listOf(1, 2), events.map { (it as Map<*, *>)["seq"] })
        checkBaseline(3, 4)
        assertEquals(1, read(receipt, emptyList()).successes)
        assertEquals("history_unavailable", read(receipt, emptyList(), more = true).code)
    }

    @Test fun receiptLookupRunsInParallelWithScrollbackWithoutDisturbingIt() = withReceiptWatch {
        val release = CountDownLatch(1)
        // Bind each reply to its request even when the server threads run out of order.
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = JSONObject(request.body.readUtf8())
                val wire = body.getJSONObject("payload").getJSONObject("args").getJSONObject("request")
                release.await(5, TimeUnit.SECONDS)
                return if (wire.has("turnWindow")) response(body, listOf(2), more = true)
                else response(body, listOf(0, 1, 2), more = false)
            }
        }
        val scroll = call("history", page)
        val scan = call("history", receipt)
        try {
            repeat(2) { checkNotNull(server.takeRequest(5, TimeUnit.SECONDS)) }
            val duplicate = call("history", receipt)
            drain()
            assertEquals("history_unavailable", duplicate.code)
            peer.item(stream, record(4))
            drain()
        } finally {
            release.countDown()
        }
        repeat(2) { drain() }
        assertEquals(1, scroll.successes)
        assertEquals(1, scan.successes)
        val events = (scan.value as Map<*, *>)["events"] as List<*>
        assertEquals(listOf(0, 1, 2), events.map { (it as Map<*, *>)["seq"] })
        checkBaseline(2, 3, 4)
    }
}

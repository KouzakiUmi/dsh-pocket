package io.github.kouzakiumi.dsh_pocket.core.protocol

import io.github.kouzakiumi.dsh_pocket.nativeclient.ModelSelection
import io.github.kouzakiumi.dsh_pocket.nativeclient.SessionOwner
import io.github.kouzakiumi.dsh_pocket.nativeclient.SessionPeer
import io.github.kouzakiumi.dsh_pocket.nativeclient.UserQuestionRequestedEvent
import java.io.Closeable
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** The same socket carries the ready handshake, follow, approvals and questions. */
class SessionInteractionTest {
    private class Host(
        controlRetryBaseMs: Long = SessionControls.DEFAULT_CONTROL_RETRY_BASE_MS,
    ) : Closeable {
        val server = MockWebServer()
        private val publications = LinkedBlockingQueue<SessionOwner.Published>()
        var eligible = true
        val owner = SessionOwner.interactive(
            { eligible }, { publications.add(it) }, controlRetryBaseMs = controlRetryBaseMs,
        )
        val life = owner.attach().lifetime
        private var registration = 0
        private lateinit var peer: SessionPeer
        private lateinit var events: String
        private lateinit var follow: String

        fun open(binding: Int = 1) {
            registration = owner.open(
                life, binding, server.url("/mount/").toString(), "host.example:8443", "session=fixture", "s",
            ).registration
        }

        fun connect(client: String, binding: Int? = 1) {
            val next = SessionPeer(server)
            if (binding == null) peer.restart() else open(binding)
            peer = next
            val request = checkNotNull(server.takeRequest(5, TimeUnit.SECONDS))
            assertEquals("/mount/api/remote.mux", request.path)
            assertEquals("host.example:8443", request.getHeader("Host"))
            val opening = peer.next()
            assertEquals("\$events", opening.getString("endpoint"))
            events = opening.getString("streamId")
            peer.item(events, JSONObject().put("type", "ready").put("clientId", client))
            follow = peer.follow("s")
            assertNull(actions())
        }

        fun actions() = owner.actions(life, "s", registration)

        fun snapshot(
            origin: String = "main", seq: Int = 0, records: JSONArray = JSONArray(), projections: JSONObject? = null,
        ) {
            val header = JSONObject().put("id", "s").put("origin", origin)
            peer.item(follow, JSONObject().put("type", "snapshot").put("cursor", seq)
                .put("records", records).put("header", header).put("projections", projections))
            assertEquals(registration, publications.poll(5, TimeUnit.SECONDS)?.registration)
        }

        fun request(id: String, session: String = "s", question: Boolean = false, deadline: Boolean = false) {
            val body = if (question) JSONObject().put("questions", JSONArray().put(
                JSONObject().put("id", "q").put("question", "Name?"),
            )) else JSONObject().put("toolName", "test")
            if (deadline) body.put("timeout", JSONObject().put("id", "deadline-1"))
            peer.item(events, JSONObject().put("type", "waterfall").put("eventId", id)
                .put("agentId", session).put("request", body)
                .put("event", if (question) "user-questions/request" else "approval/request"))
        }

        fun cancel(id: String) {
            peer.item(events, JSONObject().put("type", "cancel").put("eventId", id))
        }

        suspend fun nextWs(): JSONObject = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { peer.next() }

        fun sendWs(streamId: String, value: JSONObject) = peer.item(streamId, value)

        fun endWs(streamId: String) = peer.end(streamId)

        fun errorWs(streamId: String) = peer.error(streamId)

        fun refuseWs(streamId: String) = peer.refuse(streamId)

        fun peerOpenFrames(endpoint: String): List<JSONObject> =
            peer.receivedFrames.filter { it.optString("type") == "open" && it.optString("endpoint") == endpoint }

        fun pushQuestion(id: String, body: JSONObject) {
            peer.item(events, JSONObject().put("type", "waterfall").put("eventId", id)
                .put("agentId", "s").put("request", body).put("event", "user-questions/request"))
        }

        suspend fun take(endpoint: String): JSONObject = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val request = checkNotNull(server.takeRequest(5, TimeUnit.SECONDS))
            assertEquals("/mount/api/$endpoint", request.path)
            assertEquals("host.example:8443", request.getHeader("Host"))
            assertEquals("session=fixture", request.getHeader("Cookie"))
            val envelope = JSONObject(request.body.readUtf8())
            assertEquals(endpoint, envelope.getString("method"))
            envelope
        }

        fun reply(envelope: JSONObject, value: Any = true): JSONObject {
            val response = JSONObject().put("type", "server-response").put("rpcId", envelope.getString("rpcId"))
                .put("result", JSONObject().put("ok", true).put("value", value))
            server.enqueue(MockResponse().setBody(response.toString()))
            return envelope.getJSONObject("payload").getJSONObject("args")
        }

        override fun close() {
            owner.close()
            server.shutdown()
        }
    }

    private suspend fun pending(actions: SessionActions, id: String): PendingHostRequest = withTimeout(5_000) {
        actions.pending.first { requests -> requests.any { it.eventId == id } }.single { it.eventId == id }
    }

    @Test(timeout = 30_000) fun stageOnTheBoundMountAndSendOnlyTheReceipt() = runBlocking {
        Host().use { host ->
            host.connect("files")
            host.snapshot()
            val actions = checkNotNull(host.actions())
            val name = "笔记 + #1&2.txt"
            val bytes = byteArrayOf(1, 0, -1, 25)
            host.server.enqueue(MockResponse().setBody("""{"ok":true,"value":{"receiptId":"ticket"}}"""))
            val id = actions.commands.stageFile(name, bytes)
            assertEquals("ticket", id)
            val upload = checkNotNull(host.server.takeRequest(5, TimeUnit.SECONDS))
            assertEquals("POST", upload.method)
            assertEquals("session=fixture", upload.getHeader("Cookie"))
            assertEquals("host.example:8443", upload.getHeader("Host"))
            assertEquals("application/octet-stream", upload.getHeader("Content-Type"))
            val url = checkNotNull(upload.requestUrl)
            assertEquals("/mount/api/session/uploadFileBinary", url.encodedPath)
            assertEquals("s", url.queryParameter("sessionId"))
            assertEquals(name, url.queryParameter("name"))
            assertArrayEquals(bytes, upload.body.readByteArray())
            val submitted = async(start = CoroutineStart.UNDISPATCHED) {
                actions.commands.prompt("", fileReceiptIds = listOf(id), requestId = "send")
            }
            val body = host.reply(host.take("session/prompt")).getJSONObject("request")
            val part = body.getJSONArray("content").getJSONObject(0)
            assertEquals("file", part.getString("type"))
            assertEquals("ticket", part.getString("receiptId"))
            assertFalse(part.has("data"))
            assertEquals("send", submitted.await())
            host.open()
            assertTrue(runCatching { actions.commands.stageFile(name, bytes) }.exceptionOrNull() is RetiredSessionOperation)
            assertEquals(3, host.server.requestCount)
        }
    }

    @Test(timeout = 30_000) fun onlyAnExplicitMissingBinaryRoutePermitsInlineStaging() = runBlocking {
        Host().use { host ->
            host.connect("files")
            host.snapshot()
            val commands = checkNotNull(host.actions()).commands
            for (bad in listOf(
                MockResponse().setResponseCode(503).addHeader("Retry-After", "0"),
                MockResponse().setResponseCode(307).addHeader("Location", "/another"),
                MockResponse().setBody("""{"ok":false,"error":{"code":"refused"}}"""),
                MockResponse().setBody("""{"ok":true,"value":{"receiptId":42}}"""),
                MockResponse().setBody("""{"ok":true,"value":{"receiptId":" "}}"""),
                MockResponse().setBody("x".repeat(65537)),
            )) {
                host.server.enqueue(bad)
                assertTrue(runCatching { commands.stageFile("document", byteArrayOf(1)) }.exceptionOrNull() is DshException)
                val posted = checkNotNull(host.server.takeRequest(5, TimeUnit.SECONDS))
                assertEquals("/mount/api/session/uploadFileBinary", posted.requestUrl?.encodedPath)
            }
            host.server.enqueue(MockResponse().setResponseCode(404))
            val stage = async(start = CoroutineStart.UNDISPATCHED) { commands.stageFile("doc", byteArrayOf(1, 2, 3)) }
            checkNotNull(host.server.takeRequest(5, TimeUnit.SECONDS))
            val args = host.reply(host.take("fileUploads/upload"), JSONObject().put("receiptId", "legacy"))
            assertEquals("s", args.getString("agentId"))
            assertEquals("AQID", args.getJSONObject("request").getString("data"))
            assertEquals("doc", args.getJSONObject("request").getString("name"))
            assertEquals("legacy", stage.await())
            assertEquals(9, host.server.requestCount)
        }
    }

    @Test(timeout = 30_000) fun oneFollowPerSessionAndOneDispatchPerInFlightCommand() = runBlocking {
        Host().use { host ->
            host.connect("first")
            host.snapshot()
            val previous = checkNotNull(host.actions())
            host.open()
            val current = checkNotNull(host.actions())
            assertTrue(runCatching { previous.commands.cancel() }.exceptionOrNull() is RetiredSessionOperation)
            val send = async(start = CoroutineStart.UNDISPATCHED) {
                current.commands.prompt("test", requestId = "stable")
            }
            val posted = host.take("session/prompt")
            val duplicate = runCatching { current.commands.prompt("test", requestId = "stable") }
            assertTrue(duplicate.exceptionOrNull() is DshProtocolException)
            val body = host.reply(posted).getJSONObject("request")
            assertEquals("stable", body.getString("requestId"))
            assertEquals("s", body.getString("sessionId"))
            assertEquals("stable", send.await())
            val cancel = async(start = CoroutineStart.UNDISPATCHED) { current.commands.cancel() }
            val stop = host.take("session/cancel")
            assertTrue(runCatching { current.commands.cancel() }.exceptionOrNull() is DshProtocolException)
            host.reply(stop)
            cancel.await()
            assertEquals(1, host.owner.stats()["subscriptions"])
            assertEquals(1, host.owner.stats()["connections"])
            assertEquals(3, host.server.requestCount)
        }
    }

    @Test(timeout = 30_000) fun onlyCurrentRedeliveryCanAnswerAndOnlyOnce() = runBlocking {
        Host().use { host ->
            host.connect("before")
            host.request("other", session = "neighbor")
            host.request("a")
            host.snapshot()
            val old = checkNotNull(host.actions())
            val stale = pending(old, "a")
            assertEquals(1, old.pending.value.size)
            host.connect("after", binding = null)
            assertTrue(old.pending.value.isEmpty())
            host.request("a")
            host.request("a")
            host.snapshot()
            val current = checkNotNull(host.actions())
            val approval = pending(current, "a")
            assertTrue(runCatching { old.respond(stale, HostOutcome.AllowOnce) }.isFailure)
            assertTrue(runCatching { current.respond(stale, HostOutcome.AllowOnce) }.isFailure)
            val reply = async(start = CoroutineStart.UNDISPATCHED) { current.respond(approval, HostOutcome.Reject) }
            val posted = host.take("\$events/result")
            assertTrue(runCatching { current.respond(approval, HostOutcome.AllowOnce) }.isFailure)
            val args = host.reply(posted)
            assertEquals("after", args.getString("clientId"))
            assertEquals("a", args.getString("eventId"))
            assertEquals("rejected", args.getJSONObject("outcome").getString("value"))
            reply.await()
            assertTrue(current.pending.value.isEmpty())
            assertEquals(3, host.server.requestCount)
        }
    }

    @Test(timeout = 30_000) fun explicitFailureRestoresANewTicketUnlessCancelledWhileInFlight(): Unit = runBlocking {
        Host().use { host ->
            host.connect("client")
            host.snapshot()
            val actions = checkNotNull(host.actions())
            host.request("a")
            val first = pending(actions, "a")
            suspend fun refuse(ticket: PendingHostRequest, cancel: Boolean) {
                val operation = async(start = CoroutineStart.UNDISPATCHED) {
                    runCatching { actions.respond(ticket, HostOutcome.AllowOnce) }.exceptionOrNull()
                }
                val request = host.take("\$events/result")
                if (cancel) {
                    host.cancel("a")
                    host.request("barrier")
                    pending(actions, "barrier")
                }
                val response = JSONObject().put("type", "server-response").put("rpcId", request.getString("rpcId"))
                    .put("result", JSONObject().put("ok", false).put("error", JSONObject().put("code", "refused")))
                host.server.enqueue(MockResponse().setBody(response.toString()))
                assertTrue(operation.await() is DshRemoteException)
            }
            refuse(first, false)
            val replacement = pending(actions, "a")
            assertNotSame(first, replacement)
            assertTrue(runCatching { actions.respond(first, HostOutcome.AllowOnce) }.isFailure)
            assertEquals(2, host.server.requestCount)
            refuse(replacement, true)
            assertEquals(listOf("barrier"), actions.pending.value.map { it.eventId })
            assertEquals(3, host.server.requestCount)
        }
    }

    @Test(timeout = 30_000) fun firstEditHoldsOnlyWhilePendingAndRefusalPermitsNextEdit(): Unit = runBlocking {
        Host().use { host ->
            host.connect("client")
            host.snapshot()
            val actions = checkNotNull(host.actions())
            host.request("q", question = true, deadline = true)
            val ticket = pending(actions, "q")
            for (confirmed in listOf(false, true)) {
                val attempt = async(start = CoroutineStart.UNDISPATCHED) { actions.holdQuestion(ticket) }
                val request = host.take("userQuestions/holdTimeout")
                assertFalse(actions.holdQuestion(ticket))
                val args = host.reply(request, confirmed)
                assertEquals("s", args.getString("agentId"))
                assertEquals("deadline-1", args.getString("id"))
                assertEquals(confirmed, attempt.await())
                assertSame(ticket, actions.pending.value.single())
            }
            assertFalse(actions.holdQuestion(ticket))
            host.cancel("q")
            withTimeout(5_000) { actions.pending.first { it.isEmpty() } }
            assertFalse(actions.holdQuestion(ticket))
            assertEquals(3, host.server.requestCount)
        }
    }

    @Test(timeout = 30_000) fun cancelledQuestionsAndAnswersFromAnotherRequestCannotBeReused() = runBlocking {
        Host().use { host ->
            host.connect("client")
            host.snapshot()
            val actions = checkNotNull(host.actions())
            host.request("q1", question = true)
            val original = pending(actions, "q1")
            fun answers(ticket: PendingHostRequest) = HostOutcome.Answers.of(
                (ticket.event as UserQuestionRequestedEvent).request, listOf(QuestionAnswer("q", custom = "ok")),
            )
            val stale = answers(original)
            host.cancel("q1")
            host.request("q2", question = true)
            val second = pending(actions, "q2")
            assertTrue(runCatching { actions.respond(original, stale) }.isFailure)
            assertTrue(runCatching { actions.respond(second, stale) }.isFailure)
            assertTrue(runCatching { actions.respond(second, HostOutcome.AllowOnce) }.isFailure)
            val reply = async(start = CoroutineStart.UNDISPATCHED) { actions.respond(second, answers(second)) }
            val args = host.reply(host.take("\$events/result"))
            assertEquals("q2", args.getString("eventId"))
            assertEquals("ok", args.getJSONObject("outcome").getJSONObject("value")
                .getJSONArray("answers").getJSONObject(0).getString("custom"))
            reply.await()
            assertEquals(2, host.server.requestCount)
        }
    }

    @Test(timeout = 30_000) fun sameUrlNewBindingRetiresLatePromptAndDoesNotReplayIt() = runBlocking {
        Host().use { host ->
            host.connect("old")
            host.snapshot()
            val old = checkNotNull(host.actions())
            val late = async(start = CoroutineStart.UNDISPATCHED) {
                runCatching { old.commands.prompt("one", requestId = "id") }
            }
            val request = host.take("session/prompt")
            // Resume on the blocked runBlocking dispatcher only after replacing the binding.
            host.reply(request)
            host.connect("new", binding = 2)
            host.snapshot()
            assertTrue(late.await().exceptionOrNull() is RetiredSessionOperation)
            assertTrue(runCatching { old.commands.cancel() }.exceptionOrNull() is RetiredSessionOperation)
            assertEquals(3, host.server.requestCount)
        }
    }

    @Test(timeout = 30_000) fun editAtWindowBoundaryUsesCurrentReaderAndNeverSendsToTheSource() = runBlocking {
        Host().use { host ->
            host.connect("client")
            fun record(seq: Int, kind: String, data: JSONObject) = JSONObject().put("event",
                JSONObject().put("seq", seq).put("time", 123L).put("type", kind).put("data", data))
            val prompt = record(5, "user/message", JSONObject().put("source", JSONObject().put("kind", "user")))
            host.snapshot(seq = 5, records = JSONArray().put(prompt))
            val actions = checkNotNull(host.actions())
            val fork = async(start = CoroutineStart.UNDISPATCHED) { host.owner.forkFrom(actions, 5) }
            val earlier = JSONArray().put(record(3, "session/title", JSONObject().put("title", "Old")))
                .put(record(4, "turn/start", JSONObject().put("turn", 2)))
            val page = host.reply(host.take("session/events"), JSONObject().put("records", earlier).put("hasMore", true))
            assertEquals(4, page.getJSONObject("request").getInt("throughSeq"))
            val cut = host.reply(host.take("session/fork"), JSONObject().put("sessionId", "child"))
            assertEquals(3, cut.getJSONObject("request").getInt("atSeq"))
            host.reply(host.take("session/projections"), JSONObject().put("values", JSONObject()))
            assertEquals(ForkOutcome("child"), fork.await())
            assertEquals(4, host.server.requestCount)
        }
    }

    @Test(timeout = 30_000) fun snapshotRouteAndForegroundFenceEveryDispatch() = runBlocking {
        Host().use { host ->
            host.connect("child")
            host.snapshot(origin = "subagent")
            assertNull(host.actions())
            host.connect("main", binding = 2)
            host.snapshot()
            val active = checkNotNull(host.actions())
            host.eligible = false
            assertTrue(runCatching { active.commands.cancel() }.exceptionOrNull() is RetiredSessionOperation)
            host.eligible = true
            host.owner.background(host.life)
            assertNull(host.actions())
            assertTrue(runCatching { active.commands.prompt("late") }.exceptionOrNull() is RetiredSessionOperation)
            assertEquals(2, host.server.requestCount)
        }
    }

    private class TimeoutEvents {
        val queue = java.util.concurrent.LinkedBlockingQueue<String>()
        val listener = object : QuestionTimeoutListener {
            override fun onRemaining(remainingMs: Long) { queue.offer("ms:$remainingMs") }
            override fun onHeld() { queue.offer("held") }
            override fun onEnd() { queue.offer("end") }
            override fun onError() { queue.offer("error") }
        }

        suspend fun take(): String = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            checkNotNull(queue.poll(5, TimeUnit.SECONDS)) { "missing timeout event" }
        }

        suspend fun pollBriefly(): String? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            queue.poll(200, TimeUnit.MILLISECONDS)
        }
    }

    private fun timedQuestions(callIds: List<Pair<String, String>>): JSONArray = JSONArray().apply {
        for ((id, text) in callIds) put(JSONObject().put("id", id).put("question", text)
            .put("options", JSONArray().put(JSONObject().put("label", "A")).put(JSONObject().put("label", "B"))))
    }

    @Test(timeout = 30_000) fun watchTimeoutSharesMuxDropsClosedStreamFramesAndNeverRejectsLocally() = runBlocking {
        Host().use { host ->
            host.connect("client")
            host.snapshot()
            val actions = checkNotNull(host.actions())

            host.pushQuestion("q1", JSONObject().put("questions", timedQuestions(listOf("q1" to "One?")))
                .put("timeout", JSONObject().put("id", "to-1")))
            val ticket1 = pending(actions, "q1")
            val first = TimeoutEvents()
            checkNotNull(actions.watchQuestionTimeout(ticket1, first.listener))

            val controlOpen = host.nextWs()
            assertEquals("session/control", controlOpen.getString("endpoint"))
            val controlArgs = controlOpen.getJSONObject("payload").getJSONObject("args")
            assertEquals(0, controlArgs.length())
            val watchOpen = host.nextWs()
            assertEquals("userQuestions/watchTimeout", watchOpen.getString("endpoint"))
            val watchId = watchOpen.getString("streamId")
            val watchArgs = watchOpen.getJSONObject("payload").getJSONObject("args")
            assertEquals(2, watchArgs.length())
            assertEquals("s", watchArgs.getString("agentId"))
            assertEquals("to-1", watchArgs.getString("id"))
            assertEquals(1, host.server.requestCount)

            host.sendWs(watchId, JSONObject().put("remainingMs", 5_000))
            assertEquals("ms:5000", first.take())
            // Malformed negative remainingMs fails the stream without touching the socket.
            host.sendWs(watchId, JSONObject().put("remainingMs", -1))
            assertEquals("error", first.take())
            val cancelFrame = host.nextWs()
            assertEquals("cancel", cancelFrame.getString("type"))
            assertEquals(watchId, cancelFrame.getString("streamId"))
            host.sendWs(watchId, JSONObject().put("remainingMs", 4_000))
            assertEquals(null, first.pollBriefly())
            assertEquals(1, host.server.requestCount)

            // A stream error on watchTimeout leaves $events and session/follow intact.
            host.pushQuestion("q4", JSONObject().put("questions", timedQuestions(listOf("q1" to "Four?")))
                .put("timeout", JSONObject().put("id", "to-4")))
            val ticket4 = pending(actions, "q4")
            val fourth = TimeoutEvents()
            checkNotNull(actions.watchQuestionTimeout(ticket4, fourth.listener))
            val watch4 = host.nextWs()
            assertEquals("userQuestions/watchTimeout", watch4.getString("endpoint"))
            host.errorWs(watch4.getString("streamId"))
            assertEquals("error", fourth.take())
            host.request("after-error", question = true)
            assertEquals("after-error", pending(actions, "after-error").eventId)
            assertSame(actions, host.actions())
            assertEquals(1, host.server.requestCount)

            // Normal end never reopens and never sends a cancel or local timeout rejection.
            host.pushQuestion("q2", JSONObject().put("questions", timedQuestions(listOf("q1" to "Two?")))
                .put("timeout", JSONObject().put("id", "to-2")))
            val ticket2 = pending(actions, "q2")
            val second = TimeoutEvents()
            checkNotNull(actions.watchQuestionTimeout(ticket2, second.listener))
            val watch2 = host.nextWs()
            assertEquals("userQuestions/watchTimeout", watch2.getString("endpoint"))
            host.sendWs(watch2.getString("streamId"), JSONObject().put("remainingMs", 2_500))
            assertEquals("ms:2500", second.take())
            host.endWs(watch2.getString("streamId"))
            assertEquals("end", second.take())
            host.sendWs(watch2.getString("streamId"), JSONObject().put("remainingMs", 100))
            assertEquals(null, second.pollBriefly())

            // Host cancelling the request closes the observer stream and drops the ticket.
            host.pushQuestion("q3", JSONObject().put("questions", timedQuestions(listOf("q1" to "Three?")))
                .put("timeout", JSONObject().put("id", "to-3")))
            val ticket3 = pending(actions, "q3")
            checkNotNull(actions.watchQuestionTimeout(ticket3, TimeoutEvents().listener))
            val watch3 = host.nextWs()
            assertEquals("userQuestions/watchTimeout", watch3.getString("endpoint"))
            host.cancel("q3")
            val cancel3 = host.nextWs()
            assertEquals("cancel", cancel3.getString("type"))
            assertEquals(watch3.getString("streamId"), cancel3.getString("streamId"))
            withTimeout(5_000) { actions.pending.first { list -> list.none { it.eventId == "q3" } } }
            assertEquals(1, host.server.requestCount)
        }
    }

    @Test(timeout = 30_000) fun explicitPauseHoldRetriesAfterRefusalAndNeverHoldsTimedToolWaits() = runBlocking {
        Host().use { host ->
            host.connect("client")
            host.snapshot()
            val actions = checkNotNull(host.actions())

            host.pushQuestion("wait-q", JSONObject().put("questions", timedQuestions(listOf("q1" to "Timed?")))
                .put("timeout", JSONObject().put("id", "do-not-hold-a-tool-wait"))
                .put("wait", JSONObject().put("callId", "tool-call-1").put("timed", true)))
            val waitTicket = pending(actions, "wait-q")
            assertFalse(actions.holdQuestionTimeout(waitTicket))
            assertNull(actions.watchQuestionTimeout(waitTicket, TimeoutEvents().listener))
            host.pushQuestion("blank-q", JSONObject().put("questions", timedQuestions(listOf("q1" to "Blank?")))
                .put("timeout", JSONObject().put("id", "   ")))
            val blankTicket = pending(actions, "blank-q")
            assertFalse(actions.holdQuestionTimeout(blankTicket))
            assertNull(actions.watchQuestionTimeout(blankTicket, TimeoutEvents().listener))
            assertEquals(1, host.server.requestCount)

            host.pushQuestion("b-q", JSONObject().put("questions", timedQuestions(listOf("q1" to "Blocking?")))
                .put("timeout", JSONObject().put("id", "to-hold")))
            val ticket = pending(actions, "b-q")
            val first = async(start = CoroutineStart.UNDISPATCHED) { actions.holdQuestionTimeout(ticket) }
            val req1 = host.take("userQuestions/holdTimeout")
            host.server.enqueue(MockResponse().setBody(JSONObject().put("type", "server-response")
                .put("rpcId", req1.getString("rpcId"))
                .put("result", JSONObject().put("ok", false)
                    .put("error", JSONObject().put("code", "userQuestions/refused"))).toString()))
            assertFalse(first.await())

            // Refusal permits the next gesture to retry.
            val second = async(start = CoroutineStart.UNDISPATCHED) { actions.holdQuestionTimeout(ticket) }
            val req2 = host.take("userQuestions/holdTimeout")
            val args2 = host.reply(req2, value = true)
            assertEquals("s", args2.getString("agentId"))
            assertEquals("to-hold", args2.getString("id"))
            assertTrue(second.await())

            // Confirmed hold is not repeated; subsequent calls short-circuit without HTTP.
            assertFalse(actions.holdQuestionTimeout(ticket))
            assertEquals(3, host.server.requestCount)
            assertTrue(host.peerOpenFrames("userQuestions/watchTimeout").isEmpty())
        }
    }

    @Test(timeout = 30_000) fun continuedProjectionAnswersViaCallIdAndRetiresWithBinding() = runBlocking {
        Host().use { host ->
            host.connect("client")
            host.snapshot()
            val actions = checkNotNull(host.actions())
            val controlId = host.nextWs().getString("streamId")

            fun continuedItem(callId: String, questionId: String) = JSONObject()
                .put("callId", callId).put("state", "continued")
                .put("questions", JSONArray().put(JSONObject().put("id", questionId).put("question", "Pick?")
                    .put("options", JSONArray().put(JSONObject().put("label", "A")).put(JSONObject().put("label", "B")))))

            fun openItem(callId: String) = JSONObject()
                .put("callId", callId).put("state", "open")
                .put("questions", timedQuestions(listOf("q1" to "Open?")))

            fun userQuestionsView(active: JSONArray) = JSONObject().put("active", active).put("settled", JSONArray())

            host.sendWs(controlId, JSONObject().put("type", "baseline").put("value", JSONObject()
                .put("projections", JSONObject().put("s", JSONObject().put("asOfSeq", 10)
                    .put("values", JSONObject().put("userQuestions",
                        userQuestionsView(JSONArray().put(openItem("c-open")).put(continuedItem("c-cont", "q1")))))))))

            val firstList = withTimeout(5_000) { actions.continuedQuestions.first { it.isNotEmpty() } }
            assertEquals(listOf("c-cont"), firstList.map { it.callId })

            // Batched changes update and stale seq cannot overwrite newer state.
            host.sendWs(controlId, JSONObject().put("type", "projection").put("sessionId", "s").put("seq", 11)
                .put("changes", JSONArray().put(JSONObject().put("key", "userQuestions")
                    .put("val", userQuestionsView(JSONArray().put(continuedItem("c-cont", "q1"))
                        .put(continuedItem("c-two", "q1")))))))
            withTimeout(5_000) { actions.continuedQuestions.first { it.size == 2 } }
            host.sendWs(controlId, JSONObject().put("type", "projection").put("sessionId", "s").put("seq", 10)
                .put("changes", JSONArray().put(JSONObject().put("key", "userQuestions")
                    .put("val", userQuestionsView(JSONArray())))))
            kotlinx.coroutines.delay(100)
            assertEquals(listOf("c-cont", "c-two"), actions.continuedQuestions.value.map { it.callId })

            val q = actions.continuedQuestions.value.first { it.callId == "c-cont" }
            val answersA = listOf(QuestionAnswer("q1", listOf("A")))
            assertTrue(runCatching { actions.answerContinued(q, listOf(QuestionAnswer("wrong", listOf("A")))) }
                .exceptionOrNull() is IllegalArgumentException)
            assertTrue(runCatching { actions.answerContinued(q, listOf(QuestionAnswer("q1", listOf("Z")))) }
                .exceptionOrNull() is IllegalArgumentException)
            assertTrue(runCatching {
                actions.answerContinued(ContinuedQuestion("other", q.callId, q.questions), answersA)
            }.exceptionOrNull() is IllegalArgumentException)
            assertEquals(1, host.server.requestCount)

            val call = async(start = CoroutineStart.UNDISPATCHED) {
                runCatching { actions.answerContinued(q, answersA) }
            }
            val posted = host.take("userQuestions/answer")
            val args = posted.getJSONObject("payload").getJSONObject("args")
            assertEquals(3, args.length())
            assertEquals("s", args.getString("agentId"))
            assertEquals("c-cont", args.getString("callId"))
            val batch = args.getJSONObject("answer").getJSONArray("answers")
            assertEquals(1, batch.length())
            assertEquals("q1", batch.getJSONObject(0).getString("id"))
            assertEquals("A", batch.getJSONObject(0).getJSONArray("selected").getString(0))

            // Concurrent double submit for the same callId never dispatches twice.
            val duplicate = runCatching { actions.answerContinued(q, listOf(QuestionAnswer("q1", listOf("B")))) }
            assertTrue(duplicate.exceptionOrNull() is DshProtocolException)
            host.reply(posted, value = true)
            assertEquals(true, call.await().getOrThrow())

            val customCall = async(start = CoroutineStart.UNDISPATCHED) {
                actions.answerContinued(q, listOf(QuestionAnswer("q1", custom = "later reply")))
            }
            val posted2 = host.take("userQuestions/answer")
            val customAnswers = host.reply(posted2, value = false)
                .getJSONObject("answer").getJSONArray("answers")
            assertEquals("later reply", customAnswers.getJSONObject(0).getString("custom"))
            assertFalse(customCall.await())

            // A new prompt with the same callId, question id and options must not inherit a reply.
            val changed = continuedItem("c-cont", "q1")
            changed.getJSONArray("questions").getJSONObject(0).put("question", "Different prompt?")
            host.sendWs(controlId, JSONObject().put("type", "projection").put("sessionId", "s").put("seq", 12)
                .put("changes", JSONArray().put(JSONObject().put("key", "userQuestions")
                    .put("val", userQuestionsView(JSONArray().put(changed))))))
            val replacement = withTimeout(5_000) {
                actions.continuedQuestions.first { it.singleOrNull()?.questions?.first()?.question == "Different prompt?" }.single()
            }
            val beforeStaleReply = host.server.requestCount
            assertTrue(runCatching { actions.answerContinued(q, answersA) }.exceptionOrNull() is RetiredSessionOperation)
            assertEquals(beforeStaleReply, host.server.requestCount)
            val fresh = async(start = CoroutineStart.UNDISPATCHED) { actions.answerContinued(replacement, answersA) }
            host.reply(host.take("userQuestions/answer"))
            assertTrue(fresh.await())

            // Waterfall tickets are untouched by continued replies.
            host.request("wf-live", question = true)
            pending(actions, "wf-live")
            assertTrue(actions.pending.value.any { it.eventId == "wf-live" })

            val before = host.server.requestCount
            host.connect("client-2", binding = 2)
            assertTrue(actions.continuedQuestions.value.isEmpty())
            assertTrue(runCatching { actions.answerContinued(q, answersA) }.exceptionOrNull() is RetiredSessionOperation)
            assertEquals(before + 1, host.server.requestCount)
            host.snapshot()
            assertNotSame(actions, host.actions())
        }
    }

    private fun route(model: String) = JSONObject().put("provider", "fixture").put("model", model)

    private fun modelBlock(seq: Int, value: Any) = JSONObject().put("asOfSeq", seq)
        .put("values", JSONObject().put("modelSelection", value).put("agentPreset", "loaded"))

    private fun modelBaseline(seq: Int, value: Any) = JSONObject().put("type", "baseline")
        .put("value", JSONObject().put("projections", JSONObject().put("s", modelBlock(seq, value))))

    private fun modelDelta(seq: Int, value: Any) = JSONObject()
        .put("type", "projection").put("sessionId", "s").put("seq", seq)
        .put("changes", JSONArray().put(JSONObject().put("key", "modelSelection").put("val", value)))

    @Test(timeout = 15_000) fun reopenedChatUsesNextModelAndOnlyModelFramesAdvanceItsSequence(): Unit = runBlocking {
        Host().use { host ->
            host.connect("client")
            val last = JSONObject().put("lastUsed", route("A1"))
            val next = JSONObject().put("lastUsed", route("A1")).put("next", route("B1").put("reasoningEffort", "high"))
            host.snapshot(seq = 10, projections = modelBlock(10, next))
            val actions = checkNotNull(host.actions())
            val shown = checkNotNull(actions.currentModel.value)
            assertEquals(SessionModelSnapshot(10, ModelSelection("fixture", "B1", "high")), shown)
            val stream = host.nextWs().getString("streamId")
            host.sendWs(stream, modelBaseline(8, last))
            actions.preset.first { it?.id == "loaded" }
            assertSame(shown, actions.currentModel.value)
            fun delta(seq: Int, key: String, value: Any) = host.sendWs(stream, JSONObject()
                .put("type", "projection").put("sessionId", "s").put("seq", seq).put("key", key).put("value", value))
            host.sendWs(stream, modelDelta(11, last).put("sessionId", "other"))
            host.sendWs(stream, modelDelta(9, last))
            delta(12, "title", "Renamed")
            delta(13, "agentPreset", "barrier")
            actions.preset.first { it?.id == "barrier" }
            // A non-model projection must not make a stale choice look newer than a local receipt.
            assertSame(shown, actions.currentModel.value)
            host.sendWs(stream, modelDelta(11, JSONObject().put("next", route("B2"))))
            val changed = actions.currentModel.first { it?.asOfSeq == 11 }
            assertEquals(ModelSelection("fixture", "B2"), changed?.selection)
            host.sendWs(stream, modelDelta(11, last))
            host.sendWs(stream, modelDelta(14, JSONObject().put("next", "bad")))
            delta(15, "agentPreset", "done")
            actions.preset.first { it?.id == "done" }
            assertSame(changed, actions.currentModel.value)
            delta(16, "modelSelection", JSONObject().put("next", JSONObject.NULL).put("lastUsed", route("A2")))
            assertEquals("A2", actions.currentModel.first { it?.asOfSeq == 16 }?.selection?.model)
            host.sendWs(stream, modelDelta(17, JSONObject().put("lastUsed", JSONObject.NULL).put("next", JSONObject.NULL)))
            assertNull(actions.currentModel.first { it?.asOfSeq == 17 }?.selection)
            assertEquals(1, host.peerOpenFrames("session/control").size)
            assertEquals(1, host.peerOpenFrames("session/follow").size)
            assertEquals(1, host.server.requestCount)
        }
    }

    @Test(timeout = 15_000) fun modelSnapshotBelongsToItsControlGenerationAndRegistration(): Unit = runBlocking {
        Host(controlRetryBaseMs = 30).use { host ->
            host.connect("client")
            val stream = host.nextWs().getString("streamId")
            val saved = JSONObject().put("next", route("saved"))
            host.sendWs(stream, modelBaseline(20, saved))
            host.snapshot(seq = 2, projections = modelBlock(2, JSONObject().put("lastUsed", route("older"))))
            val old = checkNotNull(host.actions())
            assertEquals("saved", old.currentModel.value?.selection?.model)
            host.open()
            assertNull(old.currentModel.value)
            val active = checkNotNull(host.actions())
            assertNotSame(old, active)
            assertEquals("saved", active.currentModel.value?.selection?.model)
            host.errorWs(stream)
            val replacement = host.nextWs().getString("streamId")
            host.sendWs(replacement, modelDelta(40, saved))
            host.sendWs(replacement, modelBaseline(4, JSONObject().put("next", route("current"))))
            assertEquals("current", active.currentModel.first { it?.asOfSeq == 4 }?.selection?.model)
            host.sendWs(stream, modelDelta(30, saved))
            host.sendWs(replacement, modelDelta(5, JSONObject.NULL))
            assertEquals(SessionModelSnapshot(5, null), active.currentModel.first { it?.asOfSeq == 5 })
            host.connect("client", binding = 2)
            assertNull(active.currentModel.value)
            host.snapshot()
            assertNull(checkNotNull(host.actions()).currentModel.value)
        }
    }

    @Test(timeout = 15_000) fun aSessionPresetRequiresANonBlankControlGrantAndIsNotOptimisticallySelected(): Unit = runBlocking {
        Host().use { host ->
            host.connect("client")
            host.snapshot()
            val actions = checkNotNull(host.actions())
            val stream = host.nextWs().getString("streamId")
            val values = JSONObject().put("agentPreset", "standard").put("agentPresetSelectable", true)
                .put("sessionListMetadata", JSONObject().put("blank", true))
            host.sendWs(stream, JSONObject().put("type", "baseline").put("value", JSONObject().put("projections",
                JSONObject().put("s", JSONObject().put("asOfSeq", 5).put("values", values)))))
            val blank = checkNotNull(actions.preset.first { it != null })
            assertFalse(blank.selectable)
            assertTrue(runCatching { actions.selectPreset(blank, "chat") }.isFailure)
            fun delta(seq: Int, key: String, value: Any) = host.sendWs(stream, JSONObject().put("type", "projection")
                .put("sessionId", "s").put("seq", seq).put("key", key).put("value", value))
            delta(6, "sessionListMetadata", JSONObject().put("blank", false))
            val allowed = checkNotNull(actions.preset.first { it?.selectable == true })
            val job = async(start = CoroutineStart.UNDISPATCHED) { actions.selectPreset(allowed, "chat") }
            val args = host.reply(host.take("agentPresets/select"), "chat")
            job.await()
            assertEquals("s", args.getString("agentId"))
            assertEquals("chat", args.getString("agentPreset"))
            assertEquals("standard", actions.preset.value?.id)
            delta(7, "agentPreset", "chat")
            val changed = checkNotNull(actions.preset.first { it?.id == "chat" })
            assertTrue(runCatching { actions.selectPreset(allowed, "minimal") }.isFailure)
            host.errorWs(stream)
            actions.preset.first { it == null }
            assertTrue(runCatching { actions.selectPreset(changed, "minimal") }.isFailure)
        }
    }

    @Test(timeout = 30_000) fun sessionControlErrorAndEndClearCutAndReopenWithBackoffOnSameSocket() = runBlocking {
        Host(controlRetryBaseMs = 600L).use { host ->
            host.connect("client")
            host.snapshot()
            val actions = checkNotNull(host.actions())
            val connections = host.owner.stats()["connections"]

            fun continuedItem(callId: String) = JSONObject()
                .put("callId", callId).put("state", "continued")
                .put("questions", JSONArray().put(JSONObject().put("id", "q1").put("question", "Pick?")
                    .put("options", JSONArray().put(JSONObject().put("label", "A")).put(JSONObject().put("label", "B")))))

            fun view(vararg ids: String) = JSONObject()
                .put("active", JSONArray().apply { ids.forEach { put(continuedItem(it)) } })
                .put("settled", JSONArray())

            fun baseline(seq: Int, vararg ids: String) = JSONObject()
                .put("type", "baseline")
                .put("value", JSONObject().put("projections", JSONObject().put("s",
                    JSONObject().put("asOfSeq", seq).put("values", JSONObject().put("userQuestions", view(*ids))))))

            fun delta(seq: Int, vararg ids: String) = JSONObject()
                .put("type", "projection").put("sessionId", "s").put("seq", seq)
                .put("changes", JSONArray().put(JSONObject().put("key", "userQuestions").put("val", view(*ids))))

            val open1 = host.nextWs()
            assertEquals("session/control", open1.getString("endpoint"))
            assertEquals(0, open1.getJSONObject("payload").getJSONObject("args").length())
            val control1 = open1.getString("streamId")
            assertEquals(1, host.peerOpenFrames("session/control").size)

            host.sendWs(control1, baseline(10, "c-old"))
            host.sendWs(control1, delta(11, "c-old", "c-delta"))
            withTimeout(5_000) {
                actions.continuedQuestions.first { list -> list.map { it.callId } == listOf("c-old", "c-delta") }
            }

            // Ordinary stream error detaches and clears the cut, then backs off before reopening.
            host.errorWs(control1)
            withTimeout(5_000) { actions.continuedQuestions.first { it.isEmpty() } }
            host.sendWs(control1, delta(12, "c-zombie")) // late frame on the dead stream is ignored
            val afterCutLoss = System.nanoTime()
            val open2 = host.nextWs()
            val backoffMs = (System.nanoTime() - afterCutLoss) / 1_000_000L
            assertTrue("control retry must wait backoff, was ${backoffMs}ms", backoffMs >= 400L)
            assertEquals("session/control", open2.getString("endpoint"))
            val control2 = open2.getString("streamId")
            assertNotEquals(control1, control2)
            assertEquals(2, host.peerOpenFrames("session/control").size)
            assertEquals(1, host.peerOpenFrames("session/follow").size)
            assertEquals(connections, host.owner.stats()["connections"])
            assertSame(actions, host.actions())

            // A pre-baseline delta on the new stream cannot seed or block the fresh cut.
            host.sendWs(control2, delta(12, "c-zombie"))
            kotlinx.coroutines.delay(150)
            assertTrue(actions.continuedQuestions.value.isEmpty())

            // Fresh baseline has a lower asOfSeq than the old cut (5 < 10) and still replaces it.
            host.sendWs(control2, baseline(5, "c-new"))
            withTimeout(5_000) {
                actions.continuedQuestions.first { list -> list.map { it.callId } == listOf("c-new") }
            }

            // Normal `end` is also retryable on the same socket and clears its cut before reseeding.
            host.endWs(control2)
            withTimeout(5_000) { actions.continuedQuestions.first { it.isEmpty() } }
            val open3 = host.nextWs()
            assertEquals("session/control", open3.getString("endpoint"))
            val control3 = open3.getString("streamId")
            assertNotEquals(control2, control3)
            assertEquals(3, host.peerOpenFrames("session/control").size)
            assertEquals(1, host.peerOpenFrames("session/follow").size)
            assertEquals(connections, host.owner.stats()["connections"])
            assertEquals(1, host.server.requestCount) // no HTTP seed/retry and no new socket

            host.sendWs(control3, baseline(6, "c-final"))
            withTimeout(5_000) {
                actions.continuedQuestions.first { list -> list.map { it.callId } == listOf("c-final") }
            }

            // Permanent refusal clears the cut but must not hot-loop the control stream.
            host.refuseWs(control3)
            withTimeout(5_000) { actions.continuedQuestions.first { it.isEmpty() } }
            kotlinx.coroutines.delay(700)
            assertEquals(3, host.peerOpenFrames("session/control").size)
            assertEquals(1, host.peerOpenFrames("session/follow").size)
            assertSame(actions, host.actions())

            // Waterfall interactions on the same connection survive control stream retries.
            host.pushQuestion("wf-after-control", JSONObject().put("questions", JSONArray().put(
                JSONObject().put("id", "q").put("question", "Still alive?"))))
            pending(actions, "wf-after-control")
            assertSame(actions, host.actions())

            // Switching binding/socket cancels control retries; no leftover retry duplicates the new open.
            host.connect("client-2", binding = 2)
            val socket2Control = host.nextWs()
            assertEquals("session/control", socket2Control.getString("endpoint"))
            kotlinx.coroutines.delay(700)
            assertEquals(1, host.peerOpenFrames("session/control").size)
            assertEquals(1, host.peerOpenFrames("session/follow").size)
        }
    }

    private fun timedWait(callId: String?, timed: Boolean? = true): JSONObject = JSONObject()
        .put("questions", timedQuestions(listOf("q1" to "Wait?")))
        .put("wait", JSONObject().apply {
            if (callId != null) put("callId", callId)
            if (timed != null) put("timed", timed)
        })

    /** Consumes the next client frame, which must open a claim for exactly [callId]. Returns its streamId. */
    private suspend fun claimOpen(host: Host, callId: String): String {
        val frame = host.nextWs()
        assertEquals("open", frame.getString("type"))
        assertEquals("userQuestions/attachWait", frame.getString("endpoint"))
        val args = frame.getJSONObject("payload").getJSONObject("args")
        assertEquals(2, args.length())
        assertEquals("s", args.getString("agentId"))
        assertEquals(callId, args.getString("callId"))
        return frame.getString("streamId")
    }

    private suspend fun assertCancelled(host: Host, streamId: String) {
        val frame = host.nextWs()
        assertEquals("cancel", frame.getString("type"))
        assertEquals(streamId, frame.getString("streamId"))
    }

    private fun remaining(ms: Any): JSONObject = JSONObject().put("remainingMs", ms)

    @Test(timeout = 30_000) fun claimQuestionWaitHoldsOneStreamPerTicketAndCanBeReclaimedAfterRelease() = runBlocking {
        Host().use { host ->
            host.connect("client")
            host.snapshot()
            val actions = checkNotNull(host.actions())
            assertEquals("session/control", host.nextWs().getString("endpoint"))
            val connections = host.owner.stats()["connections"]

            host.pushQuestion("wait-q", timedWait("call-1"))
            val ticket = pending(actions, "wait-q")
            val first = TimeoutEvents()
            val firstClaim = checkNotNull(actions.claimQuestionWait(ticket, first.listener))
            val firstId = claimOpen(host, "call-1")
            assertNull(actions.claimQuestionWait(ticket, TimeoutEvents().listener))

            host.sendWs(firstId, remaining(5_000))
            assertEquals("ms:5000", first.take())
            // An exhausted countdown is only reported: the Host ends the wait, the client never rejects.
            host.sendWs(firstId, remaining(0))
            assertEquals("ms:0", first.take())
            assertSame(ticket, actions.pending.value.single())

            // The next frame is the cancel, so the refused duplicate above sent nothing.
            firstClaim.close()
            assertCancelled(host, firstId)
            val second = TimeoutEvents()
            checkNotNull(actions.claimQuestionWait(ticket, second.listener))
            val secondId = claimOpen(host, "call-1")
            assertNotEquals(firstId, secondId)

            // Closing the released handle again must not release its successor.
            firstClaim.close()
            assertNull(actions.claimQuestionWait(ticket, TimeoutEvents().listener))
            host.sendWs(firstId, remaining(4_000))
            host.endWs(firstId)
            host.errorWs(firstId)
            host.sendWs(secondId, remaining(3_000))
            // Frames are ordered, so the late ones have been processed once this one arrives.
            assertEquals("ms:3000", second.take())
            assertNull(first.pollBriefly())

            // A timed tool wait is never held or observed as a blocking deadline.
            assertFalse(actions.holdQuestionTimeout(ticket))
            assertNull(actions.watchQuestionTimeout(ticket, TimeoutEvents().listener))

            host.endWs(secondId)
            assertEquals("end", second.take())
            host.sendWs(secondId, remaining(100))
            assertNull(second.pollBriefly())
            assertSame(ticket, actions.pending.value.single())
            assertTrue(host.peerOpenFrames("userQuestions/watchTimeout").isEmpty())
            assertEquals(2, host.peerOpenFrames("userQuestions/attachWait").size)
            assertEquals(connections, host.owner.stats()["connections"])
            assertEquals(1, host.server.requestCount) // no hold, answer or local rejection over HTTP
        }
    }

    @Test(timeout = 30_000) fun claimQuestionWaitAcceptsOnlyTheCurrentTicketOfAValidTimedWait() = runBlocking {
        Host().use { host ->
            host.connect("client")
            host.snapshot()
            val actions = checkNotNull(host.actions())
            assertEquals("session/control", host.nextWs().getString("endpoint"))

            val invalid = mapOf(
                "blocking" to JSONObject().put("questions", timedQuestions(listOf("q1" to "Block?")))
                    .put("timeout", JSONObject().put("id", "to-1")),
                "plain" to JSONObject().put("questions", timedQuestions(listOf("q1" to "Plain?"))),
                "untimed" to timedWait("call-untimed", timed = false),
                "unmarked" to timedWait("call-unmarked", timed = null),
                "no-call" to timedWait(null),
                "empty-call" to timedWait(""),
                "blank-call" to timedWait("   "),
            )
            for ((id, body) in invalid) {
                host.pushQuestion(id, body)
                assertNull(id, actions.claimQuestionWait(pending(actions, id), TimeoutEvents().listener))
            }
            host.request("approval")
            assertNull(actions.claimQuestionWait(pending(actions, "approval"), TimeoutEvents().listener))

            host.pushQuestion("gone", timedWait("call-gone"))
            val gone = pending(actions, "gone")
            host.cancel("gone")
            withTimeout(5_000) { actions.pending.first { list -> list.none { it.eventId == "gone" } } }
            assertNull(actions.claimQuestionWait(gone, TimeoutEvents().listener))

            host.pushQuestion("valid", timedWait("call-valid"))
            val valid = pending(actions, "valid")
            // Same ids are not enough: only the published ticket object may claim.
            val forged = PendingHostRequest(valid.sessionId, valid.eventId, valid.event)
            assertNull(actions.claimQuestionWait(forged, TimeoutEvents().listener))

            // The first stream opened after control is the valid claim, so none of the above sent one.
            checkNotNull(actions.claimQuestionWait(valid, TimeoutEvents().listener))
            claimOpen(host, "call-valid")
            assertEquals(1, host.peerOpenFrames("userQuestions/attachWait").size)
            assertEquals(1, host.server.requestCount)
        }
    }

    @Test(timeout = 30_000) fun claimQuestionWaitFailuresStayOnTheirStreamAndPermitAnotherClaim() = runBlocking {
        Host().use { host ->
            host.connect("client")
            host.snapshot()
            val actions = checkNotNull(host.actions())
            assertEquals("session/control", host.nextWs().getString("endpoint"))
            host.pushQuestion("wait-q", timedWait("call-1"))
            val ticket = pending(actions, "wait-q")

            suspend fun claim(events: TimeoutEvents): String {
                checkNotNull(actions.claimQuestionWait(ticket, events.listener))
                return claimOpen(host, "call-1")
            }

            // `held` belongs to watchTimeout; on a claim it is as malformed as a bad duration.
            val malformed = listOf(
                remaining(-1), remaining("5"), remaining(1.5), JSONObject(), JSONObject().put("held", true),
            )
            for (frame in malformed) {
                val events = TimeoutEvents()
                val streamId = claim(events)
                host.sendWs(streamId, frame)
                assertEquals(frame.toString(), "error", events.take())
                assertCancelled(host, streamId)
                host.sendWs(streamId, remaining(4_000))
                assertNull(events.pollBriefly())
            }

            for (fail in listOf(host::errorWs, host::refuseWs)) {
                val events = TimeoutEvents()
                val streamId = claim(events)
                fail(streamId)
                assertEquals("error", events.take())
                host.sendWs(streamId, remaining(4_000))
                assertNull(events.pollBriefly())
            }

            val last = TimeoutEvents()
            host.sendWs(claim(last), remaining(2_000))
            assertEquals("ms:2000", last.take())
            assertSame(ticket, actions.pending.value.single())
            assertSame(actions, host.actions())
            assertEquals(1, host.peerOpenFrames("session/control").size)
            assertEquals(1, host.peerOpenFrames("session/follow").size)
            assertEquals(1, host.server.requestCount)
        }
    }

    @Test(timeout = 30_000) fun answeringOrCancellingATimedQuestionReleasesItsClaim() = runBlocking {
        Host().use { host ->
            host.connect("client")
            host.snapshot()
            val actions = checkNotNull(host.actions())
            assertEquals("session/control", host.nextWs().getString("endpoint"))

            fun answers(ticket: PendingHostRequest) = HostOutcome.Answers.of(
                (ticket.event as UserQuestionRequestedEvent).request, listOf(QuestionAnswer("q1", listOf("A"))),
            )

            host.pushQuestion("wait-q", timedWait("call-1"))
            val ticket = pending(actions, "wait-q")
            val answered = TimeoutEvents()
            checkNotNull(actions.claimQuestionWait(ticket, answered.listener))
            val answeredId = claimOpen(host, "call-1")
            val refused = async(start = CoroutineStart.UNDISPATCHED) {
                runCatching { actions.respond(ticket, answers(ticket)) }
            }
            // Released at dispatch, before the Host replies.
            assertCancelled(host, answeredId)
            val posted = host.take("\$events/result")
            assertNull(actions.claimQuestionWait(ticket, TimeoutEvents().listener))
            host.sendWs(answeredId, remaining(4_000))
            host.server.enqueue(MockResponse().setBody(JSONObject().put("type", "server-response")
                .put("rpcId", posted.getString("rpcId"))
                .put("result", JSONObject().put("ok", false)
                    .put("error", JSONObject().put("code", "refused"))).toString()))
            assertTrue(refused.await().exceptionOrNull() is DshRemoteException)
            assertNull(answered.pollBriefly())

            // An explicit refusal publishes a new ticket, which may claim again; the old one may not.
            val replacement = pending(actions, "wait-q")
            assertNull(actions.claimQuestionWait(ticket, TimeoutEvents().listener))
            val cancelled = TimeoutEvents()
            checkNotNull(actions.claimQuestionWait(replacement, cancelled.listener))
            val cancelledId = claimOpen(host, "call-1")
            host.cancel("wait-q")
            assertCancelled(host, cancelledId)
            host.sendWs(cancelledId, remaining(3_000))
            assertNull(cancelled.pollBriefly())
            assertNull(actions.claimQuestionWait(replacement, TimeoutEvents().listener))
            assertEquals(2, host.server.requestCount)
        }
    }

    private fun continuedBaseline(callId: String): JSONObject {
        val item = JSONObject().put("state", "continued").put("callId", callId)
            .put("questions", timedQuestions(listOf("q1" to "Wait?")))
        val view = JSONObject().put("active", JSONArray().put(item)).put("settled", JSONArray())
        val block = JSONObject().put("asOfSeq", 1).put("values", JSONObject().put("userQuestions", view))
        return JSONObject().put("type", "baseline").put("value", JSONObject()
            .put("projections", JSONObject().put("s", block)))
    }

    @Test(timeout = 30_000) fun identicalContinuedQuestionSurvivesRefreshButNotWithdrawalOrReconnect() = runBlocking {
        Host().use { host ->
            host.connect("first")
            host.snapshot()
            val first = checkNotNull(host.actions())
            val stream = host.nextWs().getString("streamId")
            val baseline = continuedBaseline("reused")
            val answer = listOf(QuestionAnswer("q1", listOf("A")))
            suspend fun shown(actions: SessionActions) = withTimeout(5_000) {
                actions.continuedQuestions.first { it.isNotEmpty() }.single()
            }
            host.sendWs(stream, baseline)
            val original = shown(first)
            host.sendWs(stream, baseline)
            host.request("after-refresh")
            pending(first, "after-refresh")
            assertSame(original, first.continuedQuestions.value.single())

            host.sendWs(stream, JSONObject().put("type", "baseline")
                .put("value", JSONObject().put("projections", JSONObject())))
            withTimeout(5_000) { first.continuedQuestions.first { it.isEmpty() } }
            host.sendWs(stream, baseline)
            val reopened = shown(first)
            assertEquals(original.contentKey, reopened.contentKey)
            assertNotEquals(original, reopened)
            assertTrue(runCatching { first.answerContinued(original, answer) }
                .exceptionOrNull() is RetiredSessionOperation)

            host.connect("second", binding = 2)
            host.snapshot()
            val current = checkNotNull(host.actions())
            host.sendWs(host.nextWs().getString("streamId"), baseline)
            val fresh = shown(current)
            assertEquals(reopened.contentKey, fresh.contentKey)
            assertNotEquals(reopened, fresh)
            assertTrue(runCatching { current.answerContinued(reopened, answer) }
                .exceptionOrNull() is RetiredSessionOperation)
            assertEquals(2, host.server.requestCount)
            val accepted = async(start = CoroutineStart.UNDISPATCHED) { current.answerContinued(fresh, answer) }
            host.reply(host.take("userQuestions/answer"))
            assertTrue(accepted.await())
        }
    }

    @Test(timeout = 30_000) fun continuedProjectionRetiresOnlyItsTimedTicketBeforeWaterfallCancellation() = runBlocking {
        Host().use { host ->
            host.connect("client")
            host.snapshot()
            val actions = checkNotNull(host.actions())
            val control = host.nextWs().getString("streamId")
            host.pushQuestion("live", timedWait("one"))
            host.pushQuestion("other", timedWait("two"))
            val live = pending(actions, "live")
            val other = pending(actions, "other")
            checkNotNull(actions.claimQuestionWait(live, TimeoutEvents().listener))
            val claim = claimOpen(host, "one")
            host.sendWs(control, continuedBaseline("one"))
            assertCancelled(host, claim)
            withTimeout(5_000) { actions.continuedQuestions.first { it.singleOrNull()?.callId == "one" } }
            assertEquals(listOf(other), actions.pending.value)
            assertNull(actions.claimQuestionWait(live, TimeoutEvents().listener))
            assertTrue(runCatching { actions.respond(live, HostOutcome.RejectQuestion.declined()) }
                .exceptionOrNull() is RetiredSessionOperation)

            host.cancel("live")
            host.pushQuestion("late", timedWait("one"))
            host.request("barrier")
            pending(actions, "barrier")
            assertEquals(listOf("other", "barrier"), actions.pending.value.map { it.eventId })
            assertEquals("one", actions.continuedQuestions.value.single().callId)
            assertEquals(1, host.server.requestCount)
        }
    }

    @Test(timeout = 30_000) fun refusedLiveAnswerCannotReopenACallThatHasContinued() = runBlocking {
        Host().use { host ->
            host.connect("client")
            host.snapshot()
            val actions = checkNotNull(host.actions())
            val control = host.nextWs().getString("streamId")
            host.pushQuestion("q", timedWait("tool"))
            val ticket = pending(actions, "q")
            val sending = async(start = CoroutineStart.UNDISPATCHED) {
                runCatching { actions.respond(ticket, HostOutcome.RejectQuestion.declined()) }
            }
            val posted = host.take("\$events/result")
            host.sendWs(control, continuedBaseline("tool"))
            withTimeout(5_000) { actions.continuedQuestions.first { it.singleOrNull()?.callId == "tool" } }
            host.server.enqueue(MockResponse().setBody(JSONObject().put("type", "server-response")
                .put("rpcId", posted.getString("rpcId"))
                .put("result", JSONObject().put("ok", false)
                    .put("error", JSONObject().put("code", "refused"))).toString()))
            assertTrue(sending.await().exceptionOrNull() is DshRemoteException)
            assertTrue(actions.pending.value.isEmpty())
            assertEquals("tool", actions.continuedQuestions.value.single().callId)
        }
    }

    @Test(timeout = 30_000) fun retiringTheRegistrationReleasesClaimsAndMutesLateFrames() = runBlocking {
        Host().use { host ->
            host.connect("client")
            host.snapshot()
            val old = checkNotNull(host.actions())
            assertEquals("session/control", host.nextWs().getString("endpoint"))
            host.pushQuestion("wait-q", timedWait("call-1"))
            val ticket = pending(old, "wait-q")
            val before = TimeoutEvents()
            val oldClaim = checkNotNull(old.claimQuestionWait(ticket, before.listener))
            val oldId = claimOpen(host, "call-1")

            // Re-registration on the same socket keeps the ticket but retires the old card.
            host.open()
            assertCancelled(host, oldId)
            val current = checkNotNull(host.actions())
            assertTrue(runCatching { old.claimQuestionWait(ticket, before.listener) }
                .exceptionOrNull() is RetiredSessionOperation)
            val after = TimeoutEvents()
            checkNotNull(current.claimQuestionWait(pending(current, "wait-q"), after.listener))
            val currentId = claimOpen(host, "call-1")
            oldClaim.close()
            host.sendWs(oldId, remaining(4_000))
            host.sendWs(currentId, remaining(3_000))
            assertEquals("ms:3000", after.take())
            assertNull(before.pollBriefly())

            host.owner.background(host.life)
            assertTrue(runCatching { current.claimQuestionWait(ticket, after.listener) }
                .exceptionOrNull() is RetiredSessionOperation)
            assertNull(after.pollBriefly())
            assertEquals(1, host.server.requestCount)
        }
    }
}

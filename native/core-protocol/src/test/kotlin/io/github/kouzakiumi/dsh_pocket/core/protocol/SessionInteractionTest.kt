package io.github.kouzakiumi.dsh_pocket.core.protocol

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
    private class Host : Closeable {
        val server = MockWebServer()
        private val publications = LinkedBlockingQueue<SessionOwner.Published>()
        var eligible = true
        val owner = SessionOwner.interactive({ eligible }, { publications.add(it) })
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

        fun snapshot(origin: String = "main", seq: Int = 0, records: JSONArray = JSONArray()) {
            val header = JSONObject().put("id", "s").put("origin", origin)
            peer.item(follow, JSONObject().put("type", "snapshot").put("cursor", seq)
                .put("records", records).put("header", header))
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
            val page = host.reply(host.take("session/page"), JSONObject().put("records", earlier).put("hasMore", true))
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
}

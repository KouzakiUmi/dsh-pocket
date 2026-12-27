package io.github.kouzakiumi.dsh_pocket.shell

import io.github.kouzakiumi.dsh_pocket.chat.ChatDraftSubmission
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.MockResponse
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ChatQueueTest {
    @Test fun defaultSendSteersOnlyNewRunningPromptsAndNeverChangesARetry() {
        val active = Attempt("running", emptyList())
        assertEquals(PromptMode.STEER, active.modeForDispatch(null, running = true))
        assertEquals(PromptMode.STEER, active.modeForDispatch(null, running = false))
        assertNull(active.modeForDispatch(PromptMode.QUEUE, running = true))
        val idle = Attempt("idle", emptyList())
        assertEquals(PromptMode.QUEUE, idle.modeForDispatch(null, running = false))
        assertEquals(PromptMode.QUEUE, idle.modeForDispatch(null, running = true))
        val explicit = Attempt("wait", emptyList())
        assertEquals(PromptMode.QUEUE, explicit.modeForDispatch(PromptMode.QUEUE, running = true))
    }

    @Test fun interruptionOnlyContinuesOnTheSameRegistrationAndNeverConvertsAuthFailureToASteer() = runBlocking {
        var current = true
        var result: ChatStopResult? = null
        val idle = CompletableDeferred<Boolean>()
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            result = stopForDelivery({ current }, {}, { idle.await() })
        }
        assertNull(result)
        current = false
        idle.complete(true)
        job.join()
        assertTrue(job.isCancelled)
        assertNull(result)
        val expired = runCatching {
            stopForDelivery({ true }, { throw DshHttpException(401, "expired") }, { error("not accepted") })
        }
        assertTrue(expired.exceptionOrNull() is DshHttpException)
        val refused = stopForDelivery({ true }, { throw DshRemoteException("busy", "busy") }, { error("not accepted") })
        assertEquals(ChatStopResult.Refused, refused)
        assertEquals(ChatStopResult.TimedOut, stopForDelivery({ true }, {}, { false }))
        assertEquals(ChatStopResult.Idle, stopForDelivery({ true }, {}, { true }))
    }

    @Test fun reconnectRecoversOnlyTheSameLoginAndNeverReplaysAQueueAction() {
        MockWebServer().use { server ->
            repeat(6) { server.enqueue(MockResponse().setResponseCode(403)) }
            val url = server.url("/").toString()
            fun session(host: String) = Conversation("session", url, "cookie=a", host)
            val original = session("local")
            val row = QueueDelivery(queued("removed"), null)
            original.queuedRecovery = listOf(row)
            original.restoredQuote = "previous answer"
            original.movingQueue = true
            val saved = original.retryDraft()
            original.close()
            val next = session("local")
            val other = session("other")
            try {
                saved.restore(next)
                saved.restore(other)
                assertEquals(listOf(row), next.queuedRecovery)
                assertEquals("previous answer", next.restoredQuote)
                assertFalse(next.movingQueue)
                assertFalse(next.busy)
                assertTrue(other.queuedRecovery.isEmpty())
                assertNull(other.restoredQuote)
            } finally {
                next.close()
                other.close()
            }
        }
    }

    private fun queued(
        id: String, steer: Boolean = false, text: String = id, origin: String = "user",
        parts: List<Part> = listOf(TextPart(text)),
    ) = QueuedPrompt(Message(id, MessageRole.USER, parts, MessageSource(origin, JSONObject().put("rpcId", "sent-$id"))), steer)

    @Test fun queueBehindAnInterjectionExcludesOtherInterjectionsAndMissingOriginals() {
        val first = queued("first", true)
        val rows = listOf(first, queued("second", true), queued("a"), queued("auto", origin = "tool-jobs"),
            queued("from-desktop", parts = listOf(FilePart(FileAttachment(name = "file.txt")))), queued("b"))
        val plan = queuePlan(rows, first, null)
        assertEquals(listOf("first", "a", "b"), plan.map { it.text })
        assertEquals(listOf(PromptMode.STEER, PromptMode.QUEUE, PromptMode.QUEUE), plan.map { it.mode })
        assertEquals(listOf("a", "b"), queuePlan(rows, rows[2], null).map { it.text })
        assertEquals(listOf("b"), queuePlan(rows, rows.last(), null).map { it.text })
        assertTrue(queuePlan(rows, rows[3], null).isEmpty())
        assertTrue(queuePlan(rows, rows[4], null).isEmpty())
        assertTrue(queuePlan(rows, queued("first", true), null).isEmpty())
        assertTrue(plan.all { it.attempt.requestId != it.source.requestId })
    }

    @Test fun cancelAcknowledgementAloneCannotStartTheTurnOrRemoveAnythingBehindIt() = runBlocking {
        val rows = listOf(queued("first"), queued("taken"), queued("third"))
        val idle = CompletableDeferred<Boolean>()
        val calls = mutableListOf<String>()
        val task = launch(start = CoroutineStart.UNDISPATCHED) {
            moveQueued(queuePlan(rows, rows.first(), null),
                takeOut = { calls += "remove ${it.text}"; it.text != "taken" },
                idle = { calls += "cancel"; idle.await() },
                deliver = { calls += "send ${it.text}" })
        }
        assertEquals(listOf("remove first", "cancel"), calls)
        idle.complete(true)
        task.join()
        assertEquals(listOf("remove first", "cancel", "remove taken", "remove third", "send first", "send third"), calls)
    }

    @Test fun timeoutOrMissingSelectedItemCannotDispatchAnything() = runBlocking {
        val rows = listOf(queued("first"), queued("second"))
        val plan = queuePlan(rows, rows.first(), null)
        moveQueued(plan, { false }, { error("must not stop") }, { error("must not send") })
        val removed = mutableListOf<String>()
        moveQueued(plan, { removed += it.text; true }, { false }, { error("must not send") })
        assertEquals(listOf("first"), removed)
    }

    @Test fun lostReplyKeepsOnlyTheReissuedIdForAnUnchangedManualRetry() {
        val row = QueueDelivery(queued("old", text = "<dsh-note>voice</dsh-note>\nhello"), null)
        assertEquals("hello", row.display)
        assertNotSame(row, row.retry("hello"))
        row.attempt.started(ChatDraftSubmission(row.text))
        assertSame(row, row.retry("hello"))
        val changed = row.retry("edited")!!
        assertNotEquals(row.attempt.requestId, changed.attempt.requestId)
        assertEquals("<dsh-note>voice</dsh-note>\nedited", changed.text)
        assertNull(changed.retry(" "))
        val echo = UserChatItem(10, 0, "hello", emptyList(), emptyList(), row.attempt.requestId)
        assertTrue(row.delivered(listOf(echo), emptyList()))
        assertFalse(changed.delivered(listOf(echo), emptyList()))
    }

    @Test fun onlyDroppedTransportOrAnOverflowAfterAttachmentDispatchIsUncertain() {
        assertTrue(uncertainDelivery(DshTransportException("offline"), false))
        assertTrue(uncertainDelivery(DshCarrierLostException("lost"), true))
        val overflow = DshRemoteException("RESPONSE_TOO_LARGE", "large")
        assertTrue(uncertainDelivery(overflow, true))
        assertFalse(uncertainDelivery(overflow, false))
        assertFalse(uncertainDelivery(DshHttpException(401, "sign in"), true))
        assertFalse(uncertainDelivery(DshRemoteException("session/agent-busy", "busy"), true))
    }
}

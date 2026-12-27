package io.github.kouzakiumi.dsh_pocket.core.protocol

import io.github.kouzakiumi.dsh_pocket.core.protocol.WorkspaceFeedTest.FakeCarrier
import io.github.kouzakiumi.dsh_pocket.core.protocol.WorkspaceFeedTest.FakeLink
import kotlin.time.Duration
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.toList
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class SessionAutoResumeTest {
    private fun json(text: String) = Json.parseToJsonElement(text).jsonObject
    private fun report(items: String = "", earlier: String = "", limit: Int = 1) =
        json("""{"previousRun":"unsettled","selectionLimit":$limit,"items":[$items],"earlierRuns":[$earlier]}""")
    private val waiting = """{"sessionId":"a","status":"awaiting-decision"},{"sessionId":"b","status":"awaiting-decision"}"""
    private val earlier = """{"runId":"old","startedAt":123456789,"items":[
        {"sessionId":"a","status":"resumed","errorCode":"SESSION_AUTO_RESUME_UNFLUSHED","error":"unconfirmed"}]}"""

    private class Host(val base: FakeCarrier = FakeCarrier()) : DshCarrier by base {
        var blocked = ""
        override var kind = "fake"
        override fun allowsEndpoint(endpoint: String) = endpoint != blocked
        var answer: suspend () -> DshRpcResult = { DshRpcResult.Ok(null) }
        override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
            base.call(endpoint, args, timeout)
            return answer()
        }
    }

    private class Reports(val source: SessionAutoResume, val host: Host, val link: FakeLink) {
        val states = Channel<SessionAutoResumeView>(Channel.UNLIMITED)
        val id get() = link.opens.last().streamId
        suspend fun view(value: JsonObject): SessionAutoResumeView {
            link.item(id, value)
            return states.receive()
        }
    }

    private fun withReports(block: suspend Reports.() -> Unit): Unit = runBlocking {
        withTimeout(4_000) {
            val host = Host()
            val link = FakeLink()
            val source = SessionAutoResume(host, link)
            link.start(source::receive) { _, _ -> source.retire() }
            val reports = Reports(source, host, link)
            val job = launch(start = CoroutineStart.UNDISPATCHED) {
                source.watch().collect { reports.states.send(checkNotNull(it)) }
            }
            try {
                reports.block()
            } finally {
                job.cancelAndJoin()
            }
            assertEquals(listOf(reports.id), link.cancelled)
            assertTrue(link.closed.isEmpty())
        }
    }

    @Test fun shortcutLeavesOverflowPendingAndDetailsDismissUnchosenWaitingOnly() = withReports {
        val first = view(report(waiting, earlier))
        assertEquals("unsettled", first.previousRun)
        assertEquals(123456789L, first.earlierRuns.single().startedAt)
        assertEquals("SESSION_AUTO_RESUME_UNFLUSHED", first.earlier.single().errorCode)
        assertEquals("unconfirmed", first.earlier.single().error)
        assertEquals(setOf("a"), first.initialSelection())
        assertNull(first.chosen(setOf("a", "b")))
        assertNull(first.chosen(setOf("unrelated")))
        assertNull(first.chosen(emptySet()))
        assertNull(first.clear())
        assertTrue(source.decide(first.resumeAll()!!))
        assertEquals("sessionAutoResume/decide" to json("""{"decision":{"resume":["a"],"dismiss":[]}}"""), host.base.lastCall)
        assertFalse(source.decide(first.letGo()!!))
        val next = view(report(waiting))
        assertTrue(next.earlierRuns.isEmpty())
        assertFalse(source.decide(first.chosen(setOf("a"))!!))
        assertTrue(source.decide(next.chosen(setOf("b"))!!))
        assertEquals(json("""{"decision":{"resume":["b"],"dismiss":["a"]}}"""), host.base.lastCall!!.second)
        assertTrue(source.decide(view(report(waiting)).letGo()!!))
        assertEquals(json("""{"decision":{"resume":[],"dismiss":["a","b"]}}"""), host.base.lastCall!!.second)
        assertEquals(3, host.base.calls)
    }

    @Test fun settlesOnlyTheCurrentReportAndAcknowledgesEarlierRunIds() = withReports {
        assertFalse(view(report()).visible)
        val old = view(report(earlier = earlier))
        assertTrue(old.visible)
        assertEquals(1, old.resumed)
        assertEquals(json("""{"decision":{"resume":[],"dismiss":[],"acknowledge":["old"]}}"""), old.clear()!!.args)
        val moving = view(report("""{"sessionId":"x","status":"queued"},{"sessionId":"y","status":"resuming"}"""))
        assertEquals(2, moving.moving)
        assertNull(moving.clear())
        assertNull(moving.resumeAll())
        val settled = view(report("""{"sessionId":"y","status":"failed","error":"offline"},
            {"sessionId":"z","status":"future"},{"sessionId":"x","status":"resumed"}""", earlier))
        assertEquals(2, settled.resumed)
        assertEquals(1, settled.failed)
        assertEquals("future", settled.items[1].status)
        assertTrue(source.decide(settled.clear()!!))
        assertEquals(json("""{"decision":{"resume":[],"dismiss":["y","x"],"acknowledge":["old"]}}"""),
            host.base.lastCall!!.second)
    }

    @Test fun refusesBusinessErrorsAndNeverReplaysLostOrConcurrentDecisions() = withReports {
        val first = view(report(waiting))
        val decision = first.resumeAll()!!
        host.blocked = "sessionAutoResume/decide"
        assertFalse(source.decide(decision))
        assertEquals(0, host.base.calls)
        host.blocked = ""
        host.answer = { DshRpcResult.Error(DshRemoteException("RECOVERY_DENIED", "denied")) }
        val denied = runCatching { source.decide(decision) }.exceptionOrNull()
        assertEquals("RECOVERY_DENIED", (denied as DshRemoteException).code)
        host.answer = { throw DshHttpException(404, "absent") }
        assertFalse(source.decide(decision))
        val gate = CompletableDeferred<Unit>()
        host.answer = { gate.await(); throw DshTransportException("timeout") }
        coroutineScope {
            val loss = async(start = CoroutineStart.UNDISPATCHED) {
                runCatching { source.decide(decision) }.exceptionOrNull()
            }
            assertFalse(source.decide(first.letGo()!!))
            gate.complete(Unit)
            assertTrue(loss.await() is DshTransportException)
        }
        view(report(waiting))
        assertEquals(3, host.base.calls)
    }

    @Test fun unsupportedAndMalformedWatchesDoNotBreakWorkspaceOrMistakeRefusalsForAbsence(): Unit = runBlocking {
        val host = Host()
        val link = FakeLink()
        val source = SessionAutoResume(host, link)
        link.start(source::receive) { _, _ -> source.retire() }
        host.blocked = "sessionAutoResume/watch"
        assertEquals(listOf(null), source.watch().toList())
        assertTrue(link.opens.isEmpty())
        host.blocked = ""
        suspend fun collect(frame: (String) -> Unit): Result<List<SessionAutoResumeView?>> = coroutineScope {
            val result = async(start = CoroutineStart.UNDISPATCHED) { runCatching { source.watch().toList() } }
            frame(link.opens.last().streamId)
            withTimeout(2_000) { result.await() }
        }
        val method = json("""{"endpoint":"sessionAutoResume/watch","remote":true}""")
        assertEquals(listOf(null), collect { link.error(it, "gateway/invocation-unavailable", "", method) }.getOrThrow())
        assertTrue(collect { link.error(it, "gateway/invocation-unavailable", "",
            json("""{"endpoint":"other/watch"}""")) }.exceptionOrNull() is DshRemoteException)
        assertTrue(collect { link.error(it, "METHOD_NOT_ALLOWED", "", method) }.exceptionOrNull() is DshRemoteException)
        host.kind = "remote-relay"
        assertEquals(listOf(null), collect { link.error(it, "METHOD_NOT_ALLOWED", "", method) }.getOrThrow())
        assertTrue(collect { link.item(it, report(waiting, limit = -1)) }.exceptionOrNull() is DshProtocolException)
        assertTrue(collect { link.item(it, report("$waiting,$waiting")) }.exceptionOrNull() is DshProtocolException)
        assertTrue(link.closed.isEmpty())
        assertEquals(0, host.base.calls)
    }

    @Test fun sharesWorkspaceLinkAndRevokesBeforeDrawingTheReplacementOrReconnecting(): Unit = runBlocking {
        withTimeout(4_000) {
            val host = Host()
            val snapshots = Channel<WorkspaceSnapshot>(Channel.UNLIMITED)
            val workspace = launch { workspaceFeedWithResubscribeDelay(host, 1L).collect { snapshots.send(it) } }
            val baseline = json("""{"type":"baseline","value":{"items":[],"pinnedSessionIds":[],"archivedSessionIds":[]}}""")
            val first = host.base.awaitLink()
            val access = first.awaitOpen()
            first.item(access.streamId, baseline)
            val a = checkNotNull(snapshots.receive().autoResume)
            assertEquals(listOf("workspace/follow"), first.opens.map { it.endpoint })
            val views = Channel<SessionAutoResumeView>(Channel.UNLIMITED)
            fun follow(owner: SessionAutoResume) = launch(start = CoroutineStart.UNDISPATCHED) {
                owner.watch().collect { views.send(checkNotNull(it)) }
            }
            val watch = follow(a)
            val logical = first.opens.last()
            assertEquals("sessionAutoResume/watch", logical.endpoint)
            assertEquals(json("""{"args":{}}"""), logical.payload)
            first.item(logical.streamId, report(waiting))
            val original = views.receive()
            assertTrue(a.current(original))
            first.item(access.streamId, json("""{"type":"pinned","pinnedSessionIds":["a"]}"""))
            assertSame(a, snapshots.receive().autoResume)
            first.item(access.streamId, JsonObject(baseline + ("type" to JsonPrimitive("replace"))))
            assertFalse(a.decide(original.resumeAll()!!))
            val b = checkNotNull(snapshots.receive().autoResume)
            watch.join()
            assertEquals(listOf(logical.streamId), first.cancelled)
            val newWatch = follow(b)
            first.item(logical.streamId, report())
            first.item(first.opens.last().streamId, report(waiting))
            val second = views.receive()
            assertTrue(second.visible)
            assertFalse(b.decide(original.resumeAll()!!))
            first.lose(DshCarrierLostException("offline"))
            assertFalse(b.decide(second.resumeAll()!!))
            newWatch.join()
            val next = host.base.awaitLink()
            next.item(next.awaitOpen().streamId, baseline)
            val resumed = follow(checkNotNull(snapshots.receive().autoResume))
            assertEquals(listOf("workspace/follow", "sessionAutoResume/watch"), next.opens.map { it.endpoint })
            next.item(next.opens.last().streamId, report())
            assertFalse(views.receive().visible)
            assertEquals(0, host.base.calls)
            resumed.cancelAndJoin()
            workspace.cancelAndJoin()
        }
    }
}

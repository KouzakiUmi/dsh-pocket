package io.github.kouzakiumi.dsh_pocket.agent

import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentChannel
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentOperations
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentPush
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentSessionCost
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentSubagentPage
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshTransportException
import io.github.kouzakiumi.dsh_pocket.nativeclient.AssistantChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.ToolChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.UserChatItem
import kotlin.time.Duration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentActivityTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined + SupervisorJob())
    private val pushes = MutableSharedFlow<AgentPush>(extraBufferCapacity = 32)
    private val calls = mutableListOf<Pair<String, JsonObject>>()
    private val replies = mutableMapOf<String, suspend () -> String>()
    private val controller = AgentController(
        AgentOperations(object : AgentChannel {
            override suspend fun request(op: String, args: JsonObject, timeout: Duration): JsonElement {
                calls += op to args
                return Json.parseToJsonElement(replies[op]?.invoke() ?: "{}")
            }
        }),
        pushes, scope, "zh", { "resubmitted" }, longArrayOf(0),
    )
    private val activity get() = controller.activity
    private val chat get() = checkNotNull(controller.state.value.chat)
    private val task get() = chat.timeline.tasks.single()
    private val lane get() = chat.timeline.lanes.single()
    private val job = """{"type":"task.start","taskId":"job","description":"watch","command":"tail log","time":50}"""
    private val child = """{"type":"subagent.start","agentId":"worker","parentCallId":"c","description":"read"}"""
    private val caps = """"tasks":true,"subagents":true,"subagentHistory":true,"context":true,"compact":true,"queues":true"""
    private val key = "acp:custom/s"
    private fun attachment(events: String, capabilities: String) =
        """{"key":"$key","backendId":"acp:custom","sessionId":"s","instanceId":"i",
            "capabilities":{$capabilities},"cost":{"amount":3,"currency":"CNY","source":"backend"},"events":[$events]}"""

    private fun openSession(events: String = job, capabilities: String = caps) {
        replies["open"] = { attachment(events, capabilities) }
        controller.startNew("acp:custom")
    }

    private fun json(raw: String) = Json.parseToJsonElement(raw).jsonObject

    private fun push(vararg events: String, reset: Boolean = false, cost: String? = null) {
        check(pushes.tryEmit(AgentPush.Events(key, events.map(::json), cost = cost?.let(::json), reset = reset)))
    }

    private fun sent(op: String) = calls.filter { it.first == op }.map { it.second }

    @After fun close() = scope.cancel()

    @Test fun snapshotsFilterHiddenJobsAndRecycledIdsHaveNoPriorOutputOrAuthority() {
        openSession("""$job,{"type":"task.start","taskId":"hidden","hidden":true},
            {"type":"task.start","taskId":"fg","background":false}""")
        val original = task
        push(
            """{"type":"task.update","taskId":"job","patch":{"status":"pending","progress":"index","error":"old"}}""",
            """{"type":"task.output","taskId":"job","text":"first"}""",
            """{"type":"task.output","taskId":"job","text":" next"}""",
        )
        assertTrue(task.live)
        assertEquals("first next", task.output)
        assertEquals("index", task.progress)
        assertEquals("old", task.error)
        assertSame(original.ref, task.ref)
        val tasks = chat.timeline.tasks
        push("""{"type":"assistant.delta","attemptId":"a","delta":{"kind":"text","text":"unrelated"}}""")
        assertSame(tasks, chat.timeline.tasks)
        push("""{"type":"tasks.snapshot","taskIds":[42]}""")
        assertTrue(task.live)
        push("""{"type":"tasks.snapshot","taskIds":[]}""")
        assertEquals("completed", task.status)
        push(job)
        assertNotSame(original.ref, task.ref)
        assertEquals("", task.output)
        assertNull(task.error)
        assertNull(task.progress)
        assertNull(task.ended)
        push("""{"type":"task.end","taskId":"job","status":"failed","summary":"exit 1","time":190}""")
        assertEquals("failed", task.status)
        assertEquals(190L, task.ended)
        assertEquals("exit 1", task.progress)
        push("""{"type":"task.update","taskId":"fg","patch":{"background":true}}""")
        assertEquals(listOf("fg", "job"), chat.timeline.tasks.map { it.id })
    }

    @Test fun outputStaysBoundedAndDoesNotSplitASurrogateOrShowTerminalControlCodes() {
        assertEquals("z", "a😀z".outputTail(2))
        assertEquals(listOf("new", "done"), agentOutputLines("\u001b[31mold\u001b[0m\rnew\r\ndone"))
        openSession()
        push("""{"type":"task.output","taskId":"job","text":"${"x".repeat(AGENT_OUTPUT_TAIL)}"}""")
        push("""{"type":"task.output","taskId":"job","text":"final"}""")
        assertEquals(AGENT_OUTPUT_TAIL, task.output.length)
        assertTrue(task.output.endsWith("final"))
    }

    @Test fun aChildAndAStaleProcessCannotContributeOutputToTheCurrentTask() {
        openSession()
        val fragment = """{"type":"task.output","taskId":"job","text":"root"}"""
        push(fragment, """{"type":"task.output","taskId":"job","parentCallId":"c","text":"child"}""", fragment)
        check(pushes.tryEmit(AgentPush.Events(key, listOf(json(fragment)), turn = json("""{"instanceId":"old","turnToken":7}"""))))
        assertEquals("rootroot", task.output)
    }

    @Test fun stopNeedsCurrentConfirmationAndAnAcceptedReceiptWaitsForTheTerminalEvent() {
        openSession()
        activity.open(chat, AgentPanel.Tasks)
        activity.confirm(chat)
        activity.ask(chat, AgentAction.StopTask(task))
        val dismissed = chat
        activity.decline(dismissed)
        activity.ask(chat, AgentAction.StopTask(task))
        activity.confirm(dismissed)
        assertTrue(sent("task-stop").isEmpty())
        val reply = CompletableDeferred<String>()
        replies["task-stop"] = { reply.await() }
        val chosen = chat
        activity.confirm(chosen)
        activity.confirm(chosen)
        assertTrue(chat.activity.stopping(task.ref))
        reply.complete("""{"stopped":true}""")
        push("""{"type":"task.update","taskId":"job","patch":{"description":"process name changed"}}""")
        activity.ask(chat, AgentAction.StopTask(task))
        assertNull(chat.activity.confirmation)
        assertEquals(json("""{"key":"$key","taskId":"job"}"""), sent("task-stop").single())
        assertTrue(task.live)
        push("""{"type":"task.end","taskId":"job","status":"stopped"}""")
        assertFalse(task.live)
        assertTrue(chat.activity.pending.isEmpty())
        assertTrue(sent("cancel").isEmpty())
    }

    @Test fun renameEvenWithinOneFrameAndReplacementBothRevokeTheStop() {
        openSession()
        activity.open(chat, AgentPanel.Tasks)
        activity.ask(chat, AgentAction.StopTask(task))
        val renamed = chat
        push(
            """{"type":"task.update","taskId":"job","patch":{"description":"another"}}""",
            """{"type":"task.update","taskId":"job","patch":{"description":"watch"}}""",
        )
        activity.confirm(renamed)
        assertNull(chat.activity.confirmation)
        activity.ask(chat, AgentAction.StopTask(task))
        val replaced = chat
        push(job)
        activity.confirm(replaced)
        assertTrue(sent("task-stop").isEmpty())
        assertNull(chat.activity.confirmation)
    }

    @Test fun aRefusalCanBeRetriedButItsLateReplacementFailureIsDiscarded() {
        openSession()
        replies["task-stop"] = { """{"stopped":false}""" }
        activity.open(chat, AgentPanel.Tasks)
        activity.ask(chat, AgentAction.StopTask(task))
        activity.confirm(chat)
        assertTrue(chat.activity.failed is AgentAction.StopTask)
        val delayed = CompletableDeferred<String>()
        replies["task-stop"] = { delayed.await() }
        activity.ask(chat, AgentAction.StopTask(task))
        activity.confirm(chat)
        push(job)
        delayed.completeExceptionally(DshTransportException("old"))
        assertNull(chat.activity.failed)
        assertNull(controller.state.value.notice)
        assertFalse(chat.activity.stopping(task.ref))
        assertEquals(2, sent("task-stop").size)
    }

    @Test fun aLateFileNeverReplacesStreamingOutputOrAnIdenticallyNamedTask(): Unit = runBlocking {
        openSession()
        for (next in listOf("""{"type":"task.output","taskId":"job","text":"live"}""", job)) {
            push(job)
            val reply = CompletableDeferred<String>()
            replies["task-output"] = { reply.await() }
            activity.open(chat, AgentPanel.Output(task.ref))
            val pending = async(start = CoroutineStart.UNDISPATCHED) { activity.output(chat, task) }
            push(next)
            reply.complete("""{"text":"late file"}""")
            assertNull(pending.await())
            if (next == job) assertEquals(AgentPanel.Tasks, chat.activity.panel) else assertEquals("live", task.output)
        }
        assertEquals(2, sent("task-output").size)
    }

    @Test fun pauseResetReconnectAndSameKeyReopenRetireOldControls() {
        openSession()
        val replacements = listOf<() -> Unit>(
            { activity.foreground(false); activity.foreground(true) },
            { push(job, reset = true) },
            { push("""{"type":"session.reset"}""", job) },
            { replies["attach"] = { attachment(job, caps) }; check(pushes.tryEmit(AgentPush.Down)) },
            { openSession() },
        )
        for (change in replacements) {
            activity.open(chat, AgentPanel.Tasks)
            activity.ask(chat, AgentAction.StopTask(task))
            val previous = chat
            change()
            assertEquals(AgentConnection.Connected, chat.connection)
            assertNotSame(previous.activity.visit, chat.activity.visit)
            activity.confirm(previous)
            assertNull(chat.activity.confirmation)
        }
        assertTrue(sent("task-stop").isEmpty())
    }

    @Test fun absentCapabilitiesAndClosedSessionsCannotSendControlsOrReads(): Unit = runBlocking {
        openSession("$job,$child", "")
        activity.open(chat, AgentPanel.Output(task.ref))
        assertNull(activity.output(chat, task))
        activity.ask(chat, AgentAction.StopTask(task))
        activity.confirm(chat)
        activity.open(chat, AgentPanel.Lane(lane.ref))
        assertNull(activity.history(chat, lane, null))
        activity.ask(chat, AgentAction.StopLane(lane))
        activity.confirm(chat)
        activity.open(chat, AgentPanel.Usage)
        assertNull(activity.context(chat))
        activity.ask(chat, AgentAction.Compact(0, null))
        activity.confirm(chat)
        check(pushes.tryEmit(AgentPush.Closed(key, "ended")))
        activity.open(chat, AgentPanel.Tasks)
        assertNull(chat.activity.panel)
        assertEquals(listOf("open"), calls.map { it.first })
    }

    @Test fun childMessagesStayInTheirLaneEvenBeforeTheRealAgentIdArrives() {
        openSession("""{"type":"subagent.start","agentId":"c","parentCallId":"c"}""")
        push(
            """{"type":"assistant.delta","attemptId":"a","parentCallId":"c","delta":{"kind":"text","text":"private"}}""",
            """{"type":"tool.call","parentCallId":"c","callId":"tool","name":"read"}""",
            """{"type":"context.usage","used":99,"parentCallId":"c"}""",
            child,
            """{"type":"subagent.progress","agentId":"worker","lastTool":"read","usage":{"total":8,"toolUses":2}}""",
            """{"type":"subagent.end","agentId":"c","status":"failed"}""",
        )
        assertTrue(chat.timeline.items.isEmpty())
        assertFalse(chat.timeline.running)
        assertNull(chat.timeline.usage.used)
        assertEquals("worker", lane.agentId)
        assertEquals("private", (lane.items.first() as AssistantChatItem).text)
        assertEquals("read", (lane.items.last() as ToolChatItem).name)
        assertTrue(lane.live)
        assertEquals(8L, lane.tokens)
        assertEquals(2L, lane.toolUses)
        push("""{"type":"subagent.end","agentId":"worker","status":"completed","summary":"ready","usage":{"durationMs":900}}""")
        assertFalse(lane.live)
        assertEquals("ready", lane.summary)
        assertEquals(900L, lane.durationMs)
    }

    @Test fun treeKeepsAllOrphansAndCyclesOnce() {
        val root = AgentLane("one", "a")
        val other = AgentLane("two", "b", "gone")
        val child = AgentLane("three", "c", "a")
        val cycle = listOf(AgentLane("four", "x", "y"), AgentLane("five", "y", "x"))
        assertEquals(
            listOf("a" to 0, "c" to 1, "b" to 0, "x" to 0, "y" to 1),
            agentLaneTree(listOf(root, other, child) + cycle).map { it.first.agentId to it.second },
        )
    }

    @Test fun lanePrependCompletesOnlyRealBoundariesAndDoesNotRepeatTheLiveRelay() {
        val newest = AgentSubagentPage(listOf(
            json("""{"type":"assistant.message","attemptId":"saved","blocks":[{"type":"text","text":"answer"}]}"""),
            json("""{"type":"turn.end","turn":2}"""),
            json("""{"type":"user.message","id":"shared","text":"again"}"""),
            json("""{"type":"user.message","id":"separate","text":"again"}"""),
        ))
        val partial = AgentLaneHistory().prepend(newest)
        assertTrue(partial.turns.isEmpty())
        val history = partial.prepend(AgentSubagentPage(listOf(
            json("""{"type":"turn.start","turn":2}"""),
            json("""{"type":"tool.call","name":"read","callId":"old"}"""),
            json("""{"type":"tool.result","callId":"old","text":"done"}"""),
        )))
        assertEquals("completed", history.turns.single().reason)
        val root = AgentTimeline()
        root.apply(listOf(
            json(child),
            json("""{"type":"turn.start","turn":2,"parentCallId":"c"}"""),
            json("""{"type":"user.message","id":"shared","text":"again","parentCallId":"c"}"""),
        ))
        val snapshot = root.snapshot()
        val active = snapshot.lanes.single()
        assertTrue(snapshot.turns.isEmpty())
        assertNull(active.turns.single().endSeq)
        assertEquals(history.turns.single().startSeq, active.turns.single().startSeq)
        assertEquals(listOf("separate"), history.before(active.items).filterIsInstance<UserChatItem>().map { it.requestId })
        assertEquals(4, history.items.size)
        root.apply(listOf(json("""{"type":"turn.end","turn":2,"parentCallId":"c","reason":{"kind":"error"}}""")))
        assertEquals("error", root.snapshot().lanes.single().turns.single().reason)
        assertNull(active.turns.single().endSeq)
    }

    @Test fun historyIsReadInOrderAndAReusedCallCannotAcceptAnOldPageOrStop(): Unit = runBlocking {
        openSession(child)
        activity.open(chat, AgentPanel.Lane(lane.ref))
        replies["subagent-history"] = {
            """{"events":[{"type":"user.message","parentCallId":"c","text":"new"}],
                "hasOlder":true,"skippedFromStart":0,"sourceCursor":"before"}"""
        }
        val newest = checkNotNull(activity.history(chat, lane, null))
        val history = AgentLaneHistory().prepend(newest)
        assertThrows(IllegalArgumentException::class.java) { history.prepend(newest) }
        val older = AgentSubagentPage(listOf(json("""{"type":"user.message","text":"old"}""")))
        assertEquals(listOf("old", "new"), history.prepend(older).items.map { (it as UserChatItem).text })
        val pending = CompletableDeferred<String>()
        replies["subagent-history"] = { pending.await() }
        val saved = async(start = CoroutineStart.UNDISPATCHED) { activity.history(chat, lane, history.page) }
        val window = sent("subagent-history").last()["window"] as JsonObject
        assertEquals("before", window.text("sourceCursor"))
        activity.ask(chat, AgentAction.StopLane(lane))
        val shown = chat
        push(child.replace("worker", "replacement"))
        pending.complete("""{"events":[{"type":"user.message","text":"wrong"}]}""")
        assertNull(saved.await())
        activity.confirm(shown)
        assertTrue(sent("subagent-stop").isEmpty())
        assertEquals(AgentPanel.Lanes, chat.activity.panel)
    }

    @Test fun stopSubagentNeverCancelsTheParentOrSibling() {
        openSession("""$child,{"type":"subagent.start","agentId":"other","parentCallId":"other-call"}""")
        val selected = chat.timeline.lanes.first()
        activity.open(chat, AgentPanel.Lane(selected.ref))
        activity.ask(chat, AgentAction.StopLane(selected))
        replies["subagent-stop"] = { """{"stopped":true}""" }
        activity.confirm(chat)
        assertEquals(json("""{"key":"$key","agentId":"worker"}"""), sent("subagent-stop").single())
        assertTrue(chat.activity.stopping(selected.ref))
        assertFalse(chat.activity.stopping(chat.timeline.lanes.last().ref))
        assertTrue(sent("cancel").isEmpty())
    }

    @Test fun usageUsesSessionTotalsAndLatestRequestWithoutCountingChildren() {
        openSession(
            """{"type":"session.ready","contextWindow":400},
               {"type":"context.usage","used":100},
               {"type":"usage","usage":{"input":7,"output":4,"cacheRead":3}},
               {"type":"turn.end","usage":{"input":1000},"cost":{"amount":1}}""",
        )
        val first = chat.timeline.usage
        assertEquals(0.25, checkNotNull(agentContextFraction(first.used, first.max)), 0.0)
        assertEquals(7, first.last?.inputTokens)
        assertEquals(3, first.last?.cacheReadTokens)
        assertEquals("¥3.00", agentMoney(checkNotNull(first.cost)))
        push(
            """{"type":"rate-limit","info":{"windows":[{"name":"weekly","utilization":1.5,"resetsAt":2700}]}}""",
            """{"type":"compaction.start"}""",
            cost = """{"amount":0.001,"currency":"USD","source":"backend"}""",
        )
        val current = chat.timeline.usage
        assertEquals("<\$0.01", agentMoney(checkNotNull(current.cost)))
        assertEquals("GBP 1.25", agentMoney(AgentSessionCost(1.25, "GBP", "backend")))
        assertEquals(1.0, current.limits.single().utilization, 0.0)
        assertTrue(current.compacting)
        push("""{"type":"compaction.end","postTokens":15}""")
        assertEquals(15L, chat.timeline.usage.used)
        assertFalse(chat.timeline.usage.compacting)
        assertNull(agentContextFraction(12, 0))
    }

    @Test fun detailsAndCompactionArePinnedToTheOriginalModelAndVisit(): Unit = runBlocking {
        openSession()
        activity.open(chat, AgentPanel.Usage)
        val pending = CompletableDeferred<String>()
        replies["context"] = { pending.await() }
        val details = async(start = CoroutineStart.UNDISPATCHED) { activity.context(chat) }
        activity.ask(chat, AgentAction.Compact(0, null))
        val old = chat
        push("""{"type":"model.changed","model":"next"}""")
        pending.complete("""{"used":12,"max":400}""")
        assertNull(details.await())
        activity.confirm(old)
        assertTrue(sent("compact").isEmpty())
        activity.ask(chat, AgentAction.Compact(0, "next"))
        assertNull(chat.activity.confirmation)
        assertEquals(1L, chat.timeline.usage.revision)
        activity.ask(chat, AgentAction.Compact(chat.timeline.usage.revision, chat.capabilities.model))
        val shown = chat
        activity.confirm(shown)
        activity.confirm(shown)
        assertEquals("full", sent("context").single().text("detail"))
        assertEquals(json("""{"key":"$key"}"""), sent("compact").single())
    }

    @Test fun queueFollowsClaimsAndDiscardsAndOnlyDroppedTextIsExplicitlyResubmitted() {
        openSession("""{"type":"pending.changed","items":[{"id":"a","text":"retry"},{"id":"b","text":"gone"}]}""")
        activity.open(chat, AgentPanel.Queue)
        activity.retryQueued(chat, chat.timeline.queue.first())
        assertTrue(sent("submit").isEmpty())
        push("""{"type":"pending.changed","items":[],"dropped":["a"],"discarded":["b"]}""")
        val retry = chat.timeline.queue.single()
        assertTrue(retry.dropped)
        replies["submit"] = { """{"accepted":true}""" }
        val shown = chat
        activity.retryQueued(shown, retry)
        activity.retryQueued(shown, retry)
        activity.open(chat, AgentPanel.Queue)
        activity.retryQueued(chat, retry)
        assertEquals("followup", sent("submit").single().text("placement"))
        assertEquals(0, chat.acceptedCount)
        push("""{"type":"user.message","id":"resubmitted","text":"retry"}""")
        assertTrue(chat.timeline.queue.isEmpty())
        assertNull(chat.activity.panel)
    }

    @Test fun aLostQueueRetryReceiptCannotMasqueradeAsAConfirmedDeliveryOrReplay() {
        val dropped = """{"type":"pending.changed","items":[{"id":"a","text":"retry"}],"dropped":["a"]}"""
        openSession(dropped)
        val item = chat.timeline.queue.single()
        replies["submit"] = { throw DshTransportException("unknown") }
        activity.open(chat, AgentPanel.Queue)
        activity.retryQueued(chat, item)
        push(dropped)
        activity.open(chat, AgentPanel.Queue)
        activity.retryQueued(chat, chat.timeline.queue.single())
        assertEquals(1, sent("submit").size)
        assertTrue(item.ref in chat.activity.uncertain)
        assertEquals(AgentNotice.SubmitUnsure, controller.state.value.notice)
    }

    @Test fun hostUnknownRetryIsNeverPerformedTwice() {
        val dropped = """{"type":"pending.changed","items":[{"id":"a","text":"retry"}],"dropped":["a"]}"""
        openSession(dropped)
        replies["submit"] = { throw io.github.kouzakiumi.dsh_pocket.core.protocol.DshRemoteException(
            "agent-backends/submission-unknown", "lost") }
        repeat(2) {
            activity.open(chat, AgentPanel.Queue)
            activity.retryQueued(chat, chat.timeline.queue.single())
            push(dropped)
        }
        assertEquals(1, sent("submit").size)
        assertEquals(AgentNotice.SubmitUnsure, controller.state.value.notice)
    }
}

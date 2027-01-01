package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.*
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class SessionProgressDockLogicTest {
    private val s = L10n.of(L10nLocale.En)
    private val first = NativeProgressGoal("g", 2, "\n  title   \nmore", "active", 2, 5, null)

    @Test fun worktreeDockShowsOnlyActiveOrEditableAndDoesNotShowCommitOrActiveCheckoutBranch() {
        fun tree(fields: String, state: String = "ready", head: String = "branch") = WorktreeReading(
            Json.parseToJsonElement("""{"checkout":{"state":"$state","checkout":{"$head":"main"}},
                "worktree":{$fields}}""").jsonObject)
        val editable = """"editable":true"""
        assertNull(tree("").dockTitle(s))
        assertNull(tree(editable, "pending").dockTitle(s))
        assertNull(tree("""$editable,"blocker":"read-only" """).dockTitle(s))
        assertEquals(s.pluginConfigNameWorktree, tree(editable, head = "commit").dockTitle(s))
        val created = tree("""$editable,"request":{},"created":{"branch":"topic"}""")
        assertFalse(created.active)
        assertTrue(created.editable)
        assertEquals("${s.pluginConfigNameWorktree} · topic · main", created.dockTitle(s))
        val pending = tree(""""request":{"name":"topic"}""")
        assertTrue(pending.active)
        assertFalse(pending.editable)
        assertEquals("${s.worktreePending} · topic", pending.dockTitle(s))
        assertEquals(s.worktreeCreating, tree(""""restoration":{},"missing":{}""").dockTitle(s))
        assertEquals("${s.worktreeCreating} · tmp", tree(""""creation":{"branch":"tmp"}""").dockTitle(s))
        assertEquals(s.worktreeMissing, tree(""""missing":{},"waiting":"creation" """).dockTitle(s))
        assertEquals(s.worktreeWaiting, tree(""""waiting":"creation","request":{}""").dockTitle(s))
    }

    @Test fun hiddenCardsDoNotMutateTheLiveGoalOrTodoCollection() {
        val progress = NativeChatProgress(goal = first, todos = listOf(NativeProgressTodo("running", "in_progress")))
        assertSame(progress, progress.visibleCards(emptySet()))
        val hidden = progress.visibleCards(setOf("goalBar", "todoPill"))
        assertNull(hidden.goal)
        assertTrue(hidden.todos.isEmpty())
        assertEquals(first, progress.goal)
        assertEquals(1, progress.todos.size)
    }

    @Test fun dockClocksTranslateRemoteTimeOnlyAndManualCompactionHasItsOwnDuration() {
        val row = NativeChatProgress(turnStartedAt = 1000, stepStartedAt = 1200, clockSkewMs = -400)
        assertEquals(1000L, row.dockClock(sameClock = true, running = true).turnStartedAt)
        assertEquals(800L, row.dockClock(sameClock = false, running = true).stepStartedAt)
        val compact = row.copy(compactingSince = 1600)
        val duringTurn = compact.dockClock(sameClock = false, running = true)
        assertEquals(600L, duringTurn.turnStartedAt)
        assertEquals(1200L, duringTurn.stepStartedAt)
        val manual = compact.dockClock(sameClock = false, running = false)
        assertEquals(1200L, manual.turnStartedAt)
        assertEquals(1200L, manual.stepStartedAt)
    }

    @Test fun umiRateWaitsForDwellAndUsesSeparateEnterAndExitThresholds() {
        val speed = DockSpeedGauge()
        assertEquals(1, speed.update(0.0, 0))
        assertEquals(2, speed.update(29.0, 100))
        assertEquals(2, speed.update(120.0, 999))
        assertEquals(3, speed.update(30.0, 1000))
        assertEquals(3, speed.update(24.0, 1900))
        assertEquals(4, speed.update(75.0, 1920))
        assertEquals(4, speed.update(60.0, 2900))
        assertEquals(3, speed.update(59.9, 2950))
        assertEquals(2, speed.update(23.9, 3900))
        assertEquals(1, speed.update(0.0, 4900))
    }

    @Test fun retriesAndCompactionUseDedicatedPoolsAndHostTimestampSeeds() {
        val phrases = ActivityPhrases(s)
        val limited = dockActivity(s, false, emptyList(), emptyList(), 2, rateLimited = true)
        assertEquals(s.activityRetryAttempt(2), limited.detail)
        val phase = checkNotNull(limited.copy)
        val label = phrases.line(phase, 20L, 100L, 4200L)
        assertTrue(label in listOf(s.activityRateLimited, s.activityRate429, s.activityRateQueue))
        assertEquals(label, phrases.line(phase, 9020L, 9100L, 13200L, skew = 9000L))
        val retry = checkNotNull(dockActivity(s, false, emptyList(), emptyList(), 1).copy)
        assertTrue(phrases.line(retry, 20L, 100L, 4200L) in
            listOf(s.activityRetryWait, s.activityRetryBackoff, s.activityRetryKnock))
        val compact = activityCopy(emptyList(), ActivityPhase.Compaction)
        val first = phrases.line(compact, 10L, 10L, 3000L)
        assertTrue(first in listOf(s.activityCompactContext, s.activityCompactBag, s.activityCompactSpace,
            s.activityCompactMemory, s.activityCompactChats))
        assertNotEquals(first, phrases.line(compact, 10L, 10L, 5000L))
    }

    @Test fun phraseSlotsMatchTheOriginalUnsignedArithmeticAndDoNotRepeatAdjacentLines() {
        assertEquals(4150167992L, mixActivitySlot(1737558400123L, 37L))
        val lines = (0L..100L).map { i ->
            rotateActivity(12345L, i) { k ->
                if (k < 8) listOf("A", "A", "B", "C") else listOf("A", "C", "D")
            }
        }
        assertTrue(lines.zipWithNext().all { it.first != it.second })
        val words = ActivityPhrases(s)
        val phase = ActivityCopy(ActivityPhase.Thinking, null, first = false, tools = 0, after = null)
        val start = 1712314L
        fun text(age: Long) = words.line(phase, start, start, start + age)
        assertEquals(text(0), text(3999))
        assertTrue(text(4000) in words.universalTipPhrases + words.androidTipPhrases)
        assertTrue(text(32000) in words.tier30)
        assertTrue(text(60000) in words.tier1)
        assertTrue(text(300000) in words.tier5)
        assertEquals(s.activityReminderTenMinutes, text(600000))
        assertEquals(s.activityReminderTenMinutes, text(607999))
        assertNotEquals(s.activityReminderTenMinutes, text(608000))
        assertEquals(s.activityReminderWater, text(1800000))
        assertEquals(s.activityReminderHours(2), text(7200000))
    }

    @Test fun narrationTakesPriorityAndStopsAtSentenceOrDisplayWidth() {
        assertNull(activityNarration("inline ⏵ no"))
        assertEquals("第二句", activityNarration("⏵ 第一行\n⏵ 第二句。后面\n正文"))
        assertEquals("x".repeat(78) + "🌊", activityNarration("⏵" + "x".repeat(78) + "🌊🐳"))
        assertEquals("文".repeat(40), activityNarration("⏵" + "文".repeat(41)))
        assertEquals("v1.2", activityNarration("⏵ v1.2. Next"))
        val words = ActivityPhrases(s)
        val assistant = AssistantChatItem("answer", "⏵ Work", "", streaming = true)
        val activity = activityCopy(listOf(assistant), ActivityPhase.Writing)
        assertEquals("Work", words.line(activity, 0, 0, 600000))
        val test = ToolChatItem("t", "bash", "{\"command\":\"npm test\"}", ToolStatus.FAILED)
        val after = activityCopy(listOf(test), ActivityPhase.Waiting)
        assertTrue(words.line(after, 0, 0, 0) in words.testFailPhrases)
    }

    @Test fun todosPreferWorkInProgressAndOnlySayCurrentWhileRunning() {
        val rows = listOf(
            NativeProgressTodo("pending", "pending"), NativeProgressTodo("done", "completed"),
            NativeProgressTodo("focus", "in_progress"),
        )
        val working = DockTodos(rows, true, s)
        assertEquals(2, working.current)
        assertEquals("1/3", working.count)
        assertEquals(s.chatTodoCurrent("focus"), working.label)
        assertEquals(s.chatTodoNext("focus"), DockTodos(rows, false, s).label)
        assertEquals(s.chatTodoNext("pending"), DockTodos(rows.take(2), true, s).label)
        val complete = DockTodos(listOf(rows[1]), false, s)
        assertEquals(-1, complete.current)
        assertEquals(s.chatTodoAllDone, complete.label)
        assertEquals(1f, complete.fraction, 0.001f)
    }

    @Test fun headlineAndClearedOrCompletedGoalsDoNotLeakAcrossSessionsOrRevisions() {
        val before = first.toDockGoal()!!
        assertEquals("title", before.headline)
        assertNull(first.copy(phase = "complete").toDockGoal())
        assertNull(first.copy(phase = "unknown").toDockGoal())
        val cleared = DockGoalResult(before.ref!!, null, null)
        assertTrue(cleared.covers(before))
        assertFalse(cleared.covers(null))
        assertFalse(cleared.covers(first.copy(id = "other").toDockGoal()))
        assertFalse(cleared.covers(first.copy(revision = 3).toDockGoal()))
        val newer = first.copy(revision = 3, objective = "revised").toDockGoal()
        val changed = cleared.copy(after = newer)
        assertTrue(changed.covers(before))
        assertFalse(changed.covers(newer))
    }

    @Test fun activityUsesOriginalPrecedenceAndNeverDisplaysToolArgumentsOrEarlierTurns() {
        val request = ApprovalRequestedEvent(ApprovalRequest("event", "s", "bash"))
        val question = UserQuestionRequestedEvent(UserQuestionRequest("event2", "s", listOf(UserQuestion("id", "where"))))
        val calls = listOf(ToolChatItem("id", "read", "secret", ToolStatus.RUNNING),
            ToolChatItem("other", "bash", "secret", ToolStatus.RUNNING))
        assertEquals(s.commonStopping, dockActivity(s, true, listOf(question), calls, 1).title)
        assertEquals(s.commonWaitingAnswer, dockActivity(s, false, listOf(request, question), calls, null).title)
        assertEquals(s.commonWaitingApproval, dockActivity(s, false, listOf(request), calls, null).title)
        val tool = dockActivity(s, false, emptyList(), calls, null)
        assertEquals(s.activityVerbRun, tool.title)
        assertFalse(tool.detail.contains("secret"))
        assertTrue(tool.detail.contains(s.activityRunningItems(2L)))
        val next = calls + UserChatItem(1, 1, "prompt", emptyList(), emptyList())
        assertEquals(s.activityRetrying, dockActivity(s, false, emptyList(), next, 2).title)
        val stream = AssistantChatItem("reply", "yes", "", streaming = true)
        assertEquals(s.activityWriting, dockActivity(s, false, emptyList(), next + stream, 1).title)
        assertEquals(s.activityThinkingNow, dockActivity(s, false, emptyList(), next, null).title)
    }

    @Test fun spriteMotionFollowsTheTaskAndNeverAThroughputGuess() {
        fun pose(tool: String): Int {
            val call = ToolChatItem("id", tool, "", ToolStatus.RUNNING)
            return dockActivity(s, false, emptyList(), listOf(call), null).spriteLevel(s)
        }
        assertEquals(2, DockActivity(s.activityThinkingNow).spriteLevel(s))
        assertEquals(2, DockActivity(s.commonWaitingApproval, "read").spriteLevel(s))
        assertEquals(2, pose("todo_write"))
        assertEquals(2, pose("team_task_create"))
        assertEquals(3, pose("read"))
        assertEquals(3, pose("web_search"))
        assertEquals(4, pose("bash"))
        assertEquals(4, pose("edit"))
        assertEquals(4, DockActivity(s.activityWriting).spriteLevel(s))
    }

    @Test fun foldedDeckHasOriginalOrderAndSingleCardDragThresholds() {
        val cards = listOf(DockCard.Todos, DockCard.Goal, DockCard.Activity)
        assertEquals(DockCard.Activity, cards.dockFront(0))
        assertEquals(DockCard.Goal, cards.dockFront(1))
        assertEquals(DockCard.Todos, cards.dockFront(-1))
        assertEquals(DockCard.Activity, cards.dockFront(3))
        assertEquals(0, dockTurn(16f, 290f))
        assertEquals(1, dockTurn(17f, 0f))
        assertEquals(-1, dockTurn(-5f, -301f))
        assertEquals("0:00", progressClock(-3000L))
        assertEquals("1:02:05", progressClock(3_725_000L))
    }
}

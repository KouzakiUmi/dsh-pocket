package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.*
import org.junit.Assert.*
import org.junit.Test

class SessionProgressDockLogicTest {
    private val s = L10n.of(L10nLocale.En)
    private val first = NativeProgressGoal("g", 2, "\n  title   \nmore", "active", 2, 5, null)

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

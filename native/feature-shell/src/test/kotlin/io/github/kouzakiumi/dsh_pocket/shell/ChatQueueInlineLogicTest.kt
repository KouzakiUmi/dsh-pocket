package io.github.kouzakiumi.dsh_pocket.shell

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatQueueInlineLogicTest {
    private val strings = L10n.forTag("en")

    @Test fun recoveryRowsComeFirstWithFailedLabelAndEditActionOnly() {
        val queue = listOf(QueueInlineSource("q1", "hello", canSendNow = true))
        val recovery = listOf(
            QueueInlineSource("r1", "failed body", attachments = listOf("a.png"), canRetry = true),
            QueueInlineSource("r2", "already inbox", canRetry = false),
        )
        val rows = buildChatPendingPrompts(
            queue, recovery, running = true, actionsEnabled = true,
            recoveryLabel = strings.chatFailedSubmission, strings = strings,
        )
        assertEquals(3, rows.size)
        assertEquals(listOf("r1", "r2", "q1"), rows.map { it.promptId })
        assertEquals(3, rows.map { it.key }.toSet().size)

        val first = rows[0]
        assertTrue(first.failed)
        assertEquals(strings.chatFailedSubmission, first.label)
        assertTrue(first.canEditFailed)
        assertEquals(strings.chatEditFailedSubmission, first.editFailedLabel)
        assertFalse(first.canSendNow)
        assertFalse(first.canSteer)
        assertFalse(first.canWithdraw)
        assertEquals(listOf("a.png"), first.attachments)

        assertFalse(rows[1].canEditFailed)
        assertTrue(rows[1].failed)
    }

    @Test fun runningAndSteeringStatesChooseLabelsAndSteerVisibility() {
        val queue = listOf(
            QueueInlineSource("q1", "plain", canSendNow = true),
            QueueInlineSource("q2", "steering", steering = true, canSendNow = true),
        )
        val idle = buildChatPendingPrompts(
            queue, emptyList(), running = false, actionsEnabled = true,
            recoveryLabel = strings.chatFailedSubmission, strings = strings,
        )
        assertEquals(strings.chatUnsent, idle[0].label)
        assertEquals(strings.commonSend, idle[0].sendNowLabel)
        assertFalse(idle[0].canSteer)
        assertTrue(idle[0].canSendNow)
        assertTrue(idle[0].canWithdraw)
        assertEquals(strings.chatWithdraw, idle[0].withdrawLabel)

        val running = buildChatPendingPrompts(
            queue, emptyList(), running = true, actionsEnabled = true,
            recoveryLabel = strings.chatFailedSubmission, strings = strings,
        )
        assertEquals(strings.chatQueuedAfterTurn, running[0].label)
        assertEquals(strings.chatSendNow, running[0].sendNowLabel)
        assertTrue(running[0].canSteer)
        assertEquals(strings.chatSwitchToSteer, running[0].steerLabel)
        assertEquals(strings.chatSteerNextStep, running[1].label)
        assertFalse(running[1].canSteer)

        // Busy/stopping keeps actions visible (like the queue sheet) but marks them disabled.
        val busy = buildChatPendingPrompts(
            queue, emptyList(), running = true, actionsEnabled = false,
            recoveryLabel = strings.chatStoppingTurn, strings = strings,
        )
        assertTrue(busy.all { !it.actionsEnabled })
        assertTrue(busy.all { it.canSendNow && it.canWithdraw })
        assertTrue(busy[0].canSteer)
    }
}

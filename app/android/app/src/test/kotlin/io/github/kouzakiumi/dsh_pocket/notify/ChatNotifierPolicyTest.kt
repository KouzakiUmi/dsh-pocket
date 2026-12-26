package io.github.kouzakiumi.dsh_pocket.notify

import android.app.Notification
import io.github.kouzakiumi.dsh_pocket.core.platform.notifications.FinishActionMode
import io.github.kouzakiumi.dsh_pocket.core.platform.notifications.computeAlertDelivery
import io.github.kouzakiumi.dsh_pocket.core.platform.notifications.decideFinishAction
import io.github.kouzakiumi.dsh_pocket.core.platform.notifications.selectSummaryInboxLines
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatNotifierPolicyTest {
    private val accent = 0xFF4D6BFE.toInt()

    @Test fun selectsDedicatedFailedChannelColorAndCategory() {
        val failed = computeAlertDelivery(
            kind = "failed",
            attention = false,
            reAlert = true,
            isReveal = false,
            processing = false,
            previousChannelId = null,
            accentColor = accent,
        )
        assertEquals(ChatNotifier.CHANNEL_FAILED, failed.channelId)
        assertEquals(ChatNotifier.FAILED_COLOR_ARGB, failed.colorArgb)
        assertEquals(Notification.CATEGORY_ERROR, failed.category)
        assertFalse(failed.onlyAlertOnce)
        assertFalse(failed.cancelExistingFirst)

        val done = computeAlertDelivery(
            kind = "done",
            attention = false,
            reAlert = true,
            isReveal = false,
            processing = false,
            previousChannelId = null,
            accentColor = accent,
        )
        assertEquals(ChatNotifier.CHANNEL_DONE, done.channelId)
        assertEquals(accent, done.colorArgb)
        assertNull(done.category)
        assertFalse(done.onlyAlertOnce)

        val attention = computeAlertDelivery(
            kind = "approval",
            attention = true,
            reAlert = true,
            isReveal = false,
            processing = false,
            previousChannelId = null,
            accentColor = accent,
        )
        assertEquals(ChatNotifier.CHANNEL_ATTENTION, attention.channelId)
        assertEquals(accent, attention.colorArgb)
        assertEquals(Notification.CATEGORY_REMINDER, attention.category)
        assertFalse(attention.onlyAlertOnce)

        // Attention flag wins even if a notice carries kind="failed".
        val attentionWins = computeAlertDelivery(
            kind = "failed",
            attention = true,
            reAlert = true,
            isReveal = false,
            processing = false,
            previousChannelId = null,
            accentColor = accent,
        )
        assertEquals(ChatNotifier.CHANNEL_ATTENTION, attentionWins.channelId)
    }

    @Test fun reAlertControlsOnlyAlertOnceAndChannelSwitchCancel() {
        // Fresh Turn 2 done over existing Turn 1 done re-alerts on same channel.
        val turn2Done = computeAlertDelivery(
            kind = "done",
            attention = false,
            reAlert = true,
            isReveal = false,
            processing = false,
            previousChannelId = ChatNotifier.CHANNEL_DONE,
            accentColor = accent,
        )
        assertFalse(turn2Done.onlyAlertOnce)
        assertFalse(turn2Done.cancelExistingFirst)

        // Fresh Turn 2 failed over existing Turn 1 done cancels first so Android routes to CHANNEL_FAILED cleanly.
        val doneToFailed = computeAlertDelivery(
            kind = "failed",
            attention = false,
            reAlert = true,
            isReveal = false,
            processing = false,
            previousChannelId = ChatNotifier.CHANNEL_DONE,
            accentColor = accent,
        )
        assertEquals(ChatNotifier.CHANNEL_FAILED, doneToFailed.channelId)
        assertFalse(doneToFailed.onlyAlertOnce)
        assertTrue(doneToFailed.cancelExistingFirst)

        // Fresh Turn 3 done over existing Turn 2 failed cancels first to return cleanly to CHANNEL_DONE.
        val failedToDone = computeAlertDelivery(
            kind = "done",
            attention = false,
            reAlert = true,
            isReveal = false,
            processing = false,
            previousChannelId = ChatNotifier.CHANNEL_FAILED,
            accentColor = accent,
        )
        assertEquals(ChatNotifier.CHANNEL_DONE, failedToDone.channelId)
        assertFalse(failedToDone.onlyAlertOnce)
        assertTrue(failedToDone.cancelExistingFirst)

        // Reconnect re-announcement (reAlert = false) stays silent and never cancels.
        val redelivery = computeAlertDelivery(
            kind = "approval",
            attention = true,
            reAlert = false,
            isReveal = false,
            processing = false,
            previousChannelId = ChatNotifier.CHANNEL_DONE,
            accentColor = accent,
        )
        assertTrue(redelivery.onlyAlertOnce)
        assertFalse(redelivery.cancelExistingFirst)

        // Lock-screen unlock reveal stays silent even when Post.reAlert is true.
        val unlockReveal = computeAlertDelivery(
            kind = "failed",
            attention = false,
            reAlert = true,
            isReveal = true,
            processing = false,
            previousChannelId = ChatNotifier.CHANNEL_DONE,
            accentColor = accent,
        )
        assertTrue(unlockReveal.onlyAlertOnce)
        assertFalse(unlockReveal.cancelExistingFirst)

        // In-flight approval processing update stays silent.
        val processing = computeAlertDelivery(
            kind = "approval",
            attention = true,
            reAlert = true,
            isReveal = false,
            processing = true,
            previousChannelId = ChatNotifier.CHANNEL_ATTENTION,
            accentColor = accent,
        )
        assertTrue(processing.onlyAlertOnce)
        assertFalse(processing.cancelExistingFirst)
    }

    @Test fun summaryInboxSelectsRecentActiveLinesUpToCap() {
        val lines = linkedMapOf(
            1 to "First",
            2 to "Second",
            3 to "Third",
            4 to "Fourth",
            5 to "Fifth",
            6 to "Sixth",
            7 to "Seventh",
        )
        assertEquals(
            listOf("Third", "Fourth", "Fifth", "Sixth", "Seventh"),
            selectSummaryInboxLines(lines, activeIds = setOf(1, 2, 3, 4, 5, 6), justPostedId = 7),
        )
        assertEquals(
            listOf("Second", "Fifth", "Seventh"),
            selectSummaryInboxLines(lines, activeIds = setOf(2, 5), justPostedId = 7),
        )
        assertEquals(
            listOf("Fifth", "Sixth", "Seventh"),
            selectSummaryInboxLines(lines, activeIds = emptySet(), maxLines = 3),
        )
    }

    @Test fun finishActionCancelsShadeWhenAnsweredFromAnotherSurface() {
        // Shade's own button was tapped -> show allowed/declined/expired/failed status on shade.
        assertEquals(FinishActionMode.SHOW_RESULT, decideFinishAction(hasOwnDecision = true, result = "handled"))
        assertEquals(FinishActionMode.SHOW_RESULT, decideFinishAction(hasOwnDecision = true, result = "gone"))
        assertEquals(FinishActionMode.SHOW_RESULT, decideFinishAction(hasOwnDecision = true, result = "failed"))

        // Answered/expired via LiveActivity (no shade decision) -> cancel shade notification immediately.
        assertEquals(FinishActionMode.CANCEL_SHADE, decideFinishAction(hasOwnDecision = false, result = "handled"))
        assertEquals(FinishActionMode.CANCEL_SHADE, decideFinishAction(hasOwnDecision = false, result = "gone"))

        // Failed on another surface -> keep shade notification intact so user can retry.
        assertEquals(FinishActionMode.IGNORE, decideFinishAction(hasOwnDecision = false, result = "failed"))
    }

    @Test fun productionNotifierUsesTheSharedPolicyAndNeverBypassesDoNotDisturb() {
        val source = File("src/main/kotlin/io/github/kouzakiumi/dsh_pocket/notify/ChatNotifier.kt").readText()
        for (call in listOf(
            "computeAlertDelivery(", "alertContent(", "selectSummaryInboxLines(", "isActionProcessing(",
            "decideActionTap(", "keepsOnWithdraw(", "decideFinishAction(", "actionStatusFor(", "selectReveals(",
        )) {
            assertTrue(call, source.contains(call))
            assertFalse(call, source.contains("fun $call"))
        }
        for (bypass in listOf("setBypassDnd", "setFullScreenIntent", "CATEGORY_ALARM", "CATEGORY_CALL")) {
            assertFalse(bypass, source.contains(bypass))
        }
    }
}

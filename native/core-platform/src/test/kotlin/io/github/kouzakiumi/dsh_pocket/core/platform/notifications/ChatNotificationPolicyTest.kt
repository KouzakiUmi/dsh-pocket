package io.github.kouzakiumi.dsh_pocket.core.platform.notifications

import android.app.Notification
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ChatNotificationPolicyTest {
    private fun plan(
        kind: String = "approval",
        attention: Boolean = true,
        reAlert: Boolean = true,
        isReveal: Boolean = false,
        processing: Boolean = false,
        previous: String? = null,
    ) = computeAlertDelivery(kind, attention, reAlert, isReveal, processing, previous, accentColor = 1)

    private fun content(
        locked: Boolean = false,
        processing: Boolean = false,
        canApprove: Boolean = true,
        text: String = "run: rm build",
        fullText: String? = "run: rm build\nin /project",
    ) = alertContent(
        locked, processing, canApprove,
        appName = "App", title = "Secret session", text = text, fullText = fullText,
        publicText = "A step waits", processingText = "Processing",
    )

    @Test fun publishedChannelIdsDoNotChange() {
        assertEquals("dsh-chat-done-2", ChatNotificationPolicy.CHANNEL_DONE)
        assertEquals("dsh-chat-failed", ChatNotificationPolicy.CHANNEL_FAILED)
        assertEquals("dsh-chat-attention", ChatNotificationPolicy.CHANNEL_ATTENTION)
    }

    @Test fun lockedPostsCarryOnlyThePublicText() {
        for (processing in listOf(false, true)) {
            val shown = content(locked = true, processing = processing)
            assertEquals(AlertContent("App", "A step waits", "A step waits", null, showActions = false), shown)
        }
    }

    @Test fun unlockedPostsShowTheContentAndOfferButtonsOnlyForApprovals() {
        assertEquals(
            AlertContent("Secret session", "run: rm build", "run: rm build\nin /project", "run: rm build", true),
            content(),
        )
        assertFalse(content(canApprove = false).showActions)
        assertEquals("run: rm build", content(fullText = null).expandedText)
        assertEquals("Secret session", content(text = " ").summaryLine)
        assertEquals(
            AlertContent("Secret session", "Processing", "Processing", "Processing", false),
            content(processing = true),
        )
    }

    @Test fun lateRedeliveryKeepsTheTappedDecisionSilently() {
        assertTrue(isActionProcessing(canApprove = true, key = "e1", decidedKey = "e1"))
        assertFalse(isActionProcessing(canApprove = true, key = "e1", decidedKey = null))
        // Another request behind the same notification id is not the one that was answered.
        assertFalse(isActionProcessing(canApprove = true, key = "e2", decidedKey = "e1"))
        // Even announced as fresh, it neither rings again nor replaces the card by cancelling it.
        val redelivered = plan(processing = true, previous = ChatNotificationPolicy.CHANNEL_DONE)
        assertTrue(redelivered.onlyAlertOnce)
        assertFalse(redelivered.cancelExistingFirst)
        assertFalse(content(processing = true).showActions)
        assertEquals(ActionTapMode.IGNORE, decideActionTap(known = true, decided = true, locked = false))
    }

    @Test fun reconnectRedeliveryIsSilent() {
        val again = plan(reAlert = false, previous = ChatNotificationPolicy.CHANNEL_DONE)
        assertTrue(again.onlyAlertOnce)
        assertFalse(again.cancelExistingFirst)
    }

    @Test fun withdrawalDuringOwnDecisionWaitsForItsResult() {
        assertTrue(keepsOnWithdraw(decided = true))
        assertFalse(keepsOnWithdraw(decided = false))
        assertEquals(FinishActionMode.SHOW_RESULT, decideFinishAction(hasOwnDecision = true, result = "gone"))
        assertEquals(ActionStatus.EXPIRED, actionStatusFor("gone", "allowed-once"))
    }

    @Test fun answerArrivingAfterTheStatusOnlyClearsWhenSettled() {
        // The entry is gone once a result was shown (or the 20 s timeout fired).
        assertEquals(FinishActionMode.CANCEL_SHADE, decideFinishAction(hasOwnDecision = false, result = "handled"))
        assertEquals(FinishActionMode.CANCEL_SHADE, decideFinishAction(hasOwnDecision = false, result = "gone"))
        assertEquals(FinishActionMode.IGNORE, decideFinishAction(hasOwnDecision = false, result = "failed"))
    }

    @Test fun onlyDeliveredDecisionsExpire() {
        assertEquals(ActionStatus.ALLOWED, actionStatusFor("handled", "allowed-once"))
        assertEquals(ActionStatus.DECLINED, actionStatusFor("handled", "rejected"))
        assertEquals(ActionStatus.FAILED, actionStatusFor("failed", "allowed-once"))
        assertEquals(ActionStatus.FAILED, actionStatusFor("unknown", null))
        assertEquals(listOf(ActionStatus.ALLOWED, ActionStatus.DECLINED), ActionStatus.entries.filter { it.expires })
    }

    @Test fun buttonTapsNeverDispatchWithoutAKnownUndecidedUnlockedRequest() {
        assertEquals(ActionTapMode.REPORT_FAILED, decideActionTap(known = false, decided = false, locked = true))
        assertEquals(ActionTapMode.REPOST_LOCKED, decideActionTap(known = true, decided = false, locked = true))
        assertEquals(ActionTapMode.DISPATCH, decideActionTap(known = true, decided = false, locked = false))
    }

    @Test fun unlockRevealsOnlyPostsStillUpAndNeverAlertsAgain() {
        val deferred = linkedMapOf("kept" to "a", "withdrawn" to "b")
        assertEquals(listOf("a"), selectReveals(deferred, active = setOf("kept", "other")))
        val reveal = plan(isReveal = true, previous = ChatNotificationPolicy.CHANNEL_DONE)
        assertTrue(reveal.onlyAlertOnce)
        assertFalse(reveal.cancelExistingFirst)
    }

    @Test fun doNotDisturbStillAppliesToEveryKind() {
        val categories = listOf(
            plan(kind = "approval", attention = true),
            plan(kind = "question", attention = true),
            plan(kind = "failed", attention = false),
            plan(kind = "done", attention = false),
        ).map { it.category }
        assertEquals(
            listOf(Notification.CATEGORY_REMINDER, Notification.CATEGORY_REMINDER, Notification.CATEGORY_ERROR, null),
            categories,
        )
        assertNull(categories.firstOrNull { it == Notification.CATEGORY_ALARM || it == Notification.CATEGORY_CALL })
    }

    @Test fun summaryKeepsTheRecentActiveLines() {
        val lines = linkedMapOf(1 to "a", 2 to "b", 3 to "c")
        assertEquals(listOf("b", "c"), selectSummaryInboxLines(lines, activeIds = setOf(2), justPostedId = 3))
        assertEquals(listOf("b", "c"), selectSummaryInboxLines(lines, activeIds = emptySet(), maxLines = 2))
    }
}

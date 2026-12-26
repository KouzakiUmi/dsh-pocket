package io.github.kouzakiumi.dsh_pocket.shell

import android.app.Notification
import io.github.kouzakiumi.dsh_pocket.core.platform.notifications.ActionStatus
import io.github.kouzakiumi.dsh_pocket.core.platform.notifications.ChatNotificationPolicy
import io.github.kouzakiumi.dsh_pocket.core.protocol.PendingHostRequest
import io.github.kouzakiumi.dsh_pocket.nativeclient.ApprovalRequest
import io.github.kouzakiumi.dsh_pocket.nativeclient.ApprovalRequestedEvent
import io.github.kouzakiumi.dsh_pocket.nativeclient.HostEvent
import io.github.kouzakiumi.dsh_pocket.nativeclient.HostReadyEvent
import io.github.kouzakiumi.dsh_pocket.nativeclient.UserQuestion
import io.github.kouzakiumi.dsh_pocket.nativeclient.UserQuestionRequest
import io.github.kouzakiumi.dsh_pocket.nativeclient.UserQuestionRequestedEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShellNotificationAdapterTest {
    private fun alert(
        hostKey: String = "h1",
        sessionId: String = "s1",
        kind: ShellAlertKind = ShellAlertKind.DONE,
        key: String = if (kind.attention) "e1" else "turn",
        title: String = "Main chat",
        text: String = "Finished",
        publicText: String = "Public text",
        eventId: String? = if (kind.attention) key else null,
        canApprove: Boolean = kind == ShellAlertKind.APPROVAL,
        fullText: String? = null,
        cancelCause: String? = null,
        reAlert: Boolean = true,
        requestToken: Long? = null,
        turn: String? = null,
        endSeq: Int? = null,
    ) = ShellAlert(
        hostKey = hostKey,
        sessionId = sessionId,
        kind = kind,
        key = key,
        title = title,
        text = text,
        publicText = publicText,
        eventId = eventId,
        canApprove = canApprove,
        fullText = fullText,
        cancelCause = cancelCause,
        reAlert = reAlert,
        requestToken = requestToken,
        turn = turn,
        endSeq = endSeq,
    )

    private fun pendingTicket(sessionId: String, eventId: String, event: HostEvent): PendingHostRequest =
        PendingHostRequest::class.java
            .getDeclaredConstructor(String::class.java, String::class.java, HostEvent::class.java)
            .apply { isAccessible = true }
            .newInstance(sessionId, eventId, event)

    @Test fun deliveryGateSuppressesCurrentSessionUserStopAndAutoApprovals() {
        val viewed = ShellSessionTarget("h1", "s1")
        val prefs = ShellNotificationPrefs()
        assertTrue(prefs.liveEnabled)
        assertFalse(prefs.copy(live = false).liveEnabled)
        assertFalse(prefs.copy(enabled = false).liveEnabled)

        assertEquals(
            ShellAlertDelivery.NONE,
            decideShellAlertDelivery(alert(), prefs, foreground = true, viewed = viewed),
        )
        assertEquals(
            ShellAlertDelivery.BANNER,
            decideShellAlertDelivery(alert(sessionId = "s2"), prefs, foreground = true, viewed = viewed),
        )
        assertEquals(
            ShellAlertDelivery.BANNER,
            decideShellAlertDelivery(alert(hostKey = "h2", sessionId = "s1"), prefs, foreground = true, viewed = viewed),
        )
        assertEquals(
            ShellAlertDelivery.SYSTEM,
            decideShellAlertDelivery(alert(), prefs, foreground = false, viewed = viewed),
        )
        assertEquals(
            ShellAlertDelivery.NONE,
            decideShellAlertDelivery(alert(kind = ShellAlertKind.STOPPED, cancelCause = "user"), prefs, foreground = false, viewed = null),
        )
        assertEquals(
            ShellAlertDelivery.SYSTEM,
            decideShellAlertDelivery(alert(kind = ShellAlertKind.STOPPED, cancelCause = "hook"), prefs, foreground = false, viewed = null),
        )
        assertEquals(
            ShellAlertDelivery.NONE,
            decideShellAlertDelivery(alert(kind = ShellAlertKind.APPROVAL), prefs, foreground = false, viewed = null, autoApproved = true),
        )
        assertEquals(
            ShellAlertDelivery.SYSTEM,
            decideShellAlertDelivery(alert(kind = ShellAlertKind.QUESTION), prefs, foreground = false, viewed = null, autoApproved = true),
        )
        assertEquals(
            ShellAlertDelivery.NONE,
            decideShellAlertDelivery(alert(kind = ShellAlertKind.DONE), ShellNotificationPrefs(done = false), foreground = false, viewed = null),
        )
        assertEquals(
            ShellAlertDelivery.NONE,
            decideShellAlertDelivery(alert(kind = ShellAlertKind.APPROVAL), ShellNotificationPrefs(enabled = false), foreground = false, viewed = null),
        )
    }

    @Test fun notificationIdReservesZeroForGroupSummary() {
        assertNotEquals(0, notificationIdOf("turn"))
        assertNotEquals(0, notificationIdOf(""))
        // String with hashCode() == 0 maps to 1 so it never overwrites SUMMARY_ID (0).
        assertEquals(1, notificationIdOf(""))
    }

    @Test fun mutingApprovalsCancelsOnlyTheirPostsAndSuppressesDeferredRevealsAndPendingRetries() {
        val adapter = ShellNotificationAdapter()
        adapter.onHostChanged("h1")
        adapter.onLockedChanged(true)
        val grant = alert(kind = ShellAlertKind.APPROVAL, key = "approve", requestToken = 1L)
        val question = alert(kind = ShellAlertKind.QUESTION, key = "reply", requestToken = 2L)
        adapter.onAlert(grant)
        adapter.onAlert(question)
        val changes = adapter.onPrefsChanged(ShellNotificationPrefs(approval = false))
        val removed = changes.single() as ShellNotificationEffect.CancelSystem
        assertEquals("approve", removed.key)
        assertTrue(removed.attention)
        assertTrue(adapter.onAlert(grant).isEmpty())
        val reveals = adapter.onLockedChanged(false).filterIsInstance<ShellNotificationEffect.PostSystem>()
        assertTrue(reveals.none { it.key == "approve" })
        assertTrue(adapter.onPrefsChanged(ShellNotificationPrefs()).isEmpty())
        adapter.onForegroundChanged(true)
        assertTrue(adapter.onForegroundChanged(false).isEmpty())
        assertEquals("reply", (adapter.onWithdraw("h1|s1", "reply").single() as ShellNotificationEffect.CancelSystem).key)
        assertTrue(adapter.onWithdraw("h1|s1", "approve").isEmpty())
    }

    @Test fun errorAndStopShareOneSettingAndMutingClearsQueuedAndInactiveNotifications() {
        val adapter = ShellNotificationAdapter()
        val reduced = ShellNotificationPrefs(failed = false, question = false)
        assertFalse(reduced.allows(ShellAlertKind.STOPPED))
        assertFalse(reduced.allows(ShellAlertKind.FAILED))
        assertTrue(reduced.allows(ShellAlertKind.DONE))
        assertTrue(reduced.allows(ShellAlertKind.APPROVAL))
        adapter.onHostChanged("h1")
        adapter.onForegroundChanged(true)
        adapter.onAlert(alert(kind = ShellAlertKind.QUESTION))
        adapter.onAlert(alert(kind = ShellAlertKind.FAILED, endSeq = 3))
        adapter.onViewedSessionChanged(ShellSessionTarget("h1", "s2"))
        adapter.onInactiveChanged(true)
        adapter.onAlert(alert(sessionId = "s2", kind = ShellAlertKind.STOPPED, endSeq = 4))
        adapter.onPrefsChanged(reduced)
        adapter.onPrefsChanged(ShellNotificationPrefs())
        assertTrue(adapter.onForegroundChanged(false).isEmpty())
        val done = alert(endSeq = 8)
        assertTrue(adapter.onAlert(done).isNotEmpty())
        adapter.onPrefsChanged(ShellNotificationPrefs(enabled = false))
        adapter.onPrefsChanged(ShellNotificationPrefs())
        assertTrue(adapter.onAlert(done).isEmpty())
    }

    @Test fun pendingRequestConvertsApprovalsAndQuestionsAndIgnoresOtherEvents() {
        val approval = ApprovalRequest(
            eventId = "ap-1",
            sessionId = "s1",
            toolName = "bash",
            displayReason = mapOf("zh" to "允许运行命令？", "en" to "Allow command?"),
        )
        val approvalAlert = checkNotNull(
            alertFromPendingRequest(
                hostKey = "h1",
                request = pendingTicket("s1", "ap-1", ApprovalRequestedEvent(approval)),
                sessionTitle = "Build",
                approvalPublicText = "Approval needed",
                questionText = "Question waiting",
                questionPublicText = "Question needed",
                requestToken = 7L,
                locale = "zh",
            ),
        )
        assertEquals(ShellAlertKind.APPROVAL, approvalAlert.kind)
        assertTrue(approvalAlert.canApprove)
        assertEquals("允许运行命令？", approvalAlert.text)
        assertEquals("允许运行命令？", approvalAlert.fullText)
        assertEquals(7L, approvalAlert.requestToken)

        val question = UserQuestionRequest(
            eventId = "q-1",
            sessionId = "s1",
            questions = listOf(UserQuestion("q1", "Ship it?")),
        )
        val questionAlert = checkNotNull(
            alertFromPendingRequest(
                hostKey = "h1",
                request = pendingTicket("s1", "q-1", UserQuestionRequestedEvent(question)),
                sessionTitle = "Build",
                approvalPublicText = "Approval needed",
                questionText = "Question waiting",
                questionPublicText = "Question needed",
            ),
        )
        assertEquals(ShellAlertKind.QUESTION, questionAlert.kind)
        assertFalse(questionAlert.canApprove)
        assertEquals("Ship it?", questionAlert.text)

        val emptyQuestion = UserQuestionRequest("q-2", "s1", listOf(UserQuestion("q2", " ")))
        assertEquals(
            "Question waiting",
            alertFromPendingRequest(
                hostKey = "h1",
                request = pendingTicket("s1", "q-2", UserQuestionRequestedEvent(emptyQuestion)),
                sessionTitle = "Build",
                approvalPublicText = "Approval needed",
                questionText = "Question waiting",
                questionPublicText = "Question needed",
            )?.text,
        )
        assertNull(
            alertFromPendingRequest(
                hostKey = "h1",
                request = pendingTicket("s1", "r-1", HostReadyEvent("c1", "/")),
                sessionTitle = "Build",
                approvalPublicText = "Approval needed",
                questionText = "Question waiting",
                questionPublicText = "Question needed",
            ),
        )
    }

    @Test fun duplicateTerminalAlertsAndViewedTurnReplaysAreSuppressed() {
        val adapter = ShellNotificationAdapter()
        adapter.onHostChanged("h1")
        adapter.onForegroundChanged(false)

        val first = adapter.onAlert(alert(endSeq = 12, turn = "t1"))
        assertEquals(1, first.size)
        val post = first.single() as ShellNotificationEffect.PostSystem
        assertEquals(ChatNotificationPolicy.CHANNEL_DONE, post.plan.channelId)
        assertFalse(post.plan.onlyAlertOnce)
        assertTrue(adapter.onAlert(alert(endSeq = 12, turn = "t1")).isEmpty())
        assertTrue(adapter.onAlert(alert(turn = "t2")).size == 1)
        assertTrue(adapter.onAlert(alert(turn = "t2")).isEmpty())

        // Turn completed while actively viewing the session stays silent and suppresses replays.
        adapter.onForegroundChanged(true)
        adapter.onViewedSessionChanged(ShellSessionTarget("h1", "s1"))
        assertTrue(adapter.onAlert(alert(endSeq = 20, turn = "t3")).isEmpty())
        adapter.onForegroundChanged(false)
        assertTrue(adapter.onAlert(alert(endSeq = 20, turn = "t3")).isEmpty())
    }

    @Test fun withdrawingARequestNamedTurnLeavesTheResultAndItsChannelIntact() {
        val adapter = ShellNotificationAdapter()
        adapter.onHostChanged("h1")
        val done = adapter.onAlert(alert(endSeq = 1)).single() as ShellNotificationEffect.PostSystem
        val request = adapter.onAlert(alert(kind = ShellAlertKind.QUESTION, key = "turn", text = "Question"))
            .single() as ShellNotificationEffect.PostSystem
        assertNotEquals(done.id, request.id)
        assertFalse(request.plan.cancelExistingFirst)
        val withdrawn = adapter.onWithdraw(request.group, request.key).single() as ShellNotificationEffect.CancelSystem
        assertTrue(withdrawn.attention)
        assertEquals(listOf(done.alert.text), withdrawn.summaryLines)
        val failed = adapter.onAlert(alert(kind = ShellAlertKind.FAILED, endSeq = 2))
            .single() as ShellNotificationEffect.PostSystem
        assertTrue(failed.plan.cancelExistingFirst)
        assertEquals(done.id, failed.id)
    }

    @Test fun channelChangeFromDoneToFailedCancelsExistingFirst() {
        val adapter = ShellNotificationAdapter(accentColor = 0xFF112233.toInt())
        adapter.onHostChanged("h1")
        adapter.onForegroundChanged(false)

        val done = adapter.onAlert(alert(kind = ShellAlertKind.DONE, key = "turn", endSeq = 1))
            .single() as ShellNotificationEffect.PostSystem
        assertEquals(ChatNotificationPolicy.CHANNEL_DONE, done.plan.channelId)

        val failed = adapter.onAlert(alert(kind = ShellAlertKind.FAILED, key = "turn", endSeq = 2, text = "Timed out"))
            .single() as ShellNotificationEffect.PostSystem
        assertEquals(ChatNotificationPolicy.CHANNEL_FAILED, failed.plan.channelId)
        assertTrue(failed.plan.cancelExistingFirst)
        assertFalse(failed.plan.onlyAlertOnce)
        assertEquals(ChatNotificationPolicy.FAILED_COLOR_ARGB, failed.plan.colorArgb)
        assertEquals(Notification.CATEGORY_ERROR, failed.plan.category)
    }

    @Test fun backgroundTransitionMigratesBannersInactiveTerminalsAndPendingRequests() {
        var now = 1_000L
        val adapter = ShellNotificationAdapter(clockMs = { now }, inactiveBufferTtlMs = 5_000L)
        adapter.onHostChanged("h1")
        adapter.onForegroundChanged(true)
        adapter.onViewedSessionChanged(ShellSessionTarget("h1", "s1"))

        // Quiet while viewing s1, kept pending for background transition.
        assertTrue(adapter.onAlert(alert(sessionId = "s1", kind = ShellAlertKind.QUESTION, key = "q1", requestToken = 1L)).isEmpty())
        // Duplicate delivery with same token stays silent.
        assertTrue(adapter.onAlert(alert(sessionId = "s1", kind = ShellAlertKind.QUESTION, key = "q1", requestToken = 1L)).isEmpty())

        // Other sessions show one foreground banner at a time and queue the rest.
        val b1 = adapter.onAlert(alert(sessionId = "s2", kind = ShellAlertKind.DONE, key = "turn", endSeq = 1))
        assertEquals(1, b1.size)
        assertTrue(b1.single() is ShellNotificationEffect.ShowBanner)
        assertTrue(adapter.onAlert(alert(sessionId = "s3", kind = ShellAlertKind.FAILED, key = "turn", endSeq = 2)).isEmpty())

        // Inactive transition buffers terminal alert on the viewed session until background or resume.
        adapter.onInactiveChanged(true)
        assertTrue(adapter.onAlert(alert(sessionId = "s1", kind = ShellAlertKind.DONE, key = "turn", endSeq = 3)).isEmpty())
        // Expired inactive entry is dropped.
        now = 1_000L
        val migrated = adapter.onForegroundChanged(false).filterIsInstance<ShellNotificationEffect.PostSystem>()
        assertEquals(setOf("h1|s2", "h1|s3", "h1|s1"), migrated.map { it.group }.toSet())
        assertEquals(4, migrated.size) // s2 done, s3 failed, s1 done, s1 question
    }

    @Test fun expiredInactiveTerminalIsDroppedAndResumeClearsBuffer() {
        var now = 0L
        val adapter = ShellNotificationAdapter(clockMs = { now }, inactiveBufferTtlMs = 2_000L)
        adapter.onHostChanged("h1")
        adapter.onForegroundChanged(true)
        adapter.onViewedSessionChanged(ShellSessionTarget("h1", "s1"))

        adapter.onInactiveChanged(true)
        assertTrue(adapter.onAlert(alert(endSeq = 1)).isEmpty())
        now = 5_000L
        assertTrue(adapter.onForegroundChanged(false).isEmpty())

        // Resuming from inactive drops the buffered terminal even within TTL.
        adapter.onForegroundChanged(true)
        adapter.onInactiveChanged(true)
        assertTrue(adapter.onAlert(alert(endSeq = 2)).isEmpty())
        adapter.onInactiveChanged(false)
        assertTrue(adapter.onForegroundChanged(false).isEmpty())
    }

    @Test fun duplicateRequestTokenAndReconnectRepostsAvoidDoubleAlerting() {
        val adapter = ShellNotificationAdapter()
        adapter.onHostChanged("h1")
        adapter.onForegroundChanged(false)

        val first = adapter.onAlert(alert(kind = ShellAlertKind.APPROVAL, key = "e1", requestToken = 10L))
        assertEquals(1, first.size)
        // Exact same token never posts twice.
        assertTrue(adapter.onAlert(alert(kind = ShellAlertKind.APPROVAL, key = "e1", requestToken = 10L)).isEmpty())
        // Byte-identical reconnect re-announcement also skips re-post.
        assertTrue(adapter.onAlert(alert(kind = ShellAlertKind.APPROVAL, key = "e1", requestToken = 11L, reAlert = false)).isEmpty())
        // Changed text on reconnect updates silently (onlyAlertOnce = true, cancelExistingFirst = false).
        val updated = adapter.onAlert(
            alert(kind = ShellAlertKind.APPROVAL, key = "e1", text = "Updated", requestToken = 12L, reAlert = false),
        ).single() as ShellNotificationEffect.PostSystem
        assertTrue(updated.plan.onlyAlertOnce)
        assertFalse(updated.plan.cancelExistingFirst)
        assertEquals("Updated", updated.content.text)
    }

    @Test fun lockRedactsAndUnlockRevealsOnlyActiveEntriesSilently() {
        var now = 100L
        val adapter = ShellNotificationAdapter(appName = "DSH Pocket", clockMs = { now })
        adapter.onHostChanged("h1")
        adapter.onForegroundChanged(false)
        adapter.onLockedChanged(true)

        val kept = adapter.onAlert(alert(kind = ShellAlertKind.APPROVAL, key = "keep", text = "rm -rf build", publicText = "Approval waits"))
            .single() as ShellNotificationEffect.PostSystem
        assertEquals("DSH Pocket", kept.content.title)
        assertEquals("Approval waits", kept.content.text)
        assertNull(kept.content.summaryLine)
        assertFalse(kept.content.showActions)

        now = 200L
        adapter.onAlert(alert(kind = ShellAlertKind.QUESTION, key = "gone", text = "Secret?", publicText = "Question waits"))
        val cancelled = adapter.onWithdraw("h1|s1", "gone")
        assertTrue(cancelled.single() is ShellNotificationEffect.CancelSystem)

        now = 999L
        val reveals = adapter.onLockedChanged(false).filterIsInstance<ShellNotificationEffect.PostSystem>()
        assertEquals(listOf("keep"), reveals.map { it.key })
        assertEquals(100L, reveals.single().postedAtMs)
        assertTrue(reveals.single().isReveal)
        assertTrue(reveals.single().plan.onlyAlertOnce)
        assertFalse(reveals.single().plan.cancelExistingFirst)
        assertTrue(reveals.single().content.showActions)
        assertEquals("rm -rf build", reveals.single().content.text)
    }

    @Test fun approvalTapRedeliveryWithdrawAndFinishFollowSharedPolicy() {
        val adapter = ShellNotificationAdapter(
            processingText = "Working",
            actionFailedText = "Failed",
            allowedText = "Allowed",
            declinedText = "Declined",
            expiredText = "Expired",
        )
        adapter.onHostChanged("h1")
        adapter.onForegroundChanged(false)

        // Unknown request reports failure.
        val unknown = adapter.onActionTap("h1|s1", "missing", "allowed-once").single() as ShellNotificationEffect.UpdateActionStatus
        assertEquals("Failed", unknown.text)
        assertFalse(unknown.expire)

        adapter.onAlert(alert(kind = ShellAlertKind.APPROVAL, key = "ap1", requestToken = 1L))
        // Tapping while locked reposts without actions instead of dispatching.
        adapter.onLockedChanged(true)
        val repost = adapter.onActionTap("h1|s1", "ap1", "allowed-once").single() as ShellNotificationEffect.PostSystem
        assertFalse(repost.content.showActions)
        assertTrue(repost.plan.onlyAlertOnce)

        // Unlocking and tapping dispatches once.
        adapter.onLockedChanged(false)
        val tapped = adapter.onActionTap("h1|s1", "ap1", "allowed-once")
        assertEquals(2, tapped.size)
        assertTrue(tapped[0] is ShellNotificationEffect.UpdateActionStatus)
        assertEquals("Working", (tapped[0] as ShellNotificationEffect.UpdateActionStatus).text)
        val dispatch = tapped[1] as ShellNotificationEffect.DispatchApproval
        assertEquals("ap1", dispatch.requestId)
        assertEquals("allowed-once", dispatch.decision)
        assertEquals(1L, dispatch.requestToken)

        // Second tap is ignored.
        assertTrue(adapter.onActionTap("h1|s1", "ap1", "rejected").isEmpty())

        // Redelivery keeps processing state silently without buttons.
        val redelivered = adapter.onAlert(alert(kind = ShellAlertKind.APPROVAL, key = "ap1", requestToken = 2L))
            .single() as ShellNotificationEffect.PostSystem
        assertTrue(redelivered.plan.onlyAlertOnce)
        assertFalse(redelivered.content.showActions)
        assertEquals("Working", redelivered.content.text)

        // Withdraw while own decision is in flight keeps the shade notification up.
        assertTrue(adapter.onWithdraw("h1|s1", "ap1").isEmpty())

        // Settling shows Allowed and expires.
        val done = adapter.onFinishAction("h1|s1", "ap1", "handled").single() as ShellNotificationEffect.UpdateActionStatus
        assertEquals(ActionStatus.ALLOWED, done.status)
        assertEquals("Allowed", done.text)
        assertTrue(done.expire)

        // Late finish for an entry without an own decision cancels only when settled.
        adapter.onAlert(alert(kind = ShellAlertKind.APPROVAL, key = "ap2", requestToken = 3L))
        assertTrue(adapter.onFinishAction("h1|s1", "ap2", "failed").isEmpty())
        assertTrue(adapter.onFinishAction("h1|s1", "ap2", "gone").single() is ShellNotificationEffect.CancelSystem)
    }

    @Test fun viewingSessionClearsOnlyNonDecidedNotifications() {
        val adapter = ShellNotificationAdapter()
        adapter.onHostChanged("h1")
        adapter.onForegroundChanged(false)
        adapter.onAlert(alert(kind = ShellAlertKind.APPROVAL, key = "decided"))
        adapter.onAlert(alert(kind = ShellAlertKind.QUESTION, key = "other"))
        adapter.onActionTap("h1|s1", "decided", "allowed-once")

        adapter.onViewedSessionChanged(ShellSessionTarget("h1", "s1"))
        val effects = adapter.onForegroundChanged(true)
        assertEquals(listOf("other"), effects.filterIsInstance<ShellNotificationEffect.CancelSystem>().map { it.key })

        // With no in-flight decision left after finishing, opening cancels the whole group.
        adapter.onFinishAction("h1|s1", "decided", "handled")
        adapter.onForegroundChanged(false)
        adapter.onAlert(alert(sessionId = "s2", key = "k2", kind = ShellAlertKind.DONE, endSeq = 1))
        adapter.onForegroundChanged(true)
        val groupEffects = adapter.onViewedSessionChanged(ShellSessionTarget("h1", "s2"))
        assertEquals(listOf(ShellNotificationEffect.CancelGroup("h1|s2")), groupEffects)
    }

    @Test fun hostChangeAndDisablePrefsIsolateStateAndClearShade() {
        val adapter = ShellNotificationAdapter()
        adapter.onHostChanged("h1")
        adapter.onForegroundChanged(false)
        adapter.onAlert(alert(hostKey = "h1", sessionId = "s1", endSeq = 1))
        // Mismatched host alerts are ignored.
        assertTrue(adapter.onAlert(alert(hostKey = "h2", sessionId = "s1", endSeq = 2)).isEmpty())

        // Host switch cancels previous host groups and allows the same session/endSeq on the new host.
        assertEquals(listOf(ShellNotificationEffect.CancelGroup("h1|s1")), adapter.onHostChanged("h2"))
        assertEquals(1, adapter.onAlert(alert(hostKey = "h2", sessionId = "s1", endSeq = 1)).size)

        // Disabling notifications clears everything.
        assertEquals(listOf(ShellNotificationEffect.CancelAll), adapter.onPrefsChanged(ShellNotificationPrefs(enabled = false)))
        assertTrue(adapter.onAlert(alert(hostKey = "h2", sessionId = "s1", endSeq = 3)).isEmpty())

        // Disconnect clears host state cleanly.
        assertEquals(listOf(ShellNotificationEffect.CancelAll), adapter.onHostChanged(null))
    }

    @Test fun bannerQueueAdvancesAndSummaryCapsAtMaxLines() {
        val adapter = ShellNotificationAdapter()
        adapter.onHostChanged("h1")
        adapter.onForegroundChanged(true)
        adapter.onViewedSessionChanged(ShellSessionTarget("h1", "s1"))

        val first = adapter.onAlert(alert(sessionId = "s2", text = "One", endSeq = 1))
        assertTrue(first.single() is ShellNotificationEffect.ShowBanner)
        assertTrue(adapter.onAlert(alert(sessionId = "s3", text = "Two", endSeq = 2)).isEmpty())
        val next = adapter.onBannerDismissed().single() as ShellNotificationEffect.ShowBanner
        assertEquals("s3", next.alert.sessionId)
        assertTrue(adapter.onBannerDismissed().isEmpty())

        adapter.onForegroundChanged(false)
        var lastPost: ShellNotificationEffect.PostSystem? = null
        for (i in 1..(ChatNotificationPolicy.MAX_SUMMARY_LINES + 2)) {
            lastPost = adapter.onAlert(
                alert(sessionId = "s9", kind = ShellAlertKind.QUESTION, key = "q$i", text = "Line $i", requestToken = i.toLong()),
            ).single() as ShellNotificationEffect.PostSystem
        }
        assertEquals(
            (3..(ChatNotificationPolicy.MAX_SUMMARY_LINES + 2)).map { "Line $it" },
            checkNotNull(lastPost).summaryLines,
        )
    }
}

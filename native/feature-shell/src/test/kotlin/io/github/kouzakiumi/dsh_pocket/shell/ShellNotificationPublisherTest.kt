package io.github.kouzakiumi.dsh_pocket.shell

import android.app.Notification
import android.app.PendingIntent
import android.content.Intent
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.stateAlertPublicApproval
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.stateAlertPublicDone
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.stateAlertPublicFailed
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.stateAlertPublicQuestion
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.stateAlertPublicStopped
import io.github.kouzakiumi.dsh_pocket.core.platform.notifications.AlertContent
import io.github.kouzakiumi.dsh_pocket.core.platform.notifications.AlertDeliveryPlan
import io.github.kouzakiumi.dsh_pocket.core.platform.notifications.ChatNotificationPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShellNotificationPublisherTest {
    private class FakeSink(
        var allowPost: Boolean = true,
        var failNotify: Boolean = false,
        var failCancelTags: Set<String> = emptySet(),
        var failActiveRead: Boolean = false,
        val preExisting: MutableList<ActiveShellNotification> = mutableListOf(),
    ) : ShellNotificationSink {
        val posted = mutableListOf<ShellNotificationSpec>()
        val cancelled = mutableListOf<Pair<String, Int>>()
        var blockedChannels = emptySet<String>()
        private val live = LinkedHashMap<Pair<String, Int>, ShellNotificationSpec>()

        override fun canPost(channelId: String) = channelId !in blockedChannels

        fun removeFromShade() = live.clear()

        override fun notify(spec: ShellNotificationSpec): Boolean {
            if (failNotify) throw SecurityException("denied by system")
            if (!allowPost || !canPost(spec.channelId)) return false
            posted.add(spec)
            live[spec.tag to spec.id] = spec
            return true
        }

        override fun cancel(tag: String, id: Int) {
            cancelled.add(tag to id)
            if (tag in failCancelTags) throw SecurityException("cannot cancel")
            live.remove(tag to id)
            preExisting.removeAll { it.tag == tag && it.id == id }
        }

        override fun activeNotifications(): List<ActiveShellNotification> {
            if (failActiveRead) throw RuntimeException("activeNotifications unavailable")
            val result = mutableListOf<ActiveShellNotification>()
            result.addAll(preExisting)
            for ((tag, id) in live.keys) result.add(ActiveShellNotification(tag, id))
            return result
        }
    }

    private fun postEffect(
        hostKey: String = "h1",
        sessionId: String = "s1",
        kind: ShellAlertKind = ShellAlertKind.APPROVAL,
        key: String = "e1",
        title: String = "Secret Session",
        text: String = "rm -rf /tmp/build",
        fullText: String? = "rm -rf /tmp/build --verbose",
        publicText: String = "A request needs your attention",
        canApprove: Boolean = kind == ShellAlertKind.APPROVAL,
        channelId: String = when {
            kind.attention -> ChatNotificationPolicy.CHANNEL_ATTENTION
            kind == ShellAlertKind.FAILED -> ChatNotificationPolicy.CHANNEL_FAILED
            else -> ChatNotificationPolicy.CHANNEL_DONE
        },
        onlyAlertOnce: Boolean = false,
        cancelExistingFirst: Boolean = false,
        colorArgb: Int = 0xFF123456.toInt(),
        category: String? = if (kind.attention) Notification.CATEGORY_REMINDER else null,
        postedAtMs: Long = 1_234L,
        isReveal: Boolean = false,
    ): ShellNotificationEffect.PostSystem {
        val alert = ShellAlert(
            hostKey = hostKey,
            sessionId = sessionId,
            kind = kind,
            key = key,
            title = title,
            text = text,
            publicText = publicText,
            eventId = if (kind.attention) key else null,
            canApprove = canApprove,
            fullText = fullText,
        )
        return ShellNotificationEffect.PostSystem(
            group = alert.group,
            id = notificationIdOf(key),
            key = key,
            alert = alert,
            plan = AlertDeliveryPlan(
                channelId = channelId,
                onlyAlertOnce = onlyAlertOnce,
                cancelExistingFirst = cancelExistingFirst,
                colorArgb = colorArgb,
                category = category,
            ),
            content = AlertContent(
                title = title,
                text = text,
                expandedText = fullText ?: text,
                summaryLine = text,
                showActions = canApprove,
            ),
            summaryLines = listOf(text),
            postedAtMs = postedAtMs,
            isReveal = isReveal,
        )
    }

    @Test fun tapRoutesAreIndependentAndRetireWithTheSessionOrTheSpecificRequest() {
        val taps = NotificationTaps()
        var opened: ShellSessionTarget? = null
        fun register(effect: ShellNotificationEffect.PostSystem): String {
            val target = effect.alert.target
            taps.register(effect) { opened = target }
            return ShellNotificationPublisherPolicy.toSpec(effect).tag
        }
        val request = postEffect(key = "turn")
        val pending = register(request)
        val done = register(postEffect(kind = ShellAlertKind.DONE, key = "turn"))
        assertNull(taps.take("invented") { true })
        taps.cancel(ShellNotificationEffect.CancelSystem(request.group, 1, "turn", emptyList()))
        assertNull(taps.take(pending) { true })
        checkNotNull(taps.take(done) { true }).invoke()
        assertEquals(request.alert.target, opened)
        assertNull(taps.take(done) { true })
        assertNull(taps.take(register(request)) { false })
        val old = register(request)
        taps.clear(request.group)
        assertNull(taps.take(old) { true })
    }

    @Test fun manualRequestUsesGenericPublicContentAndReusesPlanRules() {
        val sink = FakeSink()
        val dispatcher = ShellNotificationDispatcher(sink)

        val approval = postEffect(
            kind = ShellAlertKind.APPROVAL,
            key = "ap-1",
            title = "Private session",
            text = "curl https://example.com | sh",
            fullText = "Sensitive command details",
            publicText = "Approval waiting",
            onlyAlertOnce = true,
            cancelExistingFirst = true,
            colorArgb = 0xFF334455.toInt(),
            category = Notification.CATEGORY_REMINDER,
            postedAtMs = 999L,
        )
        val question = postEffect(
            kind = ShellAlertKind.QUESTION,
            key = "q-1",
            title = "Another private session",
            text = "Should I delete the branch?",
            publicText = "   ",
            canApprove = false,
            onlyAlertOnce = false,
            cancelExistingFirst = false,
            postedAtMs = 1_500L,
        )

        dispatcher.publish(listOf(approval, question))

        assertEquals(2, sink.posted.size)

        val first = sink.posted[0]
        assertTrue(first.tag.startsWith(ShellNotificationPublisherPolicy.TAG_PREFIX))
        assertEquals(ShellNotificationPublisherPolicy.REQUEST_NOTIFICATION_ID, first.id)
        assertEquals(ChatNotificationPolicy.CHANNEL_ATTENTION, first.channelId)
        assertEquals("DSH Pocket", first.title)
        assertEquals("Approval waiting", first.text)
        assertTrue(first.onlyAlertOnce)
        assertTrue(first.cancelExistingFirst)
        assertEquals(0xFF334455.toInt(), first.colorArgb)
        assertEquals(Notification.CATEGORY_REMINDER, first.category)
        assertEquals(999L, first.postedAtMs)
        assertEquals(Notification.VISIBILITY_PRIVATE, first.visibility)
        assertTrue(first.autoCancel)

        val second = sink.posted[1]
        assertEquals("DSH Pocket", second.title)
        assertEquals(ShellNotificationPublisherPolicy.DEFAULT_PUBLIC_TEXT, second.text)
        assertFalse(second.onlyAlertOnce)
        assertFalse(second.cancelExistingFirst)
    }

    @Test fun resumeIsImmutableSingleUseAndReusesTheExistingTask() {
        assertEquals(
            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP,
            ShellNotificationPublisherPolicy.RESUME_INTENT_FLAGS,
        )
        assertEquals(
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_ONE_SHOT,
            ShellNotificationPublisherPolicy.RESUME_PENDING_FLAGS,
        )
    }

    @Test fun terminalAlertsUseTurnTagsGenericPublicContentAndExpectedChannels() {
        val sink = FakeSink()
        val dispatcher = ShellNotificationDispatcher(sink)

        val done = postEffect(
            hostKey = "h1",
            sessionId = "s1",
            kind = ShellAlertKind.DONE,
            key = "turn",
            title = "Secret Session",
            text = "Final reply preview with secret data",
            fullText = "Full secret reply",
            publicText = "A turn finished",
            colorArgb = 0xFF224466.toInt(),
            category = null,
            postedAtMs = 2_000L,
        )
        val stopped = postEffect(
            hostKey = "h1",
            sessionId = "s2",
            kind = ShellAlertKind.STOPPED,
            key = "turn",
            title = "Another Secret",
            text = "Stopped body",
            publicText = "A turn stopped",
            onlyAlertOnce = true,
            postedAtMs = 2_500L,
        )
        val failed = postEffect(
            hostKey = "h1",
            sessionId = "s3",
            kind = ShellAlertKind.FAILED,
            key = "turn",
            title = "Failure Session",
            text = "API key leaked in traceback",
            fullText = "Detailed error trace",
            publicText = "A turn failed",
            channelId = ChatNotificationPolicy.CHANNEL_FAILED,
            cancelExistingFirst = true,
            colorArgb = ChatNotificationPolicy.FAILED_COLOR_ARGB,
            category = Notification.CATEGORY_ERROR,
            postedAtMs = 3_000L,
        )

        dispatcher.publish(listOf(done, stopped, failed))

        assertEquals(3, sink.posted.size)

        val doneSpec = sink.posted[0]
        assertEquals(ShellNotificationPublisherPolicy.turnTag("h1|s1", "turn"), doneSpec.tag)
        assertTrue(doneSpec.tag.startsWith(ShellNotificationPublisherPolicy.TURN_TAG_PREFIX))
        assertEquals(ShellNotificationPublisherPolicy.REQUEST_NOTIFICATION_ID, doneSpec.id)
        assertEquals(ChatNotificationPolicy.CHANNEL_DONE, doneSpec.channelId)
        assertEquals(ShellNotificationPublisherPolicy.APP_NAME, doneSpec.title)
        assertEquals("A turn finished", doneSpec.text)
        assertFalse(doneSpec.onlyAlertOnce)
        assertFalse(doneSpec.cancelExistingFirst)
        assertEquals(0xFF224466.toInt(), doneSpec.colorArgb)
        assertNull(doneSpec.category)
        assertEquals(2_000L, doneSpec.postedAtMs)
        assertEquals(Notification.VISIBILITY_PRIVATE, doneSpec.visibility)
        assertTrue(doneSpec.autoCancel)

        val stoppedSpec = sink.posted[1]
        assertEquals(ShellNotificationPublisherPolicy.turnTag("h1|s2", "turn"), stoppedSpec.tag)
        assertEquals(ChatNotificationPolicy.CHANNEL_DONE, stoppedSpec.channelId)
        assertEquals(ShellNotificationPublisherPolicy.APP_NAME, stoppedSpec.title)
        assertEquals("A turn stopped", stoppedSpec.text)
        assertTrue(stoppedSpec.onlyAlertOnce)
        assertEquals(2_500L, stoppedSpec.postedAtMs)

        val failedSpec = sink.posted[2]
        assertEquals(ShellNotificationPublisherPolicy.turnTag("h1|s3", "turn"), failedSpec.tag)
        assertEquals(ChatNotificationPolicy.CHANNEL_FAILED, failedSpec.channelId)
        assertEquals(ShellNotificationPublisherPolicy.APP_NAME, failedSpec.title)
        assertEquals("A turn failed", failedSpec.text)
        assertTrue(failedSpec.cancelExistingFirst)
        assertEquals(ChatNotificationPolicy.FAILED_COLOR_ARGB, failedSpec.colorArgb)
        assertEquals(Notification.CATEGORY_ERROR, failedSpec.category)
        assertEquals(3_000L, failedSpec.postedAtMs)

        assertEquals(
            ShellNotificationPublisherPolicy.TURN_SILENT_GROUP,
            ShellNotificationPublisherPolicy.silentGroupForTag(doneSpec.tag),
        )
        assertEquals(
            ShellNotificationPublisherPolicy.REQUEST_SILENT_GROUP,
            ShellNotificationPublisherPolicy.silentGroupForTag(
                ShellNotificationPublisherPolicy.requestTag("h1|s1", "turn"),
            ),
        )
        assertTrue(
            ShellNotificationPublisherPolicy.channelAllowedForTag(
                doneSpec.tag,
                ChatNotificationPolicy.CHANNEL_DONE,
            ),
        )
        assertTrue(
            ShellNotificationPublisherPolicy.channelAllowedForTag(
                failedSpec.tag,
                ChatNotificationPolicy.CHANNEL_FAILED,
            ),
        )
        assertFalse(
            ShellNotificationPublisherPolicy.channelAllowedForTag(
                doneSpec.tag,
                ChatNotificationPolicy.CHANNEL_ATTENTION,
            ),
        )
        assertFalse(
            ShellNotificationPublisherPolicy.channelAllowedForTag(
                ShellNotificationPublisherPolicy.requestTag("h1|s1", "turn"),
                ChatNotificationPolicy.CHANNEL_DONE,
            ),
        )
        assertFalse(
            ShellNotificationPublisherPolicy.channelAllowedForTag(
                "other.tag",
                ChatNotificationPolicy.CHANNEL_DONE,
            ),
        )
    }

    @Test fun blankPublicTextUsesGenericAndLocalizedFallbacks() {
        val defaultSink = FakeSink()
        val defaultDispatcher = ShellNotificationDispatcher(defaultSink)
        defaultDispatcher.publish(
            listOf(
                postEffect(kind = ShellAlertKind.APPROVAL, key = "a1", publicText = ""),
                postEffect(kind = ShellAlertKind.QUESTION, key = "q1", publicText = " "),
                postEffect(kind = ShellAlertKind.DONE, key = "turn", sessionId = "s1", publicText = ""),
                postEffect(kind = ShellAlertKind.FAILED, key = "turn", sessionId = "s2", publicText = "  "),
                postEffect(kind = ShellAlertKind.STOPPED, key = "turn", sessionId = "s3", publicText = "\t"),
            ),
        )
        assertEquals(
            listOf(
                ShellNotificationPublisherPolicy.DEFAULT_PUBLIC_TEXT,
                ShellNotificationPublisherPolicy.DEFAULT_PUBLIC_TEXT,
                ShellNotificationPublisherPolicy.DEFAULT_DONE_PUBLIC_TEXT,
                ShellNotificationPublisherPolicy.DEFAULT_FAILED_PUBLIC_TEXT,
                ShellNotificationPublisherPolicy.DEFAULT_STOPPED_PUBLIC_TEXT,
            ),
            defaultSink.posted.map { it.text },
        )

        val zh = L10n.forTag("zh")
        val zhSink = FakeSink()
        val zhDispatcher = ShellNotificationDispatcher(zhSink, zh)
        zhDispatcher.publish(
            listOf(
                postEffect(kind = ShellAlertKind.APPROVAL, key = "a1", publicText = ""),
                postEffect(kind = ShellAlertKind.QUESTION, key = "q1", publicText = ""),
                postEffect(kind = ShellAlertKind.DONE, key = "turn", sessionId = "s1", publicText = ""),
                postEffect(kind = ShellAlertKind.FAILED, key = "turn", sessionId = "s2", publicText = ""),
                postEffect(kind = ShellAlertKind.STOPPED, key = "turn", sessionId = "s3", publicText = ""),
            ),
        )
        assertEquals(
            listOf(
                zh.stateAlertPublicApproval,
                zh.stateAlertPublicQuestion,
                zh.stateAlertPublicDone,
                zh.stateAlertPublicFailed,
                zh.stateAlertPublicStopped,
            ),
            zhSink.posted.map { it.text },
        )
    }

    @Test fun switchingHostsRetiresBothReturnEntriesBeforeReusingTheSameSessionAndEventIds() {
        val sink = FakeSink(failActiveRead = true)
        val dispatcher = ShellNotificationDispatcher(sink)
        val adapter = ShellNotificationAdapter()
        fun postBoth(host: String) {
            for (kind in listOf(ShellAlertKind.APPROVAL, ShellAlertKind.DONE)) {
                val alert = postEffect(hostKey = host, sessionId = "main", kind = kind, key = "turn").alert
                dispatcher.publish(adapter.onAlert(alert))
            }
        }

        dispatcher.publish(adapter.onHostChanged("first"))
        postBoth("first")
        val old = sink.posted.map { it.tag to it.id }.toSet()
        assertEquals(2, old.size)
        dispatcher.publish(adapter.onHostChanged("second"))
        assertEquals(old, sink.cancelled.toSet())

        postBoth("second")
        postBoth("first") // Late frames from the old host cannot recreate its entry.
        assertEquals(4, sink.posted.size)
        val current = sink.posted.takeLast(2).map { it.tag to it.id }.toSet()
        assertEquals(2, current.size)
        assertTrue(old.intersect(current).isEmpty())
        dispatcher.publish(listOf(ShellNotificationEffect.CancelGroup("first|main")))
        assertEquals(2, sink.cancelled.size)
        dispatcher.publish(adapter.onHostChanged(null))
        assertEquals(old + current, sink.cancelled.toSet())
    }

    @Test fun sameKeyTurnResultsOverwriteWithinGroupAndStayIndependentFromRequests() {
        val sink = FakeSink()
        val dispatcher = ShellNotificationDispatcher(sink)
        val turnTag = ShellNotificationPublisherPolicy.turnTag("h1|s1", "turn")
        val requestTag = ShellNotificationPublisherPolicy.requestTag("h1|s1", "turn")
        assertNotEquals(turnTag, requestTag)

        // Exercise the real channel and cancellation decisions for two identical wire keys.
        val adapter = ShellNotificationAdapter()
        adapter.onHostChanged("h1")
        fun post(kind: ShellAlertKind, seq: Int? = null) {
            val alert = postEffect(kind = kind, key = "turn", publicText = kind.name).alert
            dispatcher.publish(adapter.onAlert(alert.copy(endSeq = seq)))
        }
        fun visibleTags() = sink.activeNotifications().map { it.tag }.toSet()

        post(ShellAlertKind.DONE, 1)
        post(ShellAlertKind.QUESTION)
        assertEquals(setOf(turnTag, requestTag), visibleTags())
        post(ShellAlertKind.FAILED, 2)
        assertEquals(turnTag, sink.posted.last().tag)
        assertEquals(ChatNotificationPolicy.CHANNEL_FAILED, sink.posted.last().channelId)
        assertTrue(sink.posted.last().cancelExistingFirst)
        post(ShellAlertKind.STOPPED, 3)
        assertEquals(ChatNotificationPolicy.CHANNEL_DONE, sink.posted.last().channelId)
        assertTrue(sink.posted.last().cancelExistingFirst)
        assertEquals(setOf(turnTag, requestTag), visibleTags())

        dispatcher.publish(adapter.onWithdraw("h1|s1", "turn"))
        assertEquals(requestTag to 1, sink.cancelled.last())
        assertEquals(setOf(turnTag), visibleTags())

        post(ShellAlertKind.QUESTION)
        dispatcher.publish(listOf(
            ShellNotificationEffect.CancelSystem("h1|s1", 1, "turn", emptyList(), attention = false),
        ))
        assertEquals(turnTag to 1, sink.cancelled.last())
        assertEquals(setOf(requestTag), visibleTags())
    }

    @Test fun blockedFailureChannelRetiresOldSuccessWithoutClearingTheApproval() {
        val sink = FakeSink()
        val dispatcher = ShellNotificationDispatcher(sink)
        dispatcher.publish(listOf(
            postEffect(kind = ShellAlertKind.DONE, key = "turn"),
            postEffect(kind = ShellAlertKind.APPROVAL, key = "turn"),
        ))
        sink.allowPost = false
        dispatcher.publish(listOf(postEffect(kind = ShellAlertKind.FAILED, key = "turn", cancelExistingFirst = true)))
        assertEquals(ShellNotificationPublisherPolicy.turnTag("h1|s1", "turn") to 1, sink.cancelled.single())
        assertEquals(ShellNotificationPublisherPolicy.requestTag("h1|s1", "turn"), sink.activeNotifications().single().tag)
    }

    @Test fun blockingOneChannelRevokesOnlyItsEntriesAndRestoresRequestsSilentlyOnce() {
        val sink = FakeSink(failActiveRead = true)
        val dispatcher = ShellNotificationDispatcher(sink)
        val approval = postEffect(key = "turn", canApprove = false, publicText = "Waiting", postedAtMs = 123L)
        val done = postEffect(kind = ShellAlertKind.DONE, key = "turn")
        dispatcher.publish(listOf(approval, done))
        val (request, result) = sink.posted

        sink.blockedChannels = setOf(ChatNotificationPolicy.CHANNEL_DONE)
        repeat(2) { dispatcher.refreshAccess() }
        assertEquals(listOf(result.tag to result.id), sink.cancelled)
        sink.blockedChannels = setOf(ChatNotificationPolicy.CHANNEL_ATTENTION)
        repeat(2) { dispatcher.refreshAccess() }
        assertEquals(listOf(result.tag to result.id, request.tag to request.id), sink.cancelled)
        assertEquals(2, sink.posted.size)

        val question = postEffect(
            kind = ShellAlertKind.QUESTION, key = "q", publicText = "Answer needed", postedAtMs = 456L,
        )
        dispatcher.publish(listOf(question))
        dispatcher.refreshAccess()
        assertEquals(2, sink.posted.size)
        sink.blockedChannels = emptySet()
        repeat(2) { dispatcher.refreshAccess() }
        val restored = sink.posted.drop(2)
        assertEquals(2, restored.size)
        val questionTag = ShellNotificationPublisherPolicy.requestTag("h1|s1", "q")
        assertEquals(
            mapOf(request.tag to ("Waiting" to 123L), questionTag to ("Answer needed" to 456L)),
            restored.associate { it.tag to (it.text to it.postedAtMs) },
        )
        assertTrue(restored.all { it.onlyAlertOnce && it.title == "DSH Pocket" })
    }

    @Test fun globalBlockRetiresMissingEntriesAndRestoresOnlyTheSurvivingRequest() {
        val sink = FakeSink()
        val dispatcher = ShellNotificationDispatcher(sink)
        val adapter = ShellNotificationAdapter()
        dispatcher.publish(adapter.onHostChanged("h1"))
        fun request(session: String, key: String) = postEffect(sessionId = session, key = key, canApprove = false).alert
        dispatcher.publish(adapter.onAlert(request("s1", "clear")))
        dispatcher.publish(adapter.onAlert(request("s10", "withdraw")))
        dispatcher.publish(adapter.onAlert(request("s10", "keep")))
        val failure = postEffect(sessionId = "s10", kind = ShellAlertKind.FAILED, key = "turn")
        dispatcher.publish(adapter.onAlert(failure.alert))
        val original = sink.posted.toList()
        assertEquals(4, original.size)
        // Android can remove the shade entries before notifying the app. Their taps must still retire.
        sink.removeFromShade()
        sink.blockedChannels = ShellNotificationPublisherPolicy.CHANNEL_IDS.toSet()
        dispatcher.refreshAccess()
        assertEquals(original.map { it.tag to it.id }.toSet(), sink.cancelled.toSet())
        dispatcher.clear("h1|s1")
        dispatcher.publish(adapter.onWithdraw("h1|s10", "withdraw"))
        dispatcher.publish(adapter.onAlert(postEffect(kind = ShellAlertKind.DONE, key = "turn").alert))
        sink.blockedChannels = emptySet()
        repeat(2) { dispatcher.refreshAccess() }
        val restored = sink.posted.drop(original.size).single()
        assertEquals(ShellNotificationPublisherPolicy.requestTag("h1|s10", "keep"), restored.tag)
        assertTrue(restored.onlyAlertOnce)
    }

    @Test fun hostReplacementAndDisposalForgetEvenNeverPostedRequests() {
        val sink = FakeSink(failActiveRead = true)
        val dispatcher = ShellNotificationDispatcher(sink)
        val adapter = ShellNotificationAdapter()
        sink.blockedChannels = setOf(ChatNotificationPolicy.CHANNEL_ATTENTION)
        for (host in listOf("h1", "h2")) {
            dispatcher.publish(adapter.onHostChanged(host))
            dispatcher.publish(adapter.onAlert(postEffect(hostKey = host, canApprove = false).alert))
        }
        sink.blockedChannels = emptySet()
        dispatcher.refreshAccess()
        assertEquals(ShellNotificationPublisherPolicy.requestTag("h2|s1", "e1"), sink.posted.single().tag)

        sink.blockedChannels = setOf(ChatNotificationPolicy.CHANNEL_ATTENTION)
        dispatcher.refreshAccess()
        dispatcher.publish(listOf(postEffect(hostKey = "h2", key = "new", canApprove = false)))
        dispatcher.clear()
        sink.blockedChannels = emptySet()
        dispatcher.refreshAccess()
        assertEquals(1, sink.posted.size)
    }

    @Test fun rejectionDuringPostCanRecoverWithoutReplayingResultsOrUnrelatedRequests() {
        for (throwOnNotify in listOf(false, true)) {
            val sink = FakeSink()
            val dispatcher = ShellNotificationDispatcher(sink)
            dispatcher.publish(listOf(postEffect(key = "unrelated", canApprove = false)))
            sink.removeFromShade() // A user dismissal alone must not cause another post.
            if (throwOnNotify) sink.failNotify = true else sink.allowPost = false
            dispatcher.publish(listOf(
                postEffect(kind = ShellAlertKind.QUESTION, key = "retry"),
                postEffect(kind = ShellAlertKind.DONE, key = "turn"),
            ))
            assertEquals(1, sink.posted.size)
            sink.allowPost = true
            sink.failNotify = false
            repeat(2) { dispatcher.refreshAccess() }
            assertEquals(2, sink.posted.size)
            assertEquals(ShellNotificationPublisherPolicy.requestTag("h1|s1", "retry"), sink.posted.last().tag)
            assertTrue(sink.posted.last().onlyAlertOnce)
        }
    }

    @Test fun ignoresNonShadeEffects() {
        val sink = FakeSink()
        val dispatcher = ShellNotificationDispatcher(sink)
        val alert = ShellAlert("h1", "s1", ShellAlertKind.APPROVAL, "e1", "Title", "Body", "Public")

        dispatcher.publish(
            listOf(
                ShellNotificationEffect.ShowBanner(alert, AlertContent("Title", "Body", "Body", "Body", false)),
                ShellNotificationEffect.UpdateActionStatus("h1|s1", 1, "e1", "Title", "Working", false, null),
                ShellNotificationEffect.DispatchApproval("h1", "h1|s1", "s1", "e1", "allowed-once", "e1", 1L),
            ),
        )

        assertTrue(sink.posted.isEmpty())
        assertTrue(sink.cancelled.isEmpty())
    }

    @Test fun tagsAreCollisionFreeAcrossHashCollisionsAndGroupDelimiters() {
        // "Aa".hashCode() == "BB".hashCode() == 2112 on JVM/Android.
        assertEquals(notificationIdOf("Aa"), notificationIdOf("BB"))

        val tagAa = ShellNotificationPublisherPolicy.requestTag("h1|s1", "Aa")
        val tagBB = ShellNotificationPublisherPolicy.requestTag("h1|s1", "BB")
        assertTrue(tagAa.startsWith("shell.request."))
        assertTrue(tagBB.startsWith("shell.request."))
        assertNotEquals(tagAa, tagBB)
        val longTag = ShellNotificationPublisherPolicy.requestTag("h1|s1", "private-id".repeat(1_000))
        assertEquals(tagAa.length, longTag.length)
        assertFalse(longTag.contains("private-id"))

        val turnAa = ShellNotificationPublisherPolicy.turnTag("h1|s1", "Aa")
        val turnBB = ShellNotificationPublisherPolicy.turnTag("h1|s1", "BB")
        assertTrue(turnAa.startsWith("shell.turn."))
        assertTrue(turnBB.startsWith("shell.turn."))
        assertNotEquals(turnAa, turnBB)
        assertNotEquals(turnAa, tagAa)
        val longTurnTag = ShellNotificationPublisherPolicy.turnTag("h1|s1", "private-id".repeat(1_000))
        assertEquals(turnAa.length, longTurnTag.length)
        assertFalse(longTurnTag.contains("private-id"))

        // Delimiter shifting between group and key must never collide.
        assertNotEquals(
            ShellNotificationPublisherPolicy.requestTag("h1|s1", "k1"),
            ShellNotificationPublisherPolicy.requestTag("h1", "s1|k1"),
        )
        assertNotEquals(
            ShellNotificationPublisherPolicy.turnTag("h1|s1", "k1"),
            ShellNotificationPublisherPolicy.turnTag("h1", "s1|k1"),
        )

        // Group prefix must not match another group that shares a string prefix.
        assertTrue(tagAa.startsWith(ShellNotificationPublisherPolicy.groupTagPrefix("h1|s1")))
        assertFalse(tagAa.startsWith(ShellNotificationPublisherPolicy.groupTagPrefix("h1|s")))
        assertFalse(
            ShellNotificationPublisherPolicy.requestTag("h1|s10", "Aa")
                .startsWith(ShellNotificationPublisherPolicy.groupTagPrefix("h1|s1")),
        )
        assertTrue(turnAa.startsWith(ShellNotificationPublisherPolicy.turnGroupTagPrefix("h1|s1")))
        assertFalse(turnAa.startsWith(ShellNotificationPublisherPolicy.turnGroupTagPrefix("h1|s")))
        assertFalse(
            ShellNotificationPublisherPolicy.turnTag("h1|s10", "Aa")
                .startsWith(ShellNotificationPublisherPolicy.turnGroupTagPrefix("h1|s1")),
        )
    }

    @Test fun cancelSystemTargetsRequestsWhileCancelGroupClearsBothRequestsAndTurns() {
        val otherKeepAlive = ActiveShellNotification(tag = null, id = 3194)
        val otherChat = ActiveShellNotification(tag = "dsh-chat|h1|s1", id = 42)
        val staleSameGroup = ActiveShellNotification(
            tag = ShellNotificationPublisherPolicy.requestTag("h1|s1", "stale"),
            id = 9,
        )
        val staleTurnSameGroup = ActiveShellNotification(
            tag = ShellNotificationPublisherPolicy.turnTag("h1|s1", "stale-turn"),
            id = 11,
        )
        val sink = FakeSink(
            preExisting = mutableListOf(otherKeepAlive, otherChat, staleSameGroup, staleTurnSameGroup),
        )
        val dispatcher = ShellNotificationDispatcher(sink)

        val e1 = postEffect(hostKey = "h1", sessionId = "s1", key = "e1")
        val e2 = postEffect(hostKey = "h1", sessionId = "s1", key = "e2")
        val turn = postEffect(hostKey = "h1", sessionId = "s1", kind = ShellAlertKind.DONE, key = "turn")
        val otherGroup = postEffect(hostKey = "h1", sessionId = "s10", key = "e1")
        val otherGroupTurn = postEffect(hostKey = "h1", sessionId = "s10", kind = ShellAlertKind.FAILED, key = "turn")
        dispatcher.publish(listOf(e1, e2, turn, otherGroup, otherGroupTurn))

        val e1Tag = ShellNotificationPublisherPolicy.requestTag("h1|s1", "e1")
        val e2Tag = ShellNotificationPublisherPolicy.requestTag("h1|s1", "e2")
        val turnTag = ShellNotificationPublisherPolicy.turnTag("h1|s1", "turn")
        val otherGroupTag = ShellNotificationPublisherPolicy.requestTag("h1|s10", "e1")
        val otherGroupTurnTag = ShellNotificationPublisherPolicy.turnTag("h1|s10", "turn")

        dispatcher.publish(
            listOf(
                ShellNotificationEffect.CancelSystem("h1|s1", notificationIdOf("e1"), "e1", emptyList()),
            ),
        )
        assertEquals(listOf(e1Tag to 1), sink.cancelled)

        sink.cancelled.clear()
        dispatcher.publish(listOf(ShellNotificationEffect.CancelGroup("h1|s1")))
        assertEquals(
            setOf(
                e2Tag to 1,
                turnTag to 1,
                staleSameGroup.tag!! to 9,
                staleTurnSameGroup.tag!! to 11,
            ),
            sink.cancelled.toSet(),
        )
        // h1|s10, keep-alive and Flutter chat notifications remain untouched.
        val remainingTags = sink.activeNotifications().map { it.tag }.toSet()
        assertTrue(otherGroupTag in remainingTags)
        assertTrue(otherGroupTurnTag in remainingTags)
        assertTrue(null in remainingTags)
        assertTrue("dsh-chat|h1|s1" in remainingTags)
    }

    @Test fun clearCancelsTrackedAndActiveRequestsAndTurnsWithoutTouchingOtherNotifications() {
        val keepAlive = ActiveShellNotification(tag = null, id = 3194)
        val flutterChat = ActiveShellNotification(tag = "dsh-chat|h1|s1", id = 7)
        val restored = ActiveShellNotification(
            tag = ShellNotificationPublisherPolicy.requestTag("h2|s9", "old"),
            id = 1,
        )
        val restoredTurn = ActiveShellNotification(
            tag = ShellNotificationPublisherPolicy.turnTag("h2|s9", "turn"),
            id = 1,
        )
        val sink = FakeSink(preExisting = mutableListOf(keepAlive, flutterChat, restored, restoredTurn))
        val dispatcher = ShellNotificationDispatcher(sink)

        val live = postEffect(hostKey = "h1", sessionId = "s1", key = "live")
        val liveTurn = postEffect(hostKey = "h1", sessionId = "s1", kind = ShellAlertKind.DONE, key = "turn")
        dispatcher.publish(listOf(live, liveTurn))
        val liveTag = ShellNotificationPublisherPolicy.requestTag("h1|s1", "live")
        val liveTurnTag = ShellNotificationPublisherPolicy.turnTag("h1|s1", "turn")

        dispatcher.clear()

        assertEquals(
            setOf(liveTag to 1, liveTurnTag to 1, restored.tag!! to 1, restoredTurn.tag!! to 1),
            sink.cancelled.toSet(),
        )
        val remaining = sink.activeNotifications().toSet()
        assertEquals(setOf(keepAlive, flutterChat), remaining)
        assertNull(remaining.firstOrNull { it.id == 3194 }?.tag)

        // Clear via CancelAll inside publish preserves post-clear posts and skips unrelated tags.
        val postAfterCancelAll = postEffect(hostKey = "h3", sessionId = "s3", key = "after")
        val turnAfterCancelAll = postEffect(hostKey = "h3", sessionId = "s3", kind = ShellAlertKind.FAILED, key = "turn")
        val afterTag = ShellNotificationPublisherPolicy.requestTag("h3|s3", "after")
        val afterTurnTag = ShellNotificationPublisherPolicy.turnTag("h3|s3", "turn")
        dispatcher.publish(listOf(postAfterCancelAll, turnAfterCancelAll, ShellNotificationEffect.CancelAll, live, liveTurn))
        assertEquals(
            setOf(liveTag to 1, liveTurnTag to 1, restored.tag!! to 1, restoredTurn.tag!! to 1, afterTag to 1, afterTurnTag to 1),
            sink.cancelled.toSet(),
        )
        assertEquals(
            setOf(
                keepAlive,
                flutterChat,
                ActiveShellNotification(liveTag, 1),
                ActiveShellNotification(liveTurnTag, 1),
            ),
            sink.activeNotifications().toSet(),
        )
    }

    @Test fun permissionFailuresAndSystemRejectionsDoNotCrashOrAbortClearing() {
        val blockedSink = FakeSink(allowPost = false)
        val blockedDispatcher = ShellNotificationDispatcher(blockedSink)
        blockedDispatcher.publish(
            listOf(
                postEffect(key = "blocked"),
                postEffect(kind = ShellAlertKind.DONE, key = "turn"),
            ),
        )
        assertTrue(blockedSink.posted.isEmpty())

        val throwingSink = FakeSink(failNotify = true, failActiveRead = true)
        val throwingDispatcher = ShellNotificationDispatcher(throwingSink)
        throwingDispatcher.publish(
            listOf(
                postEffect(key = "boom"),
                postEffect(kind = ShellAlertKind.FAILED, key = "turn"),
            ),
        )
        throwingDispatcher.clear()

        val tag1 = ShellNotificationPublisherPolicy.requestTag("h1|s1", "k1")
        val tag2 = ShellNotificationPublisherPolicy.requestTag("h1|s1", "k2")
        val turnTag = ShellNotificationPublisherPolicy.turnTag("h1|s1", "turn")
        val partialCancelSink = FakeSink(failCancelTags = setOf(tag1))
        val partialDispatcher = ShellNotificationDispatcher(partialCancelSink)
        partialDispatcher.publish(
            listOf(
                postEffect(key = "k1"),
                postEffect(key = "k2"),
                postEffect(kind = ShellAlertKind.DONE, key = "turn"),
            ),
        )
        partialDispatcher.clear()
        assertEquals(setOf(tag1 to 1, tag2 to 1, turnTag to 1), partialCancelSink.cancelled.toSet())
    }
}

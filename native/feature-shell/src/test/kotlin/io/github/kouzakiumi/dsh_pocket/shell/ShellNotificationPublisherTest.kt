package io.github.kouzakiumi.dsh_pocket.shell

import android.app.Notification
import android.content.Intent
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
        private val live = LinkedHashMap<Pair<String, Int>, ShellNotificationSpec>()

        override fun notify(spec: ShellNotificationSpec): Boolean {
            if (failNotify) throw SecurityException("denied by system")
            if (!allowPost) return false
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
        channelId: String = if (kind.attention) {
            ChatNotificationPolicy.CHANNEL_ATTENTION
        } else {
            ChatNotificationPolicy.CHANNEL_DONE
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
        assertFalse(first.showActions)
        assertEquals(
            Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP,
            first.resumeIntentFlags,
        )
        assertEquals(0, first.resumeIntentFlags and Intent.FLAG_ACTIVITY_MULTIPLE_TASK)

        val second = sink.posted[1]
        assertEquals("DSH Pocket", second.title)
        assertEquals(ShellNotificationPublisherPolicy.DEFAULT_PUBLIC_TEXT, second.text)
        assertFalse(second.onlyAlertOnce)
        assertFalse(second.cancelExistingFirst)
        assertFalse(second.showActions)
    }

    @Test fun ignoresTerminalAlertsAndNonShadeEffects() {
        val sink = FakeSink()
        val dispatcher = ShellNotificationDispatcher(sink)
        val alert = ShellAlert("h1", "s1", ShellAlertKind.APPROVAL, "e1", "Title", "Body", "Public")

        dispatcher.publish(
            listOf(
                postEffect(kind = ShellAlertKind.DONE, key = "turn"),
                postEffect(kind = ShellAlertKind.FAILED, key = "turn", channelId = ChatNotificationPolicy.CHANNEL_FAILED),
                postEffect(kind = ShellAlertKind.STOPPED, key = "turn"),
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

        // Delimiter shifting between group and key must never collide.
        assertNotEquals(
            ShellNotificationPublisherPolicy.requestTag("h1|s1", "k1"),
            ShellNotificationPublisherPolicy.requestTag("h1", "s1|k1"),
        )

        // Group prefix must not match another group that shares a string prefix.
        assertTrue(ShellNotificationPublisherPolicy.isGroupTag(tagAa, "h1|s1"))
        assertFalse(ShellNotificationPublisherPolicy.isGroupTag(tagAa, "h1|s"))
        assertFalse(
            ShellNotificationPublisherPolicy.isGroupTag(
                ShellNotificationPublisherPolicy.requestTag("h1|s10", "Aa"),
                "h1|s1",
            ),
        )
    }

    @Test fun cancelSystemAndCancelGroupOnlyTargetMatchingRequestNotifications() {
        val otherKeepAlive = ActiveShellNotification(tag = null, id = 3194)
        val otherChat = ActiveShellNotification(tag = "dsh-chat|h1|s1", id = 42)
        val staleSameGroup = ActiveShellNotification(
            tag = ShellNotificationPublisherPolicy.requestTag("h1|s1", "stale"),
            id = 9,
        )
        val sink = FakeSink(preExisting = mutableListOf(otherKeepAlive, otherChat, staleSameGroup))
        val dispatcher = ShellNotificationDispatcher(sink)

        val e1 = postEffect(hostKey = "h1", sessionId = "s1", key = "e1")
        val e2 = postEffect(hostKey = "h1", sessionId = "s1", key = "e2")
        val otherGroup = postEffect(hostKey = "h1", sessionId = "s10", key = "e1")
        dispatcher.publish(listOf(e1, e2, otherGroup))

        val e1Tag = ShellNotificationPublisherPolicy.requestTag("h1|s1", "e1")
        val e2Tag = ShellNotificationPublisherPolicy.requestTag("h1|s1", "e2")
        val otherGroupTag = ShellNotificationPublisherPolicy.requestTag("h1|s10", "e1")

        dispatcher.publish(
            listOf(
                ShellNotificationEffect.CancelSystem("h1|s1", notificationIdOf("e1"), "e1", emptyList()),
            ),
        )
        assertEquals(listOf(e1Tag to 1), sink.cancelled)

        sink.cancelled.clear()
        dispatcher.publish(listOf(ShellNotificationEffect.CancelGroup("h1|s1")))
        assertEquals(
            setOf(e2Tag to 1, staleSameGroup.tag!! to 9),
            sink.cancelled.toSet(),
        )
        // h1|s10, keep-alive and Flutter chat notifications remain untouched.
        val remainingTags = sink.activeNotifications().map { it.tag }.toSet()
        assertTrue(otherGroupTag in remainingTags)
        assertTrue(null in remainingTags)
        assertTrue("dsh-chat|h1|s1" in remainingTags)
    }

    @Test fun clearCancelsTrackedAndActiveShellRequestsWithoutTouchingOtherNotifications() {
        val keepAlive = ActiveShellNotification(tag = null, id = 3194)
        val flutterChat = ActiveShellNotification(tag = "dsh-chat|h1|s1", id = 7)
        val restored = ActiveShellNotification(
            tag = ShellNotificationPublisherPolicy.requestTag("h2|s9", "old"),
            id = 1,
        )
        val sink = FakeSink(preExisting = mutableListOf(keepAlive, flutterChat, restored))
        val dispatcher = ShellNotificationDispatcher(sink)

        val live = postEffect(hostKey = "h1", sessionId = "s1", key = "live")
        dispatcher.publish(listOf(live))
        val liveTag = ShellNotificationPublisherPolicy.requestTag("h1|s1", "live")

        dispatcher.clear()

        assertEquals(setOf(liveTag to 1, restored.tag!! to 1), sink.cancelled.toSet())
        val remaining = sink.activeNotifications().toSet()
        assertEquals(setOf(keepAlive, flutterChat), remaining)
        assertNull(remaining.firstOrNull { it.id == 3194 }?.tag)

        // Clear via CancelAll inside publish preserves post-clear requests and skips unrelated tags.
        assertFalse(ShellNotificationPublisherPolicy.isOwnedTag(null))
        assertFalse(ShellNotificationPublisherPolicy.isOwnedTag("dsh-chat|h1|s1"))
        assertTrue(ShellNotificationPublisherPolicy.isOwnedTag(liveTag))

        val postAfterCancelAll = postEffect(hostKey = "h3", sessionId = "s3", key = "after")
        val afterTag = ShellNotificationPublisherPolicy.requestTag("h3|s3", "after")
        dispatcher.publish(listOf(postAfterCancelAll, ShellNotificationEffect.CancelAll, live))
        assertEquals(setOf(liveTag to 1, restored.tag!! to 1, afterTag to 1), sink.cancelled.toSet())
        assertEquals(setOf(keepAlive, flutterChat, ActiveShellNotification(liveTag, 1)), sink.activeNotifications().toSet())
    }

    @Test fun permissionFailuresAndSystemRejectionsDoNotCrashOrAbortClearing() {
        val blockedSink = FakeSink(allowPost = false)
        val blockedDispatcher = ShellNotificationDispatcher(blockedSink)
        blockedDispatcher.publish(listOf(postEffect(key = "blocked")))
        assertTrue(blockedSink.posted.isEmpty())

        val throwingSink = FakeSink(failNotify = true, failActiveRead = true)
        val throwingDispatcher = ShellNotificationDispatcher(throwingSink)
        throwingDispatcher.publish(listOf(postEffect(key = "boom")))
        throwingDispatcher.clear()

        val tag1 = ShellNotificationPublisherPolicy.requestTag("h1|s1", "k1")
        val tag2 = ShellNotificationPublisherPolicy.requestTag("h1|s1", "k2")
        val partialCancelSink = FakeSink(failCancelTags = setOf(tag1))
        val partialDispatcher = ShellNotificationDispatcher(partialCancelSink)
        partialDispatcher.publish(listOf(postEffect(key = "k1"), postEffect(key = "k2")))
        partialDispatcher.clear()
        assertEquals(setOf(tag1 to 1, tag2 to 1), partialCancelSink.cancelled.toSet())
    }
}

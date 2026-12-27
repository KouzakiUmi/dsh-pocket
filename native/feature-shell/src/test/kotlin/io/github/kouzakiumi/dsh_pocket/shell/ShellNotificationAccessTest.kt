package io.github.kouzakiumi.dsh_pocket.shell

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import android.os.Build
import android.os.Looper
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.pluginsTestNotificationBody
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.pluginsTestNotificationPublic
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.pluginsTestNotificationTitle
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.liveDiagFocusOff
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.liveFocusBlockedTitle
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.liveChannelBlockedTitle
import io.github.kouzakiumi.dsh_pocket.core.platform.notifications.ChatNotificationPolicy
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ShellNotificationAccessTest {
    private val app = RuntimeEnvironment.getApplication()
    private val manager = checkNotNull(app.getSystemService(NotificationManager::class.java))
    private val publisher = ShellNotificationPublisher(app)
    private val adapter = ShellNotificationAdapter()
    private val request = ShellAlert("host", "chat", ShellAlertKind.QUESTION, "q", "Private", "Body", "Question")

    @Before fun prepare() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        }
        shadowOf(manager).setNotificationsEnabled(true)
        publisher.prepare(L10n.forTag("en"))
        adapter.onHostChanged(request.hostKey)
    }

    @Test fun settingsProbeUsesOnlyTheLocalizedFixtureAndHonorsBothMasterAndSystemBlocks() {
        val s = L10n.forTag("en")
        val on = ShellNotificationPrefs(done = false)
        assertFalse(publisher.postTest(s, on.copy(enabled = false), 0))
        shadowOf(manager).setNotificationsEnabled(false)
        assertEquals(BlockedAlerts.App, blockedAlerts(app))
        assertFalse(publisher.postTest(s, on, 0))
        assertTrue(manager.activeNotifications.isEmpty())
        shadowOf(manager).setNotificationsEnabled(true)
        assertEquals(null, blockedAlerts(app))
        assertTrue(publisher.postTest(s, on, 0))
        val notification = manager.activeNotifications.single().notification
        assertEquals(ChatNotificationPolicy.CHANNEL_DONE, notification.channelId)
        assertEquals(s.pluginsTestNotificationTitle, notification.extras.getCharSequence(Notification.EXTRA_TITLE))
        assertEquals(s.pluginsTestNotificationBody, notification.extras.getCharSequence(Notification.EXTRA_TEXT))
        assertEquals(s.pluginsTestNotificationPublic,
            notification.publicVersion.extras.getCharSequence(Notification.EXTRA_TEXT))
        assertEquals(0, notification.flags and Notification.FLAG_ONLY_ALERT_ONCE)
        assertTrue(publisher.postTest(s, on, 0))
        assertEquals(1, manager.activeNotifications.size)
        publisher.clear()
        assertTrue(manager.activeNotifications.isEmpty())
    }

    @Test fun focusNeedingActivationRemainsSupportedAndSystemLinksNameTheExactChannel() {
        val s = L10n.forTag("en")
        val raw = mapOf("supported" to false, "focusNeedsEnable" to true, "sdk" to 35)
        val focus = LiveAlertSettings(raw)
        assertTrue(focus.supported)
        assertEquals(s.liveFocusBlockedTitle, focus.notice(s)?.first)
        assertTrue(focus.diagnostic(s).orEmpty().contains(s.liveDiagFocusOff))
        assertEquals(s.liveChannelBlockedTitle,
            LiveAlertSettings(raw + ("channelBlocked" to true)).notice(s)?.first)
        assertTrue(LiveAlertSettings(null).supported)
        assertFalse(LiveAlertSettings(mapOf("supported" to false)).supported)
        val settings = android.provider.Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS
        val intent = alertSettingsIntent(app.packageName, BlockedAlerts.Attention.channel)
        assertEquals(settings, intent.action)
        assertEquals(ChatNotificationPolicy.CHANNEL_ATTENTION,
            intent.getStringExtra(android.provider.Settings.EXTRA_CHANNEL_ID))
        assertEquals(app.packageName, intent.getStringExtra(android.provider.Settings.EXTRA_APP_PACKAGE))
        assertEquals(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS,
            alertSettingsIntent(app.packageName, null).action)
    }

    private fun broadcast(action: String, blocked: Boolean) {
        val intent = Intent(action).setPackage(app.packageName).putExtra(NotificationManager.EXTRA_BLOCKED_STATE, blocked)
        when (action) {
            NotificationManager.ACTION_NOTIFICATION_CHANNEL_BLOCK_STATE_CHANGED ->
                intent.putExtra(NotificationManager.EXTRA_NOTIFICATION_CHANNEL_ID, ChatNotificationPolicy.CHANNEL_ATTENTION)
            NotificationManager.ACTION_NOTIFICATION_CHANNEL_GROUP_BLOCK_STATE_CHANGED ->
                intent.putExtra(NotificationManager.EXTRA_NOTIFICATION_CHANNEL_GROUP_ID, ShellNotificationPublisherPolicy.CHANNEL_GROUP_ID)
        }
        app.sendBroadcast(intent)
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun assertSilentRequest() {
        val note = manager.activeNotifications.single().notification
        assertEquals(ChatNotificationPolicy.CHANNEL_ATTENTION, note.channelId)
        assertEquals(request.publicText, note.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
        assertTrue(note.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0)
        assertEquals(Notification.GROUP_ALERT_SUMMARY, note.groupAlertBehavior)
        assertFalse(shadowOf(checkNotNull(note.contentIntent)).isCanceled)
    }

    @Config(sdk = [27])
    @LooperMode(LooperMode.Mode.PAUSED)
    @Test fun androidEightPollsOnlyWhileWatchingPostedOrBlockedRequests() {
        val main = shadowOf(Looper.getMainLooper())
        var checks = 0
        publisher.observeAccessChanges {
            checks++
            publisher.refreshAccess()
        }.use {
            main.idleFor(30, TimeUnit.SECONDS)
            assertEquals(0, checks)
            shadowOf(manager).setNotificationsEnabled(false)
            publisher.publish(adapter.onAlert(request))
            shadowOf(manager).setNotificationsEnabled(true)
            main.idleFor(29, TimeUnit.SECONDS)
            assertEquals(0, checks)
            assertTrue(manager.activeNotifications.isEmpty())
            main.idleFor(1, TimeUnit.SECONDS)
            assertEquals(1, checks)
            assertSilentRequest()

            shadowOf(manager).setNotificationsEnabled(false)
            main.idleFor(30, TimeUnit.SECONDS)
            assertEquals(2, checks)
            assertTrue(manager.activeNotifications.isEmpty())
            publisher.clear()
            shadowOf(manager).setNotificationsEnabled(true)
            main.idleFor(30, TimeUnit.SECONDS)
            assertEquals(2, checks)
            assertTrue(manager.activeNotifications.isEmpty())

            // Close with another refresh scheduled. No stale callback may run after disposal.
            publisher.publish(adapter.onAlert(request.copy(key = "next")))
            assertEquals(1, manager.activeNotifications.size)
        }
        main.idleFor(30, TimeUnit.SECONDS)
        assertEquals(2, checks)
    }

    @Test fun permissionAndAppSwitchBothGateRestorationUntilObserverCloses() {
        val action = NotificationManager.ACTION_APP_BLOCK_STATE_CHANGED
        publisher.observeAccessChanges { publisher.refreshAccess() }.use {
            publisher.publish(adapter.onAlert(request))
            val posted = manager.activeNotifications.single()
            val tap = checkNotNull(posted.notification.contentIntent)
            // Android may have removed the notification before delivering the broadcast.
            manager.cancel(posted.tag, posted.id)
            shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
            broadcast(action, blocked = false) // Stale extras must not override current settings.
            assertTrue(shadowOf(tap).isCanceled)
            assertTrue(manager.activeNotifications.isEmpty())

            shadowOf(manager).setNotificationsEnabled(false)
            shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
            broadcast(action, blocked = false)
            assertTrue(manager.activeNotifications.isEmpty())
            shadowOf(manager).setNotificationsEnabled(true)
            broadcast(action, blocked = true)
            assertSilentRequest()
        }
        shadowOf(manager).setNotificationsEnabled(false)
        broadcast(action, blocked = true)
        assertSilentRequest()
        publisher.refreshAccess()
        assertTrue(manager.activeNotifications.isEmpty())
    }

    @Test fun channelAndGroupChangesKeepOtherChannelsIndependentAndNeverReplayResults() {
        val channelAction = NotificationManager.ACTION_NOTIFICATION_CHANNEL_BLOCK_STATE_CHANGED
        val groupAction = NotificationManager.ACTION_NOTIFICATION_CHANNEL_GROUP_BLOCK_STATE_CHANGED
        val channel = checkNotNull(manager.getNotificationChannel(ChatNotificationPolicy.CHANNEL_ATTENTION))
        val group = checkNotNull(manager.getNotificationChannelGroup(ShellNotificationPublisherPolicy.CHANNEL_GROUP_ID))
        // Robolectric stores the live channel and group. Only the platform can set this group flag.
        val setBlocked = group.javaClass.getMethod("setBlocked", java.lang.Boolean.TYPE)
        publisher.observeAccessChanges { publisher.refreshAccess() }.use {
            publisher.publish(adapter.onAlert(request))
            publisher.publish(adapter.onAlert(request.copy(kind = ShellAlertKind.DONE, key = "turn", endSeq = 1)))
            assertEquals(2, manager.activeNotifications.size)
            channel.importance = NotificationManager.IMPORTANCE_NONE
            broadcast(channelAction, blocked = true)
            val result = manager.activeNotifications.single().notification
            assertEquals(ChatNotificationPolicy.CHANNEL_DONE, result.channelId)
            val tap = checkNotNull(result.contentIntent)

            setBlocked.invoke(group, true)
            broadcast(groupAction, blocked = true)
            assertTrue(manager.activeNotifications.isEmpty())
            assertTrue(shadowOf(tap).isCanceled)
            channel.importance = NotificationManager.IMPORTANCE_HIGH
            broadcast(channelAction, blocked = false)
            assertTrue(manager.activeNotifications.isEmpty())
            setBlocked.invoke(group, false)
            broadcast(groupAction, blocked = false)
            assertSilentRequest()
        }
    }
}

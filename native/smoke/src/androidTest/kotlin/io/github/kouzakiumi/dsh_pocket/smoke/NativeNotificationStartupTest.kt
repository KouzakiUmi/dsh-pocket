package io.github.kouzakiumi.dsh_pocket.smoke

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import io.github.kouzakiumi.dsh_pocket.shell.NativeMainActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NativeNotificationStartupTest {
    @Test fun launchClearsPreviousRequestsAndTurnsBeforeLoginAndKeepsUnrelatedNotifications() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        check(app.packageName == "io.github.kouzakiumi.dsh_pocket.smoke")
        val manager = checkNotNull(app.getSystemService(NotificationManager::class.java))
        val channelId = "smoke-request-cleanup-test"
        val stale = setOf("shell.request.previous-process", "shell.turn.previous-process")
        val unrelated = "other.request.previous-process"
        val tags = setOf(unrelated, null) + stale
        val id = 14627
        fun posted() = manager.activeNotifications.filter { it.id == id }.map { it.tag }.toSet()
        fun awaitTags(expected: Set<String?>) {
            val deadline = SystemClock.uptimeMillis() + 5_000L
            while (posted() != expected && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(50)
            assertEquals(expected, posted())
        }

        val absentChannels = listOf("dsh-chat-attention", "dsh-chat-done-2", "dsh-chat-failed")
            .filter { manager.getNotificationChannel(it) == null }
        manager.createNotificationChannel(
            NotificationChannel(channelId, "Fixture", NotificationManager.IMPORTANCE_LOW),
        )
        try {
            for (tag in tags) {
                manager.notify(tag, id, Notification.Builder(app, channelId)
                    .setSmallIcon(android.R.drawable.stat_notify_sync)
                    .setContentTitle("Fixture")
                    .setOngoing(tag == null)
                    .build())
            }
            awaitTags(tags)
            ActivityScenario.launch(NativeMainActivity::class.java).use {
                awaitTags(tags - stale)
                // Reading stale notifications must not create channels or prompt for access.
                for (channel in absentChannels) assertNull(manager.getNotificationChannel(channel))
            }
        } finally {
            for (tag in tags) manager.cancel(tag, id)
            manager.deleteNotificationChannel(channelId)
        }
    }
}

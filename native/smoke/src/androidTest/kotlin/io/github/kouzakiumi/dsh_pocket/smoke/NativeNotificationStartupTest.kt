package io.github.kouzakiumi.dsh_pocket.smoke

import android.app.Notification
import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.AnnotatedString
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleCallback
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import io.github.kouzakiumi.dsh_pocket.shell.NativeMainActivity
import java.net.InetAddress
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test

// Keep the expected Android entry independent of the publisher. Device tests use this same
// contract for a cold launch, for stale tokens and to look up tokens on real notifications.
internal object ChatNotificationEntry {
    const val ACTION = "io.github.kouzakiumi.dsh_pocket.shell.RESUME_CHAT"

    fun intent(app: Context) = Intent(app, NativeMainActivity::class.java)
        .setAction(ACTION)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)

    fun token(app: Context, id: Int, tag: String, operation: Int): PendingIntent? =
        PendingIntent.getActivity(
            app, id, intent(app).addCategory(tag),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_ONE_SHOT or operation,
        )
}

class NativeNotificationStartupTest {
    @get:Rule val compose = createEmptyComposeRule()

    private fun targetApp(): Context = InstrumentationRegistry.getInstrumentation().targetContext.also {
        check(it.packageName == "io.github.kouzakiumi.dsh_pocket.smoke")
    }

    private fun withOnboardingPrefs(app: Context, seen: Boolean, block: (SharedPreferences) -> Unit) {
        val prefs = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val keys = listOf(WELCOME_KEY, CHANNELS_KEY, SETUP_STEP_KEY, LOCAL_DECLINED_KEY)
        val previous = prefs.all.filterKeys { it in keys }
        val edit = prefs.edit()
        for (key in keys) edit.remove(key)
        if (seen) edit.putBoolean(WELCOME_KEY, true).putBoolean(CHANNELS_KEY, true)
        check(edit.commit())
        try {
            block(prefs)
        } finally {
            val restore = prefs.edit()
            for (key in keys) {
                when (val old = previous[key]) {
                    is Boolean -> restore.putBoolean(key, old)
                    is String -> restore.putString(key, old)
                    else -> restore.remove(key)
                }
            }
            check(restore.commit())
        }
    }

    private fun coldLaunch(app: Context, expected: String, verify: (ActivityScenario<NativeMainActivity>) -> Unit) {
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = MockResponse().setResponseCode(401)
            }
            server.start(InetAddress.getByName("127.0.0.1"), 0)
            // Simulate a fresh Activity without killing the instrumentation process. An external
            // caller can copy the action, but cannot use extras to skip login or restore a chat.
            val intent = ChatNotificationEntry.intent(app)
                .putExtra("port", server.port)
                .putExtra("token", FORGED_TOKEN)
                .putExtra("sessionId", "main")
                .putExtra("preview", "dark")
            ActivityScenario.launch<NativeMainActivity>(intent).use { scenario ->
                awaitTag(expected)
                for (tag in listOf("open-chats", "open-session-list", "disconnect", "login-error")) {
                    compose.onNodeWithTag(tag).assertDoesNotExist()
                }
                scenario.onActivity { activity ->
                    assertFalse(activity.intent.hasExtra("token"))
                    assertFalse(activity.intent.hasExtra("preview"))
                }
                verify(scenario)
            }
            assertEquals("Cold entry must not contact the supplied port", 0, server.requestCount)
        }
    }

    private fun awaitTag(tag: String) {
        compose.waitUntil(10_000) { compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()
    }

    // ActivityScenario compares action, MIME type and data on every lifecycle event.
    // A cold VIEW or SEND deliberately erases them before onCreate. Observe the actual
    // Activity instead, including a real Android recreation after consuming the link.
    private class ExternalLaunch : ActivityLifecycleCallback {
        private val instrumentation = InstrumentationRegistry.getInstrumentation()
        private val resumed = LinkedBlockingQueue<NativeMainActivity>()
        private val destroyed = LinkedBlockingQueue<NativeMainActivity>()
        private val current = AtomicReference<NativeMainActivity?>()

        override fun onActivityLifecycleChanged(activity: Activity, stage: Stage) {
            if (activity !is NativeMainActivity) return
            when (stage) {
                Stage.RESUMED -> { current.set(activity); resumed.offer(activity) }
                Stage.DESTROYED -> { current.compareAndSet(activity, null); destroyed.offer(activity) }
                else -> Unit
            }
        }

        fun onActivity(block: (NativeMainActivity) -> Unit) {
            var result: Result<Unit>? = null
            instrumentation.runOnMainSync { result = runCatching { block(checkNotNull(current.get())) } }
            checkNotNull(result).getOrThrow()
        }

        fun recreate() {
            val before = checkNotNull(current.get())
            resumed.clear()
            onActivity { it.recreate() }
            check(checkNotNull(resumed.poll(15, TimeUnit.SECONDS)) !== before)
        }

        fun launch(intent: Intent, block: (ExternalLaunch) -> Unit) {
            val monitor = ActivityLifecycleMonitorRegistry.getInstance()
            monitor.addLifecycleCallback(this)
            try {
                instrumentation.targetContext.startActivity(intent)
                checkNotNull(resumed.poll(15, TimeUnit.SECONDS))
                block(this)
            } finally {
                try {
                    current.get()?.let { last ->
                        destroyed.clear()
                        instrumentation.runOnMainSync { last.finish() }
                        check(destroyed.poll(15, TimeUnit.SECONDS) === last)
                    }
                } finally {
                    monitor.removeLifecycleCallback(this)
                }
            }
        }
    }

    @Test fun launchClearsPreviousRequestsAndTurnsBeforeLoginAndKeepsUnrelatedNotifications() {
        val app = targetApp()
        val manager = checkNotNull(app.getSystemService(NotificationManager::class.java))
        val channelId = "smoke-request-cleanup-test"
        val stale = setOf("shell.request.previous-process", "shell.turn.previous-process")
        val unrelated = "other.request.previous-process"
        val tags = setOf(unrelated, null) + stale
        val id = 14627
        // These tokens predate the Activity's dispatcher and cannot be found in its in-memory set.
        val taps = stale.associateWith { tag ->
            checkNotNull(ChatNotificationEntry.token(app, id, tag, PendingIntent.FLAG_CANCEL_CURRENT))
        }
        fun posted() = manager.activeNotifications.filter { it.id == id }.map { it.tag }.toSet()
        fun awaitTags(expected: Set<String?>) {
            compose.waitUntil(5_000) { posted() == expected }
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
                    .apply { if (tag != null) taps[tag]?.let { setContentIntent(it) } }
                    .build())
            }
            awaitTags(tags)
            ActivityScenario.launch(NativeMainActivity::class.java).use {
                awaitTags(tags - stale)
                for (tap in taps.values) assertThrows(PendingIntent.CanceledException::class.java) { tap.send() }
                // Reading stale notifications must not create channels or prompt for access.
                for (channel in absentChannels) assertNull(manager.getNotificationChannel(channel))
            }
        } finally {
            for (tap in taps.values) tap.cancel()
            for (tag in tags) manager.cancel(tag, id)
            manager.deleteNotificationChannel(channelId)
        }
    }

    @Test fun launcherIdentitySurvivesASecondDeliveryAndRecreationWithoutRetainingItsContents() {
        val app = targetApp()
        val launch = Intent.makeMainActivity(ComponentName(app, NativeMainActivity::class.java))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("token", FORGED_TOKEN)
        ActivityScenario.launch<NativeMainActivity>(launch).use { scenario ->
            awaitTag("open-chats")
            scenario.onActivity { activity ->
                assertNull(activity.intent.extras)
                activity.startActivity(Intent(activity, NativeMainActivity::class.java)
                    .setAction(Intent.ACTION_VIEW).setData(android.net.Uri.parse("dshgo://open/dark-mode"))
                    .putExtra("sessionId", "untrusted").addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP))
            }
            awaitTag("mode-system")
            scenario.onActivity {
                assertEquals(Intent.ACTION_MAIN, it.intent.action)
                assertEquals(setOf(Intent.CATEGORY_LAUNCHER), it.intent.categories)
                assertNull(it.intent.data)
                assertNull(it.intent.extras)
                it.onBackPressedDispatcher.onBackPressed()
            }
            awaitTag("open-chats")
            scenario.recreate()
            awaitTag("open-chats")
            compose.onNodeWithTag("mode-system").assertDoesNotExist()
        }
    }

    @Test fun aColdShareDoesNotPutCallerDataInTheActivityOrSkipLogin() {
        val app = targetApp()
        withOnboardingPrefs(app, seen = true) {
            val intent = Intent(app, NativeMainActivity::class.java)
                .setAction(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, "private draft")
                .putExtra("token", FORGED_TOKEN).putExtra("port", 10001)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ExternalLaunch().launch(intent) { scenario ->
                awaitTag("engine-token")
                scenario.onActivity { activity ->
                    assertNull(activity.intent.extras)
                    assertNull(activity.intent.clipData)
                    assertNull(activity.intent.data)
                }
                compose.onNodeWithTag("engine-login").assertIsNotEnabled()
                compose.onNodeWithTag("entry-preview").assertDoesNotExist()
                scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
                awaitTag("open-chats")
                scenario.recreate()
                awaitTag("open-chats")
                compose.onNodeWithTag("engine-token").assertDoesNotExist()
            }
        }
    }

    @Test fun aPageLinkCannotSelectAHostAndAnUnknownActionIsRejected() {
        val app = targetApp()
        fun page(link: String) = Intent(app, NativeMainActivity::class.java)
            .setAction(Intent.ACTION_VIEW).setData(android.net.Uri.parse(link))
            .putExtra("preview", "dark").putExtra("sessionId", "s")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ExternalLaunch().launch(page("dshgo://open/dark-mode")) { scenario ->
            awaitTag("mode-system")
            scenario.onActivity { assertNull(it.intent.data); assertNull(it.intent.extras) }
            scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            awaitTag("open-chats")
            scenario.recreate()
            awaitTag("open-chats")
            compose.onNodeWithTag("mode-system").assertDoesNotExist()
        }
        ExternalLaunch().launch(page("dshgo://open/voice-input?sessionId=s")) {
            awaitTag("entry-problem")
            compose.onNodeWithTag("engine-port").assertDoesNotExist()
            compose.onNodeWithTag("entry-close").performClick()
            awaitTag("open-chats")
        }
    }

    @Test fun coldDesktopLinkRequiresConsentAndNeverDialsOnRecreationOrCancel() {
        val app = targetApp()
        withOnboardingPrefs(app, seen = true) {
            MockWebServer().use { server ->
                server.start(InetAddress.getByName("127.0.0.1"), 0)
                val offer = "dshgo://pair?v=1&k=OS0XSjizsb6vrx_oJIcIQcX6UxvG6v22QCwSRmRIjBw" +
                    "&s=cGFpci1zZWNyZXQtMTIzNA&n=Desk&a=127.0.0.1:${server.port}"
                val intent = Intent(app, NativeMainActivity::class.java)
                    .setAction(Intent.ACTION_VIEW).setData(android.net.Uri.parse(offer))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                ExternalLaunch().launch(intent) { scenario ->
                    awaitTag("computer.confirm")
                    scenario.onActivity { assertNull(it.intent.data); assertNull(it.intent.extras) }
                    scenario.recreate()
                    awaitTag("computer.confirm")
                    scenario.onActivity { assertNull(it.intent.data) }
                    compose.onNodeWithTag("computer.decline").performClick()
                    awaitTag("engine-login")
                    scenario.recreate()
                    awaitTag("engine-login")
                    compose.onNodeWithTag("computer.confirm").assertDoesNotExist()
                }
                assertEquals(0, server.requestCount)
            }
        }
    }

    @Test fun coldRemoteSearchKeepsFirstRunAndReturnsFromTheLocatedRowToTheQuery() {
        val app = targetApp()
        withOnboardingPrefs(app, seen = false) {
            ActivityScenario.launch(NativeMainActivity::class.java).use { scenario ->
                awaitTag("settings-search")
                compose.onNodeWithTag("settings-search").performClick()
                compose.onNodeWithTag("settings-query").performTextInput("Conversation backups")
                compose.onNodeWithTag("result-Remote/sessionBackup").performScrollTo().performClick()
                awaitTag("notice-Welcome")
                scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
                awaitTag("settings-query")
                compose.onNodeWithTag("settings-query").assert(hasText("Conversation backups"))
                compose.onNodeWithTag("result-Remote/sessionBackup").performScrollTo().performClick()
                awaitTag("notice-Welcome")
                compose.onNodeWithTag("notice-Welcome").performScrollTo().performClick()
                awaitTag("notice-Channels")
                compose.onNodeWithTag("notice-Channels").performScrollTo().performClick()
                awaitTag("remote-hosts")
                compose.waitUntil(10_000) { compose.onNodeWithTag("remote-session-backup").isDisplayed() }
                scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
                awaitTag("settings-query")
                compose.onNodeWithTag("settings-query").assert(hasText("Conversation backups"))
                compose.onNodeWithTag("engine-token").assertDoesNotExist()
                scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
                awaitTag("open-chats")
            }
        }
    }

    @Test fun coldResumeChatKeepsUnacknowledgedNoticesAndDoesNotConnect() {
        val app = targetApp()
        withOnboardingPrefs(app, seen = false) { prefs ->
            coldLaunch(app, "notice-Welcome") {
                compose.onNodeWithTag("notice-Channels").assertDoesNotExist()
                compose.onNodeWithTag("engine-port").assertDoesNotExist()
                assertFalse(prefs.getBoolean(WELCOME_KEY, false))
                assertFalse(prefs.getBoolean(CHANNELS_KEY, false))
            }
        }
    }

    @Test fun coldResumeChatOpensBlankSignInOnceAndLeavesOrdinaryLaunchOnHome() {
        val app = targetApp()
        withOnboardingPrefs(app, seen = true) {
            coldLaunch(app, "engine-port") { scenario ->
                val empty = SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString(""))
                compose.onNodeWithTag("engine-port").assert(empty)
                compose.onNodeWithTag("engine-token").assert(empty)
                compose.onNodeWithTag("engine-login").assertIsNotEnabled()

                scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
                awaitTag("open-chats")
                scenario.recreate()
                awaitTag("open-chats")
                compose.onNodeWithTag("engine-port").assertDoesNotExist()
            }
            ActivityScenario.launch(NativeMainActivity::class.java).use {
                awaitTag("open-chats")
                compose.onNodeWithTag("notice-Welcome").assertDoesNotExist()
                compose.onNodeWithTag("engine-port").assertDoesNotExist()
            }
        }
    }

    private companion object {
        const val PREFS_NAME = "FlutterSharedPreferences"
        const val WELCOME_KEY = "flutter.onboarding_welcome_seen"
        const val CHANNELS_KEY = "flutter.onboarding_official_channels_seen"
        const val SETUP_STEP_KEY = "flutter.onboarding_setup_step"
        const val LOCAL_DECLINED_KEY = "flutter.onboarding_local_declined"
        const val FORGED_TOKEN = "forged-cold-start-token"
    }
}

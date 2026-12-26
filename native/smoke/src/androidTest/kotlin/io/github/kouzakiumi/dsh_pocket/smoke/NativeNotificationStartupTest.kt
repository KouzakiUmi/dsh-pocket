package io.github.kouzakiumi.dsh_pocket.smoke

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.SystemClock
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.AnnotatedString
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import io.github.kouzakiumi.dsh_pocket.shell.NativeMainActivity
import java.net.InetAddress
import java.util.concurrent.TimeUnit
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class NativeNotificationStartupTest {
    @get:Rule val compose = createEmptyComposeRule()

    private fun targetApp(): Context = InstrumentationRegistry.getInstrumentation().targetContext.also {
        check(it.packageName == "io.github.kouzakiumi.dsh_pocket.smoke")
    }

    private fun resumeChatIntent(app: Context, port: Int, token: String, sessionId: String) =
        Intent(app, NativeMainActivity::class.java)
            .setAction(RESUME_CHAT_ACTION)
            .putExtra("port", port)
            .putExtra("engine_port", port)
            .putExtra("token", token)
            .putExtra("engine_token", token)
            .putExtra("session_id", sessionId)
            .putExtra("sessionId", sessionId)
            .putExtra("conversation_id", sessionId)
            .putExtra("group", "local")
            .putExtra("key", "cold-start-fixture")

    private fun withOnboardingPrefs(
        app: Context,
        welcomeSeen: Boolean?,
        channelsSeen: Boolean?,
        setupStep: String? = null,
        localDeclined: Boolean? = null,
        block: (SharedPreferences) -> Unit,
    ) {
        val prefs = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val keys = listOf(WELCOME_KEY, CHANNELS_KEY, SETUP_STEP_KEY, LOCAL_DECLINED_KEY)
        val previous = prefs.all.filterKeys { it in keys }
        fun SharedPreferences.Editor.putOrRemoveBoolean(key: String, value: Boolean?) =
            if (value == null) remove(key) else putBoolean(key, value)
        fun SharedPreferences.Editor.putOrRemoveString(key: String, value: String?) =
            if (value == null) remove(key) else putString(key, value)
        check(
            prefs.edit()
                .putOrRemoveBoolean(WELCOME_KEY, welcomeSeen)
                .putOrRemoveBoolean(CHANNELS_KEY, channelsSeen)
                .putOrRemoveString(SETUP_STEP_KEY, setupStep)
                .putOrRemoveBoolean(LOCAL_DECLINED_KEY, localDeclined)
                .commit(),
        )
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

    private fun withRefusingLoopbackServer(block: (MockWebServer) -> Unit) {
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse =
                    MockResponse().setResponseCode(401)
            }
            server.start(InetAddress.getByName("127.0.0.1"), 0)
            block(server)
        }
    }

    private fun hasTag(tag: String): Boolean =
        compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()

    private fun assertNotHomeOrConnected() {
        for (tag in listOf("theme-mode", "open-chats", "open-session-list", "disconnect", "chat-tools", "login-error")) {
            compose.onNodeWithTag(tag).assertDoesNotExist()
        }
    }

    private fun assertBlankSignInFields(forgedPort: Int, forgedToken: String) {
        val emptyEditable = SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString(""))
        compose.onNodeWithTag("engine-port")
            .assertExists()
            .assert(emptyEditable)
            .assert(hasText(forgedPort.toString(), substring = true).not())
        compose.onNodeWithTag("engine-token")
            .assertExists()
            .assert(emptyEditable)
            .assert(hasText(forgedToken, substring = true).not())
        compose.onNodeWithTag("engine-login")
            .assertExists()
            .assertIsNotEnabled()
    }

    private fun assertNoConnectionAttempt(server: MockWebServer) {
        assertNull("RESUME_CHAT without login must not contact the forged port",
            server.takeRequest(250, TimeUnit.MILLISECONDS))
        assertEquals(0, server.requestCount)
    }

    @Test fun launchClearsPreviousRequestsAndTurnsBeforeLoginAndKeepsUnrelatedNotifications() {
        val app = targetApp()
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

    @Test fun coldResumeChatWithoutLoginShowsOnboardingInsteadOfHomeAndDoesNotConnect() {
        val app = targetApp()
        withOnboardingPrefs(app, welcomeSeen = null, channelsSeen = null) { prefs ->
            withRefusingLoopbackServer { server ->
                val intent = resumeChatIntent(app, server.port, FORGED_TOKEN, FORGED_SESSION_ID)
                ActivityScenario.launch<NativeMainActivity>(intent).use {
                    compose.waitUntil(10_000) {
                        hasTag("notice-Welcome") || hasTag("notice-Channels") || hasTag("engine-port")
                    }
                    compose.waitForIdle()
                    assertNotHomeOrConnected()
                    assertTrue(hasTag("notice-Welcome") || hasTag("notice-Channels") || hasTag("engine-port"))
                    if (hasTag("engine-port")) {
                        assertBlankSignInFields(server.port, FORGED_TOKEN)
                    }
                    assertFalse(prefs.getBoolean(WELCOME_KEY, false))
                    assertFalse(prefs.getBoolean(CHANNELS_KEY, false))
                    assertNoConnectionAttempt(server)
                }
            }
        }
    }

    @Test fun coldResumeChatAfterOnboardingShowsBlankSignInInsteadOfHomeAndOrdinaryLaunchStaysNormal() {
        val app = targetApp()
        withOnboardingPrefs(app, welcomeSeen = true, channelsSeen = true) {
            withRefusingLoopbackServer { server ->
                val intent = resumeChatIntent(app, server.port, FORGED_TOKEN, FORGED_SESSION_ID)
                ActivityScenario.launch<NativeMainActivity>(intent).use {
                    compose.waitUntil(10_000) { hasTag("engine-port") }
                    compose.waitForIdle()
                    assertNotHomeOrConnected()
                    assertBlankSignInFields(server.port, FORGED_TOKEN)
                    assertNoConnectionAttempt(server)
                }
                // A cold RESUME_CHAT launch must not leave sticky state that redirects a normal launch.
                ActivityScenario.launch(NativeMainActivity::class.java).use {
                    compose.waitUntil(10_000) { hasTag("theme-mode") }
                    compose.waitForIdle()
                    compose.onNodeWithTag("open-chats").assertExists()
                    compose.onNodeWithTag("notice-Welcome").assertDoesNotExist()
                    compose.onNodeWithTag("notice-Channels").assertDoesNotExist()
                    compose.onNodeWithTag("engine-port").assertDoesNotExist()
                    assertNoConnectionAttempt(server)
                }
            }
        }
    }

    private companion object {
        const val RESUME_CHAT_ACTION = "io.github.kouzakiumi.dsh_pocket.shell.RESUME_CHAT"
        const val PREFS_NAME = "FlutterSharedPreferences"
        const val WELCOME_KEY = "flutter.onboarding_welcome_seen"
        const val CHANNELS_KEY = "flutter.onboarding_official_channels_seen"
        const val SETUP_STEP_KEY = "flutter.onboarding_setup_step"
        const val LOCAL_DECLINED_KEY = "flutter.onboarding_local_declined"
        const val FORGED_TOKEN = "forged-cold-start-token"
        const val FORGED_SESSION_ID = "forged-cold-start-session"
    }
}

package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.platform.notifications.ChatNotificationPolicy
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.FlutterSharedPrefsStore
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class NotificationSettingsTest {
    @get:Rule val compose = createComposeRule()
    private val store = FlutterSharedPrefsStore(InstrumentationRegistry.getInstrumentation().targetContext,
        "test_notification_settings")
    private val settings = ShellPreferences(store, null)
    private fun row(tag: String) = compose.onNodeWithTag(tag).performScrollTo()

    @After fun cleanup() { store.clear() }

    @Test fun localProtectionRereadsAfterWritesAndNeverEnablesOnJustOpeningSettings() {
        var audio = false
        var location = false
        var permission = RemoteLocation.Foreground
        var reject = true
        var opened = 0
        val s = L10n.forTag("en")
        compose.setContent {
            DshTheme(darkTheme = false) {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    LocalProtectionRows(s, read = {
                        LocalProtection(mapOf("supported" to true, "audioEnabled" to audio, "locationEnabled" to location))
                    }, location = { permission }, save = { sound, on ->
                        if (!reject) {
                            if (sound != null) audio = sound
                            if (on != null) location = on
                        }
                    }, launch = { opened++ })
                }
            }
        }
        row("background-protection-audio").performClick()
        row("background-protection-retry").assertExists().performClick()
        compose.runOnIdle { reject = false }
        row("background-protection-location").performClick()
        row("background-protection-status").assertTextContains(s.androidBackgroundProtectionNeedsAlways).performClick()
        compose.runOnIdle {
            assertEquals(2, opened)
            assertFalse(location)
            permission = RemoteLocation.Ready
        }
        row("background-protection-location").performClick()
        row("background-protection-audio").performClick()
        // Read-only rows don't merge their title and subtitle into a clickable parent.
        row("background-protection-status").assert(hasAnyDescendant(hasText(s.backgroundProtectionReady)))
            .assertHasNoClickAction()
        compose.runOnIdle { assertTrue(location && audio) }
    }

    @Test fun masterDisablesChildAndTestWhileKeepingTheSystemRouteAndSavedChoicesOnReentry() {
        store.clear()
        var visits by mutableIntStateOf(0)
        val opened = mutableListOf<String?>()
        var tests = 0
        var liveVisits = 0
        val live = LiveAlertSettings(mapOf("supported" to false, "focusNeedsEnable" to true))
        compose.setContent {
            DshTheme(darkTheme = false) {
                key(visits) {
                    var prefs by remember { mutableStateOf(settings.read().alerts) }
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        NotificationSettingsRows(L10n.forTag("en"), prefs, false, BlockedAlerts.Failure, live,
                            change = { key, value ->
                                check(settings.set(key, value))
                                prefs = settings.read().alerts
                            }, open = { opened.add(it) }, openLive = { liveVisits++ }, send = { tests++ })
                    }
                }
            }
        }
        row("notify-blocked").performClick()
        row("live-blocked").performClick()
        row("switch-Completed").performClick()
        row("switch-Alerts").performClick()
        compose.runOnIdle {
            assertFalse(settings.read().alerts.enabled)
            assertFalse(settings.read().alerts.done)
            visits++
        }
        compose.onNodeWithTag("notify-blocked").assertDoesNotExist()
        compose.onNodeWithTag("live-blocked").assertDoesNotExist()
        row("switch-Completed").assertIsNotEnabled()
        row("switch-Live").assertIsNotEnabled()
        row("notify-test").assertIsNotEnabled()
        row("notify-system").performClick()
        row("switch-Alerts").performClick()
        row("switch-Live").assertIsEnabled()
        row("notify-test").performClick()
        compose.runOnIdle {
            assertEquals(1, tests)
            assertEquals(1, liveVisits)
            assertEquals(listOf(ChatNotificationPolicy.CHANNEL_FAILED, null), opened)
            assertTrue(settings.read().alerts.enabled)
            assertFalse(settings.read().alerts.done)
        }
    }
}

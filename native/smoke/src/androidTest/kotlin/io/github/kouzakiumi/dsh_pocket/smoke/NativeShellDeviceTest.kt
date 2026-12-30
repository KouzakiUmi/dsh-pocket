package io.github.kouzakiumi.dsh_pocket.smoke

import android.content.Context
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.core.view.WindowCompat
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import io.github.kouzakiumi.dsh_pocket.shell.NativeMainActivity
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource

class NativeShellDeviceTest {
    private fun assertSystemBarIcons(darkIcons: Boolean) {
        compose.waitForIdle()
        compose.activityRule.scenario.onActivity { activity ->
            val bars = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
            assertEquals("status icons", darkIcons, bars.isAppearanceLightStatusBars)
            assertEquals("navigation icons", darkIcons, bars.isAppearanceLightNavigationBars)
        }
    }

    // Seed the actual legacy wire keys before the activity reads its snapshot.
    @get:Rule(order = 0)
    val fixture = object : ExternalResource() {
        private val prefs by lazy {
            val app = InstrumentationRegistry.getInstrumentation().targetContext
            check(app.packageName == "io.github.kouzakiumi.dsh_pocket.smoke")
            app.getSharedPreferences("FlutterSharedPreferences", Context.MODE_PRIVATE)
        }
        private var language: String? = null
        private var mode: String? = null

        override fun before() {
            language = prefs.getString("flutter.app_language", null)
            mode = prefs.getString("flutter.theme_mode", null)
            check(prefs.edit().putString("flutter.app_language", "zh")
                .putString("flutter.theme_mode", "light").commit())
        }

        override fun after() {
            check(prefs.edit().putString("flutter.app_language", language)
                .putString("flutter.theme_mode", mode).commit())
        }
    }

    @get:Rule(order = 1) val compose = createAndroidComposeRule<NativeMainActivity>()

    private fun awaitChatEntry() {
        compose.waitUntil(10_000) {
            listOf("notice-Welcome", "notice-Channels", "engine-token").any { tag ->
                compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()
            }
        }
        compose.onNodeWithTag("settings-home").assertDoesNotExist()
    }

    @Test fun hardwareBackFromColdSettingsReachesTheChatEntryAndSurvivesRecreation() {
        compose.waitUntil(10_000) { compose.onAllNodes(hasTestTag("open-chats")).fetchSemanticsNodes().isNotEmpty() }
        UiDevice.getInstance(InstrumentationRegistry.getInstrumentation()).pressBack()
        awaitChatEntry()
        compose.activityRule.scenario.recreate()
        awaitChatEntry()
    }

    @Test fun coldVoiceReadingResultReturnsToTheSameQueryWithoutInsertingASignIn() {
        compose.waitUntil(10_000) { compose.onAllNodes(hasTestTag("settings-search")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("settings-search").performClick()
        compose.onNodeWithTag("settings-query").performTextInput("Reading voice")
        compose.onNodeWithTag("result-VoiceReading").performClick()
        compose.onNodeWithTag("voice-reading").assertExists()
        compose.activityRule.scenario.recreate()
        compose.onNodeWithTag("voice-reading").assertExists()
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithTag("settings-query").assert(hasText("Reading voice"))
        compose.onNodeWithTag("engine-token").assertDoesNotExist()
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithTag("open-chats").assertExists()
    }

    @Test fun target28LaunchAndThemePreviewSurviveRecreationWithoutChangingPreferences() {
        val app = compose.activity.application
        assertEquals(28, app.applicationInfo.targetSdkVersion)
        val prefs = app.getSharedPreferences("FlutterSharedPreferences", Context.MODE_PRIVATE)
        val initial = prefs.all.toMap()
        compose.waitUntil(5_000) {
            compose.onAllNodes(hasTestTag("theme-mode")).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("theme-mode").assertTextContains("外观模式").assertTextContains("浅色").performClick()
        compose.onNodeWithTag("mode-light").assertIsSelected()
        assertSystemBarIcons(darkIcons = true)
        compose.onNodeWithTag("mode-dark").performClick().assertIsSelected()
        assertSystemBarIcons(darkIcons = false)
        compose.activityRule.scenario.recreate()
        compose.onNodeWithTag("mode-dark").assertIsSelected()
        assertSystemBarIcons(darkIcons = false)
        compose.onNodeWithTag("mode-light").performClick().assertIsSelected()
        assertSystemBarIcons(darkIcons = true)
        compose.onNodeWithTag("mode-system").performClick().assertIsSelected()
        assertEquals(initial, prefs.all)
    }
    @Test fun standaloneLanguageAndExplicitThemeSaveWriteLegacyKeys() {
        val prefs = compose.activity.application.getSharedPreferences("FlutterSharedPreferences", Context.MODE_PRIVATE)
        compose.waitUntil(10_000) {
            compose.onAllNodes(hasTestTag("choice-language")).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("choice-language").performClick()
        compose.onNodeWithTag("option-language-2").performClick()
        compose.waitUntil(5_000) { prefs.getString("flutter.app_language", null) == "en" }
        compose.onNodeWithTag("theme-mode").assertTextContains("Appearance mode").performClick()
        compose.onNodeWithTag("mode-dark").performClick()
        assertEquals("light", prefs.getString("flutter.theme_mode", null))
        compose.onNodeWithTag("save-theme-mode").performClick()
        compose.waitUntil(5_000) { prefs.getString("flutter.theme_mode", null) == "dark" }
        assertSystemBarIcons(darkIcons = false)
        compose.activityRule.scenario.recreate()
        compose.onNodeWithTag("mode-dark").assertIsSelected()
        assertSystemBarIcons(darkIcons = false)
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithTag("settings-search").performClick()
        compose.onNodeWithTag("settings-query").performTextInput("notifications")
        compose.onNodeWithTag("result-Notifications").performClick()
        compose.onNodeWithTag("switch-Question").assertExists()
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithTag("settings-query").assert(hasText("notifications"))
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithTag("open-chats").assertExists()
        compose.onNodeWithContentDescription("Back").performClick()
        awaitChatEntry()
    }
}

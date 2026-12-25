package io.github.kouzakiumi.dsh_pocket.smoke

import android.content.Context
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import io.github.kouzakiumi.dsh_pocket.shell.NativeMainActivity
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class NativeShellDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<NativeMainActivity>()

    @Test fun target28LaunchAndThemePreviewSurviveRecreationWithoutChangingPreferences() {
        val app = compose.activity.application
        assertEquals(28, app.applicationInfo.targetSdkVersion)
        val prefs = app.getSharedPreferences("FlutterSharedPreferences", Context.MODE_PRIVATE)
        val initial = prefs.all.toMap()
        compose.waitUntil(5_000) {
            compose.onAllNodes(androidx.compose.ui.test.hasTestTag("theme-mode")).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("theme-mode").performClick()
        compose.onNodeWithTag("mode-dark").performClick().assertIsSelected()
        compose.waitForIdle()
        compose.activityRule.scenario.recreate()
        compose.onNodeWithTag("mode-dark").assertIsSelected()
        compose.onNodeWithTag("mode-system").performClick().assertIsSelected()
        assertEquals(initial, prefs.all)
    }
}

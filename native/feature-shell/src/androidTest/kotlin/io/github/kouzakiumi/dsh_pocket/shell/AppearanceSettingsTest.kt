package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class AppearanceSettingsTest {
    @get:Rule val compose = createComposeRule()
    private val store = FlutterSharedPrefsStore(InstrumentationRegistry.getInstrumentation().targetContext,
        "test_accent_settings")
    private val prefs = AppearancePrefs(store)
    private fun choice(id: String) = compose.onNodeWithTag("accent-$id").performScrollTo()
    @After fun clear() { store.clear() }

    @Test fun changePackToCustomDragSelectSuggestedColorAndRestoreLastPresetOnLeavingWallpaper() {
        store.clear()
        check(prefs.setThemePack(ThemePack.PAPER.id))
        var revision by mutableIntStateOf(0)
        var wallpaper by mutableStateOf<Int?>(0xff679cff.toInt())
        compose.setContent {
            DshTheme(darkTheme = false) {
                key(revision) {
                    var appearance by remember { mutableStateOf(prefs.snapshot()) }
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        AccentPalette(L10n.forTag("en"), appearance, wallpaper, false) { source, preset, color ->
                            check(prefs.chooseAccent(source, preset, color))
                            appearance = prefs.snapshot()
                        }
                    }
                }
            }
        }
        choice("custom").performClick()
        compose.runOnIdle { assertNull(prefs.snapshot().themePackId) }
        choice("suggestion-3").performClick()
        val moss = paletteHue(135.0, .075)
        compose.runOnIdle {
            assertEquals(moss, prefs.snapshot().accentCustomColor)
            revision++
        }
        choice("suggestion-3").assertIsSelected()
        // Start on the selected hue (135°) and release inside the track, away from the screen edge.
        choice("hue").assertIsEnabled().performTouchInput {
            swipe(Offset(width * .38f, centerY), Offset(width * .74f, centerY), durationMillis = 450L)
        }
        compose.waitUntil(5_000) { prefs.snapshot().accentCustomColor != moss }
        compose.runOnIdle {
            val updated = prefs.snapshot().accentCustomColor
            assertNotEquals(moss, updated)
            assertTrue(Oklch.fromArgb(updated.toInt()).h in 220.0..320.0)
        }
        choice("amber").performClick()
        compose.onNodeWithTag("accent-hue").assertDoesNotExist()
        choice("wallpaper").performClick()
        compose.runOnIdle { assertEquals(AccentSourcePreference.WALLPAPER, prefs.snapshot().accentSource) }
        choice("wallpaper").performClick()
        compose.runOnIdle {
            assertEquals("amber", prefs.snapshot().accentPresetId)
            assertEquals(AccentSourcePreference.PRESET, prefs.snapshot().accentSource)
            wallpaper = null
            revision++
        }
        choice("amber").assertIsSelected()
        compose.onNodeWithTag("accent-wallpaper").assertDoesNotExist()
    }
}

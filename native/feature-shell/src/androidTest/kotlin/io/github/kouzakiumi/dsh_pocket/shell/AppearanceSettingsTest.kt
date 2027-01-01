package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.viewmodel.compose.viewModel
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

    @Test fun scrollingTheThemePackRowOffscreenDoesNotDiscardTheActiveStudioDraft() {
        val config = ShellConfiguration(prefs.snapshot(), ShellPreferences(store, null).read(), DshAccent.MIST)
        val visible = mutableStateOf(true)
        compose.setContent {
            val model = viewModel<ShellModel>()
            DshTheme(false) {
                if (visible.value) SettingsAppearance(L10n.forTag("en"), model, config, ThemeModePreference.LIGHT, {}, {})
            }
        }
        val list = compose.onNodeWithTag("appearance-sections")
        val open = compose.onNodeWithTag("theme-pack-studio")
        list.performScrollToNode(hasTestTag("theme-pack-studio"))
        open.performScrollTo().performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodes(hasTestTag("theme-studio-randomize")).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("theme-studio-randomize").performClick()
        val undo = compose.onNodeWithTag("theme-studio-undo").assertIsEnabled()
        // Simulate the parent list restoring an earlier anchor while the sheet is above it.
        list.performScrollToIndex(0)
        open.assertDoesNotExist()
        undo.assertIsDisplayed().performClick().assertIsNotEnabled()
        compose.runOnIdle { visible.value = false }
        compose.onNodeWithTag("theme-studio").assertDoesNotExist()
    }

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

    @Test fun fontChoiceUsesBottomSheetWithSampleTextAndNonFontChoiceKeepsDialog() {
        val strings = L10n.forTag("en")
        var chosenUi: UiFontPreference? = null
        compose.setContent {
            DshTheme(darkTheme = false) {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    ChoiceRow("ui", strings.hubSettingsUiFont, strings, UiFontPreference.SYSTEM,
                        UiFontPreference.entries, false, { option -> option.name },
                        sampleFamily = { androidx.compose.ui.text.font.FontFamily.Default }) { chosenUi = it }
                    ChoiceRow("language", strings.engineLanguageTitle, strings, AppLanguagePreference.EN,
                        AppLanguagePreference.entries, false, { option -> option.name }) { }
                }
            }
        }
        compose.onNodeWithTag("choice-ui").performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag("font-sheet-ui").fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals(3, compose.onAllNodesWithText("Ag 永 01").fetchSemanticsNodes().size)
        compose.onNodeWithTag("option-ui-1").assertIsSelected()
        compose.onNodeWithTag("option-ui-2").performClick()
        assertEquals(UiFontPreference.SOURCE_HAN, chosenUi)
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag("font-sheet-ui").fetchSemanticsNodes().isEmpty()
        }
        // Non-font choices still use AlertDialog rows and never show the font sample string.
        compose.onNodeWithTag("choice-language").performClick()
        compose.onNodeWithTag("option-language-0").assertExists()
        compose.onNodeWithTag("font-sheet-language").assertDoesNotExist()
        assertEquals(0, compose.onAllNodesWithText("Ag 永 01").fetchSemanticsNodes().size)
    }

    @Test fun fontSampleDescriptorsCoverAllExplicitFontPreferences() {
        for (p in UiFontPreference.entries) {
            val d = fontSampleDescriptor("ui", p, null, emptyMap())
            assertNotNull(d)
            when (p) {
                UiFontPreference.SYSTEM -> assertEquals(FontDescriptor.SystemSans, d)
                UiFontPreference.SOURCE_HAN -> assertEquals(FontDescriptor.Named(FontResolver.FAMILY_NOTO_SANS_SC), d)
                else -> assertEquals(FontResolver.previewPackUi(null, emptyMap()), d)
            }
        }
        for (p in MonoFontPreference.entries) {
            val d = fontSampleDescriptor("mono", p, null, emptyMap())
            assertNotNull(d)
            when (p) {
                MonoFontPreference.SYSTEM -> assertEquals(FontDescriptor.SystemMono, d)
                MonoFontPreference.JET_BRAINS -> assertEquals(FontDescriptor.Named(FontResolver.FAMILY_JETBRAINS_MONO), d)
                MonoFontPreference.MAPLE -> assertEquals(FontDescriptor.Named(FontResolver.FAMILY_MAPLE_MONO_NF), d)
                else -> assertEquals(FontResolver.previewPackMono(null, emptyMap()), d)
            }
        }
    }

    @Test fun saveErrorBannerDisablesRetryWhileSavingAndTriggersRetryWhenIdle() {
        val strings = L10n.forTag("en")
        val saving = mutableStateOf(true)
        var retries = 0
        compose.setContent {
            DshTheme(darkTheme = false) {
                ShellSaveErrorBanner(strings, saving.value, { retries++ })
            }
        }
        compose.onNodeWithText(strings.commonSaveFailedRetry).assertIsDisplayed()
        compose.onNodeWithTag("shell-save-retry").assertIsNotEnabled()
        compose.runOnIdle { saving.value = false }
        compose.onNodeWithTag("shell-save-retry").assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(1, retries) }
    }

    @Test fun licensesContentOffersRetryAfterEmptyLoadAndShowsLoadedItems() {
        val strings = L10n.forTag("en")
        var loads = 0
        compose.setContent {
            DshTheme(darkTheme = false) {
                LicensesContent(selected = null, strings = strings, load = {
                    if (++loads == 1) emptyList() else listOf("MIT.txt")
                }, select = {})
            }
        }
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag("licenses-retry").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText(strings.commonFailedTryAgain).assertIsDisplayed()
        compose.onNodeWithTag("licenses-retry").performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("MIT.txt").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("licenses-retry").assertDoesNotExist()
        compose.runOnIdle { assertEquals(2, loads) }
    }
}

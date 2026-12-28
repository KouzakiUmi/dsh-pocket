package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import org.junit.Rule
import org.junit.Test
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.assertDoesNotExist
import androidx.compose.ui.test.onNodeWithText
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.wallpaperSampleAnswer
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.wallpaperSampleTitle

class WallpaperSettingsTest {
    @get:Rule val rule = createComposeRule()

    @Test fun wallpaperAndLaunchModesShowDefaultAndCustomMiniPhoneChoices() {
        val strings = L10n.forTag("en")
        rule.setContent {
            DshTheme(darkTheme = true) {
                WallpaperSettings(strings = strings, initialPage = "wallpaper", onBack = {})
            }
        }
        rule.waitUntil(5_000) {
            rule.onAllNodes(androidx.compose.ui.test.hasTestTag("media-choice-default")).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag("media-choice-default").assertIsDisplayed().assertIsSelected()
        rule.onNodeWithTag("media-choice-custom").assertIsDisplayed()
        rule.onNodeWithTag("media-pick").assertIsDisplayed()
    }

    @Test fun launchScreenModeRendersSideBySideChoices() {
        val strings = L10n.forTag("en")
        rule.setContent {
            DshTheme(darkTheme = false) {
                WallpaperSettings(strings = strings, initialPage = "launch-screen", onBack = {})
            }
        }
        rule.waitUntil(5_000) {
            rule.onAllNodes(androidx.compose.ui.test.hasTestTag("media-choice-default")).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag("media-choice-default").assertIsDisplayed().assertIsSelected()
        rule.onNodeWithTag("media-choice-custom").assertIsDisplayed()
    }

    @Test fun inlineLaunchShowsDefaultBrandPreviewAndInlineControlsWithoutJumpRows() {
        val strings = L10n.forTag("en")
        rule.setContent {
            DshTheme(darkTheme = false) {
                androidx.compose.foundation.layout.Column(
                    modifier = androidx.compose.ui.Modifier.verticalScroll(
                        androidx.compose.foundation.rememberScrollState(),
                    ),
                ) {
                    WallpaperInlineSection(strings = strings, initialPage = "launch-screen", reducedMotion = true, lightweight = true)
                }
            }
        }
        rule.waitUntil(5_000) {
            rule.onAllNodes(androidx.compose.ui.test.hasTestTag("media-choice-default")).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag("media-choice-default").assertIsDisplayed().assertIsSelected()
        rule.onNodeWithTag("media-choice-custom").assertIsDisplayed()
        // Preview entry is always available even when launch screen is on its default look.
        rule.onNodeWithTag("media-preview").performScrollTo().assertIsDisplayed().performClick()
        rule.waitUntil(5_000) {
            rule.onAllNodes(androidx.compose.ui.test.hasTestTag("launch-preview-default")).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag("launch-preview-default").assertIsDisplayed()
        rule.onNodeWithTag("media-preview-done").performClick()
        rule.onNodeWithTag("launch-preview-default").assertDoesNotExist()
        rule.onNodeWithTag("media-pick").performScrollTo().assertIsDisplayed()
    }

    @Test fun inlineWallpaperPreviewShowsSampleChatHeader() {
        val strings = L10n.forTag("en")
        rule.setContent {
            DshTheme(darkTheme = false) {
                androidx.compose.foundation.layout.Column(
                    modifier = androidx.compose.ui.Modifier.verticalScroll(
                        androidx.compose.foundation.rememberScrollState(),
                    ),
                ) {
                    WallpaperInlineSection(strings = strings, initialPage = "wallpaper", reducedMotion = true, lightweight = true)
                }
            }
        }
        rule.waitUntil(5_000) {
            rule.onAllNodes(androidx.compose.ui.test.hasTestTag("media-preview")).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag("media-preview").performScrollTo().performClick()
        rule.waitUntil(5_000) {
            rule.onAllNodes(androidx.compose.ui.test.hasText(strings.wallpaperSampleTitle)).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText(strings.wallpaperSampleAnswer).assertExists()
        rule.onNodeWithTag("media-preview-done").performClick()
    }
}

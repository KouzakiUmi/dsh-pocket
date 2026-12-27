package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import org.junit.Rule
import org.junit.Test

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
}

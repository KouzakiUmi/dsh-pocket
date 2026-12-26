package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class PresetSettingsTest {
    @get:Rule val rule = createComposeRule()

    @Test fun newPresetPreviewsTheExactBundleBeforeStartingCreator() {
        val host = PresetPageCarrier()
        rule.setContent {
            DshTheme(darkTheme = false) {
                PresetSettings(host, L10n.forTag("en"), null, { true }, { error("Premature session") }, {})
            }
        }
        rule.waitUntil(5_000) { rule.onAllNodesWithTag("preset-new").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("preset-new").performClick()
        rule.waitUntil(5_000) { rule.onAllNodesWithTag("preset-name").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("preset-name").performTextInput("Code review")
        rule.onNodeWithTag("preset-id").assertTextContains("code-review")
        rule.onNodeWithTag("preset-continue").performClick()
        rule.waitUntil(5_000) {
            rule.onAllNodesWithText("dsh-preset-code-review/cordis.patch.yml", substring = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag("preset-continue").performClick()
        rule.onNodeWithTag("preset-hold").assertExists()
        assertTrue(host.writes.isEmpty())
    }
}

package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10nLocale
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class SkillSettingsTest {

    @get:Rule
    val rule = createComposeRule()

    private val en = L10n.of(L10nLocale.En)

    @Test
    fun hostTabSearchesAndOpensSkillDetail() {
        val skills = listOf(
            HostSkillInfo(
                name = "release-notes",
                description = "Draft changelog",
                whenToUse = "Before release",
                path = "/w/.dsh/skills/release-notes/SKILL.md",
                modelInvocable = false,
            ),
            HostSkillInfo(
                name = "review",
                description = "Inspect changes",
            ),
        )
        var uiState by mutableStateOf(
            SkillSettingsState(
                tab = SkillSettingsTab.Host,
                selectedSessionId = "s-1",
                hostSkills = skills,
            ),
        )
        rule.setContent {
            DshTheme(darkTheme = false) {
                SkillSettingsContent(
                    state = uiState,
                    strings = en,
                    onBack = {},
                    onSelectTab = { uiState = uiState.copy(tab = it) },
                    onSelectSession = {},
                    onRetryHost = {},
                    onHostQueryChange = { uiState = uiState.copy(hostQuery = it) },
                    onOpenHostDetail = { uiState = uiState.copy(mode = SkillPageMode.HostDetail, selectedHostSkill = it) },
                    onUseHostSkill = null,
                    onRetryLocal = {},
                    onLocalQueryChange = {},
                    onOpenLocalDetail = {},
                    onRetryLocalDetail = {},
                    onRequestSetLearn = {},
                    onRequestToggleLocal = { _, _ -> },
                    onRequestRestoreLocal = { _, _ -> },
                    onRequestDeleteLocal = {},
                    onRequestAcceptDraft = {},
                    onRequestDiscardDraft = {},
                    onConfirmAccept = {},
                    onConfirmCancel = {},
                )
            }
        }

        rule.onNodeWithTag(SkillSettingsTags.hostRow("release-notes")).assertIsDisplayed()
        rule.onNodeWithTag(SkillSettingsTags.hostRow("review")).assertIsDisplayed()

        rule.onNodeWithTag(SkillSettingsTags.Search).performTextInput("changelog")
        rule.onNodeWithTag(SkillSettingsTags.hostRow("release-notes")).assertIsDisplayed()
        rule.onNodeWithTag(SkillSettingsTags.hostRow("review")).assertDoesNotExist()

        rule.onNodeWithTag(SkillSettingsTags.hostRow("release-notes")).performClick()
        rule.onNodeWithTag(SkillSettingsTags.Root).assertIsDisplayed()
    }

    @Test
    fun localTabShowsUnavailableOrConfirmsToggle() {
        var confirmed = 0
        var cancelled = 0
        val localSkill = LocalSkillSummary(
            name = "mail-check",
            display = "Check Mail",
            description = "Open inbox",
            state = LocalSkillState.Active,
            uses = 2L,
        )
        var uiState by mutableStateOf(
            SkillSettingsState(
                tab = SkillSettingsTab.Local,
                localAvailable = false,
            ),
        )
        rule.setContent {
            DshTheme(darkTheme = false) {
                SkillSettingsContent(
                    state = uiState,
                    strings = en,
                    onBack = {},
                    onSelectTab = {},
                    onSelectSession = {},
                    onRetryHost = {},
                    onHostQueryChange = {},
                    onOpenHostDetail = {},
                    onUseHostSkill = null,
                    onRetryLocal = {},
                    onLocalQueryChange = {},
                    onOpenLocalDetail = {},
                    onRetryLocalDetail = {},
                    onRequestSetLearn = {},
                    onRequestToggleLocal = { s, on ->
                        uiState = uiState.copy(pendingConfirm = SkillConfirmAction.ToggleLocalSkill(s, on))
                    },
                    onRequestRestoreLocal = { _, _ -> },
                    onRequestDeleteLocal = {},
                    onRequestAcceptDraft = {},
                    onRequestDiscardDraft = {},
                    onConfirmAccept = {
                        confirmed++
                        uiState = uiState.copy(pendingConfirm = null)
                    },
                    onConfirmCancel = {
                        cancelled++
                        uiState = uiState.copy(pendingConfirm = null)
                    },
                )
            }
        }

        rule.onNodeWithTag(SkillSettingsTags.LocalUnavailable).assertIsDisplayed()

        rule.runOnUiThread {
            uiState = uiState.copy(localAvailable = true, localSkills = listOf(localSkill))
        }
        rule.onNodeWithTag(SkillSettingsTags.localToggle("mail-check")).performClick()
        rule.onNodeWithTag(SkillSettingsTags.ConfirmDialog).assertIsDisplayed()
        rule.onNodeWithTag(SkillSettingsTags.ConfirmCancel).performClick()
        assertEquals(0, confirmed)
        assertEquals(1, cancelled)

        rule.onNodeWithTag(SkillSettingsTags.localToggle("mail-check")).performClick()
        rule.onNodeWithTag(SkillSettingsTags.ConfirmAccept).performClick()
        assertEquals(1, confirmed)
    }
}

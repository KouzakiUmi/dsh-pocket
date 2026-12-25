package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10nLocale
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class ScheduleSettingsTest {

    @get:Rule
    val rule = createComposeRule()

    private val en = L10n.of(L10nLocale.En)

    private val activeTask = ScheduleTask.fromJson(
        buildJsonObject {
            put("id", "t-active")
            put("kind", "daily")
            put("title", "Morning standup")
            put("prompt", "Summarize commits")
            put("time", "09:00")
            put("timeZone", "UTC")
            putJsonObject("target") { put("kind", "new") }
            put("status", "active")
            put("scheduledAt", "2026-12-27T09:00:00Z")
        },
    )!!

    private val endedTask = ScheduleTask.fromJson(
        buildJsonObject {
            put("id", "t-ended")
            put("kind", "at")
            put("sessionId", "s-1")
            put("title", "One-shot check")
            put("prompt", "Verify deploy")
            put("status", "inactive")
            putJsonObject("lastDelivery") { put("deliveredAt", "2026-12-20T09:00:00Z") }
        },
    )!!

    @Test
    fun listFiltersAndSearchesTasks() {
        var uiState by mutableStateOf(ScheduleSettingsState(tasks = listOf(activeTask, endedTask)))
        rule.setContent {
            DshTheme(darkTheme = false) {
                ScheduleSettingsContent(
                    state = uiState,
                    strings = en,
                    canToggle = { it.usesTargetProtocol },
                    onBack = {},
                    onRetry = {},
                    onQueryChange = { q -> uiState = uiState.copy(query = q) },
                    onFilterChange = { f -> uiState = uiState.copy(filter = f) },
                    onOpenDetail = {},
                    onOpenCreate = {},
                    onOpenEdit = {},
                    onRequestToggle = { _, _ -> },
                    onRequestRunNow = {},
                    onRequestDelete = {},
                    onRetryHistory = {},
                    onLoadMoreHistory = {},
                    onUpdateEditor = {},
                    onSubmitEditor = {},
                    onConfirmAccept = {},
                    onConfirmCancel = {},
                )
            }
        }

        rule.onNodeWithTag(ScheduleSettingsTags.row("t-active")).assertIsDisplayed()
        rule.onNodeWithTag(ScheduleSettingsTags.row("t-ended")).assertIsDisplayed()

        rule.onNodeWithTag(ScheduleSettingsTags.FilterEnded).performClick()
        rule.onNodeWithTag(ScheduleSettingsTags.row("t-active")).assertDoesNotExist()
        rule.onNodeWithTag(ScheduleSettingsTags.row("t-ended")).assertIsDisplayed()

        rule.onNodeWithTag(ScheduleSettingsTags.FilterAll).performClick()
        rule.onNodeWithTag(ScheduleSettingsTags.Search).performTextInput("standup")
        rule.onNodeWithTag(ScheduleSettingsTags.row("t-active")).assertIsDisplayed()
        rule.onNodeWithTag(ScheduleSettingsTags.row("t-ended")).assertDoesNotExist()
    }

    @Test
    fun detailDeleteRequiresExplicitConfirmation() {
        var confirmed = 0
        var cancelled = 0
        var uiState by mutableStateOf(
            ScheduleSettingsState(
                tasks = listOf(activeTask),
                mode = SchedulePageMode.Detail,
                selectedTask = activeTask,
                history = ScheduleHistory(
                    runs = listOf(ScheduleRun("2026-12-26T09:00:00Z", "2026-12-26T09:00:01Z", "Done")),
                ),
            ),
        )
        rule.setContent {
            DshTheme(darkTheme = false) {
                ScheduleSettingsContent(
                    state = uiState,
                    strings = en,
                    canToggle = { it.usesTargetProtocol },
                    onBack = {},
                    onRetry = {},
                    onQueryChange = {},
                    onFilterChange = {},
                    onOpenDetail = {},
                    onOpenCreate = {},
                    onOpenEdit = {},
                    onRequestToggle = { _, _ -> },
                    onRequestRunNow = {},
                    onRequestDelete = { t -> uiState = uiState.copy(pendingConfirm = ScheduleConfirmAction.Delete(t)) },
                    onRetryHistory = {},
                    onLoadMoreHistory = {},
                    onUpdateEditor = {},
                    onSubmitEditor = {},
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

        rule.onNodeWithTag(ScheduleSettingsTags.DeleteButton).performScrollTo().assertIsDisplayed().performClick()
        rule.onNodeWithTag(ScheduleSettingsTags.ConfirmDialog).assertIsDisplayed()
        rule.onNodeWithTag(ScheduleSettingsTags.ConfirmCancel).performClick()
        assertEquals(0, confirmed)
        assertEquals(1, cancelled)

        rule.onNodeWithTag(ScheduleSettingsTags.DeleteButton).performScrollTo().assertIsDisplayed().performClick()
        rule.onNodeWithTag(ScheduleSettingsTags.ConfirmAccept).performClick()
        assertEquals(1, confirmed)
    }
}

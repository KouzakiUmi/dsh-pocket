package io.github.kouzakiumi.dsh_pocket.settings

import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10nLocale
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.botsDiscard
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.botsKeepEditing
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonBack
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
    fun createEditorKeepsTheDraftUntilDiscardIsConfirmedFromEitherBackControl() {
        val carrier = PresetPageCarrier()
        lateinit var dispatcher: OnBackPressedDispatcher
        var exits = 0
        rule.setContent {
            dispatcher = checkNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
            DshTheme(darkTheme = false) {
                ScheduleSettings(carrier, en, onBack = { exits++ }) { _, _, _ -> error("Unexpected send") }
            }
        }
        rule.onNodeWithTag(ScheduleSettingsTags.CreateButton).performClick()
        rule.onNodeWithTag(ScheduleSettingsTags.EditorTitle).performTextInput("Draft title")
        rule.runOnIdle { dispatcher.onBackPressed() }
        rule.onNodeWithText(en.botsKeepEditing).performClick()
        rule.onNodeWithText("Draft title").assertIsDisplayed()
        rule.onNodeWithContentDescription(en.commonBack).performClick()
        rule.onNodeWithText(en.botsDiscard).performClick()
        rule.onNodeWithTag(ScheduleSettingsTags.CreateButton).assertIsDisplayed()
        rule.onNodeWithTag(ScheduleSettingsTags.EditorTitle).assertDoesNotExist()
        assertEquals(0, exits)
        assertEquals(listOf("schedule/catalog"), carrier.writes.toList())
    }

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
                    runs = List(12) { ScheduleRun("2026-12-26T09:00:00Z", "2026-12-26T09:00:01Z", "Done #$it") },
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

        fun requestDelete() {
            // The delete section is a separate lazy item after the run history.
            rule.onNode(hasScrollToIndexAction()).performScrollToNode(hasTestTag(ScheduleSettingsTags.DeleteButton))
            rule.onNodeWithTag(ScheduleSettingsTags.DeleteButton)
                .performScrollTo().assertIsDisplayed().assertIsEnabled().performClick()
            rule.onNodeWithTag(ScheduleSettingsTags.ConfirmDialog).assertIsDisplayed()
            rule.runOnIdle { assertEquals(0, confirmed) }
        }
        requestDelete()
        rule.onNodeWithTag(ScheduleSettingsTags.ConfirmCancel).performClick()
        rule.onNodeWithTag(ScheduleSettingsTags.ConfirmDialog).assertDoesNotExist()
        assertEquals(0, confirmed)
        assertEquals(1, cancelled)

        requestDelete()
        rule.onNodeWithTag(ScheduleSettingsTags.ConfirmAccept).performClick()
        rule.onNodeWithTag(ScheduleSettingsTags.ConfirmDialog).assertDoesNotExist()
        assertEquals(1, confirmed)
        assertEquals(1, cancelled)
    }
}

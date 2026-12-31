package io.github.kouzakiumi.dsh_pocket.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.DshConfirmDialog
import io.github.kouzakiumi.dsh_pocket.core.design.FeatureEmptyView
import io.github.kouzakiumi.dsh_pocket.core.design.FeatureKind
import io.github.kouzakiumi.dsh_pocket.core.design.DshIcons
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsDivider
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsScaffold
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsSection
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsSwitchRow
import io.github.kouzakiumi.dsh_pocket.core.design.DshSpace
import io.github.kouzakiumi.dsh_pocket.core.design.DshSwitch
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.botsDiscard
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.botsDiscardTitle
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.botsKeepEditing
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.pluginConfigUnsaved
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonBack
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonCancel
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonClear
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonConfirm
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonDelete
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonEdit
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonName
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonPaused
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonNewChat
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonRunning
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.scheduleEachNew
import java.time.Instant
import kotlinx.coroutines.delay
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonRetry
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonSave
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonSaved
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonStatus
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresChat
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresCronExpression
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresCronFieldGuide
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresDate
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresEnded
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresEvery
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresMonthDayChoice
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresNew
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresRepeat
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresRepeatCustom
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresRepeatInterval
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresScheduleActive
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresScheduleChatDeleted
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresScheduleCreateTitle
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresScheduleCreated
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresScheduleDelete
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresScheduleDeleteHint
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresScheduleDeleteTitle
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresScheduleDeleted
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresScheduleEdit
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresScheduleEditTitle
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresScheduleHistory
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresScheduleHistoryReadFailed
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresScheduleHistoryUnavailable
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresScheduleInstruction
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresScheduleInstructionHint
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresScheduleLastRun
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresScheduleLinkedChat
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresScheduleNameHint
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresScheduleNeverRun
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresScheduleNewTask
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresScheduleNextRun
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresScheduleNotFound
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresScheduleRetention
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresScheduleRetentionUnknown
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresScheduleRule
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresScheduleRun
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresScheduleRunLocation
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresScheduleRunNow
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresScheduleRunTime
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresScheduleSent
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresScheduleSummaryEnded
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresScheduleSummaryNext
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresScheduleUntitled
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresSchedules
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresSchedulesActiveCount
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresSchedulesAllCount
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresSchedulesEmpty
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresSchedulesEmptyHint
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresSchedulesEndedCount
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresSchedulesNoActive
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresSchedulesNoEnded
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresSchedulesNoMatch
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresSchedulesReadFailed
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresSchedulesSearch
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresTime
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresTimeZone
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresWeekdayFri
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresWeekdayMon
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresWeekdaySat
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresWeekdaySun
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresWeekdayThu
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresWeekdayTue
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresWeekdayWed
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.stateLoading
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier

/** Stable Compose test tags for [ScheduleSettings]. */
private fun ScheduleTarget.label(strings: L10n) = when (this) {
    ScheduleTarget.Session -> strings.featuresChat
    ScheduleTarget.NewOnce -> strings.commonNewChat
    ScheduleTarget.NewEachRun -> strings.scheduleEachNew
}

object ScheduleSettingsTags {
    const val Root = "schedule-settings"
    const val Search = "schedule-settings-search"
    const val SearchClear = "schedule-settings-search-clear"
    const val FilterAll = "schedule-settings-filter-all"
    const val FilterActive = "schedule-settings-filter-active"
    const val FilterEnded = "schedule-settings-filter-ended"
    const val CreateButton = "schedule-settings-create"
    const val Loading = "schedule-settings-loading"
    const val Error = "schedule-settings-error"
    const val Retry = "schedule-settings-retry"
    const val Empty = "schedule-settings-empty"
    const val ActionError = "schedule-settings-action-error"
    const val Notice = "schedule-settings-notice"
    const val EditButton = "schedule-settings-edit"
    const val RunNowButton = "schedule-settings-run-now"
    const val DeleteButton = "schedule-settings-delete"
    const val HistoryRetry = "schedule-settings-history-retry"
    const val HistoryMore = "schedule-settings-history-more"
    const val EditorTitle = "schedule-settings-editor-title"
    const val EditorPrompt = "schedule-settings-editor-prompt"
    const val EditorSession = "schedule-settings-editor-session"
    const val EditorCron = "schedule-settings-editor-cron"
    const val EditorDate = "schedule-settings-editor-date"
    const val EditorTime = "schedule-settings-editor-time"
    const val EditorInterval = "schedule-settings-editor-interval"
    const val EditorZone = "schedule-settings-editor-zone"
    const val EditorSave = "schedule-settings-editor-save"
    const val ConfirmDialog = "schedule-settings-confirm-dialog"
    const val ConfirmAccept = "schedule-settings-confirm-accept"
    const val ConfirmCancel = "schedule-settings-confirm-cancel"

    fun row(taskId: String): String = "schedule-settings-row:$taskId"
    fun toggle(taskId: String): String = "schedule-settings-toggle:$taskId"
    fun repeatChip(kind: ScheduleRepeatKind): String = "schedule-settings-repeat:${kind.name}"
}

/**
 * Pure Compose automation tasks screen built on [DshSettingsScaffold].
 *
 * Aligns with `schedule_list_api.dart`, `features_api.dart`, `editors_api.dart`,
 * and Flutter `schedules_page.dart` / `schedule_editor/`:
 * - Catalog list with search and All / Active / Ended filter chips.
 * - Detail view with rule summary, selectable prompt, linked chat, run history & pagination.
 * - Create/edit form with local cron/timing validation.
 * - Enable/disable toggle gated on target-protocol Host capability (never fakes success).
 * - Explicit confirmation dialogs for delete, run-now, enable/disable toggle, and create.
 */
@Composable
fun ScheduleSettings(
    carrier: DshCarrier,
    strings: L10n,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    initialSession: String? = null,
    initialTask: String? = null,
    queue: suspend (String, String, String?) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val controller = remember(carrier, scope, strings) {
        ScheduleSettingsController(
            gateway = CarrierScheduleSettingsGateway(carrier, queue),
            initialSession = initialSession, initialTask = initialTask,
            scope = scope,
            strings = strings,
        )
    }
    val state by controller.state.collectAsState()

    LaunchedEffect(controller) {
        controller.start()
    }
    DisposableEffect(controller) {
        onDispose { controller.cancel() }
    }

    ScheduleSettingsContent(
        state = state,
        strings = strings,
        canToggle = { controller.canToggle(it) },
        onBack = {
            if (controller.navigateBack()) onBack()
        },
        onRetry = controller::refresh,
        onQueryChange = controller::setQuery,
        onFilterChange = controller::setFilter,
        onOpenDetail = controller::openDetail,
        onOpenCreate = controller::openCreate,
        onOpenEdit = controller::openEdit,
        onRequestToggle = controller::requestToggle,
        onRequestRunNow = controller::requestRunNow,
        onRequestDelete = controller::requestDelete,
        onRetryHistory = controller::retryHistory,
        onLoadMoreHistory = controller::loadMoreHistory,
        onUpdateEditor = controller::updateEditor,
        onSubmitEditor = controller::submitEditor,
        onConfirmAccept = controller::confirmPending,
        onConfirmCancel = controller::dismissConfirm,
        modifier = modifier,
    )
}

@Composable
internal fun ScheduleSettingsContent(
    state: ScheduleSettingsState,
    strings: L10n,
    canToggle: (ScheduleTask) -> Boolean,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onQueryChange: (String) -> Unit,
    onFilterChange: (ScheduleFilter) -> Unit,
    onOpenDetail: (ScheduleTask) -> Unit,
    onOpenCreate: () -> Unit,
    onOpenEdit: (ScheduleTask) -> Unit,
    onRequestToggle: (ScheduleTask, Boolean) -> Unit,
    onRequestRunNow: (ScheduleTask) -> Unit,
    onRequestDelete: (ScheduleTask) -> Unit,
    onRetryHistory: () -> Unit,
    onLoadMoreHistory: () -> Unit,
    onUpdateEditor: ((ScheduleEditorState) -> ScheduleEditorState) -> Unit,
    onSubmitEditor: () -> Unit,
    onConfirmAccept: () -> Unit,
    onConfirmCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val pageTitle = when (state.mode) {
        SchedulePageMode.List -> strings.featuresSchedules
        SchedulePageMode.Detail -> state.selectedTask?.title?.ifBlank { strings.featuresScheduleUntitled }
            ?: strings.featuresSchedules
        SchedulePageMode.Create -> strings.featuresScheduleCreateTitle
        SchedulePageMode.Edit -> strings.featuresScheduleEditTitle
    }
    BackHandler(enabled = state.mode != SchedulePageMode.List, onBack = onBack)

    DshSettingsScaffold(
        title = pageTitle,
        modifier = modifier.testTag(ScheduleSettingsTags.Root),
        onNavigateBack = onBack,
        backContentDescription = strings.commonBack,
        actions = {
            if (state.mode == SchedulePageMode.List) {
                TextButton(
                    onClick = onOpenCreate,
                    enabled = !state.busy,
                    modifier = Modifier.testTag(ScheduleSettingsTags.CreateButton),
                ) {
                    Text(strings.featuresNew)
                }
            }
        },
        contentPadding = PaddingValues(horizontal = DshSpace.md, vertical = DshSpace.md),
    ) {
        val noticeText = when (state.notice) {
            "saved" -> strings.commonSaved
            "deleted" -> strings.featuresScheduleDeleted
            "not_found" -> strings.featuresScheduleNotFound
            "sent" -> strings.featuresScheduleSent
            "created" -> strings.featuresScheduleCreated
            else -> null
        }
        if (noticeText != null) {
            item(key = "notice") {
                Surface(
                    color = DshThemeTokens.colors.successContainer,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag(ScheduleSettingsTags.Notice),
                ) {
                    Text(
                        text = noticeText,
                        color = DshThemeTokens.colors.onSuccessContainer,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(DshSpace.md),
                    )
                }
            }
        }

        if (state.actionError != null) {
            item(key = "action-error") {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag(ScheduleSettingsTags.ActionError),
                ) {
                    Text(
                        text = state.actionError,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(DshSpace.md),
                    )
                }
            }
        }

        when (state.mode) {
            SchedulePageMode.List -> scheduleListItems(
                state = state,
                strings = strings,
                canToggle = canToggle,
                onRetry = onRetry,
                onQueryChange = onQueryChange,
                onFilterChange = onFilterChange,
                onOpenDetail = onOpenDetail,
                onOpenCreate = onOpenCreate,
                onRequestToggle = onRequestToggle,
            )
            SchedulePageMode.Detail -> scheduleDetailItems(
                state = state,
                strings = strings,
                canToggle = canToggle,
                onOpenEdit = onOpenEdit,
                onRequestToggle = onRequestToggle,
                onRequestRunNow = onRequestRunNow,
                onRequestDelete = onRequestDelete,
                onRetryHistory = onRetryHistory,
                onLoadMoreHistory = onLoadMoreHistory,
            )
            SchedulePageMode.Create, SchedulePageMode.Edit -> scheduleEditorItems(
                state = state,
                strings = strings,
                onUpdateEditor = onUpdateEditor,
                onSubmitEditor = onSubmitEditor,
            )
        }
    }

    val confirm = state.pendingConfirm
    if (state.confirmDiscard) {
        DshConfirmDialog(
            strings.botsDiscardTitle, strings.pluginConfigUnsaved, strings.botsDiscard, strings.botsKeepEditing,
            onConfirm = onConfirmAccept, onDismiss = onConfirmCancel, destructive = true,
        )
    } else if (confirm != null) {
        ScheduleConfirmDialog(
            action = confirm,
            strings = strings,
            onAccept = onConfirmAccept,
            onCancel = onConfirmCancel,
        )
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.scheduleListItems(
    state: ScheduleSettingsState,
    strings: L10n,
    canToggle: (ScheduleTask) -> Boolean,
    onRetry: () -> Unit,
    onQueryChange: (String) -> Unit,
    onFilterChange: (ScheduleFilter) -> Unit,
    onOpenDetail: (ScheduleTask) -> Unit,
    onOpenCreate: () -> Unit,
    onRequestToggle: (ScheduleTask, Boolean) -> Unit,
) {
    if (state.loading && state.tasks.isEmpty()) {
        item(key = "loading") {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = DshSpace.xl)
                    .testTag(ScheduleSettingsTags.Loading),
                contentAlignment = Alignment.Center,
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(DshSpace.sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                    Text(strings.stateLoading, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        return
    }

    if (state.loadError != null && state.tasks.isEmpty()) {
        item(key = "error") {
            DshSettingsSection(modifier = Modifier.testTag(ScheduleSettingsTags.Error)) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(DshSpace.md),
                    verticalArrangement = Arrangement.spacedBy(DshSpace.sm),
                ) {
                    Text(
                        text = strings.featuresSchedulesReadFailed,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    Text(
                        text = state.loadError,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TextButton(
                        onClick = onRetry,
                        modifier = Modifier.testTag(ScheduleSettingsTags.Retry),
                    ) {
                        Text(strings.commonRetry)
                    }
                }
            }
        }
        return
    }

    if (state.tasks.isEmpty()) {
        item(key = "empty") {
            DshSettingsSection(modifier = Modifier.testTag(ScheduleSettingsTags.Empty)) {
                FeatureEmptyView(FeatureKind.automation, strings.featuresSchedulesEmpty,
                    Modifier.padding(top = 40.dp, bottom = 24.dp), message = strings.featuresSchedulesEmptyHint,
                    action = strings.featuresScheduleNewTask to onOpenCreate)
            }
        }
        return
    }

    item(key = "search-and-filters") {
        Column(verticalArrangement = Arrangement.spacedBy(DshSpace.sm)) {
            OutlinedTextField(
                value = state.query,
                onValueChange = onQueryChange,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag(ScheduleSettingsTags.Search),
                placeholder = { Text(strings.featuresSchedulesSearch) },
                singleLine = true,
                trailingIcon = {
                    if (state.query.isNotEmpty()) {
                        IconButton(
                            onClick = { onQueryChange("") },
                            modifier = Modifier.testTag(ScheduleSettingsTags.SearchClear),
                        ) {
                            Icon(DshIcons.Close, contentDescription = strings.commonClear)
                        }
                    }
                },
            )
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(DshSpace.sm),
            ) {
                FilterChip(
                    selected = state.filter == ScheduleFilter.All,
                    onClick = { onFilterChange(ScheduleFilter.All) },
                    label = { Text(strings.featuresSchedulesAllCount(state.tasks.size.toLong())) },
                    modifier = Modifier.testTag(ScheduleSettingsTags.FilterAll),
                )
                FilterChip(
                    selected = state.filter == ScheduleFilter.Active,
                    onClick = { onFilterChange(ScheduleFilter.Active) },
                    label = { Text(strings.featuresSchedulesActiveCount(state.activeCount.toLong())) },
                    modifier = Modifier.testTag(ScheduleSettingsTags.FilterActive),
                )
                if (state.tasks.any { it.isPaused } || state.filter == ScheduleFilter.Paused) {
                    FilterChip(
                        selected = state.filter == ScheduleFilter.Paused,
                        onClick = { onFilterChange(ScheduleFilter.Paused) },
                        label = { Text(strings.commonPaused) },
                    )
                }
                FilterChip(
                    selected = state.filter == ScheduleFilter.Ended,
                    onClick = { onFilterChange(ScheduleFilter.Ended) },
                    label = { Text(strings.featuresSchedulesEndedCount(state.endedCount.toLong())) },
                    modifier = Modifier.testTag(ScheduleSettingsTags.FilterEnded),
                )
            }
        }
    }

    val shown = state.filteredTasks(strings)
    if (shown.isEmpty()) {
        item(key = "no-match") {
            DshSettingsSection(modifier = Modifier.testTag(ScheduleSettingsTags.Empty)) {
                Text(
                    text = when {
                        state.query.trim().isNotEmpty() -> strings.featuresSchedulesNoMatch
                        state.filter == ScheduleFilter.Active -> strings.featuresSchedulesNoActive
                        else -> strings.featuresSchedulesNoEnded
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(DshSpace.md),
                )
            }
        }
        return
    }

    item(key = "tasks") {
        DshSettingsSection {
            shown.forEachIndexed { index, task ->
                if (index > 0) DshSettingsDivider()
                ScheduleTaskRow(
                    task = task,
                    strings = strings,
                    toggleable = canToggle(task),
                    busy = state.busy,
                    onClick = { onOpenDetail(task) },
                    onToggle = { enabled -> onRequestToggle(task, enabled) },
                )
            }
        }
    }
}

@Composable
private fun ScheduleTaskRow(
    task: ScheduleTask,
    strings: L10n,
    toggleable: Boolean,
    busy: Boolean,
    onClick: () -> Unit,
    onToggle: (Boolean) -> Unit,
) {
    val colors = DshThemeTokens.colors
    val rule = formatScheduleRule(task, strings)
    val summary = when {
        task.active && !task.scheduledAt.isNullOrBlank() ->
            strings.featuresScheduleSummaryNext(rule, task.scheduledAt)
        task.isEnded && !task.lastDeliveredAt.isNullOrBlank() ->
            strings.featuresScheduleSummaryEnded(task.lastDeliveredAt)
        task.isPaused -> "$rule · ${strings.commonPaused}"
        !task.active -> "$rule · ${strings.featuresEnded}"
        else -> rule
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = DshSpace.md, vertical = DshSpace.sm)
            .testTag(ScheduleSettingsTags.row(task.id)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(DshSpace.sm),
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = task.title.ifBlank { strings.featuresScheduleUntitled },
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = if (task.active) MaterialTheme.colorScheme.onSurface else colors.textTertiary,
            )
            Text(
                text = summary,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (toggleable) {
            DshSwitch(
                checked = task.active,
                onCheckedChange = onToggle,
                enabled = !busy && !task.executionActive,
                modifier = Modifier.testTag(ScheduleSettingsTags.toggle(task.id)),
            )
        } else {
            Icon(
                imageVector = DshIcons.ChevronRight,
                contentDescription = null,
                tint = colors.textTertiary,
            )
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.scheduleDetailItems(
    state: ScheduleSettingsState,
    strings: L10n,
    canToggle: (ScheduleTask) -> Boolean,
    onOpenEdit: (ScheduleTask) -> Unit,
    onRequestToggle: (ScheduleTask, Boolean) -> Unit,
    onRequestRunNow: (ScheduleTask) -> Unit,
    onRequestDelete: (ScheduleTask) -> Unit,
    onRetryHistory: () -> Unit,
    onLoadMoreHistory: () -> Unit,
) {
    val task = state.selectedTask ?: return
    val statusText = when {
        task.active -> strings.featuresScheduleActive
        task.isPaused -> strings.commonPaused
        else -> strings.featuresEnded
    }

    item(key = "detail-rule") {
        DshSettingsSection(title = strings.featuresScheduleRule) {
            ScheduleInfoRow(strings.commonStatus, statusText)
            DshSettingsDivider()
            ScheduleInfoRow(strings.featuresScheduleRun, formatScheduleRule(task, strings))
            if (task.active && !task.scheduledAt.isNullOrBlank()) {
                DshSettingsDivider()
                ScheduleInfoRow(strings.featuresScheduleNextRun, task.scheduledAt)
            }
            if (!task.lastDeliveredAt.isNullOrBlank()) {
                DshSettingsDivider()
                ScheduleInfoRow(strings.featuresScheduleLastRun, task.lastDeliveredAt)
            }
            if (!task.timeZone.isNullOrBlank()) {
                DshSettingsDivider()
                ScheduleInfoRow(strings.featuresTimeZone, task.timeZone)
            }
            DshSettingsDivider()
            ScheduleInfoRow(
                label = strings.featuresScheduleLinkedChat,
                value = when (task.target?.get("kind")) {
                    kotlinx.serialization.json.JsonPrimitive("new") -> strings.scheduleEachNew
                    kotlinx.serialization.json.JsonPrimitive("new_once") -> strings.commonNewChat
                    else -> task.sessionId ?: strings.featuresScheduleChatDeleted
                },
            )
        }
    }

    item(key = "detail-prompt") {
        DshSettingsSection(title = strings.featuresScheduleInstruction) {
            SelectionContainer {
                Text(
                    text = task.prompt.ifBlank { "—" },
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(DshSpace.md),
                )
            }
        }
    }

    item(key = "detail-actions") {
        DshSettingsSection {
            if (canToggle(task)) {
                DshSettingsSwitchRow(
                    title = strings.commonStatus,
                    checked = task.active,
                    onCheckedChange = { enabled -> onRequestToggle(task, enabled) },
                    enabled = !state.busy && !task.executionActive,
                    modifier = Modifier.testTag(ScheduleSettingsTags.toggle(task.id)),
                )
                DshSettingsDivider()
            }
            if (task.active) {
                TextButton(
                    onClick = { onOpenEdit(task) },
                    enabled = !state.busy,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = DshSpace.xs)
                        .testTag(ScheduleSettingsTags.EditButton),
                ) {
                    Text(strings.featuresScheduleEdit)
                }
                DshSettingsDivider()
            }
            val floor = task.deliveryFloorEndsAt
            val held by produceState(floor?.isAfter(Instant.now()) == true, floor) {
                value = floor?.isAfter(Instant.now()) == true
                if (floor != null && value) {
                    delay(java.time.Duration.between(Instant.now(), floor).toMillis().coerceAtLeast(0L) + 1L)
                    value = false
                }
            }
            TextButton(
                onClick = { onRequestRunNow(task) },
                enabled = !state.busy && !task.executionActive && !held,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = DshSpace.xs)
                    .testTag(ScheduleSettingsTags.RunNowButton),
            ) {
                Text(when {
                    task.executionActive -> strings.commonRunning
                    held -> "${strings.featuresScheduleRunNow} · ${floor?.atZone(java.time.ZoneId.systemDefault())?.toLocalDateTime()}"
                    else -> strings.featuresScheduleRunNow
                })
            }
        }
    }

    item(key = "detail-history") {
        val h = state.history
        val footer = if (h != null && h.pruned && h.retentionDays != null) {
            val rec = h.retentionRecords
            if (rec == null) {
                strings.featuresScheduleRetentionUnknown(h.retentionDays.toLong())
            } else {
                strings.featuresScheduleRetention(h.retentionDays.toLong(), rec.toLong())
            }
        } else {
            null
        }
        DshSettingsSection(title = strings.featuresScheduleHistory, footer = footer) {
            when {
                state.historyLoading -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(DshSpace.md),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                    }
                }
                state.historyError != null && h == null -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(DshSpace.md),
                        verticalArrangement = Arrangement.spacedBy(DshSpace.xs),
                    ) {
                        Text(
                            text = strings.featuresScheduleHistoryReadFailed,
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Text(
                            text = state.historyError,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall,
                        )
                        TextButton(
                            onClick = onRetryHistory,
                            modifier = Modifier.testTag(ScheduleSettingsTags.HistoryRetry),
                        ) {
                            Text(strings.commonRetry)
                        }
                    }
                }
                h == null || h.runs.isEmpty() -> {
                    Text(
                        text = if (h?.missing == null) {
                            strings.featuresScheduleNeverRun
                        } else {
                            strings.featuresScheduleHistoryUnavailable
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(DshSpace.md),
                    )
                }
                else -> {
                    h.runs.forEachIndexed { idx, run ->
                        if (idx > 0) DshSettingsDivider()
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = DshSpace.md, vertical = DshSpace.sm),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = run.deliveredAt ?: run.scheduledAt ?: "—",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                            )
                            val detail = run.prompt?.substringBefore('\n')
                            if (!detail.isNullOrBlank()) {
                                Text(
                                    text = detail,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                    if (h.nextBefore != null) {
                        DshSettingsDivider()
                        TextButton(
                            onClick = onLoadMoreHistory,
                            enabled = !state.historyLoadingMore,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag(ScheduleSettingsTags.HistoryMore),
                        ) {
                            Text(if (state.historyLoadingMore) strings.stateLoading else strings.featuresScheduleHistory)
                        }
                    }
                }
            }
        }
    }

    item(key = "detail-delete") {
        DshSettingsSection {
            TextButton(
                onClick = { onRequestDelete(task) },
                enabled = !state.busy && !task.executionActive,
                colors = ButtonDefaults.textButtonColors(contentColor = DshThemeTokens.colors.danger),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = DshSpace.xs)
                    .testTag(ScheduleSettingsTags.DeleteButton),
            ) {
                Text(strings.featuresScheduleDelete)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
private fun androidx.compose.foundation.lazy.LazyListScope.scheduleEditorItems(
    state: ScheduleSettingsState,
    strings: L10n,
    onUpdateEditor: ((ScheduleEditorState) -> ScheduleEditorState) -> Unit,
    onSubmitEditor: () -> Unit,
) {
    val editor = state.editor ?: return
    val draft = editor.draft

    item(key = "editor-basics") {
        DshSettingsSection(title = strings.featuresScheduleInstruction) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(DshSpace.md),
                verticalArrangement = Arrangement.spacedBy(DshSpace.sm),
            ) {
                OutlinedTextField(
                    value = editor.title,
                    onValueChange = { next ->
                        onUpdateEditor { it.copy(title = next, titleError = null) }
                    },
                    label = { Text(strings.commonName) },
                    placeholder = { Text(strings.featuresScheduleNameHint) },
                    isError = editor.titleError != null,
                    supportingText = editor.titleError?.let { err -> { Text(err) } },
                    singleLine = true,
                    enabled = !state.busy,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag(ScheduleSettingsTags.EditorTitle),
                )
                OutlinedTextField(
                    value = editor.prompt,
                    onValueChange = { next ->
                        onUpdateEditor { it.copy(prompt = next, promptError = null) }
                    },
                    label = { Text(strings.featuresScheduleInstruction) },
                    placeholder = { Text(strings.featuresScheduleInstructionHint) },
                    isError = editor.promptError != null,
                    supportingText = editor.promptError?.let { err -> { Text(err) } },
                    minLines = 3,
                    enabled = !state.busy,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag(ScheduleSettingsTags.EditorPrompt),
                )
                if (!editor.isEdit && editor.supportsNewChats) {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(DshSpace.sm)) {
                        ScheduleTarget.entries.forEach { target ->
                            FilterChip(
                                selected = target == editor.target,
                                onClick = { onUpdateEditor { it.copy(target = target, sessionError = null) } },
                                enabled = !state.busy,
                                label = { Text(target.label(strings)) },
                            )
                        }
                    }
                }
                if (!editor.isEdit && editor.target == ScheduleTarget.Session) {
                    OutlinedTextField(
                        value = editor.sessionId,
                        onValueChange = { next ->
                            onUpdateEditor { it.copy(sessionId = next, sessionError = null) }
                        },
                        label = { Text(strings.featuresScheduleRunLocation) },
                        placeholder = { Text(strings.featuresChat) },
                        isError = editor.sessionError != null,
                        supportingText = editor.sessionError?.let { err -> { Text(err) } },
                        singleLine = true,
                        enabled = !state.busy,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag(ScheduleSettingsTags.EditorSession),
                    )
                }
            }
        }
    }

    item(key = "editor-timing") {
        DshSettingsSection(title = strings.featuresScheduleRunTime) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(DshSpace.md),
                verticalArrangement = Arrangement.spacedBy(DshSpace.sm),
            ) {
                if (editor.customRule) {
                    Text(
                        text = "${strings.featuresRepeat}: ${strings.featuresRepeatCustom}",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                } else {
                    Text(strings.featuresRepeat, style = MaterialTheme.typography.labelLarge)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(DshSpace.xs),
                        verticalArrangement = Arrangement.spacedBy(DshSpace.xs),
                    ) {
                        ScheduleRepeatKind.entries.forEach { kind ->
                            FilterChip(
                                selected = draft.kind == kind,
                                onClick = {
                                    onUpdateEditor {
                                        val nextDraft = it.draft.withKind(kind)
                                        it.copy(
                                            draft = nextDraft,
                                            timeText = nextDraft.clockLabel,
                                            intervalText = nextDraft.interval.toString(),
                                            timingError = null,
                                        )
                                    }
                                },
                                label = { Text(kind.label(strings)) },
                                enabled = !state.busy,
                                modifier = Modifier.testTag(ScheduleSettingsTags.repeatChip(kind)),
                            )
                        }
                    }

                    when (draft.kind) {
                        ScheduleRepeatKind.Weekly -> {
                            val labels = listOf(
                                strings.featuresWeekdayMon,
                                strings.featuresWeekdayTue,
                                strings.featuresWeekdayWed,
                                strings.featuresWeekdayThu,
                                strings.featuresWeekdayFri,
                                strings.featuresWeekdaySat,
                                strings.featuresWeekdaySun,
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(DshSpace.xs),
                                verticalArrangement = Arrangement.spacedBy(DshSpace.xs),
                            ) {
                                (1..7).forEach { day ->
                                    val selected = day in draft.weekdays
                                    FilterChip(
                                        selected = selected,
                                        onClick = {
                                            onUpdateEditor { cur ->
                                                val nextDays = if (selected) cur.draft.weekdays - day else cur.draft.weekdays + day
                                                cur.copy(draft = cur.draft.copy(weekdays = nextDays), timingError = null)
                                            }
                                        },
                                        label = { Text(labels[day - 1]) },
                                        enabled = !state.busy,
                                    )
                                }
                            }
                        }
                        ScheduleRepeatKind.Monthly -> {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(DshSpace.xs),
                                verticalArrangement = Arrangement.spacedBy(DshSpace.xs),
                            ) {
                                (1..31).forEach { day ->
                                    val selected = day in draft.monthDays
                                    FilterChip(
                                        selected = selected,
                                        onClick = {
                                            onUpdateEditor { cur ->
                                                val nextDays = if (selected) cur.draft.monthDays - day else cur.draft.monthDays + day
                                                cur.copy(draft = cur.draft.copy(monthDays = nextDays), timingError = null)
                                            }
                                        },
                                        label = { Text(strings.featuresMonthDayChoice(day.toLong())) },
                                        enabled = !state.busy,
                                    )
                                }
                            }
                        }
                        ScheduleRepeatKind.Once -> {
                            OutlinedTextField(
                                value = draft.date,
                                onValueChange = { next ->
                                    onUpdateEditor { it.copy(draft = it.draft.copy(date = next), timingError = null) }
                                },
                                label = { Text(strings.featuresDate) },
                                placeholder = { Text("YYYY-MM-DD") },
                                singleLine = true,
                                enabled = !state.busy,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag(ScheduleSettingsTags.EditorDate),
                            )
                        }
                        ScheduleRepeatKind.Interval -> {
                            OutlinedTextField(
                                value = editor.intervalText,
                                onValueChange = { next ->
                                    val parsed = next.trim().toIntOrNull()
                                    onUpdateEditor {
                                        it.copy(
                                            intervalText = next,
                                            draft = if (parsed != null) it.draft.copy(interval = parsed) else it.draft,
                                            timingError = null,
                                        )
                                    }
                                },
                                label = { Text(strings.featuresEvery) },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                singleLine = true,
                                enabled = !state.busy,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag(ScheduleSettingsTags.EditorInterval),
                            )
                            Text(strings.featuresRepeatInterval, style = MaterialTheme.typography.labelLarge)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(DshSpace.xs)) {
                                ScheduleIntervalUnit.entries.forEach { unit ->
                                    FilterChip(
                                        selected = draft.unit == unit,
                                        onClick = {
                                            onUpdateEditor { it.copy(draft = it.draft.copy(unit = unit), timingError = null) }
                                        },
                                        label = { Text(unit.label(strings)) },
                                        enabled = !state.busy,
                                    )
                                }
                            }
                        }
                        ScheduleRepeatKind.Cron -> {
                            OutlinedTextField(
                                value = draft.expression,
                                onValueChange = { next ->
                                    onUpdateEditor { it.copy(draft = it.draft.copy(expression = next), timingError = null) }
                                },
                                label = { Text(strings.featuresCronExpression) },
                                supportingText = { Text(strings.featuresCronFieldGuide) },
                                textStyle = DshThemeTokens.style.codeTextStyle(MaterialTheme.typography.bodyMedium),
                                singleLine = true,
                                enabled = !state.busy,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag(ScheduleSettingsTags.EditorCron),
                            )
                        }
                        ScheduleRepeatKind.Daily, ScheduleRepeatKind.Weekdays -> Unit
                    }

                    if (draft.kind != ScheduleRepeatKind.Interval) {
                        if (draft.kind != ScheduleRepeatKind.Cron) {
                            OutlinedTextField(
                                value = editor.timeText,
                                onValueChange = { next ->
                                    val match = Regex("""^(\d{1,2}):(\d{2})(?::(\d{2}))?$""").matchEntire(next.trim())
                                    onUpdateEditor { cur ->
                                        val nextDraft = if (match != null) {
                                            val h = match.groupValues[1].toIntOrNull()?.coerceIn(0, 23) ?: cur.draft.hour
                                            val m = match.groupValues[2].toIntOrNull()?.coerceIn(0, 59) ?: cur.draft.minute
                                            val s = match.groupValues[3].toIntOrNull()?.coerceIn(0, 59) ?: 0
                                            cur.draft.copy(hour = h, minute = m, second = s)
                                        } else {
                                            cur.draft
                                        }
                                        cur.copy(timeText = next, draft = nextDraft, timingError = null)
                                    }
                                },
                                label = { Text(strings.featuresTime) },
                                placeholder = { Text("09:00") },
                                singleLine = true,
                                enabled = !state.busy,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag(ScheduleSettingsTags.EditorTime),
                            )
                        }
                        OutlinedTextField(
                            value = draft.timeZone,
                            onValueChange = { next ->
                                onUpdateEditor { it.copy(draft = it.draft.copy(timeZone = next.trim()), timingError = null) }
                            },
                            label = { Text(strings.featuresTimeZone) },
                            singleLine = true,
                            enabled = !state.busy,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag(ScheduleSettingsTags.EditorZone),
                        )
                    }

                    Text(
                        text = draft.describe(strings),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (editor.timingError != null) {
                        Text(
                            text = editor.timingError,
                            style = MaterialTheme.typography.bodySmall,
                            color = DshThemeTokens.colors.danger,
                        )
                    }
                }
            }
        }
    }

    if (editor.saveError != null) {
        item(key = "editor-save-error") {
            Text(
                text = editor.saveError,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(horizontal = DshSpace.xs),
            )
        }
    }

    item(key = "editor-submit") {
        Button(
            onClick = onSubmitEditor,
            enabled = !state.busy,
            modifier = Modifier
                .fillMaxWidth()
                .testTag(ScheduleSettingsTags.EditorSave),
        ) {
            Text(if (editor.isEdit) strings.commonSave else strings.featuresScheduleNewTask)
        }
        Spacer(modifier = Modifier.height(DshSpace.sm))
    }
}

@Composable
private fun ScheduleInfoRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = DshSpace.md, vertical = DshSpace.sm),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(start = DshSpace.md),
        )
    }
}

@Composable
private fun ScheduleConfirmDialog(
    action: ScheduleConfirmAction,
    strings: L10n,
    onAccept: () -> Unit,
    onCancel: () -> Unit,
) {
    val isDelete = action is ScheduleConfirmAction.Delete
    val title = when (action) {
        is ScheduleConfirmAction.Delete -> strings.featuresScheduleDeleteTitle
        is ScheduleConfirmAction.RunNow -> strings.featuresScheduleRunNow
        is ScheduleConfirmAction.Toggle -> if (action.enable) strings.featuresScheduleActive else strings.commonPaused
        is ScheduleConfirmAction.Create -> strings.featuresScheduleCreateTitle
    }
    val body = when (action) {
        is ScheduleConfirmAction.Delete -> strings.featuresScheduleDeleteHint
        is ScheduleConfirmAction.RunNow ->
            "${action.task.title.ifBlank { strings.featuresScheduleUntitled }}\n\n${action.task.prompt}"
        is ScheduleConfirmAction.Toggle ->
            "${action.task.title.ifBlank { strings.featuresScheduleUntitled }} → ${if (action.enable) strings.featuresScheduleActive else strings.commonPaused}"
        is ScheduleConfirmAction.Create -> if (action.target == ScheduleTarget.Session) {
            "${strings.featuresScheduleRunLocation} · ${action.sessionId}\n\n${action.requestText}"
        } else {
            "${action.title}\n${action.target.label(strings)} · ${action.rule}\n\n${action.prompt}"
        }
    }
    val confirmLabel = when (action) {
        is ScheduleConfirmAction.Delete -> strings.commonDelete
        is ScheduleConfirmAction.RunNow -> strings.featuresScheduleRunNow
        is ScheduleConfirmAction.Toggle, is ScheduleConfirmAction.Create -> strings.commonConfirm
    }

    AlertDialog(
        onDismissRequest = onCancel,
        modifier = Modifier.testTag(ScheduleSettingsTags.ConfirmDialog),
        icon = if (isDelete) {
            { Icon(DshIcons.Warning, contentDescription = null, tint = DshThemeTokens.colors.danger) }
        } else {
            null
        },
        title = { Text(title) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text(body, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            Button(
                onClick = onAccept,
                colors = if (isDelete) {
                    ButtonDefaults.buttonColors(
                        containerColor = DshThemeTokens.colors.danger,
                        contentColor = DshThemeTokens.colors.onDanger,
                    )
                } else {
                    ButtonDefaults.buttonColors()
                },
                modifier = Modifier.testTag(ScheduleSettingsTags.ConfirmAccept),
            ) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onCancel,
                modifier = Modifier.testTag(ScheduleSettingsTags.ConfirmCancel),
            ) {
                Text(strings.commonCancel)
            }
        },
    )
}

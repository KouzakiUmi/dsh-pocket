package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedButton
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresSkillUseNew
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.phoneSkillReplayReview
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.DshIcons
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsDivider
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsScaffold
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsSection
import io.github.kouzakiumi.dsh_pocket.core.design.DshSpace
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonBack
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonCancel
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonClear
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonConfirm
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonDelete
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonEnable
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonPaused
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonRetry
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonSaved
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonStatus
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonUntitledChat
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresModuleLocalSkills
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresSkillManual
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresSkillUsage
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresSkillUseHere
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresSkills
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresSkillsCallHint
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresSkillsEmpty
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresSkillsEmptyHint
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresSkillsReadFailed
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresSkillsSourceHint
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.phoneSkillAccept
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.phoneSkillAcceptUpdate
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.phoneSkillDelete
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.phoneSkillDeleteBody
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.phoneSkillDeleteTitle
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.phoneSkillDiscard
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.phoneSkillDiscarded
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.phoneSkillErrorUnavailable
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.phoneSkillFieldWhen
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.phoneSkillRestore
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.phoneSkillRestored
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.phoneSkillSaved
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.phoneSkillSectionEntry
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.phoneSkillSectionHandoff
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.phoneSkillSectionPitfalls
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.phoneSkillSectionSteps
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.phoneSkillSectionSuccess
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.phoneSkillStateActive
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.phoneSkillStateSuspended
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.phoneSkillStateSuspendedMisses
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.phoneSkillStateTrial
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.phoneSkillsDraftsEmpty
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.phoneSkillsEmpty
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.phoneSkillsLearn
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.phoneSkillsLearnHint
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.phoneSkillsLearnOffHint
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.phoneSkillsTabDrafts
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.phoneSkillsTabDraftsNone
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.phoneSkillsTabMine
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.phoneSkillsTitle
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.shellSearchChats
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.stateLoading
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier

/** Stable Compose test tags for [SkillSettings]. */
object SkillSettingsTags {
    const val Root = "skill-settings"
    const val TabHost = "skill-settings-tab-host"
    const val TabLocal = "skill-settings-tab-local"
    const val Search = "skill-settings-search"
    const val SearchClear = "skill-settings-search-clear"
    const val Loading = "skill-settings-loading"
    const val Error = "skill-settings-error"
    const val Retry = "skill-settings-retry"
    const val Empty = "skill-settings-empty"
    const val ActionError = "skill-settings-action-error"
    const val Notice = "skill-settings-notice"
    const val LocalLearnSwitch = "skill-settings-local-learn"
    const val LocalUnavailable = "skill-settings-local-unavailable"
    const val UseInChat = "skill-settings-use-in-chat"
    const val LocalRestore = "skill-settings-local-restore"
    const val LocalDelete = "skill-settings-local-delete"
    const val ConfirmDialog = "skill-settings-confirm-dialog"
    const val ConfirmAccept = "skill-settings-confirm-accept"
    const val ConfirmCancel = "skill-settings-confirm-cancel"

    fun sessionChip(sessionId: String): String = "skill-settings-session:$sessionId"
    fun hostRow(name: String): String = "skill-settings-host-row:$name"
    fun localRow(name: String): String = "skill-settings-local-row:$name"
    fun localToggle(name: String): String = "skill-settings-local-toggle:$name"
    fun draftAccept(id: String): String = "skill-settings-draft-accept:$id"
    fun draftDiscard(id: String): String = "skill-settings-draft-discard:$id"
}

/**
 * Pure Compose skills management screen built on [DshSettingsScaffold].
 *
 * - **Host skills** use the real read-only `skills/list` RPC via [DshCarrier] (no guessed
 *   remote toggle/edit/delete endpoints). Switching host or session cancels in-flight loads
 *   and drops stale results.
 * - **Local (phone) skills** use an injected [LocalSkillGateway] aligned with
 *   `PhoneSkillService`. When unattached, [UnavailableLocalSkillGateway] honestly surfaces
 *   an unavailable state instead of fabricating or touching real skills.
 * - Every mutating local action (learn switch, enable/disable, restore, delete, draft
 *   accept/discard) requires explicit confirmation.
 */
@Composable
fun SkillSettings(
    carrier: DshCarrier,
    strings: L10n,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    initialSessionId: String? = null,
    onUseHostSkill: ((sessionId: String, skillName: String) -> Unit)? = null,
    onNewWithSkill: ((String) -> Unit)? = null,
    onReviewRoute: ((String, String) -> Unit)? = null,
    localGateway: LocalSkillGateway = UnavailableLocalSkillGateway,
) {
    val scope = rememberCoroutineScope()
    val controller = remember(carrier, localGateway, scope, initialSessionId) {
        SkillSettingsController(
            hostGateway = CarrierHostSkillsGateway(carrier),
            localGateway = localGateway,
            scope = scope,
            initialSessionId = initialSessionId,
        )
    }
    val state by controller.state.collectAsState()

    LaunchedEffect(controller) {
        controller.start()
    }
    DisposableEffect(controller) {
        onDispose { controller.cancel() }
    }

    SkillSettingsContent(
        state = state,
        strings = strings,
        onBack = {
            if (controller.navigateBack()) onBack()
        },
        onSelectTab = controller::selectTab,
        onSelectSession = controller::selectSession,
        onRetryHost = controller::retryHost,
        onHostQueryChange = controller::setHostQuery,
        onOpenHostDetail = controller::openHostDetail,
        onNewWithSkill = onNewWithSkill, onReviewRoute = onReviewRoute,
        onUseHostSkill = onUseHostSkill,
        onRetryLocal = controller::loadLocalSkills,
        onLocalQueryChange = controller::setLocalQuery,
        onOpenLocalDetail = controller::openLocalDetail,
        onRetryLocalDetail = controller::retryLocalDetail,
        onRequestSetLearn = controller::requestSetLearn,
        onRequestToggleLocal = controller::requestToggleLocalSkill,
        onRequestRestoreLocal = controller::requestRestoreLocalSkill,
        onRequestDeleteLocal = controller::requestDeleteLocalSkill,
        onRequestAcceptDraft = controller::requestAcceptDraft,
        onRequestDiscardDraft = controller::requestDiscardDraft,
        onConfirmAccept = controller::confirmPending,
        onConfirmCancel = controller::dismissConfirm,
        modifier = modifier,
    )
}

@Composable
internal fun SkillSettingsContent(
    state: SkillSettingsState,
    strings: L10n,
    onBack: () -> Unit,
    onSelectTab: (SkillSettingsTab) -> Unit,
    onSelectSession: (String) -> Unit,
    onRetryHost: () -> Unit,
    onHostQueryChange: (String) -> Unit,
    onOpenHostDetail: (HostSkillInfo) -> Unit,
    onUseHostSkill: ((sessionId: String, skillName: String) -> Unit)?,
    onRetryLocal: () -> Unit,
    onLocalQueryChange: (String) -> Unit,
    onOpenLocalDetail: (LocalSkillSummary) -> Unit,
    onRetryLocalDetail: () -> Unit,
    onRequestSetLearn: (Boolean) -> Unit,
    onRequestToggleLocal: (LocalSkillSummary, Boolean) -> Unit,
    onRequestRestoreLocal: (LocalSkillSummary, Long?) -> Unit,
    onRequestDeleteLocal: (LocalSkillSummary) -> Unit,
    onRequestAcceptDraft: (LocalSkillDraft) -> Unit,
    onRequestDiscardDraft: (LocalSkillDraft) -> Unit,
    onConfirmAccept: () -> Unit,
    onConfirmCancel: () -> Unit,
    onNewWithSkill: ((String) -> Unit)? = null,
    onReviewRoute: ((String, String) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val pageTitle = when (state.mode) {
        SkillPageMode.List -> if (state.tab == SkillSettingsTab.Host) strings.featuresSkills else strings.phoneSkillsTitle
        SkillPageMode.HostDetail -> state.selectedHostSkill?.let { "/${it.name}" } ?: strings.featuresSkills
        SkillPageMode.LocalDetail -> state.selectedLocalSkill?.display ?: strings.phoneSkillsTitle
    }

    DshSettingsScaffold(
        title = pageTitle,
        modifier = modifier.testTag(SkillSettingsTags.Root),
        onNavigateBack = onBack,
        backContentDescription = strings.commonBack,
    ) {
        val noticeText = when (state.notice) {
            "saved" -> strings.phoneSkillSaved
            "restored" -> strings.phoneSkillRestored
            "deleted" -> strings.commonSaved
            "accepted" -> strings.phoneSkillSaved
            "discarded" -> strings.phoneSkillDiscarded
            else -> null
        }
        if (noticeText != null) {
            item(key = "notice") {
                Surface(
                    color = DshThemeTokens.colors.successContainer,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = DshSpace.md)
                        .testTag(SkillSettingsTags.Notice),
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
                        .padding(horizontal = DshSpace.md)
                        .testTag(SkillSettingsTags.ActionError),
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
            SkillPageMode.List -> {
                item(key = "tabs") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = DshSpace.md),
                        horizontalArrangement = Arrangement.spacedBy(DshSpace.sm),
                    ) {
                        FilterChip(
                            selected = state.tab == SkillSettingsTab.Host,
                            onClick = { onSelectTab(SkillSettingsTab.Host) },
                            label = { Text(strings.featuresSkills) },
                            modifier = Modifier.testTag(SkillSettingsTags.TabHost),
                        )
                        FilterChip(
                            selected = state.tab == SkillSettingsTab.Local,
                            onClick = { onSelectTab(SkillSettingsTab.Local) },
                            label = { Text(strings.featuresModuleLocalSkills) },
                            modifier = Modifier.testTag(SkillSettingsTags.TabLocal),
                        )
                    }
                }
                if (state.tab == SkillSettingsTab.Host) {
                    hostSkillListItems(
                        state = state,
                        strings = strings,
                        onSelectSession = onSelectSession,
                        onRetry = onRetryHost,
                        onQueryChange = onHostQueryChange,
                        onOpenDetail = onOpenHostDetail,
                    )
                } else {
                    localSkillListItems(
                        state = state,
                        strings = strings,
                        onRetry = onRetryLocal,
                        onQueryChange = onLocalQueryChange,
                        onOpenDetail = onOpenLocalDetail,
                        onRequestSetLearn = onRequestSetLearn,
                        onRequestToggle = onRequestToggleLocal,
                        onRequestAcceptDraft = onRequestAcceptDraft,
                        onRequestDiscardDraft = onRequestDiscardDraft,
                    )
                }
            }
            SkillPageMode.HostDetail -> hostSkillDetailItems(
                state = state,
                strings = strings,
                onNewWithSkill = onNewWithSkill, onReviewRoute = onReviewRoute,
                onUseHostSkill = onUseHostSkill,
            )
            SkillPageMode.LocalDetail -> localSkillDetailItems(
                state = state,
                strings = strings,
                onRetryDetail = onRetryLocalDetail,
                onRequestToggle = onRequestToggleLocal,
                onRequestRestore = onRequestRestoreLocal,
                onRequestDelete = onRequestDeleteLocal,
            )
        }
    }

    val confirm = state.pendingConfirm
    if (confirm != null) {
        SkillConfirmDialog(
            action = confirm,
            strings = strings,
            onAccept = onConfirmAccept,
            onCancel = onConfirmCancel,
        )
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.hostSkillListItems(
    state: SkillSettingsState,
    strings: L10n,
    onSelectSession: (String) -> Unit,
    onRetry: () -> Unit,
    onQueryChange: (String) -> Unit,
    onOpenDetail: (HostSkillInfo) -> Unit,
) {
    if (state.sessions.isNotEmpty()) {
        item(key = "host-sessions") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = DshSpace.md),
                horizontalArrangement = Arrangement.spacedBy(DshSpace.xs),
            ) {
                state.sessions.forEach { session ->
                    val label = session.title?.takeIf { it.isNotBlank() } ?: strings.commonUntitledChat
                    FilterChip(
                        selected = session.sessionId == state.selectedSessionId,
                        onClick = { onSelectSession(session.sessionId) },
                        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        modifier = Modifier.testTag(SkillSettingsTags.sessionChip(session.sessionId)),
                    )
                }
            }
        }
    }

    if ((state.sessionsLoading || state.hostLoading) && state.hostSkills.isEmpty()) {
        item(key = "host-loading") {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = DshSpace.xl)
                    .testTag(SkillSettingsTags.Loading),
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

    val error = state.sessionsError ?: state.hostError
    if (error != null && state.hostSkills.isEmpty()) {
        item(key = "host-error") {
            DshSettingsSection(
                modifier = Modifier
                    .padding(horizontal = DshSpace.md)
                    .testTag(SkillSettingsTags.Error),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(DshSpace.md),
                    verticalArrangement = Arrangement.spacedBy(DshSpace.xs),
                ) {
                    Text(
                        text = strings.featuresSkillsReadFailed,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    Text(
                        text = error,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TextButton(
                        onClick = onRetry,
                        modifier = Modifier.testTag(SkillSettingsTags.Retry),
                    ) {
                        Text(strings.commonRetry)
                    }
                }
            }
        }
        return
    }

    if (state.hostSkills.isEmpty()) {
        item(key = "host-empty") {
            DshSettingsSection(
                modifier = Modifier
                    .padding(horizontal = DshSpace.md)
                    .testTag(SkillSettingsTags.Empty),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(DshSpace.lg),
                    verticalArrangement = Arrangement.spacedBy(DshSpace.xs),
                ) {
                    Text(strings.featuresSkillsEmpty, style = MaterialTheme.typography.titleSmall)
                    Text(
                        text = strings.featuresSkillsEmptyHint,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        return
    }

    item(key = "host-search") {
        OutlinedTextField(
            value = state.hostQuery,
            onValueChange = onQueryChange,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = DshSpace.md)
                .testTag(SkillSettingsTags.Search),
            placeholder = { Text(strings.shellSearchChats) },
            singleLine = true,
            trailingIcon = {
                if (state.hostQuery.isNotEmpty()) {
                    IconButton(
                        onClick = { onQueryChange("") },
                        modifier = Modifier.testTag(SkillSettingsTags.SearchClear),
                    ) {
                        Icon(DshIcons.Close, contentDescription = strings.commonClear)
                    }
                }
            },
        )
    }

    val shown = state.filteredHostSkills
    item(key = "host-list") {
        DshSettingsSection(
            footer = strings.featuresSkillsSourceHint,
            modifier = Modifier.padding(horizontal = DshSpace.md),
        ) {
            if (shown.isEmpty()) {
                Text(
                    text = strings.featuresSkillsEmpty,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(DshSpace.md),
                )
            } else {
                shown.forEachIndexed { index, skill ->
                    if (index > 0) DshSettingsDivider()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onOpenDetail(skill) }
                            .padding(horizontal = DshSpace.md, vertical = DshSpace.sm)
                            .testTag(SkillSettingsTags.hostRow(skill.name)),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(DshSpace.sm),
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(DshSpace.xs),
                            ) {
                                Text(
                                    text = "/${skill.name}",
                                    style = MaterialTheme.typography.bodyMedium.copy(
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Medium,
                                    ),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (!skill.modelInvocable) {
                                    Surface(
                                        color = DshThemeTokens.colors.warningContainer,
                                        shape = MaterialTheme.shapes.small,
                                    ) {
                                        Text(
                                            text = strings.featuresSkillManual,
                                            color = DshThemeTokens.colors.onWarningContainer,
                                            style = MaterialTheme.typography.labelSmall,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                        )
                                    }
                                }
                            }
                            if (skill.description.isNotBlank()) {
                                Text(
                                    text = skill.description,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        Icon(
                            imageVector = DshIcons.ChevronRight,
                            contentDescription = null,
                            tint = DshThemeTokens.colors.textTertiary,
                        )
                    }
                }
            }
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.hostSkillDetailItems(
    state: SkillSettingsState,
    strings: L10n,
    onUseHostSkill: ((sessionId: String, skillName: String) -> Unit)?,
    onNewWithSkill: ((String) -> Unit)? = null,
    onReviewRoute: ((String, String) -> Unit)? = null,
) {
    val skill = state.selectedHostSkill ?: return
    item(key = "host-detail") {
        DshSettingsSection(
            title = strings.featuresSkillsCallHint,
            footer = strings.featuresSkillsSourceHint,
            modifier = Modifier.padding(horizontal = DshSpace.md),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(DshSpace.md),
                verticalArrangement = Arrangement.spacedBy(DshSpace.sm),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(DshSpace.xs),
                ) {
                    Text(
                        text = "/${skill.name}",
                        style = MaterialTheme.typography.titleMedium.copy(fontFamily = FontFamily.Monospace),
                    )
                    if (!skill.modelInvocable) {
                        Text(
                            text = strings.featuresSkillManual,
                            style = MaterialTheme.typography.labelSmall,
                            color = DshThemeTokens.colors.warning,
                        )
                    }
                }
                if (skill.description.isNotBlank()) {
                    SelectionContainer {
                        Text(skill.description, style = MaterialTheme.typography.bodyMedium)
                    }
                }
                val usage = skill.whenToUse?.trim()
                if (!usage.isNullOrEmpty()) {
                    Text(
                        text = strings.featuresSkillUsage(usage),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (!skill.path.isNullOrBlank()) {
                    SelectionContainer {
                        Text(
                            text = skill.path,
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            color = DshThemeTokens.colors.textTertiary,
                        )
                    }
                }
                val sid = state.selectedSessionId
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (onNewWithSkill != null) OutlinedButton(onClick = { onNewWithSkill(skill.name) },
                        modifier = Modifier.weight(1f).testTag("skill-use-new")) { Text(strings.featuresSkillUseNew) }
                    if (onUseHostSkill != null && !sid.isNullOrBlank()) {
                        Button(onClick = { onUseHostSkill(sid, skill.name) },
                            modifier = Modifier.weight(1f).testTag(SkillSettingsTags.UseInChat)) {
                            Text(strings.featuresSkillUseHere)
                        }
                    }
                }
                if (onReviewRoute != null && !sid.isNullOrBlank() && Regex("phone-task-[a-f0-9]{32}").matches(skill.name)) {
                    TextButton(onClick = { onReviewRoute(sid, skill.name) },
                        modifier = Modifier.fillMaxWidth().testTag("skill-route-review")) { Text(strings.phoneSkillReplayReview) }
                }
            }
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.localSkillListItems(
    state: SkillSettingsState,
    strings: L10n,
    onRetry: () -> Unit,
    onQueryChange: (String) -> Unit,
    onOpenDetail: (LocalSkillSummary) -> Unit,
    onRequestSetLearn: (Boolean) -> Unit,
    onRequestToggle: (LocalSkillSummary, Boolean) -> Unit,
    onRequestAcceptDraft: (LocalSkillDraft) -> Unit,
    onRequestDiscardDraft: (LocalSkillDraft) -> Unit,
) {
    if (!state.localAvailable) {
        item(key = "local-unavailable") {
            DshSettingsSection(
                modifier = Modifier
                    .padding(horizontal = DshSpace.md)
                    .testTag(SkillSettingsTags.LocalUnavailable),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(DshSpace.md),
                    verticalArrangement = Arrangement.spacedBy(DshSpace.xs),
                ) {
                    Text(
                        text = strings.phoneSkillErrorUnavailable,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TextButton(
                        onClick = onRetry,
                        modifier = Modifier.testTag(SkillSettingsTags.Retry),
                    ) {
                        Text(strings.commonRetry)
                    }
                }
            }
        }
        return
    }

    if (state.localLoading && state.localSkills.isEmpty() && state.localDrafts.isEmpty()) {
        item(key = "local-loading") {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = DshSpace.xl)
                    .testTag(SkillSettingsTags.Loading),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
            }
        }
        return
    }

    if (state.localError != null && state.localSkills.isEmpty() && state.localDrafts.isEmpty()) {
        item(key = "local-error") {
            DshSettingsSection(
                modifier = Modifier
                    .padding(horizontal = DshSpace.md)
                    .testTag(SkillSettingsTags.Error),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(DshSpace.md),
                    verticalArrangement = Arrangement.spacedBy(DshSpace.xs),
                ) {
                    Text(
                        text = strings.phoneSkillErrorUnavailable,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    Text(
                        text = state.localError,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TextButton(
                        onClick = onRetry,
                        modifier = Modifier.testTag(SkillSettingsTags.Retry),
                    ) {
                        Text(strings.commonRetry)
                    }
                }
            }
        }
        return
    }

    item(key = "local-learn") {
        DshSettingsSection(modifier = Modifier.padding(horizontal = DshSpace.md)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = DshSpace.md, vertical = DshSpace.sm),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(DshSpace.sm),
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(strings.phoneSkillsLearn, style = MaterialTheme.typography.bodyLarge)
                    Text(
                        text = if (state.localLearn) strings.phoneSkillsLearnHint else strings.phoneSkillsLearnOffHint,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = state.localLearn,
                    onCheckedChange = onRequestSetLearn,
                    enabled = !state.busy,
                    modifier = Modifier.testTag(SkillSettingsTags.LocalLearnSwitch),
                )
            }
        }
    }

    if (state.localDrafts.isNotEmpty()) {
        item(key = "local-drafts") {
            DshSettingsSection(
                title = strings.phoneSkillsTabDrafts(state.localDrafts.size.toLong()),
                modifier = Modifier.padding(horizontal = DshSpace.md),
            ) {
                state.localDrafts.forEachIndexed { idx, draft ->
                    if (idx > 0) DshSettingsDivider()
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(DshSpace.md),
                        verticalArrangement = Arrangement.spacedBy(DshSpace.xs),
                    ) {
                        Text(draft.display, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                        if (draft.description.isNotBlank()) {
                            Text(
                                text = draft.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(DshSpace.sm)) {
                            Button(
                                onClick = { onRequestAcceptDraft(draft) },
                                enabled = !state.busy,
                                modifier = Modifier.testTag(SkillSettingsTags.draftAccept(draft.id)),
                            ) {
                                Text(if (draft.isUpdate) strings.phoneSkillAcceptUpdate else strings.phoneSkillAccept)
                            }
                            TextButton(
                                onClick = { onRequestDiscardDraft(draft) },
                                enabled = !state.busy,
                                modifier = Modifier.testTag(SkillSettingsTags.draftDiscard(draft.id)),
                            ) {
                                Text(strings.phoneSkillDiscard)
                            }
                        }
                    }
                }
            }
        }
    }

    if (state.localSkills.isNotEmpty()) {
        item(key = "local-search") {
            OutlinedTextField(
                value = state.localQuery,
                onValueChange = onQueryChange,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = DshSpace.md)
                    .testTag(SkillSettingsTags.Search),
                placeholder = { Text(strings.shellSearchChats) },
                singleLine = true,
                trailingIcon = {
                    if (state.localQuery.isNotEmpty()) {
                        IconButton(
                            onClick = { onQueryChange("") },
                            modifier = Modifier.testTag(SkillSettingsTags.SearchClear),
                        ) {
                            Icon(DshIcons.Close, contentDescription = strings.commonClear)
                        }
                    }
                },
            )
        }
    }

    item(key = "local-skills") {
        val shown = state.filteredLocalSkills
        DshSettingsSection(
            title = strings.phoneSkillsTabMine,
            modifier = Modifier.padding(horizontal = DshSpace.md),
        ) {
            if (shown.isEmpty()) {
                Text(
                    text = if (state.localDrafts.isEmpty() && state.localSkills.isEmpty()) {
                        strings.phoneSkillsEmpty
                    } else {
                        strings.phoneSkillsDraftsEmpty
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(DshSpace.md),
                )
            } else {
                shown.forEachIndexed { idx, skill ->
                    if (idx > 0) DshSettingsDivider()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onOpenDetail(skill) }
                            .padding(horizontal = DshSpace.md, vertical = DshSpace.sm)
                            .testTag(SkillSettingsTags.localRow(skill.name)),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(DshSpace.sm),
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = skill.display,
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Medium,
                                color = if (skill.enabled) {
                                    MaterialTheme.colorScheme.onSurface
                                } else {
                                    DshThemeTokens.colors.textTertiary
                                },
                            )
                            Text(
                                text = formatLocalSkillStatus(skill, strings),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = skill.enabled,
                            onCheckedChange = { enable -> onRequestToggle(skill, enable) },
                            enabled = !state.busy,
                            modifier = Modifier.testTag(SkillSettingsTags.localToggle(skill.name)),
                        )
                    }
                }
            }
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.localSkillDetailItems(
    state: SkillSettingsState,
    strings: L10n,
    onRetryDetail: () -> Unit,
    onRequestToggle: (LocalSkillSummary, Boolean) -> Unit,
    onRequestRestore: (LocalSkillSummary, Long?) -> Unit,
    onRequestDelete: (LocalSkillSummary) -> Unit,
) {
    val summary = state.selectedLocalSkill ?: return
    val detail = state.selectedLocalDetail

    item(key = "local-detail-header") {
        DshSettingsSection(modifier = Modifier.padding(horizontal = DshSpace.md)) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(DshSpace.md),
                verticalArrangement = Arrangement.spacedBy(DshSpace.xs),
            ) {
                Text(summary.display, style = MaterialTheme.typography.titleMedium)
                if (summary.description.isNotBlank()) {
                    Text(summary.description, style = MaterialTheme.typography.bodyMedium)
                }
                Text(
                    text = formatLocalSkillStatus(summary, strings),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            DshSettingsDivider()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = DshSpace.md, vertical = DshSpace.sm),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(strings.commonStatus, style = MaterialTheme.typography.bodyLarge)
                Switch(
                    checked = summary.enabled,
                    onCheckedChange = { enable -> onRequestToggle(summary, enable) },
                    enabled = !state.busy,
                    modifier = Modifier.testTag(SkillSettingsTags.localToggle(summary.name)),
                )
            }
        }
    }

    if (summary.whenToUse.isNotBlank()) {
        item(key = "local-detail-when") {
            DshSettingsSection(
                title = strings.phoneSkillFieldWhen,
                modifier = Modifier.padding(horizontal = DshSpace.md),
            ) {
                Text(
                    text = summary.whenToUse,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(DshSpace.md),
                )
            }
        }
    }

    if (state.localDetailLoading && detail == null) {
        item(key = "local-detail-loading") {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(DshSpace.md),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
            }
        }
    } else if (state.localDetailError != null && detail == null) {
        item(key = "local-detail-error") {
            DshSettingsSection(modifier = Modifier.padding(horizontal = DshSpace.md)) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(DshSpace.md),
                    verticalArrangement = Arrangement.spacedBy(DshSpace.xs),
                ) {
                    Text(
                        text = strings.phoneSkillErrorUnavailable,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    TextButton(onClick = onRetryDetail) {
                        Text(strings.commonRetry)
                    }
                }
            }
        }
    } else if (detail != null) {
        val sections = listOf(
            strings.phoneSkillSectionEntry to detail.sections.entry,
            strings.phoneSkillSectionSteps to detail.sections.steps,
            strings.phoneSkillSectionPitfalls to detail.sections.pitfalls,
            strings.phoneSkillSectionSuccess to detail.sections.success,
            strings.phoneSkillSectionHandoff to detail.sections.handoff,
        )
        sections.forEach { (title, body) ->
            if (body.isNotBlank()) {
                item(key = "section-$title") {
                    DshSettingsSection(
                        title = title,
                        modifier = Modifier.padding(horizontal = DshSpace.md),
                    ) {
                        SelectionContainer {
                            Text(
                                text = body,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(DshSpace.md),
                            )
                        }
                    }
                }
            }
        }
    }

    item(key = "local-detail-actions") {
        DshSettingsSection(modifier = Modifier.padding(horizontal = DshSpace.md)) {
            if (detail != null && detail.history.isNotEmpty()) {
                TextButton(
                    onClick = { onRequestRestore(summary, detail.history.firstOrNull()) },
                    enabled = !state.busy,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag(SkillSettingsTags.LocalRestore),
                ) {
                    Text(strings.phoneSkillRestore)
                }
                DshSettingsDivider()
            }
            TextButton(
                onClick = { onRequestDelete(summary) },
                enabled = !state.busy,
                colors = ButtonDefaults.textButtonColors(contentColor = DshThemeTokens.colors.danger),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag(SkillSettingsTags.LocalDelete),
            ) {
                Text(strings.phoneSkillDelete)
            }
        }
    }
}

private fun formatLocalSkillStatus(skill: LocalSkillSummary, strings: L10n): String = when (skill.state) {
    LocalSkillState.Trial -> strings.phoneSkillStateTrial
    LocalSkillState.Active -> strings.phoneSkillStateActive(skill.uses)
    LocalSkillState.Suspended -> if (skill.suspensionReason == LocalSkillSuspensionReason.Misses) {
        strings.phoneSkillStateSuspendedMisses
    } else {
        strings.phoneSkillStateSuspended
    }
}

@Composable
private fun SkillConfirmDialog(
    action: SkillConfirmAction,
    strings: L10n,
    onAccept: () -> Unit,
    onCancel: () -> Unit,
) {
    val isDelete = action is SkillConfirmAction.DeleteLocalSkill
    val title = when (action) {
        is SkillConfirmAction.SetLearn -> strings.phoneSkillsLearn
        is SkillConfirmAction.ToggleLocalSkill -> action.skill.display
        is SkillConfirmAction.RestoreLocalSkill -> strings.phoneSkillRestore
        is SkillConfirmAction.DeleteLocalSkill -> strings.phoneSkillDeleteTitle(action.skill.display)
        is SkillConfirmAction.AcceptDraft -> if (action.draft.isUpdate) strings.phoneSkillAcceptUpdate else strings.phoneSkillAccept
        is SkillConfirmAction.DiscardDraft -> strings.phoneSkillDiscard
    }
    val body = when (action) {
        is SkillConfirmAction.SetLearn ->
            if (action.enable) strings.phoneSkillsLearnHint else strings.phoneSkillsLearnOffHint
        is SkillConfirmAction.ToggleLocalSkill ->
            "${action.skill.display} → ${if (action.enable) strings.commonEnable else strings.commonPaused}"
        is SkillConfirmAction.RestoreLocalSkill -> action.skill.display
        is SkillConfirmAction.DeleteLocalSkill -> strings.phoneSkillDeleteBody
        is SkillConfirmAction.AcceptDraft -> "${action.draft.display}\n${action.draft.description}"
        is SkillConfirmAction.DiscardDraft -> action.draft.display
    }
    val confirmLabel = when (action) {
        is SkillConfirmAction.DeleteLocalSkill -> strings.commonDelete
        is SkillConfirmAction.AcceptDraft -> if (action.draft.isUpdate) strings.phoneSkillAcceptUpdate else strings.phoneSkillAccept
        is SkillConfirmAction.DiscardDraft -> strings.phoneSkillDiscard
        is SkillConfirmAction.RestoreLocalSkill -> strings.phoneSkillRestore
        is SkillConfirmAction.SetLearn, is SkillConfirmAction.ToggleLocalSkill -> strings.commonConfirm
    }

    AlertDialog(
        onDismissRequest = onCancel,
        modifier = Modifier.testTag(SkillSettingsTags.ConfirmDialog),
        icon = if (isDelete) {
            { Icon(DshIcons.Warning, contentDescription = null, tint = DshThemeTokens.colors.danger) }
        } else {
            null
        },
        title = { Text(title) },
        text = { Text(body, style = MaterialTheme.typography.bodySmall) },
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
                modifier = Modifier.testTag(SkillSettingsTags.ConfirmAccept),
            ) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onCancel,
                modifier = Modifier.testTag(SkillSettingsTags.ConfirmCancel),
            ) {
                Text(strings.commonCancel)
            }
        },
    )
}

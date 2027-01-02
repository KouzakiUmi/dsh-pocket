package io.github.kouzakiumi.dsh_pocket.hive

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.CircleShape
import io.github.kouzakiumi.dsh_pocket.chat.ChatAgentMark
import io.github.kouzakiumi.dsh_pocket.chat.ChatGlyph
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.DshBottomSheet
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentOption
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRemoteException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

enum class HiveSeatPanel { Member, Model, Mode }

internal fun L10n.hiveModeBadge(mode: String?): String = when {
    mode == "danger-full-access" -> agentModeFullAccess
    skipsHiveApproval(mode) -> hiveModeBypass
    mode == "acceptEdits" || mode == "accept-edits" || mode == "auto" -> hiveModeAuto
    mode == "plan" -> hiveModePlan
    mode == "read-only" -> hiveModeReadOnly
    else -> hiveModeAsk
}

internal fun L10n.hiveModeName(mode: String): String = when (mode) {
    "auto" -> agentModeAuto
    "default" -> commonDefault
    "acceptEdits", "accept-edits" -> agentModeAcceptEdits
    "plan" -> agentModePlan
    "read-only" -> agentModeReadOnly
    "full-access", "danger-full-access" -> agentModeFullAccess
    "bypassPermissions" -> agentModeBypass
    else -> mode
}

@Composable
internal fun HiveRiskDialog(name: String, strings: L10n, dismiss: () -> Unit, fullAccess: Boolean = false, confirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(if (fullAccess) strings.hubSettingsFullAccessTitle else strings.riskAllowForRoomTitle(name)) },
        text = { Text(if (fullAccess) strings.hubSettingsFullAccessBody else strings.riskAllowForRoomBody(name)) },
        confirmButton = {
            TextButton(confirm, Modifier.testTag("hive-risk-confirm")) {
                Text(if (fullAccess) strings.riskFullAccessAction else strings.riskAllowForRoomAction(name), color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = {
            TextButton(dismiss, Modifier.testTag("hive-risk-cancel")) { Text(strings.commonCancel) }
        },
    )
}

@Composable
internal fun HiveModePill(
    mode: String?,
    strings: L10n,
    modifier: Modifier = Modifier,
    compact: Boolean = true,
    onClick: (() -> Unit)? = null,
) {
    val dark = DshThemeTokens.isDark
    val style = DshThemeTokens.style
    val themed = style.pack != null
    val pill = DshThemeTokens.surfaces.pill
    val scheme = MaterialTheme.colorScheme
    val dsh = DshThemeTokens.colors
    val bypass = skipsHiveApproval(mode)
    val auto = mode == "acceptEdits" || mode == "accept-edits" || mode == "auto"
    val plan = mode == "plan"
    val readOnly = mode == "read-only"
    val icon: Int
    val bg: Color
    val fg: Color
    val rim: Color?
    when {
        bypass -> {
            icon = 0xe061
            bg = dsh.warningContainer.copy(alpha = if (dark) 0.72f else 0.92f).compositeOver(scheme.surface)
            fg = dsh.onWarningContainer
            rim = dsh.warning.copy(alpha = 0.38f)
        }
        auto -> {
            icon = 0xe050
            bg = scheme.primary.copy(alpha = if (dark) 0.20f else 0.10f)
            fg = scheme.primary
            rim = null
        }
        plan -> {
            icon = 0xe0a6
            bg = dsh.info.copy(alpha = if (dark) 0.20f else 0.10f)
            fg = dsh.info
            rim = null
        }
        readOnly -> {
            icon = 0xe073
            bg = if (themed) pill.fill else scheme.onSurface.copy(alpha = if (dark) 0.10f else 0.06f)
            fg = scheme.onSurfaceVariant
            rim = if (themed) pill.hairline else null
        }
        else -> {
            icon = 0xe083
            bg = if (themed) pill.fill else scheme.onSurface.copy(alpha = if (dark) 0.08f else 0.055f)
            fg = scheme.onSurfaceVariant
            rim = if (themed) pill.hairline else null
        }
    }
    val height = if (compact) 22.dp else 26.dp
    val shape = style.pillShape(if (compact) 22f else 26f)
    val strokeWidth = if (themed) style.borderWidth else 0.5.dp
    Row(
        modifier
            .height(height)
            .background(bg, shape)
            .then(if (rim != null) Modifier.border(strokeWidth, rim, shape) else Modifier)
            .clip(shape)
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .padding(horizontal = if (compact) 7.dp else 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        ChatGlyph(icon, size = if (compact) 12 else 13, color = fg)
        Text(
            strings.hiveModeBadge(mode),
            modifier = Modifier.weight(1f, fill = false),
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            style = (if (compact) MaterialTheme.typography.labelSmall else MaterialTheme.typography.labelMedium).copy(
                color = fg,
                fontWeight = if (bypass) FontWeight.SemiBold else FontWeight.Medium,
            ),
        )
        if (onClick != null) {
            ChatGlyph(0xe007, size = if (compact) 10 else 11, color = fg.copy(alpha = 0.78f))
        }
    }
}

@Composable
internal fun HiveSeatModelPill(
    memberName: String,
    strings: L10n,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val dark = DshThemeTokens.isDark
    val style = DshThemeTokens.style
    val themed = style.pack != null
    val pill = DshThemeTokens.surfaces.pill
    val scheme = MaterialTheme.colorScheme
    val fg = scheme.onSurfaceVariant
    val bg = if (themed) pill.fill else scheme.onSurface.copy(alpha = if (dark) 0.08f else 0.055f)
    val shape = style.pillShape(22f)
    Row(
        modifier
            .height(22.dp)
            .background(bg, shape)
            .then(if (themed) Modifier.border(pill.hairlineWidthDp.dp, pill.hairline, shape) else Modifier)
            .clip(shape)
            .semantics { contentDescription = "$memberName · ${strings.shellPanelModel}" }
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        ChatGlyph(0xe077, size = 12, color = fg)
        Text(
            strings.shellPanelModel,
            modifier = Modifier.weight(1f, fill = false),
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.labelSmall.copy(
                color = fg,
                fontWeight = FontWeight.Medium,
            ),
        )
        ChatGlyph(0xe007, size = 10, color = fg.copy(alpha = 0.78f))
    }
}

/** Shared by the ordered roster and the live room. Confirmation belongs to this exact pick. */
@Composable
internal fun HiveModeButton(
    name: String,
    agent: String,
    current: String?,
    localDsh: Boolean,
    strings: L10n,
    enabled: Boolean,
    tag: String,
    advertised: List<AgentOption> = emptyList(),
    synthetic: Boolean = false,
    onPick: (mode: String, riskAccepted: Boolean) -> Unit,
) {
    var showModes by remember(tag, current, enabled) { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().testTag(tag).clickable(enabled = enabled) { showModes = true }
            .heightIn(min = 44.dp).padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        ChatAgentMark(agent, name, 22)
        Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        HiveModePill(current ?: hiveDefaultMode(agent), strings, compact = false)
    }
    if (showModes) HiveSeatModeSheet(
        name, agent, current, localDsh, strings, enabled, advertised,
        onDismiss = { showModes = false }, synthetic = synthetic,
    ) { mode, risk ->
        showModes = false
        onPick(mode, risk)
    }
}

/** Shared by the new-room picker, the member panel and the direct permission shortcut. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HiveSeatModeSheet(
    name: String, agent: String, current: String?, localDsh: Boolean, strings: L10n,
    enabled: Boolean, advertised: List<AgentOption>, onDismiss: () -> Unit,
    synthetic: Boolean = false, writing: Boolean = false, error: String? = null,
    onPick: (String, Boolean) -> Unit,
) {
    val modes = hiveModes(agent, localDsh, advertised)
    val effective = current?.takeIf { it in modes } ?: hiveDefaultMode(agent)
    var risk by remember(current, enabled, modes) { mutableStateOf<String?>(null) }
    val canDismiss by rememberUpdatedState(!writing)
    val sheet = rememberModalBottomSheetState(
        skipPartiallyExpanded = true, confirmValueChange = { canDismiss || it != SheetValue.Hidden },
    )
    DshBottomSheet(
        onDismissRequest = { if (!writing) onDismiss() }, title = strings.hiveSeatModeTitle(name),
        sheetState = sheet, closeContentDescription = strings.commonClose,
    ) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 12.dp).testTag("hive-seat-mode-sheet")) {
            if (writing) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (error != null) Text(error, Modifier.testTag("hive-seat-mode-error"),
                color = MaterialTheme.colorScheme.error)
            for (mode in modes) {
                val option = advertised.firstOrNull { it.id == mode }
                val localized = strings.hiveModeName(mode)
                val label = if (localized != mode) localized else option?.label ?: mode
                val description = option?.description?.trim()?.takeIf { it.isNotEmpty() }
                val hint = when {
                    agent == "codex" && mode == "auto" -> strings.agentControlModeCodexPhone
                    description != null -> description
                    agent == "codex" && mode == "plan" -> strings.agentControlModeCodexPlan
                    agent == "codex" && mode == "custom" -> strings.agentControlModeCustom
                    mode == "dontAsk" -> strings.agentControlModeDontAsk
                    mode == "danger-full-access" || mode == "full-access" -> strings.agentControlModeFullAccess
                    skipsHiveApproval(mode) -> strings.agentControlModeBypass
                    agent == "acp:agy" && mode == "default" -> strings.agentControlModeAgyDefault
                    agent == "acp:agy" && mode == "auto" -> strings.agentControlModeAgyAuto
                    mode == "default" -> strings.agentControlModeDefault
                    mode == "auto" -> strings.agentControlModeAuto
                    mode == "acceptEdits" || mode == "accept-edits" -> strings.agentControlModeAcceptEdits
                    mode == "plan" -> strings.agentControlModePlan
                    mode == "read-only" -> strings.agentControlModeReadOnly
                    else -> null
                }
                HiveChoice(label, hint, mode == effective, enabled && !writing, "hive-mode-$mode") {
                    when {
                        mode == effective -> onDismiss()
                        skipsHiveApproval(mode) -> risk = mode
                        else -> onPick(mode, false)
                    }
                }
            }
            if (synthetic) Text(strings.agentControlModeSyntheticNote,
                Modifier.testTag("hive-seat-mode-synthetic-note"), style = MaterialTheme.typography.bodySmall)
        }
    }
    risk?.let { pending ->
        HiveRiskDialog(name, strings, dismiss = { risk = null }, fullAccess = true) {
            if (risk == pending && enabled && !writing && pending in modes) {
                risk = null
                onPick(pending, true)
            }
        }
    }
}

@Composable
private fun HiveChoice(
    label: String,
    description: String?,
    selected: Boolean,
    enabled: Boolean,
    tag: String,
    onPick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().testTag(tag)
            .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onPick)
            .heightIn(min = 48.dp).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        RadioButton(selected, onClick = null, enabled = enabled)
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            if (!description.isNullOrBlank()) Text(description, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HiveSeatSheet(
    member: HiveSeatClient,
    host: HiveHostView,
    disabled: Set<String>,
    strings: L10n,
    onDismiss: () -> Unit,
    onSayTo: () -> Unit,
    onAddTask: () -> Unit,
    onOpenChat: (() -> Unit)?,
    panel: HiveSeatPanel = HiveSeatPanel.Member,
) {
    val target = member.target
    val room = host.rooms[target.room]?.view() ?: return
    val seat = room.seats[target.seat] ?: return
    val session = host.directSession(target)
    val device = host.place(target.node)
    val canAddress = host.canAddress(seat, disabled)
    val scope = rememberCoroutineScope()
    var catalog by remember(member) { mutableStateOf<HiveSeatCatalog?>(null) }
    var error by remember(member) { mutableStateOf<String?>(null) }
    var busy by remember(member) { mutableStateOf(false) }
    var writing by remember(member) { mutableStateOf(false) }
    val state = rememberModalBottomSheetState(
        skipPartiallyExpanded = true, confirmValueChange = { !writing || it != SheetValue.Hidden },
    )

    fun perform(change: Boolean, choice: HiveSeatChoice? = null, action: suspend () -> Unit) {
        if (busy) return
        busy = true
        writing = change
        error = null
        scope.launch {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                error = when {
                    failure is DshRemoteException && failure.code == "agent-backends/not-live" -> strings.sessionModelDormant
                    choice is HiveSeatChoice.Model -> strings.stateChatModelSwitchFailed
                    choice is HiveSeatChoice.Effort -> strings.agentEffortUnconfirmed
                    change -> strings.botsTeamModeFailed
                    else -> strings.sessionModelUnavailable
                }
                if (!change || failure is DshRemoteException && failure.code == "agent-backends/not-live") {
                    catalog = null
                }
            } finally {
                busy = false
                writing = false
            }
        }
    }
    fun refresh() {
        perform(false) { catalog = member.read() }
    }
    fun pick(from: HiveSeatCatalog, choice: HiveSeatChoice) {
        if (from !== catalog) return
        perform(true, choice) {
            val result = member.change(from, choice)
            catalog = result.catalog
            error = when (result.issue) {
                HiveSeatIssue.Refused -> if (choice is HiveSeatChoice.Model) {
                    strings.stateChatModelSwitchFailed
                } else strings.agentEffortUnconfirmed
                HiveSeatIssue.ModelUnconfirmed -> strings.sessionModelMismatch
                HiveSeatIssue.EffortUnconfirmed -> strings.agentEffortUnconfirmed
                null -> null
            }
        }
    }
    LaunchedEffect(member, panel) { if (panel != HiveSeatPanel.Mode && target.key != null) refresh() }

    val live = catalog
    val caps = live?.caps
    val currentMode = session?.mode ?: caps?.mode ?: seat.mode
    if (panel == HiveSeatPanel.Mode) {
        HiveSeatModeSheet(
            seat.displayName, seat.agent, currentMode, member.localDsh, strings,
            enabled = !busy && canAddress, advertised = emptyList(), onDismiss = onDismiss,
            synthetic = session?.syntheticBypass == true, writing = writing,
            error = error ?: strings.roomMemberAway.takeUnless { canAddress },
        ) { mode, confirmed ->
            perform(true) {
                member.setMode(mode, confirmed)
                onDismiss()
            }
        }
        return
    }
    val place = device?.let { it.name.ifBlank { it.id } } ?: strings.roomMemberAway
    DshBottomSheet(
        onDismissRequest = { if (!writing) onDismiss() },
        title = seat.displayName,
        subtitle = "${seat.label} · $place",
        closeContentDescription = strings.commonClose,
        showDragHandle = false, sheetState = state,
    ) {
        LazyColumn(
            Modifier.fillMaxWidth().testTag("hive-member-sheet"),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (panel == HiveSeatPanel.Member) item {
                val cwd = session?.cwd?.takeIf { it.isNotBlank() } ?: room.cwd?.takeIf { target.node == host.id }
                if (!cwd.isNullOrBlank()) Text("${strings.roomSideFolder} · $cwd", style = MaterialTheme.typography.bodySmall)
                room.held(seat.id)?.let { Text(room.taskLabel(it, strings), style = MaterialTheme.typography.bodyMedium) }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (onOpenChat != null && session != null) {
                        TextButton(onOpenChat, Modifier.testTag("hive-member-chat"), enabled = !writing) {
                            Text(strings.hiveOpenChat)
                        }
                    }
                    TextButton(onSayTo, Modifier.testTag("hive-member-say"), enabled = canAddress && !writing) {
                        Text(strings.roomSideSayTo(seat.displayName))
                    }
                    TextButton(onAddTask, Modifier.testTag("hive-member-task"), enabled = canAddress && !writing) {
                        Text(strings.roomAddTask)
                    }
                }
                HiveModeButton(
                    seat.displayName, seat.agent, currentMode, member.localDsh, strings,
                    enabled = !busy && canAddress, tag = "hive-member-mode", advertised = caps?.modes.orEmpty(),
                    synthetic = session?.syntheticBypass == true || caps?.syntheticBypass == true,
                ) { mode, confirmed ->
                    perform(true) {
                        member.setMode(mode, confirmed, live)
                        // The room log and its live session remain the authority for the badge.
                        onDismiss()
                    }
                }
                if (session?.syntheticBypass == true || caps?.syntheticBypass == true) {
                    Text(strings.agentControlModeSyntheticNote, style = MaterialTheme.typography.bodySmall)
                }
            }
            item {
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                error?.let { Text(it, Modifier.testTag("hive-member-error"), color = MaterialTheme.colorScheme.error) }
                if (target.key == null) {
                    Text(if (target.node == host.id) strings.sessionModelDormant else strings.sessionModelUnavailable)
                } else {
                    TextButton(::refresh, Modifier.testTag("hive-member-refresh"), enabled = !busy) {
                        Text(strings.sessionModelRefresh)
                    }
                }
            }
            if (live != null && caps != null) {
                item {
                    val model = caps.models.firstOrNull { it.id == caps.model }?.label ?: caps.model
                    Text("${strings.agentControlModel} · ${model ?: strings.sessionModelUnknown}",
                        Modifier.testTag("hive-member-current"), style = MaterialTheme.typography.titleSmall)
                    live.channelName?.let { Text("${strings.agentSettingsChannels} · $it") }
                    if (live.restart) Text(strings.channelSavedRestartHint)
                    if (live.choices.isEmpty() && live.unavailable.isEmpty()) Text(strings.agentModelOwn(seat.displayName))
                    else Text(strings.sessionModelScope, style = MaterialTheme.typography.bodySmall)
                }
                items(live.choices, key = { "model-${it.id}" }) { option ->
                    HiveChoice(option.label, option.description, option.id == caps.model, !busy, "hive-model-${option.id}") {
                        if (option.id != caps.model) pick(live, HiveSeatChoice.Model(option.id))
                    }
                }
                if (live.unavailable.isNotEmpty()) {
                    item { Text(strings.remoteUnavailable, style = MaterialTheme.typography.titleSmall) }
                    items(live.unavailable, key = { "unavailable-${it.id}" }) { option ->
                        Text(option.label, Modifier.testTag("hive-unavailable-${option.id}"),
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (!live.restart && caps.efforts.isNotEmpty()) {
                    item {
                        Text(strings.viewModelEffort, style = MaterialTheme.typography.titleSmall)
                        HiveChoice(strings.commonDefault, null, caps.effort == null, !busy, "hive-effort-reset") {
                            if (caps.effort != null) pick(live, HiveSeatChoice.Effort(null))
                        }
                    }
                    items(caps.efforts, key = { "effort-${it.id}" }) { option ->
                        HiveChoice(option.label, option.description, option.id == caps.effort, !busy, "hive-effort-${option.id}") {
                            if (option.id != caps.effort) pick(live, HiveSeatChoice.Effort(option.id))
                        }
                    }
                }
            }
        }
    }
}

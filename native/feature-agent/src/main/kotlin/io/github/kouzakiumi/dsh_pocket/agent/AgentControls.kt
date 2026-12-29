package io.github.kouzakiumi.dsh_pocket.agent

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Tab
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.kouzakiumi.dsh_pocket.chat.ChatGlyph
import io.github.kouzakiumi.dsh_pocket.chat.ChatModelSearch
import io.github.kouzakiumi.dsh_pocket.chat.ChatModelCard
import io.github.kouzakiumi.dsh_pocket.chat.ChatModelCards
import io.github.kouzakiumi.dsh_pocket.core.design.DshBottomSheet
import io.github.kouzakiumi.dsh_pocket.core.design.DshConfirmDialog
import io.github.kouzakiumi.dsh_pocket.core.design.DshSheetGutter
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.design.dshGlassSurface
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentOption
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentBackendInfo

val AgentBackendInfo.hasSharedChannels: Boolean
    get() = id != "acp:dsh" && (activeChannel != null || oauth != null)

object AgentControlTags {
    const val Open = "agent-controls"
    const val Mode = "agent-controls-mode"
    const val Dialog = "agent-controls-dialog"
    const val Modes = "agent-controls-permissions"
    const val Models = "agent-controls-models"
    const val Refresh = "agent-controls-refresh"
    const val Efforts = "agent-controls-efforts"
    const val SetDefault = "agent-controls-mode-default"
    fun model(id: String) = "agent-model-$id"
    fun effort(id: String?) = "agent-effort-${id ?: "default"}"
    fun mode(id: String) = "agent-mode-$id"
}

/** What a mode does, when the backend sent no description (Dart `agentModeHint`). */
internal fun agentModeHint(strings: L10n, backend: String, mode: String): String? = when (backend to mode) {
    "claude" to "acceptEdits" -> strings.agentControlModeAcceptEdits
    "claude" to "plan" -> strings.agentControlModePlan
    "claude" to "auto" -> strings.agentControlModeAuto
    "claude" to "dontAsk" -> strings.agentControlModeDontAsk
    "codex" to "read-only" -> strings.agentControlModeReadOnly
    // Codex on the phone has no sandbox, so its auto mode still asks before commands.
    "codex" to "auto" -> strings.agentControlModeCodexPhone
    "codex" to "full-access", "codex" to "danger-full-access" -> strings.agentControlModeFullAccess
    "codex" to "plan" -> strings.agentControlModeCodexPlan
    "codex" to "custom" -> strings.agentControlModeCustom
    "acp:agy" to "default" -> strings.agentControlModeAgyDefault
    "acp:agy" to "accept-edits" -> strings.agentControlModeAcceptEdits
    "acp:agy" to "auto" -> strings.agentControlModeAgyAuto
    "acp:agy" to "plan" -> strings.agentControlModePlan
    else -> when (mode) {
        "default" -> strings.agentControlModeDefault
        "bypassPermissions" -> strings.agentControlModeBypass
        else -> null
    }
}

internal val AgentChat.hasModelPicker: Boolean
    get() = capabilities.models.isNotEmpty() || capabilities.efforts.isNotEmpty()

internal val AgentChat.showsMode: Boolean
    get() = capabilities.modes.isNotEmpty() || !capabilities.mode.isNullOrBlank()

/** Translate built-in labels only. A backend can give the same mode a distinct meaning and name. */
internal fun AgentChat.modeLabel(strings: L10n, id: String): String {
    val label = capabilities.modes.firstOrNull { it.id == id }?.label?.trim()?.takeIf { it.isNotBlank() }
    if (label != null && label != id) {
        if (id == "default" && label.equals("Default", ignoreCase = true)) return strings.commonDefault
        if (isBypassMode(id) && label.equals("Bypass permissions", ignoreCase = true)) return strings.agentModeBypass
        return label
    }
    return when (id) {
        "default" -> strings.commonDefault
        "auto" -> strings.agentModeAuto
        "full-access", "danger-full-access", "full_access" -> strings.agentModeFullAccess
        else -> if (isBypassMode(id)) strings.agentModeBypass else id
    }
}

/** Model and mode have separate entry points. Both use the same verified readback and risk prompt. */
@Composable
internal fun AgentControlChip(
    chat: AgentChat, strings: L10n, mode: Boolean, channelAvailable: Boolean = false,
    onReset: (() -> Unit)? = null, onOpen: () -> Unit,
) {
    val capabilities = chat.capabilities
    if (mode && !chat.showsMode || !mode && !chat.hasModelPicker && !channelAvailable) return

    fun label(options: List<AgentOption>, id: String?) = id?.let { options.firstOrNull { it.id == id }?.label ?: id }
    val summary = if (mode) {
        chat.modeLabel(strings, capabilities.mode ?: chat.safeDefaultMode)
    } else listOfNotNull(
        label(capabilities.models, capabilities.model),
        label(capabilities.efforts, capabilities.effort),
    ).joinToString(" · ").ifEmpty { strings.agentControlModel }
    val tag = if (mode && (chat.hasModelPicker || channelAvailable)) AgentControlTags.Mode else AgentControlTags.Open
    val connected = chat.connection == AgentConnection.Connected
    if (mode && isBypassMode(capabilities.mode) && onReset != null) {
        val warning = DshThemeTokens.colors.warning
        val pillShape = DshThemeTokens.style.pillShape(34f)
        val innerShape = DshThemeTokens.style.cardShape()
        Row(
            Modifier.dshGlassSurface(pillShape, DshThemeTokens.surfaces.chrome, blurEnabled = false)
                .heightIn(min = 34.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(Modifier.weight(1f, fill = false).heightIn(min = 32.dp).clip(innerShape).testTag(tag)
                .semantics { contentDescription = strings.agentControlModeSemantics(summary) }
                .clickable(enabled = connected, role = Role.Button, onClick = onOpen)
                .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                ChatGlyph(0xe082, size = 16, color = warning)
                Text(summary, Modifier.padding(start = 4.dp), color = warning,
                    style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Box(Modifier.size(32.dp).clip(innerShape).testTag("agent-mode-quick-reset")
                .clickable(enabled = connected && !chat.configuring && !chat.sending && !chat.stopping,
                    role = Role.Button, onClick = onReset), contentAlignment = Alignment.Center) {
                ChatGlyph(0xe002, strings.agentControlModeResetBypass, size = 16, color = warning)
            }
        }
        return
    }
    if (mode) {
        val colors = MaterialTheme.colorScheme
        val pillShape = DshThemeTokens.style.pillShape(34f)
        Row(
            Modifier.dshGlassSurface(pillShape, DshThemeTokens.surfaces.chrome, blurEnabled = false)
                .heightIn(min = 34.dp).clip(pillShape).testTag(tag)
                .semantics { contentDescription = strings.agentControlModeSemantics(summary) }
                .clickable(enabled = connected, role = Role.Button, onClick = onOpen)
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            ChatGlyph(0xe083, size = 16, color = colors.onSurfaceVariant)
            Text(
                summary,
                modifier = Modifier.weight(1f, fill = false),
                color = colors.onSurface,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            ChatGlyph(0xe007, size = 14, color = colors.onSurfaceVariant)
        }
        return
    }
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    TextButton(
        onClick = onOpen,
        modifier = Modifier.testTag(tag),
        enabled = connected,
        shape = DshThemeTokens.style.pillShape(36f),
        contentPadding = PaddingValues(horizontal = 8.dp),
    ) {
        Text(
            summary,
            modifier = Modifier.weight(1f, fill = false).padding(horizontal = 4.dp),
            color = color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        ChatGlyph(0xe007, size = 14, color = color)
    }
}

private class RiskyMode(val mode: String, val confirmed: (String, Boolean) -> Unit)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ControlsDialog(
    chat: AgentChat, strings: L10n, actions: AgentControlActions,
    channel: String? = null, onChannel: (() -> Unit)? = null, onSettings: (() -> Unit)? = null,
    backend: String = chat.backendId, permissionsFirst: Boolean = false,
    feedback: @Composable () -> Unit = {}, onClose: () -> Unit,
) {
    val capabilities = chat.capabilities
    val choice = chat.modeDefault
    val enabled = !chat.configuring && !chat.sending && !chat.stopping && choice?.saving != true
    val hasModels = chat.hasModelPicker || onChannel != null
    var permissions by remember(chat.activity.attachment, permissionsFirst) { mutableStateOf(permissionsFirst) }
    val showMode = chat.showsMode && (!hasModels || permissions)
    var query by remember(chat.activity.attachment) { mutableStateOf("") }
    var efforts by remember(chat.activity.attachment) { mutableStateOf(false) }
    val models = remember(capabilities.models, query) {
        val term = query.trim()
        val duplicates = capabilities.models.groupingBy { it.label }.eachCount()
        capabilities.models.filter { term.isEmpty() || it.label.contains(term, true) || it.id.contains(term, true) ||
            it.description?.contains(term, true) == true }.map { option ->
            val subtitle = if (duplicates.getValue(option.label) > 1) option.id else option.description
            ChatModelCard(option.id, option.label, option.description, subtitle, AgentControlTags.model(option.id))
        }
    }
    var risky by remember(chat.draftKey, chat.activity.attachment, chat.activity.inputTurn,
        chat.timeline.composerQuestion?.ticket, capabilities, enabled, choice, showMode) {
        mutableStateOf<RiskyMode?>(null)
    }

    DshBottomSheet(onClose, modifier = Modifier.testTag(AgentControlTags.Dialog)) {
        Row(Modifier.fillMaxWidth().padding(start = DshSheetGutter, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically) {
            if (hasModels && chat.showsMode) {
                SecondaryTabRow(selectedTabIndex = if (showMode) 1 else 0, modifier = Modifier.weight(1f),
                    containerColor = Color.Transparent) {
                    Tab(!showMode, { permissions = false }, Modifier.testTag(AgentControlTags.Models),
                        text = { Text(strings.agentControlModel, maxLines = 1, overflow = TextOverflow.Ellipsis) })
                    Tab(showMode, { permissions = true }, Modifier.testTag(AgentControlTags.Modes),
                        text = { Text(strings.agentControlMode, maxLines = 1, overflow = TextOverflow.Ellipsis) })
                }
            } else {
                Text(if (showMode) strings.agentControlMode else strings.agentControlModel,
                    Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleMedium)
            }
            IconButton(actions.onRefresh, Modifier.testTag(AgentControlTags.Refresh), enabled = enabled) {
                if (chat.configuring || choice?.saving == true) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                } else ChatGlyph(0xe024, strings.pluginsRefresh, size = 20)
            }
            IconButton(onClose) { ChatGlyph(0xe002, strings.commonClose, size = 20) }
        }
        feedback()
        if (!showMode && (capabilities.models.size > 1 || query.isNotEmpty())) {
            val height = maxOf(40.dp, with(LocalDensity.current) { 20.sp.toDp() + 14.dp })
            ChatModelSearch(query, strings, { query = it },
                Modifier.fillMaxWidth().padding(horizontal = DshSheetGutter).padding(top = 8.dp).height(height))
        }
        androidx.compose.runtime.key(showMode, query) {
            LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false),
                contentPadding = PaddingValues(horizontal = DshSheetGutter, vertical = 8.dp)) {
                if (!showMode) {
                    if (onChannel != null) item {
                        TextButton(onChannel, Modifier.testTag("agent-route-${chat.backendId}"), enabled = enabled,
                            shape = DshThemeTokens.style.pillShape(36f)) {
                            Text(strings.channelCurrent, style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(channel ?: strings.channelOfficial, modifier = Modifier.weight(1f, fill = false).padding(start = 8.dp),
                                maxLines = 2, overflow = TextOverflow.Ellipsis)
                            ChatGlyph(0xe007, size = 14)
                        }
                    }
                    if (capabilities.efforts.isNotEmpty() && query.isBlank()) {
                        val current = capabilities.efforts.firstOrNull { it.id == capabilities.effort }?.label
                            ?: capabilities.effort ?: strings.commonDefault
                        item {
                            AgentFoldRow(strings.viewModelEffort, current, efforts, AgentControlTags.Efforts) { efforts = !efforts }
                        }
                        if (efforts) {
                            item {
                                Choice(strings.commonDefault, null, capabilities.effort == null, enabled,
                                    AgentControlTags.effort(null)) { actions.onEffort(null) }
                            }
                            items(capabilities.efforts) { option ->
                                Choice(option.label, option.description, option.id == capabilities.effort, enabled,
                                    AgentControlTags.effort(option.id)) { actions.onEffort(option.id) }
                            }
                        }
                    }
                    if (query.isNotBlank() && models.isEmpty()) item {
                        Text(strings.engineProviderNoMatchingModels, Modifier.padding(12.dp),
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (models.isNotEmpty()) item {
                        ChatModelCards(models, enabled, selected = { models[it].id == capabilities.model }) {
                            actions.onModel(models[it].id)
                        }
                    }
                } else {
                    item {
                        if (capabilities.modes.isEmpty() && isBypassMode(capabilities.mode)) {
                            TextButton({ actions.onMode(chat.safeDefaultMode, false) }, enabled = enabled,
                                shape = DshThemeTokens.style.pillShape(36f)) {
                                Text(strings.agentControlModeResetBypass)
                            }
                        }
                        if (capabilities.syntheticBypass && isBypassMode(capabilities.mode)) {
                            Text(strings.agentControlModeSyntheticNote, Modifier.padding(vertical = 6.dp),
                                color = DshThemeTokens.colors.warning, style = MaterialTheme.typography.bodySmall)
                        }
                        if (choice?.unreadable == true) {
                            Text(strings.featuresLoadFailed, color = DshThemeTokens.colors.danger)
                        } else if (choice != null) {
                            val mode = choice.mode
                            val label = if (mode == null) strings.agentSettingsDefaultChoice(backend)
                                else chat.modeLabel(strings, mode)
                            Text(strings.nearbyNewChatDefault(label), Modifier.padding(vertical = 6.dp),
                                style = MaterialTheme.typography.bodyMedium)
                            if (choice.saveFailed) Text(strings.commonSaveFailedRetry, color = DshThemeTokens.colors.danger)
                            val active = chat.currentMode
                            if (active != null && active != mode && chat.connection == AgentConnection.Connected) {
                                val bypass = isBypassMode(active)
                                TextButton({
                                    if (bypass) risky = RiskyMode(active, actions.onDefaultMode)
                                    else actions.onDefaultMode(active, false)
                                }, Modifier.testTag(AgentControlTags.SetDefault), enabled = enabled) {
                                    Text(strings.nearbySetAsDefault, color = if (bypass && enabled) DshThemeTokens.colors.danger
                                        else androidx.compose.material3.LocalContentColor.current)
                                }
                            }
                        }
                    }
                    items(capabilities.modes) { option ->
                        val description = option.description?.takeIf { it.isNotBlank() }
                        Choice(
                            chat.modeLabel(strings, option.id),
                            // The phone's missing sandbox outranks the backend's own words.
                            if (chat.backendId == "codex" && option.id == "auto") {
                                strings.agentControlModeCodexPhone
                            } else description ?: agentModeHint(strings, chat.backendId, option.id),
                            option.id == chat.currentMode, enabled, AgentControlTags.mode(option.id),
                            warning = isBypassMode(option.id),
                        ) {
                            if (isBypassMode(option.id) && option.id != capabilities.mode) {
                                risky = RiskyMode(option.id, actions.onMode)
                            } else {
                                actions.onMode(option.id, false)
                            }
                        }
                    }
                }
                if (onSettings != null) item {
                    TextButton(onSettings, Modifier.fillMaxWidth().testTag("agent-model-settings"), enabled = enabled,
                        shape = DshThemeTokens.style.pillShape(36f)) {
                        Text(strings.agentSettingsTitle)
                        ChatGlyph(0xe006, size = 14)
                    }
                }
            }
        }
    }

    val pending = risky ?: return
    DshConfirmDialog(
        title = strings.hubSettingsFullAccessTitle,
        message = strings.hubSettingsFullAccessBody,
        confirmLabel = strings.riskFullAccessAction,
        dismissLabel = strings.commonCancel,
        destructive = true,
        confirmEnabled = enabled,
        onConfirm = {
            if (risky === pending) {
                risky = null
                pending.confirmed(pending.mode, true)
            }
        },
        onDismiss = { risky = null },
    )
}

@Composable
internal fun AgentFoldRow(title: String, summary: String, expanded: Boolean, tag: String, toggle: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(DshThemeTokens.style.cardShape())
        .testTag(tag).clickable(role = Role.Button, onClick = toggle).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.bodyLarge, color = colors.onSurface)
        Text(summary, Modifier.weight(1f).padding(horizontal = 8.dp), style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        ChatGlyph(if (expanded) 0xe008 else 0xe007, size = 16, color = colors.onSurfaceVariant)
    }
}

@Composable
private fun Choice(
    label: String,
    description: String?,
    selected: Boolean,
    enabled: Boolean,
    tag: String,
    warning: Boolean = false,
    onPick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val ink = when {
        warning -> DshThemeTokens.colors.warning
        selected -> colors.primary
        else -> colors.onSurface
    }
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(DshThemeTokens.style.cardShape())
            .background(if (selected) ink.copy(alpha = .10f) else Color.Transparent)
            .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onPick)
            .testTag(tag).padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (warning) ChatGlyph(0xe082, size = 18, color = ink)
        Column(Modifier.weight(1f).padding(start = if (warning) 6.dp else 0.dp, end = 8.dp)) {
            Text(label, color = ink, style = if (selected) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodyMedium)
            if (!description.isNullOrBlank()) Text(description, style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant)
        }
        if (selected) ChatGlyph(0xe02f, size = 18, color = ink)
    }
}

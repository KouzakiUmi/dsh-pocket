package io.github.kouzakiumi.dsh_pocket.agent

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.chat.ChatGlyph
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentOption
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentBackendInfo

val AgentBackendInfo.hasSharedChannels: Boolean
    get() = id != "acp:dsh" && (activeChannel != null || oauth != null)

object AgentControlTags {
    const val Open = "agent-controls"
    const val Mode = "agent-controls-mode"
    const val Dialog = "agent-controls-dialog"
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
        val id = capabilities.mode ?: chat.safeDefaultMode
        capabilities.modes.firstOrNull { it.id == id }?.label ?: when (id) {
            "default" -> strings.commonDefault
            "auto" -> strings.agentModeAuto
            "full-access", "danger-full-access", "full_access" -> strings.agentModeFullAccess
            else -> if (isBypassMode(id)) strings.agentModeBypass else id
        }
    } else listOfNotNull(
        label(capabilities.models, capabilities.model),
        label(capabilities.efforts, capabilities.effort),
    ).joinToString(" · ").ifEmpty { strings.agentControlModel }
    val tag = if (mode && (chat.hasModelPicker || channelAvailable)) AgentControlTags.Mode else AgentControlTags.Open
    val connected = chat.connection == AgentConnection.Connected
    if (mode && isBypassMode(capabilities.mode) && onReset != null) {
        val colors = DshThemeTokens.colors
        val foreground = colors.onWarningContainer
        Surface(color = colors.warningContainer, shape = CircleShape) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onOpen, Modifier.weight(1f, fill = false).testTag(tag),
                    enabled = connected, contentPadding = PaddingValues(horizontal = 6.dp)) {
                    ChatGlyph(0xe082, size = 16, color = foreground)
                    Text(summary, Modifier.padding(start = 4.dp), color = foreground,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                IconButton(onReset, Modifier.size(36.dp).testTag("agent-mode-quick-reset"),
                    enabled = connected && !chat.configuring && !chat.sending) {
                    Surface(color = foreground.copy(alpha = 0.14f), shape = CircleShape) {
                        ChatGlyph(0xe002, strings.agentControlModeResetBypass, size = 17, color = foreground)
                    }
                }
            }
        }
        return
    }
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    TextButton(
        onClick = onOpen,
        modifier = Modifier.testTag(tag),
        enabled = connected,
        contentPadding = PaddingValues(horizontal = 8.dp),
    ) {
        if (mode) ChatGlyph(0xe083, size = 16, color = color)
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

@Composable
internal fun ControlsDialog(
    chat: AgentChat, strings: L10n, actions: AgentControlActions,
    channel: String? = null, onChannel: (() -> Unit)? = null, onSettings: (() -> Unit)? = null,
    backend: String = chat.backendId, onClose: () -> Unit,
) {
    val capabilities = chat.capabilities
    val choice = chat.modeDefault
    val enabled = !chat.configuring && !chat.sending && !chat.stopping && choice?.saving != true
    var risky by remember(chat.draftKey, chat.activity.attachment, chat.activity.inputTurn,
        chat.timeline.composerQuestion?.ticket, capabilities, enabled, choice) {
        mutableStateOf<RiskyMode?>(null)
    }

    AlertDialog(
        onDismissRequest = onClose,
        modifier = Modifier.testTag(AgentControlTags.Dialog),
        confirmButton = { TextButton(onClose) { Text(strings.commonClose) } },
        dismissButton = {
            TextButton(actions.onRefresh, enabled = enabled) { Text(strings.sessionModelRefresh) }
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (chat.configuring || choice?.saving == true) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                }
                if (onChannel != null) {
                    Section(strings.channelCurrent)
                    TextButton(onChannel, Modifier.testTag("agent-route-${chat.backendId}"), enabled = enabled) {
                        Text(channel ?: strings.channelOfficial)
                        ChatGlyph(0xe007, size = 14)
                    }
                }
                if (capabilities.models.isNotEmpty()) {
                    Section(strings.agentControlModel)
                    for (option in capabilities.models) {
                        Choice(
                            option.label,
                            option.description,
                            option.id == capabilities.model,
                            enabled,
                            AgentControlTags.model(option.id),
                        ) { actions.onModel(option.id) }
                    }
                }
                if (capabilities.efforts.isNotEmpty()) {
                    Section(strings.viewModelEffort)
                    Choice(
                        strings.commonDefault,
                        null,
                        capabilities.effort == null,
                        enabled,
                        AgentControlTags.effort(null),
                    ) { actions.onEffort(null) }
                    for (option in capabilities.efforts) {
                        Choice(
                            option.label,
                            option.description,
                            option.id == capabilities.effort,
                            enabled,
                            AgentControlTags.effort(option.id),
                        ) { actions.onEffort(option.id) }
                    }
                }
                if (chat.showsMode) {
                    Section(strings.agentControlMode)
                    if (capabilities.syntheticBypass && isBypassMode(capabilities.mode)) {
                        Text(strings.agentControlModeSyntheticNote, style = MaterialTheme.typography.bodySmall)
                    }
                    if (choice?.unreadable == true) {
                        Text(strings.featuresLoadFailed, color = DshThemeTokens.colors.danger)
                    } else if (choice != null) {
                        val mode = choice.mode
                        val label = if (mode == null) strings.agentSettingsDefaultChoice(backend)
                            else capabilities.modes.firstOrNull { it.id == mode }?.label ?: mode
                        Text(strings.nearbyNewChatDefault(label), style = MaterialTheme.typography.bodySmall)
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
                    for (option in capabilities.modes) {
                        val description = option.description?.takeIf { it.isNotBlank() }
                        Choice(
                            option.label,
                            // The phone's missing sandbox outranks the backend's own words.
                            if (chat.backendId == "codex" && option.id == "auto") {
                                strings.agentControlModeCodexPhone
                            } else {
                                description ?: agentModeHint(strings, chat.backendId, option.id)
                            },
                            option.id == chat.currentMode,
                            enabled,
                            AgentControlTags.mode(option.id),
                        ) {
                            if (isBypassMode(option.id) && option.id != capabilities.mode) {
                                risky = RiskyMode(option.id, actions.onMode)
                            } else {
                                actions.onMode(option.id, false)
                            }
                        }
                    }
                }
                if (onSettings != null) TextButton(onSettings,
                    Modifier.fillMaxWidth().testTag("agent-model-settings"), enabled = enabled) {
                    Text(strings.agentSettingsTitle)
                    ChatGlyph(0xe008, size = 14)
                }
            }
        },
    )

    val pending = risky ?: return
    AlertDialog(
        onDismissRequest = { risky = null },
        title = { Text(strings.hubSettingsFullAccessTitle) },
        text = { Text(strings.hubSettingsFullAccessBody) },
        confirmButton = {
            TextButton(
                {
                    if (risky === pending) {
                        risky = null
                        pending.confirmed(pending.mode, true)
                    }
                },
                enabled = enabled,
            ) { Text(strings.riskFullAccessAction) }
        },
        dismissButton = { TextButton({ risky = null }) { Text(strings.commonCancel) } },
    )
}

@Composable
private fun Section(title: String) {
    Text(
        title,
        modifier = Modifier.padding(top = 12.dp, bottom = 4.dp).semantics { heading() },
        style = MaterialTheme.typography.labelMedium,
    )
}

@Composable
private fun Choice(
    label: String,
    description: String?,
    selected: Boolean,
    enabled: Boolean,
    tag: String,
    onPick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onPick)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected, null, enabled = enabled)
        Column(Modifier.padding(start = 8.dp)) {
            Text(label)
            if (description != null) Text(description, style = MaterialTheme.typography.bodySmall)
        }
    }
}

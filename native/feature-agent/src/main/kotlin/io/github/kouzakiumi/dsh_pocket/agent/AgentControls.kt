package io.github.kouzakiumi.dsh_pocket.agent

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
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
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentOption

object AgentControlTags {
    const val Open = "agent-controls"
    const val Dialog = "agent-controls-dialog"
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

/** The current model, effort and mode, opening the dialog that changes them. */
@Composable
internal fun AgentControlsBar(chat: AgentChat, strings: L10n, actions: AgentControlActions) {
    val capabilities = chat.capabilities
    if (capabilities.models.isEmpty() && capabilities.efforts.isEmpty() && capabilities.modes.isEmpty()) return
    var open by remember { mutableStateOf(false) }
    val connected = chat.connection == AgentConnection.Connected

    fun label(options: List<AgentOption>, id: String?) = id?.let { options.firstOrNull { it.id == id }?.label ?: id }
    val summary = listOfNotNull(
        label(capabilities.models, capabilities.model),
        label(capabilities.efforts, capabilities.effort),
        label(capabilities.modes, capabilities.mode),
    ).joinToString(" · ").ifEmpty { strings.agentControlModel }

    TextButton(
        onClick = {
            open = true
            // Another client may have switched since this was read.
            actions.onRefresh()
        },
        modifier = Modifier.padding(horizontal = 8.dp).testTag(AgentControlTags.Open),
        enabled = connected,
    ) {
        Text(
            summary,
            // A mode that no longer asks stays visibly marked.
            color = if (isBypassMode(capabilities.mode)) {
                MaterialTheme.colorScheme.error
            } else {
                MaterialTheme.colorScheme.primary
            },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
    if (open && connected) ControlsDialog(chat, strings, actions) { open = false }
}

@Composable
private fun ControlsDialog(chat: AgentChat, strings: L10n, actions: AgentControlActions, onClose: () -> Unit) {
    val capabilities = chat.capabilities
    val enabled = !chat.configuring && !chat.sending
    var risky by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onClose,
        modifier = Modifier.testTag(AgentControlTags.Dialog),
        confirmButton = { TextButton(onClose) { Text(strings.commonClose) } },
        dismissButton = {
            TextButton(actions.onRefresh, enabled = enabled) { Text(strings.sessionModelRefresh) }
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (chat.configuring) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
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
                if (capabilities.modes.isNotEmpty()) {
                    Section(strings.agentControlMode)
                    if (capabilities.syntheticBypass && isBypassMode(capabilities.mode)) {
                        Text(strings.agentControlModeSyntheticNote, style = MaterialTheme.typography.bodySmall)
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
                            option.id == capabilities.mode,
                            enabled,
                            AgentControlTags.mode(option.id),
                        ) {
                            if (isBypassMode(option.id) && option.id != capabilities.mode) {
                                risky = option.id
                            } else {
                                actions.onMode(option.id, false)
                            }
                        }
                    }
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
                    risky = null
                    actions.onMode(pending, true)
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

package io.github.kouzakiumi.dsh_pocket.agent

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.kouzakiumi.dsh_pocket.chat.ChatAgentMark
import io.github.kouzakiumi.dsh_pocket.chat.chatAgentMarkName
import io.github.kouzakiumi.dsh_pocket.chat.ChatConnectionState
import io.github.kouzakiumi.dsh_pocket.chat.ChatGlyph
import io.github.kouzakiumi.dsh_pocket.chat.ChatScreenState
import io.github.kouzakiumi.dsh_pocket.chat.ChatSuggestion
import io.github.kouzakiumi.dsh_pocket.chat.ChatWelcomeContent
import io.github.kouzakiumi.dsh_pocket.core.design.DshBottomSheet
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsRow
import io.github.kouzakiumi.dsh_pocket.core.design.DshSheetGroup
import io.github.kouzakiumi.dsh_pocket.core.design.DshShapeTokens
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.design.ThemeEmptyLayout
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*

internal val AgentChat.folder: String?
    get() = cwd.trim().trimEnd('/', '\\').substringAfterLast('/').substringAfterLast('\\').ifBlank { null }

/** Keep an empty conversation being restored distinct from a fresh prompt. */
internal val AgentChat.awaitingHistory: Boolean
    get() = connection == AgentConnection.Opening && (sessionId != null || key != null)

internal fun AgentChat.header(strings: L10n, backend: String, narrow: Boolean): ChatScreenState {
    val status = when (connection) {
        AgentConnection.Opening -> strings.agentOpeningSession
        AgentConnection.Reconnecting -> strings.chatReconnecting
        AgentConnection.Disconnected -> strings.chatDisconnected
        AgentConnection.Ended -> strings.agentAsleep
        AgentConnection.Connected -> when {
            stopping -> strings.commonStopping
            timeline.permissions.isNotEmpty() -> strings.commonWaitingApproval
            timeline.questions.isNotEmpty() -> strings.commonWaitingAnswer
            timeline.running -> strings.agentBackendRunning
            else -> backend
        }
    }
    val jobs = timeline.tasks.count { it.background && it.live }
    val details = listOfNotNull(
        status, channelName?.takeIf { it.isNotBlank() },
        if (jobs > 0) strings.chatHeaderJobs(jobs.toLong()) else null,
        if (narrow && timeline.items.isNotEmpty()) folder else null,
    )
    return ChatScreenState(
        title = title?.trim()?.takeIf { it.isNotEmpty() } ?: strings.commonNewChat,
        subtitle = details.joinToString(" · "),
        connection = when (connection) {
            AgentConnection.Opening -> ChatConnectionState.Connecting
            AgentConnection.Reconnecting -> ChatConnectionState.Reconnecting
            AgentConnection.Disconnected -> ChatConnectionState.Disconnected
            AgentConnection.Ended, AgentConnection.Connected -> ChatConnectionState.Connected
        },
        sessionReady = connection == AgentConnection.Connected,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AgentDetails(
    chat: AgentChat,
    backend: String,
    strings: L10n,
    onControls: () -> Unit,
    onActivity: (AgentPanel) -> Unit,
    onHandoff: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    val header = chat.header(strings, narrow = false, backend = backend)
    val connected = chat.connection == AgentConnection.Connected
    DshBottomSheet(
        title = strings.hubSessionDetails,
        modifier = Modifier.testTag(AgentTags.Details),
        closeContentDescription = strings.commonClose,
        onDismissRequest = onDismiss,
    ) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            DshSheetGroup {
                DshSettingsRow(header.title, subtitle = header.subtitle, leading = { AgentMark(chat.backendId, backend) })
                if (chat.cwd.isNotBlank()) DshSettingsRow(strings.engineFieldCwd, subtitle = chat.cwd)
                val caps = chat.capabilities
                val model = listOfNotNull(caps.model, caps.effort).joinToString(" · ")
                if (chat.hasModelPicker || model.isNotBlank()) {
                    DshSettingsRow(strings.agentControlModel, subtitle = model.ifBlank { null },
                        onClick = onControls.takeIf { connected && chat.hasModelPicker })
                }
                if (chat.showsMode) {
                    DshSettingsRow(strings.agentControlMode,
                        subtitle = caps.modes.firstOrNull { it.id == caps.mode }?.label ?: caps.mode,
                        danger = isBypassMode(caps.mode), onClick = onControls.takeIf { connected && caps.modes.isNotEmpty() })
                }
                if (connected && chat.key != null && onHandoff != null) {
                    DshSettingsRow(strings.agentHandoffTitle, Modifier.testTag(AgentHandoffTags.Open),
                        enabled = !chat.sending && !chat.configuring, onClick = onHandoff)
                }
            }
            if (connected) AgentActivityButtons(chat, strings, onActivity)
        }
    }
}

internal fun agentMarkName(id: String, label: String) = chatAgentMarkName(id, label)

@Composable
internal fun AgentMark(id: String, label: String, size: Int = 30) = ChatAgentMark(id, label, size)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AgentWelcome(
    chat: AgentChat,
    backend: String,
    strings: L10n,
    onSuggestion: (String) -> Unit,
    onControls: () -> Unit,
    onResetMode: () -> Unit,
    onWorkspace: (() -> Unit)? = null,
    onPickEngine: (() -> Unit)? = null,
    onSignIn: (() -> Unit)? = null,
) {
    val layout = DshThemeTokens.style.emptyState.layout
    val suggestions = remember(strings) {
        with(strings) {
            listOf(
                ChatSuggestion(0xe01c, Color(0xff139e90), agentSuggestExplain, agentSuggestExplainHint, agentSuggestExplainPrompt),
                ChatSuggestion(0xe0dc, Color(0xffc28822), agentSuggestFix, agentSuggestFixHint, agentSuggestFixPrompt),
                ChatSuggestion(0xe02a, Color(0xff8865cf), agentSuggestTests, agentSuggestTestsHint, agentSuggestTestsPrompt),
                ChatSuggestion(0xe091, Color(0xff468bd9), agentSuggestChanges, agentSuggestChangesHint, agentSuggestChangesPrompt),
            )
        }
    }
    val subtitle = when {
        chat.connection == AgentConnection.Opening -> strings.agentWelcomeStarting
        chat.backendId == "claude" -> strings.agentIntroClaude
        chat.backendId == "codex" -> strings.agentIntroCodex
        chat.backendId == "acp:agy" -> strings.agentIntroAgy
        chat.backendId == "acp:pi" -> strings.agentIntroPi
        else -> ""
    }
    val tips = buildList {
        add(strings.agentTipDetails)
        add(strings.agentTipHistory)
        add(strings.viewTipSlash)
        add(strings.viewTipContextRing)
        add(strings.viewTipQuickPanel)
        if (chat.steers) {
            add(strings.viewTipSteer)
            add(strings.viewTipMidRun)
        }
        if (chat.capabilities.imageLimits != null) add(strings.viewTipPasteImage)
    }
    ChatWelcomeContent(
        ready = chat.connection == AgentConnection.Connected && !chat.sending,
        title = backend, subtitle = subtitle, suggestions = suggestions, tips = tips,
        hero = {
            val size = if (layout == ThemeEmptyLayout.compact) 34 else 44
            AgentMark(chat.backendId, backend, if (agentMarkName(chat.backendId, backend) == null) size + 8 else size)
        },
        onSuggestion = onSuggestion,
        options = {
            val alignment = if (layout == ThemeEmptyLayout.editorial) Alignment.Start else Alignment.CenterHorizontally
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp, alignment)) {
                if (onPickEngine != null) key(onPickEngine) {
                    WelcomeOption(AgentTags.PickEngine, 0xe077, backend, strings.agentBackendGroup + ": " + backend,
                        strings.viewNewChatChange, onPickEngine)
                }
                if (onSignIn != null) key(onSignIn) {
                    WelcomeOption(AgentTags.WelcomeSignIn, 0xe0b9, strings.commonSignIn,
                        strings.agentLoginTitle(backend), null, onSignIn)
                }
                if (chat.showsMode) Box(Modifier.widthIn(max = 190.dp)) {
                    AgentControlChip(chat, strings, mode = true, onReset = onResetMode, onOpen = onControls)
                }
                if (onWorkspace != null) {
                    val folder = chat.folder ?: chat.cwd.ifBlank { strings.viewEmptyHostDefaultDirectory }
                    WelcomeOption(AgentTags.Workspace, 0xe089, folder, strings.viewEmptyWorkspace(folder),
                        strings.viewEmptySwitchWorkspace, onWorkspace)
                } else chat.folder?.let { folder ->
                    Row(Modifier.widthIn(max = 190.dp).heightIn(min = 32.dp), verticalAlignment = Alignment.CenterVertically) {
                        ChatGlyph(0xe089, size = 14, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(folder, Modifier.padding(horizontal = 5.dp), maxLines = 1, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        },
    )
}

@Composable
private fun WelcomeOption(
    tag: String, icon: Int, label: String, description: String, hint: String?, open: () -> Unit,
) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Row(Modifier.widthIn(max = 190.dp).heightIn(min = 32.dp).clip(DshShapeTokens.radiusSm)
        .testTag(tag).semantics { contentDescription = description }
        .clickable(role = Role.Button, onClickLabel = hint, onClick = open)
        .padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        ChatGlyph(icon, size = 14, color = muted)
        Spacer(Modifier.width(5.dp))
        Text(label, Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp), color = muted)
        Spacer(Modifier.width(2.dp))
        ChatGlyph(0xe007, size = 14, color = DshThemeTokens.colors.textTertiary)
    }
}

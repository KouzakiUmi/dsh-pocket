package io.github.kouzakiumi.dsh_pocket.agent

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.DshBottomSheet
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsDivider
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsRow
import io.github.kouzakiumi.dsh_pocket.core.design.DshSheetGroup
import io.github.kouzakiumi.dsh_pocket.core.design.DshSheetGutter
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentBackendInfo
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentHandoff
import kotlinx.coroutines.CancellationException

internal object AgentHandoffTags {
    const val Open = "agent-overview-handoff"
    const val Sheet = "agent-handoff"
    const val Start = "agent-handoff-start"
    const val Back = "agent-handoff-back"
    fun target(id: String) = "agent-handoff-$id"
}

internal fun AgentBackendInfo.canTakeOver(source: String) =
    id != source && id != "acp:gemini" && installed && !stale && installVersion == null &&
        (!signInMissing || loginInSession)

/** Format only the facts returned by the Host's handoff operation. */
internal fun agentHandoffText(strings: L10n, handoff: AgentHandoff, source: String): String {
    fun clip(text: String): String {
        if (text.length <= 400) return text.trim()
        return text.take(if (text[399].isHighSurrogate()) 399 else 400).trim() + "…"
    }
    val lines = mutableListOf(strings.agentHandoffLead(source))
    fun block(title: String, items: List<String>) {
        if (items.isEmpty()) return
        lines += ""
        lines += title
        items.forEach { lines += "- $it" }
    }
    handoff.goal?.let {
        lines += ""
        lines += strings.agentHandoffGoal + clip(it)
    }
    block(strings.agentHandoffAsked, handoff.userMessages.takeLast(6).map(::clip))
    block(strings.agentHandoffDone, handoff.completed.map(::clip))
    block(strings.agentHandoffTodo, handoff.todo.map(::clip))
    block(strings.agentHandoffFiles, handoff.changedFiles.take(30))
    block(strings.agentHandoffChecks, handoff.checks.takeLast(8).map { check ->
        clip(check.title) + (check.exitCode?.let { " (" + strings.agentHandoffExit(it.toLong()) + ")" } ?: "")
    })
    lines += ""
    lines += strings.agentHandoffAsk
    return lines.joinToString("\n")
}

private class HandoffSelection(val id: String, val label: String)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AgentHandoffSheet(
    chat: AgentChat,
    source: String,
    page: AgentUiState,
    strings: L10n,
    actions: AgentScreenActions,
    current: () -> Boolean,
    dismiss: () -> Unit,
) {
    DisposableEffect(Unit) { onDispose { dismiss() } }
    var selection by remember { mutableStateOf<HandoffSelection?>(null) }
    val target = selection
    val targets = remember(page.backends) { page.backends.filter { it.canTakeOver(chat.backendId) } }
    val activeTargets by rememberUpdatedState(if (page.loading || page.listFailed) emptyList() else targets)
    fun eligible(id: String) = current() && activeTargets.singleOrNull { it.id == id } != null &&
        actions.activity.canHandoff(chat, id)

    DshBottomSheet(
        title = if (target == null) strings.agentHandoffTitle else strings.agentHandoffTo(target.label),
        modifier = Modifier.testTag(AgentHandoffTags.Sheet),
        closeContentDescription = strings.commonClose, onDismissRequest = dismiss,
    ) {
        if (target == null) {
            when {
                page.loading -> LinearProgressIndicator(Modifier.fillMaxWidth())
                page.listFailed -> AgentReadError(strings.agentHandoffFailed, strings, actions.onRefresh)
                targets.isEmpty() -> Text(strings.agentHandoffNone, Modifier.padding(DshSheetGutter))
                else -> LazyColumn {
                    item { Text(strings.agentHandoffIntro, Modifier.padding(horizontal = DshSheetGutter, vertical = 8.dp)) }
                    item {
                        DshSheetGroup {
                            targets.forEachIndexed { index, backend ->
                                if (index > 0) DshSettingsDivider()
                                DshSettingsRow(
                                    backend.label, Modifier.testTag(AgentHandoffTags.target(backend.id)),
                                    leading = { AgentMark(backend.id, backend.label) },
                                    subtitle = if (backend.signInMissing) strings.agentBackendNeedsLogin else backend.version,
                                    onClick = {
                                        if (selection == null && eligible(backend.id)) {
                                            selection = HandoffSelection(backend.id, backend.label)
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
            }
        } else key(target) {
            var attempt by remember { mutableIntStateOf(0) }
            var text by remember { mutableStateOf<String?>(null) }
            var failed by remember { mutableStateOf(false) }
            var starting by remember { mutableStateOf(false) }
            fun active() = selection === target && eligible(target.id)
            val enabled = active()
            BackHandler(enabled = !starting) {
                if (!starting && selection === target) selection = null
            }
            LaunchedEffect(attempt, enabled) {
                if (!active() || text != null) return@LaunchedEffect
                val facts = try {
                    actions.activity.handoff(chat, target.id)
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    null
                }
                if (active()) {
                    text = facts?.let { agentHandoffText(strings, it, source) }
                    failed = facts == null
                }
            }
            val preview = text
            Column(Modifier.padding(horizontal = DshSheetGutter), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                when {
                    !enabled -> Text(strings.agentHandoffFailed)
                    failed -> AgentReadError(strings.agentHandoffFailed, strings) {
                        if (active() && failed) { failed = false; attempt++ }
                    }
                    preview == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    else -> {
                        Text(strings.agentHandoffPreview, style = MaterialTheme.typography.bodyMedium)
                        Surface(
                            shape = DshThemeTokens.style.cardShape(),
                            color = DshThemeTokens.colors.codeWellBg,
                            border = BorderStroke(DshThemeTokens.style.borderWidth, DshThemeTokens.colors.codeWellBorder),
                        ) {
                            SelectionContainer {
                                Text(preview, style = MaterialTheme.typography.bodySmall,
                                    color = DshThemeTokens.colors.codeWellFg,
                                    modifier = Modifier.fillMaxWidth()
                                        .heightIn(max = LocalConfiguration.current.screenHeightDp.dp * 0.42f)
                                        .verticalScroll(rememberScrollState()).padding(14.dp))
                            }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(
                        { if (!starting && selection === target) selection = null },
                        Modifier.testTag(AgentHandoffTags.Back), enabled = !starting,
                    ) { Text(strings.agentHandoffBack) }
                    Button(
                        onClick = {
                            if (!starting && preview != null && active()) {
                                starting = true
                                if (actions.onHandoff?.invoke(chat, target.id, preview) == true) dismiss()
                                else { starting = false; failed = true }
                            }
                        },
                        modifier = Modifier.testTag(AgentHandoffTags.Start),
                        enabled = enabled && preview != null && !starting && !failed,
                    ) { Text(strings.agentHandoffStart(target.label)) }
                }
            }
        }
    }
}

package io.github.kouzakiumi.dsh_pocket.agent

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.chat.ChatToolInput
import io.github.kouzakiumi.dsh_pocket.core.design.DshSheetGroup
import io.github.kouzakiumi.dsh_pocket.core.design.DshSheetGutter
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val terminalEscape = Regex("""\x1b(?:\[[0-?]*[ -/]*[@-~]|\][^\x07\x1b]*(?:\x07|\x1b\\)|[@-_])""")

/** A bare CR rewrites a progress line. CRLF terminates it. */
internal fun agentOutputLines(text: String): List<String> = terminalEscape.replace(text, "").split('\n').map {
    it.trimEnd('\r').substringAfterLast('\r')
}

internal fun agentDuration(millis: Long): String {
    val seconds = millis.coerceAtLeast(0L) / 1_000
    return String.format(Locale.ROOT, "%02d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
}

private fun taskState(task: AgentTask, strings: L10n, now: Long): String {
    val status = when (task.status) {
        "running" -> strings.commonRunning
        "pending" -> strings.agentControlTaskPending
        "failed" -> strings.commonFailed
        "stopped", "cancelled" -> strings.commonStopped
        "completed" -> strings.commonCompleted
        else -> task.status
    }
    val start = task.started ?: return status
    val span = if (task.live) strings.featuresJobElapsed(agentDuration(now - start))
    else strings.featuresJobDuration(agentDuration((task.ended ?: return status) - start))
    return "$status · $span"
}

@Composable
internal fun AgentTasks(chat: AgentChat, strings: L10n, actions: AgentActivityController) {
    val tasks = chat.timeline.tasks
    val code = DshThemeTokens.style.codeTextStyle(MaterialTheme.typography.bodySmall)
    val ordered = remember(tasks) { tasks.filter { it.live } + tasks.filterNot { it.live }.asReversed() }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val timing = ordered.any { it.live && it.started != null }
    LaunchedEffect(timing) {
        while (timing) {
            now = System.currentTimeMillis()
            delay(30_000)
        }
    }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (ordered.isEmpty()) item { Text(strings.featuresJobsEmpty, Modifier.padding(DshSheetGutter)) }
        items(ordered, key = { it.id }) { task ->
            key(task.ref) {
                DshSheetGroup {
                    Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                if (task.name != task.command?.trim()) {
                                    Text(task.name, style = MaterialTheme.typography.titleSmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
                                }
                                Text(taskState(task, strings, now), style = MaterialTheme.typography.labelSmall)
                            }
                            StopTask(chat, task, strings, actions)
                        }
                        task.command?.takeIf(String::isNotBlank)?.let {
                            ChatToolInput(it, strings, command = true)
                        }
                        task.error?.takeIf { it.isNotBlank() }?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                        task.progress?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                        if (task.output.isNotEmpty()) {
                            val preview = remember(task.output) {
                                agentOutputLines(task.output.outputTail(2_048).trimEnd()).takeLast(4).joinToString("\n")
                            }
                            Text(strings.activityOutput, style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(preview, style = code, maxLines = 4, overflow = TextOverflow.Ellipsis)
                        }
                        if (task.output.isNotEmpty() || chat.capabilities.tasks) {
                            TextButton(
                                { actions.open(chat, AgentPanel.Output(task.ref)) },
                                Modifier.testTag(AgentActivityTags.output(task.id)),
                            ) { Text(strings.featuresJobOutput) }
                        } else Text(strings.featuresJobOutputEmpty)
                    }
                }
            }
        }
    }
}

@Composable
private fun StopTask(chat: AgentChat, task: AgentTask, strings: L10n, actions: AgentActivityController) {
    if (!task.live || !chat.capabilities.tasks) return
    val stopping = chat.activity.stopping(task.ref)
    TextButton(
        { actions.ask(chat, AgentAction.StopTask(task)) },
        Modifier.testTag(AgentActivityTags.stopTask(task.id)),
        enabled = !stopping,
    ) {
        if (stopping) Text(strings.commonStopping)
        else Text(strings.commonStop, color = MaterialTheme.colorScheme.error)
    }
}

@Composable
internal fun AgentOutput(chat: AgentChat, task: AgentTask, strings: L10n, actions: AgentActivityController) {
    BackHandler { actions.open(chat, AgentPanel.Tasks) }
    AgentPanelBack(task.name, strings, { actions.open(chat, AgentPanel.Tasks) }) {
        StopTask(chat, task, strings, actions)
    }
    // Streamed output is always newer. It also cancels an outstanding file read.
    when {
        task.output.isNotEmpty() -> OutputReader(task.output, strings)
        !chat.capabilities.tasks -> Text(strings.featuresJobOutputEmpty, Modifier.padding(DshSheetGutter))
        else -> AgentRead(
            strings,
            strings.featuresJobOutputReadFailed,
            initial = actions.peekTaskOutput(task),
            onLoad = { refresh -> actions.output(chat, task, refresh) },
        ) { text, refresh ->
            TextButton(refresh, Modifier.padding(horizontal = DshSheetGutter)) { Text(strings.pluginsRefresh) }
            if (text.isEmpty()) {
                Text(if (task.live) strings.featuresJobOutputWaiting else strings.featuresJobOutputEmpty, Modifier.padding(DshSheetGutter))
            } else OutputReader(text, strings)
        }
    }
}

@Composable
private fun OutputReader(text: String, strings: L10n) {
    val lines = remember(text) { agentOutputLines(text) }
    val code = DshThemeTokens.style.codeTextStyle(MaterialTheme.typography.bodySmall)
    val state = rememberLazyListState()
    val scope = rememberCoroutineScope()
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
        TextButton({ scope.launch { state.scrollToItem(0) } }) { Text(strings.chatOutputToStart) }
        TextButton({ scope.launch { state.scrollToItem(lines.lastIndex) } }) { Text(strings.chatOutputToEnd) }
    }
    SelectionContainer {
        LazyColumn(
            state = state,
            modifier = Modifier.fillMaxWidth().padding(horizontal = DshSheetGutter).testTag(AgentActivityTags.OutputText),
        ) {
            items(lines) {
                Text(it, style = code)
            }
        }
    }
}

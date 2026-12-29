package io.github.kouzakiumi.dsh_pocket.agent

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.chat.ChatGlyph
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentChannel
import kotlinx.coroutines.*

private class PageOwner(private val channel: AgentChannel) {
    override fun equals(other: Any?) = other is PageOwner && channel === other.channel
    override fun hashCode() = System.identityHashCode(channel)
}

@Suppress("DEPRECATION")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AgentCustomPage(channel: AgentChannel, s: L10n, current: () -> Boolean, back: () -> Unit) = key(PageOwner(channel)) {
    val live by rememberUpdatedState(current)
    val scope = rememberCoroutineScope()
    val api = remember { CustomAgentStore(channel) { live() && scope.isActive } }
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    val feedback = LocalDshFeedback.current
    var data by remember { mutableStateOf<CustomAgentList?>(null) }
    var busy by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<String?>(null) }
    var adding by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf<CustomAgent?>(null) }
    var deleting by remember { mutableStateOf<CustomAgent?>(null) }
    var revision by remember { mutableIntStateOf(0) }
    val connected = live()
    LaunchedEffect(connected, revision) {
        data = null
        menu = null
        deleting = null
        adding = false
        if (connected) {
            failure = null
            try {
                data = api.list()
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { if (live()) failure = s.agentCustomLoadFailed }
        }
    }
    fun exit() { if (!busy) back() }
    BackHandler(onBack = ::exit)
    val shown = data
    fun valid() = shown != null && !busy && data === shown && api.owns(shown)
    fun write(removing: Boolean, submit: suspend () -> Unit) {
        if (!valid()) return
        busy = true
        failure = null
        scope.launch {
            try {
                submit()
                if (isActive && live() && shown === data) {
                    feedback.emit(if (removing) DshBeat.Thud else DshBeat.Success)
                    data = null
                    adding = false
                    revision++
                }
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) {
                if (live() && data === shown) failure =
                    if (removing) s.agentCustomRemoveFailed(s.hostCardUnconfirmed) else s.commonSaveFailedRetry
            } finally { busy = false }
        }
    }
    DshSettingsScaffold(s.agentCustomTitle, Modifier.testTag("agent-custom-page"),
        onNavigateBack = ::exit, backContentDescription = s.commonBack) {
        item { Text(s.agentCustomIntro, Modifier.padding(horizontal = 20.dp), style = MaterialTheme.typography.bodyMedium) }
        when {
            !connected -> item { Text(s.engineSettingsHostChanged, Modifier.padding(16.dp)) }
            shown == null && failure == null -> item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            else -> item {
                DshSettingsSection {
                    var hasRow = false
                    failure?.takeUnless { adding }?.let {
                        DshSettingsRow(s.commonRetry, subtitle = it, enabled = !busy, onClick = {
                            if (!busy && live()) revision++
                        })
                        hasRow = true
                    }
                    if (shown != null) {
                        if (shown.entries.isEmpty()) {
                            if (hasRow) DshSettingsDivider()
                            DshSettingsRow(s.agentCustomEmpty)
                            hasRow = true
                        }
                        for (agent in shown.entries) {
                            if (hasRow) DshSettingsDivider()
                            DshSettingsRow(agent.label, Modifier.testTag("agent-custom-row-" + agent.id),
                                subtitle = agentCommand(listOf(agent.command) + agent.args),
                                leading = { AgentMark(agent.id, agent.label) }, enabled = !busy,
                                onClick = { if (valid() && shown.owns(agent)) menu = agent })
                            hasRow = true
                        }
                        if (busy && !adding) LinearProgressIndicator(Modifier.fillMaxWidth())
                        if (hasRow) DshSettingsDivider()
                        DshSettingsRow(s.agentCustomAdd, Modifier.testTag("agent-custom-add"),
                            leading = { ChatGlyph(0xe030) }, enabled = !busy,
                            onClick = { if (valid()) { failure = null; adding = true } })
                    }
                }
            }
        }
    }
    if (connected && shown != null) {
        if (adding) CustomAgentForm(s, busy, failure,
            close = { if (!busy) { adding = false; failure = null } },
            edited = { failure = null },
            add = { name, words -> if (adding) write(false) { api.add(shown, name, words) } })
        menu?.let { row ->
            fun owns() = menu === row && valid() && shown.owns(row)
            DshBottomSheet({ if (menu === row) menu = null }, title = row.label, closeContentDescription = s.commonClose) {
                DshSettingsRow(s.agentCustomCopyCommand, Modifier.testTag("agent-custom-copy"), onClick = {
                    if (owns()) {
                        menu = null
                        val result = runCatching {
                            clipboard.setText(AnnotatedString(agentCommand(listOf(row.command) + row.args)))
                        }
                        Toast.makeText(context, if (result.isSuccess) s.commonCopied else s.commonFailed, Toast.LENGTH_SHORT).show()
                    }
                })
                DshSettingsRow(s.commonDelete, Modifier.testTag("agent-custom-delete"), danger = true, onClick = {
                    if (owns()) { menu = null; deleting = row }
                })
            }
        }
        deleting?.let { row ->
            DshConfirmDialog(
                title = s.agentCustomRemoveTitle(row.label),
                message = s.agentCustomRemoveBody,
                confirmLabel = s.commonDelete,
                dismissLabel = s.commonCancel,
                destructive = true,
                confirmModifier = Modifier.testTag("agent-custom-confirm"),
                onConfirm = {
                    if (deleting === row && valid() && shown.owns(row)) {
                        deleting = null
                        write(true) { api.remove(shown, row) }
                    }
                },
                onDismiss = { deleting = null },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun CustomAgentForm(
    s: L10n, busy: Boolean, error: String?, close: () -> Unit, edited: () -> Unit,
    add: (String, List<String>) -> Unit,
) {
    var label by remember { mutableStateOf("") }
    var command by remember { mutableStateOf("") }
    val words = remember(command) { agentWords(command) }
    DshBottomSheet(close, title = s.agentCustomAdd, closeContentDescription = s.commonClose) {
        Column(Modifier.fillMaxWidth().imePadding().padding(horizontal = 18.dp)) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                Text(s.agentCustomPresets, style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for ((name, line) in customAgentPresets) {
                        FilterChip(selected = label == name && command == line, enabled = !busy,
                            shape = DshThemeTokens.style.pillShape(32f),
                            onClick = { if (!busy) { label = name; command = line; edited() } },
                            label = { Text(name) })
                    }
                }
                OutlinedTextField(label, { label = it; edited() },
                    Modifier.fillMaxWidth().testTag("agent-custom-name"), singleLine = true,
                    enabled = !busy, shape = MaterialTheme.shapes.medium, label = { Text(s.commonName) })
                OutlinedTextField(command, { command = it; edited() },
                    Modifier.fillMaxWidth().testTag("agent-custom-command"), singleLine = true,
                    enabled = !busy, shape = MaterialTheme.shapes.medium, label = { Text(s.agentCustomCommand) },
                    textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                    supportingText = { Text(s.agentCustomCommandHelper) }, placeholder = { Text("my-agent acp") })
                if (words.isNotEmpty()) {
                    Text(s.agentCustomRuns, style = MaterialTheme.typography.bodySmall)
                    FlowRow(Modifier.testTag("agent-custom-preview"), horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        words.forEachIndexed { index, word ->
                            Surface(shape = MaterialTheme.shapes.extraSmall, color = MaterialTheme.colorScheme.surfaceContainerHighest) {
                                Text(word, Modifier.padding(horizontal = 6.dp, vertical = 2.dp).testTag("agent-custom-word-$index"),
                                    fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
                if (error != null) Text(error, Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.error)
            }
            Button({ add(label, words) }, Modifier.fillMaxWidth().padding(vertical = 12.dp).testTag("agent-custom-save"),
                shape = DshThemeTokens.style.pillShape(40f),
                enabled = !busy && label.isNotBlank() && !words.firstOrNull().isNullOrBlank()) {
                Text(if (busy) s.agentCustomAdding else s.commonAdd)
            }
        }
    }
}

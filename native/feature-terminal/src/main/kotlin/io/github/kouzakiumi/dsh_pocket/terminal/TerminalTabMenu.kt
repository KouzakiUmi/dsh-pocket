package io.github.kouzakiumi.dsh_pocket.terminal

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import kotlinx.coroutines.launch

internal class TabInput(val id: String, val generation: Long, val paste: Boolean)

internal fun terminalTitle(input: String): String {
    val title = input.trim()
    if (title.length <= 120) return title
    // The protocol limit counts UTF-16 units. Never split a surrogate pair.
    return title.take(if (title[119].isHighSurrogate() && title[120].isLowSurrogate()) 119 else 120).trimEnd()
}

internal fun terminalDescription(state: TerminalUiState, s: L10n): String {
    val info = state.current?.info
    val cwd = (info?.cwd ?: state.cwd).replace('\\', '/')
    val name = if (cwd == "/") cwd else cwd.trimEnd('/').substringAfterLast('/')
    if (info?.origin != "agent") return name
    return listOfNotNull(name.takeIf { it.isNotEmpty() },
        if (info.agentControlled) s.terminalAgentControl else s.terminalUserControl,
        when (info.sandboxMode) {
            "read-only" -> s.terminalSandboxReadOnly
            "workspace-write" -> s.terminalSandboxWorkspace
            "danger-full-access" -> s.terminalSandboxFull
            else -> info.sandboxMode
        }).joinToString(" · ")
}

@Composable
internal fun AddTerminalButton(s: L10n, add: () -> Unit) {
    FilledTonalIconButton(add, Modifier.testTag(TerminalTags.New).semantics { contentDescription = s.botsTerminalNew }) {
        Text("+", style = MaterialTheme.typography.titleLarge)
    }
}

@Composable
internal fun RenameTerminal(tab: TerminalTab, s: L10n, submit: suspend (String, String) -> Boolean, dismiss: () -> Unit) {
    var title by remember(tab.id) { mutableStateOf(tab.title) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    AlertDialog(onDismissRequest = { if (!busy) dismiss() }, title = { Text(s.botsTerminalRename) },
        text = {
            OutlinedTextField(title, { if (it.length <= 120) { title = it; failed = false } },
                Modifier.testTag("terminal-rename-title"), singleLine = true, enabled = !busy, isError = failed,
                label = { Text(s.botsTerminalName) },
                supportingText = { if (failed) Text(s.botsTerminalRenameFailed) })
        },
        dismissButton = { TextButton(dismiss, enabled = !busy) { Text(s.commonCancel) } },
        confirmButton = {
            Button({
                if (!busy) {
                    busy = true
                    scope.launch {
                        try {
                            if (submit(tab.id, title)) dismiss() else failed = true
                        } finally {
                            busy = false
                        }
                    }
                }
            }, Modifier.testTag("terminal-rename-save"),
                enabled = !busy && title.isNotBlank() && title.trim() != tab.title) { Text(s.commonSave) }
        })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TerminalTabMenu(
    tab: TerminalTab, state: TerminalUiState, s: L10n, actions: TerminalScreenActions,
    input: (Boolean) -> Unit, rename: () -> Unit, close: () -> Unit, dismiss: () -> Unit,
) {
    var shells by remember(tab.id) { mutableStateOf(false) }
    val generation = remember(tab.id) { state.generation }
    val writable = state.selected == tab.id && tab.writable && tab.phase == TerminalPhase.LIVE &&
        state.generation == generation
    DshBottomSheet(dismiss, title = if (shells) s.botsTerminalChooseShell else tab.title.ifBlank { s.botsTerminal },
        closeContentDescription = s.commonClose) {
        BackHandler(enabled = shells) { shells = false }
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
            if (shells) {
                TextButton({ shells = false }) { Text(s.commonBack) }
                DshSettingsSection {
                    when {
                        state.loadingShells -> DshSettingsRow(s.botsTerminalReading)
                        state.shellsFailed -> DshSettingsRow(s.botsTerminalShellFailed, subtitle = s.commonRetry,
                            onClick = actions.onLoadShells)
                        state.shells.isEmpty() -> DshSettingsRow(s.botsTerminalDefaultShell, onClick = {
                            dismiss()
                            actions.onCreate(null)
                        })
                        else -> for (shell in state.shells) DshSettingsRow(shell.name, subtitle = shell.path, onClick = {
                            dismiss()
                            actions.onCreate(shell.path)
                        })
                    }
                }
            } else {
                if (writable) DshSettingsSection {
                    DshSettingsRow(s.botsTerminalShowKeyboard, Modifier.testTag("terminal-menu-keyboard"),
                        onClick = { dismiss(); input(false) })
                    DshSettingsRow(s.commonPaste, Modifier.testTag("terminal-menu-paste"),
                        onClick = { dismiss(); input(true) })
                }
                DshSettingsSection {
                    DshSettingsRow(s.commonRename, Modifier.testTag("terminal-menu-rename"),
                        enabled = tab.info != null, onClick = { dismiss(); rename() })
                    DshSettingsRow(s.botsTerminalNew, Modifier.testTag("terminal-menu-shell"), onClick = {
                        shells = true
                        actions.onLoadShells()
                    })
                }
                DshSettingsSection {
                    DshSettingsRow(s.botsTerminalClose, Modifier.testTag("terminal-menu-close"),
                        danger = true, onClick = { dismiss(); close() })
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

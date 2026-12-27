package io.github.kouzakiumi.dsh_pocket.terminal

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.FeatureEmptyView
import io.github.kouzakiumi.dsh_pocket.core.design.FeatureKind
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*

@Immutable
data class TerminalScreenActions(
    val onBack: () -> Unit = {},
    val onReload: () -> Unit = {},
    val onSelect: (String) -> Unit = {},
    val onCreate: (shellPath: String?) -> Unit = {},
    val onLoadShells: () -> Unit = {},
    val onClose: (String) -> Unit = {},
    val onReconnect: () -> Unit = {},
    /** False when the input was not accepted; it then stays in the box. */
    val onInput: (String) -> Boolean = { false },
    val onPaste: (String) -> Boolean = { false },
    val onKey: (TerminalKey) -> Unit = {},
    val onResize: (columns: Int, rows: Int) -> Unit = { _, _ -> },
    val onFontSize: (Double) -> Unit = {},
)

object TerminalTags {
    const val Back = "terminal-back"
    const val New = "terminal-new"
    const val Close = "terminal-close"
    const val Surface = "terminal-surface"
    const val Input = "terminal-input"
    const val Send = "terminal-send"
    const val Keys = "terminal-keys"
    const val Ctrl = "terminal-ctrl"
    const val Alt = "terminal-alt"
    const val Copy = "terminal-copy"
    const val Paste = "terminal-paste"
    const val Review = "terminal-review"
    const val Confirm = "terminal-confirm"
    const val Direct = "terminal-direct"
    const val History = "terminal-history"
    const val Bottom = "terminal-bottom"
    const val Cursor = "terminal-cursor"
    fun tab(id: String) = "terminal-tab-$id"
    fun key(key: TerminalKey) = "terminal-key-${key.name}"
}

/** The stateless terminal page. */
@Composable
fun TerminalScreen(
    state: TerminalUiState,
    strings: L10n,
    actions: TerminalScreenActions,
    modifier: Modifier = Modifier,
) {
    var closing by remember { mutableStateOf<TerminalTab?>(null) }
    Column(
        modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .safeDrawingPadding(),
    ) {
        Header(state, strings, actions) { closing = state.current }
        if (state.tabs.isNotEmpty()) {
            LazyRow(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(state.tabs, key = { it.id }) { tab ->
                    FilterChip(
                        selected = tab.id == state.selected,
                        onClick = { actions.onSelect(tab.id) },
                        label = { Text(tab.title.ifEmpty { strings.botsTerminal }, maxLines = 1) },
                        modifier = Modifier.testTag(TerminalTags.tab(tab.id)),
                    )
                }
            }
        }
        HorizontalDivider()
        val tab = state.current
        when {
            state.unsupported -> FeatureEmptyView(FeatureKind.terminal, strings.botsTerminalUnsupported,
                Modifier.verticalScroll(rememberScrollState()).padding(vertical = 24.dp),
                message = strings.botsTerminalSupportedHosts)
            state.loading -> Notice(strings.botsTerminalOpening)
            state.failure != null && state.tabs.isEmpty() ->
                Notice(failureText(state.failure, strings), action = strings.commonRetry to actions.onReload)
            tab == null -> FeatureEmptyView(
                FeatureKind.terminal, strings.botsTerminalNone,
                Modifier.verticalScroll(rememberScrollState()).padding(vertical = 24.dp),
                action = strings.botsTerminalNew to { actions.onCreate(null) },
            )
            else -> {
                Status(tab, strings, actions)
                key(tab.id, state.generation, tab.writable) {
                    TerminalWorkspace(state, tab, strings, actions)
                }
            }
        }
    }
    closing?.let { tab ->
        AlertDialog(
            onDismissRequest = { closing = null },
            title = { Text(strings.botsTerminalCloseNamed(tab.title.ifEmpty { strings.botsTerminal })) },
            text = { Text(strings.botsTerminalCloseBody) },
            confirmButton = {
                TextButton({
                    closing = null
                    actions.onClose(tab.id)
                }) { Text(strings.botsTerminalClose) }
            },
            dismissButton = { TextButton({ closing = null }) { Text(strings.commonCancel) } },
        )
    }
}

@Composable
private fun Header(state: TerminalUiState, strings: L10n, actions: TerminalScreenActions, onClose: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextButton(actions.onBack, Modifier.testTag(TerminalTags.Back)) { Text(strings.commonBack) }
        Text(
            strings.botsTerminal,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.titleMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (!state.unsupported && !state.loading) {
            Box {
                TextButton(
                    {
                        menu = true
                        actions.onLoadShells()
                    },
                    Modifier.testTag(TerminalTags.New),
                ) { Text(strings.botsTerminalNew) }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    when {
                        state.loadingShells -> CircularProgressIndicator(Modifier.padding(16.dp))
                        state.shellsFailed -> DropdownMenuItem(
                            text = { Text(strings.botsTerminalShellFailed + " · " + strings.commonRetry) },
                            onClick = actions.onLoadShells,
                        )
                        state.shells.isEmpty() -> DropdownMenuItem(
                            text = { Text(strings.botsTerminalDefaultShell) },
                            onClick = { menu = false; actions.onCreate(null) },
                        )
                        else -> {
                            for (shell in state.shells) {
                                DropdownMenuItem(
                                    text = {
                                        Column {
                                            Text(shell.name)
                                            Text(shell.path, style = MaterialTheme.typography.bodySmall)
                                        }
                                    },
                                    onClick = { menu = false; actions.onCreate(shell.path) },
                                )
                            }
                        }
                    }
                }
            }
        }
        if (state.current != null) {
            TextButton(onClose, Modifier.testTag(TerminalTags.Close)) { Text(strings.commonClose) }
        }
    }
}

private fun failureText(failure: TerminalFailure?, strings: L10n): String = when (failure) {
    TerminalFailure.LIMIT -> strings.stateTerminalLimit
    TerminalFailure.START -> strings.stateTerminalStartFailed
    TerminalFailure.DISABLED -> strings.stateTerminalDisabledOnHost
    TerminalFailure.OFFLINE, null -> strings.botsTerminalDisconnected
}

@Composable
private fun Notice(title: String, detail: String? = null, action: Pair<String, () -> Unit>? = null) {
    Column(
        Modifier.fillMaxWidth().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(title, style = MaterialTheme.typography.titleSmall)
        if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall)
        if (action != null) TextButton(action.second) { Text(action.first) }
    }
}

@Composable
private fun Status(tab: TerminalTab, strings: L10n, actions: TerminalScreenActions) {
    val reconnect = strings.botsTerminalReconnect to actions.onReconnect
    val (text, action) = when (tab.phase) {
        TerminalPhase.STARTING -> strings.botsTerminalStarting to null
        TerminalPhase.CONNECTING -> strings.botsTerminalConnecting to null
        TerminalPhase.DISCONNECTED ->
            (tab.failure?.let { failureText(it, strings) } ?: strings.botsTerminalDisconnected) to reconnect
        TerminalPhase.MISSING -> strings.botsTerminalGone to null
        TerminalPhase.FAILED -> failureText(tab.failure, strings) to (strings.commonRetry to actions.onReconnect)
        TerminalPhase.ENDED -> {
            val code = tab.info?.exitCode
            (if (code == null) strings.botsTerminalEnded else strings.botsTerminalExitCode(code.toLong())) to null
        }
        TerminalPhase.LIVE -> when {
            !tab.writable -> strings.botsTerminalOtherDevice to (strings.botsTerminalTakeOver to actions.onReconnect)
            tab.info?.agentControlled == true -> strings.terminalAgentControl to null
            else -> return
        }
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f).padding(vertical = 6.dp), style = MaterialTheme.typography.bodySmall)
        if (action != null) TextButton(action.second) { Text(action.first) }
    }
}

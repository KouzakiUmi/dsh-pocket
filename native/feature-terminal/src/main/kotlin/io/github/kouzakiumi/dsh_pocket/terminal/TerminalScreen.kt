package io.github.kouzakiumi.dsh_pocket.terminal

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Surface
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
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
import io.github.kouzakiumi.dsh_pocket.core.design.DshConfirmDialog
import io.github.kouzakiumi.dsh_pocket.core.design.DshGlyph
import io.github.kouzakiumi.dsh_pocket.core.design.DshIcons
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.design.FeatureEmptyView
import io.github.kouzakiumi.dsh_pocket.core.design.FeatureKind
import io.github.kouzakiumi.dsh_pocket.core.design.LocalDshBackdropOverlay
import io.github.kouzakiumi.dsh_pocket.core.design.dshBackdrop
import io.github.kouzakiumi.dsh_pocket.core.design.dshGlassSurface
import androidx.compose.material3.Icon
import androidx.compose.foundation.layout.size
import androidx.compose.ui.graphics.Color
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
    val onRename: suspend (String, String) -> Boolean = { _, _ -> false },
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
    const val DirectMode = "terminal-direct-mode"
    const val SelectionStart = "terminal-selection-start"
    const val SelectionEnd = "terminal-selection-end"
    const val History = "terminal-history"
    const val Bottom = "terminal-bottom"
    const val Cursor = "terminal-cursor"
    fun tab(id: String) = "terminal-tab-$id"
    fun key(key: TerminalKey) = "terminal-key-${key.name}"
}

/** The stateless terminal page. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TerminalScreen(
    state: TerminalUiState,
    strings: L10n,
    actions: TerminalScreenActions,
    modifier: Modifier = Modifier,
) {
    var closing by remember { mutableStateOf<TerminalTab?>(null) }
    var menu by remember { mutableStateOf<TerminalTab?>(null) }
    var editing by remember { mutableStateOf<TerminalTab?>(null) }
    var input by remember(state.generation, state.selected) { mutableStateOf<TabInput?>(null) }
    Box(modifier.fillMaxSize().dshBackdrop()) {
        LocalDshBackdropOverlay.current?.invoke()
        Column(
            Modifier
                .fillMaxSize()
                .safeDrawingPadding(),
        ) {
        Header(state, strings, actions, onMore = { menu = state.current }, onClose = { closing = state.current })
        if (state.tabs.isNotEmpty()) {
            LazyRow(Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(state.tabs, key = { it.id }) { tab ->
                    val active = tab.id == state.selected
                    val scheme = MaterialTheme.colorScheme
                    Surface(shape = CircleShape,
                        color = if (active) scheme.onSurface else scheme.surfaceContainerHigh,
                        contentColor = if (active) scheme.surface else scheme.onSurfaceVariant) {
                        Text(tab.title.ifEmpty { strings.botsTerminal },
                            Modifier.testTag(TerminalTags.tab(tab.id)).semantics { selected = active }
                                .combinedClickable(onClick = { actions.onSelect(tab.id) },
                                onLongClickLabel = strings.commonMore, onLongClick = { menu = tab })
                                .padding(horizontal = 14.dp, vertical = 8.dp).widthIn(max = 140.dp),
                            maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge)
                    }
                }
                item { AddTerminalButton(strings) { actions.onCreate(null) } }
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
                    TerminalWorkspace(state, tab, strings, actions, input) { input = null }
                }
            }
        }
        }
    }
    menu?.let { target ->
        val tab = state.tabs.singleOrNull { it.id == target.id }
        if (tab != null) TerminalTabMenu(tab, state, strings, actions,
            input = { paste -> input = TabInput(tab.id, state.generation, paste) },
            rename = { editing = tab }, close = { closing = tab }, dismiss = { menu = null })
    }
    editing?.let { tab ->
        if (state.tabs.any { it.id == tab.id }) RenameTerminal(tab, strings, actions.onRename) { editing = null }
    }
    closing?.takeIf { candidate -> state.tabs.any { it.id == candidate.id } }?.let { tab ->
        DshConfirmDialog(
            title = strings.botsTerminalCloseNamed(tab.title.ifEmpty { strings.botsTerminal }),
            message = strings.botsTerminalCloseBody,
            confirmLabel = strings.botsTerminalClose,
            dismissLabel = strings.commonCancel,
            destructive = true,
            onConfirm = {
                closing = null
                actions.onClose(tab.id)
            },
            onDismiss = { closing = null },
        )
    }
}

@Composable
private fun Header(
    state: TerminalUiState, strings: L10n, actions: TerminalScreenActions, onMore: () -> Unit, onClose: () -> Unit,
) {
    val pill = DshThemeTokens.style.pillShape(40f)
    val chrome = DshThemeTokens.surfaces.chrome
    @Composable fun roundAction(tag: String, label: String, icon: @Composable () -> Unit, onClick: () -> Unit) {
        Surface(
            onClick = onClick,
            shape = pill,
            color = Color.Transparent,
            modifier = Modifier.size(40.dp).dshGlassSurface(pill, chrome).testTag(tag),
        ) {
            Box(contentAlignment = Alignment.Center) { icon() }
        }
    }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        roundAction(TerminalTags.Back, strings.commonBack, {
            Icon(DshIcons.ArrowBack, strings.commonBack, modifier = Modifier.size(20.dp))
        }, actions.onBack)
        Column(Modifier.weight(1f)) {
            Text(strings.botsTerminal, style = MaterialTheme.typography.titleMedium,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            val subtitle = terminalDescription(state, strings)
            if (subtitle.isNotEmpty()) Text(subtitle, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (state.current != null) {
            roundAction("terminal-more", strings.commonMore, {
                DshGlyph(0xe004, strings.commonMore, size = 20)
            }, onMore)
            roundAction(TerminalTags.Close, strings.commonClose, {
                Icon(DshIcons.Close, strings.commonClose, modifier = Modifier.size(20.dp))
            }, onClose)
        } else if (!state.unsupported && !state.loading) {
            AddTerminalButton(strings) { actions.onCreate(null) }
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
    Surface(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        shape = DshThemeTokens.style.cardShape(),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 12.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(text, Modifier.weight(1f).padding(vertical = 4.dp), style = MaterialTheme.typography.bodySmall)
            if (action != null) TextButton(action.second) { Text(action.first) }
        }
    }
}

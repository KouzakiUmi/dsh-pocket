package io.github.kouzakiumi.dsh_pocket.terminal

import android.content.ClipboardManager
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
)

object TerminalTags {
    const val Back = "terminal-back"
    const val New = "terminal-new"
    const val Close = "terminal-close"
    const val Surface = "terminal-surface"
    const val Input = "terminal-input"
    const val Send = "terminal-send"
    fun tab(id: String) = "terminal-tab-$id"
    fun key(key: TerminalKey) = "terminal-key-${key.name}"
}

private val Background = Color(0xFF16181D)
private val Foreground = Color(0xFFE6E9F0)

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
            state.unsupported -> Notice(strings.botsTerminalUnsupported, strings.botsTerminalSupportedHosts)
            state.loading -> Notice(strings.botsTerminalOpening)
            state.failure != null && state.tabs.isEmpty() ->
                Notice(failureText(state.failure, strings), action = strings.commonRetry to actions.onReload)
            tab == null -> Notice(
                strings.botsTerminalNone,
                action = strings.botsTerminalNew to { actions.onCreate(null) },
            )
            else -> {
                Status(tab, strings, actions)
                Surface(state, actions, Modifier.weight(1f).fillMaxWidth())
                InputBar(tab, strings, actions)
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
                    DropdownMenuItem(
                        text = { Text(strings.botsTerminalDefaultShell) },
                        onClick = {
                            menu = false
                            actions.onCreate(null)
                        },
                    )
                    for (shell in state.shells) {
                        DropdownMenuItem(
                            text = { Text(shell.name) },
                            onClick = {
                                menu = false
                                actions.onCreate(shell.path)
                            },
                        )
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

private val Palette = longArrayOf(
    0xFF2E3440, 0xFFE06C75, 0xFF98C379, 0xFFE5C07B, 0xFF61AFEF, 0xFFC678DD, 0xFF56B6C2, 0xFFD0D4DC,
    0xFF636D83, 0xFFFF7A85, 0xFFB5E890, 0xFFFFD68A, 0xFF7CC5FF, 0xFFE293F7, 0xFF73D5E2, 0xFFFFFFFF,
)

/** xterm's 256 colours, or a 24-bit value. */
internal fun terminalColor(value: Int, fallback: Color): Color = when {
    value < 0 -> fallback
    value >= TermStyle.RGB -> Color(0xFF000000L or (value - TermStyle.RGB).toLong())
    value < 16 -> Color(Palette[value])
    value < 232 -> {
        val index = value - 16
        fun channel(step: Int) = if (step == 0) 0 else 55 + step * 40
        Color(channel(index / 36), channel(index / 6 % 6), channel(index % 6))
    }
    else -> (8 + (value - 232) * 10).let { Color(it, it, it) }
}

private fun annotate(line: TermLine): AnnotatedString = buildAnnotatedString {
    for (run in line.runs) {
        val style = run.style
        var foreground = terminalColor(style.foreground, Foreground)
        var background = terminalColor(style.background, Color.Unspecified)
        if (style.inverse) {
            val swap = if (background == Color.Unspecified) Background else background
            background = foreground
            foreground = swap
        }
        if (style.dim) foreground = foreground.copy(alpha = 0.6f)
        withStyle(
            SpanStyle(
                color = foreground,
                background = background,
                fontWeight = if (style.bold) FontWeight.Bold else null,
                fontStyle = if (style.italic) FontStyle.Italic else null,
                textDecoration = if (style.underline) TextDecoration.Underline else null,
            ),
        ) { append(run.text) }
    }
}

@Composable
private fun Surface(state: TerminalUiState, actions: TerminalScreenActions, modifier: Modifier) {
    val style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 16.sp, color = Foreground)
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    BoxWithConstraints(modifier.background(Background).testTag(TerminalTags.Surface)) {
        val cell = remember(style, density) { measurer.measure("MMMMMMMMMM", style) }
        val columns = with(density) { ((maxWidth - 16.dp).toPx() / (cell.size.width / 10f)).toInt() }
        val rows = with(density) { (maxHeight.toPx() / cell.size.height).toInt() }
        LaunchedEffect(columns, rows, state.selected) { actions.onResize(columns, rows) }
        val list = rememberLazyListState()
        LaunchedEffect(state.lines) {
            // Follow the output unless the reader scrolled up.
            val last = list.layoutInfo.visibleItemsInfo.lastOrNull()?.index
            val atEnd = last == null || last >= list.layoutInfo.totalItemsCount - 3
            if (atEnd && state.lines.isNotEmpty()) list.scrollToItem(state.lines.lastIndex)
        }
        SelectionContainer {
            LazyColumn(
                Modifier.fillMaxSize().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp),
                state = list,
            ) {
                items(state.lines.size) { index ->
                    Text(annotate(state.lines[index]), style = style, softWrap = false, maxLines = 1)
                }
            }
        }
    }
}

private val KeyLabels = listOf(
    TerminalKey.ESCAPE to "Esc",
    TerminalKey.TAB to "Tab",
    TerminalKey.INTERRUPT to "Ctrl+C",
    TerminalKey.END_OF_INPUT to "Ctrl+D",
    TerminalKey.UP to "↑",
    TerminalKey.DOWN to "↓",
    TerminalKey.LEFT to "←",
    TerminalKey.RIGHT to "→",
    TerminalKey.BACKSPACE to "⌫",
    TerminalKey.ENTER to "⏎",
)

@Composable
private fun InputBar(tab: TerminalTab, strings: L10n, actions: TerminalScreenActions) {
    var draft by rememberSaveable(tab.id) { mutableStateOf("") }
    val context = LocalContext.current
    val enabled = tab.writable && tab.phase == TerminalPhase.LIVE
    // What was not accepted stays in the box; it is never sent later on its own.
    val send = { if (actions.onInput(draft + "\r")) draft = "" }
    LazyRow(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
        items(KeyLabels) { (key, label) ->
            TextButton({ actions.onKey(key) }, Modifier.testTag(TerminalTags.key(key)), enabled = enabled) {
                Text(label)
            }
        }
        item {
            TextButton(
                {
                    val clip = context.getSystemService(ClipboardManager::class.java)?.primaryClip
                    val text = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()
                    if (!text.isNullOrEmpty()) actions.onPaste(text)
                },
                enabled = enabled,
            ) { Text(strings.commonPaste) }
        }
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value = draft,
            onValueChange = { draft = it },
            modifier = Modifier.weight(1f).testTag(TerminalTags.Input),
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
            // Commands are not prose: no autocorrection or capitals.
            keyboardOptions = KeyboardOptions(
                autoCorrectEnabled = false,
                keyboardType = KeyboardType.Ascii,
                imeAction = ImeAction.Send,
            ),
            keyboardActions = KeyboardActions(onSend = { if (enabled) send() }),
        )
        TextButton(send, Modifier.testTag(TerminalTags.Send), enabled = enabled) { Text(strings.commonSend) }
    }
}

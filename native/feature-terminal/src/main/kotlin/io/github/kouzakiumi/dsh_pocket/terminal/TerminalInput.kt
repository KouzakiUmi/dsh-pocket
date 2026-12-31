package io.github.kouzakiumi.dsh_pocket.terminal

import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*

private data class PasteRequest(val text: String, val submitLine: Boolean)

// Gives the IME a preceding character to delete even when no local draft exists.
private val EmptyEditor = TextFieldValue(" ", selection = TextRange(1))

/** All input state lives under the selected attachment's key. Never persist a command or a paste. */
@Composable
internal fun ColumnScope.TerminalWorkspace(
    state: TerminalUiState,
    tab: TerminalTab,
    strings: L10n,
    actions: TerminalScreenActions,
    command: TabInput? = null,
    consumed: () -> Unit = {},
) {
    val enabled = tab.writable && tab.phase == TerminalPhase.LIVE
    val context = LocalContext.current
    val keyboard = LocalSoftwareKeyboardController.current
    val surfaceFocus = remember { FocusRequester() }
    val inputFocus = remember { FocusRequester() }
    var draft by remember { mutableStateOf("") }
    var direct by remember { mutableStateOf(false) }
    var editor by remember { mutableStateOf(EmptyEditor) }
    var ctrl by remember { mutableStateOf(false) }
    var alt by remember { mutableStateOf(false) }
    var review by remember { mutableStateOf<PasteRequest?>(null) }
    var selection by remember(state.alternate) { mutableStateOf<TerminalSelection?>(null) }

    BackHandler(enabled = selection != null) { selection = null }

    fun message(text: String) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
    fun consume(modifiers: KeyModifiers): KeyModifiers {
        val result = modifiers.copy(ctrl = ctrl || modifiers.ctrl, alt = alt || modifiers.alt)
        ctrl = false
        alt = false
        return result
    }

    fun copy() {
        val text = selection?.text() ?: terminalText(state.lines)
        if (text.isEmpty()) return
        try {
            val clipboard = checkNotNull(context.getSystemService(ClipboardManager::class.java))
            clipboard.setPrimaryClip(ClipData.newPlainText(strings.botsTerminal, text))
            selection = null
            message(strings.commonCopied)
        } catch (_: RuntimeException) {
            message(strings.commonFailedTryAgain)
        }
    }

    fun deliver(request: PasteRequest) {
        if (!enabled) return
        if (request.submitLine) {
            if (actions.onInput(safePasteText(request.text) + "\r")) draft = ""
        } else if (!actions.onPaste(request.text)) {
            message(strings.commonFailedTryAgain)
        }
    }

    fun request(text: String, submitLine: Boolean = false) {
        if (!enabled || review != null) return
        val pending = PasteRequest(text, submitLine)
        if (needsPasteReview(text)) review = pending else deliver(pending)
    }

    fun paste() {
        if (!enabled || editor.composition != null || review != null) return
        val text = try {
            val clip = context.getSystemService(ClipboardManager::class.java)?.primaryClip
            // Accept literal text only. Do not dereference a clipboard content URI.
            clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()
        } catch (_: RuntimeException) {
            message(strings.statePasteFailed)
            return
        }
        if (text.isNullOrEmpty()) message(strings.statePasteEmpty) else request(text)
    }

    fun typed(text: String, modifiers: KeyModifiers) {
        if (!enabled || review != null || text.isEmpty()) return
        if (needsPasteReview(text)) {
            request(text)
            return
        }
        actions.onInput(consume(modifiers).encode(text))
    }

    fun press(key: TerminalKey, modifiers: KeyModifiers) {
        if (!enabled || review != null) return
        // A row key follows the current composition (for example, a completion with Tab).
        if (direct && editor.composition != null) {
            val pending = editor.text.removePrefix(" ")
            editor = EmptyEditor
            if (needsPasteReview(pending)) {
                request(pending)
                return
            }
            if (pending.isNotEmpty() && !actions.onInput(pending)) return
        }
        val active = consume(modifiers)
        if (active.any) actions.onInput(key.encode(false, active)) else actions.onKey(key)
    }

    fun hardware(editing: Boolean) = Modifier.onPreviewKeyEvent {
        handleTerminalHardware(
            it.nativeKeyEvent,
            editing,
            key = ::press,
            text = ::typed,
            copy = ::copy,
            paste = ::paste,
            submit = { request(draft, submitLine = true) },
        )
    }

    fun showKeyboard() {
        if (!enabled) return
        if (!direct) direct = true else {
            inputFocus.requestFocus()
            keyboard?.show()
        }
    }

    fun editLine() {
        if (editor.composition != null) draft += editor.text.removePrefix(" ")
        editor = EmptyEditor
        ctrl = false
        alt = false
        direct = false
    }

    LaunchedEffect(command) {
        if (command != null) {
            consumed()
            if (enabled && command.id == tab.id && command.generation == state.generation) {
                if (command.paste) paste() else showKeyboard()
            }
        }
    }
    LaunchedEffect(direct) {
        if (direct) {
            inputFocus.requestFocus()
            keyboard?.show()
        } else {
            surfaceFocus.requestFocus()
        }
    }
    val history = key(state.alternate) { rememberLazyListState() }
    val theme = DshThemeTokens.style
    val base = MaterialTheme.typography.bodyMedium
    val style = remember(theme, base) { theme.codeTextStyle(base, applyScale = false) }
    TerminalDisplay(
        state, history, style.fontFamily, strings, actions, selection,
        onSelection = { selection = it },
        onCopy = ::copy,
        onTap = { if (selection != null) selection = null else showKeyboard() },
        modifier = Modifier.weight(1f).fillMaxWidth().focusRequester(surfaceFocus).then(hardware(false)).focusable(),
    )
    if (enabled && selection == null) key(history) { TerminalLoginBar(history, state.lines, strings) }
    TerminalKeyBar(
        strings, enabled, ctrl, alt,
        onCtrl = { ctrl = !ctrl },
        onAlt = { alt = !alt },
        onKey = { press(it, KeyModifiers()) },
        onCopy = ::copy,
        onPaste = ::paste,
        direct = direct,
        selecting = selection != null,
        onMode = { if (direct) editLine() else showKeyboard() },
    )
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        val options = KeyboardOptions(
            autoCorrectEnabled = false,
            keyboardType = KeyboardType.Text,
            imeAction = ImeAction.Send,
        )
        if (direct) {
            OutlinedTextField(
                value = editor,
                onValueChange = { value ->
                    if (value.composition != null) {
                        editor = value
                    } else {
                        editor = EmptyEditor
                        if (value.text.isEmpty()) press(TerminalKey.BACKSPACE, KeyModifiers())
                        else typed(value.text.removePrefix(" "), KeyModifiers())
                    }
                },
                modifier = Modifier.weight(1f).testTag(TerminalTags.Direct).focusRequester(inputFocus)
                    .then(hardware(false)),
                label = { Text(strings.terminalDirectHint) },
                enabled = enabled,
                singleLine = true,
                textStyle = style,
                keyboardOptions = options,
                keyboardActions = KeyboardActions(onSend = { press(TerminalKey.ENTER, KeyModifiers()) }),
            )
            TextButton(::editLine) { Text(strings.terminalLineMode) }
        } else {
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                modifier = Modifier.weight(1f).testTag(TerminalTags.Input).then(hardware(true)),
                enabled = enabled,
                singleLine = true,
                textStyle = style,
                keyboardOptions = options,
                keyboardActions = KeyboardActions(onSend = { request(draft, submitLine = true) }),
            )
            TextButton(
                { request(draft, submitLine = true) },
                Modifier.testTag(TerminalTags.Send),
                enabled = enabled,
            ) { Text(strings.commonSend) }
        }
    }
    review?.let { pending ->
        AlertDialog(
            modifier = Modifier.testTag(TerminalTags.Review),
            onDismissRequest = { review = null },
            title = { Text("${strings.chatAlertWarning} · ${strings.terminalRunThere}") },
            text = {
                Text(
                    remember(pending) { pastePreview(pending.text) },
                    Modifier.heightIn(max = 240.dp).verticalScroll(rememberScrollState()),
                    style = style,
                )
            },
            confirmButton = {
                TextButton(
                    {
                        if (review === pending) {
                            review = null
                            deliver(pending)
                        }
                    },
                    Modifier.testTag(TerminalTags.Confirm),
                    enabled = enabled,
                ) { Text(if (pending.submitLine) strings.commonSend else strings.commonPaste) }
            },
            dismissButton = { TextButton({ review = null }) { Text(strings.commonCancel) } },
        )
    }
}

@Composable
private fun TerminalKeyBar(
    strings: L10n,
    enabled: Boolean,
    ctrl: Boolean,
    alt: Boolean,
    onCtrl: () -> Unit,
    onAlt: () -> Unit,
    onKey: (TerminalKey) -> Unit,
    onCopy: () -> Unit,
    onPaste: () -> Unit,
    direct: Boolean,
    selecting: Boolean,
    onMode: () -> Unit,
) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        FilterChip(direct, onMode, { Text(strings.terminalDirectMode, maxLines = 1) },
            Modifier.testTag(TerminalTags.DirectMode), enabled = enabled)
        Row(
            Modifier.weight(1f).testTag(TerminalTags.Keys).horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for (key in TerminalKey.entries) {
                if (key == TerminalKey.INTERRUPT) {
                    FilterChip(ctrl, onCtrl, { Text("Ctrl") }, Modifier.testTag(TerminalTags.Ctrl), enabled = enabled)
                    FilterChip(alt, onAlt, { Text("Alt") }, Modifier.testTag(TerminalTags.Alt), enabled = enabled)
                }
                if (key == TerminalKey.PIPE) {
                    TextButton(onPaste, Modifier.testTag(TerminalTags.Paste), enabled) { Text(strings.commonPaste) }
                    TextButton(onCopy, Modifier.testTag(TerminalTags.Copy)) { Text(if (selecting) strings.commonCopy else strings.chatCopyAll) }
                }
                val description = when (key) {
                    TerminalKey.ESCAPE -> strings.botsKeyEsc
                    TerminalKey.TAB -> strings.botsKeyTab
                    TerminalKey.LEFT -> strings.botsKeyLeft
                    TerminalKey.UP -> strings.botsKeyUp
                    TerminalKey.DOWN -> strings.botsKeyDown
                    TerminalKey.RIGHT -> strings.botsKeyRight
                    TerminalKey.PIPE -> strings.botsKeyPipe
                    TerminalKey.TILDE -> strings.botsKeyTilde
                    TerminalKey.SLASH -> strings.botsKeySlash
                    TerminalKey.DASH -> strings.botsKeyDash
                    else -> key.label
                }
                TextButton(
                    { onKey(key) },
                    Modifier.defaultMinSize(minWidth = 48.dp).testTag(TerminalTags.key(key)).semantics { contentDescription = description },
                    enabled = enabled,
                    contentPadding = PaddingValues(horizontal = 6.dp),
                ) { Text(key.label, maxLines = 1) }
            }
        }
    }
}

package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.chat.*
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsRow
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.settings.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

/** Never retain a field or a host across a change of conversation. */
internal class ExtensionEditor {
    var field by mutableStateOf<TextFieldState?>(null)

    fun insert(chat: Conversation, text: String) {
        val editor = field
        if (editor == null) {
            chat.draft += text
            chat.draftVersion++
        } else {
            editor.edit {
                val start = selection.min
                replace(start, selection.max, text)
                placeCursorBeforeCharAt(start + text.length)
            }
            chat.draft = editor.text.toString()
        }
    }
}

@Composable
internal fun WithChatExtensions(
    model: ChatHostModel, chat: Conversation?, strings: L10n, openPage: (String) -> Unit,
    reveal: () -> Unit, content: @Composable (ExtensionEditor) -> Unit,
) {
    val host = model.carrier ?: return
    val editor = remember(chat) { ExtensionEditor() }
    fun live() = chat === model.selection && model.owns(host)
    val extensions = if (chat == null) null else rememberConversationExtensions(
        host, chat.id, strings, ::live, model.managedLocal, remember(host) { model.pluginWeb(host) },
        model.safeMode, model.pluginPreferenceHost,
        onInsert = { if (live()) { reveal(); editor.insert(chat, it) } },
        onCommand = { if (live()) model.extensionCommand(chat, it, strings.chatCommandFailed) },
        onOpenPage = { if (live()) { reveal(); openPage(it) } },
    )
    val messages = extensions?.messageActions.orEmpty().map { action ->
        ChatMessageAction(action.label, action.source, action.key, action.busy) { id, text ->
            if (live()) action.invoke(message = text, messageId = id)
        }
    }
    val context = LocalContext.current
    var pendingLink by remember(host, chat) { mutableStateOf<android.net.Uri?>(null) }
    val invoke: (HostUiAction) -> Unit = { action ->
        if (live()) when (action.type) {
            "send" -> action.text?.let { text ->
                reveal()
                if (chat != null) editor.insert(chat, text)
                else model.newChat?.takeUnless { it.busy }?.field?.edit {
                    val start = selection.min
                    replace(start, selection.max, text)
                    placeCursorBeforeCharAt(start + text.length)
                }
            }
            "command" -> if (chat == null) model.error = strings.plugslotsNeedsChat
                else model.extensionCommand(chat, action.line, strings.chatCommandFailed)
            "open" -> action.page?.let { reveal(); openPage(it) }
            "link" -> pendingLink = action.url?.let(android.net.Uri::parse)
                ?.takeIf { it.scheme == "https" && !it.host.isNullOrBlank() && it.userInfo == null }
        }
    }
    pendingLink?.let { uri ->
        io.github.kouzakiumi.dsh_pocket.core.design.DshConfirmDialog(
            title = strings.viewAppOpenLink(uri.host.orEmpty()), message = uri.toString(),
            confirmLabel = strings.commonOpen, dismissLabel = strings.commonCancel,
            onDismiss = { pendingLink = null },
            onConfirm = {
                if (live() && pendingLink == uri) runCatching {
                    context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, uri)
                        .addCategory(android.content.Intent.CATEGORY_BROWSABLE))
                }.onFailure { model.error = strings.webBrowserUnavailable }
                pendingLink = null
            })
    }
    CompositionLocalProvider(LocalHostUiAction provides invoke, LocalConversationExtensions provides extensions,
        LocalChatMessageActions provides messages) {
        content(editor)
    }
}

@Composable
internal fun ComposerExtensions(chat: Conversation, strings: L10n, plugins: () -> Unit) {
    val extensions = LocalConversationExtensions.current
    extensions?.Strip()
    val ui = LocalHostUiConfig.current
    val invoke = LocalHostUiAction.current
    val custom = ui.quickActions.orEmpty()
    val actions = extensions?.composerActions.orEmpty()
    if (actions.isEmpty() && custom.isEmpty()) return
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (item in custom) {
            val action = item.action ?: continue
            SuggestionChip(onClick = { invoke?.invoke(action) }, enabled = invoke != null && !chat.busy,
                label = { Text(item.label, maxLines = 1, overflow = TextOverflow.Ellipsis) })
        }
        for (action in actions) key(action.key) {
            SuggestionChip(onClick = { action.invoke(draft = chat.draft) },
                enabled = !action.busy, modifier = Modifier.testTag(action.key),
                label = { Text(action.label, maxLines = 1, overflow = TextOverflow.Ellipsis) })
        }
        if (!ui.hides("pluginCapsule") && actions.isNotEmpty()) SuggestionChip(onClick = plugins, label = { Text(strings.hubPlugins) })
    }
}

@Composable
internal fun ComposerTools(chat: Conversation, current: () -> Boolean, close: () -> Unit) {
    LocalConversationExtensions.current?.composerTools?.forEach { action ->
        DshSettingsRow(action.label, Modifier.testTag(action.key), subtitle = action.source, showChevron = false,
            enabled = !action.busy && !chat.busy, onClick = {
                if (current()) { close(); action.invoke(draft = chat.draft) }
            })
    }
}

@Composable
internal fun SessionExtensionRows(
    model: ChatHostModel, id: String, strings: L10n, editable: () -> Boolean,
    destination: (String) -> Unit, dismiss: () -> Unit, parent: CoroutineScope,
) {
    val host = model.carrier ?: return
    fun live() = model.owns(host) && editable()
    fun activate(): Conversation? {
        if (!live()) return null
        model.open(id)
        return model.selection?.takeIf { it.id == id && model.owns(host) }
    }
    val extensions = rememberConversationExtensions(
        host, id, strings, ::live, model.managedLocal, remember(host) { model.pluginWeb(host) },
        model.safeMode, model.pluginPreferenceHost,
        onInsert = { text -> activate()?.let { ExtensionEditor().insert(it, text); dismiss() } },
        onCommand = { line ->
            activate()?.let { chat ->
                dismiss()
                parent.launch {
                    withTimeoutOrNull(15_000) {
                        chat.session.state.first { it.phase != io.github.kouzakiumi.dsh_pocket.nativeclient.NativeChatFrame.Phase.LOADING }
                    }
                    if (model.selection === chat && model.owns(host)) model.extensionCommand(chat, line, strings.chatCommandFailed)
                }
            }
        },
        onOpenPage = { page -> if (live()) { dismiss(); destination(page) } },
    )
    extensions?.sessionActions?.forEach { action ->
        DshSettingsRow(action.label, Modifier.testTag(action.key), subtitle = action.source, showChevron = false,
            enabled = !action.busy && live(), onClick = { if (live()) action.invoke() })
    }
}

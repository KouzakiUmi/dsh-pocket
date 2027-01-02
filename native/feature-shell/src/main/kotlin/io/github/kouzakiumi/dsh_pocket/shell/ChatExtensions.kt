package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.agent.AgentPluginPane
import io.github.kouzakiumi.dsh_pocket.chat.*
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsRow
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsSection
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.nativeclient.NativeChatFrame.Phase
import io.github.kouzakiumi.dsh_pocket.phoneui.Confirmation
import io.github.kouzakiumi.dsh_pocket.settings.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private fun TextFieldState.insertAtCursor(text: String) = edit {
    val start = selection.min
    replace(start, selection.max, text)
    placeCursorBeforeCharAt(start + text.length)
}

/** Never retain a field or a host across a change of conversation. */
internal class ExtensionEditor {
    var field by mutableStateOf<TextFieldState?>(null)

    fun insert(chat: Conversation, text: String) {
        val editor = field
        if (editor == null) {
            chat.draft += text
            chat.draftVersion++
        } else {
            editor.insertAtCursor(text)
            chat.draft = editor.text.toString()
        }
    }
}

/** The Agent socket may differ from the DSH socket that owns the Go plugin login. */
internal fun agentPluginPane(model: ChatHostModel, carrier: DshCarrier, strings: L10n): AgentPluginPane =
    { backend, sessionId, current ->
        val login = model.loginIdentity
        val grant = model.pluginEntryGrant
        val owner = model.pluginPreferenceHost
        fun live() = current() && model.owns(carrier) && model.loginIdentity === login &&
            model.pluginEntryGrant === grant && model.pluginPreferenceHost == owner &&
            !model.agentOnly && !model.safeMode && (model.managedLocal || model.hostKind == "ssh")
        if (login == null || grant == null || owner == null || !live()) null else key(login, grant, owner) {
            rememberAgentPluginPane(carrier, backend, sessionId, strings, ::live, model.managedLocal,
                rememberStablePluginWeb(model, carrier, grant), model.safeMode, owner)
        }
    }

@Composable
internal fun WithChatExtensions(
    model: ChatHostModel, chat: Conversation?, strings: L10n, openPage: (String) -> Unit,
    reveal: () -> Unit, content: @Composable (ExtensionEditor) -> Unit,
) {
    val host = model.carrier ?: return
    val grant = model.pluginEntryGrant
    val draft = if (chat == null) model.newChat else null
    val editor = remember(host, chat, draft) { ExtensionEditor() }
    fun dshVisible() = model.chatView?.engine?.selected == null || model.agentCarrier == null
    fun live() = model.pluginEntryGrant === grant && dshVisible() && chat === model.selection && model.owns(host) &&
        (chat != null || draft != null && model.newChat === draft)
    // The DSH selection survives an in-place engine switch. Its actions and streams must not.
    if (!dshVisible()) {
        content(editor)
        return
    }
    fun insert(text: String) {
        if (!live() || draft?.busy == true) return
        reveal()
        if (chat != null) editor.insert(chat, text) else draft?.field?.insertAtCursor(text)
    }
    fun command(line: String) {
        if (!live()) return
        if (chat == null) model.error = strings.plugslotsNeedsChat
        else model.extensionCommand(chat, line, strings.chatCommandFailed, ::live)
    }
    val extensions = if (grant == null) null else key(chat, draft, grant) {
        rememberConversationExtensions(
            host, chat?.id, strings, ::live, model.managedLocal,
            rememberStablePluginWeb(model, host, grant),
            model.safeMode, model.pluginPreferenceHost, onInsert = ::insert, onCommand = ::command,
            onOpenPage = { if (live()) { reveal(); openPage(it) } },
        )
    }
    val messages = extensions?.messageActions.orEmpty().map { action ->
        ChatMessageAction(action.label, action.source, action.key, action.busy) { id, text ->
            if (live()) action.invoke(message = text, messageId = id)
        }
    }
    val context = LocalContext.current
    var pendingLink by remember(host, chat, draft, grant) { mutableStateOf<android.net.Uri?>(null) }
    val invoke: (HostUiAction) -> Unit = { action ->
        if (live()) when (action.type) {
            "send" -> action.text?.let(::insert)
            "command" -> command(action.line)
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
        LocalChatModelOptions provides extensions?.modelOptions,
        LocalChatMessageActions provides messages) {
        content(editor)
    }
}

@Composable
internal fun ComposerExtensions(
    chat: Conversation?, strings: L10n, plugins: (() -> Unit)?,
    enabled: Boolean = chat?.busy == false,
    leading: (@Composable () -> Unit)? = null,
    draftActions: (@Composable () -> Unit)? = null,
    draft: () -> String = { chat?.draft.orEmpty() },
) {
    val extensions = LocalConversationExtensions.current
    extensions?.Strip()
    val ui = LocalHostUiConfig.current
    val invoke = LocalHostUiAction.current
    val custom = ui.quickActions.orEmpty().filter { chat != null || it.action?.type != "command" }
    val actions = extensions?.composerActions.orEmpty()
    if (leading == null && actions.isEmpty() && custom.isEmpty() && draftActions == null) return
    ChatComposerActions(leading = { leading?.invoke() }) {
        draftActions?.invoke()
        for (item in custom) {
            val action = item.action ?: continue
            ChatComposerAction(item.label, hostUiIcon(item.icon), enabled = invoke != null && enabled) {
                invoke?.invoke(action)
            }
        }
        for (action in actions) key(action.key) {
            ChatComposerAction(action.label, action.glyph, Modifier.testTag(action.key),
                enabled = enabled, busy = action.busy) { action.invoke(draft = draft()) }
        }
        if (plugins != null && !ui.hides("pluginCapsule") && actions.isNotEmpty()) {
            ChatComposerAction(strings.hubPlugins, 0xe0a0, onClick = plugins)
        }
    }
}

@Composable
internal fun composerTools(draft: () -> String): List<ChatAttachmentTool> {
    val tools = LocalConversationExtensions.current?.composerTools.orEmpty()
    val latest = rememberUpdatedState(tools)
    return tools.mapIndexed { index, action ->
        ChatAttachmentTool(action.key, action.label, action.glyph ?: 0xe0a0, enabled = !action.busy,
            available = { latest.value.getOrNull(index) === action && !action.busy }) {
            action.invoke(draft = draft())
        }
    }
}

@Composable
internal fun ComposerPhoneConfirmation(
    model: ChatHostModel, strings: L10n, current: () -> Boolean, open: () -> Unit,
) {
    if (model.safeMode) return
    val app = LocalContext.current.applicationContext as? StandaloneChatHost ?: return
    val service = remember(app) { app.phoneSettings() } ?: return
    val mode by produceState<Confirmation?>(null, service) {
        try {
            value = service.enabledConfirmation()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) { /* This optional row is absent without a verified phone status. */ }
    }
    val label = when (mode) {
        Confirmation.Ask -> strings.phoneConfirmAsk
        Confirmation.Task -> strings.phoneConfirmTask
        Confirmation.Always -> strings.phoneConfirmAlways
        null -> return
    }
    DshSettingsSection(Modifier.padding(start = 16.dp, end = 16.dp, top = 24.dp), title = strings.phoneControlTitle) {
        DshSettingsRow(strings.phoneConfirmTitle, Modifier.testTag("plus-phone-confirm"), value = label,
            onClick = { if (!model.safeMode && current()) open() })
    }
}

/** A long press can activate a different session. Do not execute after dismissal until its
 * own registration is ready, and never redirect the command to a replacement grant. */
internal suspend fun dispatchSessionPluginCommand(
    phases: Flow<Phase>, current: () -> Boolean, unavailable: () -> Unit, execute: () -> Unit,
) {
    if (!current()) return
    val phase = withTimeoutOrNull(15_000) { phases.first { it != Phase.LOADING } }
    if (!current()) return
    if (phase == Phase.READY) execute() else unavailable()
}

@Composable
internal fun SessionExtensionRows(
    model: ChatHostModel, id: String, strings: L10n, editable: () -> Boolean,
    destination: (String) -> Unit, dismiss: () -> Unit, parent: CoroutineScope,
) {
    val host = model.carrier ?: return
    val grant = model.pluginEntryGrant ?: return
    fun granted() = model.pluginEntryGrant === grant && model.owns(host) && !model.safeMode && !model.agentOnly
    if (!granted()) return
    fun live() = granted() && editable()
    fun activate(): Conversation? {
        if (!live()) return null
        model.open(id)
        return model.selection?.takeIf { it.id == id && granted() }
    }
    val extensions = rememberConversationExtensions(
        host, id, strings, ::live, model.managedLocal, rememberStablePluginWeb(model, host, grant),
        model.safeMode, model.pluginPreferenceHost,
        onInsert = { text -> activate()?.let { ExtensionEditor().insert(it, text); dismiss() } },
        onCommand = { line ->
            activate()?.let { chat ->
                dismiss()
                parent.launch {
                    fun current() = granted() && model.selection === chat &&
                        (model.chatView?.engine?.selected == null || model.agentCarrier == null)
                    dispatchSessionPluginCommand(chat.session.state.map { it.phase }, ::current,
                        unavailable = { model.error = strings.chatCommandFailed }) {
                        model.extensionCommand(chat, line, strings.chatCommandFailed, ::current)
                    }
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

package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.chat.*
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.settings.*
import kotlinx.coroutines.CancellationException

@Composable
internal fun ModelPickerButton(label: String, enabled: Boolean, onClick: () -> Unit) {
    TextButton(onClick, enabled = enabled, modifier = Modifier.testTag("chat-model-picker").widthIn(max = 180.dp),
        contentPadding = PaddingValues(horizontal = 6.dp)) {
        Text(label, Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis)
        ChatGlyph(0xe007, size = 14, color = LocalContentColor.current)
    }
}

@Composable
internal fun SlashChoices(query: String?, catalog: List<String>, enabled: Boolean, complete: (String) -> Unit) {
    if (query == null || query.any(Char::isWhitespace)) return
    val matches = (listOf("model", "new", "features", "terminal", "export") + catalog).distinct().filter { it.startsWith(query, ignoreCase = true) }
    if (matches.isNotEmpty()) LazyRow(Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 12.dp)) {
        items(matches, key = { it }) { command ->
            TextButton(onClick = { complete(command) }, enabled = enabled) { Text("/$command", maxLines = 1) }
        }
    }
}

private enum class Picker { Attachments, Model, Preset, Permission, Media }

@Composable
internal fun NewChatPage(
    model: ChatHostModel, draft: NewConversation, strings: L10n, ready: Boolean, images: ChatImageInput,
    drawer: (() -> Unit)?, onPanel: () -> Unit, onFeatures: () -> Unit, onHive: () -> Unit, onAgents: () -> Unit,
    workspaceTitle: String, onWorkspace: () -> Unit, onMediaSettings: () -> Unit,
) {
    val host = model.carrier ?: return
    val directory = model.chatDirectory ?: return
    val focus = remember(draft) { FocusRequester() }
    var picker by remember(draft) { mutableStateOf<Picker?>(null) }
    var call by remember(draft) { mutableStateOf(false) }
    var slash by remember(draft) { mutableStateOf<String?>(null) }
    fun current() = model.newChat === draft && model.selection == null && model.owns(host)
    fun insert(text: String) {
        if (!current() || draft.busy) return
        draft.field.setTextAndPlaceCursorAtEnd(text)
        focus.requestFocus()
    }
    val voice = rememberVoiceSession(
        strings, owner = draft, localCarrier = host.takeIf { model.managedLocal },
        remoteCarrier = host.takeIf { model.relayHost && !model.agentOnly },
        account = remember(host) { model.voiceAccount(host) }, current = ::current,
        onDraft = { text ->
            if (text.isNotBlank() && current() && !draft.busy) {
                val before = draft.field.text.toString().trimEnd()
                draft.field.setTextAndPlaceCursorAtEnd(if (before.isBlank()) text else "$before $text")
            }
        },
        onError = { if (current()) model.error = it },
    )
    if (call) VoiceCallDialog(strings, voice, strings.commonNewChat, null) { call = false }
    // The catalogues are independent. An older host may not implement either of them.
    LaunchedEffect(draft, ready, strings) {
        if (ready) try {
            val rows = newChatPresets(host, strings, ::current)
            if (current() && !draft.busy) draft.presets = rows
        } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { /* Host default */ }
    }
    LaunchedEffect(draft, ready, strings) {
        if (ready) try {
            val rows = newChatPermissions(host, strings, ::current)
            if (current() && !draft.busy) draft.permissions = rows
        } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { /* Host default */ }
    }
    val enabled = ready && !draft.busy
    val chooseModel: @Composable () -> Unit = {
        ModelPickerButton(draft.model?.model ?: strings.activityModel, enabled) { picker = Picker.Model }
    }
    Column(Modifier.fillMaxSize().imePadding()) {
        ChatTopBar(
            ChatScreenState(title = strings.commonNewChat, sessionReady = ready,
                subtitle = if (ready) strings.remoteConnected else strings.viewEmptyConnecting),
            strings, onOpenDrawer = drawer, menuTag = "open-session-list", onTitle = onPanel,
            onHive = onHive, modelPicker = chooseModel,
            onCall = if (voice.showCallButton && enabled) ({ call = true }) else null,
        )
        ChatWelcome(strings, ready, ::insert, Modifier.weight(1f)) {
            @Composable fun option(tag: String, icon: Int, name: String, text: String, open: () -> Unit) {
                TextButton(open, Modifier.widthIn(max = 156.dp).testTag(tag), enabled = enabled,
                    contentPadding = PaddingValues(horizontal = 8.dp)) {
                    ChatGlyph(icon, name, 16, LocalContentColor.current)
                    Spacer(Modifier.width(5.dp))
                    Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            option("new-chat-workspace", 0xe01c, strings.viewEmptySwitchWorkspace, workspaceTitle, onWorkspace)
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                if (model.agentCarrier?.allowsEndpoint("agentBackends/call") == true)
                    option("new-chat-engine", 0xe077, strings.agentBackendGroup, strings.agentBackendDsh, onAgents)
                val presets = draft.presets.orEmpty()
                if (presets.size > 1) (presets.firstOrNull { it.id == draft.effectivePreset() && it.enabled }
                    ?: presets.firstOrNull { it.isDefault && it.enabled })?.let {
                    option("new-chat-preset", 0xe03b, strings.featuresAgentPresets, it.title) { picker = Picker.Preset }
                }
                val permissions = draft.permissions.orEmpty()
                (draft.permission ?: permissions.firstOrNull { it.isDefault } ?: permissions.firstOrNull())?.let {
                    option("new-chat-permission", 0xe083, strings.featuresPermissions, it.title) { picker = Picker.Permission }
                }
            }
        }
        if (draft.generation == null) {
            SlashChoices(slash, emptyList(), enabled) { insert(slashCompletion(draft.field.text.toString(), it).text) }
        } else {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TextButton({ picker = Picker.Media }, enabled = enabled, modifier = Modifier.weight(1f)) {
                    Text(draft.generation?.summary(strings).orEmpty(), maxLines = 2)
                }
                TextButton({ draft.generation = null }, enabled = enabled) { Text(strings.mediaModeExit) }
            }
        }
        ChatComposer(draft.field, ChatComposerLabels.from(strings), onSend = {
            if (current() && enabled) {
                voice.cancel()
                val line = draft.field.text.toString().trim().takeIf { images.attachments.isEmpty() && draft.generation == null }
                when (line) {
                    "/" -> Unit
                    "/model" -> { draft.field.setTextAndPlaceCursorAtEnd(""); picker = Picker.Model }
                    "/new" -> draft.field.setTextAndPlaceCursorAtEnd("")
                    "/features" -> { draft.field.setTextAndPlaceCursorAtEnd(""); onFeatures() }
                    "/terminal", "/export" -> model.error = strings.chatOpenChatFirst
                    else -> model.submitFirst(draft, images, strings)
                }
            }
        }, onStop = {}, status = ChatComposerStatus(sessionReady = ready, sendAllowed = !images.busy, busy = draft.busy),
            attachments = images.attachments, onRemoveAttachment = images::remove,
            onPlus = { if (current() && !draft.busy) picker = Picker.Attachments }, onReceiveImages = images::receive,
            voice = ChatComposerVoice(ComposerVoiceState.valueOf(voice.phase.name),
                voice::start, voice::release, voice::stop, voice::cancel),
            focusRequester = focus, onSlashQuery = { slash = it }, footer = chooseModel)
    }
    when (picker) {
        Picker.Attachments -> ChatAttachmentSheet(strings, images, includeFiles = true, onDismiss = { picker = null },
            onGenerate = if (enabled && host.allowsEndpoint("settings/describe")) ({ picker = Picker.Media }) else null,
            current = { current() && !draft.busy && picker == Picker.Attachments })
        Picker.Media -> MediaGenerationSheet(host, strings,
            current = { current() && !draft.busy && picker == Picker.Media }, onClose = { picker = null },
            onSettings = { picker = null; if (current()) onMediaSettings() },
            onChoose = { if (current() && !draft.busy) draft.generation = it; picker = null })
        Picker.Model -> NewChatModelSheet(directory, draft.model, strings, { picker = null }) {
            if (current() && !draft.busy) draft.model = it
            picker = null
        }
        Picker.Preset, Picker.Permission -> {
            val preset = picker == Picker.Preset
            NewChatChoiceSheet(strings, if (preset) strings.viewNewChatPresetTitle else strings.viewNewChatPermissionTitle,
                if (preset) draft.presets.orEmpty() else draft.permissions.orEmpty(), { picker = null }) {
                if (current() && !draft.busy) {
                    if (preset) draft.preset = it else draft.permission = it
                }
                picker = null
            }
        }
        null -> Unit
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NewChatChoiceSheet(
    strings: L10n, title: String, rows: List<NewChatChoice>, dismiss: () -> Unit, select: (NewChatChoice) -> Unit,
) {
    var confirm by remember(rows) { mutableStateOf<NewChatChoice?>(null) }
    DshBottomSheet(onDismissRequest = dismiss, title = title, closeContentDescription = strings.commonClose) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            rows.forEach { choice ->
                Surface(onClick = { if (choice.hold) confirm = choice else select(choice) },
                    enabled = choice.enabled, color = MaterialTheme.colorScheme.surface) {
                    ListItem(headlineContent = { Text(choice.title) },
                        supportingContent = choice.detail?.let { { Text(it) } },
                        trailingContent = if (choice.isDefault) ({ Text(strings.viewNewChatDefault) }) else null)
                }
            }
        }
    }
    confirm?.let { choice ->
        DshHoldToConfirmDialog(title, listOfNotNull(choice.detail, strings.phoneUnlockHoldHint).joinToString("\n\n"),
            choice.title, choice.title, strings.commonCancel, onConfirm = { select(choice) },
            onDismiss = { confirm = null }, holdDurationMs = 1500L, confirmButtonTag = "permission-hold")
    }
}

package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.sp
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
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionActions
import io.github.kouzakiumi.dsh_pocket.settings.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred

private enum class Picker { Attachments, Model, Preset, Permission, Media }

@Composable
internal fun NewChatPage(
    model: ChatHostModel, draft: NewConversation, strings: L10n, ready: Boolean, images: ChatImageInput, hostLabel: String,
    drawer: (() -> Unit)?, onFeatures: () -> Unit, hive: @Composable () -> Unit, onAgents: () -> Unit,
    openCall: () -> Unit, openTerminal: () -> Unit, workspaceTitle: String?, onWorkspace: () -> Unit, onMediaSettings: () -> Unit,
    onPhoneConfirmation: () -> Unit, memberBack: (() -> Unit)? = null,
) {
    val host = model.carrier ?: return
    val directory = model.chatDirectory ?: return
    val focus = remember(draft) { FocusRequester() }
    var picker by remember(draft) { mutableStateOf<Picker?>(null) }
    val candidates = remember(draft) { ComposerPicker() }
    var slash by remember(draft) { mutableStateOf<String?>(null) }
    fun current() = model.newChat === draft && model.selection == null && model.owns(host)
    LaunchedEffect(draft, host) {
        snapshotFlow { draft.field.text.toString() }.collect { if (current()) model.scheduleDraft(draft) }
    }
    fun insert(text: String) {
        if (!current() || draft.busy) return
        draft.field.setTextAndPlaceCursorAtEnd(text)
        focus.requestFocus()
    }
    fun suggest(text: String) {
        if (!current() || draft.busy) return
        draft.field.setTextAndPlaceCursorAtEnd(mergeGuideText(draft.field.text.toString(), text))
        focus.requestFocus()
    }
    LaunchedEffect(draft, draft.repair, ready, host) {
        val repair = draft.repair ?: return@LaunchedEffect
        if (!ready) return@LaunchedEffect
        androidx.compose.runtime.withFrameNanos { }
        if (!current() || draft.busy || draft.repair !== repair) return@LaunchedEffect
        if (!repair.accepts(model.loginIdentity, model.managedLocal, model.safeMode)) {
            draft.repair = null
            return@LaunchedEffect
        }
        draft.generation = null
        draft.guideNote = null
        draft.field.setTextAndPlaceCursorAtEnd(mergeGuideText(draft.field.text.toString(), repair.text))
        focus.requestFocus()
        draft.repair = null
    }
    val assets = androidx.compose.ui.platform.LocalContext.current.assets
    LaunchedEffect(draft, draft.question, images, ready, host, strings) {
        val request = draft.question ?: return@LaunchedEffect
        if (!ready || !current() || draft.busy) return@LaunchedEffect
        val local = model.managedLocal
        val accepts = host.acceptsGuide()
        val prepared = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            request.prepare(strings, local, accepts) { path -> assets.open(path).use { it.readBytes() } }
        }
        if (!current() || draft.question !== request || draft.busy) return@LaunchedEffect
        val file = prepared.file
        val fill = if (file == null || host.acceptsGuide() && images.receiveMarkdown(file)) prepared
            else request.prepare(strings, false, false) { error("No guide available") }
        draft.generation = null
        draft.guideNote = fill.note
        draft.field.setTextAndPlaceCursorAtEnd(mergeGuideText(draft.field.text.toString(), fill.text))
        // Clearing the effect key cancels any outstanding frame wait.
        if (current()) focus.requestFocus()
        draft.question = null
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
    fun beginCall() {
        if (!current() || model.status != ChatHomeStatus.Ready || draft.busy) return
        voice.cancel()
        voice.stopReading()
        openCall()
    }
    fun runApp(name: String) {
        if (!current() || !enabled) return
        voice.cancel()
        insert("")
        when (name) {
            "model" -> picker = Picker.Model
            "features" -> onFeatures()
            "terminal" -> openTerminal()
            "export" -> model.error = strings.chatOpenChatFirst
        }
    }
    val commands = model.lastCommands(strings)
    val chooseModel: @Composable () -> Unit = {
        ModelPickerButton(draft.model, strings, enabled) { picker = Picker.Model }
    }
    Column(Modifier.fillMaxSize().chatBackdrop().imePadding(), horizontalAlignment = Alignment.CenterHorizontally) {
        val viewport = currentChatViewport()
        if (viewport.hideHeader) Spacer(Modifier.statusBarsPadding().padding(top = 8.dp))
        else ChatTopBar(
            ChatScreenState(title = strings.commonNewChat, sessionReady = ready,
                subtitle = if (ready) hostLabel else strings.viewEmptyConnecting),
            strings, onOpenDrawer = drawer, onNavigateBack = memberBack, menuTag = "open-session-list",
            headerActions = hive, modelPicker = if (enabled) chooseModel else null,
            compactModel = true,
            onCall = if (voice.showCallButton && enabled) ::beginCall else null,
        )
        ChatWelcome(strings, ready, ::suggest, Modifier.weight(1f)) {
            @Composable fun option(tag: String, icon: Int, name: String, text: String, open: () -> Unit) {
                val workspace = tag == "new-chat-workspace"
                val shape = if (workspace) DshThemeTokens.style.pillShape(36f) else DshShapeTokens.radiusSm
                val muted = MaterialTheme.colorScheme.onSurfaceVariant
                val material = if (workspace) Modifier.dshGlassSurface(shape, DshThemeTokens.surfaces.pill)
                    else Modifier.clip(shape)
                Row(Modifier.widthIn(max = if (workspace) 280.dp else 200.dp)
                    .heightIn(min = if (workspace) 36.dp else 32.dp).then(material)
                    .testTag(tag).clickable(enabled, role = Role.Button, onClickLabel = name, onClick = open)
                    .padding(horizontal = if (workspace) 13.dp else 8.dp, vertical = if (workspace) 6.dp else 4.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    ChatGlyph(icon, size = if (workspace) 16 else 14, color = muted)
                    Spacer(Modifier.width(if (workspace) 6.dp else 5.dp))
                    Text(text, Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        color = muted, style = if (workspace) MaterialTheme.typography.bodyMedium
                        else MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp))
                    Spacer(Modifier.width(2.dp))
                    ChatGlyph(0xe007, size = if (workspace) 18 else 14, color = DshThemeTokens.colors.textTertiary)
                }
            }
            if (workspaceTitle != null) {
                option("new-chat-workspace", 0xe01c, strings.viewEmptySwitchWorkspace,
                    strings.viewEmptyWorkspace(workspaceTitle), onWorkspace)
                Spacer(Modifier.height(8.dp))
            }
            val align = if (DshThemeTokens.style.emptyState.layout == ThemeEmptyLayout.editorial)
                Alignment.Start else Alignment.CenterHorizontally
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp, align)) {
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
                val view = model.chatView
                val folders = view?.folders?.layout?.folders.orEmpty()
                if (view != null && folders.isNotEmpty()) {
                    val selected = folders.firstOrNull { it.id == view.pendingFolder }
                    var choosing by remember(view, draft, enabled) { mutableStateOf(false) }
                    option("new-chat-folder", 0xe01c, strings.viewNewChatFolder,
                        selected?.let { strings.shellFolderLabel(it.name) } ?: strings.shellFolders) {
                        if (current() && !draft.busy) choosing = true
                    }
                    if (choosing) ChatMoveFolderSheet(strings, folders, setOf(selected?.id), enabled,
                        onDismiss = { choosing = false }) { folder ->
                        if (choosing && current() && model.chatView === view) model.chooseDraftFolder(draft, folder?.id)
                        choosing = false
                    }
                }
            }
        }
        if (draft.generation == null) {
            ComposerCandidates(candidates, model, null, draft.field, strings, slash, commands, enabled) { name ->
                if (commands.any { it.app && it.name == name }) runApp(name)
                else if (current() && images.attachments.isEmpty()) {
                    insert("/$name")
                    model.submitFirst(draft, images, strings)
                }
            }
        }
        ComposerExtensions(null, strings, plugins = null, enabled = enabled,
            leading = draft.generation?.let { selected ->
                {
                    Box(Modifier.padding(vertical = 2.dp)) {
                        ChatGenerateCapsule(
                            summary = selected.summary(strings),
                            video = selected.video,
                            strings = strings,
                            enabled = enabled,
                            onOpen = { picker = Picker.Media },
                            onExit = { draft.generation = null },
                        )
                    }
                }
            },
            draftActions = {
            NewChatDraftActions(model, draft, images, strings) {
                current() && picker == null && voice.phase == VoicePhase.Idle
            }
        }) { draft.field.text.toString() }
        draft.guideNote?.let { note ->
            if (draft.field.text.isNotBlank()) Text(note, Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            else SideEffect { draft.guideNote = null }
        }
        ChatComposer(draft.field, ChatComposerLabels.from(strings), onSend = {
            if (current() && enabled && !candidates.pick()) {
                voice.cancel()
                val line = draft.field.text.toString().trim().takeIf { images.attachments.isEmpty() && draft.generation == null }
                val command = line?.takeIf { it.startsWith("/") }?.let { resolveCommand(commands, it.drop(1)) }
                when {
                    line == "/" -> Unit
                    command?.app == true -> runApp(command.name)
                    else -> {
                        if (command != null) insert("/" + command.name + line.dropWhile { !it.isWhitespace() })
                        model.submitFirst(draft, images, strings)
                    }
                }
            }
        }, onStop = {}, status = ChatComposerStatus(sessionReady = ready, sendAllowed = !images.busy, busy = draft.busy),
            modifier = Modifier.widthIn(max = DshSpace.readingWidth)
                .padding(start = DshSpace.floatInset, end = DshSpace.floatInset, top = DshSpace.xs, bottom = DshSpace.sm),
            attachments = images.attachments, onRemoveAttachment = images::remove,
            onPlus = { if (current() && !draft.busy) picker = Picker.Attachments }, onReceiveImages = images::receive,
            voice = ChatComposerVoice(ComposerVoiceState.valueOf(voice.phase.name),
                voice::start, voice::release, voice::stop, voice::cancel, partial = voice.partial, holdToTalk = false),
            placeholder = draft.generation?.hint(strings, images.images.isNotEmpty()),
            onPreviewKey = candidates::key, onExpand = { candidates.expanded = it },
            focusRequester = focus, onSlashQuery = { slash = it }, footer = null)
    }
    when (picker) {
        Picker.Attachments -> ChatAttachmentSheet(strings, images, includeFiles = host.acceptsGuide(), onDismiss = { picker = null },
            onGenerate = if (enabled && host.allowsEndpoint("settings/describe")) ({ picker = Picker.Media }) else null,
            onCall = if (enabled) ::beginCall else null,
            pluginTools = composerTools { draft.field.text.toString() },
            tools = {
                ComposerPhoneConfirmation(model, strings, { current() && !draft.busy && picker == Picker.Attachments }) {
                    picker = null
                    onPhoneConfirmation()
                }
            },
            current = { current() && model.status == ChatHomeStatus.Ready && !draft.busy && picker == Picker.Attachments })
        Picker.Media -> MediaGenerationSheet(host, strings, initial = draft.generation,
            current = { current() && !draft.busy && picker == Picker.Media }, onClose = { picker = null },
            onSettings = { picker = null; if (current()) onMediaSettings() },
            onChoose = { if (current() && !draft.busy) draft.generation = it })
        Picker.Model -> NewChatModelSheet(directory, draft.model, strings, { picker = null }, autoDismiss = true) {
            if (current() && !draft.busy) draft.model = it
        }
        Picker.Preset, Picker.Permission -> {
            val preset = picker == Picker.Preset
            val choices = if (preset) draft.presets.orEmpty() else draft.permissions.orEmpty()
            val selectedId = if (preset) draft.effectivePreset()
                else (draft.permission ?: choices.firstOrNull { it.isDefault } ?: choices.firstOrNull())?.id
            NewChatChoiceSheet(strings, if (preset) strings.viewNewChatPresetTitle else strings.viewNewChatPermissionTitle,
                choices, selectedId, { picker = null }) {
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
    strings: L10n, title: String, rows: List<NewChatChoice>, selectedId: String?,
    dismiss: () -> Unit, select: (NewChatChoice) -> Unit,
) {
    var confirm by remember(rows) { mutableStateOf<NewChatChoice?>(null) }
    DshBottomSheet(onDismissRequest = dismiss, title = title, closeContentDescription = strings.commonClose) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            rows.forEach { choice ->
                val selected = selectedId != null && choice.id == selectedId
                Surface(onClick = { if (choice.hold) confirm = choice else select(choice) },
                    enabled = choice.enabled,
                    color = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                        else MaterialTheme.colorScheme.surface) {
                    ListItem(
                        headlineContent = { Text(choice.title) },
                        supportingContent = choice.detail?.let { { Text(it) } },
                        trailingContent = {
                            if (selected || choice.isDefault) Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                if (choice.isDefault) Text(strings.viewNewChatDefault)
                                if (selected) ChatGlyph(0xe02f, size = 16, color = MaterialTheme.colorScheme.primary)
                            }
                        },
                    )
                }
            }
        }
    }
    confirm?.let { choice ->
        ConfirmNewChatChoice(strings, title, choice, { select(choice) }, { confirm = null })
    }
}

@Composable
private fun ConfirmNewChatChoice(
    strings: L10n, title: String, choice: NewChatChoice, accept: () -> Unit, dismiss: () -> Unit,
) {
    DshHoldToConfirmDialog(title, listOfNotNull(choice.detail, strings.phoneUnlockHoldHint).joinToString("\n\n"),
        choice.title, choice.title, strings.commonCancel, onConfirm = accept,
        onDismiss = dismiss, holdDurationMs = 1500L, confirmButtonTag = "permission-hold")
}

internal class PendingPermission(val choice: NewChatChoice, val actions: SessionActions) {
    val accepted = CompletableDeferred<Boolean>()
}

@Composable
internal fun ConfirmRestoredPermission(strings: L10n, chat: Conversation, active: Boolean) {
    val request = chat.permissionRequest ?: return
    if (!active || !chat.owns(request.actions)) {
        SideEffect { request.accepted.complete(false) }
        return
    }
    DisposableEffect(request) { onDispose { request.accepted.complete(false) } }
    ConfirmNewChatChoice(strings, strings.featuresPermissions, request.choice,
        { request.accepted.complete(chat.owns(request.actions)) }, { request.accepted.complete(false) })
}

package io.github.kouzakiumi.dsh_pocket.agent

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import io.github.kouzakiumi.dsh_pocket.chat.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.ChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.ChatTranscript
import io.github.kouzakiumi.dsh_pocket.nativeclient.ModelSelection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/** The current child visit can confirm a selection before the parent's directory refreshes. */
val LocalChildPanelModel = compositionLocalOf<ModelSelection?> { null }

@Composable
internal fun ChildPromptScreen(
    carrier: DshCarrier, parent: String, member: TeamMember, strings: L10n,
    load: suspend () -> ChatTranscript?, onBack: () -> Unit, current: () -> Boolean, drafts: ChildDrafts? = null,
    quickPanelEnabled: Boolean = false,
    quickPanel: (@Composable (ChatPanelSlide) -> Unit)? = null,
) {
    if (member.mode != "continuable" || member.lead || member.phase != "active" ||
        !carrier.allowsEndpoint(CHILD_PROMPT) || !carrier.allowsEndpoint("session/list")) {
        key(TeamConnection(carrier), parent, member.id, member.mode) {
            ChildConversation(carrier, parent, member, strings, load, onBack, current,
                quickPanelEnabled = quickPanelEnabled, quickPanel = quickPanel)
        }
        return
    }
    val storage = remember(TeamConnection(carrier), drafts) { drafts ?: ChildDrafts() }
    DisposableEffect(storage) { onDispose { if (drafts == null) storage.close() } }
    key(TeamConnection(carrier), parent, member.id, storage) {
        ChildFollowScreen(carrier, parent, member, strings, onBack, current, storage,
            quickPanelEnabled = quickPanelEnabled, quickPanel = quickPanel)
    }
}

private enum class ChildConnection { Opening, Ready, Failed }

/** The editor belongs to this child. Only the subscription, grants and pending controls belong to
 * one link. Keep the same focused field and picker owner while the user reconnects. */
@Composable
private fun ChildFollowScreen(
    carrier: DshCarrier, parent: String, member: TeamMember, strings: L10n, onBack: () -> Unit,
    current: () -> Boolean, storage: ChildDrafts,
    quickPanelEnabled: Boolean = false,
    quickPanel: (@Composable (ChatPanelSlide) -> Unit)? = null,
) {
    val owner by rememberUpdatedState(current)
    var retry by remember { mutableIntStateOf(0) }
    val attempt = retry
    val visit = remember(attempt) { ChildVisit(carrier, parent, member.id) { attempt == retry && owner() } }
    var page by remember { mutableStateOf<ChildScreenState?>(null) }
    var connection by remember(visit) { mutableStateOf(ChildConnection.Opening) }
    val modelChange = remember(visit) { ChildModelChange() }
    val selection = remember(visit, member.selectedModel) { mutableStateOf(member.selectedModel) }
    DisposableEffect(visit) { onDispose { visit.retire() } }
    LaunchedEffect(visit) {
        try {
            check(owner())
            visit.watch().collect { next ->
                check(attempt == retry && owner())
                page = next
                connection = ChildConnection.Ready
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            visit.retire()
            connection = ChildConnection.Failed
        }
    }
    fun reconnect() {
        if (attempt != retry || !owner()) return
        visit.retire()
        retry++
    }
    fun leave() {
        if (!owner()) return
        visit.retire()
        onBack()
    }
    val slide = if (quickPanel != null) rememberChatPanelSlide(member.id, quickPanelEnabled) else null
    val content: @Composable () -> Unit = {
        Column(
            Modifier.fillMaxSize().chatBackdrop().navigationBarsPadding().imePadding()
                .then(if (slide != null) ChatPanelGesture(slide, quickPanelEnabled) else Modifier)
                .testTag("agent-team-conversation"),
        ) {
            val view = page.takeIf { owner() }
            val ready = connection == ChildConnection.Ready
            ChatTopBar(ChatScreenState(sessionKey = member.id, title = member.name,
                subtitle = if (view?.running == true) strings.commonRunning else strings.stateSubagent,
                sessionReady = ready, connection = when (connection) {
                    ChildConnection.Opening -> ChatConnectionState.Connecting
                    ChildConnection.Ready -> ChatConnectionState.Connected
                    ChildConnection.Failed -> ChatConnectionState.Disconnected
                }), strings, onNavigateBack = ::leave,
                onTitle = slide?.let { panel -> { panel.open() } },
                modelPicker = if (ready && view?.eligible == true && visit.canSelectModel) ({
                    key(visit) { ChildModelPicker(visit, carrier, member, strings, modelChange, selection) }
                }) else null)
            if (ready && modelChange.failed) {
                Text(strings.stateChatModelSwitchFailed, Modifier.padding(horizontal = 12.dp)
                    .testTag("child-model-failed"), color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall)
            }
            when (connection) {
                ChildConnection.Failed -> AgentReadError(strings.stateChatSyncInterrupted, strings, ::reconnect)
                ChildConnection.Opening -> LinearProgressIndicator(Modifier.fillMaxWidth())
                ChildConnection.Ready -> if (view?.eligible != true) {
                    AgentReadError(strings.stateChatSyncRequired, strings, ::reconnect)
                }
            }
            if (view != null) {
                ChildTimeline(strings, view.items, view.window.takeIf { ready }, load = visit::loadOlder)
            }
            if (view?.eligible == true) {
                val draft = remember(storage, parent, member.id) { storage.entry(parent, member.id) }
                CompositionLocalProvider(LocalViewModelStoreOwner provides draft) {
                    ChildEditorContent(visit, view, strings, draft, ready, modelChange)
                }
            }
        }
    }
    BackHandler(enabled = slide?.visible != true, onBack = ::leave)
    if (slide != null && quickPanel != null) {
        Box(Modifier.fillMaxSize()) {
            content()
            CompositionLocalProvider(LocalChildPanelModel provides selection.value) { quickPanel(slide) }
        }
    } else {
        content()
    }
}

private class ChildModelChange {
    var pending by mutableStateOf(false)
    var failed by mutableStateOf(false)
}

@Composable
private fun ChildModelPicker(
    visit: ChildVisit, carrier: DshCarrier, member: TeamMember, s: L10n, change: ChildModelChange,
    selection: MutableState<ModelSelection?>,
) {
    val scope = rememberCoroutineScope()
    val directory = remember(visit) { SessionDirectory.from(carrier) }
    var selected by selection
    var open by remember { mutableStateOf(false) }
    TextButton(onClick = { if (visit.canSelectModel && !change.pending) open = true },
        enabled = !change.pending,
        shape = io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens.style.pillShape(36f),
        modifier = Modifier.testTag("child-model-open")) {
        if (change.pending) {
            CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(6.dp))
        }
        Text(selected?.model ?: member.model ?: s.viewModelSelect, maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
    }
    if (open) NewChatModelSheet(directory, selected, s, onDismiss = { open = false }) { choice ->
        if (!open || change.pending || !visit.canSelectModel) return@NewChatModelSheet
        // The visit owns the receipt, so a slow read or write need not keep the modal over the editor.
        open = false
        change.pending = true
        change.failed = false
        scope.launch {
            try {
                selected = visit.selectModel(choice)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                if (visit.canSelectModel) change.failed = true
            } finally {
                change.pending = false
            }
        }
    }
}

@Composable
internal fun ColumnScope.ChildTimeline(
    strings: L10n, items: List<ChatItem>, window: ChildWindow?,
    timeline: ChatTimelineState = rememberChatTimelineState(), load: suspend (ChildWindow) -> Unit,
) {
    // Keep the request alive when its row scrolls offscreen. A button outside the list,
    // toggled by the first visible row, would resize the viewport that determines that row.
    val historyHeader: (@Composable () -> Unit)? = if (window == null) null else key(window.before) {
        val scope = rememberCoroutineScope()
        var loading by remember { mutableStateOf(false) }
        var failed by remember { mutableStateOf(false) }
        fun older() {
            if (loading) return
            loading = true
            failed = false
            scope.launch {
                try {
                    load(window)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    failed = true
                } finally {
                    loading = false
                }
            }
        }
        val content: @Composable () -> Unit = {
            Box(Modifier.fillMaxWidth().heightIn(min = 48.dp), contentAlignment = Alignment.Center) {
                when {
                    loading -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    failed -> AgentReadError(strings.stateChatHistoryFailed, strings, ::older)
                    else -> TextButton(::older, Modifier.testTag("child-history")) {
                        Text(strings.hubSessionLoadEarlier)
                    }
                }
            }
        }
        content
    }
    val context = LocalContext.current
    val uris = LocalUriHandler.current
    fun openWebPage(url: String) {
        if ((url.startsWith("https://") || url.startsWith("http://")) && ChatMarkdownParser.isSafeLinkUrl(url)) {
            runCatching { uris.openUri(url) }.onFailure {
                Toast.makeText(context, strings.stateLinkOpenFailed, Toast.LENGTH_SHORT).show()
            }
        }
    }
    Box(Modifier.fillMaxWidth().weight(1f)) {
        if (items.isEmpty()) Column {
            historyHeader?.invoke()
            Text(strings.chatTimelineChronicleEmpty, Modifier.padding(16.dp))
        } else ChatTimeline(items, remember(strings) { buildChatTimelineLabels(strings) }, state = timeline,
            diffOwner = timeline, historyHeader = historyHeader, onLink = ::openWebPage, onImage = ::openWebPage)
        if (!timeline.pinned) ChatJumpToBottom(timeline, strings, 0, Modifier.align(Alignment.BottomEnd))
    }
}

private class ChildSendChoice(
    val turn: AgentWorkId, val grant: Any, val text: String, val attachments: List<String>,
)

@Composable
private fun ChildEditorContent(
    visit: ChildVisit, page: ChildScreenState, s: L10n, entry: ChildDraft, ready: Boolean,
    modelChange: ChildModelChange,
) {
    val scope = rememberCoroutineScope()
    var request by remember(visit) { mutableStateOf<Job?>(null) }
    DisposableEffect(visit, ready) { onDispose { request?.cancel() } }
    val draft = entry.field
    val running = page.running
    DisposableEffect(entry) { onDispose { entry.save() } }
    LaunchedEffect(entry) {
        snapshotFlow { draft.text.toString() }.collectLatest {
            delay(300)
            entry.save()
        }
    }
    var error by remember(visit) { mutableStateOf<String?>(null) }
    var grant by remember(visit) { mutableStateOf<Any?>(null) }
    var sending by remember(visit) { mutableStateOf(false) }
    var picking by remember(visit) { mutableStateOf(false) }
    var mode by remember(visit) { mutableStateOf<ChildSendChoice?>(null) }
    val token = grant
    val live = ready && visit.live()
    val allowed = live && token != null
    val images = rememberChatImageInput(entry.id) { error = s.chatReadImageFailed }
    val pending = entry.pending
    val received = ready && pending != null && pending.requestId in page.received
    LaunchedEffect(pending, received) {
        if (received && pending != null) {
            entry.acknowledge(pending.requestId, images)
            error = null
        }
    }
    val busy = sending || images.busy || modelChange.pending
    val activeRunning by rememberUpdatedState(running)
    fun send(delivery: PromptMode?, expected: Any?, turn: AgentWorkId? = null) {
        if (!live || (delivery != null && expected == null) || grant !== expected || sending || modelChange.pending ||
            images.busy || !visit.live() || received || turn != null && !visit.ownsTurn(turn)) return
        val text = draft.text.toString()
        val ids = images.attachments.map { it.id }
        val input = delivery?.let {
            if (text.isBlank() && images.images.isEmpty()) return
            entry.prepare(it, images)
        }
        sending = true
        error = null
        request = scope.launch {
            try {
                val accepted = visit.submit(expected, input, dispatching = {
                    if (input != null) entry.dispatch(input, ids)
                }) {
                    grant === expected && (if (input != null) input.requestId != entry.lastReceived else activeRunning) &&
                        (turn == null || visit.ownsTurn(turn)) &&
                        !images.busy && draft.text.toString() == text &&
                        images.attachments.map { it.id } == ids
                }
                if (grant !== expected || !visit.live()) return@launch
                if (input != null && input.requestId == entry.lastReceived) return@launch
                if (!accepted) {
                    if (expected != null) grant = visit.toggle(expected)
                    error = s.stateChatSyncRequired
                } else if (input != null) {
                    entry.acknowledge(input.requestId, images)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (grant === expected && visit.live()) {
                    if (input != null && input.requestId == entry.lastReceived) return@launch
                    if (input != null && e is DshRemoteException) entry.rejected(input)
                    error = when {
                        input == null -> s.stateChatStopFailed
                        e is DshRemoteException || entry.pending !== input -> s.stateSendFailed
                        else -> null
                    }
                    if (expected != null && e is DshRemoteException &&
                        e.code in setOf("subagent/not-resumable", "subagent/parent-unavailable")) {
                        grant = visit.toggle(expected)
                    }
                }
            } finally {
                sending = false
            }
        }
    }
    if (picking && allowed) ChatAttachmentSheet(s, images, includeFiles = false, onDismiss = { picking = false },
        current = { picking && visit.live() && grant === token && !sending })
    val sendMenu = mode?.let { choice ->
        fun current() = mode === choice && allowed && !busy && activeRunning && grant === choice.grant &&
            visit.ownsTurn(choice.turn) && draft.text.toString() == choice.text &&
            images.attachments.map { it.id } == choice.attachments
        fun dismiss() { if (mode === choice) mode = null }
        fun select(delivery: PromptMode) {
            val valid = current()
            dismiss()
            if (valid) send(delivery, choice.grant, choice.turn)
        }
        if (!current()) {
            SideEffect { dismiss() }
            null
        } else ChatSendMenu(s, ::dismiss,
            onSteer = { select(PromptMode.STEER) }, onQueue = { select(PromptMode.QUEUE) })
    }
    (error ?: s.chatTimelineReceiptUnknown.takeIf { pending != null && !sending && !received })?.let {
        Text(it, Modifier.padding(horizontal = 12.dp), color = MaterialTheme.colorScheme.error)
    }
    FilterChip(selected = allowed, onClick = {
        if (visit.live() && grant === token && !sending) {
            picking = false
            mode = null
            grant = visit.toggle(token)
        }
    }, enabled = live && !sending, label = { Text(s.chatAllowSubagentMessages) },
        modifier = Modifier.padding(horizontal = 12.dp).widthIn(min = 140.dp, max = 190.dp)
            .semantics { selected = allowed }.testTag("child-grant"))
    ChatComposer(
        draft, remember(s) { ChatComposerLabels.from(s) },
        onSend = { send(if (activeRunning) PromptMode.STEER else PromptMode.QUEUE, token) },
        onStop = { if (activeRunning && visit.canStop) page.inputTurn?.let { send(null, token, it) } },
        status = ChatComposerStatus(connected = ready, sessionReady = ready, sendAllowed = allowed, busy = busy,
            running = live && running && visit.canStop),
        modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
        sendMenu = sendMenu,
        onSendOptions = if (allowed && running && !busy && page.inputTurn != null && token != null) ({
            if (grant === token && visit.ownsTurn(page.inputTurn)) {
                mode = ChildSendChoice(page.inputTurn, token, draft.text.toString(), images.attachments.map { it.id })
            }
        }) else null,
        onPlus = if (allowed && !sending && !images.busy) ({ picking = true }) else null,
        attachments = images.attachments, onRemoveAttachment = images::remove,
        onReceiveImages = if (allowed && !sending && !images.busy) images::receive else null,
    )
}

package io.github.kouzakiumi.dsh_pocket.agent

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

@Composable
internal fun ChildPreview(
    carrier: DshCarrier, parent: String, member: TeamMember, strings: L10n,
    load: suspend () -> ChatTranscript?, onBack: () -> Unit, current: () -> Boolean, drafts: ChildDrafts? = null,
) {
    if (member.mode != "continuable" || member.lead || member.phase != "active" ||
        !carrier.allowsEndpoint(CHILD_PROMPT) || !carrier.allowsEndpoint("session/list")) {
        key(TeamConnection(carrier), parent, member.id, member.mode) {
            ChildConversation(carrier, parent, member, strings, load, onBack, current)
        }
        return
    }
    val storage = remember(TeamConnection(carrier), drafts) { drafts ?: ChildDrafts() }
    DisposableEffect(storage) { onDispose { if (drafts == null) storage.close() } }
    val owner by rememberUpdatedState(current)
    var retry by remember { mutableIntStateOf(0) }
    key(TeamConnection(carrier), parent, member.id, storage, retry) {
        val visit = remember { ChildVisit(carrier, parent, member.id) { owner() } }
        var page by remember { mutableStateOf<ChildScreenState?>(null) }
        var failed by remember { mutableStateOf(false) }
        DisposableEffect(visit) { onDispose { visit.retire() } }
        LaunchedEffect(visit) {
            if (!owner()) {
                failed = true
                return@LaunchedEffect
            }
            try {
                visit.watch().collect { page = it }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                visit.retire()
                failed = true
            }
        }
        fun leave() {
            if (!owner()) return
            visit.retire()
            onBack()
        }
        BackHandler(onBack = ::leave)
        Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding().testTag("agent-team-conversation")) {
            AgentPanelBack(member.name, strings, ::leave)
            val view = page
            when {
                failed -> AgentReadError(strings.stateChatSyncInterrupted, strings) { if (owner()) retry++ }
                view == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                else -> {
                    ChildTimeline(strings, view.items, view.window, visit::loadOlder)
                    if (view.eligible) {
                        val draft = remember { storage.entry(parent, member.id) }
                        CompositionLocalProvider(LocalViewModelStoreOwner provides draft) {
                            ChildEditorContent(visit, view, strings, draft)
                        }
                    } else AgentReadError(strings.stateChatSyncRequired, strings) { if (owner()) retry++ }
                }
            }
        }
    }
}

@Composable
internal fun ColumnScope.ChildTimeline(
    strings: L10n, items: List<ChatItem>, window: ChildWindow?, load: suspend (ChildWindow) -> Unit,
) {
    val timeline = rememberChatTimelineState()
    val atStart by remember(timeline) { derivedStateOf { timeline.listState.firstVisibleItemIndex == 0 } }
    if (window != null) key(window.before) {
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
                    loading = false
                    failed = true
                }
            }
        }
        when {
            loading -> LinearProgressIndicator(Modifier.fillMaxWidth())
            failed -> AgentReadError(strings.stateChatHistoryFailed, strings, ::older)
            atStart -> TextButton(::older, Modifier.align(Alignment.CenterHorizontally).testTag("child-history")) {
                Text(strings.hubSessionLoadEarlier)
            }
        }
    }
    Box(Modifier.fillMaxWidth().weight(1f)) {
        if (items.isEmpty()) Text(strings.chatTimelineChronicleEmpty, Modifier.padding(16.dp))
        else ChatTimeline(items, remember(strings) { buildChatTimelineLabels(strings) }, state = timeline)
        if (!timeline.pinned) ChatJumpToBottom(timeline, strings, 0, Modifier.align(Alignment.BottomEnd))
    }
}

@Composable
private fun ChildEditorContent(visit: ChildVisit, page: ChildScreenState, s: L10n, entry: ChildDraft) {
    val scope = rememberCoroutineScope()
    val draft = entry.field
    val running = page.running
    DisposableEffect(entry) { onDispose { entry.save() } }
    LaunchedEffect(entry) {
        snapshotFlow { draft.text.toString() }.collectLatest {
            delay(300)
            entry.save()
        }
    }
    var error by remember { mutableStateOf<String?>(null) }
    var grant by remember { mutableStateOf<Any?>(null) }
    var sending by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf(false) }
    var mode by remember { mutableStateOf(false) }
    val token = grant
    val live = visit.live()
    val allowed = live && token != null
    val images = rememberChatImageInput(entry.id) { error = s.chatReadImageFailed }
    val pending = entry.pending
    val received = pending != null && pending.requestId in page.received
    LaunchedEffect(pending, received) {
        if (received && pending != null) {
            entry.acknowledge(pending.requestId, images)
            error = null
        }
    }
    val busy = sending || images.busy
    val activeRunning by rememberUpdatedState(running)
    fun send(delivery: PromptMode?, expected: Any?) {
        if ((delivery != null && expected == null) || grant !== expected || sending ||
            images.busy || !visit.live() || received) return
        val text = draft.text.toString()
        val ids = images.attachments.map { it.id }
        val input = delivery?.let {
            if (text.isBlank() && images.images.isEmpty()) return
            entry.prepare(it, images)
        }
        sending = true
        error = null
        scope.launch {
            try {
                val accepted = visit.submit(expected, input, dispatching = {
                    if (input != null) entry.dispatch(input, ids)
                }) {
                    grant === expected && (if (input != null) input.requestId != entry.lastReceived else activeRunning) &&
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
    LaunchedEffect(running) { if (!running) mode = false }
    if (picking && allowed) ChatAttachmentSheet(s, images, includeFiles = false, onDismiss = { picking = false },
        current = { picking && visit.live() && grant === token && !sending })
    if (mode && allowed && running) ChatSendModeSheet(s, onDismiss = { mode = false }, onSelect = { steer ->
        if (mode && activeRunning) {
            mode = false
            send(if (steer) PromptMode.STEER else PromptMode.QUEUE, token)
        }
    })
    (error ?: s.chatTimelineReceiptUnknown.takeIf { pending != null && !sending && !received })?.let {
        Text(it, Modifier.padding(horizontal = 12.dp), color = MaterialTheme.colorScheme.error)
    }
    FilterChip(selected = allowed, onClick = {
        if (visit.live() && grant === token && !sending) {
            picking = false
            mode = false
            grant = visit.toggle(token)
        }
    }, enabled = live && !sending, label = { Text(s.chatAllowSubagentMessages) },
        modifier = Modifier.padding(horizontal = 12.dp).widthIn(min = 140.dp, max = 190.dp)
            .semantics { selected = allowed }.testTag("child-grant"))
    ChatComposer(
        draft, remember(s) { ChatComposerLabels.from(s) },
        onSend = { send(if (activeRunning) PromptMode.STEER else PromptMode.QUEUE, token) },
        onStop = { if (activeRunning && visit.canStop) send(null, token) },
        status = ChatComposerStatus(sendAllowed = allowed, busy = busy,
            running = live && running && visit.canStop),
        modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
        onSendOptions = if (allowed && running && !busy) ({ mode = true }) else null,
        onPlus = if (allowed && !busy) ({ picking = true }) else null,
        attachments = images.attachments, onRemoveAttachment = images::remove,
        onReceiveImages = if (allowed && !busy) images::receive else null,
    )
}

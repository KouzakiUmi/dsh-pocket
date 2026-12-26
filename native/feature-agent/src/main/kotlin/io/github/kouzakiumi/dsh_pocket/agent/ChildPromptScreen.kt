package io.github.kouzakiumi.dsh_pocket.agent

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import io.github.kouzakiumi.dsh_pocket.chat.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.ChatItem
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun ChildPreview(
    carrier: DshCarrier, parent: String, member: TeamMember, strings: L10n,
    load: suspend () -> List<ChatItem>?, onBack: () -> Unit, current: () -> Boolean,
) {
    if (member.mode != "continuable" || member.lead || member.phase != "active" ||
        !carrier.allowsEndpoint(CHILD_PROMPT) || !carrier.allowsEndpoint("session/list")) {
        ChildConversation(member.name, strings, load, onBack, current)
        return
    }
    val owner by rememberUpdatedState(current)
    var retry by remember { mutableIntStateOf(0) }
    key(TeamConnection(carrier), parent, member.id, retry) {
        val visit = remember { ChildVisit(carrier, parent, member.id) { owner() } }
        var page by remember { mutableStateOf<ChildScreenState?>(null) }
        var failed by remember { mutableStateOf(false) }
        DisposableEffect(visit) { onDispose { visit.retire() } }
        LaunchedEffect(visit) {
            if (!owner()) return@LaunchedEffect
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
                    Box(Modifier.fillMaxWidth().weight(1f)) {
                        val timeline = rememberChatTimelineState()
                        if (view.items.isEmpty()) Text(strings.chatTimelineChronicleEmpty, Modifier.padding(16.dp))
                        else ChatTimeline(view.items, remember(strings) { buildChatTimelineLabels(strings) }, state = timeline)
                        if (!timeline.pinned) ChatJumpToBottom(timeline, strings, 0, Modifier.align(Alignment.BottomEnd))
                    }
                    if (view.eligible) ChildEditor(visit, view.running, strings)
                    else AgentReadError(strings.stateChatSyncRequired, strings) { if (owner()) retry++ }
                }
            }
        }
    }
}

/** The main editor remains mounted behind this view. Its image tray must not be replaced. */
private class ChildImages : ViewModelStoreOwner {
    override val viewModelStore = ViewModelStore()
    val id = UUID.randomUUID().toString()
}

@Composable
private fun ChildEditor(visit: ChildVisit, running: Boolean, s: L10n) {
    val owner = remember { ChildImages() }
    DisposableEffect(owner) { onDispose { owner.viewModelStore.clear() } }
    CompositionLocalProvider(LocalViewModelStoreOwner provides owner) {
        ChildEditorContent(visit, running, s, owner.id)
    }
}

@Composable
private fun ChildEditorContent(visit: ChildVisit, running: Boolean, s: L10n, id: String) {
    val scope = rememberCoroutineScope()
    val draft = remember { TextFieldState() }
    var error by remember { mutableStateOf<String?>(null) }
    var grant by remember { mutableStateOf<Any?>(null) }
    var sending by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf(false) }
    var mode by remember { mutableStateOf(false) }
    var uncertain by remember { mutableStateOf<ChildInput?>(null) }
    val token = grant
    val live = visit.live()
    val allowed = live && token != null
    val images = rememberChatImageInput(id) { error = s.chatReadImageFailed }
    val busy = sending || images.busy
    val activeRunning by rememberUpdatedState(running)
    fun send(delivery: PromptMode?, expected: Any?) {
        if (expected == null || grant !== expected || sending || images.busy || !visit.live()) return
        val text = draft.text.toString()
        val ids = images.attachments.map { it.id }
        val input = delivery?.let {
            if (text.isBlank() && images.images.isEmpty()) return
            uncertain?.takeIf { old -> old.text == text && old.images == images.images }
                ?: ChildInput(text, images.images, it)
        }
        sending = true
        error = null
        scope.launch {
            try {
                val accepted = visit.submit(expected, input) {
                    grant === expected && (input != null || activeRunning) && !images.busy && draft.text.toString() == text &&
                        images.attachments.map { it.id } == ids
                }
                if (grant !== expected || !visit.live()) return@launch
                if (!accepted) {
                    grant = visit.toggle(expected)
                    error = s.stateChatSyncRequired
                } else if (input != null) {
                    uncertain = null
                    if (draft.text.toString() == text) draft.clearText()
                    ids.forEach(images::remove)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (grant === expected && visit.live()) {
                    if (input != null) uncertain = input
                    error = when {
                        input == null -> s.stateChatStopFailed
                        e is DshRemoteException -> s.stateSendFailed
                        else -> s.chatTimelineReceiptUnknown
                    }
                    if (e is DshRemoteException && e.code in setOf("subagent/not-resumable", "subagent/parent-unavailable")) {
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
    error?.let { Text(it, Modifier.padding(horizontal = 12.dp), color = MaterialTheme.colorScheme.error) }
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
            running = allowed && running && visit.canStop),
        modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
        onSendOptions = if (allowed && running && !busy) ({ mode = true }) else null,
        onPlus = if (allowed && !busy) ({ picking = true }) else null,
        attachments = images.attachments, onRemoveAttachment = images::remove,
        onReceiveImages = if (allowed && !busy) images::receive else null,
    )
}

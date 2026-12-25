package io.github.kouzakiumi.dsh_pocket.hive

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.hiveAskFailed
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.remoteWorkspaceErrUnsupported
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * Connected Compose entry point driving [HiveRoomScreen] from one [DshCarrier] via
 * [HiveWatchClient] and [AgentSocketChannel.link].
 *
 * - Opens one live Hive watch per [carrier] and permanently cancels/closes it on dispose
 *   or carrier rotation.
 * - Refreshes feeds on lifecycle `ON_RESUME` without repeating user writes.
 * - Preserves per-room drafts across room switches and failed sends; clears only on success.
 */
@Composable
fun HiveRoute(
    carrier: DshCarrier,
    strings: L10n,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenMemberChat: ((HiveHostSession) -> Unit)? = null,
    disabledLocally: Set<String> = emptySet(),
) {
    val client = remember(carrier) { HiveWatchClient(carrier) }
    val host = client.view.collectAsState().value
    val watchError by client.error.collectAsState()
    val supported by client.supported.collectAsState()
    val connected by client.connected.collectAsState()
    val scope = rememberCoroutineScope()

    var selectedRoomId by remember(client, host.id) { mutableStateOf<String?>(null) }
    var activeTab by remember(client, host.id) { mutableStateOf(HiveRoomTab.Board) }
    var selectedCellId by remember(client, host.id) { mutableStateOf<String?>(null) }
    var selectedDeviceIndex by remember(client, host.id) { mutableStateOf<Int?>(null) }
    var actionError by remember(client, host.id) { mutableStateOf<String?>(null) }
    var work by remember(client, host.id) { mutableStateOf<HiveWorkTarget?>(null) }
    var sending by remember(client, host.id) { mutableStateOf(false) }
    val draftsByRoom = remember(client, host.id) { mutableStateMapOf<String, String>() }

    LaunchedEffect(client) {
        client.start()
    }
    DisposableEffect(client) {
        onDispose { client.closeAsync() }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, client) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                client.refresh()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val effectiveRoomId = selectedRoomId ?: host.rooms.keys.firstOrNull()
    val currentDraft = effectiveRoomId?.let { draftsByRoom[it] }.orEmpty()

    val writable = connected && supported == true && host.id.isNotBlank()
    val pending = remember(client, host.id) { mutableSetOf<List<String>>() }
    val answered = remember(client, host.id) { mutableSetOf<Pair<String, HiveHostAsk>>() }
    LaunchedEffect(host) {
        if (selectedRoomId == null) selectedRoomId = host.rooms.keys.firstOrNull()
        answered.retainAll(host.sessions.flatMap { session -> session.asks.map { session.key to it } }.toSet())
    }

    fun runAction(id: List<String>, block: suspend () -> Unit) {
        if (!writable || !pending.add(id)) return
        scope.launch {
            actionError = null
            try {
                check(client.connected.value && client.view.value.id == host.id)
                block()
            } catch (c: CancellationException) {
                throw c
            } catch (_: Exception) {
                actionError = strings.hiveAskFailed
            } finally {
                pending.remove(id)
            }
        }
    }

    work?.let { target ->
        HiveWorkSheet(target, host, disabledLocally, strings, writable, onDismiss = { work = null }) {
            text, agents, each, seat ->
            val latest = client.view.value
            check(client.connected.value && client.supported.value == true && latest.id == target.hostId)
            val room = target.room
            if (room == null) {
                val choices = latest.roomCandidates(disabledLocally).map { it.id }
                check(choices.containsAll(agents))
                val created = client.openRoom(text, agents, each = each,
                    modes = agents.associateWith { if (it == "codex") "auto" else "default" })
                if (client.view.value.id == target.hostId) {
                    selectedRoomId = created
                    selectedCellId = null
                    activeTab = HiveRoomTab.Board
                }
            } else {
                val view = checkNotNull(latest.rooms[room]).view()
                check(seat == null || seat in view.seats)
                if (target.task == null) client.addTask(room, text, seat)
                else {
                    check(view.tasks[target.task]?.state == HiveRoomTaskState.Open)
                    client.assign(room, target.task, checkNotNull(seat))
                }
            }
        }
    }

    HiveRoomScreen(
        state = HiveRoomScreenState(
            host = host,
            selectedRoomId = effectiveRoomId,
            activeTab = activeTab,
            selectedCellId = selectedCellId,
            selectedDeviceIndex = selectedDeviceIndex,
            loading = supported != false && !connected && host.rooms.isEmpty() && watchError == null,
            error = actionError ?: watchError ?: strings.remoteWorkspaceErrUnsupported.takeIf { supported == false },
            messageDraft = currentDraft,
            sending = sending || !writable,
        ),
        strings = strings,
        modifier = modifier,
        callbacks = HiveRoomCallbacks(
            onCreateRoom = if (writable) ({ work = HiveWorkTarget(host.id) }) else null,
            onAddTask = if (writable) ({ room -> work = HiveWorkTarget(host.id, room) }) else null,
            onAssign = if (writable) ({ room, task -> work = HiveWorkTarget(host.id, room, task) }) else null,
            onSelectRoom = { roomId ->
                selectedRoomId = roomId
                selectedCellId = null
                actionError = null
            },
            onSelectTab = { tab -> activeTab = tab },
            onSelectCell = { cellId -> selectedCellId = cellId },
            onSelectDevice = { index -> selectedDeviceIndex = index },
            onOpenMemberChat = onOpenMemberChat,
            onAnswerAsk = { answer ->
                val session = host.sessions.firstOrNull { it.key == answer.sessionKey }
                val ask = session?.asks?.firstOrNull { it.id == answer.askId }
                if (ask != null && (answer.sessionKey to ask) !in answered) {
                    runAction(listOf("ask", answer.sessionKey, answer.askId)) {
                        check(client.view.value.sessions.any { it.key == answer.sessionKey && ask in it.asks })
                        client.answerAsk(answer.sessionKey, answer.askId, answer.optionId, answer.text)
                        answered.add(answer.sessionKey to ask)
                    }
                }
            },
            onStopMember = { sessionKey ->
                runAction(listOf("member", sessionKey)) { client.stopMember(sessionKey) }
            },
            onStopRoom = { roomId ->
                runAction(listOf("stop", roomId)) { client.stopRoom(roomId) }
            },
            onAnswerTask = { roomId, taskId, answer ->
                runAction(listOf("task", roomId, taskId)) { client.answerTask(roomId, taskId, answer) }
            },
            onMessageDraftChange = { roomId, text ->
                draftsByRoom[roomId] = text
            },
            onSendMessage = { roomId, text ->
                if (writable && !sending && text.isNotBlank()) {
                    sending = true
                    scope.launch {
                        actionError = null
                        try {
                            check(client.connected.value && client.view.value.id == host.id)
                            client.say(roomId, text)
                            // Clear only when the draft still matches the sent message.
                            if (draftsByRoom[roomId] == text) {
                                draftsByRoom[roomId] = ""
                            }
                        } catch (c: CancellationException) {
                            throw c
                        } catch (_: Exception) {
                            actionError = strings.hiveAskFailed
                        } finally {
                            sending = false
                        }
                    }
                }
            },
            onRetry = {
                actionError = null
                client.refresh()
            },
            onBack = onBack,
        ),
    )
}

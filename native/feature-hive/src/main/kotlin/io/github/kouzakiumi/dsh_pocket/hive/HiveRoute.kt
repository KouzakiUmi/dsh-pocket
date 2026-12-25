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
) {
    val client = remember(carrier) { HiveWatchClient(carrier) }
    val host by client.view.collectAsState()
    val watchError by client.error.collectAsState()
    val supported by client.supported.collectAsState()
    val connected by client.connected.collectAsState()
    val scope = rememberCoroutineScope()

    var selectedRoomId by remember(carrier) { mutableStateOf<String?>(null) }
    var activeTab by remember(carrier) { mutableStateOf(HiveRoomTab.Board) }
    var selectedCellId by remember(carrier) { mutableStateOf<String?>(null) }
    var selectedDeviceIndex by remember(carrier) { mutableStateOf<Int?>(null) }
    var actionError by remember(carrier) { mutableStateOf<String?>(null) }
    var sending by remember(carrier) { mutableStateOf(false) }
    val draftsByRoom = remember(carrier) { mutableStateMapOf<String, String>() }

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

    fun runAction(block: suspend () -> Unit, onSuccess: () -> Unit = {}) {
        scope.launch {
            actionError = null
            try {
                block()
                onSuccess()
            } catch (c: CancellationException) {
                throw c
            } catch (error: Throwable) {
                actionError = error.message?.takeIf { it.isNotBlank() } ?: strings.hiveAskFailed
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
            sending = sending,
        ),
        strings = strings,
        modifier = modifier,
        callbacks = HiveRoomCallbacks(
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
                runAction(
                    block = {
                        client.answerAsk(
                            sessionKey = answer.sessionKey,
                            askId = answer.askId,
                            optionId = answer.optionId,
                            text = answer.text,
                        )
                    },
                )
            },
            onStopMember = { sessionKey ->
                runAction(block = { client.stopMember(sessionKey) })
            },
            onStopRoom = { roomId ->
                runAction(block = { client.stopRoom(roomId) })
            },
            onAnswerTask = { roomId, taskId, answer ->
                runAction(block = { client.answerTask(roomId, taskId, answer) })
            },
            onMessageDraftChange = { roomId, text ->
                draftsByRoom[roomId] = text
            },
            onSendMessage = { roomId, text ->
                if (!sending && text.isNotBlank()) {
                    sending = true
                    scope.launch {
                        actionError = null
                        try {
                            client.say(roomId, text)
                            // Clear only when the draft still matches the sent message.
                            if (draftsByRoom[roomId] == text) {
                                draftsByRoom[roomId] = ""
                            }
                        } catch (c: CancellationException) {
                            throw c
                        } catch (error: Throwable) {
                            actionError = error.message?.takeIf { it.isNotBlank() } ?: strings.hiveAskFailed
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

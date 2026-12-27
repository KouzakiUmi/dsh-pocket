package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import io.github.kouzakiumi.dsh_pocket.chat.ChatHomeShellState
import io.github.kouzakiumi.dsh_pocket.chat.ChatHomeStatus
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionReadRecord
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionReadingBoard
import io.github.kouzakiumi.dsh_pocket.core.protocol.sessionReadingBoards
import io.github.kouzakiumi.dsh_pocket.nativeclient.NativeChatFrame
import kotlinx.coroutines.CancellationException

/** One entry into a chat. A reminder set later on a different device must stay marked. */
internal class ReadingVisit {
    private var entering = true
    private var attempted: Pair<Any, Int>? = null

    fun observe(record: SessionReadRecord?) {
        if (record?.manualUnread != true) entering = false
    }

    /** Null skips the mark. True also clears the manual reminder that was present on entry. */
    fun take(generation: Any, record: SessionReadRecord, receivedThrough: Int): Boolean? {
        if (!record.unread || record.completedTurn > receivedThrough ||
            (!entering && record.completedTurn <= record.readTurn)) return null
        val key = generation to record.completedTurn
        if (attempted == key) return null
        attempted = key
        return entering.also { entering = false }
    }
}

/** Use the existing main registration for evidence of receipt. No secondary transcript reader. */
@Composable
internal fun rememberDrawerUnread(
    model: ChatHostModel, shell: ChatHomeShellState, chat: Conversation?, covered: Boolean,
): Set<String>? {
    val carrier = model.carrier ?: return null
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    fun current() = model.drawer === shell && model.owns(carrier) && model.status != ChatHomeStatus.SignInRequired
    var board by remember(carrier, shell) { mutableStateOf<SessionReadingBoard?>(null) }
    LaunchedEffect(carrier, shell, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            try {
                sessionReadingBoards(carrier, ::current).collect { if (current()) board = it }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                // Optional endpoint, absent or refused on older hosts. Local marks remain current.
            } finally {
                board = null
            }
        }
    }
    val visit = remember(carrier, chat) { ReadingVisit() }
    val reading = board ?: return null
    if (chat != null) {
        val frame by chat.session.state.collectAsStateWithLifecycle()
        val window = LocalWindowInfo.current
        val record = reading.records[chat.id]
        val actions = frame.actions
        val received = frame.artifactLog?.receivedThrough ?: 0
        val visible = !covered && !shell.overlayVisible && window.isWindowFocused
        LaunchedEffect(reading, visit, actions, received, visible) {
            visit.observe(record)
            if (!visible || record?.unread != true || actions == null || received < record.completedTurn) {
                return@LaunchedEffect
            }
            withFrameNanos { }
            val live = chat.session.state.value
            if (reading !== board || !current() || chat !== model.selection || !chat.owns(actions) ||
                live.phase != NativeChatFrame.Phase.READY || !window.isWindowFocused || shell.overlayVisible ||
                !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return@LaunchedEffect
            val through = minOf(received, live.artifactLog?.receivedThrough ?: 0)
            val clear = visit.take(reading.generation, record, through) ?: return@LaunchedEffect
            reading.acknowledge(record, clearManual = clear)
        }
    }
    return reading.unreadIds
}

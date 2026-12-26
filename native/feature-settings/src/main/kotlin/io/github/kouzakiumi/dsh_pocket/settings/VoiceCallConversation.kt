package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.protocol.PromptMode
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionActions
import io.github.kouzakiumi.dsh_pocket.nativeclient.NativeChatFrame
import io.github.kouzakiumi.dsh_pocket.nativeclient.NativeChatSession
import java.util.TimeZone
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Observes the chat's existing StateFlow, never opens another session stream. Creation is
 * deferred to the first real utterance. No attachments, composer drafts or approval outcomes
 * can be smuggled into a call prompt, and a replaced registration cannot be reused. */
internal class VoiceCallConversation(
    private val scope: CoroutineScope,
    private val session: suspend () -> NativeChatSession?,
    private val current: () -> Boolean,
    private val reply: (String, Boolean) -> Unit,
    private val waiting: (Boolean) -> Unit,
    private val retired: () -> Unit,
) {
    private var chat: NativeChatSession? = null
    private var owner: SessionActions? = null
    private var turn: CallReplyTracker? = null
    private var idle: Job? = null
    private val sending = Mutex()

    private fun owns(actions: SessionActions): Boolean {
        val frame = chat?.state?.value ?: return false
        return current() && frame.actions === actions && frame.session == actions.sessionId &&
            frame.phase == NativeChatFrame.Phase.READY
    }

    private suspend fun bind(): SessionActions? {
        owner?.let { return it.takeIf(::owns) }
        if (!current()) return null
        val live = session() ?: return null
        currentCoroutineContext().ensureActive()
        val actions = live.state.value.actions ?: return null
        chat = live
        if (!owns(actions)) return null
        owner = actions
        scope.launch {
            actions.pending.collect { pending ->
                if (!owns(actions)) retired() else waiting(pending.isNotEmpty())
            }
        }
        scope.launch {
            live.state.collect { frame ->
                if (!owns(actions)) {
                    retired()
                    return@collect
                }
                val tracker = turn ?: return@collect
                val text = tracker.update(frame.items, frame.running)
                if (tracker.done) forget()
                reply(text, tracker.done)
            }
        }
        return actions
    }

    suspend fun send(message: String, eligible: () -> Boolean): Boolean = sending.withLock {
        if (!eligible()) return@withLock false
        val actions = bind() ?: return@withLock false
        val frame = chat?.state?.value ?: return@withLock false
        if (!eligible() || !owns(actions) || actions.pending.value.isNotEmpty()) return@withLock false
        forget()
        val tracker = CallReplyTracker(frame.items, frame.running)
        turn = tracker
        try {
            actions.commands.prompt(message, mode = if (frame.running) PromptMode.STEER else PromptMode.QUEUE,
                timeZone = TimeZone.getDefault().id)
        } catch (error: Exception) {
            if (turn === tracker) forget()
            throw error
        }
        if (!owns(actions)) return@withLock false
        if (turn === tracker) idle = scope.launch {
            delay(90_000)
            if (turn === tracker && !tracker.sawRunning && owns(actions)) {
                forget()
                reply("", true)
            }
        }
        true
    }

    fun forget() {
        idle?.cancel()
        turn = null
    }

    fun interrupt() {
        val actions = owner ?: return
        val tracking = turn != null
        forget()
        if (!tracking) return
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            if (owns(actions) && chat?.state?.value?.running == true && actions.pending.value.isEmpty()) {
                try {
                    actions.commands.cancel()
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    // Ambiguous cancellation: never repeat it against a later turn.
                }
            }
        }
    }
}

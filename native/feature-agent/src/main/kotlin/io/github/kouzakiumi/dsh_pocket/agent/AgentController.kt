package io.github.kouzakiumi.dsh_pocket.agent

import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentAttachment
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentBackendInfo
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentImageLimits
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentLiveSession
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentOperations
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentPermissionDecision
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentPlacement
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentPush
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentQuestionAnswer
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentSessionCapabilities
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentSessionSummary
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentTurnTarget
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRemoteException
import io.github.kouzakiumi.dsh_pocket.core.protocol.PromptImage
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject

enum class AgentConnection { Opening, Connected, Reconnecting, Disconnected, Ended }

/** Something the person should be told; the page words it. */
sealed interface AgentNotice {
    /** The Host or carrier said no, in its own words. */
    data class Failed(val message: String) : AgentNotice

    /** A message may or may not have arrived. It was not and will not be resent. */
    data object SubmitUnsure : AgentNotice

    data class AlreadyAnswered(val allowed: Boolean) : AgentNotice

    /** This agent takes no input until its turn ends. */
    data object Busy : AgentNotice

    /** The pictures exceed what this session admits; nothing was sent. */
    data object ImagesTooLarge : AgentNotice
}

data class AgentHistory(
    val backendId: String,
    val loading: Boolean = true,
    val failed: Boolean = false,
    val sessions: List<AgentSessionSummary> = emptyList(),
)

data class AgentChat(
    val backendId: String,
    /** Identifies this visit; stays the same while the session key is learnt or renewed. */
    val id: Int = 0,
    val sessionId: String? = null,
    /** The live session's channel key, once opened. */
    val key: String? = null,
    val title: String? = null,
    val connection: AgentConnection = AgentConnection.Opening,
    val capabilities: AgentSessionCapabilities = AgentSessionCapabilities(),
    val timeline: AgentTimelineSnapshot = AgentTimelineSnapshot(),
    val sending: Boolean = false,
    val stopping: Boolean = false,
    /** Request ids with an answer on its way. */
    val answering: Set<String> = emptySet(),
    /** Advances when the Host accepts a message; only then may the draft be cleared. */
    val acceptedCount: Int = 0,
) {
    /** Claude and Codex can be told something mid-turn; an ACP agent runs one prompt at a time. */
    private val steers: Boolean get() = !backendId.startsWith("acp:")

    val takesInputNow: Boolean get() = !timeline.running || steers || capabilities.queues

    internal val placement: AgentPlacement
        get() = if (!steers && capabilities.queues || timeline.running) AgentPlacement.FOLLOW_UP else AgentPlacement.TURN
}

data class AgentUiState(
    val loading: Boolean = false,
    val listFailed: Boolean = false,
    val backends: List<AgentBackendInfo> = emptyList(),
    val live: List<AgentLiveSession> = emptyList(),
    val history: AgentHistory? = null,
    val chat: AgentChat? = null,
    val notice: AgentNotice? = null,
)

/** Reads of a lost session are retried; writes never are. */
private val ReattachDelays = longArrayOf(1_000, 2_000, 4_000)

/**
 * The state behind the agent pages. Every reply is checked against the conversation that
 * asked for it, so a late one cannot touch another. Confine calls to [scope]'s single thread.
 */
class AgentController(
    private val operations: AgentOperations,
    pushes: Flow<AgentPush>,
    private val scope: CoroutineScope,
    private val lang: String,
    private val newId: () -> String = { UUID.randomUUID().toString() },
    private val reattachDelays: LongArray = ReattachDelays,
) {
    private val mutable = MutableStateFlow(AgentUiState())
    val state: StateFlow<AgentUiState> = mutable.asStateFlow()

    private val timeline = AgentTimeline()
    private var turn: AgentTurnTarget? = null

    /** Bumped whenever the open conversation changes. */
    private var generation = 0

    /** Pushes that arrive while an attachment is on its way; the key may not be known yet. */
    private var buffered: MutableList<AgentPush>? = null
    private var reattach: Job? = null
    private var listRead = 0

    init {
        // Subscribed before any attach, so nothing pushed after a snapshot is lost.
        scope.launch(start = CoroutineStart.UNDISPATCHED) { pushes.collect { receive(it) } }
    }

    fun refresh() {
        val read = ++listRead
        mutable.update { it.copy(loading = true, listFailed = false) }
        scope.launch {
            try {
                val snapshot = operations.list(lang)
                if (read != listRead) return@launch
                mutable.update { it.copy(loading = false, backends = snapshot.backends, live = snapshot.live) }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                if (read == listRead) mutable.update { it.copy(loading = false, listFailed = true) }
            }
        }
    }

    fun openHistory(backendId: String) {
        mutable.update { it.copy(history = AgentHistory(backendId)) }
        scope.launch {
            val history = try {
                AgentHistory(backendId, loading = false, sessions = operations.sessions(backendId, lang = lang))
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                AgentHistory(backendId, loading = false, failed = true)
            }
            mutable.update { if (it.history?.backendId == backendId) it.copy(history = history) else it }
        }
    }

    fun closeHistory() = mutable.update { it.copy(history = null) }

    fun startNew(backendId: String) {
        open(AgentChat(backendId)) { operations.create(backendId, lang = lang) }
    }

    fun resume(session: AgentSessionSummary, backendId: String) {
        open(AgentChat(backendId, sessionId = session.id, title = session.title)) {
            operations.resume(backendId, session.id, cwd = session.cwd.ifEmpty { null }, lang = lang)
        }
    }

    fun attach(session: AgentLiveSession) {
        open(AgentChat(session.backendId, sessionId = session.sessionId, key = session.key, title = session.title)) {
            operations.attach(session.key)
        }
    }

    fun leaveChat() {
        val key = mutable.value.chat?.key
        generation++
        buffered = null
        reattach?.cancel()
        timeline.reset()
        turn = null
        mutable.update { it.copy(chat = null, notice = null) }
        if (key != null) detach(key)
        refresh()
    }

    /** Tries to read the open session again after it was lost. */
    fun reconnect() {
        val chat = mutable.value.chat ?: return
        val owner = generation
        reattach?.cancel()
        updateChat(owner) { it.copy(connection = AgentConnection.Reconnecting) }
        reattach = scope.launch { readAgain(owner, chat) }
    }

    fun send(text: String, images: List<PromptImage> = emptyList()) {
        val chat = mutable.value.chat ?: return
        if (chat.sending || (text.isBlank() && images.isEmpty())) return
        val ended = chat.connection == AgentConnection.Ended
        if (!ended && chat.connection != AgentConnection.Connected) return
        if (!ended && !chat.takesInputNow) {
            mutable.update { it.copy(notice = AgentNotice.Busy) }
            return
        }
        if (images.isNotEmpty() && !admits(chat.capabilities.imageLimits, images)) {
            mutable.update { it.copy(notice = AgentNotice.ImagesTooLarge) }
            return
        }
        val owner = generation
        updateChat(owner) { it.copy(sending = true) }
        mutable.update { it.copy(notice = null) }
        scope.launch {
            try {
                // An ended session is picked up again first; the person asked for this message now.
                val key = if (ended) resumeEnded(owner, chat) else chat.key
                if (key == null || owner != generation) return@launch
                val current = mutable.value.chat ?: return@launch
                val receipt = operations.submit(key, text, newId(), current.placement, images)
                if (owner != generation) return@launch
                if (receipt.accepted) {
                    updateChat(owner) { it.copy(acceptedCount = it.acceptedCount + 1) }
                } else {
                    notice(AgentNotice.Failed(receipt.reason.orEmpty()))
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: DshRemoteException) {
                if (owner == generation) notice(AgentNotice.Failed(error.message))
            } catch (_: Exception) {
                if (owner == generation) notice(AgentNotice.SubmitUnsure)
            } finally {
                updateChat(owner) { it.copy(sending = false) }
            }
        }
    }

    fun stop() {
        val chat = mutable.value.chat ?: return
        val key = chat.key ?: return
        if (chat.stopping || chat.connection != AgentConnection.Connected) return
        val owner = generation
        val target = turn
        updateChat(owner) { it.copy(stopping = true) }
        scope.launch {
            write(owner) {
                // Without a pushed target, the Host's live list still names the running turn.
                val current = target ?: operations.list(lang).live.firstOrNull { it.key == key }?.turn
                if (owner == generation) operations.cancel(key, current)
            }
            updateChat(owner) { it.copy(stopping = false) }
        }
    }

    fun respond(requestId: String, decision: AgentPermissionDecision, optionId: String? = null) {
        answer(requestId, { chat -> chat.timeline.permissions.any { it.requestId == requestId } }) { key, owner ->
            val already = operations.respondPermission(key, requestId, decision, optionId)
            if (already != null && owner == generation) {
                notice(AgentNotice.AlreadyAnswered(already.startsWith("allow")))
            }
        }
    }

    /** One answer per question, in order; null declines. */
    fun answerQuestion(requestId: String, answers: List<AgentQuestionAnswer>?) {
        answer(requestId, { chat -> chat.timeline.questions.any { it.requestId == requestId } }) { key, _ ->
            operations.answerQuestion(key, requestId, answers)
        }
    }

    fun dismissNotice() = mutable.update { it.copy(notice = null) }

    private fun admits(limits: AgentImageLimits?, images: List<PromptImage>): Boolean {
        if (limits == null || images.size > limits.maxImagesPerMessage) return false
        val sizes = images.map { image ->
            val data = image.base64Data
            data.length / 4L * 3 - data.takeLast(2).count { it == '=' }
        }
        return images.all { it.mediaType in limits.mediaTypes } &&
            sizes.all { it <= limits.maxImageBytes } && sizes.sum() <= limits.maxMessageImageBytes
    }

    private fun answer(
        requestId: String,
        pending: (AgentChat) -> Boolean,
        deliver: suspend (key: String, owner: Int) -> Unit,
    ) {
        val chat = mutable.value.chat ?: return
        val key = chat.key ?: return
        if (chat.connection != AgentConnection.Connected || requestId in chat.answering || !pending(chat)) return
        val owner = generation
        updateChat(owner) { it.copy(answering = it.answering + requestId) }
        scope.launch {
            // The card goes when the Host settles it. A failure only re-enables it.
            if (!write(owner) { deliver(key, owner) }) {
                updateChat(owner) { it.copy(answering = it.answering - requestId) }
            }
        }
    }

    private suspend fun write(owner: Int, block: suspend () -> Unit): Boolean = try {
        block()
        true
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        if (owner == generation) notice(AgentNotice.Failed(error.message.orEmpty()))
        false
    }

    private fun open(chat: AgentChat, request: suspend () -> AgentAttachment) {
        val previous = mutable.value.chat?.key
        val owner = ++generation
        reattach?.cancel()
        timeline.reset()
        turn = null
        buffered = mutableListOf()
        mutable.update { it.copy(chat = chat.copy(id = owner), history = null, notice = null) }
        if (previous != null && previous != chat.key) detach(previous)
        scope.launch {
            try {
                val attachment = request()
                if (owner == generation) adopt(owner, attachment) else discard(attachment.session.key)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (owner != generation) return@launch
                buffered = null
                updateChat(owner) { it.copy(connection = AgentConnection.Disconnected) }
                notice(AgentNotice.Failed(error.message.orEmpty()))
            }
        }
    }

    private fun discard(key: String) {
        if (mutable.value.chat?.key != key) detach(key)
    }

    private fun detach(key: String) {
        scope.launch {
            try {
                operations.detach(key)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // The observer is already gone.
            }
        }
    }

    private fun adopt(owner: Int, attachment: AgentAttachment) {
        val session = attachment.session
        val early = buffered.orEmpty()
        buffered = null
        timeline.reset()
        timeline.apply(attachment.events)
        turn = session.turn
        updateChat(owner) {
            it.copy(
                sessionId = session.sessionId.ifEmpty { it.sessionId },
                key = session.key,
                title = timeline.snapshot().title ?: session.title ?: it.title,
                connection = AgentConnection.Connected,
                capabilities = attachment.capabilities,
                answering = emptySet(),
                stopping = false,
                timeline = timeline.snapshot(),
            )
        }
        early.forEach(::receive)
    }

    private suspend fun resumeEnded(owner: Int, chat: AgentChat): String? {
        val sessionId = chat.sessionId ?: return null
        buffered = mutableListOf()
        updateChat(owner) { it.copy(connection = AgentConnection.Opening) }
        try {
            val attachment = operations.resume(chat.backendId, sessionId, lang = lang)
            if (owner != generation) {
                discard(attachment.session.key)
                return null
            }
            adopt(owner, attachment)
            return attachment.session.key
        } catch (error: Exception) {
            if (owner == generation) {
                buffered = null
                updateChat(owner) { it.copy(connection = AgentConnection.Ended) }
            }
            // Nothing was sent: report a refusal, not an uncertain delivery.
            if (error is CancellationException) throw error
            throw DshRemoteException("agent-backends/resume-failed", error.message.orEmpty())
        }
    }

    private suspend fun readAgain(owner: Int, chat: AgentChat) {
        val key = chat.key
        if (key == null) {
            updateChat(owner) { it.copy(connection = AgentConnection.Disconnected) }
            return
        }
        for (wait in reattachDelays) {
            delay(wait)
            if (owner != generation) return
            buffered = mutableListOf()
            try {
                val attachment = operations.attach(key)
                if (owner == generation) adopt(owner, attachment)
                return
            } catch (error: CancellationException) {
                throw error
            } catch (_: DshRemoteException) {
                // The Host answered: asking again will not change it.
                break
            } catch (_: Exception) {
                // Still unreachable.
            }
        }
        if (owner != generation) return
        buffered = null
        updateChat(owner) { it.copy(connection = AgentConnection.Disconnected) }
    }

    private fun receive(push: AgentPush) {
        if (push is AgentPush.Down) {
            // Everything queued before this belongs to attachments that no longer exist.
            buffered?.clear()
            val chat = mutable.value.chat ?: return
            // An attach already on its way reports its own failure.
            if (chat.connection == AgentConnection.Connected) reconnect()
            return
        }
        buffered?.let {
            it.add(push)
            return
        }
        val chat = mutable.value.chat ?: return
        val owner = generation
        when (push) {
            is AgentPush.Events -> {
                if (push.key != chat.key) return
                if (push.reset) timeline.reset()
                timeline.apply(push.events)
                val target = turnTarget(push.turn)
                if (target != null) {
                    turn = target
                } else if (push.events.any { it.text("type") == "turn.start" || it.text("type") == "turn.end" }) {
                    // A stale target would make the Host ignore the stop without saying so.
                    turn = null
                }
                val snapshot = timeline.snapshot()
                val open = (snapshot.permissions.map { it.requestId } + snapshot.questions.map { it.requestId }).toSet()
                updateChat(owner) {
                    it.copy(
                        timeline = snapshot,
                        title = snapshot.title ?: it.title,
                        answering = it.answering intersect open,
                    )
                }
            }
            is AgentPush.Closed -> {
                if (push.key != chat.key) return
                turn = null
                reattach?.cancel()
                updateChat(owner) {
                    it.copy(
                        connection = AgentConnection.Ended,
                        answering = emptySet(),
                        timeline = it.timeline.copy(permissions = emptyList(), questions = emptyList(), running = false),
                    )
                }
            }
            else -> Unit
        }
    }

    private fun turnTarget(turn: JsonObject?): AgentTurnTarget? {
        val instance = turn?.text("instanceId") ?: return null
        val token = turn.long("turnToken") ?: (turn["activeTurn"] as? JsonObject)?.long("turnToken") ?: return null
        return AgentTurnTarget(instance, token)
    }

    private fun notice(notice: AgentNotice) = mutable.update { it.copy(notice = notice) }

    private fun updateChat(owner: Int, change: (AgentChat) -> AgentChat) {
        if (owner != generation) return
        mutable.update { state -> state.chat?.let { state.copy(chat = change(it)) } ?: state }
    }
}

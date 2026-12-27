package io.github.kouzakiumi.dsh_pocket.nativeclient

import io.github.kouzakiumi.dsh_pocket.core.protocol.ForkOutcome
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionActions
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionSummary
import java.io.Closeable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** A single mux generation owns these edges. Its live updates win over a late session/list. */
class HostWork internal constructor(
    private val connected: Boolean = true,
    val userHome: String? = null,
    private val updates: Map<String, Boolean> = emptyMap(),
) {
    internal fun accept(event: HostEvent?): HostWork {
        val (id, running) = when (event) {
            null -> return HostWork(false)
            is HostReadyEvent -> return HostWork(userHome = event.home.takeIf { it.isNotBlank() })
            is SessionStatusEvent -> event.sessionId to event.running
            is UnknownHostEvent -> {
                if (event.event != "api-session/removed") return this
                val args = jsonObject(event.raw)?.optJSONArray("args")
                (args?.opt(0) as? String ?: return this) to false
            }
            else -> return this
        }
        if (!connected || id.isEmpty() || updates[id] == running) return this
        return HostWork(true, userHome, updates + (id to running))
    }

    fun hasWork(snapshot: List<SessionSummary>, selected: String): Boolean = connected && (
        updates.any { (id, running) -> id != selected && running } ||
            snapshot.any { it.sessionId != selected && it.running && it.sessionId !in updates })
}

/** A typed render snapshot, never encoded for a method channel. Drafts share the durable list. */
class NativeChatFrame internal constructor(
    val session: String,
    val title: String?,
    val items: List<ChatItem>,
    val running: Boolean,
    val oldestSeq: Int?,
    val hasMore: Boolean,
    val actions: SessionActions?,
    val phase: Phase,
    /** Latest durable outcome after the initial snapshot, until a newer turn starts. */
    val turnEnd: NativeTurnEnd? = null,
    /** Most recent model transport retry after the initial snapshot, across turns. */
    val transportRetry: NativeTransportRetry? = null,
    /** Human prompts in delivery order. Invalidated with the host registration. */
    val inbox: List<QueuedPrompt> = emptyList(),
    /** Loaded file references survive the route pause that opens the workspace. */
    val cwd: String? = null,
    val presentedFiles: List<String> = emptyList(),
    val artifactLog: SessionArtifactLog? = null,
    /** Never retained while the main registration is unavailable. */
    val progress: NativeChatProgress = NativeChatProgress(),
    val goalActivation: NativeGoalActivation? = null,
    val cordisRevision: Long = 0,
    val directoryRevision: Long = 0,
) {
    enum class Phase { LOADING, READY, RECONNECTING, SIGN_IN_REQUIRED, REFUSED, CHILD, PAUSED, CLOSED }

    internal fun unavailable(next: Phase) =
        NativeChatFrame(session, title, items, false, oldestSeq, hasMore, null, next, turnEnd, transportRetry,
            cwd = cwd, presentedFiles = presentedFiles,
            cordisRevision = cordisRevision, directoryRevision = directoryRevision,
            artifactLog = artifactLog.takeIf { next == Phase.PAUSED && (phase == Phase.READY || phase == Phase.PAUSED) })
}

/**
 * One native-only chat. The caller retires the previous selection before opening another.
 * [eligible] must verify the engine binding and the main-session route on every dispatch.
 * Never create one alongside a Flutter follow for the same session.
 * Host or cookie changes are handled by [close] and a new instance (new [binding]) rather than
 * mutating the binding in place; [SessionOwner.open] ignores a new cookie under the same binding.
 */
class NativeChatSession private constructor(
    private val session: String,
    binding: Int,
    eligible: (String) -> Boolean,
    startReader: (SessionOwner, Int) -> Unit,
) : Closeable {
    constructor(
        session: String, baseUrl: String, cookie: String, hostHeader: String? = null,
        binding: Int = 1, eligible: (String) -> Boolean,
    ) : this(session, binding, eligible, { owner, life ->
        owner.open(life, binding, baseUrl, hostHeader, cookie, session)
    })

    /** A verified non-HTTP carrier stays owned by its host. Closing chat closes its mux only. */
    constructor(
        session: String, carrier: DshCarrier, binding: Int = 1, eligible: (String) -> Boolean,
    ) : this(session, binding, eligible, { owner, life ->
        owner.openCarrier(life, binding, carrier, session)
    })

    private val frames = MutableStateFlow(
        NativeChatFrame(session, null, emptyList(), false, null, false, null, NativeChatFrame.Phase.LOADING),
    )
    val state = frames.asStateFlow()
    private val work = MutableStateFlow(HostWork())
    val hostWork = work.asStateFlow()
    private val owner = SessionOwner.interactive(
        eligible = eligible,
        onPublish = {},
        onAuthRequired = { _, _ -> unavailable(NativeChatFrame.Phase.SIGN_IN_REQUIRED) },
        onStopped = { unavailable(NativeChatFrame.Phase.REFUSED) },
        loopbackOnly = false,
    )
    private val life = owner.attach().lifetime
    private var closed = false
    private var background = false

    init {
        require(binding > 0) { "binding must be positive" }
        require(eligible(session)) { "Session is not eligible for a native owner" }
        owner.onHostWork = { edge -> if (!closed && !background) work.value = work.value.accept(edge) }
        owner.onFrame = { frame -> if (!closed && !background) frames.value = frame }
        owner.onInterrupted = {
            if (!closed && !background) unavailable(NativeChatFrame.Phase.RECONNECTING)
        }
        try {
            startReader(owner, life)
        } catch (failure: Exception) {
            owner.close()
            throw failure
        }
    }

    private fun unavailable(phase: NativeChatFrame.Phase) {
        if (!closed) frames.value = frames.value.unavailable(phase)
    }

    fun foreground(visible: Boolean) = synchronized(owner) {
        if (closed || visible == !background) return@synchronized
        background = !visible
        when (frames.value.phase) {
            NativeChatFrame.Phase.REFUSED, NativeChatFrame.Phase.CHILD, NativeChatFrame.Phase.SIGN_IN_REQUIRED -> {
                if (!visible) owner.background(life)
                return@synchronized
            }
            else -> Unit
        }
        if (visible) {
            unavailable(NativeChatFrame.Phase.RECONNECTING)
            owner.foreground(life)
        } else {
            owner.background(life)
            unavailable(NativeChatFrame.Phase.PAUSED)
        }
    }

    suspend fun forkFrom(actions: SessionActions, seq: Int): ForkOutcome? = owner.forkFrom(actions, seq)

    suspend fun loadEarlier(actions: SessionActions, before: Int): Boolean =
        owner.prepend(actions, before)

    override fun close() = synchronized(owner) {
        if (closed) return@synchronized
        closed = true
        owner.close()
        frames.value = NativeChatFrame(session, null, emptyList(), false, null, false, null, NativeChatFrame.Phase.CLOSED)
    }
}

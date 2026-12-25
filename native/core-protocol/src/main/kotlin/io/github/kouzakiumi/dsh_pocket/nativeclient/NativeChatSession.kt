package io.github.kouzakiumi.dsh_pocket.nativeclient

import io.github.kouzakiumi.dsh_pocket.core.protocol.ForkOutcome
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionActions
import java.io.Closeable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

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
) {
    enum class Phase { LOADING, READY, RECONNECTING, SIGN_IN_REQUIRED, REFUSED, CHILD, PAUSED, CLOSED }

    internal fun unavailable(next: Phase) =
        NativeChatFrame(session, title, items, false, oldestSeq, hasMore, null, next)
}

/**
 * One native-only chat. The caller retires the previous selection before opening another.
 * [eligible] must verify the engine binding and the main-session route on every dispatch.
 * Never create one alongside a Flutter follow for the same session.
 */
class NativeChatSession(
    private val session: String,
    private val baseUrl: String,
    private var cookie: String,
    private var hostHeader: String? = null,
    binding: Int = 1,
    eligible: (String) -> Boolean,
) : Closeable {
    private val frames = MutableStateFlow(
        NativeChatFrame(session, null, emptyList(), false, null, false, null, NativeChatFrame.Phase.LOADING),
    )
    val state = frames.asStateFlow()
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
    @Volatile private var binding = binding

    init {
        require(binding > 0) { "binding must be positive" }
        require(eligible(session)) { "Session is not eligible for a native owner" }
        owner.onFrame = { frame -> if (!closed && !background) frames.value = frame }
        owner.onInterrupted = {
            if (!closed && !background) unavailable(NativeChatFrame.Phase.RECONNECTING)
        }
        try {
            owner.open(life, binding, baseUrl, hostHeader, cookie, session)
        } catch (failure: Exception) {
            owner.close()
            throw failure
        }
    }

    internal fun currentBinding(): Int = binding

    /**
     * Re-opens on the same URL with a new Host/engine binding or credential. A changed binding
     * switches transport generation, retiring old actions, pending requests and late replies.
     */
    fun rebind(nextBinding: Int, nextCookie: String = cookie, nextHostHeader: String? = hostHeader) =
        synchronized(owner) {
            require(nextBinding > 0) { "binding must be positive" }
            if (closed) return@synchronized
            if (nextBinding == binding && nextHostHeader == hostHeader) return@synchronized
            val previousBinding = binding
            val previousCookie = cookie
            val previousHeader = hostHeader
            binding = nextBinding
            cookie = nextCookie
            hostHeader = nextHostHeader
            try {
                owner.open(life, nextBinding, baseUrl, nextHostHeader, nextCookie, session)
                if (!background && (nextBinding != previousBinding || nextHostHeader != previousHeader)) {
                    unavailable(NativeChatFrame.Phase.RECONNECTING)
                }
            } catch (failure: Exception) {
                binding = previousBinding
                cookie = previousCookie
                hostHeader = previousHeader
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

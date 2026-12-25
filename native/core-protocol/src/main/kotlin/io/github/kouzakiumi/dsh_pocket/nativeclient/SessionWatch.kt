package io.github.kouzakiumi.dsh_pocket.nativeclient

import org.json.JSONObject
import java.util.UUID

/**
 * Passive session reader on a shared [SessionMux]. A transport consumes the
 * returned actions and posts replies on the same serial queue. No credentials,
 * sockets, activation, submissions or permission responses belong here.
 */
class SessionWatch @JvmOverloads constructor(
    sessionId: String,
    parent: Parent? = null,
    internal var quiet: Boolean = false,
) {
    data class Parent(val id: String, val mode: Mode = Mode.UNKNOWN)
    enum class Mode(val wire: String) { ONE_SHOT("one-shot"), CONTINUABLE("continuable"), UNKNOWN("unknown") }

    // Freeze the route for all follow and history requests, including reconnects.
    private val address = if (parent == null) {
        JSONObject().put("kind", "session").put("sessionId", sessionId)
    } else {
        JSONObject().put("kind", "subagent").put("parentSessionId", parent.id)
            .put("childSessionId", sessionId).put("mode", parent.mode.wire)
    }

    internal fun older(before: Int, through: Int, mode: HistoryMode): Action.Page {
        val id = UUID.randomUUID().toString()
        return Action.Page(id, SessionWire.older(id, address, before, through, mode))
    }

    private val follow = SessionFollow(sessionId)
    val transcript get() = follow.transcript
    internal val revision get() = follow.revision ?: 0
    internal val sync get() = follow.sync
    internal val awaitingSnapshot get() = follow.sync.awaitingSnapshot
    internal val ready get() = follow.ready
    // Set on the transport queue before removal, visible to a simultaneous
    // owner.open even while the terminal callback waits for the owner lock.
    @Volatile internal var terminal: Boolean = false

    /** Called only on the transport queue, together with the transcript copy. */
    internal fun readSync(sinceSeq: Int, requestBaseline: Boolean = false): Map<String, Any?>? =
        follow.sync.read(sinceSeq, transcript, follow.revision, follow.ready, requestBaseline)

    private var current: Link? = null

    sealed interface Action {
        data class Send(val frame: JSONObject) : Action
        data class Page(val rpcId: String, val body: JSONObject) : Action
        object Publish : Action
        /** Publish any accepted prefix before requesting another snapshot. */
        data class Stop(
            val reason: Reason,
            val cancels: List<JSONObject>,
            val cancelRpcId: String?,
            val publish: Boolean = false,
            val code: String? = null,
        ) : Action
    }

    enum class Reason { CANCELLED, LOST, ENDED, ERROR, PROTOCOL, RESYNC, OVERFLOW, REFUSED, TIMEOUT }

    internal fun attach(): Link {
        check(current == null) { "Retire the previous subscription before reattaching" }
        return Link(follow.begin()).also { current = it }
    }

    internal inner class Link(private val epoch: SessionFollow.Epoch) {
        val streamId = UUID.randomUUID().toString()
        private var rpcId: String? = null
        private val deferred = ArrayDeque<JSONObject>()

        fun open() = Action.Send(SessionWire.follow(streamId, address, assistantStream = !quiet))

        fun receive(value: JSONObject): Action? {
            if (current !== this) return null
            // The mux can still push while a page RPC is in flight. Keep the
            // wire order, and request a fresh snapshot instead of dropping rows.
            if (rpcId != null) {
                if (deferred.size >= MAX_DEFERRED) return stop(Reason.OVERFLOW)
                deferred.addLast(value)
                return null
            }
            return consume(epoch.accept(value))
        }

        /** Pair the callback with its request before touching a potentially
         * large reply. A failed HTTP request arrives with a null envelope. */
        fun page(id: String, envelope: JSONObject?, failure: Reason?, code: String? = null): Action? {
            if (current !== this || id != rpcId) return null
            rpcId = null
            if (failure != null) return stop(failure, code)
            val request = epoch.history ?: return stop(Reason.PROTOCOL)
            val page = envelope?.let { SessionPageReply.decode(it, id) } ?: return stop(Reason.ERROR)
            return consume(epoch.repair(request, page))
        }

        private fun consume(first: SessionFollow.Result): Action? {
            var result = first
            var changed = false
            while (true) {
                when (result) {
                    SessionFollow.Result.RETIRED -> return null
                    SessionFollow.Result.RESYNC -> return stop(Reason.RESYNC).copy(publish = changed)
                    SessionFollow.Result.HISTORY -> {
                        val id = UUID.randomUUID().toString()
                        rpcId = id
                        return Action.Page(id, SessionWire.page(id, address, checkNotNull(epoch.history)))
                    }
                    SessionFollow.Result.APPLIED -> changed = true
                    SessionFollow.Result.DUPLICATE -> Unit
                }
                if (deferred.isEmpty()) return if (changed) Action.Publish else null
                result = epoch.accept(deferred.removeFirst())
            }
        }

        fun stop(reason: Reason, code: String? = null): Action.Stop {
            check(current === this)
            current = null
            epoch.retire()
            deferred.clear()
            val cancels = if (reason == Reason.LOST) emptyList() else listOf(SessionWire.cancel(streamId))
            return Action.Stop(reason, cancels, rpcId, code = code).also { rpcId = null }
        }
    }

    private companion object {
        const val MAX_DEFERRED = 512
    }
}

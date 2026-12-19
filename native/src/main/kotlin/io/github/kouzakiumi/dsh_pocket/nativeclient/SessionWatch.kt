package io.github.kouzakiumi.dsh_pocket.nativeclient

import org.json.JSONObject
import java.util.UUID

/**
 * Passive session reader on a dedicated mux link. A transport consumes the
 * returned actions and posts replies on the same serial queue. No credentials,
 * sockets, activation, submissions or permission responses belong here.
 */
class SessionWatch @JvmOverloads constructor(sessionId: String, parent: Parent? = null) {
    data class Parent(val id: String, val mode: Mode = Mode.UNKNOWN)
    enum class Mode(val wire: String) { ONE_SHOT("one-shot"), CONTINUABLE("continuable"), UNKNOWN("unknown") }

    // Freeze the route for all follow and history requests, including reconnects.
    private val address = if (parent == null) {
        JSONObject().put("kind", "session").put("sessionId", sessionId)
    } else {
        JSONObject().put("kind", "subagent").put("parentSessionId", parent.id)
            .put("childSessionId", sessionId).put("mode", parent.mode.wire)
    }

    private val follow = SessionFollow(sessionId)
    val transcript get() = follow.transcript
    private var current: Link? = null

    sealed interface Action {
        data class Send(val frame: JSONObject) : Action
        data class Page(val rpcId: String, val body: JSONObject) : Action
        object Publish : Action
        data class Stop(val reason: Reason, val cancels: List<JSONObject>, val cancelRpcId: String?) : Action
    }

    enum class Reason { CANCELLED, LOST, ENDED, ERROR, PROTOCOL, RESYNC, OVERFLOW }

    /** Call after opening a new physical connection. A replacement already
     * owns its socket, so callbacks from the lost connection are discarded. */
    fun connect(): Link {
        current?.lost()
        return Link(follow.begin()).also { current = it }
    }

    inner class Link internal constructor(private val epoch: SessionFollow.Epoch) {
        private val eventsId = UUID.randomUUID().toString()
        private var followId: String? = null
        private var rpcId: String? = null
        private val deferred = ArrayDeque<JSONObject>()

        val opening = SessionWire.events(eventsId)

        /** Unknown stream ids and callbacks from an old link have no effect. */
        fun receive(frame: JSONObject): Action? {
            if (current !== this) return null
            val streamId = jStr(frame, "streamId") ?: return stop(Reason.PROTOCOL)
            if (streamId != eventsId && streamId != followId) return null
            when (jStr(frame, "type")) {
                "end" -> return stop(Reason.ENDED)
                "error" -> return stop(Reason.ERROR)
                "item" -> Unit
                else -> return stop(Reason.PROTOCOL)
            }
            val value = jObj(frame, "value") ?: return stop(Reason.PROTOCOL)
            if (streamId == eventsId) {
                // This reader observes only the handshake, not interactive host requests.
                if (followId != null) return null
                if (parseHostEvent(value) !is HostReadyEvent) return stop(Reason.PROTOCOL)
                val id = UUID.randomUUID().toString()
                followId = id
                return Action.Send(SessionWire.follow(id, address))
            }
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
        fun page(id: String, envelope: JSONObject?): Action? {
            if (current !== this || id != rpcId) return null
            rpcId = null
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
                    SessionFollow.Result.RESYNC -> return stop(Reason.RESYNC)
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

        fun cancel(): Action.Stop? = if (current === this) stop(Reason.CANCELLED) else null
        fun lost(): Action.Stop? = if (current === this) stop(Reason.LOST) else null

        private fun stop(reason: Reason): Action.Stop {
            current = null
            epoch.retire()
            deferred.clear()
            val cancels = if (reason == Reason.LOST) emptyList()
                else listOfNotNull(followId, eventsId).map { SessionWire.cancel(it) }
            return Action.Stop(reason, cancels, rpcId).also { rpcId = null }
        }
    }

    private companion object {
        const val MAX_DEFERRED = 512
    }
}

package io.github.kouzakiumi.dsh_pocket.nativeclient

import io.github.kouzakiumi.dsh_pocket.nativeclient.SessionWatch.Action
import io.github.kouzakiumi.dsh_pocket.nativeclient.SessionWatch.Reason
import org.json.JSONObject
import java.util.UUID

/**
 * One passive reader per physical connection. Send [opening] once, then
 * dispatch actions on the same serial queue. Replace the mux on connection
 * loss, keeping the watches so their next snapshots can repair history.
 */
class SessionMux {
    data class Delivery(val watch: SessionWatch?, val action: Action)

    private val events = UUID.randomUUID().toString()
    val opening = SessionWire.events(events)
    internal var onHostEvent: ((HostEvent) -> Unit)? = null
    private val readers = mutableMapOf<SessionWatch, SessionWatch.Link>()
    private val streams = mutableMapOf<String, SessionWatch>()
    private val pages = mutableMapOf<String, SessionWatch>()
    internal var ready = false
        private set
    var closed = false
        private set

    fun subscribe(watch: SessionWatch): Action.Send? {
        check(!closed)
        if (watch in readers) return null
        val link = watch.attach()
        readers[watch] = link
        streams[link.streamId] = watch
        return if (ready) link.open() else null
    }

    fun cancel(watch: SessionWatch): Action.Stop? {
        val link = readers[watch] ?: return null
        return remove(watch, link.stop(Reason.CANCELLED))
    }

    fun receive(frame: JSONObject): List<Delivery> {
        if (closed) return emptyList()
        val id = jStr(frame, "streamId") ?: return close(Reason.PROTOCOL)
        val watch = streams[id]
        if (id != events && watch == null) return emptyList()
        var code: String? = null
        val reason = when (jStr(frame, "type")) {
            "item" -> if (jObj(frame, "value") == null) Reason.PROTOCOL else null
            "end" -> Reason.ENDED
            "error" -> if (id == events) Reason.ERROR else remoteFailure(jObj(frame, "error")).let {
                code = it.code
                it.reason
            }
            else -> Reason.PROTOCOL
        }
        if (id == events) {
            if (reason != null) return close(reason)
            // Passive readers skip all subsequent host events without parsing them.
            if (ready && onHostEvent == null) return emptyList()
            val event = parseHostEvent(frame.opt("value"))
            if (ready) {
                if (event is HostReadyEvent) return close(Reason.PROTOCOL)
                if (event is HostEvent) onHostEvent?.invoke(event)
                return emptyList()
            }
            if (event !is HostReadyEvent || (onHostEvent != null && event.clientId.isBlank())) {
                return close(Reason.PROTOCOL)
            }
            ready = true
            onHostEvent?.invoke(event)
            return readers.map { (owner, link) -> Delivery(owner, link.open()) }
        }
        if (!ready || watch == null) return emptyList()
        val link = readers.getValue(watch)
        val action = if (reason != null) link.stop(reason, code) else link.receive(frame.getJSONObject("value"))
        return listOfNotNull(dispatch(watch, action))
    }

    private data class Failure(val reason: Reason, val code: String?)

    private fun remoteFailure(error: JSONObject?): Failure {
        val code = jStr(error, "code")?.takeIf { it.isNotBlank() } ?: return Failure(Reason.ERROR, null)
        val reason = if (code == "gateway/internal" || jBool(jObj(error, "details"), "retryable") == true) {
            Reason.ERROR
        } else Reason.REFUSED
        return Failure(reason, code)
    }

    fun page(id: String, envelope: JSONObject?, httpStatus: Int? = null): Delivery? {
        val watch = pages.remove(id) ?: return null
        val link = readers.getValue(watch)
        // The transport handles credential refusal for the entire connection.
        // A permanent page rejection ends only the requesting subscription.
        val result = jObj(envelope, "result")
        val failure = when {
            httpStatus != null && httpStatus !in 200..299 -> Failure(
                if (httpStatus >= 500 || httpStatus == 408 || httpStatus == 429) Reason.ERROR else Reason.REFUSED,
                null,
            )
            jStr(envelope, "type") == "server-response" && jStr(envelope, "rpcId") == id &&
                jBool(result, "ok") == false -> remoteFailure(jObj(result, "error"))
            else -> null
        }
        return dispatch(watch, link.page(id, envelope, failure?.reason, failure?.code))
    }

    private fun dispatch(watch: SessionWatch, action: Action?): Delivery? {
        when (action) {
            null -> return null
            is Action.Stop -> remove(watch, action)
            is Action.Page -> pages[action.rpcId] = watch
            else -> Unit
        }
        return Delivery(watch, action)
    }

    private fun remove(watch: SessionWatch, stop: Action.Stop): Action.Stop {
        val link = readers.remove(watch)!!
        streams.remove(link.streamId)
        stop.cancelRpcId?.let { pages.remove(it) }
        return if (ready) stop else stop.copy(cancels = emptyList())
    }

    fun close(reason: Reason = Reason.LOST): List<Delivery> {
        if (closed) return emptyList()
        closed = true
        val stops = readers.keys.toList().map { Delivery(it, remove(it, readers.getValue(it).stop(reason))) }
        val cancels = if (reason == Reason.LOST) emptyList() else listOf(SessionWire.cancel(events))
        return stops + Delivery(null, Action.Stop(reason, cancels, null))
    }
}

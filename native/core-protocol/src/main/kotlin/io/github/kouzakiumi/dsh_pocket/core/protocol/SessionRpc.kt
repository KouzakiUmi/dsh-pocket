package io.github.kouzakiumi.dsh_pocket.core.protocol

import io.github.kouzakiumi.dsh_pocket.nativeclient.ApprovalRequestedEvent
import io.github.kouzakiumi.dsh_pocket.nativeclient.HostEvent
import io.github.kouzakiumi.dsh_pocket.nativeclient.HostReadyEvent
import io.github.kouzakiumi.dsh_pocket.nativeclient.HostRequestCancelledEvent
import io.github.kouzakiumi.dsh_pocket.nativeclient.SessionHeader
import io.github.kouzakiumi.dsh_pocket.nativeclient.UserQuestionRequestedEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.time.Duration.Companion.minutes
import okhttp3.Call

internal fun interface SessionRpc {
    suspend fun call(endpoint: String, args: JsonObject): JsonElement?
}

/** A retired operation might already have reached the server. Never replay it automatically. */
class RetiredSessionOperation : CancellationException("Session operation is no longer current")

/** Identity matters: a redelivery on the next socket can reuse both eventId and clientId. */
class PendingHostRequest internal constructor(
    val sessionId: String,
    val eventId: String,
    val event: HostEvent,
)

/** One live registration. A replaced holder cannot use its old commands or answer a new request. */
class SessionActions internal constructor(
    val sessionId: String,
    private val owner: SessionControls,
) {
    private val rpc = SessionRpc { endpoint, args -> owner.execute(this, endpoint, args) }
    val commands = SessionCommands(sessionId, rpc)
    val directory = SessionDirectory(rpc)

    private val requests = MutableStateFlow<List<PendingHostRequest>>(emptyList())
    val pending = requests.asStateFlow()
    internal fun publish(values: List<PendingHostRequest>) { requests.value = values }

    /** A first edit can hold a blocking question, never a timed tool wait or an approval. */
    suspend fun holdQuestion(request: PendingHostRequest): Boolean {
        val question = (request.event as? UserQuestionRequestedEvent)?.request ?: return false
        if (!question.raw.isNull("wait")) return false
        val id = question.raw.optJSONObject("timeout")?.opt("id") as? String ?: return false
        if (id.isEmpty()) return false
        return owner.hold(this, request, id)
    }

    suspend fun respond(request: PendingHostRequest, outcome: HostOutcome) {
        require(outcome.forApproval == (request.event is ApprovalRequestedEvent))
        if (outcome is HostOutcome.Answers) {
            require((request.event as? UserQuestionRequestedEvent)?.request === outcome.request) {
                "Answers belong to a different question request"
            }
        }
        owner.respond(this, request, outcome.toJson())
    }
}

/**
 * Lives under the SessionOwner monitor. No second follow or events subscription.
 * Only the serial transport queue supplies client IDs and accepted snapshot headers.
 * Encoding and network waits happen outside the monitor, enqueue and retirement are ordered.
 */
internal class SessionControls(
    private val lock: Any,
    private val eligible: (String) -> Boolean,
) {
    private var clientId: String? = null
    private var sender: HttpUnary? = null
    private val active = mutableMapOf<String, SessionActions>()
    private val ready = mutableSetOf<String>()
    private val requests = linkedMapOf<String, PendingHostRequest>()
    private val answered = mutableSetOf<String>()
    private val held = mutableSetOf<PendingHostRequest>()
    private val submitting = mutableMapOf<String, PendingHostRequest>()
    private val running = mutableMapOf<Call, SessionActions>()
    private val inFlight = mutableSetOf<Pair<SessionActions, String>>()

    fun actions(session: String): SessionActions? {
        if (session !in ready || sender == null || !eligible(session)) return null
        active[session]?.let { return it }
        return SessionActions(session, this).also {
            active[session] = it
            refresh(session)
        }
    }

    fun snapshot(session: String, header: SessionHeader?) {
        if (header?.id == session && header.origin != "subagent" && sender != null) {
            ready.add(session)
        } else {
            retire(session)
        }
    }

    fun retire(session: String, keepSnapshot: Boolean = false) {
        if (!keepSnapshot) ready.remove(session)
        val previous = active.remove(session) ?: return
        running.filterValues { it === previous }.keys.forEach { it.cancel() }
        previous.publish(emptyList())
    }

    fun forget(session: String) {
        retire(session)
        held.removeAll { it.sessionId == session }
        requests.entries.removeAll { it.value.sessionId == session }
    }

    fun disconnect() {
        sender = null
        clientId = null
        ready.clear()
        requests.clear()
        answered.clear()
        held.clear()
        submitting.clear()
        active.keys.toList().forEach { retire(it) }
    }

    fun host(event: HostEvent?, unary: HttpUnary?, subscribed: (String) -> Boolean) {
        when (event) {
            null -> disconnect()
            is HostReadyEvent -> {
                disconnect()
                clientId = event.clientId
                sender = unary
            }
            is HostRequestCancelledEvent -> {
                submitting.remove(event.eventId)
                requests.remove(event.eventId)?.let { held.remove(it); refresh(it.sessionId) }
            }
            is ApprovalRequestedEvent -> receive(event.request.sessionId, event.request.eventId, event, subscribed)
            is UserQuestionRequestedEvent -> receive(event.request.sessionId, event.request.eventId, event, subscribed)
            else -> Unit
        }
    }

    private fun receive(session: String, id: String, event: HostEvent, subscribed: (String) -> Boolean) {
        if (sender == null || id.isBlank() || !subscribed(session) || id in answered || id in requests) return
        requests[id] = PendingHostRequest(session, id, event)
        refresh(session)
    }

    private fun refresh(session: String) {
        active[session]?.publish(requests.values.filter { it.sessionId == session })
    }

    private fun current(actions: SessionActions): HttpUnary {
        if (active[actions.sessionId] !== actions || !eligible(actions.sessionId)) throw RetiredSessionOperation()
        return sender ?: throw RetiredSessionOperation()
    }

    suspend fun hold(actions: SessionActions, ticket: PendingHostRequest, timeoutId: String): Boolean {
        synchronized(lock) {
            current(actions)
            if (ticket.sessionId != actions.sessionId || requests[ticket.eventId] !== ticket || !held.add(ticket)) return false
        }
        var confirmed = false
        try {
            val result = execute(actions, "userQuestions/holdTimeout", buildJsonObject {
                put("agentId", actions.sessionId)
                put("id", timeoutId)
            }, ticket, settle = false)
            confirmed = result == JsonPrimitive(true)
            return confirmed
        } finally {
            if (!confirmed) synchronized(lock) { held.remove(ticket) }
        }
    }

    suspend fun respond(actions: SessionActions, request: PendingHostRequest, outcome: JsonObject) {
        val id = synchronized(lock) {
            current(actions)
            if (request.sessionId != actions.sessionId || requests[request.eventId] !== request) {
                throw RetiredSessionOperation()
            }
            clientId ?: throw RetiredSessionOperation()
        }
        execute(actions, "\$events/result", buildJsonObject {
            put("clientId", id)
            put("eventId", request.eventId)
            put("outcome", outcome)
        }, request)
    }

    suspend fun execute(
        actions: SessionActions,
        endpoint: String,
        args: JsonObject,
        ticket: PendingHostRequest? = null,
        settle: Boolean = true,
    ): JsonElement? {
        val unary = synchronized(lock) { current(actions) }
        val request = args["request"] as? JsonObject
        fun field(name: String): String {
            val value = request?.get(name) as? JsonPrimitive
            require(value != null && value.isString && value.content.isNotBlank()) { "Invalid $name" }
            return value.content
        }
        if (endpoint == "session/selectModel" || endpoint == "session/prompt" ||
            endpoint == "session/cancel" || endpoint == "session/fork"
        ) {
            require(field("sessionId") == actions.sessionId) { "Command belongs to another session" }
        }
        if (endpoint == "commands/execute" || endpoint == "commands/list") {
            require(args["agentId"] == JsonPrimitive(actions.sessionId))
        }
        val line = (args["line"] as? JsonPrimitive)?.content.orEmpty()
        val timeout = if (endpoint == "commands/execute" && line.takeWhile { !it.isWhitespace() } == "/compact") {
            30.minutes
        } else null
        val key = when (endpoint) {
            "commands/execute" -> endpoint
            "session/prompt" -> "prompt:" + field("requestId")
            "session/cancel", "session/fork", "session/selectModel" -> endpoint
            "session/updateQueue" -> "queue:" + field("sessionId") + ":" + field("itemId")
            else -> null
        }?.let { actions to it }
        var dispatched: Call? = null
        try {
            val result = unary.call(endpoint, args, timeout) { call, callback ->
                synchronized(lock) {
                    current(actions)
                    if (ticket != null && requests[ticket.eventId] !== ticket) throw RetiredSessionOperation()
                    if (key != null && !inFlight.add(key)) throw DshProtocolException("Operation already in flight")
                    dispatched = call
                    running[call] = actions
                    call.enqueue(callback)
                    if (settle && ticket != null) {
                        held.remove(ticket)
                        // Claim exactly once on this connection, including ambiguous network failures.
                        requests.remove(ticket.eventId)
                        answered.add(ticket.eventId)
                        submitting[ticket.eventId] = ticket
                        refresh(actions.sessionId)
                    }
                }
            }
            return when (result) {
                is DshRpcResult.Ok -> result.value
                is DshRpcResult.Error -> {
                    // Only an explicit refusal can reopen a card. An ambiguous network
                    // failure, cancellation or new registration must never replay a write.
                    synchronized(lock) {
                        if (settle && ticket != null && submitting[ticket.eventId] === ticket &&
                            active[ticket.sessionId] === actions && eligible(ticket.sessionId)
                        ) {
                            answered.remove(ticket.eventId)
                            requests[ticket.eventId] = PendingHostRequest(ticket.sessionId, ticket.eventId, ticket.event)
                            refresh(ticket.sessionId)
                        }
                    }
                    throw result.error
                }
            }
        } finally {
            synchronized(lock) {
                if (settle && ticket != null && submitting[ticket.eventId] === ticket) submitting.remove(ticket.eventId)
                dispatched?.let {
                    running.remove(it)
                    if (key != null) inFlight.remove(key)
                }
                // Retirement takes precedence over even an HTTP failure. Never report an
                // old host's success or error against a new selection with the same ID.
                current(actions)
            }
        }
    }
}

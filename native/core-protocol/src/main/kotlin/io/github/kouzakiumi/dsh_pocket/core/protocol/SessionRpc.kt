package io.github.kouzakiumi.dsh_pocket.core.protocol

import io.github.kouzakiumi.dsh_pocket.nativeclient.ApprovalRequestedEvent
import io.github.kouzakiumi.dsh_pocket.nativeclient.HostEvent
import io.github.kouzakiumi.dsh_pocket.nativeclient.HostReadyEvent
import io.github.kouzakiumi.dsh_pocket.nativeclient.HostRequestCancelledEvent
import io.github.kouzakiumi.dsh_pocket.nativeclient.MuxStreamListener
import io.github.kouzakiumi.dsh_pocket.nativeclient.MuxStreamOpener
import io.github.kouzakiumi.dsh_pocket.nativeclient.SessionProjections as WireProjections
import io.github.kouzakiumi.dsh_pocket.nativeclient.SessionHeader
import io.github.kouzakiumi.dsh_pocket.nativeclient.UserQuestionRequestedEvent
import io.github.kouzakiumi.dsh_pocket.nativeclient.jArr
import io.github.kouzakiumi.dsh_pocket.nativeclient.jInt
import io.github.kouzakiumi.dsh_pocket.nativeclient.jObj
import io.github.kouzakiumi.dsh_pocket.nativeclient.jStr
import io.github.kouzakiumi.dsh_pocket.nativeclient.objectList
import java.io.Closeable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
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

    /** Timed questions from the Host's `userQuestions` projection that only accept a late reply. */
    private val continued = MutableStateFlow<List<ContinuedQuestion>>(emptyList())
    val continuedQuestions = continued.asStateFlow()
    internal fun publishContinued(values: List<ContinuedQuestion>) { continued.value = values }

    /** A first edit can hold a blocking question, never a timed tool wait or an approval. */
    suspend fun holdQuestion(request: PendingHostRequest): Boolean {
        val question = (request.event as? UserQuestionRequestedEvent)?.request ?: return false
        val id = question.timeoutId ?: return false
        return try {
            owner.hold(this, request, id)
        } catch (_: DshException) {
            // A failed or refused hold settles nothing; the next edit or pause tap may retry.
            false
        }
    }

    /** Explicit pause button or user gesture asking the Host to stop this blocking deadline. */
    suspend fun holdQuestionTimeout(request: PendingHostRequest): Boolean = holdQuestion(request)

    /**
     * Observes `userQuestions/watchTimeout` on the existing socket for a still-pending ticket.
     * Never rejects locally on expiry and never reopens after normal completion. Returns null
     * when the ticket is not a pending blocking timeout question on this registration.
     */
    fun watchQuestionTimeout(request: PendingHostRequest, listener: QuestionTimeoutListener): Closeable? =
        owner.watchTimeout(this, request, listener)

    /**
     * Answers one `continued` question from [continuedQuestions] via `userQuestions/answer`.
     * Validates the full batch against the projected questions and binds the call to this
     * session's current actions and Host binding. Never reuses a waterfall eventId.
     */
    suspend fun answerContinued(question: ContinuedQuestion, answers: List<QuestionAnswer>): Boolean {
        require(question.sessionId == sessionId) { "Continued question belongs to another session" }
        val current = continued.value.firstOrNull { it.callId == question.callId } ?: throw RetiredSessionOperation()
        val batch = HostOutcome.Answers.of(current.draftRequest(), answers)
        val value = batch.toJson()["value"] as JsonObject
        val result = owner.execute(this, "userQuestions/answer", buildJsonObject {
            put("agentId", sessionId)
            put("callId", current.callId)
            put("answer", value)
        })
        return result == JsonPrimitive(true)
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
    private var streamOpener: MuxStreamOpener? = null
    private var controlStream: Closeable? = null
    private class TimeoutWatch(val handle: Closeable, val sessionId: String, val eventId: String)
    private val timeoutStreams = mutableMapOf<Closeable, TimeoutWatch>()
    private val continuedProjections = mutableMapOf<String, WireProjections>()

    fun actions(session: String): SessionActions? {
        if (session !in ready || sender == null || !eligible(session)) return null
        active[session]?.let { return it }
        return SessionActions(session, this).also {
            active[session] = it
            refresh(session)
            publishContinuedFor(session)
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
        timeoutStreams.values.filter { it.sessionId == session }.map { it.handle }.toList()
            .forEach { closeTimeoutStream(it) }
        if (!keepSnapshot) continuedProjections.remove(session)
        val previous = active.remove(session)
        if (previous != null) {
            running.filterValues { it === previous }.keys.forEach { it.cancel() }
            previous.publish(emptyList())
            previous.publishContinued(emptyList())
        }
    }

    fun forget(session: String) {
        retire(session)
        continuedProjections.remove(session)
        held.removeAll { it.sessionId == session }
        requests.entries.removeAll { it.value.sessionId == session }
    }

    fun disconnect() {
        sender = null
        clientId = null
        streamOpener = null
        controlStream?.let { runCatching { it.close() } }
        controlStream = null
        timeoutStreams.values.map { it.handle }.toList().forEach { runCatching { it.close() } }
        timeoutStreams.clear()
        continuedProjections.clear()
        ready.clear()
        requests.clear()
        answered.clear()
        held.clear()
        submitting.clear()
        active.keys.toList().forEach { retire(it) }
    }

    fun host(event: HostEvent?, unary: HttpUnary?, opener: MuxStreamOpener? = null, subscribed: (String) -> Boolean) {
        when (event) {
            null -> disconnect()
            is HostReadyEvent -> {
                disconnect()
                clientId = event.clientId
                sender = unary
                streamOpener = opener
                if (opener != null) openControlStream(opener)
            }
            is HostRequestCancelledEvent -> {
                submitting.remove(event.eventId)
                requests.remove(event.eventId)?.let {
                    held.remove(it)
                    closeTimeoutWatch(event.eventId)
                    refresh(it.sessionId)
                }
            }
            is ApprovalRequestedEvent -> receive(event.request.sessionId, event.request.eventId, event, subscribed)
            is UserQuestionRequestedEvent -> receive(event.request.sessionId, event.request.eventId, event, subscribed)
            else -> Unit
        }
    }

    /** Seeds or updates `userQuestions` projections from a follow snapshot. */
    fun projections(session: String, projections: WireProjections) {
        synchronized(lock) {
            if (sender == null || session !in ready) return
            val previous = continuedProjections[session]
            if (previous == null || projections.asOfSeq >= previous.asOfSeq) {
                continuedProjections[session] = projections
                publishContinuedFor(session)
            }
        }
    }

    private fun openControlStream(opener: MuxStreamOpener) {
        val handle = opener("session/control", JSONObject(), object : MuxStreamListener {
            override fun onItem(value: Any?) {
                val map = value as? JSONObject ?: return
                synchronized(lock) {
                    if (sender == null) return
                    when (map.optString("type")) {
                        "baseline" -> {
                            val blocks = jObj(jObj(map, "value"), "projections") ?: return
                            for (key in blocks.keys()) {
                                val block = blocks.opt(key) ?: continue
                                val parsed = WireProjections.fromJson(block)
                                val previous = continuedProjections[key]
                                if (previous == null || parsed.asOfSeq >= previous.asOfSeq) {
                                    continuedProjections[key] = parsed
                                    publishContinuedFor(key)
                                }
                            }
                        }
                        else -> {
                            val sessionId = jStr(map, "sessionId") ?: return
                            val seq = jInt(map, "seq") ?: -1
                            val changes = jArr(map, "changes")
                            val entries: List<Pair<String, Any?>> = if (changes != null) {
                                objectList(changes).mapNotNull { entry ->
                                    val name = jStr(entry, "key")?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                                    name to entry.opt("val")
                                }
                            } else {
                                val name = jStr(map, "key")?.takeIf { it.isNotEmpty() } ?: return
                                listOf(name to map.opt("value"))
                            }
                            if (entries.isEmpty()) return
                            var next = continuedProjections[sessionId] ?: WireProjections(-1, JSONObject(), null)
                            for ((name, value) in entries) next = next.withValue(name, value, seq)
                            continuedProjections[sessionId] = next
                            publishContinuedFor(sessionId)
                        }
                    }
                }
            }

            override fun onEnd() {
                synchronized(lock) { controlStream = null }
            }

            override fun onError() {
                // Socket failure also reaches host(null) -> disconnect().
                synchronized(lock) { controlStream = null }
            }

            override fun onLost() {
                synchronized(lock) { controlStream = null }
            }
        })
        controlStream = handle
    }

    private fun publishContinuedFor(session: String) {
        val action = active[session] ?: return
        val raw = continuedProjections[session]?.let { jObj(it.values, "userQuestions") }
        action.publishContinued(ContinuedQuestion.fromProjection(session, raw))
    }

    fun watchTimeout(actions: SessionActions, ticket: PendingHostRequest, listener: QuestionTimeoutListener): Closeable? {
        return synchronized(lock) {
            current(actions)
            if (ticket.sessionId != actions.sessionId || requests[ticket.eventId] !== ticket) return null
            val question = (ticket.event as? UserQuestionRequestedEvent)?.request ?: return null
            val timeoutId = question.timeoutId ?: return null
            val opener = streamOpener ?: return null
            var opened: Closeable? = null
            val handle = opener("userQuestions/watchTimeout", JSONObject()
                .put("agentId", actions.sessionId).put("id", timeoutId), object : MuxStreamListener {
                private fun live(): Boolean = synchronized(lock) {
                    sender != null && active[actions.sessionId] === actions && requests[ticket.eventId] === ticket
                }

                override fun onItem(value: Any?) {
                    if (!live()) return
                    val frame = value as? JSONObject
                    if (frame != null && frame.optBoolean("held", false)) {
                        listener.onHeld()
                        return
                    }
                    val rawMs = frame?.opt("remainingMs")
                    val ms = when (rawMs) {
                        is Int -> rawMs.toLong().takeIf { it >= 0 }
                        is Long -> rawMs.takeIf { it >= 0 }
                        else -> null
                    }
                    if (ms == null) {
                        opened?.let { closeTimeoutStream(it) }
                        listener.onError()
                    } else {
                        listener.onRemaining(ms)
                    }
                }

                override fun onEnd() {
                    opened?.let { closeTimeoutStream(it) }
                    if (live()) {
                        listener.onEnd()
                    }
                }

                override fun onError() {
                    opened?.let { closeTimeoutStream(it) }
                    if (live()) listener.onError()
                }

                override fun onLost() {
                    opened?.let { closeTimeoutStream(it) }
                    if (live()) listener.onError()
                }
            })
            opened = handle
            timeoutStreams[handle] = TimeoutWatch(handle, actions.sessionId, ticket.eventId)
            handle
        }
    }

    private fun closeTimeoutWatch(eventId: String) {
        timeoutStreams.values.filter { it.eventId == eventId }.map { it.handle }.toList()
            .forEach { closeTimeoutStream(it) }
    }

    private fun closeTimeoutStream(handle: Closeable) {
        timeoutStreams.remove(handle)
        runCatching { handle.close() }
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
        if (endpoint == "userQuestions/answer" || endpoint == "userQuestions/holdTimeout") {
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
            "userQuestions/answer" -> "continued:" + (args["callId"] as? JsonPrimitive)?.content.orEmpty()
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
                        closeTimeoutWatch(ticket.eventId)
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

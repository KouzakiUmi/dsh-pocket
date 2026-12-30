package io.github.kouzakiumi.dsh_pocket.core.protocol

import io.github.kouzakiumi.dsh_pocket.nativeclient.ApprovalRequestedEvent
import io.github.kouzakiumi.dsh_pocket.nativeclient.HostEvent
import io.github.kouzakiumi.dsh_pocket.nativeclient.HostReadyEvent
import io.github.kouzakiumi.dsh_pocket.nativeclient.HostRequestCancelledEvent
import io.github.kouzakiumi.dsh_pocket.nativeclient.ModelSelection
import io.github.kouzakiumi.dsh_pocket.nativeclient.MuxStreamListener
import io.github.kouzakiumi.dsh_pocket.nativeclient.MuxStreamOpener
import io.github.kouzakiumi.dsh_pocket.nativeclient.NativeTimelineProjection
import io.github.kouzakiumi.dsh_pocket.nativeclient.SessionProjections as WireProjections
import io.github.kouzakiumi.dsh_pocket.nativeclient.UsageTracker
import io.github.kouzakiumi.dsh_pocket.nativeclient.SessionHeader
import io.github.kouzakiumi.dsh_pocket.nativeclient.UserQuestionRequestedEvent
import io.github.kouzakiumi.dsh_pocket.nativeclient.jArr
import io.github.kouzakiumi.dsh_pocket.nativeclient.jInt
import io.github.kouzakiumi.dsh_pocket.nativeclient.jObj
import io.github.kouzakiumi.dsh_pocket.nativeclient.jStr
import io.github.kouzakiumi.dsh_pocket.nativeclient.objectList
import java.io.Closeable
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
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
import kotlin.time.Duration.Companion.seconds

internal fun interface SessionRpc {
    suspend fun call(endpoint: String, args: JsonObject): JsonElement?

    /** Only an unavailable binary route returns null. Other failures have unknown effects. */
    suspend fun stageBinary(name: String, bytes: ByteArray): JsonObject? = null
}

/** A retired operation might already have reached the server. Never replay it automatically. */
class RetiredSessionOperation : CancellationException("Session operation is no longer current")

/** Identity matters: a redelivery on the next socket can reuse both eventId and clientId. */
class PendingHostRequest internal constructor(
    val sessionId: String,
    val eventId: String,
    val event: HostEvent,
)

/** Identity belongs to one session/control cut, even if a replacement has the same preset ID. */
class SessionPreset internal constructor(val id: String?, val selectable: Boolean)

/** A present snapshot with no selection means the session explicitly cleared its override. */
data class SessionModelSnapshot(val asOfSeq: Int, val selection: ModelSelection?)

private const val MODEL_KEY = "modelSelection"

private fun modelSnapshot(seq: Int, raw: Any?): SessionModelSnapshot? {
    if (raw === JSONObject.NULL) return SessionModelSnapshot(seq, null)
    val block = raw as? JSONObject ?: return null
    // Keep the same next / lastUsed order as SessionDirectory. Older hosts can omit next.
    val route = when {
        !block.isNull("next") -> block.opt("next")
        !block.isNull("lastUsed") -> block.opt("lastUsed")
        block.has("next") || block.has("lastUsed") -> return SessionModelSnapshot(seq, null)
        else -> return null
    }
    val selected = ModelSelection.fromJson(route) ?: return null
    if (selected.provider.isBlank() || selected.model.isBlank()) return null
    return SessionModelSnapshot(seq, selected)
}

/** One live registration. A replaced holder cannot use its old commands or answer a new request. */
class SessionActions internal constructor(
    val sessionId: String,
    private val owner: SessionControls,
) {
    private val rpc = object : SessionRpc {
        override suspend fun call(endpoint: String, args: JsonObject) =
            owner.execute(this@SessionActions, endpoint, args)

        override suspend fun stageBinary(name: String, bytes: ByteArray) =
            owner.stageBinary(this@SessionActions, name, bytes)
    }
    val commands = SessionCommands(sessionId, rpc)
    val directory = SessionDirectory(rpc)
    private val modelState = MutableStateFlow<SessionModelSnapshot?>(null)
    /** The model for the next request. Null until follow or control supplies the projection. */
    val currentModel = modelState.asStateFlow()
    internal fun publishModel(snapshot: SessionModelSnapshot?) { modelState.value = snapshot }

    private val presetState = MutableStateFlow<SessionPreset?>(null)
    val preset = presetState.asStateFlow()
    internal fun publishPreset(block: WireProjections?) {
        presetState.value = block?.let {
            SessionPreset(it.agentPreset?.takeIf(String::isNotBlank),
                it.values.opt("agentPresetSelectable") == true &&
                    it.values.optJSONObject("sessionListMetadata")?.opt("blank") == false)
        }
    }

    /** Only session/control confirms the current value. Never replay an ambiguous receipt. */
    suspend fun selectPreset(shown: SessionPreset, id: String) {
        require(id.isNotBlank() && id != shown.id)
        if (!shown.selectable || preset.value !== shown) throw RetiredSessionOperation()
        owner.execute(this, "agentPresets/select", buildJsonObject {
            put("agentId", sessionId)
            put("agentPreset", id)
        }, shownPreset = shown)
    }
    internal val usageTracker = UsageTracker()
    val usage = usageTracker.state
    fun retryUsage() = usageTracker.retry()

    /** Read only the current registration's missing baseline. Subsequent deltas arrive on session/control. */
    suspend fun seedUsage(ticket: Long) {
        if (usage.value.seed != ticket) return
        val block = try {
            directory.projections(sessionId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            usageTracker.failed(ticket)
            return
        }
        usageTracker.seed(ticket, block?.let {
            val fields = JSONObject()
            for (key in listOf("tokenUsage", "contextPressure", "contextBreakdown", "sessionStats")) {
                val row = it.values[key] as? JsonObject ?: continue
                fields.put(key, JSONObject(row.toString()))
            }
            WireProjections(it.asOfSeq, fields)
        })
    }

    private val requests = MutableStateFlow<List<PendingHostRequest>>(emptyList())
    val pending = requests.asStateFlow()
    internal fun publish(values: List<PendingHostRequest>) { requests.value = values }

    /** Timed questions from the Host's `userQuestions` projection that only accept a late reply. */
    private val continued = MutableStateFlow<List<ContinuedQuestion>>(emptyList())
    val continuedQuestions = continued.asStateFlow()
    private val timelineProjection = MutableStateFlow<NativeTimelineProjection?>(null)
    val timeline = timelineProjection.asStateFlow()
    internal fun publishTimeline(value: NativeTimelineProjection?) { timelineProjection.value = value }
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
        owner.openQuestionStream(this, request, listener, claimWait = false)

    /**
     * Claim a timed tool wait only while its card is visible. The Host starts the countdown
     * and decides when to continue. Closing this handle releases the claim without answering.
     */
    fun claimQuestionWait(request: PendingHostRequest, listener: QuestionTimeoutListener): Closeable? =
        owner.openQuestionStream(this, request, listener, claimWait = true)

    /**
     * Answers one `continued` question from [continuedQuestions] via `userQuestions/answer`.
     * Validates the full batch against the projected questions and binds the call to this
     * session's current actions and Host binding. Never reuses a waterfall eventId.
     */
    suspend fun answerContinued(question: ContinuedQuestion, answers: List<QuestionAnswer>): Boolean {
        require(question.sessionId == sessionId) { "Continued question belongs to another session" }
        // The Host can reuse even the full question content after a reconnect.
        val current = continued.value.firstOrNull { it === question } ?: throw RetiredSessionOperation()
        val batch = HostOutcome.Answers.of(current.draftRequest(), answers)
        val value = batch.toJson()["value"] as JsonObject
        val result = owner.execute(this, "userQuestions/answer", buildJsonObject {
            put("agentId", sessionId)
            put("callId", current.callId)
            put("answer", value)
        }, continuedQuestion = current)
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
    private val controlRetryBaseMs: Long = DEFAULT_CONTROL_RETRY_BASE_MS,
) {
    init {
        require(controlRetryBaseMs > 0) { "controlRetryBaseMs must be positive" }
    }
    private var clientId: String? = null
    private var sender: SessionSender? = null
    private val active = mutableMapOf<String, SessionActions>()
    private val ready = mutableSetOf<String>()
    private val requests = linkedMapOf<String, PendingHostRequest>()
    private val answered = mutableSetOf<String>()
    private val held = mutableSetOf<PendingHostRequest>()
    private val submitting = mutableMapOf<String, PendingHostRequest>()
    private val running = mutableMapOf<SessionDispatch, SessionActions>()
    private val inFlight = mutableSetOf<Pair<SessionActions, String>>()
    private var streamOpener: MuxStreamOpener? = null
    private var controlStream: Closeable? = null
    private var controlListenerToken: Any? = null
    private var controlRetry: ScheduledFuture<*>? = null
    private var controlRetryAttempt = 0
    private var controlHasBaseline = false
    private val controlCut = mutableMapOf<String, WireProjections>()
    // Track the model's own sequence. A newer title or usage delta cannot confirm an old model.
    private val modelCuts = mutableMapOf<String, SessionModelSnapshot>()
    // Timeline owns its sequence. A newer change to another projection must not swallow its
    // delta. Defer converting payloads for unrelated resident sessions until they are selected.
    private class TimelineCut(val seq: Int, val raw: Any?) {
        val projection by lazy { NativeTimelineProjection.fromWire(seq, raw) }
    }
    private val timelines = mutableMapOf<String, TimelineCut>()
    private val followProjections = mutableMapOf<String, WireProjections>()
    private val questionStreams = mutableMapOf<Closeable, PendingHostRequest>()

    fun actions(session: String): SessionActions? {
        if (session !in ready || sender == null || !eligible(session)) return null
        active[session]?.let { return it }
        return SessionActions(session, this).also {
            active[session] = it
            it.publishModel(modelCuts[session])
            followProjections[session]?.let(it.usageTracker::follow)
            if (controlHasBaseline) it.usageTracker.baseline(controlCut[session])
            if (controlHasBaseline) it.publishPreset(controlCut[session])
            publishTimelineFor(session)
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
        closeQuestionStreams { it.sessionId == session }
        if (!keepSnapshot) {
            controlCut.remove(session)
            modelCuts.remove(session)
            timelines.remove(session)
            followProjections.remove(session)
        }
        val previous = active.remove(session)
        if (previous != null) {
            running.filterValues { it === previous }.keys.forEach { it.cancel() }
            previous.publish(emptyList())
            previous.publishContinued(emptyList())
            previous.publishTimeline(null)
            previous.publishModel(null)
            previous.publishPreset(null)
            previous.usageTracker.retire()
        }
    }

    fun forget(session: String) {
        retire(session)
        controlCut.remove(session)
        followProjections.remove(session)
        held.removeAll { it.sessionId == session }
        requests.entries.removeAll { it.value.sessionId == session }
    }

    fun disconnect() {
        synchronized(lock) {
            disconnectLocked()
        }
    }

    private fun disconnectLocked() {
        sender = null
        clientId = null
        streamOpener = null
        controlListenerToken = null
        controlRetry?.cancel(false)
        controlRetry = null
        controlRetryAttempt = 0
        controlStream?.let { runCatching { it.close() } }
        controlStream = null
        controlCut.clear()
        modelCuts.clear()
        timelines.clear()
        followProjections.clear()
        controlHasBaseline = false
        closeQuestionStreams { true }
        ready.clear()
        requests.clear()
        answered.clear()
        held.clear()
        submitting.clear()
        active.keys.toList().forEach { retire(it) }
    }

    fun host(event: HostEvent?, unary: SessionSender?, opener: MuxStreamOpener? = null, subscribed: (String) -> Boolean) {
        when (event) {
            null -> disconnect()
            is HostReadyEvent -> {
                disconnect()
                clientId = event.clientId
                sender = unary
                streamOpener = opener
                if (opener != null) attachControlStream(opener)
            }
            is HostRequestCancelledEvent -> cancelRequest(event.eventId)
            is ApprovalRequestedEvent -> receive(event.request.sessionId, event.request.eventId, event, subscribed)
            is UserQuestionRequestedEvent -> receive(event.request.sessionId, event.request.eventId, event, subscribed)
            else -> Unit
        }
    }

    private fun cancelRequest(eventId: String) {
        submitting.remove(eventId)
        val ticket = requests.remove(eventId) ?: return
        held.remove(ticket)
        closeQuestionStreams { it === ticket }
        refresh(ticket.sessionId)
    }

    /** Seeds or updates follow-snapshot projections; never opens or replaces `session/control`. */
    fun projections(session: String, projections: WireProjections) {
        synchronized(lock) {
            if (sender == null || session !in ready) return
            val previous = followProjections[session]
            if (previous == null || projections.asOfSeq >= previous.asOfSeq) {
                followProjections[session] = projections
                if (previous !== projections && mergeModel(session, projections.asOfSeq, projections.values.opt(MODEL_KEY))) {
                    active[session]?.publishModel(modelCuts[session])
                }
                if (previous !== projections) active[session]?.usageTracker?.follow(projections)
                if (previous !== projections && session in timelines) publishTimelineFor(session)
                publishContinuedFor(session)
            }
        }
    }

    private fun mergeModel(session: String, seq: Int, value: Any?): Boolean {
        if (seq <= (modelCuts[session]?.asOfSeq ?: Int.MIN_VALUE)) return false
        modelCuts[session] = modelSnapshot(seq, value) ?: return false
        return true
    }

    private fun publishTimelineFor(session: String) {
        val action = active[session] ?: return
        val cut = timelines[session]
        val follow = followProjections[session]
        action.publishTimeline(when {
            cut == null && controlHasBaseline -> NativeTimelineProjection(-1, null, needsSeed = true)
            cut == null -> null
            follow != null && follow.has("timeline") && follow.asOfSeq > cut.seq -> null
            else -> cut.projection
        })
    }

    /**
     * Attaches one `session/control` stream on the current socket. Mirrors Dart `SessionControlHub`:
     * an end/error detaches only the current stream, clears the cut and retries with capped exponential
     * backoff on the same socket; `onLost` (physical socket loss) never schedules a retry because
     * `host(null)`/`disconnect()` and the next `HostReadyEvent` own socket generation changes.
     */
    private fun attachControlStream(opener: MuxStreamOpener) {
        synchronized(lock) {
            if (sender == null || streamOpener !== opener || controlStream != null) return
            controlRetry?.cancel(false)
            controlRetry = null
            controlListenerToken = null
            val token = Any()
            controlListenerToken = token
            val handle = opener("session/control", JSONObject(), object : MuxStreamListener {
                override fun onItem(value: Any?) {
                    val map = value as? JSONObject ?: return
                    synchronized(lock) {
                        if (token !== controlListenerToken || sender == null) return
                        controlRetryAttempt = 0
                        when (map.optString("type")) {
                            "baseline" -> {
                                val blocks = jObj(jObj(map, "value"), "projections") ?: return
                                // A baseline starts a fresh cut; it never merges against the previous cut.
                                val next = HashMap<String, WireProjections>()
                                for (key in blocks.keys()) {
                                    val block = blocks.opt(key) ?: continue
                                    next[key] = WireProjections.fromJson(block)
                                }
                                controlCut.clear()
                                controlCut.putAll(next)
                                // A fresh control generation replaces the previous one. The same
                                // socket's follow snapshot may be newer or cover a cold session.
                                modelCuts.clear()
                                timelines.clear()
                                for ((id, block) in next) {
                                    mergeModel(id, block.asOfSeq, block.values.opt(MODEL_KEY))
                                    timelines[id] = TimelineCut(block.asOfSeq, block.values.opt("timeline"))
                                }
                                for ((id, block) in followProjections) {
                                    mergeModel(id, block.asOfSeq, block.values.opt(MODEL_KEY))
                                }
                                controlHasBaseline = true
                                active.keys.toList().forEach {
                                    active[it]?.publishModel(modelCuts[it])
                                    active[it]?.usageTracker?.baseline(next[it])
                                    active[it]?.publishPreset(next[it])
                                    publishTimelineFor(it)
                                    publishContinuedFor(it)
                                }
                            }
                            else -> {
                                // Deltas before the fresh baseline cannot seed or block a cut.
                                if (!controlHasBaseline) return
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
                                active[sessionId]?.usageTracker?.change(seq, entries)
                                val model = entries.lastOrNull { it.first == MODEL_KEY }
                                if (model != null && seq >= 0 && mergeModel(sessionId, seq, model.second)) {
                                    active[sessionId]?.publishModel(modelCuts[sessionId])
                                }
                                val timeline = entries.lastOrNull { it.first == "timeline" }
                                if (timeline != null && seq > (timelines[sessionId]?.seq ?: -1)) {
                                    val cut = TimelineCut(seq, timeline.second)
                                    timelines[sessionId] = cut
                                    publishTimelineFor(sessionId)
                                }
                                var next = controlCut[sessionId] ?: WireProjections(-1, JSONObject(), null)
                                val presetChanged = seq >= next.asOfSeq && entries.any { (name, _) ->
                                    name == "agentPreset" || name == "agentPresetSelectable" || name == "sessionListMetadata"
                                }
                                for ((name, value) in entries) next = next.withValue(name, value, seq)
                                controlCut[sessionId] = next
                                if (presetChanged) active[sessionId]?.publishPreset(next)
                                publishContinuedFor(sessionId)
                            }
                        }
                    }
                }

                override fun onEnd() = onControlDetached(token, opener, retry = true)

                override fun onError() = onControlDetached(token, opener, retry = true)

                override fun onRefused() = onControlDetached(token, opener, retry = false)

                override fun onLost() = onControlDetached(token, opener, retry = false)
            })
            if (token === controlListenerToken && sender != null) controlStream = handle
            else runCatching { handle.close() }
        }
    }

    private fun onControlDetached(token: Any, opener: MuxStreamOpener, retry: Boolean) {
        synchronized(lock) {
            if (token !== controlListenerToken) return
            controlListenerToken = null
            val previous = controlStream
            controlStream = null
            previous?.let { runCatching { it.close() } }
            controlCut.clear()
            timelines.clear()
            controlHasBaseline = false
            active.keys.toList().forEach {
                active[it]?.publishPreset(null)
                publishContinuedFor(it)
            }
            if (retry && sender != null && streamOpener === opener) scheduleControlRetryLocked(opener)
        }
    }

    private fun scheduleControlRetryLocked(opener: MuxStreamOpener) {
        if (controlRetry != null || controlStream != null || sender == null || streamOpener !== opener) return
        val shift = controlRetryAttempt.coerceIn(0, 4)
        controlRetryAttempt++
        val delayMs = (controlRetryBaseMs * (1L shl shift)).coerceAtMost(60_000L)
        controlRetry = CONTROL_RETRY_EXECUTOR.schedule({
            synchronized(lock) {
                controlRetry = null
                // Still the same socket and no stream attached in the meantime: never open a duplicate.
                if (sender == null || streamOpener !== opener || controlStream != null) return@synchronized
                attachControlStream(opener)
            }
        }, delayMs, TimeUnit.MILLISECONDS)
    }

    private fun publishContinuedFor(session: String) {
        val action = active[session] ?: return
        val effective = controlCut[session] ?: followProjections[session]
        val raw = effective?.let { jObj(it.values, "userQuestions") }
        val questions = ContinuedQuestion.fromProjection(session, raw, action.continuedQuestions.value)
        // Control and waterfall streams can arrive in either order. Once the tool has
        // continued, only the late-reply path is valid, even if cancellation is delayed.
        if (questions.isNotEmpty() && (requests.isNotEmpty() || submitting.isNotEmpty())) {
            val ids = questions.mapTo(mutableSetOf()) { it.callId }
            fun superseded(ticket: PendingHostRequest): Boolean {
                if (ticket.sessionId != session) return false
                val request = (ticket.event as? UserQuestionRequestedEvent)?.request ?: return false
                return request.timedWaitCallId?.let { it in ids } == true
            }
            requests.values.filter(::superseded).forEach { cancelRequest(it.eventId) }
            // A late refusal of a pending HTTP reply must not restore the retired card.
            submitting.entries.removeAll { superseded(it.value) }
        }
        action.publishContinued(questions)
    }

    companion object {
        internal const val DEFAULT_CONTROL_RETRY_BASE_MS: Long = 250L
        private val CONTROL_RETRY_EXECUTOR = ScheduledThreadPoolExecutor(1) { task ->
            Thread(task, "session-control-retry").apply { isDaemon = true }
        }.apply {
            removeOnCancelPolicy = true
            setExecuteExistingDelayedTasksAfterShutdownPolicy(false)
        }
    }

    fun openQuestionStream(
        actions: SessionActions,
        ticket: PendingHostRequest,
        listener: QuestionTimeoutListener,
        claimWait: Boolean,
    ): Closeable? = synchronized(lock) {
        current(actions)
        if (ticket.sessionId != actions.sessionId || requests[ticket.eventId] !== ticket) return null
        val question = (ticket.event as? UserQuestionRequestedEvent)?.request ?: return null
        val args = JSONObject().put("agentId", actions.sessionId)
        val endpoint = if (claimWait) {
            val callId = question.timedWaitCallId ?: return null
            if (ticket in questionStreams.values) return null
            args.put("callId", callId)
            "userQuestions/attachWait"
        } else {
            args.put("id", question.timeoutId ?: return null)
            "userQuestions/watchTimeout"
        }

        // MuxStreamOpener posts callbacks asynchronously. Unregister under the same lock as
        // retirement so queued frames cannot reach a closed card, even on the same ticket.
        val opener = streamOpener ?: return null
        lateinit var handle: Closeable
        handle = opener(endpoint, args, object : MuxStreamListener {
            override fun onItem(value: Any?) {
                synchronized(lock) {
                    if (questionStreams[handle] !== ticket) return
                    val frame = value as? JSONObject
                    if (!claimWait && frame?.optBoolean("held", false) == true) {
                        listener.onHeld()
                        return
                    }
                    val ms = when (val raw = frame?.opt("remainingMs")) {
                        is Int -> raw.toLong()
                        is Long -> raw
                        else -> null
                    }
                    if (ms == null || ms < 0) onError() else listener.onRemaining(ms)
                }
            }

            private fun finish(notify: () -> Unit) {
                synchronized(lock) {
                    if (questionStreams[handle] !== ticket) return
                    closeQuestionStream(handle)
                    notify()
                }
            }

            override fun onEnd() = finish(listener::onEnd)
            override fun onError() = finish(listener::onError)
            override fun onLost() = onError()
        })
        questionStreams[handle] = ticket
        Closeable { synchronized(lock) { closeQuestionStream(handle) } }
    }

    private fun closeQuestionStreams(matches: (PendingHostRequest) -> Boolean) {
        questionStreams.filterValues(matches).keys.forEach(::closeQuestionStream)
    }

    private fun closeQuestionStream(handle: Closeable) {
        if (questionStreams.remove(handle) != null) runCatching { handle.close() }
    }

    private fun receive(session: String, id: String, event: HostEvent, subscribed: (String) -> Boolean) {
        if (sender == null || id.isBlank() || !subscribed(session) || id in answered || id in requests) return
        val wait = (event as? UserQuestionRequestedEvent)?.request?.timedWaitCallId
        if (wait != null && active[session]?.continuedQuestions?.value?.any { it.callId == wait } == true) return
        requests[id] = PendingHostRequest(session, id, event)
        refresh(session)
    }

    private fun refresh(session: String) {
        active[session]?.publish(requests.values.filter { it.sessionId == session })
    }

    private fun current(actions: SessionActions): SessionSender {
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

    suspend fun stageBinary(actions: SessionActions, name: String, bytes: ByteArray): JsonObject? {
        val unary = synchronized(lock) { current(actions) }
        var dispatched: SessionDispatch? = null
        try {
            val result = unary.upload(actions.sessionId, name, bytes) { call ->
                synchronized(lock) {
                    current(actions)
                    dispatched = call
                    running[call] = actions
                    call.start()
                }
            }
            return when (result) {
                null -> null
                is DshRpcResult.Ok -> result.value as? JsonObject ?: throw DshProtocolException("Invalid receipt")
                is DshRpcResult.Error -> throw result.error
            }
        } catch (failure: DshHttpException) {
            if (failure.statusCode == 404) return null
            throw failure
        } finally {
            synchronized(lock) {
                dispatched?.let { running.remove(it) }
                current(actions)
            }
        }
    }

    suspend fun execute(
        actions: SessionActions,
        endpoint: String,
        args: JsonObject,
        ticket: PendingHostRequest? = null,
        settle: Boolean = true,
        continuedQuestion: ContinuedQuestion? = null,
        shownPreset: SessionPreset? = null,
    ): JsonElement? {
        val unary = synchronized(lock) { current(actions) }
        val request = args["request"] as? JsonObject
        fun field(name: String): String {
            val value = request?.get(name) as? JsonPrimitive
            require(value != null && value.isString && value.content.isNotBlank()) { "Invalid $name" }
            return value.content
        }
        if (endpoint == "session/selectModel" || endpoint == "session/prompt" || endpoint == "session/resumeQueue" ||
            endpoint == "session/cancel" || endpoint == "session/fork" || endpoint == "session/attachment"
        ) {
            require(field("sessionId") == actions.sessionId) { "Command belongs to another session" }
        }
        if (endpoint == "commands/execute" || endpoint == "commands/list" || endpoint == "fileUploads/upload") {
            require(args["agentId"] == JsonPrimitive(actions.sessionId))
        }
        if (endpoint == "userQuestions/answer" || endpoint == "userQuestions/holdTimeout") {
            require(args["agentId"] == JsonPrimitive(actions.sessionId))
        }
        if (endpoint == "agentPresets/select") {
            require(shownPreset != null && args["agentId"] == JsonPrimitive(actions.sessionId))
        }
        val line = (args["line"] as? JsonPrimitive)?.content.orEmpty()
        val timeout = when {
            endpoint == "commands/execute" && line.takeWhile { !it.isWhitespace() } == "/compact" -> 30.minutes
            endpoint == "session/prompt" -> {
                val content = request?.get("content") as? kotlinx.serialization.json.JsonArray
                val hasMedia = content?.any { item ->
                    val type = ((item as? JsonObject)?.get("type") as? JsonPrimitive)?.content
                    type == "image" || type == "file"
                } == true
                if (hasMedia) 90.seconds else 20.seconds
            }
            else -> null
        }
        val key = when (endpoint) {
            "commands/execute" -> endpoint
            "session/prompt" -> "prompt:" + field("requestId")
            "session/cancel", "session/fork", "session/selectModel", "session/resumeQueue", "agentPresets/select" -> endpoint
            "session/updateQueue" -> "queue:" + field("sessionId") + ":" + field("itemId")
            "userQuestions/answer" -> "continued:" + (args["callId"] as? JsonPrimitive)?.content.orEmpty()
            else -> null
        }?.let { actions to it }
        var dispatched: SessionDispatch? = null
        try {
            val result = unary.call(endpoint, args, timeout) { call ->
                synchronized(lock) {
                    current(actions)
                    if (shownPreset != null && shownPreset !== actions.preset.value) throw RetiredSessionOperation()
                    if (ticket != null && requests[ticket.eventId] !== ticket) throw RetiredSessionOperation()
                    // Payload encoding runs outside the owner lock. Recheck the projection at dispatch.
                    if (continuedQuestion != null && continuedQuestion !in actions.continuedQuestions.value) {
                        throw RetiredSessionOperation()
                    }
                    if (key != null && !inFlight.add(key)) throw DshProtocolException("Operation already in flight")
                    dispatched = call
                    running[call] = actions
                    call.start()
                    if (settle && ticket != null) {
                        held.remove(ticket)
                        // Claim exactly once on this connection, including ambiguous network failures.
                        requests.remove(ticket.eventId)
                        closeQuestionStreams { it === ticket }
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

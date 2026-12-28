package io.github.kouzakiumi.dsh_pocket.nativeclient

import io.github.kouzakiumi.dsh_pocket.core.protocol.ForkOutcome
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionActions
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionSummary
import java.io.Closeable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Refresh on the same host events as Flutter's modelCatalogProvider. */
private fun HostEvent?.changesModelCatalog(): Boolean = when (this) {
    is HostReadyEvent -> true
    is UnknownHostEvent -> when (event) {
        "credentials/reference-updated", "credentials/record-updated", "llm/adapters-updated",
        "llm/models-updated", "auxiliary-model/changed" -> true
        "settings/document-updated" -> when (jArr(jsonObject(raw), "args")?.opt(0)) {
            "llm-pi-ai", "agent-default-model" -> true
            else -> false
        }
        else -> false
    }
    else -> false
}

/** Presentation only. These records cannot be used to answer another session's request. */
enum class DrawerAttention { Approval, Plan, Question }
internal class DrawerRequest(val id: String, val kind: DrawerAttention, val visibleAt: Long)

/** A single mux generation owns these edges. Its live updates win over a late session/list. */
class HostWork internal constructor(
    private val connected: Boolean = true,
    val userHome: String? = null,
    private val updates: Map<String, Boolean> = emptyMap(),
    private val requests: Map<String, DrawerRequest> = emptyMap(),
) {
    internal fun accept(event: HostEvent?, now: Long = System.nanoTime() / 1_000_000): HostWork {
        fun add(eventId: String, id: String, kind: DrawerAttention): HostWork {
            if (!connected || id.isBlank() || eventId.isBlank() || eventId in requests) return this
            return HostWork(true, userHome, updates, requests + (eventId to DrawerRequest(id, kind, now + 800)))
        }
        val (id, running) = when (event) {
            null -> return HostWork(false)
            is HostReadyEvent -> return HostWork(userHome = event.home.takeIf { it.isNotBlank() })
            is ApprovalRequestedEvent -> return add(event.request.eventId, event.request.sessionId, DrawerAttention.Approval)
            is UserQuestionRequestedEvent -> return add(event.request.eventId, event.request.sessionId,
                if (event.request.questions.any { it.intent?.opt("kind") == "plan-review" }) DrawerAttention.Plan
                else DrawerAttention.Question)
            is HostRequestCancelledEvent -> return if (event.eventId in requests)
                HostWork(connected, userHome, updates, requests - event.eventId) else this
            is SessionStatusEvent -> event.sessionId to event.running
            is UnknownHostEvent -> {
                if (event.event != "api-session/removed") return this
                val args = jsonObject(event.raw)?.optJSONArray("args")
                (args?.opt(0) as? String ?: return this) to false
            }
        }
        if (!connected || id.isEmpty()) return this
        val remaining = if (event is UnknownHostEvent) requests.filterValues { it.id != id } else requests
        if (updates[id] == running && remaining.size == requests.size) return this
        return HostWork(true, userHome, updates + (id to running), remaining)
    }

    fun nextAttentionDelay(now: Long) = requests.values.asSequence().map { it.visibleAt - now }
        .filter { it > 0L }.minOrNull()

    /** Resolve subagent lineage against the latest list. Short-lived approvals never flash. */
    fun attention(rows: List<SessionSummary>, now: Long, selected: String? = null,
                  currentRequests: Set<String>? = null): Map<String, DrawerAttention> {
        if (!connected || requests.isEmpty()) return emptyMap()
        val byId = rows.associateBy { it.sessionId }
        val result = mutableMapOf<String, DrawerAttention>()
        for ((eventId, marker) in requests) {
            if (marker.visibleAt > now) continue
            if (selected == marker.id && currentRequests != null && eventId !in currentRequests) continue
            var id = marker.id
            for (depth in 0 until 8) {
                val info = byId[id] ?: break
                if (!info.isSubagent) break
                id = info.parentSessionId?.takeIf { it.isNotEmpty() } ?: break
            }
            val previous = result[id]
            if (previous == null || marker.kind < previous) result[id] = marker.kind
        }
        return result
    }

    fun hasWork(snapshot: List<SessionSummary>, selected: String): Boolean = connected && (
        updates.any { (id, running) -> id != selected && running } ||
            snapshot.any { it.sessionId != selected && it.running && it.sessionId !in updates })
}

/** Host tool-jobs output is display-only. Never expose it as an actionable queue entry. */
data class NativeBackgroundTask(
    val inboxId: String,
    val requestId: String?,
    val form: String?,
    val text: String,
)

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
    val scheduleRevision: Long = 0,
    val commands: List<SessionCommandNotice> = emptyList(),
    val backgroundTasks: List<NativeBackgroundTask> = emptyList(),
) {
    enum class Phase { LOADING, READY, RECONNECTING, SIGN_IN_REQUIRED, REFUSED, CHILD, PAUSED, CLOSED }

    internal fun unavailable(next: Phase) =
        NativeChatFrame(session, title, items, false, oldestSeq, hasMore, null, next, turnEnd, transportRetry,
            cwd = cwd, presentedFiles = presentedFiles,
            commands = commands.takeIf { next == Phase.PAUSED || next == Phase.RECONNECTING }.orEmpty(),
            cordisRevision = cordisRevision, directoryRevision = directoryRevision, scheduleRevision = scheduleRevision,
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
    private val modelChanges = MutableStateFlow(0L)
    val modelCatalogRevision = modelChanges.asStateFlow()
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
        owner.onHostWork = { edge ->
            if (!closed && !background) {
                if (edge.changesModelCatalog()) modelChanges.value++
                work.value = work.value.accept(edge)
            }
        }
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

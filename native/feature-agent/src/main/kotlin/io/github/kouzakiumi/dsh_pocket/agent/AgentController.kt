package io.github.kouzakiumi.dsh_pocket.agent

import io.github.kouzakiumi.dsh_pocket.chat.modelRoute
import io.github.kouzakiumi.dsh_pocket.chat.isAgyOrchestrator
import io.github.kouzakiumi.dsh_pocket.chat.AgentChatDefaults
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatDisconnected
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.isAgentAuthenticationFailure
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresPresetCopyName
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.stateSendFailed
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentAttachment
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentDelivery
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentBackendInfo
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentBackendsSnapshot
import io.github.kouzakiumi.dsh_pocket.chat.AgentSessionSnapshotStore
import io.github.kouzakiumi.dsh_pocket.chat.AgentSessionCatalog
import io.github.kouzakiumi.dsh_pocket.chat.invalidatesAgentHistory
import io.github.kouzakiumi.dsh_pocket.chat.readRoster
import io.github.kouzakiumi.dsh_pocket.chat.ChatFileDraft
import io.github.kouzakiumi.dsh_pocket.chat.ChatDraftSubmission
import io.github.kouzakiumi.dsh_pocket.chat.fitAgentImages
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentLiveSession
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentOperations
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentPermissionDecision
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentPlacement
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentPush
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentQuestionAnswer
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentSessionCapabilities
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentSessionCost
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentSessionSummary
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentTurnTarget
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentWatchException
import io.github.kouzakiumi.dsh_pocket.core.protocol.CodexForkOffer
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRemoteException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshTransportException
import io.github.kouzakiumi.dsh_pocket.core.protocol.PromptImage
import io.github.kouzakiumi.dsh_pocket.core.protocol.readWhenReady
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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject

enum class AgentConnection { Opening, Connected, Reconnecting, Disconnected, Ended }

enum class CodexCopyAction { Request, Cancel, Confirm }

internal enum class CopyPhase { Missing, Checking, Confirm, Copying, Expired, Failed, Unknown }

/** A fresh identity per transition keeps stale taps from authorizing a later offer. */
class CodexCopyState internal constructor(
    internal val phase: CopyPhase = CopyPhase.Missing,
    internal val offer: CodexForkOffer? = null,
) {
    internal val busy get() = phase == CopyPhase.Checking || phase == CopyPhase.Confirm || phase == CopyPhase.Copying
    internal val canRequest get() = phase == CopyPhase.Missing || phase == CopyPhase.Failed
    internal fun invalidate() = when (phase) {
        CopyPhase.Checking, CopyPhase.Confirm -> CodexCopyState(CopyPhase.Expired)
        CopyPhase.Copying -> CodexCopyState(CopyPhase.Unknown)
        else -> this
    }
}

/** Something the person should be told; the page words it. */
sealed interface AgentNotice {
    /** The Host or carrier said no, in its own words. */
    data class Failed(val message: String) : AgentNotice

    /** A message may or may not have arrived. It was not and will not be resent. */
    data object SubmitUnsure : AgentNotice
    data object HoldFull : AgentNotice
    data object AlreadyAccepted : AgentNotice
    data class WithdrawFailed(val id: String) : AgentNotice

    data class AlreadyAnswered(val allowed: Boolean) : AgentNotice

    /** This agent takes no input until its turn ends. */
    data object Busy : AgentNotice
    data object StopUnconfirmed : AgentNotice

    /** The pictures exceed what this session admits; nothing was sent. */
    data object ImagesTooLarge : AgentNotice
    data object ImageReadFailed : AgentNotice
    data class ImagesUnsupported(val backend: String) : AgentNotice
    data class ImageLimit(val count: Int) : AgentNotice
    data object UploadFailed : AgentNotice
    data object LoginFailed : AgentNotice

    /** A handoff no longer identifies one live session on this connection. */
    data object SessionChanged : AgentNotice
    data object PreviousAccountRunning : AgentNotice
    data class ChannelRestarted(val name: String) : AgentNotice
    data object ChannelRestartFailed : AgentNotice

    /** The agent turned the model down. */
    data object ModelRefused : AgentNotice
    data object ModelUnavailable : AgentNotice

    /** A switch may or may not have taken; the shown value needs a refresh before trusting it. */
    data object ConfigReadFailed : AgentNotice
    data class ConfigUnconfirmed(val backendId: String, val setting: AgentSetting) : AgentNotice
}

enum class AgentSetting { MODEL, EFFORT, MODE }

data class AgentHistory(
    val backendId: String,
    val loading: Boolean = true,
    val failed: Boolean = false,
    val sessions: List<AgentSessionSummary> = emptyList(),
    val workspace: String? = null,
    val allFolders: Boolean = true,
    val unsupported: Boolean = false,
    val catalog: AgentSessionSnapshotStore? = null,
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
    val lastSubmissionId: String? = null,
    val acceptedDraft: ChatDraftSubmission? = null,
    val createTooManySessions: Boolean = false,
    /** A model, effort or mode request is on its way; nothing else is sent meanwhile. */
    val configuring: Boolean = false,
    val instanceId: String? = null,
    val activity: AgentActivityState = AgentActivityState(),
    /** Unlike [id], this visit key is unique even across Host controller replacements. */
    val draftKey: String = UUID.randomUUID().toString(),
    val cwd: String = "",
    val channelName: String? = null,
    val initialDraft: String = "",
    /** Captured before create/resume resolves, even when the reply beats the first composition. */
    val draftOrigin: String = agentDraftKey(backendId, key, sessionId),
    val modeDefault: AgentModeDefault? = null,
    val codexCopy: CodexCopyState? = null,
    /** Authoritative on attach, advanced by a live account change. Never derived from replay length. */
    val quotaScope: String? = null,
    /** Pinned to the original process. Changing the default account does not transfer this chat. */
    val catalogScope: String? = null,
    /** A running entry without a verified saved address may be watched but never reopened. */
    val liveOnly: Boolean = false,
    /** No remote owner is known. Shared editors may only reuse this login's temporary directory. */
    val legacyDraftScope: String? = null,
    /** Unlike cwd, this does not change when the Host resolves its default folder. */
    val originDirectory: String = cwd,
    val previewExpired: Boolean = false,
) {
    // Only a newly created and still unused conversation can move. Never replace
    // a sleeping, attached, or resumed session merely because its history is empty.
    internal val canChooseWorkspace: Boolean get() = connection == AgentConnection.Connected &&
        draftOrigin == agentDraftKey(backendId, null, null) && acceptedCount == 0 &&
        !sending && !stopping && !configuring && timeline.items.isEmpty() && !timeline.running &&
        timeline.permissions.isEmpty() && timeline.questions.isEmpty() && timeline.queue.isEmpty()

    /** Claude and Codex can be told something mid-turn; an ACP agent runs one prompt at a time. */
    internal val steers: Boolean get() = !backendId.startsWith("acp:")

    val takesInputNow: Boolean get() = !timeline.running || steers || capabilities.queues

    internal val interruptOwner: AgentWorkId?
        get() = activity.inputTurn.takeIf {
            timeline.running && connection == AgentConnection.Connected && key != null &&
                !sending && !configuring && !stopping
        }

    internal val sendModeOwner: AgentWorkId? get() = interruptOwner?.takeIf { takesInputNow }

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
    val catalogRevision: Int = 0,
    val changingSessions: Boolean = false,
    val sessionChangeNotice: AgentNotice? = null,
    /** Only an accepted list reply can advance this counter. */
    val detection: Int = 0,
)

private typealias ConfigReply = Pair<(AgentSessionCapabilities) -> AgentSessionCapabilities, AgentNotice?>

private val unchanged: (AgentSessionCapabilities) -> AgentSessionCapabilities = { it }

/** Modes that skip tool permission prompts (Dart `agentModeIsBypass`). */
fun isBypassMode(mode: String?): Boolean = mode in setOf(
    "bypassPermissions",
    "full-access",
    "danger-full-access",
    "bypass",
    "take_the_wheel",
    "full_access",
)

/** Same safe selection as AgentModeCapsule, including old Hosts without a modes list. */
internal val AgentChat.safeDefaultMode: String
    get() {
        val preferred = if (backendId == "codex") "auto" else "default"
        val modes = capabilities.modes
        return modes.firstOrNull { it.id == preferred }?.id
            ?: modes.firstOrNull { it.id.isNotBlank() && !isBypassMode(it.id) }?.id
            ?: preferred
    }

internal val AgentChat.currentMode: String?
    get() = capabilities.mode?.takeIf { it.isNotBlank() }
        ?: safeDefaultMode.takeIf { id -> capabilities.modes.any { it.id == id } }

internal data class AgentSessionGrant(val mode: String, val onceId: String?)

/** Use protocol ids, never labels, to distinguish the mode from the backend's persistent rules. */
internal fun AgentChat.sessionGrant(request: AgentPermissionRequest): AgentSessionGrant? {
    if (request.piQuestion) return null
    if (key.isNullOrBlank() || request.requestId.isBlank() || timeline.permissions.none { it === request }) return null
    val once = permissionChoices(request).singleOrNull { it.first == AgentPermissionDecision.ALLOW_ONCE } ?: return null
    val modes = capabilities.modes
    val mode = modes.firstOrNull { isBypassMode(it.id) }?.id ?: when {
        // Only use the 2.3.25 built-in defaults on Hosts with no advertised mode inventory.
        modes.isNotEmpty() -> return null
        backendId == "codex" -> "full-access"
        backendId in setOf("claude", "dsh", "acp:dsh", "acp:agy") -> "bypassPermissions"
        else -> return null
    }
    return AgentSessionGrant(mode, once.second)
}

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
    private val stopWaitMs: Long = 8_000,
    internal var newChatCwd: () -> String? = { null },
) {
    private val mutable = MutableStateFlow(AgentUiState())
    val state: StateFlow<AgentUiState> = mutable.asStateFlow()
    // A workspace or credential renewal can leave both controller and attachment intact.
    private var commandGrant = 0L
    private var detachedQuotaGrant: Pair<AgentWorkId, Any>? = null
    private var retiredCommandChat: Int? = null
    internal var sessionSnapshots: AgentSessionCatalog? = null
    /** A still-running conversation can outlive its login or channel. */
    internal var conversationCatalog: AgentSessionSnapshotStore? = null
        private set
    // The same controller may survive both a page visit and a replacement login.
    internal var previewVisit: (() -> Boolean)? = null
    private var previewId: Int? = null
    private fun catalogScope(id: String) = if (sessionSnapshots == null) {
        mutable.value.backends.singleOrNull { it.id == id }?.catalogScope
    } else sessionSnapshots?.get(id)?.catalogScope
    // A standalone route has no login-level store. Its editor and sender still need
    // one original (unquoted) draft and one outbox across recomposition and rotation.
    internal val localDrafts = AgentDrafts()
    internal var composerDrafts = localDrafts
    internal val outbox get() = composerDrafts.outbox
    internal var modeDefaults: AgentModeDefaults? = null
        set(value) {
            if (field === value) return
            val shown = mutable.value.chat
            val previous = shown?.let { field?.commands(it.backendId) }
            val replacement = shown?.let { value?.commands(it.backendId) }
            val retired = previous != null && previous !== replacement
            // Compose clears a route's defaults on every disposal. Wait for the next grant
            // to distinguish a normal return from a real credential/workspace change.
            if (shown != null && replacement != null) {
                val prior = previous ?: detachedQuotaGrant?.takeIf { it.first === shown.activity.attachment }?.second
                if (prior != null && prior !== replacement) activity.invalidateQuota()
                detachedQuotaGrant = null
            } else if (shown != null && previous != null) {
                detachedQuotaGrant = shown.activity.attachment to previous
            }
            if (retired) {
                commandGrant++
                commandRead++
                retiredCommandChat = generation
            }
            field = value
            mutable.update { page ->
                page.copy(chat = page.chat?.let { chat ->
                    val caps = chat.capabilities
                    chat.copy(modeDefault = null, codexCopy = chat.codexCopy?.invalidate(), capabilities = when {
                        retired -> caps.copy(commands = emptyList(), commandsDeclared = false, commandsPending = false)
                        caps.commandsDeclared -> caps
                        else -> caps.copy(commands = emptyList())
                    })
                })
            }
            syncCommands(generation, publish = false)
            // DisposableEffect clears the old defaults before installing the new ones.
            if (replacement != null && retiredCommandChat == generation) {
                retiredCommandChat = null
                mutable.value.chat?.takeIf { it.connection == AgentConnection.Connected }?.let {
                    refreshCommands(generation, it)
                }
            }
        }
    /** The route may correlate its own text with a subsequent authoritative user.message. */
    internal var onAcceptedText: ((key: String, requestId: String, text: String) -> Unit)? = null
    val activity = AgentActivityController(operations, scope, mutable) { item ->
        submit(item.text, emptyList(), retry = item)
    }.also { it.locallyTracked = { chat, id -> outbox.tracked(chat, id) } }

    private val strings = L10n.forTag(lang)
    private val timeline = AgentTimeline(strings = strings)
    private var turn: AgentTurnTarget? = null

    /** Bumped whenever the open conversation changes. */
    private var generation = 0
    private var commandRead = 0L
    private var commandHints: Job? = null

    /** Pushes that arrive while an attachment is on its way; the key may not be known yet. */
    private var buffered: MutableList<AgentPush>? = null
    private var reattach: Job? = null
    /** Only a failed opening can be explicitly retried. A dropped submit must never be replayed. */
    private var retryOpen: (() -> Unit)? = null
    private var listRead = 0
    private var historyRead = 0
    private var historyFreshAt = 0L
    private var historyFreshKey: Triple<String, String?, Boolean>? = null

    /** The configuration request whose reply may still be applied. */
    private var configRequest: Any? = null

    /** Settings the Host pushed while that request was out; they are newer than its reply. */
    private var pushedConfig: (AgentSessionCapabilities) -> AgentSessionCapabilities = { it }

    init {
        // Subscribed before any attach, so nothing pushed after a snapshot is lost.
        scope.launch(start = CoroutineStart.UNDISPATCHED) { pushes.collect { receive(it) } }
    }

    fun refresh() = loadList(null)

    /** Seeds known backend rows for instant initial render without advancing [detection]. */
    internal fun seedBackends(rows: List<AgentBackendInfo>) {
        if (rows.isEmpty()) return
        mutable.update { if (it.backends.isEmpty() && it.detection == 0) it.copy(backends = rows) else it }
    }

    /** Only an explicit switch with "restart now" may end live processes. Never use close-all, and
     * never resume a conversation until the matching Host close push put this visit to sleep. */
    internal fun restartForChannel(
        shown: AgentChat, confirmed: List<AgentLiveSession>, name: String, current: () -> Boolean,
    ) {
        val owner = generation
        fun active(): Boolean {
            val chat = mutable.value.chat ?: return false
            return generation == owner && current() && mutable.value.history == null &&
                chat.id == shown.id && chat.backendId == shown.backendId && chat.key == shown.key &&
                chat.instanceId == shown.instanceId && !chat.sending &&
                chat.connection in setOf(AgentConnection.Connected, AgentConnection.Ended)
        }
        if (!active() || !activity.canRunCommand(shown) || confirmed.isEmpty()) return
        if (confirmed.any { it.backendId != shown.backendId || it.key != "${it.backendId}/${it.sessionId}" ||
                it.sessionId.isBlank() } || confirmed.distinctBy { it.key }.size != confirmed.size) return
        updateChat(owner) { it.copy(configuring = true) }
        scope.launch {
            try {
                val ordered = confirmed.sortedBy { it.key == shown.key }
                for (expected in ordered) {
                    if (!active()) return@launch
                    val now = operations.list(lang, only = emptyList()).live.singleOrNull { it.key == expected.key }
                    if (!active()) return@launch
                    check(now != null && matches(expected, now) && now.startedAt == expected.startedAt &&
                        (expected.startedAt != null || !expected.instanceId.isNullOrBlank()) &&
                        (now.status != "running" || expected.status == "running" && expected.turn != null &&
                            now.turn == expected.turn) &&
                        (now.key != shown.key || shown.instanceId == null || now.instanceId == shown.instanceId))
                    operations.close(now.key, now.instanceId)
                }
                if (!active()) return@launch
                val directory = sessionSnapshots
                // A legacy server does not identify the account at all. Do not
                // let a deliberate restart rediscover the old login's draft slots.
                if (shown.catalogScope == null && directory != null) {
                    directory.reject(shown.backendId, directory[shown.backendId])
                }
                val after = directory.readRoster({ active() && directory === sessionSnapshots }) {
                    operations.list(lang, only = emptyList())
                }
                check(after.live.none { session -> session.status != "disposed" && confirmed.any { it.key == session.key } })
                if (confirmed.any { it.key == shown.key }) {
                    val asleep = withTimeoutOrNull(10_000) {
                        state.first { !active() || it.chat?.connection == AgentConnection.Ended }
                    }
                    if (!active()) return@launch
                    if (asleep == null) {
                        notice(AgentNotice.ChannelRestartFailed)
                        return@launch
                    }
                    if (resumeEnded(owner, shown, restart = after) == null || !current() || owner != generation) return@launch
                }
                if (current() && owner == generation) notice(AgentNotice.ChannelRestarted(name))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (current() && owner == generation) notice(AgentNotice.ChannelRestartFailed)
            } finally {
                if (owner == generation) {
                    updateChat(owner) { it.copy(configuring = false) }
                    if (current()) loadList(null, refresh = true)
                }
            }
        }
    }

    internal fun loadList(initialSessionKey: String?, refresh: Boolean = false, target: AgentEntryTarget? = null) {
        val read = ++listRead
        val catalog = sessionSnapshots
        // Hive has no standalone catalog. Preserve a known owner before the list request can suspend.
        val roomScope = target?.takeIf { it.room != null }?.let { catalogScope(it.backend) }
        val owner = generation
        val history = historyRead
        mutable.update { it.copy(loading = true, listFailed = false) }
        scope.launch {
            try {
                // A one-shot transfer consumes its original lookup, including a failure.
                val selectiveOnly = when {
                    initialSessionKey != null && target?.room == null -> emptyList()
                    target?.live != null -> emptyList()
                    target != null && target.room == null -> listOf(target.backend)
                    else -> null
                }
                var requested: AgentBackendInfo? = null
                val snapshot = catalog.readRoster({ read == listRead && catalog === sessionSnapshots }) {
                    val reply = if (initialSessionKey != null || target?.room != null) {
                        operations.list(lang, refresh = refresh, only = selectiveOnly)
                    } else readWhenReady({ read == listRead && (target?.current?.invoke() != false) }) {
                        operations.list(lang, refresh = refresh, only = selectiveOnly)
                    }
                    if (target != null) requested = reply.backends.singleOrNull { it.id == target.backend }
                    reply
                }
                if (!isActive || read != listRead) return@launch
                if (catalog !== sessionSnapshots) return@launch loadList(null)
                // Ambiguous keys cannot be attached safely or serve as distinct LazyColumn keys.
                val live = snapshot.live.groupBy { it.key }.values.mapNotNull { it.singleOrNull() }
                    .filter { it.key.isNotBlank() && it.status != "disposed" }
                mutable.update { it.copy(loading = false, backends = snapshot.backends, live = live, detection = read) }
                checkPreviewAccess()
                if (owner != generation || history != historyRead) return@launch
                if (target != null && !target.current()) return@launch
                if (target != null && target.room == null) {
                    val prior = target.live
                    if (prior == null && target.browseOnly) return@launch
                    if (prior == null) {
                        val backend = snapshot.backends.singleOrNull { it.id == target.backend }
                        // loginInSession describes /login support, not this visit's explicit consent.
                        // A newer probe can supply display rows, never consent for a different account.
                        if (backend == null || !backend.installed || backend.unchecked ||
                            (catalog != null && requested?.let(catalog::owns) != true) ||
                            (backend.signInMissing && !target.fromLogin)) {
                            notice(AgentNotice.SessionChanged)
                        } else {
                            // The picker and grant were just validated. An embedded editor
                            // owns the pending create even if another surface becomes visible.
                            createChat(AgentChat(backend.id), entry = target.takeUnless { it.embedded })
                        }
                    } else {
                        val session = live.singleOrNull {
                            it.backendId == target.backend && it.backendId == prior.backendId &&
                                it.sessionId.isNotBlank() && it.sessionId == prior.sessionId &&
                                it.key == prior.key && it.key == it.backendId + "/" + it.sessionId &&
                                it.instanceId == prior.instanceId && matches(prior, it)
                        }
                        if (session == null) notice(AgentNotice.SessionChanged)
                        else attach(session, attachOnly = true, liveOnly = !hasSavedRow(session))
                    }
                    return@launch
                }
                if (initialSessionKey == null) return@launch
                val session = live.singleOrNull {
                    it.key == initialSessionKey && it.backendId.isNotBlank() && it.sessionId.isNotBlank() &&
                        it.key == "${it.backendId}/${it.sessionId}"
                }
                val saved = target?.room
                when {
                    roomScope != null && roomScope != target?.let { catalogScope(it.backend) } ->
                        notice(AgentNotice.SessionChanged)
                    session != null -> attach(session)
                    // A validated room can still point at a sleeping session after a Host restart.
                    // Never treat a duplicate live key, malformed binding or ordinary list tap as one.
                    saved != null && target.backend.isNotBlank() && saved.id.isNotBlank() &&
                        initialSessionKey == target.backend + "/" + saved.id &&
                        snapshot.live.none { it.key == initialSessionKey ||
                            (it.backendId == target.backend && it.sessionId == saved.id) } ->
                        previewMember(target, saved, initialSessionKey)
                    else -> notice(AgentNotice.SessionChanged)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (read == listRead) {
                    if (catalog !== sessionSnapshots) {
                        if (sessionSnapshots != null) loadList(null) else mutable.update { it.copy(loading = false) }
                        return@launch
                    }
                    if (error.invalidatesAgentHistory() || (catalog != null && catalog.latest == null)) {
                        historyRead++
                        historyFreshAt = 0L
                        mutable.update { it.copy(backends = emptyList(), live = emptyList(), history = null) }
                        mutable.value.chat?.takeIf { previewId == it.id || it.codexCopy != null }?.let { discardPreview(it.id) }
                    }
                    mutable.update { it.copy(loading = false, listFailed = true) }
                }
            }
        }
    }

    /** The room opens a transcript without waking the agent. Only send may resume this key. */
    private suspend fun previewMember(entry: AgentEntryTarget, saved: AgentSessionSummary, key: String) {
        val owner = ++generation
        val chat = AgentChat(entry.backend, id = owner, sessionId = saved.id, key = key,
            title = saved.title, cwd = saved.cwd, catalogScope = catalogScope(entry.backend)).bindDraft()
        conversationCatalog = sessionSnapshots?.get(entry.backend)
        mutable.update { it.copy(chat = chat, history = null, notice = null) }
        readPreview(owner, chat, commandGrant, previewVisit, entry) { transcript ->
            updateChat(owner) {
                it.copy(connection = AgentConnection.Ended, title = transcript.title ?: saved.title, timeline = transcript)
            }
        }
    }

    fun openHistory(backendId: String) = openHistory(backendId, force = false)

    fun openHistory(backendId: String, force: Boolean) {
        val workspace = newChatCwd()?.takeUnless { it.isBlank() }
        // The roster follows the selected workspace. /resume retains its all-folders entry.
        readHistory(AgentHistory(backendId, workspace = workspace,
            allFolders = workspace == null || mutable.value.chat != null), force = force)
    }

    internal fun filterHistory(shown: AgentHistory, allFolders: Boolean) {
        if (mutable.value.history !== shown || (shown.workspace == null && !allFolders)) return
        readHistory(AgentHistory(shown.backendId, workspace = shown.workspace, allFolders = allFolders),
            force = allFolders == shown.allFolders)
    }

    internal fun historyOwnerChanged(shown: AgentHistory) {
        if (mutable.value.history !== shown || shown.catalog === sessionSnapshots?.get(shown.backendId)) return
        historyFreshAt = 0L
        readHistory(shown.copy(sessions = emptyList(), loading = true, failed = false), force = true)
    }

    internal fun refreshCatalog() {
        val catalog = sessionSnapshots ?: return
        scope.launch {
            try {
                catalog.readRoster({ catalog === sessionSnapshots }) { operations.list(lang, only = emptyList()) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                // Keep confirmed data on transport failures. A denied grant has already been retired.
                if (catalog === sessionSnapshots && catalog.latest == null && error.invalidatesAgentHistory()) {
                    historyRead++
                    historyFreshAt = 0L
                    mutable.update { it.copy(backends = emptyList(), live = emptyList(), history = null, listFailed = true) }
                }
            }
        }
    }

    private fun readHistory(request: AgentHistory, force: Boolean = false, renew: Boolean = true) {
        mutable.value.chat?.takeIf { it.codexCopy?.busy == true }?.let { shown ->
            updateChat(shown.id) { it.copy(codexCopy = it.codexCopy?.invalidate()) }
        }
        val read = ++historyRead
        val catalog = sessionSnapshots
        val store = catalog?.get(request.backendId)
        val query = request.copy(catalog = store)
        val expected = catalogScope(query.backendId)
        fun current() = read == historyRead && catalog === sessionSnapshots && store?.active != false &&
            (catalog == null || catalog[query.backendId] === store)
        if (catalog != null && store == null) {
            mutable.update { it.copy(history = query.copy(loading = false, sessions = emptyList(), failed = true)) }
            // No authorized list yet. An explicit retry checks the grant without detecting or starting a CLI.
            if (request.catalog == null) refreshCatalog()
            return
        }
        val cwd = query.workspace.takeUnless { query.allFolders }
        val freshKey = Triple(query.backendId, cwd, query.allFolders)
        val memRows = store?.peek(query.backendId, cwd)?.let { cached ->
            if (cwd == null) cached else cached.filter {
                it.cwd.isNotBlank() && it.cwd.trimEnd('/', '\\') == cwd.trimEnd('/', '\\')
            }
        }
        if (!force && memRows != null && historyFreshKey == freshKey &&
            System.currentTimeMillis() - historyFreshAt < 15_000L
        ) {
            mutable.update { it.copy(history = query.copy(loading = false, sessions = memRows)) }
            return
        }
        val retained = memRows ?: mutable.value.history?.takeIf {
            it.backendId == query.backendId && it.workspace == query.workspace && it.allFolders == query.allFolders &&
                it.catalog === store
        }?.sessions
        var answered = false
        val initial = if (retained != null) query.copy(loading = true, sessions = retained) else query
        mutable.update { it.copy(history = initial) }
        if (memRows == null && store != null) {
            scope.launch {
                val diskRows = store.load(query.backendId, cwd)?.let { cached ->
                    if (cwd == null) cached else cached.filter {
                        it.cwd.isNotBlank() && it.cwd.trimEnd('/', '\\') == cwd.trimEnd('/', '\\')
                    }
                } ?: return@launch
                if (current()) {
                    mutable.update { state ->
                        val current = state.history
                        // A busy reply may precede the first disk read. A successful
                        // reply, including an empty one, always wins over that read.
                        if (!answered && current != null && !current.unsupported && current.catalog === store &&
                            current.sessions.isEmpty() && current.backendId == query.backendId) {
                            state.copy(history = current.copy(sessions = diskRows))
                        } else state
                    }
                }
            }
        }
        scope.launch {
            val history = try {
                val rows = readWhenReady({ current() }) {
                    operations.sessions(query.backendId, cwd = cwd, lang = lang, catalogScope = expected)
                }
                if (!current() || !isActive) return@launch
                val filtered = if (cwd == null) rows else rows.filter {
                    it.cwd.isNotBlank() && it.cwd.trimEnd('/', '\\') == cwd.trimEnd('/', '\\')
                }
                answered = true
                confirmSaved(query.backendId, filtered)
                historyFreshKey = freshKey
                historyFreshAt = System.currentTimeMillis()
                // Saving Preferences must never delay the network result on screen.
                val resolved = query.copy(loading = false, sessions = filtered, failed = false, unsupported = false)
                mutable.update { it.copy(history = resolved) }
                store?.save(query.backendId, cwd, filtered)
                return@launch
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (!current()) return@launch
                if (error.invalidatesAgentHistory()) {
                    catalog?.reject(query.backendId, store)
                    historyFreshAt = 0L
                    val refresh = renew && catalog != null &&
                        (error as? DshRemoteException)?.code == "agent-backends/catalog-stale"
                    val cleared = query.copy(loading = refresh, failed = !refresh, sessions = emptyList(), catalog = null)
                    mutable.update { it.copy(history = cleared) }
                    if (refresh && catalog != null) {
                        fun waiting() = read == historyRead && catalog === sessionSnapshots && mutable.value.history === cleared
                        try {
                            catalog.readRoster(::waiting) { operations.list(lang, only = listOf(query.backendId)) }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            // A failed replacement is recoverable from the same history page.
                        }
                        if (waiting()) {
                            if (catalog[query.backendId] != null) readHistory(cleared, force = true, renew = false)
                            else mutable.update { it.copy(history = cleared.copy(loading = false, failed = true)) }
                        }
                    }
                    return@launch
                }
                val unsupported = (error as? DshRemoteException)?.code == "agent-backends/unsupported"
                val kept = mutable.value.history?.takeIf {
                    !unsupported && it.backendId == query.backendId && it.workspace == query.workspace && it.allFolders == query.allFolders
                }?.sessions.orEmpty()
                val active = mutable.value.chat
                val working = (active != null && active.backendId == query.backendId && conversationCatalog === store &&
                    (cwd == null || sameDirectory(cwd, active.cwd)) && (active.timeline.running ||
                    active.timeline.permissions.isNotEmpty() || active.timeline.questions.isNotEmpty())) ||
                    (store?.live ?: mutable.value.live).any { item ->
                        item.backendId == query.backendId && (item.status == "running" || item.status == "requires-action") &&
                            (cwd == null || sameDirectory(cwd, item.cwd))
                    }
                val serialized = working && (error as? DshRemoteException)?.code in setOf(
                    "agent-backends/busy", "agent-backends/failed", "agent-backends/catalog-unavailable",
                )
                query.copy(loading = false, sessions = kept, failed = !unsupported && !serialized, unsupported = unsupported)
            }
            if (current()) {
                mutable.update { state ->
                    val current = state.history
                    if (current != null && current.backendId == query.backendId &&
                        current.workspace == query.workspace && current.allFolders == query.allFolders) {
                        state.copy(history = history)
                    } else state
                }
            }
        }
    }

    fun closeHistory() {
        historyRead++
        mutable.update { it.copy(history = null) }
    }

    /** Capture the destination once per create, including retries after a failed open. */
    private fun createChat(chat: AgentChat, entry: AgentEntryTarget? = null, directory: String? = newChatCwd()) {
        val cwd = directory?.takeUnless { it.isBlank() }
        val catalog = sessionSnapshots
        val store = catalog?.get(chat.backendId)
        val selected = catalogScope(chat.backendId)
        openChat(chat.copy(cwd = cwd.orEmpty(), originDirectory = cwd.orEmpty(), catalogScope = selected), entry = entry) { mode ->
            if (catalog != null && (catalog !== sessionSnapshots || store == null || !store.active || catalog[chat.backendId] !== store)) {
                throw DshRemoteException("agent-backends/catalog-stale", "Session list changed")
            }
            operations.create(chat.backendId, cwd = cwd, lang = lang, mode = mode, catalogScope = selected)
        }
    }

    fun startNew(backendId: String) = startNew(backendId, newChatCwd())

    internal fun startNew(backendId: String, directory: String?) {
        historyFreshAt = 0L
        createChat(AgentChat(backendId), directory = directory)
    }

    internal fun selectWorkspace(shown: AgentChat, path: String?) {
        val chat = mutable.value.chat ?: return
        if (!activity.ownsComposer(shown) || !chat.canChooseWorkspace || !activity.canRunCommand(shown) ||
            chat.cwd == path.orEmpty()) return
        if (chat.catalogScope != catalogScope(chat.backendId)) {
            notice(AgentNotice.SessionChanged)
            return
        }
        // The host binds cwd at create time. Keep the editor (including media and quotes)
        // but use a fresh attachment; detach never kills a live host process.
        createChat(AgentChat(chat.backendId, draftKey = chat.draftKey), directory = path)
    }

    /** Commit only at confirmation. The preview becomes editable text, never a submit. */
    internal fun continueInAgent(shown: AgentChat, target: String, draft: String): Boolean {
        if (draft.isBlank() || !activity.canHandoff(shown, target)) return false
        createChat(AgentChat(target, initialDraft = draft))
        return true
    }

    internal fun hasSavedRow(session: AgentLiveSession): Boolean {
        val store = sessionSnapshots?.get(session.backendId)?.takeIf { it.accepts(session) } ?: return false
        return listOf(null, session.cwd).any { folder ->
            store.peek(session.backendId, folder)?.singleOrNull { it.id == session.sessionId }?.let {
                sameDirectory(it.cwd, session.cwd)
            } == true
        }
    }

    private var confirmedWhileOpening: Pair<Int, AgentSessionSummary>? = null

    /** A real catalog reply may arrive after the user tapped a still-running conversation. */
    internal fun confirmSaved(backend: String, rows: List<AgentSessionSummary>) {
        val chat = mutable.value.chat ?: return
        if (!chat.liveOnly || chat.backendId != backend ||
            (sessionSnapshots != null && (conversationCatalog == null || conversationCatalog !== sessionSnapshots?.get(backend)))) return
        val row = rows.singleOrNull { it.id == chat.sessionId } ?: return
        if (!sameDirectory(row.cwd, chat.cwd)) {
            if (backend != "acp:agy" || chat.catalogScope.isNullOrBlank() || chat.catalogScope != catalogScope(backend) ||
                chat.key != "$backend/${row.id}" || !resolvedAgyDirectory(row.cwd, chat.cwd)) return
        }
        if (chat.connection == AgentConnection.Opening) confirmedWhileOpening = chat.id to row
        if (chat.connection == AgentConnection.Connected) updateChat(chat.id) { it.copy(liveOnly = false) }
    }

    /** A live row is an invitation to join that particular process, never to launch another. */
    internal fun selectSession(
        session: AgentSessionSummary, backendId: String, live: List<AgentLiveSession>, liveOnly: Boolean = false,
    ) {
        val key = backendId + "/" + session.id
        val candidates = live.filter { it.status != "disposed" &&
            (it.key == key || (it.backendId == backendId && it.sessionId == session.id)) }
        if (candidates.isEmpty() && !liveOnly) return resume(session, backendId)
        val store = sessionSnapshots?.get(backendId)
        val scope = catalogScope(backendId)
        val matches = candidates.filter {
            it.key == key && it.backendId == backendId && it.sessionId == session.id &&
                (liveOnly || ((store == null || store.accepts(it)) && (scope == null || it.catalogScope == scope))) &&
                (sameDirectory(session.cwd, it.cwd) || matchesAgyUri(session.cwd, backendId, session.id, scope, it))
        }
        // A poll may repeat a process with different status or title. Never guess
        // between distinct instances, or prefer an unbound path over a known one.
        val located = matches.filter { it.cwd.isNotBlank() }.ifEmpty { matches }
        val resolved = located.filter { matchesAgyUri(session.cwd, backendId, session.id, scope, it) }
        val preferred = if (resolved.isNotEmpty() && located.map { it.instanceId }.distinct().size == 1) resolved else located
        val item = preferred.distinctBy {
            Triple(it.instanceId, it.catalogScope, it.cwd.trimEnd('/', '\\'))
        }.singleOrNull()
        if (item == null) {
            notice(AgentNotice.SessionChanged)
            return
        }
        attach(item, attachOnly = true, liveOnly = liveOnly)
    }

    fun resume(session: AgentSessionSummary, backendId: String) {
        historyFreshAt = 0L
        val store = sessionSnapshots?.get(backendId)
        if (sessionSnapshots != null && store == null) {
            notice(AgentNotice.SessionChanged)
            refreshCatalog()
            return
        }
        val expected = catalogScope(backendId)
        openChat(AgentChat(backendId, sessionId = session.id, title = session.title, cwd = session.cwd, catalogScope = expected)) {
            if (store?.active == false) throw DshRemoteException("agent-backends/catalog-stale", "Session list changed")
            val opened = try {
                operations.resume(backendId, session.id, cwd = session.cwd.ifEmpty { null }, lang = lang, catalogScope = expected)
            } catch (error: Exception) {
                if (error.invalidatesAgentHistory()) sessionSnapshots?.reject(backendId, store)
                throw error
            }
            if (store != null && !store.accepts(opened.session)) {
                discard(opened.session.key)
                throw DshRemoteException("agent-backends/catalog-stale", "Session list changed")
            }
            opened
        }
    }

    fun attach(session: AgentLiveSession) = attach(session, attachOnly = false)

    private fun attach(session: AgentLiveSession, attachOnly: Boolean, liveOnly: Boolean = false) {
        openChat(
            AgentChat(
                session.backendId, sessionId = session.sessionId, key = session.key, title = session.title,
                instanceId = session.instanceId, catalogScope = session.catalogScope, liveOnly = liveOnly,
                cwd = session.cwd, channelName = session.activeChannel?.text("name"),
            ),
            expected = session,
            attachOnly = attachOnly,
        ) {
            operations.attach(session.key)
        }
    }

    fun leaveChat() {
        leaveForTarget()
        refresh()
    }

    internal fun leaveForTarget() {
        if (mutable.value.history != null) closeHistory()
        val key = mutable.value.chat?.key
        commandHints?.cancel()
        generation++
        configRequest = null
        retryOpen = null
        buffered = null
        reattach?.cancel()
        timeline.reset()
        turn = null
        mutable.update { it.copy(chat = null, notice = null) }
        if (key != null) detach(key)
    }

    // One confirmed change at a time. Don't publish a refresh while the host is
    // still closing a session or writing its catalog. A lost reply merits a read,
    // never a second mutation.
    private fun changeSessions(backend: String?, block: suspend (Int) -> Unit) {
        if (mutable.value.changingSessions) return
        val owner = generation
        val catalog = sessionSnapshots
        val affected = backend?.let { catalog?.get(it) }
        historyRead++
        mutable.update { it.copy(changingSessions = true, sessionChangeNotice = null) }
        fun changeFailed(note: AgentNotice) = mutable.update { it.copy(notice = note, sessionChangeNotice = note) }
        scope.launch {
            try {
                block(owner)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (backend != null && error.invalidatesAgentHistory()) catalog?.reject(backend, affected)
                if (owner == generation) {
                    val changed = (error as? DshRemoteException)?.code in setOf(
                        "agent-backends/not-live", "agent-backends/session-changed", "agent-backends/session-live",
                        "agent-backends/catalog-stale", "agent-backends/session-not-found",
                    )
                    changeFailed(if (changed) AgentNotice.SessionChanged else AgentNotice.Failed(error.message.orEmpty()))
                }
            } finally {
                historyFreshAt = 0L
                mutable.update { it.copy(changingSessions = false, catalogRevision = it.catalogRevision + 1) }
                if (isActive) {
                    mutable.value.history?.let { readHistory(it.copy(loading = true, failed = false), force = true) }
                    if (owner == generation) refresh()
                }
            }
        }
    }

    internal fun renameLive(shown: AgentChat, title: String) {
        val key = shown.key ?: return
        val store = conversationCatalog?.takeIf { it.active && sessionSnapshots?.get(shown.backendId) === it }
        val trimmed = title.trim()
        if (trimmed.isEmpty() || trimmed.length > 200 || !activity.ownsComposer(shown)) return
        changeSessions(shown.backendId) { owner ->
            operations.rename(key, trimmed, shown.instanceId)
            if (owner == generation && activity.ownsComposer(shown)) updateChat(owner) { it.copy(title = trimmed) }
            shown.sessionId?.let { store?.change(shown.backendId, it, trimmed) }
        }
    }

    private fun AgentChat.isEditedSession(backend: String, id: String, folder: String?, instance: String?): Boolean {
        if (backendId != backend || sessionId != id) return false
        if (sessionSnapshots != null && (conversationCatalog == null || conversationCatalog !== sessionSnapshots?.get(backend))) return false
        if (!folder.isNullOrBlank() && cwd.isNotBlank() && cwd.trimEnd('/', '\\') != folder.trimEnd('/', '\\')) return false
        // An ended chat keeps its old instance id for display. Saved-only commands
        // confirm that there was no live instance, even if we still have that id.
        return if (instance != null) instanceId == instance
        else connection == AgentConnection.Ended || connection == AgentConnection.Disconnected
    }

    internal fun renameSession(backendId: String, sessionId: String, title: String, cwd: String?, instanceId: String?) {
        val trimmed = title.trim()
        if (trimmed.isEmpty() || trimmed.length > 200) return
        val store = sessionSnapshots?.get(backendId)
        val expected = catalogScope(backendId)
        changeSessions(backendId) { owner ->
            if (store?.active == false) return@changeSessions
            operations.renameSession(backendId, sessionId, trimmed, cwd, instanceId, expected)
            if (store?.active == false) return@changeSessions
            if (owner == generation && mutable.value.chat?.isEditedSession(backendId, sessionId, cwd, instanceId) == true) {
                updateChat(owner) { it.copy(title = trimmed) }
            }
            store?.change(backendId, sessionId, trimmed)
        }
    }

    internal fun closeLive(session: AgentLiveSession) = closeAllLive(listOf(session))

    internal fun closeChat(shown: AgentChat) {
        val key = shown.key ?: return
        if (!activity.ownsComposer(shown)) return
        changeSessions(shown.backendId) { owner -> closeConfirmed(owner, key, shown.instanceId) }
    }

    private suspend fun closeConfirmed(owner: Int, key: String, instance: String?) {
        val shown = mutable.value.chat?.takeIf { it.key == key && it.instanceId == instance }
        operations.close(key, instance)
        // A successful close retires this process even if the watch missed the
        // closed notification. A later visit or a replacement watch owns its own state.
        val current = mutable.value.chat ?: return
        if (owner == generation && shown != null && current.key == key && current.instanceId == instance &&
            current.activity.attachment === shown.activity.attachment && current.connection == AgentConnection.Connected
        ) endCurrent(owner)
    }

    internal fun closeAllLive(confirmed: List<AgentLiveSession>) {
        if (confirmed.isEmpty() || confirmed.map { it.key }.toSet().size != confirmed.size) return
        changeSessions(confirmed.map { it.backendId }.distinct().singleOrNull()) { owner ->
            // The drawer and the full roster can have different filters. A backend-wide
            // close would also terminate other folders and jobs started after confirmation.
            val now = operations.list(lang, only = emptyList()).live
            val targets = confirmed.filter { expected ->
                val actual = now.singleOrNull { it.key == expected.key }
                actual != null && matches(expected, actual) && actual.cwd == expected.cwd &&
                    actual.instanceId == expected.instanceId && actual.startedAt == expected.startedAt &&
                    actual.turn == expected.turn && !(expected.status == "idle" && actual.status != "idle")
            }
            if (owner != generation) return@changeSessions
            if (targets.size != confirmed.size) {
                mutable.update { it.copy(notice = AgentNotice.SessionChanged, sessionChangeNotice = AgentNotice.SessionChanged) }
                return@changeSessions
            }
            for (session in targets) {
                closeConfirmed(owner, session.key, session.instanceId)
            }
        }
    }

    internal fun deleteSession(
        backendId: String, sessionId: String, cwd: String?, confirmed: AgentLiveSession?, inactiveOnly: Boolean,
    ) {
        val store = sessionSnapshots?.get(backendId)
        val expected = catalogScope(backendId)
        changeSessions(backendId) { owner ->
            val instanceId = confirmed?.instanceId
            if (confirmed != null) {
                val actual = operations.list(lang, only = emptyList()).live.singleOrNull { it.key == confirmed.key }
                if (owner != generation) return@changeSessions
                if (instanceId.isNullOrBlank() || actual == null || !matches(confirmed, actual) ||
                    actual.sessionId != sessionId || actual.backendId != backendId || actual.cwd != confirmed.cwd ||
                    (confirmed.status == "idle" && actual.status != "idle") || actual.turn != confirmed.turn) {
                    mutable.update { it.copy(notice = AgentNotice.SessionChanged, sessionChangeNotice = AgentNotice.SessionChanged) }
                    return@changeSessions
                }
            }
            if (store?.active == false) return@changeSessions
            operations.deleteSession(backendId, sessionId, cwd, instanceId, inactiveOnly, expected)
            if (store?.active == false) return@changeSessions
            if (owner == generation && mutable.value.chat?.isEditedSession(backendId, sessionId, cwd, instanceId) == true) {
                leaveChat()
            }
            store?.change(backendId, sessionId, null)
        }
    }

    /** An explicit tap on a failed or closed history row must never create a new chat. */
    internal fun retryCurrentSession() {
        val chat = mutable.value.chat ?: return
        if (chat.sessionId.isNullOrBlank() || chat.configuring || chat.sending) return
        if (chat.connection == AgentConnection.Disconnected) return reconnect()
        if (chat.connection != AgentConnection.Ended) return
        val owner = generation
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                resumeEnded(owner, chat)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (owner == generation) notice(AgentNotice.Failed(error.message.orEmpty()))
            }
        }
    }

    /** Tries to read the open session again after it was lost. */
    fun reconnect() {
        val chat = mutable.value.chat ?: return
        if (chat.previewExpired) return
        if (chat.codexCopy?.busy == true) return
        if (chat.connection == AgentConnection.Ended) return retryCurrentSession()
        if (chat.connection == AgentConnection.Opening || chat.connection == AgentConnection.Reconnecting) return
        // The first open/resume may have failed before there was a live key to watch.
        if (chat.connection == AgentConnection.Disconnected) retryOpen?.let { retry ->
            if (chat.sending || chat.configuring) return
            retry()
            return
        }
        val owner = generation
        reattach?.cancel()
        clearStopNotice()
        updateChat(owner) { it.copy(connection = AgentConnection.Reconnecting) }
        reattach = scope.launch { readAgain(owner, chat) }
    }

    /** Only a typed provider mismatch arms this action. A normal retry never forks. */
    internal fun codexCopy(shown: AgentChat, action: CodexCopyAction, current: () -> Boolean) {
        val source = shown.sessionId ?: return
        val previous = shown.codexCopy ?: return
        val owner = shown.id
        val grant = commandGrant
        val visit = previewVisit
        fun owns(step: CodexCopyState): Boolean {
            val page = mutable.value
            val live = page.chat ?: return false
            return owner == generation && live.codexCopy === step && live.backendId == "codex" &&
                live.sessionId == source && live.cwd == shown.cwd && live.draftKey == shown.draftKey &&
                live.connection == AgentConnection.Disconnected && !live.sending && !live.configuring &&
                page.history == null && current() && ownsSavedHistory(live) &&
                grant == commandGrant && visit === previewVisit && visit?.invoke() != false
        }
        checkPreviewAccess()
        if (!owns(previous)) return
        val pending = when (action) {
            CodexCopyAction.Request -> {
                if (!previous.canRequest) return
                CodexCopyState(CopyPhase.Checking)
            }
            CodexCopyAction.Cancel -> {
                if (previous.phase == CopyPhase.Confirm) updateChat(owner) { it.copy(codexCopy = CodexCopyState()) }
                return
            }
            CodexCopyAction.Confirm -> {
                if (previous.phase != CopyPhase.Confirm || previous.offer == null) return
                CodexCopyState(CopyPhase.Copying)
            }
        }
        updateChat(owner) { it.copy(codexCopy = pending) }
        fun finish(next: CodexCopyState) = updateChat(owner) {
            if (it.codexCopy === pending) it.copy(codexCopy = next) else it
        }
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                if (!owns(pending)) return@launch
                if (action == CodexCopyAction.Request) {
                    val offer = readWhenReady({ owns(pending) }) {
                        operations.codexForkOffer(source, shown.cwd, shown.catalogScope)
                    }
                    if (owns(pending)) finish(CodexCopyState(CopyPhase.Confirm, offer))
                } else {
                    val copy = operations.codexFork(checkNotNull(previous.offer))
                    if (!owns(pending)) return@launch
                    // A new visit and draft key leave the source text and attachments in their own editor.
                    // While the fork has no title of its own, its row must be distinguishable
                    // from the original. A real title from the watch still takes precedence.
                    val sourceTitle = shown.title?.takeIf { it.isNotBlank() } ?: "Codex"
                    val target = shown.catalogScope
                    openChat(AgentChat("codex", sessionId = copy.sessionId, title = strings.featuresPresetCopyName(sourceTitle),
                        cwd = copy.cwd, catalogScope = target),
                        entry = AgentEntryTarget("codex", current = current), copied = true) {
                        operations.resume("codex", copy.sessionId, copy.cwd, lang, catalogScope = target)
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (owns(pending) && error.invalidatesAgentHistory()) {
                    sessionSnapshots?.reject(shown.backendId, conversationCatalog)
                    discardPreview(owner)
                    return@launch
                }
                if (owns(pending)) finish(CodexCopyState(when ((error as? DshRemoteException)?.code) {
                    "agent-backends/codex-fork-expired" -> CopyPhase.Expired
                    "agent-backends/codex-fork-failed" -> CopyPhase.Unknown
                    else -> if (action == CodexCopyAction.Request) CopyPhase.Failed else CopyPhase.Unknown
                }))
            } finally {
                // The route may have lost ownership without a change to its chat id.
                checkPreviewAccess()
                finish(pending.invalidate())
            }
        }
    }

    fun send(text: String, images: List<PromptImage> = emptyList()) = submit(text, images, retry = null)

    internal fun retryFailedSend(id: String) {
        val state = mutable.value
        val chat = state.chat ?: return
        if (chat.sending || state.history != null || state.changingSessions || !activity.ownsComposer(chat)) return
        val row = outbox.linked(chat)?.takeIf { it.id == id && it.ownsRetry(chat) } ?: return
        val refusal = row.rejection ?: return
        submit(
            row.message, row.input.media?.images.orEmpty(), retry = null,
            selectedTurn = refusal.selectedTurn, steer = refusal.steer,
            files = row.input.media?.files.orEmpty(), replacing = row,
        )
    }

    internal fun sendWithMode(turn: AgentWorkId, steer: Boolean, text: String, images: List<PromptImage>) =
        submit(text, images, retry = null, selectedTurn = turn, steer = steer)

    internal fun sendAttachments(
        turn: AgentWorkId?, steer: Boolean, text: String, images: List<PromptImage>, files: List<ChatFileDraft>,
    ) = submit(text, images, retry = null, selectedTurn = turn, steer = steer, files = files)

    internal fun interruptAndSend(
        turn: AgentWorkId, text: String, images: List<PromptImage>, files: List<ChatFileDraft>, current: () -> Boolean,
    ) = submit(text, images, retry = null, selectedTurn = turn, files = files, interrupt = current)

    private fun submit(
        text: String,
        images: List<PromptImage>,
        retry: AgentQueued?,
        selectedTurn: AgentWorkId? = null,
        steer: Boolean = false,
        files: List<ChatFileDraft> = emptyList(),
        interrupt: (() -> Boolean)? = null,
        replacing: DeliveryRow? = null,
    ) {
        val chat = mutable.value.chat ?: return
        if (interrupt != null) {
            if (selectedTurn == null || selectedTurn !== chat.interruptOwner || !interrupt() || mutable.value.history != null) return
        } else if (selectedTurn != null && (selectedTurn !== chat.sendModeOwner || steer && !chat.steers)) return
        // A message must not overtake a switch of the model it should run on.
        if (chat.sending || chat.stopping || chat.configuring || (text.isBlank() && images.isEmpty() && files.isEmpty())) return
        val ended = chat.connection == AgentConnection.Ended
        if (!ended && chat.connection != AgentConnection.Connected) return
        val login = retry == null && selectedTurn == null && images.isEmpty() && files.isEmpty() &&
            text.trim() == "/login" && chat.capabilities.login
        val captured = replacing?.input ?: outbox.capture?.takeIf { it.first == chat.draftKey && retry == null }?.second
        outbox.capture = null
        if (!login && retry == null) {
            val duplicate = outbox.duplicate(chat, text, captured)
            if (duplicate != null) {
                if (duplicate.matches(chat) && duplicate.phase == DeliveryPhase.Unknown) deliveryAction(chat, duplicate.id!!, false)
                else if (duplicate.phase == DeliveryPhase.Confirmed || duplicate.phase == DeliveryPhase.Queued)
                    notice(AgentNotice.AlreadyAccepted)
                else notice(AgentNotice.SubmitUnsure)
                return
            }
        }
        if (!ended && !chat.takesInputNow && !login && interrupt == null) {
            mutable.update { it.copy(notice = AgentNotice.Busy) }
            return
        }
        val owner = generation
        val grant = commandGrant
        fun currentSubmission(): Boolean {
            if (owner != generation) return false
            if (interrupt != null && (!interrupt() || mutable.value.history != null)) return false
            val current = mutable.value.chat ?: return false
            if (current.draftKey != chat.draftKey || current.draftAccount != chat.draftAccount ||
                !sameDirectory(chat.cwd, current.cwd)) return false
            if (retry == null && selectedTurn == null) return true
            return current.activity.attachment === chat.activity.attachment &&
                (retry == null || current.timeline.queue.any { it === retry })
        }
        fun rememberRetry(item: AgentQueued, uncertain: Boolean = false) = updateChat(owner) {
            it.copy(activity = it.activity.copy(
                resent = it.activity.resent + item.ref,
                uncertain = if (uncertain) it.activity.uncertain + item.ref else it.activity.uncertain,
            ))
        }
        // Reserve memory before opening a process, uploading files or interrupting a running turn.
        val reserved = if (login || retry != null) null else DeliveryRow(chat.storageKey,
            captured ?: AgentInput(text), newId(), chat.instanceId, chat.draftKey, text)
        if (reserved != null && replacing == null) {
            if (!outbox.add(reserved)) {
                notice(AgentNotice.HoldFull)
                return
            }
            outbox.unlinkPrevious(chat, reserved)
        }
        updateChat(owner) { it.copy(sending = true, lastSubmissionId = replacing?.id ?: reserved?.id) }
        mutable.update { it.copy(notice = null) }
        scope.launch {
            var dispatched: DeliveryRow? = null
            var submittedTo: AgentChat? = null
            try {
                // An ended session is picked up again first; the person asked for this message now.
                val key = if (ended) resumeEnded(owner, chat) else chat.key
                if (key == null || !currentSubmission()) return@launch
                val source = mutable.value.chat ?: return@launch
                // Only an explicit resume of an ended chat may replace the link before dispatch.
                if (!ended && source.activity.attachment !== chat.activity.attachment) return@launch
                fun attached(): Boolean {
                    val live = mutable.value.chat ?: return false
                    if (replacing != null && dispatched == null && (!outbox.has(replacing) || !replacing.ownsRetry(live) ||
                        mutable.value.history != null || mutable.value.changingSessions)) return false
                    return currentSubmission() && (interrupt != null || !live.stopping) && grant == commandGrant &&
                        live.key == key && live.connection == AgentConnection.Connected &&
                        live.quotaScope == source.quotaScope && live.timeline.usage.accountRevision == source.timeline.usage.accountRevision &&
                        live.activity.attachment === source.activity.attachment && live.capabilities == source.capabilities &&
                        (selectedTurn == null || live.activity.inputTurn === selectedTurn)
                }
                if (!attached()) return@launch
                if (login) {
                    if (!source.capabilities.login) {
                        notice(AgentNotice.LoginFailed)
                        return@launch
                    }
                    try {
                        operations.login(key)
                        if (attached()) updateChat(owner) { it.copy(acceptedCount = it.acceptedCount + 1, initialDraft = "",
                            acceptedDraft = captured?.snapshot()) }
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: Exception) {
                        if (attached()) notice(AgentNotice.LoginFailed)
                    }
                    return@launch
                }
                val pictures = if (images.isEmpty()) images else {
                    val limits = source.capabilities.imageLimits
                    if (limits == null) {
                        val name = mutable.value.backends.firstOrNull { it.id == source.backendId }?.label ?: source.backendId
                        notice(AgentNotice.ImagesUnsupported(name))
                        return@launch
                    }
                    if (images.size > limits.maxImagesPerMessage) {
                        notice(AgentNotice.ImageLimit(limits.maxImagesPerMessage))
                        return@launch
                    }
                    val resized = try {
                        fitAgentImages(images, limits)
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: Exception) {
                        if (attached()) notice(AgentNotice.ImageReadFailed)
                        return@launch
                    }
                    if (!attached()) return@launch
                    if (resized == null) {
                        notice(AgentNotice.ImagesTooLarge)
                        return@launch
                    }
                    resized
                }
                val paths = try {
                    files.map { file -> operations.putFile(key, file.name, file.bytes, source.instanceId, ::attached) }
                } catch (error: DshRemoteException) {
                    if (attached() && !expiredAttachment(owner, source, grant, error)) notice(AgentNotice.UploadFailed)
                    return@launch
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    if (attached()) notice(AgentNotice.UploadFailed)
                    return@launch
                }
                if (!attached()) return@launch
                if (interrupt != null) {
                    // Prepare the attachments before cancelling. An unsupported image or failed
                    // upload must leave both the running Agent and the editor untouched.
                    val requested = selectedTurn ?: return@launch
                    updateChat(owner) { it.copy(stopping = true) }
                    try {
                        val target = turn ?: lookupTurn(key)
                        if (!attached()) return@launch
                        if (target == null || chat.instanceId != null && target.instanceId != chat.instanceId) {
                            notice(AgentNotice.SessionChanged)
                            return@launch
                        }
                        operations.cancel(key, target)
                        // A cancel receipt alone never authorizes a follow-up. Only the
                        // watched transition of this very turn to idle can release it.
                        val result = withTimeoutOrNull(stopWaitMs) {
                            state.first { !attached() || it.chat?.timeline?.running != true }
                        }
                        if (result == null) {
                            if (attached()) notice(AgentNotice.StopUnconfirmed)
                            return@launch
                        }
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (error: Exception) {
                        if (attached() && !expiredAttachment(owner, source, grant, error)) stopFailure(error)
                        return@launch
                    } finally {
                        updateChat(owner) {
                            if (it.activity.attachment === chat.activity.attachment && it.activity.inputTurn === requested)
                                it.copy(stopping = false) else it
                        }
                    }
                    val live = mutable.value.chat ?: return@launch
                    if (!currentSubmission() || grant != commandGrant || live.key != key || live.instanceId != chat.instanceId ||
                        live.connection != AgentConnection.Connected || live.capabilities != source.capabilities ||
                        live.timeline.running || live.activity.endedInputTurn !== requested ||
                        live.timeline.usage.accountRevision != source.timeline.usage.accountRevision ||
                        live.quotaScope != source.quotaScope
                    ) return@launch
                }
                val current = mutable.value.chat ?: return@launch
                if (current.connection != AgentConnection.Connected || current.key != key) return@launch
                if (!current.takesInputNow) {
                    notice(AgentNotice.Busy)
                    return@launch
                }
                val placement = if ((steer || retry?.steer == true) && current.timeline.running && current.steers) {
                    AgentPlacement.STEER
                } else current.placement
                val message = if (paths.isEmpty()) text else buildList {
                    if (text.isNotBlank()) add(text.trim() + "\n")
                    paths.forEach { add("Attached file: $it") }
                }.joinToString("\n")
                val requestId = reserved?.id ?: newId()
                val listener = onAcceptedText
                if (reserved != null) {
                    reserved.storage = current.storageKey
                    reserved.instance = current.instanceId
                    reserved.nativeQueue = current.timeline.running && placement != AgentPlacement.TURN &&
                        current.backendId in setOf("codex", "claude")
                    if (replacing != null) {
                        if (!attached() || !outbox.replace(replacing, reserved)) return@launch
                        updateChat(owner) { it.copy(lastSubmissionId = reserved.id) }
                    }
                    dispatched = reserved
                }
                submittedTo = current
                val receipt = operations.submit(key, message, requestId, placement, pictures, current.instanceId)
                if (dispatched?.retired == true) return@launch
                if (!receipt.accepted || receipt.dropped) {
                    val failure = AgentNotice.Failed(receipt.reason?.takeIf { it.isNotBlank() } ?: strings.stateSendFailed)
                    // Pi may still advertise a provider that was disabled after the process
                    // started. Repeating the identical request cannot fix a model refusal.
                    val modelIssue = if (current.backendId == "acp:pi" && receipt.dropped) when (receipt.reason) {
                        "Select an enabled Pi channel model before sending" -> AgentNotice.ModelUnavailable
                        "Cannot verify the Pi channel model" -> AgentNotice.ConfigUnconfirmed(current.backendId, AgentSetting.MODEL)
                        else -> null
                    } else null
                    val guard = if (modelIssue == null && interrupt == null && !isAgentAuthenticationFailure(failure.message) &&
                        (images.isEmpty() && files.isEmpty() || captured?.media != null))
                        AgentRejection(current, failure, selectedTurn, steer) else null
                    submissionRefused(dispatched, owner, currentSubmission(), failure, guard)
                    if (modelIssue != null && attached() && mutable.value.notice === failure) notice(modelIssue)
                    return@launch
                }
                dispatched?.let { row ->
                    if (row.proof == null) row.queued = row.queued || receipt.queued || row.nativeQueue
                    recordAccepted(row)
                }
                if (!currentSubmission()) return@launch
                // A terminal queue event can win the race with the enqueue response.
                if (dispatched?.phase in setOf(DeliveryPhase.Unknown, DeliveryPhase.Refused, DeliveryPhase.Withdrawn)) return@launch
                // A retry from the remote queue must never clear a new composer draft.
                if (retry != null) rememberRetry(retry)
                else {
                    updateChat(owner) { it.copy(acceptedCount = it.acceptedCount + 1, initialDraft = "",
                        acceptedDraft = reserved?.input?.snapshot()) }
                    if (text.isNotBlank() && listener != null && listener === onAcceptedText && attached()) {
                        listener(key, requestId, text)
                    }
                }
            } catch (error: CancellationException) {
                if (submittedTo != null && retry != null && currentSubmission()) rememberRetry(retry, uncertain = true)
                dispatched?.phase = DeliveryPhase.Unknown
                if (dispatched != null && !dispatched.retired && scope.isActive && currentSubmission()) notice(AgentNotice.SubmitUnsure)
                throw error
            } catch (error: DshRemoteException) {
                if (dispatched?.retired == true) return@launch
                if (submittedTo != null && error.code.substringAfterLast('/') == "submission-unknown") {
                    if (dispatched != null) lostReceipt(dispatched, owner)
                    else if (retry != null && currentSubmission()) {
                        rememberRetry(retry, uncertain = true)
                        notice(AgentNotice.SubmitUnsure)
                    }
                } else {
                    if (submittedTo != null && error.code == "agent-backends/not-live") {
                        val row = dispatched
                        if (row != null && row.proof != null && row.proof != AgentDelivery.Refused) {
                            // The watch may already have confirmed this exact request.
                            submissionRefused(row, owner, currentSubmission(), AgentNotice.Failed(error.message))
                        } else {
                            row?.let(outbox::forget)
                            if (currentSubmission()) expiredAttachment(owner, submittedTo, grant, error)
                        }
                    } else {
                        // Only a submit receipt with an explicit verdict can offer a shortcut.
                        submissionRefused(dispatched, owner, currentSubmission(), AgentNotice.Failed(error.message))
                    }
                }
            } catch (_: Exception) {
                if (dispatched != null) lostReceipt(dispatched, owner)
                else if (currentSubmission()) {
                    if (retry != null) rememberRetry(retry, uncertain = true)
                    notice(AgentNotice.SubmitUnsure)
                }
            } finally {
                if (reserved != null && dispatched == null) outbox.forget(reserved)
                updateChat(owner) { it.copy(sending = false) }
            }
        }
    }

    private fun submissionRefused(
        row: DeliveryRow?, owner: Int, current: Boolean, failure: AgentNotice.Failed, guard: AgentRejection? = null,
    ) {
        if (row != null) {
            if (row.proof != null && row.proof != AgentDelivery.Refused) {
                // A matching user.message or pending item is stronger than a late error.
                if (row.proof == AgentDelivery.Unknown) {
                    row.phase = DeliveryPhase.Unknown
                    if (current) notice(AgentNotice.SubmitUnsure)
                } else if (current) settle(row, owner) else recordAccepted(row)
                return
            }
            row.phase = DeliveryPhase.Refused
            if (current) row.rejection = guard
        }
        if (current) notice(failure)
    }

    private fun recordAccepted(row: DeliveryRow) {
        val chat = mutable.value.chat
        val current = chat?.takeIf { row.matches(it) }
        when {
            row.proof == AgentDelivery.Unknown -> row.phase = DeliveryPhase.Unknown
            row.proof == AgentDelivery.Withdrawn -> row.phase = DeliveryPhase.Withdrawn
            row.proof == AgentDelivery.Refused -> row.phase = DeliveryPhase.Refused
            !row.claimed && (row.queued || current?.timeline?.queue?.any { it.id == row.id && !it.dropped } == true) -> {
                outbox.rememberQueued(row)
                row.phase = DeliveryPhase.Queued
            }
            row.linked && (current?.draftKey != row.visit || current?.lastSubmissionId != row.id) ->
                row.phase = DeliveryPhase.Confirmed
            else -> outbox.forget(row)
        }
    }

    private suspend fun lostReceipt(row: DeliveryRow, owner: Int) {
        row.phase = DeliveryPhase.Unknown
        if (owner != generation) return
        val chat = mutable.value.chat ?: return
        if (!row.matches(chat)) return
        if (row.proof != null && row.proof != AgentDelivery.Unknown) settle(row, owner)
        else checkDelivery(chat, row, owner, false)
    }

    internal fun deliveryAction(shown: AgentChat, id: String, withdraw: Boolean) {
        val owner = generation
        val row = outbox.shown(shown).singleOrNull { it.id == id } ?: return
        if (!row.matches(shown) || row.checking || !activity.ownsComposer(shown)) return
        scope.launch { checkDelivery(shown, row, owner, withdraw) }
    }

    private suspend fun checkDelivery(shown: AgentChat, row: DeliveryRow, owner: Int, withdraw: Boolean) {
        val id = row.id ?: return
        val key = shown.key ?: return
        val grant = commandGrant
        fun current() = generation == owner && grant == commandGrant && outbox.has(row) && mutable.value.chat?.let {
            it.connection == AgentConnection.Connected && it.key == key && it.activity.attachment === shown.activity.attachment &&
                it.quotaScope == shown.quotaScope && it.timeline.usage.accountRevision == shown.timeline.usage.accountRevision &&
                row.matches(it)
        } == true
        if (!current() || row.checking) return
        if (withdraw) {
            if (!row.canWithdraw(shown) ||
                (!row.queued && mutable.value.chat?.timeline?.queue?.none { it.id == id && !it.dropped } != false)) return
        } else if (row.phase != DeliveryPhase.Unknown) return
        row.checking = true
        try {
            if (withdraw) {
                if (operations.withdrawQueued(key, shown.instanceId!!, id) && current() &&
                    row.phase == DeliveryPhase.Queued && !row.claimed) row.proof = AgentDelivery.Withdrawn
            } else {
                val proof = operations.submission(key, shown.instanceId, id)
                if (current() && (row.proof == null || row.proof == AgentDelivery.Unknown)) {
                    if (proof == AgentDelivery.Accepted && row.nativeQueue && !row.claimed) {
                        if (row.proof == null) row.proof = AgentDelivery.Queued
                    } else row.proof = proof
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            // A failed read is not a new send. A lost withdrawal is not permission to send again.
            if (current() && expiredAttachment(owner, shown, grant, error)) return
        } finally {
            row.checking = false
        }
        if (!current()) return
        if (withdraw && row.proof != AgentDelivery.Withdrawn) {
            // The request may have succeeded just before the wire broke. A read
            // recovers its result without issuing another withdrawal or prompt.
            row.checking = true
            val latest = try {
                operations.submission(key, shown.instanceId, id)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (current() && expiredAttachment(owner, shown, grant, error)) return
                null
            } finally {
                row.checking = false
            }
            if (!current()) return
            if (row.phase == DeliveryPhase.Queued && latest != null && latest != AgentDelivery.Queued) {
                row.proof = latest
                if (latest == AgentDelivery.Accepted) row.claimed = true
                settle(row, owner)
            }
            if (row.phase == DeliveryPhase.Withdrawn) return
            notice(AgentNotice.WithdrawFailed(id))
        } else if (row.proof == null || row.proof == AgentDelivery.Unknown) notice(AgentNotice.SubmitUnsure)
        else settle(row, owner)
    }

    private fun settle(row: DeliveryRow, owner: Int) {
        val chat = mutable.value.chat ?: return
        if (generation != owner || !outbox.has(row) || !row.matches(chat)) return
        if (row.phase == DeliveryPhase.Queued && row.proof != AgentDelivery.Withdrawn &&
            row.proof != AgentDelivery.Refused && row.proof != AgentDelivery.Unknown) {
            if (row.claimed) recordAccepted(row)
            return
        }
        when (row.proof) {
            AgentDelivery.Unknown -> {
                row.phase = DeliveryPhase.Unknown
                return
            }
            AgentDelivery.Queued, AgentDelivery.Accepted -> {
                row.queued = row.proof == AgentDelivery.Queued
                recordAccepted(row)
                if (row.linked && chat.draftKey == row.visit && chat.lastSubmissionId == row.id) {
                    updateChat(owner) { it.copy(acceptedCount = it.acceptedCount + 1, initialDraft = "",
                        acceptedDraft = row.input.snapshot()) }
                    if (row.message.isNotBlank()) onAcceptedText?.invoke(chat.key ?: return, row.id!!, row.message)
                }
            }
            AgentDelivery.Withdrawn -> row.phase = DeliveryPhase.Withdrawn
            AgentDelivery.Refused -> row.phase = DeliveryPhase.Refused
            null -> return
        }
        mutable.update { state ->
            if (state.notice == AgentNotice.SubmitUnsure || state.notice === row.rejection?.notice ||
                (state.notice as? AgentNotice.WithdrawFailed)?.id == row.id && row.phase != DeliveryPhase.Queued
            ) state.copy(notice = null)
            else state
        }
    }

    private fun observeDelivery(owner: Int, events: List<JsonObject>) {
        val chat = mutable.value.chat ?: return
        outbox.reattached(chat)
        outbox.observe(chat, events)
        for (row in outbox.shown(chat)) if (row.matches(chat) &&
            (row.phase == DeliveryPhase.Queued || row.phase == DeliveryPhase.Unknown && row.proof != null ||
                row.phase == DeliveryPhase.Refused && row.proof != null && row.proof != AgentDelivery.Refused)) settle(row, owner)
    }

    private suspend fun lookupTurn(key: String): AgentTurnTarget? {
        val roster = withTimeoutOrNull(stopWaitMs) { operations.list(lang, only = emptyList()) }
            ?: throw DshTransportException("Agent turn lookup timed out")
        return roster.live.singleOrNull { it.key == key }?.turn
    }

    private fun stopFailure(error: Exception) {
        notice(if (error is DshTransportException || error is java.io.IOException ||
            (error as? DshRemoteException)?.code == "agent-backends/cancel-result-unknown")
            AgentNotice.StopUnconfirmed else AgentNotice.Failed(error.message.orEmpty()))
    }

    fun stop() {
        val chat = mutable.value.chat ?: return
        val key = chat.key ?: return
        if (chat.stopping || !chat.timeline.running || chat.connection != AgentConnection.Connected) return
        val owner = generation
        val target = turn
        val grant = commandGrant
        val warning = chat.timeline.stall
        fun ownsTurn(live: AgentChat) = owner == generation && live.key == key && live.instanceId == chat.instanceId &&
            live.activity.attachment === chat.activity.attachment && live.activity.inputTurn === chat.activity.inputTurn
        fun current(requireWarning: Boolean = false): Boolean {
            val live = mutable.value.chat ?: return false
            return ownsTurn(live) && grant == commandGrant && live.connection == AgentConnection.Connected && live.timeline.running &&
                live.quotaScope == chat.quotaScope && live.timeline.usage.accountRevision == chat.timeline.usage.accountRevision &&
                (!requireWarning || warning == null || live.timeline.stall === warning && activity.ownsComposer(chat))
        }
        clearStopNotice()
        updateChat(owner) { it.copy(stopping = true) }
        scope.launch {
            try {
                if (!current(requireWarning = true)) return@launch
                // A list reply can arrive after progress, a new turn, or even a new process at the same key.
                val resolved = target ?: lookupTurn(key)
                if (!current(requireWarning = true)) return@launch
                if ((resolved == null && (warning != null || chat.instanceId != null)) ||
                    (resolved != null && chat.instanceId != null && resolved.instanceId != chat.instanceId)) {
                    notice(AgentNotice.SessionChanged)
                    return@launch
                }
                operations.cancel(key, resolved)
                // The Host may acknowledge a cancellation while the Agent is still working.
                // A fresh delta dismisses a stall warning, but cannot end this wait.
                val ended = withTimeoutOrNull(stopWaitMs) { state.first { !current() } }
                if (ended == null && current()) notice(AgentNotice.StopUnconfirmed)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                if (current() && !expiredAttachment(owner, chat, grant, error)) stopFailure(error)
            } finally {
                updateChat(owner) { if (ownsTurn(it)) it.copy(stopping = false) else it }
            }
        }
    }

    fun respond(requestId: String, decision: AgentPermissionDecision, optionId: String? = null) {
        val chat = mutable.value.chat ?: return
        if (chat.configuring) return
        val request = chat.timeline.permissions.singleOrNull { it.requestId == requestId } ?: return
        if ((decision to optionId) !in permissionChoices(request)) return
        respondTo(request, decision, optionId)
    }

    private fun respondTo(
        request: AgentPermissionRequest,
        decision: AgentPermissionDecision,
        optionId: String?,
        current: (AgentChat) -> Boolean = { true },
    ) {
        val requestId = request.requestId
        answer(requestId, { chat -> chat.timeline.permissions.any { it === request } }, current) { key, owner ->
            val already = operations.respondPermission(key, requestId, decision, optionId)
            if (already != null && owner == generation) {
                notice(AgentNotice.AlreadyAnswered(already.startsWith("allow")))
            }
        }
    }

    /** Only a confirmed card may switch this attachment. New Hosts settle it as part of mode. */
    internal fun allowForSession(
        shown: AgentChat,
        request: AgentPermissionRequest,
        riskAccepted: Boolean = false,
        current: () -> Boolean = { true },
    ) {
        if (!riskAccepted) return
        val grant = shown.sessionGrant(request) ?: return
        fun pending(chat: AgentChat) = current() && activity.ownsRequest(request.ticket) &&
            chat.key == shown.key && chat.backendId == shown.backendId &&
            chat.activity.attachment === shown.activity.attachment && chat.sessionGrant(request) == grant &&
            chat.answering.isEmpty() && !chat.stopping && mutable.value.history == null
        fun canStart(chat: AgentChat) = pending(chat) && chat.capabilities.mode == shown.capabilities.mode
        if (!canStart(mutable.value.chat ?: return)) return
        configure(AgentSetting.MODE, beforeRequest = ::canStart, onApplied = { live ->
            if (live.capabilities.mode != grant.mode) {
                notice(AgentNotice.ConfigUnconfirmed(live.backendId, AgentSetting.MODE))
            } else if (pending(live)) {
                // Older Hosts acknowledge the mode but leave the original card waiting.
                respondTo(request, AgentPermissionDecision.ALLOW_ONCE, grant.onceId) {
                    current() && activity.ownsRequest(request.ticket) && it.capabilities.mode == grant.mode &&
                        it.activity.attachment === shown.activity.attachment && mutable.value.history == null
                }
            }
        }) { key, chat -> changeMode(key, chat.backendId, grant.mode) }
    }

    /** One answer per question, in order; null declines. */
    fun answerQuestion(requestId: String, answers: List<AgentQuestionAnswer>?) {
        val request = mutable.value.chat?.timeline?.questions?.singleOrNull { it.requestId == requestId } ?: return
        answer(requestId, { chat -> chat.timeline.questions.any { it === request } }) { key, _ ->
            operations.answerQuestion(key, requestId, answers)
        }
    }

    /** A stale send tap must not answer another prompt or become a new chat message. */
    internal fun answerFromComposer(question: AgentQuestionRequest, text: String, onAccepted: () -> Unit) {
        if (text.isBlank()) return
        answer(question.requestId, { it.timeline.composerQuestion === question }) { key, owner ->
            operations.answerQuestion(key, question.requestId, listOf(AgentQuestionAnswer(emptyList(), text.trim())))
            if (owner == generation) onAccepted()
        }
    }

    fun dismissNotice() = mutable.update { it.copy(notice = null) }

    internal fun initialize(shown: AgentChat) {
        if (!shown.capabilities.init || !activity.canRunCommand(shown)) return
        configure(null) { key, _ ->
            operations.init(key)
            unchanged to null
        }
    }

    internal fun goal(shown: AgentChat, action: AgentGoalAction, objective: String?) {
        val goal = shown.timeline.goal
        fun ownsGoal(now: AgentChat) = now.capabilities.goals && now.timeline.goal?.ticket === goal?.ticket
        if (!activity.canRunCommand(shown) || mutable.value.chat?.let(::ownsGoal) != true) return
        val resume = goal?.phase in listOf("paused", "blocked")
        if (action == AgentGoalAction.Set && objective.isNullOrBlank() ||
            action != AgentGoalAction.Set && goal == null ||
            action == AgentGoalAction.Pause && (resume || goal?.phase == "complete") ||
            action == AgentGoalAction.Resume && !resume
        ) return
        configure(null) { key, _ ->
            if (mutable.value.chat?.let(::ownsGoal) == true) when (action) {
                AgentGoalAction.Set -> operations.setGoal(key, objective.orEmpty().trim())
                AgentGoalAction.Pause -> operations.pauseGoal(key)
                AgentGoalAction.Resume -> operations.resumeGoal(key)
                AgentGoalAction.Clear -> operations.clearGoal(key)
            }
            // As with background tasks, only the stream changes the visible goal.
            unchanged to null
        }
    }

    fun controlActions(current: () -> Boolean = { true }): AgentControlActions {
        val shown = mutable.value.chat
        val defaults = modeDefaults?.takeIf { shown != null && it.supports(shown.backendId) }
        fun owns() = shown != null && current() && activity.ownsComposer(shown) && activity.canRunCommand(shown)
        fun open(models: Boolean) {
            if (shown == null || !owns() || shown.modeDefault?.saving == true) return
            if (defaults != null && defaults === modeDefaults && shown.modeDefault == null) {
                refreshModeDefault(shown, defaults, current)
            }
            // A temporary Host catalog failure still returns a live attachment with an empty options array.
            // Ask only on a user's model action. Never wake a backend or create a replacement session.
            if (models && shown.needsModelOptions) refreshCapabilities(current)
        }
        return AgentControlActions(
            onOpen = { open(models = true) },
            onOpenMode = { open(models = false) },
            onRefresh = {
                if (shown != null && owns() && shown.modeDefault?.saving != true) {
                    if (defaults != null && defaults === modeDefaults) refreshModeDefault(shown, defaults, current)
                    refreshCapabilities(current)
                }
            },
            onModel = { if (owns()) setModel(it) },
            onEffort = { if (owns()) setEffort(it) },
            onMode = { mode, accepted -> if (owns()) setMode(mode, accepted) },
            onDefaultMode = { mode, accepted ->
                if (shown != null && defaults != null && defaults === modeDefaults && owns()) {
                    saveModeDefault(shown, defaults, mode, accepted) { defaults === modeDefaults && owns() }
                }
            },
        )
    }

    private fun refreshModeDefault(shown: AgentChat, defaults: AgentModeDefaults, current: () -> Boolean) {
        val owner = generation
        updateChat(owner) { it.copy(modeDefault = null) }
        scope.launch {
            val choice = defaults.load(shown.backendId)
            if (defaults === modeDefaults && current() && activity.ownsComposer(shown)) {
                updateChat(owner) { if (it.modeDefault == null) it.copy(modeDefault = choice) else it }
            }
        }
    }

    private fun saveModeDefault(
        shown: AgentChat, defaults: AgentModeDefaults, mode: String, accepted: Boolean, current: () -> Boolean,
    ) {
        val previous = shown.modeDefault ?: return
        if (previous.saving || previous.unreadable || previous.mode == mode || mode != shown.currentMode ||
            isBypassMode(mode) && !accepted || mutable.value.chat?.modeDefault !== previous) return
        val owner = generation
        val pending = previous.copy(saving = true, saveFailed = false)
        updateChat(owner) { it.copy(modeDefault = pending) }
        scope.launch {
            fun owns() = current() && mutable.value.chat?.modeDefault === pending
            val saved = defaults.save(shown.backendId, mode, previous.mode, ::owns)
            val next = when {
                !owns() -> null
                saved -> AgentModeDefault(mode)
                else -> previous.copy(saveFailed = true)
            }
            updateChat(owner) { if (it.modeDefault === pending) it.copy(modeDefault = next) else it }
        }
    }

    /** Reads what the session is set to now. */
    fun refreshCapabilities(current: () -> Boolean = { true }) = configure(null, readOwner = current) { key, chat ->
        val read = readCapabilities(key, chat)
        ({ _: AgentSessionCapabilities -> read }) to null
    }

    private suspend fun readCapabilities(key: String, chat: AgentChat): AgentSessionCapabilities {
        val request = configRequest
        return readWhenReady({
            request != null && request === configRequest && chat.activity.attachment === mutable.value.chat?.activity?.attachment
        }) { operations.capabilities(key) }
    }

    // A switch was accepted. A later read failure cannot turn that acknowledgement into
    // a refusal. The final verdict also includes configuration pushes received while waiting.
    private suspend fun readBack(key: String, chat: AgentChat, setting: AgentSetting): ConfigReply = try {
        val read = readCapabilities(key, chat)
        ({ _: AgentSessionCapabilities -> read }) to null
    } catch (_: DshRemoteException) {
        unchanged to AgentNotice.ConfigUnconfirmed(chat.backendId, setting)
    }

    fun setModel(model: String) {
        val chat = mutable.value.chat ?: return
        if (model == chat.capabilities.model || chat.capabilities.models.none { it.id == model }) return
        configure(AgentSetting.MODEL, confirmed = { it.model == model }) { key, current ->
            if (!operations.setModel(key, model)) return@configure unchanged to AgentNotice.ModelRefused
            // As Dart does: these backends accept a switch before it is certain to hold.
            if (current.backendId == "codex" || current.backendId.startsWith("acp:")) {
                readBack(key, current, AgentSetting.MODEL)
            } else {
                ({ old: AgentSessionCapabilities -> old.copy(model = model, modelProvider = null) }) to null
            }
        }
    }

    /** Null returns to the backend's default. */
    fun setEffort(effort: String?) {
        val chat = mutable.value.chat ?: return
        if (effort == chat.capabilities.effort) return
        if (effort != null && chat.capabilities.efforts.none { it.id == effort }) return
        configure(AgentSetting.EFFORT, confirmed = {
            it.effort == effort && (chat.capabilities.model == null || chat.capabilities.model == it.model)
        }) { key, current ->
            operations.setEffort(key, effort)
            if (current.backendId.startsWith("acp:")) {
                readBack(key, current, AgentSetting.EFFORT)
            } else {
                ({ old: AgentSessionCapabilities -> old.copy(effort = effort) }) to null
            }
        }
    }

    /** A mode that skips permission prompts needs [riskAccepted] from an explicit confirmation. */
    fun setMode(mode: String, riskAccepted: Boolean = false) {
        val chat = mutable.value.chat ?: return
        val reset = isBypassMode(chat.capabilities.mode) && mode == chat.safeDefaultMode
        if (mode == chat.capabilities.mode || (!reset && chat.capabilities.modes.none { it.id == mode })) return
        if (isBypassMode(mode) && !riskAccepted) return
        configure(AgentSetting.MODE, confirmed = { it.mode == mode }) { key, target -> changeMode(key, target.backendId, mode) }
    }

    private suspend fun changeMode(key: String, backendId: String, mode: String): ConfigReply {
        val result = operations.setMode(key, mode)
        return ({ old: AgentSessionCapabilities ->
            old.copy(mode = result.mode, syntheticBypass = result.synthetic)
        }) to if (result.mode != mode) AgentNotice.ConfigUnconfirmed(backendId, AgentSetting.MODE) else null
    }

    /**
     * Runs one configuration request. A second choice is ignored meanwhile rather than
     * queued as a surprise write, and a reply for another attachment is dropped.
     */
    private fun configure(
        setting: AgentSetting?,
        readOwner: (() -> Boolean)? = null,
        confirmed: ((AgentSessionCapabilities) -> Boolean)? = null,
        beforeRequest: (AgentChat) -> Boolean = { true },
        onApplied: ((AgentChat) -> Unit)? = null,
        request: suspend (key: String, chat: AgentChat) -> ConfigReply,
    ) {
        val chat = mutable.value.chat ?: return
        val key = chat.key ?: return
        if (chat.connection != AgentConnection.Connected || chat.configuring || chat.sending) return
        val owner = generation
        val token = Any()
        val grant = commandGrant
        fun stillCurrent() = token === configRequest && owner == generation &&
            (readOwner == null || grant == commandGrant && readOwner())
        configRequest = token
        pushedConfig = { it }
        updateChat(owner) { it.copy(configuring = true) }
        mutable.update { it.copy(notice = null) }
        scope.launch {
            try {
                val live = mutable.value.chat ?: return@launch
                if (!stillCurrent() || live.activity.attachment !== chat.activity.attachment || !beforeRequest(live)) return@launch
                val (change, problem) = request(key, chat)
                if (!stillCurrent() || mutable.value.chat?.activity?.attachment !== chat.activity.attachment) return@launch
                applyConfiguration(owner, grant, chat.capabilities, change)
                // A concurrent watch event supersedes the immediate readback in both the
                // displayed value and the verdict. A refusal still belongs to this action.
                val final = mutable.value.chat ?: return@launch
                when {
                    problem != null && problem !is AgentNotice.ConfigUnconfirmed -> notice(problem)
                    confirmed != null && setting != null && !confirmed(final.capabilities) ->
                        notice(AgentNotice.ConfigUnconfirmed(chat.backendId, setting))
                    confirmed == null && problem != null -> notice(problem)
                    else -> onApplied?.invoke(final)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: DshRemoteException) {
                if (stillCurrent()) {
                    notice(if (readOwner != null) AgentNotice.ConfigReadFailed else AgentNotice.Failed(error.message))
                }
            } catch (_: Exception) {
                if (stillCurrent()) {
                    when {
                        readOwner != null -> notice(AgentNotice.ConfigReadFailed)
                        setting == null -> notice(AgentNotice.SubmitUnsure)
                        confirmed?.invoke(mutable.value.chat?.capabilities ?: chat.capabilities) != true ->
                            notice(AgentNotice.ConfigUnconfirmed(chat.backendId, setting))
                    }
                }
            } finally {
                finishConfiguration(owner, token)
            }
        }
    }

    /** Both explicit switches and startup defaults must preserve newer watch events. */
    private fun applyConfiguration(
        owner: Int, grant: Long, before: AgentSessionCapabilities,
        change: (AgentSessionCapabilities) -> AgentSessionCapabilities,
    ) {
        updateChat(owner) {
            val previous = it.capabilities
            // A capabilities refresh normally only reports the model ID. Keep a matching live
            // provider on this attachment, then let newer account/model events take precedence.
            val read = change(previous)
            val next = pushedConfig(if (read.model == previous.model && read.modelProvider == null &&
                previous.modelProvider != null) read.copy(modelProvider = previous.modelProvider) else read)
            it.copy(capabilities = if (grant == commandGrant && next.commandsDeclared) next else
                next.copy(commands = previous.commands, commandsDeclared = previous.commandsDeclared,
                    commandsPending = previous.commandsPending ||
                        (grant == commandGrant && !previous.commandsDeclared && next.commandsPending)))
        }
        if (grant == commandGrant) {
            val latest = mutable.value.chat?.capabilities
            syncCommands(owner, publish = latest?.commands != before.commands ||
                latest?.commandsDeclared != before.commandsDeclared)
        }
    }

    private fun finishConfiguration(owner: Int, token: Any) {
        if (token !== configRequest) return
        configRequest = null
        updateChat(owner) { it.copy(configuring = false) }
    }

    private fun answer(
        requestId: String,
        pending: (AgentChat) -> Boolean,
        current: (AgentChat) -> Boolean = { true },
        deliver: suspend (key: String, owner: Int) -> Unit,
    ) {
        val chat = mutable.value.chat ?: return
        val key = chat.key ?: return
        if (chat.connection != AgentConnection.Connected || requestId in chat.answering || !pending(chat)) return
        val owner = generation
        updateChat(owner) { it.copy(answering = it.answering + requestId) }
        scope.launch {
            val live = mutable.value.chat ?: return@launch
            if (owner != generation || live.activity.attachment !== chat.activity.attachment ||
                live.key != key || live.connection != AgentConnection.Connected || !pending(live)) return@launch
            // The card goes when the Host settles it. A failure only re-enables it.
            if (!current(live) || !write(owner) { deliver(key, owner) }) {
                updateChat(owner) { if (pending(it)) it.copy(answering = it.answering - requestId) else it }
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

    /** A typed refusal can arrive before the watch closes. Keep the editor, revoke
     * the dead process and offer the same guarded recovery as a failed attach. */
    private fun expiredAttachment(owner: Int, shown: AgentChat, grant: Long, error: Exception): Boolean {
        if ((error as? DshRemoteException)?.code != "agent-backends/not-live") return false
        val live = mutable.value.chat ?: return true
        if (owner != generation || grant != commandGrant || live.connection != AgentConnection.Connected ||
            live.activity.attachment !== shown.activity.attachment || live.activity.inputTurn !== shown.activity.inputTurn ||
            live.key != shown.key || live.instanceId != shown.instanceId || live.quotaScope != shown.quotaScope ||
            live.timeline.usage.accountRevision != shown.timeline.usage.accountRevision) return true
        retryOpen = retiredRetry(live, error)
        outbox.retire(live)
        turn = null
        commandHints?.cancel()
        updateChat(owner) {
            it.copy(connection = AgentConnection.Disconnected, timeline = it.timeline.readOnly(), answering = emptySet())
        }
        notice(if (retryOpen != null) AgentNotice.Failed(strings.chatDisconnected) else AgentNotice.SessionChanged)
        return true
    }

    // A failed read never starts a process. Arm the *next explicit tap* only
    // when the Host has positively identified the old attachment as gone.
    private fun retiredRetry(chat: AgentChat, error: Throwable?, entry: AgentEntryTarget? = null): (() -> Unit)? {
        if (chat.liveOnly || (error as? DshRemoteException)?.code != "agent-backends/not-live") return null
        val sessionId = chat.sessionId?.takeIf { it.isNotBlank() } ?: return null
        val instance = chat.instanceId?.takeIf { it.isNotBlank() } ?: return null
        if (chat.backendId.isBlank() || chat.key != chat.backendId + "/" + sessionId || chat.cwd.isBlank()) return null
        return recovery@{
            val shown = mutable.value.chat ?: return@recovery
            if (shown.draftKey != chat.draftKey || shown.key != chat.key || shown.instanceId != instance ||
                shown.cwd != chat.cwd || shown.connection != AgentConnection.Disconnected) return@recovery
            val pending = AgentChat(
                chat.backendId, sessionId = sessionId, key = chat.key, title = chat.title, cwd = chat.cwd,
                draftKey = shown.draftKey, acceptedCount = shown.acceptedCount, initialDraft = shown.initialDraft,
                timeline = shown.timeline.readOnly(), catalogScope = chat.catalogScope, legacyDraftScope = shown.legacyDraftScope,
            )
            openChat(pending, entry = entry, retiredInstance = instance) {
                operations.resumeRetired(chat.backendId, sessionId, chat.cwd, instance, lang, chat.catalogScope)
            }
        }
    }

    /** Bind before publishing Opening. A rejected open must not briefly borrow a different editor. */
    private fun AgentChat.bindDraft(expected: AgentLiveSession? = null): AgentChat {
        if (catalogScope != null || legacyDraftScope != null) return this
        val store = sessionSnapshots?.get(backendId)?.takeIf { expected == null || it.accepts(expected) }
        if (sessionSnapshots == null && composerDrafts === localDrafts) return this
        return copy(legacyDraftScope = store?.lifetime ?: draftKey)
    }

    private fun openChat(
        pendingChat: AgentChat, expected: AgentLiveSession? = null, entry: AgentEntryTarget? = null,
        retiredInstance: String? = null, copied: Boolean = false, attachOnly: Boolean = false,
        request: suspend (String?) -> AgentAttachment,
    ) {
        confirmedWhileOpening = null
        val chat = pendingChat.bindDraft(expected)
        // Resume and attach keep the session's own permissions. Only open a new one with the saved choice.
        val defaults = modeDefaults?.takeIf { chat.key == null && chat.sessionId == null && it.supports(chat.backendId) }
        val previous = mutable.value.chat?.key
        val originalHistory = mutable.value.history?.takeIf { history ->
            history.backendId == chat.backendId && (!history.loading || history.sessions.any { it.id == chat.sessionId })
        }?.let { if (it.loading) it.copy(loading = false) else it }
        if (mutable.value.history != null) historyRead++
        commandHints?.cancel()
        val owner = ++generation
        retryOpen = null
        configRequest = null
        reattach?.cancel()
        timeline.reset()
        turn = null
        buffered = mutableListOf()
        conversationCatalog = sessionSnapshots?.get(chat.backendId)?.takeIf { expected == null || it.accepts(expected) }
        mutable.update { it.copy(chat = chat.copy(id = owner), history = null, notice = null) }
        if (previous != null && previous != chat.key) detach(previous)
        val grant = commandGrant
        val visit = previewVisit
        fun invalidRecovery(session: AgentLiveSession): Boolean {
            val normalized = matchesAgyUri(chat.cwd, chat.backendId, chat.sessionId, chat.catalogScope, session)
            if ((!sameDirectory(chat.cwd, session.cwd) && !normalized) || session.status == "disposed") return true
            // Some older create replies contain only the complete key. An
            // explicit backend or id must agree with it whenever supplied.
            val prefix = chat.backendId + "/"
            if (!session.key.startsWith(prefix) || session.key.length <= prefix.length ||
                (session.backendId.isNotEmpty() && session.backendId != chat.backendId) ||
                (session.sessionId.isNotEmpty() && session.key != prefix + session.sessionId)) return true
            if (chat.catalogScope != null && chat.catalogScope != session.catalogScope) return true
            if (!copied && retiredInstance == null) return false
            if (grant != commandGrant || entry?.current?.invoke() == false || (session.cwd != chat.cwd && !normalized) ||
                session.status == "disposed" || session.backendId != chat.backendId || session.sessionId != chat.sessionId) return true
            return retiredInstance != null &&
                (session.instanceId.isNullOrBlank() || session.instanceId == retiredInstance || session.key != chat.key)
        }
        fun retry() { openChat(chat, expected, entry, retiredInstance, copied, attachOnly, request) }
        fun refused() {
            buffered = null
            retryOpen = ::retry
            updateChat(owner) { it.copy(connection = AgentConnection.Disconnected) }
            notice(AgentNotice.SessionChanged)
        }
        scope.launch {
            try {
                val savedDefaults = defaults?.newChatDefaults(chat.backendId)
                val mode = savedDefaults?.mode
                if (!isActive || owner != generation) return@launch
                if ((retiredInstance != null || copied) && grant != commandGrant) {
                    refused()
                    return@launch
                }
                if ((defaults != null && defaults !== modeDefaults) || entry?.current?.invoke() == false) {
                    buffered = null
                    mutable.update { it.copy(chat = null, notice = AgentNotice.SessionChanged) }
                    return@launch
                }
                val attachment = request(mode)
                when {
                    !isActive || owner != generation -> discard(expected?.key ?: attachment.session.key)
                    expected != null && !matches(expected, attachment.session) -> {
                        buffered = null
                        mutable.update { it.copy(chat = null, notice = AgentNotice.SessionChanged) }
                        detach(expected.key)
                    }
                    invalidRecovery(attachment.session) || chat.sessionId != null && (attachment.session.backendId != chat.backendId ||
                        attachment.session.sessionId != chat.sessionId ||
                        attachment.session.key != chat.backendId + "/" + chat.sessionId) -> {
                        // Some adapters silently fall back to a blank session on a resume miss.
                        // Never let the original draft or a subsequent send reach that session.
                        detach(attachment.session.key)
                        refused()
                    }
                    else -> {
                        val created = attachment.session
                        val restore = if (savedDefaults != null && defaults === modeDefaults && owner == generation && grant == commandGrant &&
                            created.backendId == chat.backendId && created.sessionId.isNotBlank() &&
                            created.key == created.backendId + "/" + created.sessionId && created.status != "disposed" &&
                            entry?.current?.invoke() != false) {
                            val route = created.modelRoute(mutable.value.backends.singleOrNull { it.id == created.backendId })
                            savedDefaults.picks(route).takeIf { it.mode != null || it.model != null || it.effort != null }
                        } else null
                        // Publish the editor immediately. A first send must not overtake the
                        // user's saved choices while the backend is confirming them.
                        adopt(owner, attachment, grant, restore)
                        if (restore != null) {
                            try {
                                if (grant == commandGrant && defaults === modeDefaults && owner == generation)
                                    applyNewChatDefaults(restore, created, entry)
                            } finally {
                                finishConfiguration(owner, restore)
                            }
                        }
                        if (entry?.created != null && owner == generation && entry.current() &&
                            created.backendId == entry.backend && created.sessionId.isNotBlank() &&
                            created.key == created.backendId + "/" + created.sessionId && created.status != "disposed") {
                            entry.created.invoke(created.key)
                        }
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (owner != generation) return@launch
                buffered = null
                val reason = (error as? DshRemoteException)?.code
                if (retiredInstance == null && expected == null && !copied &&
                    reason in setOf("agent-backends/catalog-stale", "agent-backends/session-changed", "agent-backends/session-account-in-use")) {
                    val history = originalHistory?.let {
                        if (reason != "agent-backends/catalog-stale" && it.catalog === sessionSnapshots?.get(chat.backendId) &&
                            it.catalog?.active != false) it
                        // Keep the chosen folder and a read-only retry, never the previous account's rows.
                        else it.copy(sessions = emptyList(), catalog = null, loading = false, failed = true)
                    }
                    val note = if (reason == "agent-backends/session-account-in-use") AgentNotice.PreviousAccountRunning
                        else AgentNotice.SessionChanged
                    mutable.update { it.copy(chat = null, history = history, notice = note) }
                    refreshCatalog()
                    return@launch
                }
                val opened = (error as? AgentWatchException)?.opened
                if (opened == null) {
                    retryOpen = if (attachOnly) ::retry else expected?.let { retiredRetry(chat, error, entry) } ?: ::retry
                } else if (invalidRecovery(opened) || expected != null && !matches(expected, opened)) {
                    refused()
                    return@launch
                } else {
                    // The Host has committed the create/resume. Only retry the failed read.
                    if (opened.backendId != chat.backendId || opened.sessionId.isBlank() ||
                        opened.key != opened.backendId + "/" + opened.sessionId || opened.status == "disposed" ||
                        (chat.sessionId != null && opened.sessionId != chat.sessionId)) {
                        mutable.update { it.copy(chat = null, notice = AgentNotice.SessionChanged) }
                        return@launch
                    }
                    val confirmed = chat.copy(key = opened.key, sessionId = opened.sessionId, instanceId = opened.instanceId,
                        cwd = opened.cwd.ifBlank { chat.cwd }, catalogScope = opened.catalogScope ?: chat.catalogScope)
                    updateChat(owner) { confirmed.copy(id = owner) }
                    retryOpen = if (attachOnly) ::retry else retiredRetry(confirmed, error.cause, entry)
                        ?: { openChat(confirmed, opened, entry, copied = copied) { operations.attach(opened.key) } }
                }
                if (opened == null && expected == null && providerMismatch(owner, chat, error, grant)) {
                    if (chat.timeline.items.isEmpty()) previewFailedResume(owner, chat, grant, visit, entry)
                    return@launch
                }
                val tooMany = chat.sessionId == null &&
                    (error as? DshRemoteException)?.code == "agent-backends/too-many-sessions"
                updateChat(owner) { it.copy(connection = AgentConnection.Disconnected, createTooManySessions = tooMany) }
                notice(AgentNotice.Failed(if (reason == "agent-backends/cwd-unavailable") reason else error.message.orEmpty()))
                if (opened == null && expected == null && chat.sessionId != null &&
                    (error as? DshRemoteException)?.code in setOf("agent-backends/resume-failed", "agent-backends/open-failed",
                        "agent-backends/failed", "agent-backends/too-many-sessions")) {
                    previewFailedResume(owner, chat, grant, visit, entry)
                }
            }
        }
    }

    private fun AgentTimelineSnapshot.readOnly() =
        copy(running = false, permissions = emptyList(), questions = emptyList(), queue = emptyList())

    private fun providerMismatch(owner: Int, source: AgentChat, error: Exception, grant: Long): Boolean {
        if (source.backendId != "codex" || source.sessionId.isNullOrBlank() ||
            (error as? DshRemoteException)?.code != "agent-backends/codex-provider-mismatch") return false
        val recovery = CodexCopyState(if (grant == commandGrant) CopyPhase.Missing else CopyPhase.Expired)
        updateChat(owner) {
            it.copy(connection = AgentConnection.Disconnected, timeline = it.timeline.readOnly(), codexCopy = recovery)
        }
        mutable.update { it.copy(notice = null) }
        return true
    }

    private fun ownsSavedHistory(chat: AgentChat): Boolean {
        if (chat.catalogScope != catalogScope(chat.backendId)) return false
        val original = conversationCatalog
        val directory = sessionSnapshots ?: return original == null
        return original != null && original.active && directory[chat.backendId] === original
    }

    /** Retained live conversations can outlast a switch. A saved preview cannot. */
    internal fun checkPreviewAccess() {
        val chat = mutable.value.chat ?: return
        if (!chat.previewExpired && (previewId == chat.id || chat.codexCopy != null) && !ownsSavedHistory(chat)) {
            discardPreview(chat.id)
        }
    }

    private fun discardPreview(owner: Int) {
        if (owner != generation) return
        previewId = null
        retryOpen = null
        // Keep the original editor separate. Never replay a read, fork or submit in the new catalog.
        updateChat(owner) { chat ->
            chat.copy(key = null, title = null, timeline = AgentTimelineSnapshot(), connection = AgentConnection.Disconnected,
                liveOnly = true, previewExpired = true,
                codexCopy = chat.codexCopy?.invalidate()?.takeIf { it.phase == CopyPhase.Unknown })
        }
        notice(AgentNotice.SessionChanged)
    }

    /** A room and a failed resume both read saved events without waking a process.
     * A legacy Host may omit preview support. It must still pass the original visit checks. */
    private suspend fun readPreview(
        owner: Int, original: AgentChat, grant: Long, visit: (() -> Boolean)?, entry: AgentEntryTarget?,
        limit: Int? = null, show: (AgentTimelineSnapshot) -> Unit,
    ) {
        val sessionId = original.sessionId ?: return
        if (generation != owner || mutable.value.chat?.draftKey != original.draftKey) return
        previewId = owner
        fun current(): Boolean {
            val chat = mutable.value.chat ?: return false
            if (generation != owner || previewId != owner || chat.draftKey != original.draftKey) return false
            if (grant == commandGrant && visit === previewVisit && visit?.invoke() != false &&
                entry?.current?.invoke() != false && ownsSavedHistory(original)) return true
            discardPreview(owner)
            return false
        }
        if (!current()) return
        val transcript = try {
            val preview = readWhenReady({ current() }) {
                operations.preview(original.backendId, sessionId, original.cwd.ifBlank { null },
                    limit = limit, catalogScope = original.catalogScope)
            }
            if (!current()) return
            AgentTimeline(strings = strings).apply { apply(preview?.events.orEmpty(), original.backendId) }.snapshot().readOnly()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            if (!current()) return
            if (failure.invalidatesAgentHistory()) {
                sessionSnapshots?.reject(original.backendId, conversationCatalog)
                discardPreview(owner)
                return
            }
            AgentTimelineSnapshot()
        }
        show(transcript)
    }

    private suspend fun previewFailedResume(
        owner: Int, original: AgentChat, grant: Long, visit: (() -> Boolean)?, entry: AgentEntryTarget?,
    ) = readPreview(owner, original, grant, visit, entry, limit = 60) { transcript ->
        updateChat(owner) { if (it.connection == AgentConnection.Disconnected) it.copy(timeline = transcript) else it }
    }

    /** Some older Hosts ignore mode at open; apply saved mode, model and effort once before the first send. */
    private suspend fun applyNewChatDefaults(
        saved: AgentChatDefaults,
        created: AgentLiveSession,
        entry: AgentEntryTarget?,
    ) {
        val owner = generation
        val defaults = modeDefaults
        val initial = mutable.value.chat ?: return
        val grant = commandGrant
        fun stillOwns(): Boolean {
            val shown = mutable.value.chat ?: return false
            return configRequest === saved && grant == commandGrant && owner == generation &&
                defaults === modeDefaults && entry?.current?.invoke() != false &&
                shown.key == created.key && shown.instanceId == created.instanceId &&
                shown.activity.attachment === initial.activity.attachment && shown.connection == AgentConnection.Connected &&
                shown.activity.inputTurn === initial.activity.inputTurn && !shown.timeline.running &&
                shown.quotaScope == created.quotaScope && shown.timeline.usage.accountRevision == initial.timeline.usage.accountRevision
        }
        suspend fun readCurrent(): AgentSessionCapabilities? {
            val fresh = readWhenReady(::stillOwns) { operations.capabilities(created.key) }
            if (!stillOwns()) return null
            applyConfiguration(owner, grant, initial.capabilities) { fresh }
            return mutable.value.chat?.capabilities?.takeIf { stillOwns() }
        }
        fun failed(error: Exception, setting: AgentSetting) {
            if (stillOwns() && !expiredAttachment(owner, initial, grant, error)) {
                notice(AgentNotice.ConfigUnconfirmed(created.backendId, setting))
            }
        }
        val mode = saved.mode
        if (mode != null && stillOwns()) {
            val shown = mutable.value.chat!!
            if (shown.capabilities.mode != mode) {
                if (!isBypassMode(mode) && shown.capabilities.modes.none { it.id == mode }) {
                    notice(AgentNotice.ConfigUnconfirmed(shown.backendId, AgentSetting.MODE))
                } else {
                    try {
                        val (change, problem) = changeMode(created.key, created.backendId, mode)
                        if (stillOwns()) {
                            applyConfiguration(owner, grant, initial.capabilities, change)
                            if (problem != null) notice(problem)
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        failed(error, AgentSetting.MODE)
                    }
                }
            }
        }
        val agy = created.backendId == "acp:agy"
        fun knownPair(id: String, caps: AgentSessionCapabilities): Boolean {
            if (!agy) return false
            return isAgyOrchestrator(id, "") ||
                caps.models.any { it.id == id && isAgyOrchestrator(id, it.label) } ||
                saved.models.any { it.id == id && isAgyOrchestrator(id, it.label) }
        }
        // ACP may publish a generic label for an ID named only in the AGY catalog.
        suspend fun catalogPair(id: String, setting: AgentSetting): Boolean? {
            if (!stillOwns()) return null
            val catalog = try {
                readWhenReady({ stillOwns() }) { operations.agyModels() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                failed(error, setting)
                return null
            }
            if (!stillOwns()) return null
            return catalog.models.any { it.id == id && isAgyOrchestrator(id, it.label) }
        }
        val model = saved.model
        var paired = false
        if (model != null && stillOwns()) {
            val verify = created.backendId == "codex" || created.backendId.startsWith("acp:")
            var caps = mutable.value.chat!!.capabilities
            // AGY exposes paired Orchestrator IDs outside the session model list.
            // The host must still accept the switch and confirm the exact ID.
            paired = knownPair(model, caps)
            // Some ACP hosts publish their catalog just after the first attachment.
            // Re-read once, only when the explicitly saved pick is missing.
            if (verify && !paired && caps.model != model && caps.models.none { it.id == model }) {
                caps = try {
                    readCurrent() ?: return
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    failed(error, AgentSetting.MODEL)
                    return
                }
                paired = knownPair(model, caps)
                if (agy && !paired && caps.model != model && caps.models.none { it.id == model } &&
                    pushedConfig(caps.copy(model = model, modelProvider = null)).model == model
                ) {
                    paired = catalogPair(model, AgentSetting.MODEL) ?: return
                    caps = mutable.value.chat!!.capabilities
                }
            }
            if (caps.model != model) {
                // A saved ACP model is a preference. The new session's account
                // may have a different catalog, or decline a previously valid pair.
                // A concurrent model.changed wins even if the delayed catalog
                // would now authorize the original choice.
                if ((!paired && caps.models.none { it.id == model }) || pushedConfig(caps.copy(model = model, modelProvider = null)).model != model) {
                    notice(AgentNotice.ConfigUnconfirmed(created.backendId, AgentSetting.MODEL))
                    return
                }
                try {
                    if (!operations.setModel(created.key, model)) {
                        if (stillOwns()) notice(AgentNotice.ModelRefused)
                        return
                    }
                    if (!stillOwns()) return
                    if (verify) {
                        val fresh = readCurrent() ?: return
                        if (fresh.model != model) {
                            notice(AgentNotice.ConfigUnconfirmed(created.backendId, AgentSetting.MODEL))
                            return
                        }
                    } else {
                        applyConfiguration(owner, grant, caps) { it.copy(model = model, modelProvider = null) }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    failed(error, AgentSetting.MODEL)
                    return
                }
            }
        }
        // Older preferences could contain a standalone effort for Orchestrator.
        // AGY assigns efforts per role and rejects /effort on this model.
        if (paired) return
        val effort = saved.effort
        if (effort != null && stillOwns()) {
            var shown = mutable.value.chat!!
            val active = shown.capabilities.model
            if (model != null && active != model) return
            if (agy && active != null && shown.capabilities.effort != effort) {
                // A live effort selection wins even if it arrives during the catalog read.
                fun superseded(caps: AgentSessionCapabilities) =
                    caps.model != active || knownPair(active, caps) || pushedConfig(caps.copy(effort = effort)).effort != effort
                if (superseded(shown.capabilities)) return
                if (catalogPair(active, AgentSetting.EFFORT) != false) return
                shown = mutable.value.chat!!
                if (superseded(shown.capabilities)) return
            }
            if (shown.capabilities.effort != effort) {
                if (shown.capabilities.efforts.none { it.id == effort }) {
                    notice(AgentNotice.ConfigUnconfirmed(created.backendId, AgentSetting.EFFORT))
                    return
                }
                try {
                    operations.setEffort(created.key, effort)
                    if (stillOwns()) {
                        if (created.backendId.startsWith("acp:")) {
                            val fresh = readCurrent() ?: return
                            if (fresh.effort != effort || (model != null && fresh.model != model)) {
                                notice(AgentNotice.ConfigUnconfirmed(created.backendId, AgentSetting.EFFORT))
                            }
                        } else {
                            applyConfiguration(owner, grant, shown.capabilities) { it.copy(effort = effort) }
                        }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    failed(error, AgentSetting.EFFORT)
                }
            }
        }
    }

    // Legacy Hosts may omit the working directory. A different explicit directory is never a match.
    private fun sameDirectory(expected: String, actual: String) = expected.isBlank() || actual.isBlank() ||
        expected.trimEnd('/', '\\') == actual.trimEnd('/', '\\')

    /** Only the host can resolve an old agy catalog URI. Never reinterpret a prompt or a local path.
     * Require the same catalog and session, and compare each path component exactly once. */
    private fun matchesAgyUri(
        raw: String, backend: String, id: String?, owner: String?, session: AgentLiveSession,
    ): Boolean {
        if (backend != "acp:agy" || owner.isNullOrBlank() || owner != session.catalogScope ||
            id.isNullOrBlank() || session.backendId != backend || session.sessionId != id ||
            session.key != "$backend/$id") return false
        return resolvedAgyDirectory(raw, session.cwd)
    }

    private fun resolvedAgyDirectory(raw: String, actual: String): Boolean {
        if (!raw.startsWith('/') || actual.isBlank()) return false
        val drive = Regex("^/([a-zA-Z])(?:%3[aA]|:)/").find(raw)
        if (drive == null && ('%' !in raw || !actual.startsWith('/'))) return false
        val parts = raw.substring(drive?.value?.length ?: 1).split('/')
        val decoded = parts.map { part ->
            val value = try {
                java.net.URLDecoder.decode(part.replace("+", "%2B"), "UTF-8")
            } catch (_: IllegalArgumentException) {
                return false
            }
            if (value == "." || value == ".." || value.any { it == '/' || it == '\\' || it == '\u0000' || it == '\uFFFD' } ||
                drive != null && ':' in value) return false
            value
        }
        val path = if (drive == null) "/" + decoded.joinToString("/") else
            drive.groupValues[1].uppercase() + ":\\" + decoded.joinToString("\\")
        return sameDirectory(path, actual)
    }

    private fun matches(expected: AgentLiveSession, attached: AgentLiveSession): Boolean =
        expected.key == attached.key && expected.backendId == attached.backendId &&
            expected.sessionId == attached.sessionId && attached.status != "disposed" &&
            (expected.catalogScope == null || expected.catalogScope == attached.catalogScope) &&
            sameDirectory(expected.cwd, attached.cwd) && (expected.instanceId == null || expected.instanceId == attached.instanceId)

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

    private fun adopt(owner: Int, attachment: AgentAttachment, grant: Long, restore: AgentChatDefaults? = null) {
        val session = attachment.session
        previewId = null
        conversationCatalog = conversationCatalog?.takeIf { it.accepts(session) }
        val retired = grant != commandGrant
        // The attachment states the configuration; an older request no longer applies.
        configRequest = restore
        pushedConfig = unchanged
        val early = buffered.orEmpty()
        buffered = null
        timeline.reset()
        timeline.apply(attachment.events, session.backendId)
        timeline.cost(session.cost)
        val snapshot = timeline.snapshot()
        turn = session.turn
        updateChat(owner) {
            it.copy(
                sessionId = session.sessionId.ifEmpty { it.sessionId },
                key = session.key,
                instanceId = session.instanceId,
                quotaScope = session.quotaScope,
                catalogScope = session.catalogScope ?: it.catalogScope,
                cwd = session.cwd.ifBlank { it.cwd },
                channelName = session.activeChannel?.text("name"),
                title = snapshot.title ?: session.title ?: it.title,
                connection = AgentConnection.Connected,
                capabilities = if (retired) attachment.capabilities.copy(
                    commands = emptyList(), commandsDeclared = false, commandsPending = false,
                ) else attachment.capabilities,
                modeDefault = null,
                answering = emptySet(),
                stopping = false,
                configuring = restore != null,
                timeline = snapshot,
            )
        }
        confirmedWhileOpening?.takeIf { it.first == owner }?.let { (_, row) ->
            confirmedWhileOpening = null
            confirmSaved(session.backendId, listOf(row))
        }
        observeDelivery(owner, attachment.events)
        syncCommands(owner)
        modeDefaults?.takeIf { !retired && it.supports(session.backendId) }?.let { store ->
            val caps = attachment.capabilities
            if (caps.models.isNotEmpty() || caps.modes.isNotEmpty() || caps.efforts.isNotEmpty()) {
                val id = session.backendId
                val route = session.modelRoute(mutable.value.backends.singleOrNull { it.id == id })
                val ticket = mutable.value.chat?.activity?.attachment
                scope.launch {
                    store.learn(id, caps, route) {
                        val shown = mutable.value.chat
                        modeDefaults === store && grant == commandGrant && owner == generation && shown != null &&
                            shown.activity.attachment === ticket && shown.quotaScope == session.quotaScope &&
                            shown.timeline.usage.accountRevision == snapshot.usage.accountRevision
                    }
                }
            }
        }
        // Codex can miss both built-ins and skills if the first skills/list fails.
        // A single read can recover them even when no skills/changed event follows.
        val pendingCodex = session.backendId == "codex" && attachment.capabilities.commandsPending
        val missing = !attachment.capabilities.commandsDeclared && (pendingCodex || attachment.events.commandInventoryChanged())
        if (retired || missing) {
            mutable.value.chat?.let { refreshCommands(owner, it) }
        }
        early.forEach(::receive)
    }

    private suspend fun resumeEnded(owner: Int, original: AgentChat, restart: AgentBackendsSnapshot? = null): String? {
        val sessionId = original.sessionId ?: return null
        // Restart is the one deliberate transfer to a new default. Sending or retrying
        // an ended chat must keep its original history even if the default has changed.
        val expected = if (restart == null) original.catalogScope else
            restart.backends.singleOrNull { it.id == original.backendId }?.catalogScope
        // Explicitly restarting on a new channel is a new editor, even for the same host session id.
        val chat = if (restart == null || (expected != null && expected == original.catalogScope)) original else
            original.copy(catalogScope = expected,
                title = null, timeline = AgentTimelineSnapshot(),
                legacyDraftScope = if (expected == null) sessionSnapshots?.get(original.backendId)?.lifetime
                    ?: UUID.randomUUID().toString() else null,
                draftKey = UUID.randomUUID().toString(),
                draftOrigin = agentDraftKey(original.backendId, original.key, original.sessionId),
                initialDraft = "", acceptedCount = 0, acceptedDraft = null, lastSubmissionId = null, liveOnly = false)
                .bindDraft()
        fun changed(): String? {
            buffered = null
            updateChat(owner) { it.copy(connection = AgentConnection.Disconnected, timeline = it.timeline.readOnly()) }
            notice(AgentNotice.SessionChanged)
            return null
        }
        if (restart == null && chat.liveOnly || expected == null && original.catalogScope != null) return changed()
        if (restart != null) {
            conversationCatalog = sessionSnapshots?.get(chat.backendId)
            if (sessionSnapshots == null) mutable.update { it.copy(backends = restart.backends, live = restart.live) }
        }
        if (previewId == owner && !ownsSavedHistory(chat)) {
            discardPreview(owner)
            return null
        }
        buffered = mutableListOf()
        updateChat(owner) {
            (if (chat === original) it else chat.copy(configuring = it.configuring)).copy(connection = AgentConnection.Opening)
        }
        val grant = commandGrant
        val visit = previewVisit
        try {
            val attachment = operations.resume(chat.backendId, sessionId, cwd = chat.cwd.ifBlank { null }, lang = lang,
                catalogScope = expected)
            if (owner != generation) {
                discard(attachment.session.key)
                return null
            }
            if (attachment.session.backendId != chat.backendId || attachment.session.sessionId != sessionId ||
                (!sameDirectory(chat.cwd, attachment.session.cwd) &&
                    !matchesAgyUri(chat.cwd, chat.backendId, chat.sessionId, expected, attachment.session)) ||
                attachment.session.status == "disposed" ||
                attachment.session.key != chat.key || (expected != null && attachment.session.catalogScope != expected)) {
                detach(attachment.session.key)
                return changed()
            }
            adopt(owner, attachment, grant)
            return attachment.session.key
        } catch (error: Exception) {
            if (owner == generation) {
                buffered = null
                if ((error as? DshRemoteException)?.code in setOf("agent-backends/catalog-stale", "agent-backends/session-changed")) {
                    refreshCatalog()
                    return changed()
                }
                if (providerMismatch(owner, chat, error, grant)) {
                    // The pending send or channel restart ends here. A retry only reopens the original.
                    val pending = AgentChat(chat.backendId, sessionId = sessionId, title = chat.title, cwd = chat.cwd,
                        draftKey = chat.draftKey, acceptedCount = chat.acceptedCount, initialDraft = chat.initialDraft,
                        timeline = chat.timeline.readOnly(), catalogScope = expected, legacyDraftScope = chat.legacyDraftScope)
                    retryOpen = {
                        openChat(pending) {
                            operations.resume(chat.backendId, sessionId, chat.cwd.ifBlank { null }, lang, catalogScope = expected)
                        }
                    }
                    // Don't keep the previous send or restart busy while the transcript loads.
                    if (chat.timeline.items.isEmpty()) scope.launch {
                        if (owner == generation) previewFailedResume(owner, chat, grant, visit, entry = null)
                    }
                    return null
                }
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
        // Some older snapshots only contain backendId and the canonical live key.
        // Use its suffix for comparison only, never as a new saved-session address.
        val id = chat.sessionId ?: key.substringAfter('/', "")
        for (wait in reattachDelays) {
            delay(wait)
            if (owner != generation) return
            buffered = mutableListOf()
            try {
                val grant = commandGrant
                val attachment = operations.attach(key)
                if (owner != generation || !scope.isActive) return
                val mismatch = id.isBlank() || key != chat.backendId + "/" + id ||
                    attachment.session.key != key || attachment.session.backendId != chat.backendId ||
                    (attachment.session.sessionId.isNotEmpty() && attachment.session.sessionId != id) ||
                    !sameDirectory(chat.cwd, attachment.session.cwd) ||
                    (chat.catalogScope != null && chat.catalogScope != attachment.session.catalogScope)
                val disposed = attachment.session.status == "disposed"
                val replaced = chat.instanceId != null && chat.instanceId != attachment.session.instanceId
                if (mismatch || disposed || replaced) {
                    if (!mismatch && (disposed || !attachment.session.instanceId.isNullOrBlank())) {
                        outbox.retire(chat)
                        updateChat(owner) { it.copy(timeline = it.timeline.readOnly()) }
                    }
                    detach(key)
                    notice(AgentNotice.SessionChanged)
                    break
                }
                adopt(owner, attachment, grant)
                return
            } catch (error: CancellationException) {
                throw error
            } catch (error: DshRemoteException) {
                // The Host answered: asking again will not change it.
                if (owner != generation || !scope.isActive) return
                retryOpen = retiredRetry(chat, error)
                if (error.code == "agent-backends/not-live") {
                    outbox.retire(chat)
                    if (chat.liveOnly) notice(AgentNotice.SessionChanged)
                    updateChat(owner) { it.copy(timeline = it.timeline.readOnly()) }
                }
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
                if (push.key != chat.key || chat.connection != AgentConnection.Connected) return
                val instance = push.turn?.text("instanceId")
                if (chat.instanceId != null && instance != null && instance != chat.instanceId) return
                val target = turnTarget(push.turn)
                val account = push.events.lastOrNull {
                    it.text("parentCallId") == null && it.text("type") == "account.changed"
                }
                val quotaScope = if (account == null) chat.quotaScope else
                    account.text("quotaScope")?.takeIf { it.isNotBlank() && it.length <= 128 }
                if (account != null && (!push.reset || quotaScope != chat.quotaScope)) {
                    activity.invalidateQuota()
                    sessionSnapshots?.let { catalog ->
                        catalog.reject(chat.backendId, conversationCatalog)
                        refreshCatalog()
                    }
                }
                if (push.reset) timeline.reset()
                else if (turn != null && target != null && target != turn) timeline.retireStall()
                val priorTurn = timeline.turnRevision
                timeline.apply(push.events, chat.backendId)
                timeline.cost(AgentSessionCost.fromJson(push.cost))
                val reset = push.reset || push.events.any { it.text("parentCallId") == null && it.text("type") == "session.reset" }
                val boundary = timeline.turnRevision != priorTurn
                val changedTurn = boundary || (target != null && target != turn)
                if (target != null) {
                    turn = target
                } else if (reset || boundary) {
                    // A stale target would make the Host ignore the stop without saying so.
                    turn = null
                }
                // A full log replays old switches; only live ones describe the present.
                if (!push.reset) push.events.forEach { configEvent(owner, it) }
                else changeCapabilities(owner) { it.copy(modelProvider = null) }
                val snapshot = timeline.snapshot()
                val becameIdle = chat.timeline.running && !snapshot.running && push.events.none { event ->
                    event.text("parentCallId") == null && event.text("type") == "turn.start"
                }
                val open = if (chat.answering.isEmpty()) emptySet() else buildSet {
                    for (p in snapshot.permissions) if (chat.timeline.permissions.any { it === p }) add(p.requestId)
                    for (q in snapshot.questions) if (chat.timeline.questions.any { it === q }) add(q.requestId)
                }
                updateChat(owner) {
                    it.copy(
                        timeline = snapshot,
                        quotaScope = quotaScope,
                        stopping = it.stopping && !reset && !changedTurn && snapshot.running == it.timeline.running,
                        title = snapshot.title ?: it.title,
                        answering = if (reset) emptySet() else it.answering intersect open,
                        activity = when {
                            reset -> AgentActivityState()
                            changedTurn || snapshot.running != it.timeline.running -> it.activity.copy(
                                inputTurn = AgentWorkId(),
                                endedInputTurn = if (becameIdle) it.activity.inputTurn else null,
                            )
                            else -> it.activity
                        },
                    )
                }
                if (reset || changedTurn || !snapshot.running) clearStopNotice()
                observeDelivery(owner, push.events)
                // A reset replaces the attachment ticket above. Bind the new read to
                // that ticket, never replay unfiltered command names from the log.
                if (reset) syncCommands(owner, publish = false)
                if (reset || push.events.commandInventoryChanged()) mutable.value.chat?.let { refreshCommands(owner, it) }
            }
            is AgentPush.Closed -> {
                // A late close from the retired watch cannot turn a failed
                // recovery into an Ended chat that would resume on send.
                if (push.key != chat.key || chat.connection == AgentConnection.Disconnected) return
                endCurrent(owner)
            }
            else -> Unit
        }
    }

    private fun List<JsonObject>.commandInventoryChanged() =
        any { it.text("parentCallId") == null && it.text("type") == "commands.changed" }

    private fun syncCommands(owner: Int, publish: Boolean = true) {
        commandHints?.cancel()
        val defaults = modeDefaults ?: return
        val chat = mutable.value.chat ?: return
        if (owner != generation || chat.connection != AgentConnection.Connected ||
            chat.sessionId.isNullOrBlank() || chat.key != chat.backendId + "/" + chat.sessionId) return
        val slot = defaults.commands(chat.backendId) ?: return
        if (chat.capabilities.commandsDeclared) {
            if (publish) slot.value = chat.capabilities.commands.take(200).map {
                // Preserve only what a picker needs to insert a command. Host descriptions
                // and argument examples can include paths from the previous workspace.
                it.copy(description = null, argumentHint = if (it.argumentHint.isNullOrBlank()) null else "…")
            }
            return
        }
        commandHints = scope.launch {
            slot.collect { commands ->
                if (owner != generation || defaults !== modeDefaults) return@collect
                updateChat(owner) { live ->
                    if (live.activity.attachment !== chat.activity.attachment ||
                        live.connection != AgentConnection.Connected || live.capabilities.commandsDeclared) live
                    else live.copy(capabilities = live.capabilities.copy(commands = commands, commandsDeclared = false))
                }
            }
        }
    }

    /** A backend can publish the command inventory after attaching, or change it mid-chat. */
    private fun refreshCommands(owner: Int, chat: AgentChat) {
        if (retiredCommandChat == owner) return
        val key = chat.key ?: return
        val read = ++commandRead
        fun current() = owner == generation && read == commandRead && mutable.value.chat?.let {
            it.activity.attachment === chat.activity.attachment && it.connection == AgentConnection.Connected && it.key == key
        } == true
        scope.launch {
            if (!current()) return@launch
            val rows = try {
                readWhenReady(::current) { operations.commands(key) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                return@launch // Keep the last inventory from this attachment.
            }
            if (current()) {
                changeCapabilities(owner) { it.copy(commands = rows, commandsDeclared = true, commandsPending = false) }
                syncCommands(owner)
            }
        }
    }

    /** Another client, or the agent itself, changed a setting. */
    private fun configEvent(owner: Int, event: JsonObject) {
        if (event.text("parentCallId") != null) return
        val change: (AgentSessionCapabilities) -> AgentSessionCapabilities = when (event.text("type")) {
            "model.changed" -> {
                val model = event.text("model")?.takeUnless { it.isBlank() || it == "<synthetic>" } ?: return
                val provider = event.text("provider")?.takeIf { it.isNotBlank() }
                ({ it.copy(model = model, modelProvider = provider) })
            }
            "account.changed", "session.reset" -> ({ it.copy(modelProvider = null) })
            "effort.changed" -> {
                val effort = event.text("effort")
                ({ it.copy(effort = effort) })
            }
            "mode.changed" -> {
                val mode = event.text("modeId") ?: event.text("mode") ?: return
                val synthetic = event.flag("syntheticBypass") ?: event.flag("synthetic")
                ({ old ->
                    old.copy(mode = mode, syntheticBypass = synthetic ?: (old.syntheticBypass && isBypassMode(mode)))
                })
            }
            else -> return
        }
        changeCapabilities(owner, change)
    }

    private fun changeCapabilities(owner: Int, change: (AgentSessionCapabilities) -> AgentSessionCapabilities) {
        if (configRequest != null) {
            val before = pushedConfig
            pushedConfig = { change(before(it)) }
        }
        updateChat(owner) { it.copy(capabilities = change(it.capabilities)) }
    }

    private fun turnTarget(turn: JsonObject?): AgentTurnTarget? {
        val instance = turn?.text("instanceId") ?: return null
        val token = turn.long("turnToken") ?: (turn["activeTurn"] as? JsonObject)?.long("turnToken") ?: return null
        return AgentTurnTarget(instance, token)
    }

    private fun endCurrent(owner: Int) {
        mutable.value.chat?.let(outbox::retire)
        clearStopNotice()
        commandHints?.cancel()
        turn = null
        configRequest = null
        reattach?.cancel()
        val provisional = mutable.value.chat?.let { it.liveOnly && !it.configuring } == true
        updateChat(owner) {
            it.copy(
                configuring = false,
                stopping = false,
                connection = if (provisional) AgentConnection.Disconnected else AgentConnection.Ended,
                answering = emptySet(),
                timeline = it.timeline.readOnly(),
            )
        }
        if (provisional) notice(AgentNotice.SessionChanged)
    }

    private fun clearStopNotice() {
        if (mutable.value.notice == AgentNotice.StopUnconfirmed) dismissNotice()
    }

    private fun notice(notice: AgentNotice) = mutable.update { it.copy(notice = notice) }

    private fun updateChat(owner: Int, change: (AgentChat) -> AgentChat) {
        if (owner != generation) return
        mutable.update { state -> state.chat?.let { state.copy(chat = change(it).reconcileActivity(it)) } ?: state }
    }
}

package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.runtime.*
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.kouzakiumi.dsh_pocket.chat.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.*
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

/** Only the standalone application owns writes. The Flutter application's debug preview does not. */
interface StandaloneChatHost

internal class ChatHostModel : ViewModel() {
    private class Host(val url: String, val cookie: String) {
        val carrier = HttpWsCarrier(url, cookie)
        val directory = SessionDirectory.from(carrier)
        val key = UUID.randomUUID().toString()
        val drafts = SessionDrafts()
        val attemptedApprovals = mutableSetOf<String>()
    }

    private var host by mutableStateOf<Host?>(null)
    private var login: Job? = null
    private var directoryTask: Job? = null
    private var workspaceTask: Job? = null
    private var visible = false
    val carrier: DshCarrier? get() = host?.carrier
    private var requestedSession: String? = null

    fun requestSession(id: String) {
        requestedSession = id
    }

    val connected get() = host != null
    var connecting by mutableStateOf(false)
        private set
    var loginFailed by mutableStateOf(false)
        private set
    var status by mutableStateOf(ChatHomeStatus.Loading)
        private set
    var sessions by mutableStateOf(emptyList<SessionSummary>())
        private set
    var workspace by mutableStateOf<WorkspaceSnapshot?>(null)
        private set
    var workspaceFailed by mutableStateOf(false)
        private set
    var selection by mutableStateOf<Conversation?>(null)
        private set
    var error by mutableStateOf<String?>(null)

    fun connect(port: Int, token: String) {
        if (!visible || connecting || connected) return
        connecting = true
        loginFailed = false
        login = viewModelScope.launch {
            try {
                val cookie = withContext(Dispatchers.IO) { loginLocalEngine(port, token) }
                ensureActive()
                host = Host("http://127.0.0.1:$port/", cookie)
                refresh()
                followWorkspace()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                loginFailed = true
            } finally {
                connecting = false
            }
        }
    }

    fun foreground(started: Boolean) {
        if (started) schedules(false)
        if (visible == started) return
        visible = started
        selection?.foreground(started)
        if (started) {
            refresh()
            followWorkspace()
        } else {
            login?.cancel()
            directoryTask?.cancel()
            workspaceTask?.cancel()
        }
    }

    fun disconnect() {
        schedules(false)
        login?.cancel()
        directoryTask?.cancel()
        workspaceTask?.cancel()
        selection?.close()
        selection = null
        val previous = host
        host = null
        requestedSession = null
        workspace = null
        workspaceFailed = false
        sessions = emptyList()
        error = null
        loginFailed = false
        // onCleared also calls here after the ViewModel scope has been cancelled.
        if (previous != null) viewModelScope.launch(NonCancellable + Dispatchers.IO) {
            runCatching { previous.carrier.close() }
        }
    }

    override fun onCleared() = disconnect()

    fun followWorkspace() {
        val source = host ?: return
        workspaceTask?.cancel()
        workspaceFailed = false
        workspaceTask = viewModelScope.launch {
            try {
                workspaceFeed(source.carrier).collect {
                    ensureActive()
                    if (source === host && visible) {
                        workspace = it
                        val current = selection
                        if (current != null && current.id in it.archivedIds) {
                            current.close()
                            selection = null
                        }
                    }
                }
                workspaceFailed = true
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (source === host && visible) workspaceFailed = true
            }
        }
    }

    fun refresh() = directory { null }

    fun create(workspaceId: String?, stillSelected: () -> Boolean = { true }, onMissing: (String) -> Unit) = directory {
        val original = selection
        createInWorkspace(workspaceId, onMissing, stillSelected) { id, cwd ->
            check(visible && host?.directory === this && original === selection)
            createSession(workspaceId = id, cwd = cwd)
        }.sessionId
    }

    fun rename(id: String, title: String) = directory {
        renameSession(id, title)
        null
    }

    fun archive(id: String, restore: Boolean) = directory {
        if (restore) unarchiveSession(id) else archiveSession(id, stopActivity = false)
        if (currentCoroutineContext().isActive && !restore && selection?.id == id) {
            selection?.let { chat ->
                host?.drafts?.save(chat.id, chat.draft, chat.retry)
                chat.close()
            }
            selection = null
        }
        null
    }

    private fun directory(operation: suspend SessionDirectory.() -> String?) {
        val source = host ?: return
        if (!visible || directoryTask?.isActive == true) return
        status = ChatHomeStatus.Loading
        val original = selection
        directoryTask = viewModelScope.launch {
            try {
                val created = source.directory.operation()
                ensureActive()
                val rows = source.directory.listSessions().filterNot { it.isSubagent }
                ensureActive()
                if (source !== host || !visible) return@launch
                sessions = rows
                status = ChatHomeStatus.Ready
                val target = created ?: requestedSession
                requestedSession = null
                if (target != null && original === selection && rows.any { it.sessionId == target }) {
                    // A library restore may precede the next workspace baseline.
                    if (target != selection?.id) select(target)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (source === host) status = ChatHomeStatus.Failed
            }
        }
    }

    fun open(id: String) {
        if (sessions.none { it.sessionId == id } || id in workspace?.archivedIds.orEmpty()) return
        if (selection?.id != id) select(id)
    }

    fun retry(previous: Conversation) {
        if (previous === selection) select(previous.id)
    }

    private fun select(id: String, draft: String? = null) {
        val source = host ?: return
        if (!visible || id.isBlank()) return
        selection?.let { chat ->
            source.drafts.save(chat.id, chat.draft, chat.retry)
            chat.close()
        }
        selection = null
        error = null
        val saved = source.drafts.take(id)
        val next = Conversation(id, source.url, source.cookie, source.key,
            draft ?: saved?.text.orEmpty(), if (draft == null) saved?.retry else null)
        selection = next
    }

    private var scheduledOwner: NativeChatSession? = null
    @Volatile private var scheduleVisible = false

    fun schedules(started: Boolean) {
        scheduleVisible = started
        if (!started) {
            scheduledOwner?.close()
            scheduledOwner = null
        }
    }

    /** A legacy schedule request is a prompt. Verify the main-session snapshot before dispatch. */
    suspend fun queueSchedule(id: String, text: String, zone: String?) {
        val source = checkNotNull(host)
        check(scheduleVisible && !visible && scheduledOwner == null)
        check(sessions.any { it.sessionId == id && !it.isSubagent } && id !in workspace?.archivedIds.orEmpty())
        val reader = NativeChatSession(id, source.url, source.cookie) { it == id && scheduleVisible }
        scheduledOwner = reader
        try {
            val frame = withTimeoutOrNull(15_000) {
                reader.state.first { it.phase != NativeChatFrame.Phase.LOADING && it.phase != NativeChatFrame.Phase.RECONNECTING }
            }
            check(scheduleVisible && source === host && reader === scheduledOwner)
            checkNotNull(frame?.actions).commands.prompt(text, timeZone = zone)
        } finally {
            reader.close()
            if (reader === scheduledOwner) scheduledOwner = null
        }
    }

    fun command(chat: Conversation, actions: SessionActions, draft: ChatDraftSubmission, failure: String) {
        if (chat.busy || !current(chat, actions)) return
        chat.busy = true
        chat.runOperation(actions, failure, { chat.busy = false }) {
            val line = draft.text.trim()
            val token = line.drop(1).takeWhile { !it.isWhitespace() }
            val catalog = actions.commands.commandNames()
            checkCurrent(chat, actions)
            if (token !in catalog) {
                // Paths and skills are ordinary prompts. Preserve the original send guard.
                val attempt = chat.retry.forSubmission(line, emptyList())
                chat.retry = attempt
                actions.commands.prompt(line, requestId = attempt.requestId, timeZone = java.util.TimeZone.getDefault().id)
                checkCurrent(chat, actions)
                chat.retry = null
                chat.accept(draft.text)
                return@runOperation
            }
            val output = actions.commands.executeCommand(line)
            checkCurrent(chat, actions)
            chat.commandResult = output?.takeIf { it.isNotBlank() }
            chat.retry = null
            chat.accept(draft.text)
        }
    }

    fun send(chat: Conversation, actions: SessionActions, submission: ChatDraftSubmission,
             images: List<PromptImage>, failure: String, accepted: () -> Unit) {
        if (!current(chat, actions) || chat.busy || images.size != submission.attachments.size) return
        val text = withQuote(submission.quote, submission.text)
        val ids = submission.attachments.map { it.id }
        val attempt = chat.retry.forSubmission(text, ids)
        chat.retry = attempt
        chat.busy = true
        chat.runOperation(actions, failure, { chat.busy = false }) {
            withContext(Dispatchers.Default) {
                actions.commands.prompt(text, images = images, requestId = attempt.requestId,
                    timeZone = java.util.TimeZone.getDefault().id)
            }
            checkCurrent(chat, actions)
            chat.retry = null
            chat.accept(submission.text)
            accepted()
        }
    }

    fun stop(chat: Conversation, frame: NativeChatFrame, failure: String) {
        val actions = frame.actions ?: return
        if (!current(chat, actions) || chat.stopping || !frame.running || chat.session.state.value !== frame) return
        chat.stopping = true
        chat.runOperation(actions, failure, { chat.stopping = false }) { actions.commands.cancel() }
    }

    fun reply(chat: Conversation, actions: SessionActions, request: PendingHostRequest,
              outcome: HostOutcome, failure: String) {
        if (!current(chat, actions) || request !in actions.pending.value || !chat.replying.add(request)) return
        chat.runOperation(actions, failure, { chat.replying.remove(request) }) {
            actions.respond(request, outcome)
        }
    }

    fun approveGranted(chat: Conversation, actions: SessionActions, pending: List<PendingHostRequest>, failure: String) {
        val source = host ?: return
        if (!current(chat, actions)) return
        for (ticket in pending) {
            val request = (ticket.event as? ApprovalRequestedEvent)?.request ?: continue
            val outcome = autoAllowOutcome(chat.grant, source.key, request, source.attemptedApprovals) ?: continue
            source.attemptedApprovals.add(request.eventId)
            reply(chat, actions, ticket, outcome, failure)
        }
    }

    fun history(chat: Conversation, frame: NativeChatFrame, failure: String) {
        val actions = frame.actions ?: return
        val before = frame.oldestSeq ?: return
        if (!current(chat, actions) || !frame.hasMore || chat.loading) return
        chat.loading = true
        chat.runOperation(actions, failure, { chat.loading = false }) {
            check(chat.session.loadEarlier(actions, before))
        }
    }

    fun fork(chat: Conversation, actions: SessionActions, seq: Int, draft: String?, failure: String) {
        if (!current(chat, actions) || chat.busy) return
        chat.busy = true
        chat.runOperation(actions, failure, { chat.busy = false }) {
            val result = checkNotNull(chat.session.forkFrom(actions, seq))
            checkCurrent(chat, actions)
            check(!result.queueStateUnknown && result.leftQueued == 0)
            select(result.sessionId, draft.orEmpty())
            refresh()
        }
    }

    private fun current(chat: Conversation, actions: SessionActions) =
        visible && selection === chat && chat.session.state.value.actions === actions

    private fun checkCurrent(chat: Conversation, actions: SessionActions) {
        if (!current(chat, actions)) throw RetiredSessionOperation()
    }

    private fun Conversation.runOperation(actions: SessionActions, failure: String, finish: () -> Unit,
                                    work: suspend () -> Unit) {
        error = null
        viewModelScope.launch {
            try {
                checkCurrent(this@runOperation, actions)
                work()
            } catch (_: RetiredSessionOperation) {
                if (selection === this@runOperation) error = failure
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (current(this@runOperation, actions)) error = failure
            } finally {
                finish()
            }
        }
    }
}

// Android guest path shared with LocalPaths.workspace in the production app.
private const val LOCAL_WORKSPACE = "/root/workspace"

/** Only an explicit missing workspace permits another create in the local default folder. */
internal suspend fun createInWorkspace(
    workspaceId: String?,
    onMissing: (String) -> Unit,
    stillSelected: () -> Boolean = { true },
    create: suspend (workspaceId: String?, cwd: String?) -> SessionCreated,
): SessionCreated {
    currentCoroutineContext().ensureActive()
    if (workspaceId == null) return create(null, LOCAL_WORKSPACE)
    try {
        return create(workspaceId, null)
    } catch (failure: DshRemoteException) {
        if (failure.code != "workspace/not-found") throw failure
        currentCoroutineContext().ensureActive()
        // The user picked another workspace while this create was in flight: do not open a default chat.
        if (!stillSelected()) throw failure
        val created = create(null, LOCAL_WORKSPACE)
        currentCoroutineContext().ensureActive()
        if (stillSelected()) onMissing(workspaceId)
        return created
    }
}

internal class Attempt(val text: String, val attachments: List<String>, val requestId: String = UUID.randomUUID().toString())
internal fun Attempt?.forSubmission(text: String, ids: List<String>): Attempt =
    this?.takeIf { it.text == text && it.attachments == ids } ?: Attempt(text, ids)

/** Owned by one authenticated host. Only text and retry identity survive a session switch.
 * Never save image bytes, approval grants, cookies or pending request objects. */
internal class SessionDrafts {
    class Saved(val text: String, val retry: Attempt?)
    private val bySession = mutableMapOf<String, Saved>()

    fun save(id: String, text: String, retry: Attempt?) {
        if (text.isEmpty() && retry == null) bySession.remove(id)
        else bySession[id] = Saved(text, retry)
    }

    fun take(id: String): Saved? = bySession.remove(id)
}

internal class Conversation(
    val id: String, url: String, cookie: String, val hostKey: String,
    var draft: String = "", var retry: Attempt? = null,
) {
    @Volatile private var active = true
    val session = NativeChatSession(id, url, cookie) { active && it == id }
    val key = "$hostKey/$id"
    var commandResult by mutableStateOf<String?>(null)
    var draftVersion by mutableIntStateOf(0)
    var clearToken by mutableIntStateOf(0)
    var busy by mutableStateOf(false)
    var stopping by mutableStateOf(false)
    var loading by mutableStateOf(false)
    var grant by mutableStateOf<AutoAllowGrant?>(null)
    val replying = mutableSetOf<PendingHostRequest>()

    fun accept(submitted: String) {
        if (draft == submitted) draft = ""
        clearToken++
    }

    fun foreground(visible: Boolean) = session.foreground(visible)
    fun close() {
        active = false
        grant = null
        session.close()
    }
}

internal fun withQuote(quote: String?, draft: String): String {
    val body = draft.trim()
    val passage = quote?.replace("\r\n", "\n")?.replace('\r', '\n')
        ?.replace(Regex("[ \\t]+\n"), "\n")?.replace(Regex("\n{3,}"), "\n\n")?.trim().orEmpty()
    if (passage.isEmpty()) return body
    val clipped = if (passage.codePointCount(0, passage.length) > 1200)
        passage.substring(0, passage.offsetByCodePoints(0, 1200)).trimEnd() + "…" else passage
    val block = clipped.lines().joinToString("\n") { if (it.isEmpty()) ">" else "> $it" }
    return if (body.isEmpty()) block else "$block\n\n$body"
}

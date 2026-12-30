package io.github.kouzakiumi.dsh_pocket.terminal

import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRemoteException
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

enum class TerminalPhase { STARTING, CONNECTING, LIVE, ENDED, DISCONNECTED, MISSING, FAILED }

enum class TerminalFailure { OFFLINE, LIMIT, START, DISABLED }

data class TerminalTab(
    val id: String,
    val title: String = "",
    val info: TerminalInfo? = null,
    val phase: TerminalPhase = TerminalPhase.CONNECTING,
    val writable: Boolean = false,
    val failure: TerminalFailure? = null,
)

data class TerminalCursor(val line: Int, val column: Int)

data class TerminalUiState(
    val loading: Boolean = true,
    val unsupported: Boolean = false,
    val failure: TerminalFailure? = null,
    val tabs: List<TerminalTab> = emptyList(),
    val selected: String? = null,
    val shells: List<TerminalShell> = emptyList(),
    /** Changes on every attachment and loss of input, even if a subsequent grant is immediate. */
    val generation: Long = 0,
    val cursor: TerminalCursor? = null,
    val alternate: Boolean = false,
    /** Scrollback and screen of the selected terminal. */
    val lines: List<TermLine> = emptyList(),
    val fontSize: Double = 13.0,
    val loadingShells: Boolean = false,
    val shellsFailed: Boolean = false,
    val cwd: String = "",
) {
    val current: TerminalTab? get() = tabs.firstOrNull { it.id == selected }
}

private class Attached(val id: String, var initial: String? = null) {
    var job: Job? = null
    var stream: TerminalStream? = null
    var attachment: TerminalAttachment? = null
    var screen: AnsiScreen? = null
    var applicationCursor = false
    var bracketedPaste = false
    var drawing: Job? = null
}

private class Hold {
    val retained = CompletableDeferred<Unit>()
    var job: Job? = null
}

/**
 * The terminals of one owner. Only the selected one is attached (and so holds input); all are
 * retained while this lives. Confine calls to [scope]'s single thread.
 */
class TerminalController(
    private val api: TerminalApi,
    private val owner: String,
    private val scope: CoroutineScope,
    // Parse and snapshot one screen serially, away from Android's main dispatcher.
    private val parser: CoroutineDispatcher = Dispatchers.Default.limitedParallelism(1),
    private val origin: AgentTerminal? = null,
    private val preferences: TerminalPreferences? = null,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) {
    private val mutable = MutableStateFlow(TerminalUiState())
    val state: StateFlow<TerminalUiState> = mutable.asStateFlow()

    private var environment = TerminalEnvironment()
    private var columns = 80
    private var rows = 24
    private var measured = false
    private var attached: Attached? = null
    private val holds = HashMap<String, Hold>()
    private val shellChoices = HashMap<String, String?>()
    private var preferredShell: String? = null
    private var shellCache: List<TerminalShell>? = null
    private var shellLoad = Mutex()
    private var savingSize: Job? = null
    private var preferencesRead = false
    private var epoch = 0

    fun load() {
        val read = ++epoch
        shellLoad = Mutex()
        shellCache = null
        detach()
        if (!api.supports(owner)) {
            mutable.value = TerminalUiState(loading = false, unsupported = true)
            return
        }
        mutable.update { it.copy(loading = true, failure = null, shells = emptyList(), loadingShells = false, shellsFailed = false) }
        scope.launch {
            try {
                if (!preferencesRead && preferences != null) {
                    val size = terminalFontSize(optional { preferences.fontSize() })
                    val path = if (owner == HOST_TERMINAL_OWNER) null else optional { preferences.shell() }
                    if (read != epoch || !api.supports(owner)) return@launch
                    preferredShell = path
                    mutable.update { it.copy(fontSize = size) }
                    preferencesRead = true
                }
                val limits = api.environment(owner)
                val folder = origin?.cwd
                if (owner != HOST_TERMINAL_OWNER && folder != null && limits.cwd.isNotBlank()) {
                    check(limits.cwd == folder)
                }
                val listed = api.list(owner)
                if (read != epoch) return@launch
                environment = limits
                val liveIds = listed.mapTo(mutableSetOf()) { it.id }
                holds.keys.filterNot { it in liveIds }.forEach(::release)
                val tabs = listed.map { TerminalTab(it.id, it.title, it) }
                mutable.update { it.copy(loading = false, tabs = tabs, selected = null, cwd = limits.cwd) }
                tabs.forEach { hold(it.id) }
                val text = origin?.takeInput()
                val existing = if (folder == null) tabs.firstOrNull()
                    else tabs.firstOrNull {
                        val info = it.info
                        info?.running == true && (info.cwd == folder ||
                            owner != HOST_TERMINAL_OWNER && info.cwd.isNullOrBlank() && limits.cwd == folder)
                    }
                when {
                    text != null -> createTab(null, text)
                    existing == null -> create()
                    else -> select(existing.id)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (read == epoch) {
                    val failure = failureOf(error)
                    mutable.value.current?.let { tab ->
                        update(tab.id) { it.copy(phase = TerminalPhase.DISCONNECTED, writable = false, failure = failure) }
                    }
                    mutable.update { it.copy(loading = false, failure = failure) }
                }
            }
        }
    }

    private suspend fun <T> optional(block: suspend () -> T): T? = try {
        block()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) { null }

    private suspend fun installedShells(read: Int): List<TerminalShell> = shellLoad.withLock {
        if (read != epoch || owner == HOST_TERMINAL_OWNER || !api.supports(owner)) return@withLock emptyList()
        shellCache?.let { return@withLock it }
        val result = api.shells(owner)
        currentCoroutineContext().ensureActive()
        if (read != epoch || !api.supports(owner)) return@withLock emptyList()
        result.also { shellCache = it }
    }

    fun loadShells() {
        if (mutable.value.loadingShells || !api.supports(owner)) return
        val read = epoch
        mutable.update { it.copy(loadingShells = true, shellsFailed = false) }
        scope.launch {
            val options = optional { installedShells(read) }
            if (read == epoch && api.supports(owner)) mutable.update {
                it.copy(shells = options.orEmpty(), loadingShells = false, shellsFailed = options == null)
            }
        }
    }

    fun resizeFont(value: Double) {
        val size = terminalPinchSize(value)
        if (size == mutable.value.fontSize) return
        mutable.update { it.copy(fontSize = size) }
        val store = preferences ?: return
        savingSize?.cancel()
        savingSize = scope.launch {
            delay(400)
            savingSize = null
            optional { store.rememberSize(size) }
        }
    }

    fun create(shellPath: String? = null) = createTab(shellPath, null)

    private fun createTab(shellPath: String?, input: String?) {
        if (mutable.value.loading || mutable.value.unsupported || !api.supports(owner)) return
        if (shellPath != null) {
            if (owner == HOST_TERMINAL_OWNER || shellCache.orEmpty().none { it.path == shellPath }) return
            preferredShell = shellPath
            scope.launch(start = CoroutineStart.UNDISPATCHED) { optional { preferences?.rememberShell(shellPath) } }
        }
        val id = newId()
        shellChoices[id] = shellPath
        detach()
        mutable.update {
            it.copy(tabs = it.tabs + TerminalTab(id, phase = TerminalPhase.STARTING), selected = id, lines = emptyList())
        }
        start(id, input)
    }

    /** Resume the existing foreground tab only. Hidden tabs are retained without taking input
     * control, and a failed start still requires explicit retry. */
    fun resume() {
        val state = mutable.value
        if (!scope.isActive || state.loading || state.unsupported || !api.supports(owner)) return
        if (state.tabs.isEmpty() && state.failure != null) {
            load()
            return
        }
        for (tab in state.tabs) {
            if (tab.id == state.selected && tab.phase == TerminalPhase.DISCONNECTED) connect(tab.id)
            else if (tab.id != state.selected && tab.info != null && tab.phase != TerminalPhase.MISSING) hold(tab.id)
        }
    }

    /** Retries a failed start with the same id (create is idempotent), else attaches again. */
    fun reconnect() {
        val tab = mutable.value.current ?: return
        when (tab.phase) {
            TerminalPhase.STARTING -> Unit
            TerminalPhase.FAILED -> start(tab.id)
            else -> connect(tab.id)
        }
    }

    fun select(id: String) {
        val tab = mutable.value.tabs.firstOrNull { it.id == id } ?: return
        if (mutable.value.selected == id && attached?.id == id) return
        mutable.update { it.copy(selected = id, lines = emptyList()) }
        if (tab.phase == TerminalPhase.STARTING || tab.phase == TerminalPhase.FAILED) detach() else connect(id)
    }

    /** A long press can target an unselected tab. A later attachment must never redirect it. */
    suspend fun rename(id: String, name: String): Boolean {
        val read = epoch
        val tab = mutable.value.tabs.singleOrNull { it.id == id } ?: return false
        val title = terminalTitle(name)
        if (!scope.isActive || title.isBlank() || tab.title == title || tab.info == null || mutable.value.loading ||
            !api.supports(owner)) return false
        val renamed = optional { api.rename(owner, id, title); true } ?: false
        if (!renamed || read != epoch || !api.supports(owner) || mutable.value.tabs.none { it.id == id }) return false
        update(id) { it.copy(title = title, info = it.info?.copy(title = title)) }
        return true
    }

    /** Ends the terminal and its processes on the Host. */
    fun closeTerminal(id: String) {
        val tabs = mutable.value.tabs
        val index = tabs.indexOfFirst { it.id == id }
        if (index < 0) return
        val rest = tabs.filterNot { it.id == id }
        val wasSelected = mutable.value.selected == id
        if (wasSelected) detach()
        release(id)
        shellChoices.remove(id)
        mutable.update {
            it.copy(
                tabs = rest,
                selected = if (wasSelected) null else it.selected,
                lines = if (wasSelected) emptyList() else it.lines,
            )
        }
        if (wasSelected && rest.isNotEmpty()) select(rest[index.coerceAtMost(rest.lastIndex)].id)
        scope.launch {
            try {
                api.close(owner, id)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // It may still be running: show what the Host really has.
                load()
            }
        }
    }

    /** A delayed callback from a previous tab, control grant or connection has no authority. */
    internal fun accepts(generation: Long): Boolean = mutable.value.generation == generation &&
        mutable.value.current?.writable == true && attached?.attachment?.writable == true

    /** False when nothing was accepted; such input is not kept for later. */
    fun input(data: String): Boolean = guarded { it.write(data) }

    fun key(key: TerminalKey): Boolean = input(key.encode(attached?.applicationCursor == true))

    fun paste(data: String): Boolean = input(encodePaste(data, attached?.bracketedPaste == true))

    /** The visible area measured; the program follows when this device holds input. */
    fun resize(newColumns: Int, newRows: Int) {
        if (newColumns < 2 || newRows < 1) return
        measured = true
        columns = newColumns
        rows = newRows
        // Resizing an agent's terminal would touch it before the person typed anything.
        if (mutable.value.current?.info?.agentControlled != true) guarded { it.resize(columns, rows) }
    }

    /** Detaches and releases everything; the programs keep running. */
    fun shutdown() {
        if (savingSize?.isActive == true) {
            savingSize?.cancel()
            savingSize = null
            val size = mutable.value.fontSize
            scope.launch(start = CoroutineStart.UNDISPATCHED) { optional { preferences?.rememberSize(size) } }
        }
        epoch++
        detach()
        holds.keys.toList().forEach(::release)
        scope.cancel()
    }

    private fun guarded(action: (TerminalAttachment) -> Boolean): Boolean {
        val current = attached ?: return false
        val tab = mutable.value.current ?: return false
        if (tab.id != current.id || tab.phase != TerminalPhase.LIVE || !tab.writable) return false
        val attachment = current.attachment ?: return false
        return try {
            action(attachment)
        } catch (error: Exception) {
            dropped(current, error)
            false
        }
    }

    private fun start(id: String, input: String? = null) {
        update(id) { it.copy(phase = TerminalPhase.STARTING, failure = null) }
        val read = epoch
        scope.launch {
            try {
                val preferred = preferredShell
                if (shellChoices[id] == null && preferred != null && owner != HOST_TERMINAL_OWNER) {
                    val options = optional { installedShells(read) }
                    if (read != epoch || id !in shellChoices || !api.supports(owner)) return@launch
                    shellChoices[id] = preferred.takeIf { path -> options.orEmpty().any { it.path == path } }
                }
                val (width, height) = environment.size(columns, rows)
                val info = api.create(owner, id, width, height, shellChoices[id], origin?.cwd)
                if (read != epoch || !api.supports(owner)) return@launch
                check(info.id == id)
                if (mutable.value.tabs.none { it.id == id }) {
                    // Closed while starting: end what was just created.
                    api.close(owner, id)
                    return@launch
                }
                update(id) { it.copy(title = info.title, info = info, phase = TerminalPhase.CONNECTING) }
                if (mutable.value.selected == id) connect(id, input) else hold(id)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (read != epoch || !api.supports(owner)) return@launch
                val failure = failureOf(error).let { if (error is DshRemoteException && it == TerminalFailure.OFFLINE) TerminalFailure.START else it }
                update(id) { it.copy(phase = TerminalPhase.FAILED, failure = failure) }
            }
        }
    }

    private fun connect(id: String, input: String? = null) {
        detach()
        val current = Attached(id, input)
        attached = current
        update(id) { it.copy(phase = TerminalPhase.CONNECTING, writable = false, failure = null) }
        mutable.update {
            it.copy(generation = it.generation + 1, cursor = null, alternate = false, lines = emptyList())
        }
        current.job = scope.launch {
            try {
                // Held first, so the Host cannot reclaim it between listing and attaching.
                hold(id).retained.await()
                val stream = api.attach(owner, id, scope)
                if (attached !== current) {
                    stream.cancel()
                    return@launch
                }
                val attachment = TerminalAttachment(environment, id, stream::send)
                current.stream = stream
                current.attachment = attachment
                stream.items.collect { item ->
                    if (attached !== current) return@collect
                    attachment.accept(item)?.let { apply(current, it) }
                }
                if (attached === current) {
                    finishOutput(current)
                    // The Host ended the stream: the terminal was closed.
                    detach()
                    update(id) { it.copy(phase = TerminalPhase.ENDED, writable = false) }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (attached === current) finishOutput(current)
                dropped(current, error)
            }
        }
    }

    private suspend fun apply(current: Attached, frame: TerminalFrame) {
        val attachment = current.attachment ?: return
        val previous = mutable.value.current
        when (frame) {
            is TerminalFrame.Snapshot -> {
                val limit = environment.scrollback.coerceIn(200, 5000)
                // Already-answered queries in a restored screen must not generate writes.
                current.screen = withContext(parser) {
                    AnsiScreen(frame.info.cols, frame.info.rows, limit).also { it.write(frame.screen) }
                }
                current.applicationCursor = current.screen?.applicationCursor == true
                current.bracketedPaste = current.screen?.bracketedPaste == true
                publish(current)
                status(current.id, frame.info, attachment.writable)
                // Input belongs only to the very first snapshot of a freshly created tab.
                // Never replay it after losing control, reconnecting or switching tabs.
                val text = current.initial
                current.initial = null
                if (text != null && attached === current && current.id == frame.info.id &&
                    frame.info.running && frame.info.origin != "agent" && attachment.writable && origin?.current?.invoke() == true
                ) input(text)
                if (measured && !frame.info.agentControlled) attachment.resize(columns, rows)
            }
            is TerminalFrame.Output -> {
                val screen = current.screen ?: return
                val mayReply = attachment.writable && previous?.info?.agentControlled != true
                val replies = withContext(parser) {
                    // A reply would count as the first human input on an Agent terminal.
                    val buffer = StringBuilder()
                    screen.write(frame.data) { if (mayReply) buffer.append(it) }
                    buffer.toString()
                }
                current.applicationCursor = screen.applicationCursor
                current.bracketedPaste = screen.bracketedPaste
                if (replies.isNotEmpty()) attachment.write(replies)
                // Parse every update in order. Publish at most one pending paint per interval.
                if (current.drawing == null) {
                    current.drawing = scope.launch {
                        delay(16)
                        current.drawing = null
                        publish(current)
                    }
                }
            }
            is TerminalFrame.Status -> {
                if (!attachment.writable && previous?.writable == true) invalidateInput()
                status(current.id, frame.info, attachment.writable)
                val screen = current.screen ?: return
                if (frame.info.cols != screen.cols || frame.info.rows != screen.rows) {
                    withContext(parser) { screen.resize(frame.info.cols, frame.info.rows) }
                }
                if (measured && !frame.info.agentControlled &&
                    (previous?.info?.agentControlled == true || previous?.writable != true)
                ) attachment.resize(columns, rows)
                publish(current)
            }
            is TerminalFrame.Ack -> if (frame.refusal != null) {
                invalidateInput()
                update(current.id) { it.copy(writable = false) }
            }
        }
    }

    private suspend fun finishOutput(current: Attached) {
        // A paint may already have left the timer and still be waiting for the parser.
        // Take a final snapshot before detaching, with input closed throughout.
        current.attachment?.close()
        publish(current)
    }

    private suspend fun publish(current: Attached) {
        current.drawing?.cancel()
        current.drawing = null
        val screen = current.screen ?: return
        val (cursor, alternate, lines) = withContext(parser) {
            val cursor = if (screen.cursorVisible) TerminalCursor(screen.cursorLine, screen.cursorColumn) else null
            Triple(cursor, screen.alternate, screen.lines())
        }
        if (attached !== current) return
        mutable.update { it.copy(cursor = cursor, alternate = alternate, lines = lines) }
    }

    private fun invalidateInput() = mutable.update { it.copy(generation = it.generation + 1) }

    private fun status(id: String, info: TerminalInfo, writable: Boolean) = update(id) {
        it.copy(
            title = info.title,
            info = info,
            phase = if (info.running) TerminalPhase.LIVE else TerminalPhase.ENDED,
            writable = writable,
        )
    }

    private fun dropped(current: Attached, error: Exception) {
        if (attached !== current) return
        detach()
        val missing = error is DshRemoteException && error.code == "terminal/unavailable"
        if (missing) release(current.id)
        update(current.id) {
            val phase = when {
                missing -> TerminalPhase.MISSING
                it.info?.running == false -> TerminalPhase.ENDED
                else -> TerminalPhase.DISCONNECTED
            }
            val failure = failureOf(error).takeIf { kind -> kind == TerminalFailure.DISABLED }
            it.copy(phase = phase, writable = false, failure = failure)
        }
    }

    /** Ends the attachment; what was typed but not sent goes with it. */
    private fun detach() {
        val current = attached ?: return
        attached = null
        invalidateInput()
        current.drawing?.cancel()
        current.attachment?.close()
        current.stream?.cancel()
        current.job?.cancel()
    }

    private fun hold(id: String): Hold {
        holds[id]?.let { if (it.job?.isCompleted != true) return it }
        val hold = Hold()
        holds[id] = hold
        hold.job = scope.launch {
            var stream: TerminalStream? = null
            try {
                val opened = api.retain(owner, id)
                stream = opened
                opened.items.collect { hold.retained.complete(Unit) }
                hold.retained.completeExceptionally(DshRemoteException("terminal/unavailable", "terminal closed"))
            } catch (error: CancellationException) {
                hold.retained.cancel(error)
                throw error
            } catch (error: Exception) {
                hold.retained.completeExceptionally(error)
            } finally {
                stream?.cancel()
            }
        }
        return hold
    }

    private fun release(id: String) {
        holds.remove(id)?.job?.cancel()
    }

    private fun failureOf(error: Exception): TerminalFailure = when {
        error !is DshRemoteException -> TerminalFailure.OFFLINE
        error.code == "TERMINAL_DISABLED" -> TerminalFailure.DISABLED
        error.code == "terminal/limit-reached" -> TerminalFailure.LIMIT
        else -> TerminalFailure.OFFLINE
    }

    private fun update(id: String, change: (TerminalTab) -> TerminalTab) = mutable.update { state ->
        state.copy(tabs = state.tabs.map { if (it.id == id) change(it) else it })
    }
}

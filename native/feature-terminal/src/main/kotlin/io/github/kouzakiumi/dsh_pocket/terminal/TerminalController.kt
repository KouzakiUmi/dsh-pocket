package io.github.kouzakiumi.dsh_pocket.terminal

import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRemoteException
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class TerminalPhase { STARTING, CONNECTING, LIVE, ENDED, DISCONNECTED, MISSING, FAILED }

enum class TerminalFailure { OFFLINE, LIMIT, START, DISABLED }

enum class TerminalKey(internal val normal: String, internal val application: String = normal) {
    ENTER("\r"),
    ESCAPE("\u001b"),
    TAB("\t"),
    INTERRUPT("\u0003"),
    END_OF_INPUT("\u0004"),
    BACKSPACE("\u007f"),
    UP("\u001b[A", "\u001bOA"),
    DOWN("\u001b[B", "\u001bOB"),
    RIGHT("\u001b[C", "\u001bOC"),
    LEFT("\u001b[D", "\u001bOD"),
}

data class TerminalTab(
    val id: String,
    val title: String = "",
    val info: TerminalInfo? = null,
    val phase: TerminalPhase = TerminalPhase.CONNECTING,
    val writable: Boolean = false,
    val failure: TerminalFailure? = null,
)

data class TerminalUiState(
    val loading: Boolean = true,
    val unsupported: Boolean = false,
    val failure: TerminalFailure? = null,
    val tabs: List<TerminalTab> = emptyList(),
    val selected: String? = null,
    val shells: List<TerminalShell> = emptyList(),
    /** Scrollback and screen of the selected terminal. */
    val lines: List<TermLine> = emptyList(),
) {
    val current: TerminalTab? get() = tabs.firstOrNull { it.id == selected }
}

private class Attached(val id: String) {
    var job: Job? = null
    var stream: TerminalStream? = null
    var attachment: TerminalAttachment? = null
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
    private val newId: () -> String = { UUID.randomUUID().toString() },
) {
    private val mutable = MutableStateFlow(TerminalUiState())
    val state: StateFlow<TerminalUiState> = mutable.asStateFlow()

    private var environment = TerminalEnvironment()
    private var columns = 80
    private var rows = 24
    private var screen: AnsiScreen? = null
    private var attached: Attached? = null
    private val holds = HashMap<String, Hold>()
    private val shellChoices = HashMap<String, String?>()
    private var epoch = 0

    fun load() {
        val read = ++epoch
        if (!api.supported) {
            mutable.value = TerminalUiState(loading = false, unsupported = true)
            return
        }
        detach()
        mutable.update { it.copy(loading = true, failure = null) }
        scope.launch {
            try {
                environment = api.environment(owner)
                val listed = api.list(owner)
                if (read != epoch) return@launch
                val tabs = listed.map { TerminalTab(it.id, it.title, it) }
                mutable.update { it.copy(loading = false, tabs = tabs, selected = null) }
                tabs.forEach { hold(it.id) }
                if (tabs.isEmpty()) create() else select(tabs.first().id)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (read == epoch) mutable.update { it.copy(loading = false, failure = failureOf(error)) }
            }
        }
    }

    fun loadShells() {
        scope.launch {
            val shells = try {
                api.shells(owner)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // The default shell is still offered.
                emptyList()
            }
            mutable.update { it.copy(shells = shells) }
        }
    }

    fun create(shellPath: String? = null) {
        if (mutable.value.loading || mutable.value.unsupported) return
        val id = newId()
        shellChoices[id] = shellPath
        detach()
        mutable.update {
            it.copy(tabs = it.tabs + TerminalTab(id, phase = TerminalPhase.STARTING), selected = id, lines = emptyList())
        }
        start(id)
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

    /** False when nothing was accepted; such input is not kept for later. */
    fun input(data: String): Boolean = guarded { it.write(data) }

    fun key(key: TerminalKey): Boolean =
        input(if (screen?.applicationCursor == true) key.application else key.normal)

    fun paste(data: String): Boolean {
        if (screen?.bracketedPaste != true) return input(data.replace("\r\n", "\r").replace('\n', '\r'))
        // A pasted end marker must not let the rest run as typed input.
        return input("\u001b[200~" + data.replace("\u001b[201~", "") + "\u001b[201~")
    }

    /** The visible area measured; the program follows when this device holds input. */
    fun resize(newColumns: Int, newRows: Int) {
        if (newColumns < 2 || newRows < 1) return
        columns = newColumns
        rows = newRows
        // Resizing an agent's terminal would touch it before the person typed anything.
        if (mutable.value.current?.info?.agentControlled != true) guarded { it.resize(columns, rows) }
    }

    /** Detaches and releases everything; the programs keep running. */
    fun shutdown() {
        epoch++
        detach()
        holds.keys.toList().forEach(::release)
        scope.cancel()
    }

    private fun guarded(action: (TerminalAttachment) -> Boolean): Boolean {
        val current = attached ?: return false
        val attachment = current.attachment ?: return false
        return try {
            action(attachment)
        } catch (error: Exception) {
            dropped(current, error)
            false
        }
    }

    private fun start(id: String) {
        update(id) { it.copy(phase = TerminalPhase.STARTING, failure = null) }
        scope.launch {
            try {
                val (width, height) = environment.size(columns, rows)
                val info = api.create(owner, id, width, height, shellChoices[id])
                if (mutable.value.tabs.none { it.id == id }) {
                    // Closed while starting: end what was just created.
                    api.close(owner, id)
                    return@launch
                }
                update(id) { it.copy(title = info.title, info = info, phase = TerminalPhase.CONNECTING) }
                if (mutable.value.selected == id) connect(id) else hold(id)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                val failure = failureOf(error).let { if (error is DshRemoteException && it == TerminalFailure.OFFLINE) TerminalFailure.START else it }
                update(id) { it.copy(phase = TerminalPhase.FAILED, failure = failure) }
            }
        }
    }

    private fun connect(id: String) {
        detach()
        screen = null
        val current = Attached(id)
        attached = current
        update(id) { it.copy(phase = TerminalPhase.CONNECTING, writable = false, failure = null) }
        mutable.update { it.copy(lines = emptyList()) }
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
                    // The Host ended the stream: the terminal was closed.
                    detach()
                    update(id) { it.copy(phase = TerminalPhase.ENDED, writable = false) }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                dropped(current, error)
            }
        }
    }

    private fun apply(current: Attached, frame: TerminalFrame) {
        val attachment = current.attachment ?: return
        when (frame) {
            is TerminalFrame.Snapshot -> {
                // No reply callback: queries in the restored screen were answered long ago.
                screen = AnsiScreen(frame.info.cols, frame.info.rows, environment.scrollback.coerceIn(200, 5000))
                    .also { it.write(frame.screen) }
                status(current.id, frame.info, attachment.writable)
                if (!frame.info.agentControlled) attachment.resize(columns, rows)
            }
            is TerminalFrame.Output -> {
                val agent = mutable.value.current?.info?.agentControlled == true
                val replies = ArrayList<String>()
                screen?.write(frame.data) { replies.add(it) }
                // A reply would count as the person's first input on an agent's terminal.
                if (!agent) replies.forEach { attachment.write(it) }
            }
            is TerminalFrame.Status -> {
                screen?.resize(frame.info.cols, frame.info.rows)
                status(current.id, frame.info, attachment.writable)
            }
            is TerminalFrame.Ack -> if (frame.refusal != null) update(current.id) { it.copy(writable = false) }
        }
        val lines = screen?.lines().orEmpty()
        mutable.update { it.copy(lines = lines) }
    }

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

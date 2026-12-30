package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.runtime.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*

/** Revoked synchronously on refresh, before Compose gets a chance to cancel the previous read. */
internal class PluginPanelState {
    var generation by mutableLongStateOf(0L)
        private set
    var ready by mutableStateOf(false)
        private set
    var failure by mutableStateOf<String?>(null)
        private set
    var offline by mutableStateOf(false)
        private set
    var disconnects = 0L
        private set

    // Keep the document and its subscription alive. Commands queued for an earlier
    // connection must stay invalid even if the server syncs before they run.
    fun lost(read: Long) {
        if (read != generation || !ready || offline) return
        disconnects++
        offline = true
    }

    fun synced(read: Long) {
        if (read == generation && ready) offline = false
    }

    fun refresh() {
        generation++
        ready = false
        offline = false
        failure = null
    }

    fun loaded(read: Long): Boolean {
        if (read != generation) return false
        ready = true
        return true
    }

    fun fail(read: Long, code: String) {
        if (read != generation) return
        generation++
        ready = false
        offline = false
        failure = code
    }
}

internal class PluginPanelGuard(private val state: PluginPanelState) {
    private var generation = state.generation
    private val disconnects = state.disconnects
    fun current() = state.generation == generation && state.failure == null &&
        state.disconnects == disconnects && !state.offline
    // A response may refresh its own panel before its remaining effects or done arrive.
    fun acceptRefresh() {
        if (state.generation == generation + 1 && state.failure == null) generation++
    }
}

/** One lane for changes, taps and submits. A response acknowledges only the
 * exact revisions posted, so typing during a slow save cannot lose the newer draft. */
internal class PluginDrafts(
    initial: JsonElement, val strings: L10n, val jobs: CoroutineScope,
    val asset: (suspend (String) -> ByteArray)? = null,
    private val panel: PluginPanelState? = null,
    val readOnly: Boolean = false,
    private val invoke: suspend (PluginControlAction, Long?) -> Unit,
) {
    val enabled get() = !readOnly && panel?.ready != false && panel?.offline != true
    private class Edit(val value: JsonElement) { var clean = false }
    private val edits = mutableStateMapOf<String, Edit>()
    private val timers = mutableMapOf<String, Job>()
    private val lane = Mutex()
    private var lastChange = 0L
    private var queued = 0
    private var remote by mutableStateOf(initial)
    val errors = mutableStateMapOf<String, String>()
    val busy = mutableStateMapOf<String, Boolean>()
    val data: JsonElement get() {
        if (edits.isEmpty()) return remote
        fun write(previous: JsonElement?, keys: List<String>, index: Int, value: JsonElement): JsonElement {
            if (index == keys.size) return value
            val obj = (previous as? JsonObject).orEmpty()
            val key = keys[index]
            return JsonObject(obj + (key to write(obj[key], keys, index + 1, value)))
        }
        return edits.entries.fold(remote) { value, (bind, edit) -> write(value, bind.drop(5).split('.'), 0, edit.value) }
    }

    fun receive(next: JsonElement) {
        for ((key, edit) in edits.toMap()) {
            if (edit.clean && remote.lookupPluginValue(key) != next.lookupPluginValue(key)) edits.remove(key)
        }
        remote = next
    }

    fun patch(merge: JsonObject) = receive(mergePluginData(remote, merge))

    fun value(input: ControlNode): JsonElement {
        val bind = input.bind
        if (bind != null) return edits[bind]?.value ?: remote.lookupPluginValue(bind) ?: input.defaultValue()
        return resolve(input.raw["value"]) ?: input.defaultValue()
    }

    fun resolve(value: JsonElement?): JsonElement? {
        val path = (value as? JsonObject)?.takeIf { it.size == 1 }?.field("$") ?: return value
        return data.lookupPluginValue(path)
    }

    fun edit(input: ControlNode, value: JsonElement) {
        val bind = input.bind ?: return
        if (!enabled || input.readOnly || input.error != null || !writablePath(bind) || !jobs.isActive) return
        val draft = Edit(value.presetString()?.let { JsonPrimitive(it.pluginCut(input.maxLength)) } ?: value)
        edits[bind] = draft
        errors.remove(input.path)
        errors.keys.toList().filter { input.path.startsWith("$it.") }.forEach { errors.remove(it) }
        timers.remove(bind)?.cancel()
        if ("onChange" !in input.raw) return
        val guard = panel?.let(::PluginPanelGuard)
        timers[bind] = jobs.launch {
            delay(250)
            lane.withLock {
                val wait = 250L - (System.nanoTime() - lastChange) / 1_000_000
                if (lastChange != 0L && wait > 0) delay(wait)
                timers.remove(bind)
                if (!enabled || guard?.current() == false || edits[bind] !== draft) return@withLock
                val invalid = input.validate(draft.value, data, strings)
                if (invalid != null) {
                    errors[input.path] = invalid
                    return@withLock
                }
                val action = input.raw["onChange"].controlAction(data) ?: return@withLock
                val args = JsonObject(action.args + mapOf("bind" to JsonPrimitive(bind), "value" to input.submitted(draft.value)))
                lastChange = System.nanoTime()
                send(input.path, action.copy(args = args), null, mapOf(bind to draft))
            }
        }
    }

    fun submit(form: ControlNode) {
        if (!enabled || busy[form.path] == true || form.error != null) return
        val tapped = System.nanoTime()
        val values = linkedMapOf<String, JsonElement>()
        val revisions = linkedMapOf<String, Edit>()
        val snapshot = data
        val action = form.raw["submit"].controlAction(snapshot)
        if (action == null) {
            errors[form.path] = strings.plugInputSubmitMissing
            return
        }
        var valid = true
        for (input in form.fields) {
            val bind = input.bind ?: continue
            val current = value(input)
            val error = input.validate(current, snapshot, strings)
            if (error == null) {
                errors.remove(input.path)
                values[bind] = input.submitted(current)
                edits[bind]?.let { revisions[bind] = it }
            } else {
                valid = false
                errors[input.path] = error
            }
        }
        if (!valid) {
            errors[form.path] = strings.plugInputCheckFields
            return
        }
        val args = JsonObject(action.args + ("values" to JsonObject(values)))
        if (!fits(args)) {
            errors[form.path] = strings.plugInputTooLarge
            return
        }
        values.keys.forEach { timers.remove(it)?.cancel() }
        enqueue(form.path, action.copy(args = args), tapped, revisions)
    }

    fun tap(path: String, raw: JsonElement?) {
        if (!enabled) return
        val tapped = System.nanoTime()
        val action = raw.controlAction(data)
        if (action == null) {
            errors[path] = strings.plugInputInvalidValue
            return
        }
        enqueue(path, action, tapped, emptyMap())
    }

    private fun fits(args: JsonObject) = args.toString().toByteArray().size <= 4096

    private fun enqueue(path: String, action: PluginControlAction, tapped: Long, revisions: Map<String, Edit>) {
        if (queued >= 120 || busy[path] == true || !jobs.isActive) return
        queued++
        errors.remove(path)
        busy[path] = true
        val guard = panel?.let(::PluginPanelGuard)
        jobs.launch {
            try {
                lane.withLock {
                    if (enabled && guard?.current() != false) send(path, action, tapped, revisions)
                }
            }
            finally { busy.remove(path); queued-- }
        }
    }

    private suspend fun send(path: String, action: PluginControlAction, gesture: Long?, revisions: Map<String, Edit>) {
        if (!fits(action.args)) {
            errors[path] = strings.plugInputTooLarge
            return
        }
        val before = remote
        try {
            invoke(action, gesture)
            currentCoroutineContext().ensureActive()
            for ((key, edit) in revisions) {
                if (edits[key] !== edit) continue
                if (before.lookupPluginValue(key) != remote.lookupPluginValue(key)) edits.remove(key)
                else edit.clean = true
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (failure: Exception) {
            if (revisions.all { edits[it.key] === it.value }) {
                errors[path] = if (failure is PluginFailure) strings.pluginIssue(failure.code) else strings.plugInputFailed
            }
        }
    }
}

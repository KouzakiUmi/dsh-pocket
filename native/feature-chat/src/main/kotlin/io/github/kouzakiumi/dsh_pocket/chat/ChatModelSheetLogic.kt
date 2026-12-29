package io.github.kouzakiumi.dsh_pocket.chat

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.viewModelThinkingHigh
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.viewModelThinkingLow
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.viewModelThinkingMax
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.viewModelThinkingMedium
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.viewModelThinkingMinimal
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.viewModelThinkingOff
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.viewModelThinkingXhigh
import io.github.kouzakiumi.dsh_pocket.core.protocol.ModelCatalog
import io.github.kouzakiumi.dsh_pocket.core.protocol.ModelDefaultSaveStatus
import io.github.kouzakiumi.dsh_pocket.core.protocol.ModelInfo
import io.github.kouzakiumi.dsh_pocket.core.protocol.ModelSelectionResult
import io.github.kouzakiumi.dsh_pocket.core.protocol.ProviderGroup
import io.github.kouzakiumi.dsh_pocket.core.protocol.ReasoningEffort
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionActions
import io.github.kouzakiumi.dsh_pocket.nativeclient.ModelSelection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Narrow RPC seam over [SessionActions.directory] so sheet logic is JVM-testable. */
internal interface ChatModelGateway {
    val sessionId: String
    suspend fun listModels(): ModelCatalog
    suspend fun readModelSelection(): ModelSelection?
    suspend fun setModelResult(
        provider: String,
        model: String,
        reasoningEffort: String? = null,
    ): ModelSelectionResult
}

internal fun SessionActions.modelGateway(): ChatModelGateway = object : ChatModelGateway {
    override val sessionId: String get() = this@modelGateway.sessionId

    override suspend fun listModels(): ModelCatalog = directory.listModels()

    override suspend fun readModelSelection(): ModelSelection? =
        directory.readModelSelection(sessionId)

    override suspend fun setModelResult(
        provider: String,
        model: String,
        reasoningEffort: String?,
    ): ModelSelectionResult = directory.setModelResult(
        sessionId = sessionId,
        provider = provider,
        model = model,
        reasoningEffort = reasoningEffort,
    )
}

/** Loading state of the model catalog. */
sealed interface ChatModelPhase {
    data object Loading : ChatModelPhase
    data class Error(val message: String?) : ChatModelPhase
    data class Ready(
        val catalog: ModelCatalog,
        val currentSelection: ModelSelection?,
        val projection: Projection = Projection.Read,
    ) : ChatModelPhase

    enum class Projection { Pending, Read, Failed }
}

/** Pure UI state for [ChatModelSheet]. */
data class ChatModelSheetState(
    val phase: ChatModelPhase = ChatModelPhase.Loading,
    val query: String = "",
    val selecting: ModelSelection? = null,
    /** Non-null when switching or readback verification failed; empty string means use default localized text. */
    val actionError: String? = null,
    /** Exact selection that failed so Retry repeats it explicitly rather than silently. */
    val pendingRetry: ModelSelection? = null,
    val defaultSaveFailed: Boolean = false,
)

/** Outcome of verifying a `session/selectModel` write with `session/projections`. */
internal sealed interface ChatModelApplyOutcome {
    data class Confirmed(val selection: ModelSelection) : ChatModelApplyOutcome
    data class Mismatch(val expected: ModelSelection, val actual: ModelSelection) : ChatModelApplyOutcome
}

internal fun isSameModel(selection: ModelSelection?, model: ModelInfo): Boolean =
    selection != null && selection.provider == model.provider && selection.model == model.id

internal fun isSameSelection(a: ModelSelection?, b: ModelSelection?): Boolean =
    a != null && b != null &&
        a.provider == b.provider &&
        a.model == b.model &&
        a.reasoningEffort == b.reasoningEffort

/**
 * Verifies the readback projection against the normalized selection returned by `selectModel`.
 *
 * A `null` readback is allowed for older Hosts that omit the `modelSelection` projection;
 * any explicit mismatch fails closed so an unconfirmed switch is never reported as selected.
 */
internal fun verifyModelReadback(
    applied: ModelSelection,
    readback: ModelSelection?,
): ChatModelApplyOutcome {
    if (readback == null) return ChatModelApplyOutcome.Confirmed(applied)
    val matches = readback.provider == applied.provider &&
        readback.model == applied.model &&
        (applied.reasoningEffort == null || readback.reasoningEffort == applied.reasoningEffort)
    return if (matches) {
        ChatModelApplyOutcome.Confirmed(readback)
    } else {
        ChatModelApplyOutcome.Mismatch(expected = applied, actual = readback)
    }
}

/** Preserve channel order and the first routable row for each ID, as in the Android picker. */
internal fun pickerGroups(groups: List<ProviderGroup>): List<ProviderGroup> =
    groups.mapNotNull { group ->
        val models = group.models.filter { it.provider == group.id && it.id.isNotBlank() }.distinctBy { it.id }
        if (models.isEmpty()) null else group.copy(models = models)
    }.distinctBy { it.id }

/** Match the two visible fields, never another channel, hidden provider keys or raw IDs. */
internal class PickerModelIndex(group: ProviderGroup) {
    class Entry(val model: ModelInfo) {
        val label = shortModelName(model.name).trim().ifBlank { model.id }
        val description = model.description?.trim()?.takeIf { it.isNotEmpty() }
        private val nameKey = label.lowercase()
        private val detailKey = description?.lowercase()

        fun matches(text: String) = text in nameKey || detailKey?.contains(text) == true
    }

    private val entries = group.models.map(::Entry)
    private val duplicates = entries.groupingBy { it.label }.eachCount().filterValues { it > 1 }.keys

    // Duplicate names need their full ID even when the other match is hidden by search.
    fun subtitle(entry: Entry): String? = if (entry.label !in duplicates) entry.description
        else listOfNotNull(entry.description, entry.model.id).joinToString(" · ")

    fun visible(query: String): List<Entry> {
        val text = query.trim().lowercase()
        return if (text.isEmpty()) entries else entries.filter { it.matches(text) }
    }
}

/** Selecting a new model carries over the old effort if the target supports it. */
internal fun defaultEffortForModel(
    model: ModelInfo,
    currentSelection: ModelSelection?,
): String? {
    val levels = model.efforts.map { it.id }
    return currentSelection?.reasoningEffort?.takeIf { it in levels }
        ?: model.defaultEffort?.takeIf { it in levels }
        ?: "medium".takeIf { it in levels }
        ?: levels.firstOrNull { it != "off" && it != "none" }
        ?: levels.firstOrNull()
}

/** Flutter model_sheet.dart shortModelName keeps distinct vendor paths unambiguous. */
fun shortModelName(raw: String): String {
    val slash = raw.indexOf('/')
    val name = if (slash > 0 && raw.substring(slash + 1).startsWith(raw.substring(0, slash), ignoreCase = true))
        raw.substring(slash + 1) else raw
    return name.replaceFirst(Regex("(?i)^deepseek[-_ ]?"), "")
        .split(Regex("[-_ ]+")).filter(String::isNotEmpty)
        .joinToString(" ") { it.replaceFirstChar(Char::uppercase) }.ifEmpty { raw }
}

fun resolveEffortLabel(effort: ReasoningEffort, strings: L10n): String = when (effort.id.lowercase()) {
    "off", "none" -> strings.viewModelThinkingOff
    "minimal" -> strings.viewModelThinkingMinimal
    "low" -> strings.viewModelThinkingLow
    "medium" -> strings.viewModelThinkingMedium
    "high" -> strings.viewModelThinkingHigh
    "xhigh" -> strings.viewModelThinkingXhigh
    "max" -> strings.viewModelThinkingMax
    else -> effort.name.ifBlank { effort.id }
}

/**
 * Coordinates catalog loading, search, selection write, readback confirmation, retry, and
 * generation-safe cancellation for one [SessionActions] instance.
 *
 * Once [cancel] is called (sheet dismiss or `actions` rotation), the controller is permanently
 * retired: in-flight RPCs are cancelled and late completions never mutate state or fire callbacks.
 */
internal class ChatModelSheetController(
    private val gateway: ChatModelGateway,
    private val scope: CoroutineScope,
    private val shared: ChatModelCatalog? = null,
    private val initialSelection: ModelSelection? = null,
) {
    private val _state = MutableStateFlow(ChatModelSheetState())
    val state: StateFlow<ChatModelSheetState> = _state.asStateFlow()

    private var cancelled = false
    private var loadGeneration = 0
    private var selectGeneration = 0
    private var loadJob: Job? = null
    private var projectionJob: Job? = null
    private var selectJob: Job? = null
    private var shown: ChatModelCatalog.Snapshot? = null

    private fun accepts(snapshot: ChatModelCatalog.Snapshot?) =
        shared == null || (snapshot != null && shared.accepts(snapshot))

    private suspend fun observeCatalog(catalogs: ChatModelCatalog) {
        catalogs.state.collectLatest { snapshot ->
            if (cancelled) return@collectLatest
            projectionJob?.cancel()
            // A retry belongs to the exact catalog in which the user picked the route.
            // New credentials can reuse both the old model ID and its effort names.
            if (_state.value.pendingRetry != null) _state.update { it.copy(pendingRetry = null) }
            val previous = _state.value.phase as? ChatModelPhase.Ready
            val catalog = snapshot.catalog
            when {
                snapshot.loading -> if (previous == null || catalog == null) {
                    _state.update { it.copy(phase = ChatModelPhase.Loading) }
                }
                catalog == null -> _state.update { it.copy(phase = ChatModelPhase.Error(null)) }
                else -> if (catalogs.accepts(snapshot)) showCatalog(catalog, previous, snapshot)
            }
        }
    }

    private fun showCatalog(
        catalog: ModelCatalog,
        previous: ChatModelPhase.Ready? = null,
        snapshot: ChatModelCatalog.Snapshot? = null,
    ) {
        shown = snapshot
        val needsRead = catalog.groups.isNotEmpty() && _state.value.selecting == null &&
            (previous == null || previous.catalog.groups.isEmpty() || previous.projection != ChatModelPhase.Projection.Read)
        val phase = ChatModelPhase.Ready(
            catalog, if (previous == null) initialSelection else previous.currentSelection,
            if (needsRead) ChatModelPhase.Projection.Pending else ChatModelPhase.Projection.Read,
        )
        _state.update { it.copy(phase = phase) }
        if (!needsRead) return

        // session/projections only highlights the current model. A slow session must not
        // hide a valid catalog or undo an explicit choice made while the read was pending.
        val generation = selectGeneration
        projectionJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            val resolved = try {
                // Older hosts may omit nextModel. Keep the session hint if we have one.
                ChatModelPhase.Ready(catalog, gateway.readModelSelection() ?: phase.currentSelection)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                phase.copy(projection = ChatModelPhase.Projection.Failed)
            }
            if (!isActive || cancelled || generation != selectGeneration || !accepts(snapshot)) return@launch
            _state.update { it.copy(phase = resolved) }
        }
    }

    fun retryProjection() {
        val phase = _state.value.phase as? ChatModelPhase.Ready ?: return
        if (cancelled || !accepts(shown) || _state.value.selecting != null ||
            phase.projection != ChatModelPhase.Projection.Failed) return
        showCatalog(phase.catalog, phase, shown)
    }

    fun load() {
        if (cancelled) return
        if (shared != null) {
            if (loadJob == null) {
                shared.start()
                loadJob = scope.launch { observeCatalog(shared) }
            } else shared.retry()
            return
        }
        if (loadJob?.isActive == true) return
        projectionJob?.cancel()
        val gen = ++loadGeneration
        _state.update {
            it.copy(
                phase = ChatModelPhase.Loading,
                actionError = null,
                pendingRetry = null,
            )
        }
        loadJob = scope.launch {
            try {
                val catalog = gateway.listModels()
                if (cancelled || gen != loadGeneration) return@launch
                showCatalog(catalog)
            } catch (c: CancellationException) {
                throw c
            } catch (error: Throwable) {
                if (cancelled || gen != loadGeneration) return@launch
                _state.update {
                    it.copy(phase = ChatModelPhase.Error(error.message?.takeIf { m -> m.isNotBlank() }))
                }
            }
        }
    }

    fun updateQuery(query: String) {
        if (cancelled) return
        _state.update { it.copy(query = query) }
    }

    fun select(selection: ModelSelection, onConfirmed: (ModelSelection) -> Unit) {
        if (cancelled) return
        val snapshot = shown
        if (!accepts(snapshot)) return
        if (_state.value.selecting != null) return
        val catalog = (_state.value.phase as? ChatModelPhase.Ready)?.catalog ?: return
        val model = pickerGroups(catalog.groups).firstOrNull { it.id == selection.provider }
            ?.models?.firstOrNull { it.id == selection.model } ?: return
        if (selection.reasoningEffort != null && model.efforts.none { it.id == selection.reasoningEffort }) return
        val gen = ++selectGeneration
        projectionJob?.cancel()
        _state.update {
            it.copy(
                selecting = selection,
                actionError = null,
                pendingRetry = null,
            )
        }
        selectJob = scope.launch {
            try {
                if (!accepts(snapshot)) {
                    _state.update { it.copy(selecting = null) }
                    return@launch
                }
                val result = gateway.setModelResult(
                    provider = selection.provider,
                    model = selection.model,
                    reasoningEffort = selection.reasoningEffort,
                )
                if (cancelled || gen != selectGeneration) return@launch

                val defaultSaveFailed = when (result.defaultSave?.status) {
                    ModelDefaultSaveStatus.FAILED -> true
                    ModelDefaultSaveStatus.SAVED, ModelDefaultSaveStatus.SKIPPED -> false
                    ModelDefaultSaveStatus.UNKNOWN, null -> _state.value.defaultSaveFailed
                }

                val readback = gateway.readModelSelection()
                if (cancelled || gen != selectGeneration) return@launch

                when (val outcome = verifyModelReadback(result.selected, readback)) {
                    is ChatModelApplyOutcome.Confirmed -> {
                        _state.update { current ->
                            val ready = current.phase as? ChatModelPhase.Ready
                            current.copy(
                                phase = ready?.let { ChatModelPhase.Ready(it.catalog, outcome.selection) } ?: current.phase,
                                selecting = null,
                                actionError = null,
                                pendingRetry = null,
                                defaultSaveFailed = defaultSaveFailed,
                            )
                        }
                        if (!cancelled && gen == selectGeneration) {
                            onConfirmed(outcome.selection)
                        }
                    }
                    is ChatModelApplyOutcome.Mismatch -> {
                        _state.update { current ->
                            val ready = current.phase as? ChatModelPhase.Ready
                            current.copy(
                                phase = ready?.let { ChatModelPhase.Ready(it.catalog, outcome.actual) } ?: current.phase,
                                selecting = null,
                                actionError = "",
                                pendingRetry = selection.takeIf { accepts(snapshot) },
                                defaultSaveFailed = defaultSaveFailed,
                            )
                        }
                    }
                }
            } catch (c: CancellationException) {
                throw c
            } catch (error: Throwable) {
                if (cancelled || gen != selectGeneration) return@launch
                _state.update {
                    it.copy(
                        selecting = null,
                        actionError = error.message?.takeIf { m -> m.isNotBlank() } ?: "",
                        pendingRetry = selection.takeIf { accepts(snapshot) },
                    )
                }
            }
        }
    }

    fun retrySelection(onConfirmed: (ModelSelection) -> Unit) {
        val retry = _state.value.pendingRetry ?: return
        select(retry, onConfirmed)
    }

    fun dismissActionError() {
        if (cancelled) return
        _state.update { it.copy(actionError = null, pendingRetry = null) }
    }

    fun cancel() {
        if (cancelled) return
        cancelled = true
        loadGeneration += 1
        selectGeneration += 1
        loadJob?.cancel()
        projectionJob?.cancel()
        selectJob?.cancel()
        loadJob = null
        projectionJob = null
        selectJob = null
    }
}

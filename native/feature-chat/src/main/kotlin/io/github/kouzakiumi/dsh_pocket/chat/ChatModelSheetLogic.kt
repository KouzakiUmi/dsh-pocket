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
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionModelSnapshot
import io.github.kouzakiumi.dsh_pocket.core.protocol.readWhenReady
import io.github.kouzakiumi.dsh_pocket.nativeclient.ModelSelection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Narrow RPC seam over [SessionActions.directory] so sheet logic is JVM-testable. */
internal interface ChatModelGateway {
    val sessionId: String
    val liveModel: SessionModelSnapshot? get() = null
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
    override val liveModel get() = this@modelGateway.currentModel.value

    override suspend fun listModels(): ModelCatalog = readWhenReady({ true }) { directory.listModels() }

    override suspend fun readModelSelection(): ModelSelection? =
        readWhenReady({ true }) { directory.readModelSelection(sessionId) }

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

/** A non-empty model reported by the Host and the live snapshot preceding the RPC. */
class ChatModelReading(val selection: ModelSelection, val previous: SessionModelSnapshot?)

/** Loading state of the model catalog. */
sealed interface ChatModelPhase {
    data object Loading : ChatModelPhase
    data class Error(val failure: ModelRequestFailure?) : ChatModelPhase
    data class Ready(
        val catalog: ModelCatalog,
        val currentSelection: ModelSelection?,
        val projection: Projection = Projection.Read,
        /** A live clear must not turn the deployment default into a checked session override. */
        val explicitlyCleared: Boolean = false,
    ) : ChatModelPhase

    enum class Projection { Pending, Read, Failed }
}

/** A write can be retried only until the Host has returned its normalized selection. */
sealed interface ChatModelStep {
    val selection: ModelSelection
    class Write(override val selection: ModelSelection, val failure: ModelRequestFailure? = null) : ChatModelStep
    class Confirm(override val selection: ModelSelection, val acknowledged: Boolean) : ChatModelStep
}

/** Pure UI state for [ChatModelSheet]. */
data class ChatModelSheetState(
    val phase: ChatModelPhase = ChatModelPhase.Loading,
    val query: String = "",
    val selecting: ModelSelection? = null,
    /** Non-null when switching or readback verification failed; empty string means use default localized text. */
    val actionError: String? = null,
    val pendingRetry: ChatModelStep? = null,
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

/** Use the same short labels as model cards. Include IDs only for duplicates in this channel. */
fun modelSelectionLabel(group: ProviderGroup?, selection: ModelSelection): String {
    if (group == null || group.id != selection.provider) return shortModelName(selection.model)
    val model = group.models.firstOrNull { isSameModel(selection, it) } ?: return shortModelName(selection.model)
    val label = model.pickerLabel()
    val duplicate = group.models.any {
        it.provider == group.id && it.id != model.id && it.id.isNotBlank() && it.pickerLabel() == label
    }
    return if (duplicate) "$label (${model.id})" else label
}

private fun ModelInfo.pickerLabel() = shortModelName(name).trim().ifBlank { id }

/** In an overview a model can belong to several providers. Only resolve names in its own group. */
fun modelRouteLabel(selection: ModelSelection, catalog: ModelCatalog?): String {
    val groups = catalog?.groups.orEmpty()
    val group = groups.singleOrNull { it.id == selection.provider }
    // A partially unavailable SSH catalog can still name the provider of a saved session.
    val failures = catalog?.failures.orEmpty()
    val title = group?.name?.takeIf(String::isNotBlank)
        ?: failures.singleOrNull { it.provider == selection.provider }?.name
    val provider = title?.trim()?.takeIf(String::isNotBlank)?.let { name ->
        if (groups.any { it.id != selection.provider && it.name.trim() == name } ||
            failures.any { it.provider != selection.provider && it.name.trim() == name })
            "$name (${selection.provider})" else name
    } ?: selection.provider
    val model = if (group?.models?.any { isSameModel(selection, it) } == true)
        modelSelectionLabel(group, selection) else selection.model
    return listOf(provider, model).filter(String::isNotBlank).joinToString(" · ")
}

/** Match the two visible fields, never another channel, hidden provider keys or raw IDs. */
internal class PickerModelIndex(group: ProviderGroup) {
    class Entry(val model: ModelInfo) {
        val label = model.pickerLabel()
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
    private val confirmationTimeoutMillis: Long = 5_000L,
    private val onAccepted: (ChatModelReading) -> Unit = {},
    private val onReadSelection: (ChatModelReading) -> Unit = {},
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
    private val openingLive = gateway.liveModel
    private var observedLive = openingLive

    private fun accepts(snapshot: ChatModelCatalog.Snapshot?) =
        shared == null || (snapshot != null && shared.accepts(snapshot))

    /** Apply only fresh follow/control events, never the flow's initial replay over a newer RPC. */
    fun observeLiveModel(live: SessionModelSnapshot?) {
        if (cancelled || live == null || live === observedLive || live !== gateway.liveModel ||
            shared?.ownsLogin() == false) return
        observedLive = live
        _state.update { state ->
            val ready = state.phase as? ChatModelPhase.Ready ?: return@update state
            state.copy(phase = ready.copy(currentSelection = live.selection, projection = ChatModelPhase.Projection.Read,
                explicitlyCleared = live.selection == null))
        }
    }

    private suspend fun observeCatalog(catalogs: ChatModelCatalog) {
        catalogs.state.collectLatest { snapshot ->
            if (cancelled) return@collectLatest
            projectionJob?.cancel()
            // Only writes belong to an exact catalog. Saving a default can refresh that
            // catalog before the write returns. Confirmation still belongs to this login.
            if (_state.value.pendingRetry is ChatModelStep.Write || !catalogs.ownsLogin()) {
                dismissActionError()
            }
            val previous = _state.value.phase as? ChatModelPhase.Ready
            val catalog = snapshot.catalog
            when {
                !catalogs.ownsLogin() || snapshot.loading && catalog == null ->
                    _state.update { it.copy(phase = ChatModelPhase.Loading) }
                catalog == null -> _state.update { it.copy(phase = ChatModelPhase.Error(snapshot.failure)) }
                snapshot.loading || snapshot.failure != null -> {
                    // Reopening mid-refresh may be the first frame of this controller.
                    shown = snapshot
                    val cached = previous?.copy(catalog = catalog) ?: openingPhase(catalog)
                    _state.update { it.copy(phase = cached) }
                }
                else -> if (catalogs.accepts(snapshot)) showCatalog(catalog, previous, snapshot)
            }
        }
    }

    private fun openingPhase(catalog: ModelCatalog): ChatModelPhase.Ready {
        val live = gateway.liveModel
        val selection = if (live != null && live !== openingLive) live.selection else initialSelection ?: live?.selection
        return ChatModelPhase.Ready(catalog, selection, ChatModelPhase.Projection.Pending,
            explicitlyCleared = selection == null && live != null)
    }

    private fun showCatalog(
        catalog: ModelCatalog,
        previous: ChatModelPhase.Ready? = null,
        snapshot: ChatModelCatalog.Snapshot? = null,
    ) {
        shown = snapshot
        val confirming = _state.value.pendingRetry is ChatModelStep.Confirm
        val needsRead = !confirming && catalog.groups.isNotEmpty() && _state.value.selecting == null &&
            (previous == null || previous.catalog.groups.isEmpty() || previous.projection != ChatModelPhase.Projection.Read)
        val base = previous ?: if (confirming) ChatModelPhase.Ready(catalog, null) else openingPhase(catalog)
        val phase = base.copy(
            catalog = catalog,
            projection = when {
                needsRead -> ChatModelPhase.Projection.Pending
                previous != null -> previous.projection
                confirming -> ChatModelPhase.Projection.Failed
                else -> ChatModelPhase.Projection.Read
            },
        )
        _state.update { it.copy(phase = phase) }
        if (!needsRead) return

        // session/projections only highlights the current model. A slow session must not
        // hide a valid catalog or undo an explicit choice made while the read was pending.
        val generation = selectGeneration
        projectionJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            val before = gateway.liveModel
            observedLive = before
            var failed = false
            val read = try {
                gateway.readModelSelection()?.takeIf { it.provider.isNotBlank() && it.model.isNotBlank() }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                failed = true
                null
            }
            if (!isActive || cancelled || generation != selectGeneration || !accepts(snapshot)) return@launch
            val newer = gateway.liveModel?.takeIf { it !== before }
            val resolved = when {
                newer != null -> ChatModelPhase.Ready(catalog, newer.selection, explicitlyCleared = newer.selection == null)
                failed -> phase.copy(projection = ChatModelPhase.Projection.Failed)
                read != null -> ChatModelPhase.Ready(catalog, read)
                else -> phase.copy(projection = ChatModelPhase.Projection.Read)
            }
            _state.update { it.copy(phase = resolved) }
            // Neither the initial hint nor the catalog default is a Host observation.
            if (read != null && newer == null) onReadSelection(ChatModelReading(read, before))
        }
    }

    fun retryProjection() {
        val phase = _state.value.phase as? ChatModelPhase.Ready ?: return
        if (cancelled || !accepts(shown) || _state.value.selecting != null ||
            _state.value.pendingRetry is ChatModelStep.Confirm || phase.projection != ChatModelPhase.Projection.Failed) return
        showCatalog(phase.catalog, phase, shown)
    }

    fun load() {
        if (cancelled || _state.value.selecting != null) return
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
            if (it.pendingRetry is ChatModelStep.Confirm) it.copy(phase = ChatModelPhase.Loading)
            else it.copy(phase = ChatModelPhase.Loading, actionError = null, pendingRetry = null)
        }
        loadJob = scope.launch {
            try {
                val catalog = gateway.listModels()
                if (cancelled || gen != loadGeneration) return@launch
                showCatalog(catalog)
            } catch (c: CancellationException) {
                throw c
            } catch (error: Exception) {
                if (cancelled || gen != loadGeneration) return@launch
                _state.update {
                    it.copy(phase = ChatModelPhase.Error(modelRequestFailure(error)))
                }
            }
        }
    }

    fun updateQuery(query: String) {
        if (cancelled) return
        _state.update { it.copy(query = query) }
    }

    fun select(selection: ModelSelection, onConfirmed: (ModelSelection) -> Unit) {
        applyStep(ChatModelStep.Write(selection), onConfirmed)
    }

    fun retrySelection(
        displayed: ChatModelStep? = _state.value.pendingRetry,
        onConfirmed: (ModelSelection) -> Unit,
    ) {
        // A stale refresh button must never repeat a newer, failed write.
        if (displayed != null && displayed === _state.value.pendingRetry) applyStep(displayed, onConfirmed)
    }

    private fun applyStep(step: ChatModelStep, onConfirmed: (ModelSelection) -> Unit) {
        if (cancelled || _state.value.selecting != null) return
        val snapshot = shown
        val selection = step.selection
        if (step is ChatModelStep.Write) {
            if (!accepts(snapshot)) return
            val catalog = (_state.value.phase as? ChatModelPhase.Ready)?.catalog ?: return
            val model = pickerGroups(catalog.groups).firstOrNull { it.id == selection.provider }
                ?.models?.firstOrNull { it.id == selection.model } ?: return
            if (selection.reasoningEffort != null && model.efforts.none { it.id == selection.reasoningEffort }) return
        } else if (shared?.ownsLogin() == false || _state.value.phase is ChatModelPhase.Loading) return
        val gen = ++selectGeneration
        projectionJob?.cancel()
        _state.update { it.copy(selecting = selection, actionError = null, pendingRetry = null) }
        selectJob = scope.launch {
            fun current() = isActive && !cancelled && gen == selectGeneration && shared?.ownsLogin() != false
            try {
                if (!current() || step is ChatModelStep.Write && !accepts(snapshot)) return@launch
                val before = gateway.liveModel
                observedLive = before
                val confirmation = when (step) {
                    is ChatModelStep.Confirm -> step
                    is ChatModelStep.Write -> {
                        val result = try {
                            gateway.setModelResult(selection.provider, selection.model, selection.reasoningEffort)
                        } catch (cancel: CancellationException) {
                            throw cancel
                        } catch (error: Exception) {
                            if (current()) {
                                val retry = accepts(snapshot)
                                _state.update {
                                    it.copy(
                                        selecting = null,
                                        actionError = "",
                                        pendingRetry = if (retry) ChatModelStep.Write(selection, modelRequestFailure(error)) else null,
                                    )
                                }
                            }
                            return@launch
                        }
                        if (!current()) return@launch
                        // Keep the Host's normalized model, effort and independent default-save
                        // receipt even if the subsequent projection is slow or unavailable.
                        _state.update {
                            it.copy(selecting = result.selected, defaultSaveFailed = when (result.defaultSave?.status) {
                                ModelDefaultSaveStatus.FAILED -> true
                                ModelDefaultSaveStatus.SAVED, ModelDefaultSaveStatus.SKIPPED -> false
                                ModelDefaultSaveStatus.UNKNOWN, null -> it.defaultSaveFailed
                            })
                        }
                        // Only an explicit Host receipt can retire the first-send choice
                        // before confirmation. A read-only retry never repeats this step.
                        if (result.selectedReported) onAccepted(ChatModelReading(result.selected, before))
                        if (!current()) return@launch
                        ChatModelStep.Confirm(result.selected, result.selectedReported)
                    }
                }
                val outcome = readConfirmation(confirmation)
                if (!current()) return@launch
                // A different follow/control snapshot arrived while this read was in flight.
                // Do not pin its older answer over the newer choice or an explicit clear.
                val newer = gateway.liveModel?.takeIf { it !== before }
                val confirmed = (outcome as? ChatModelApplyOutcome.Confirmed)?.selection
                    ?.takeIf { newer == null || isSameSelection(newer.selection, it) }
                val actual = if (newer != null) newer.selection
                    else confirmed ?: (outcome as? ChatModelApplyOutcome.Mismatch)?.actual
                _state.update { state ->
                    val ready = state.phase as? ChatModelPhase.Ready
                    state.copy(
                        phase = ready?.copy(
                            currentSelection = actual,
                            explicitlyCleared = newer != null && actual == null,
                            projection = if (actual == null && newer == null) ChatModelPhase.Projection.Failed
                                else ChatModelPhase.Projection.Read,
                        ) ?: state.phase,
                        selecting = null,
                        actionError = if (confirmed == null) "" else null,
                        pendingRetry = if (confirmed == null) confirmation else null,
                    )
                }
                if (current()) {
                    if (confirmed != null) onConfirmed(confirmed)
                    else if (newer == null && outcome is ChatModelApplyOutcome.Mismatch) {
                        onReadSelection(ChatModelReading(outcome.actual, before))
                    }
                }
            } finally {
                if (!cancelled && gen == selectGeneration && _state.value.selecting != null) {
                    _state.update { it.copy(selecting = null) }
                }
            }
        }
    }

    private suspend fun readConfirmation(step: ChatModelStep.Confirm): ChatModelApplyOutcome? {
        // Bound the wait even if the carrier ignores cancellation. The read itself cannot
        // mutate state, so a late reply cannot undo a new choice after the timeout.
        val read = scope.async(start = CoroutineStart.UNDISPATCHED) {
            try {
                // A successful legacy command may omit "selected" and a projection may omit
                // "next". We must have at least one reported selection before confirming.
                val readback = gateway.readModelSelection()
                if (readback == null && !step.acknowledged) null
                else if (readback != null && (readback.provider.isBlank() || readback.model.isBlank())) null
                else verifyModelReadback(step.selection, readback)
            } catch (_: TimeoutCancellationException) {
                null
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                null
            }
        }
        return try {
            withTimeoutOrNull(confirmationTimeoutMillis) { read.await() }
        } finally {
            read.cancel()
        }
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

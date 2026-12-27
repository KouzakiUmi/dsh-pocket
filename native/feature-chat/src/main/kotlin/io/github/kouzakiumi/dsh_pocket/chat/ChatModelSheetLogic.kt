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
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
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
    ) : ChatModelPhase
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

/** Multi-token case-insensitive AND filter across provider and model fields. */
internal fun filterModelGroups(groups: List<ProviderGroup>, query: String): List<ProviderGroup> {
    val tokens = query.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
    if (tokens.isEmpty()) return groups.filter { it.models.isNotEmpty() }
    return groups.mapNotNull { group ->
        val matches = group.models.filter { model ->
            val haystack = buildString {
                append(group.id).append(' ')
                append(group.name).append(' ')
                append(model.provider).append(' ')
                append(model.id).append(' ')
                append(model.name).append(' ')
                if (model.description != null) append(model.description)
            }.lowercase()
            tokens.all { token -> haystack.contains(token) }
        }
        if (matches.isEmpty()) null else group.copy(models = matches)
    }
}

/** Picks the effort to send when selecting [model] directly from its row. */
internal fun defaultEffortForModel(
    model: ModelInfo,
    currentSelection: ModelSelection?,
): String? {
    if (model.efforts.isEmpty()) return null
    if (isSameModel(currentSelection, model)) {
        val existing = currentSelection?.reasoningEffort
        if (existing != null && model.efforts.any { it.id == existing }) {
            return existing
        }
    }
    val preferred = model.defaultEffort
    if (preferred != null && model.efforts.any { it.id == preferred }) {
        return preferred
    }
    return model.efforts.first().id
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
) {
    private val _state = MutableStateFlow(ChatModelSheetState())
    val state: StateFlow<ChatModelSheetState> = _state.asStateFlow()

    private var cancelled = false
    private var loadGeneration = 0
    private var selectGeneration = 0
    private var loadJob: Job? = null
    private var selectJob: Job? = null

    fun load() {
        if (cancelled) return
        loadJob?.cancel()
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
                val current = try {
                    gateway.readModelSelection()
                } catch (c: CancellationException) {
                    throw c
                } catch (_: Throwable) {
                    null
                }
                if (cancelled || gen != loadGeneration) return@launch
                _state.update {
                    it.copy(phase = ChatModelPhase.Ready(catalog, current))
                }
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
        if (_state.value.selecting != null) return
        if (_state.value.phase !is ChatModelPhase.Ready) return
        val gen = ++selectGeneration
        _state.update {
            it.copy(
                selecting = selection,
                actionError = null,
                pendingRetry = null,
            )
        }
        selectJob = scope.launch {
            try {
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
                                phase = ready?.copy(currentSelection = outcome.selection) ?: current.phase,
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
                                phase = ready?.copy(currentSelection = outcome.actual) ?: current.phase,
                                selecting = null,
                                actionError = "",
                                pendingRetry = selection,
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
                        pendingRetry = selection,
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
        selectJob?.cancel()
        loadJob = null
        selectJob = null
    }
}

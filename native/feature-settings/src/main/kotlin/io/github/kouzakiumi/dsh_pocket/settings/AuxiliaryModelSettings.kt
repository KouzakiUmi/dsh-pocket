package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*

private const val SHARED = "auxiliary-model"
private const val EFFORT = "reasoningEffort"

internal fun auxiliaryEdits(level: Boolean, choice: JsonElement?): List<EngineChange> =
    if (level) listOf(EngineChange(EFFORT, choice))
    else listOf(EngineChange("model", checkNotNull(choice)), EngineChange(EFFORT, null))

private data class AuxiliaryView(val api: EngineSettingsApi, val catalog: ModelCatalog, val settings: EngineSnapshot)

/** Owned by one provider page and grant. Reads can stop immediately, but after dispatch
 * the directory still owns the confirmation, even if the user has closed the editor. */
internal class AuxiliarySave(private val scope: CoroutineScope) {
    var saving by mutableStateOf<String?>(null)
        private set
    var problem by mutableStateOf<String?>(null)
    private var job: Job? = null
    private var dispatched = false

    fun start(ns: String, block: suspend (() -> Unit) -> Unit) {
        if (job != null) return
        saving = ns
        problem = null
        dispatched = false
        val work = scope.launch(start = CoroutineStart.LAZY) {
            try {
                block { dispatched = true }
            } finally {
                if (job === coroutineContext[Job]) {
                    saving = null
                    job = null
                }
            }
        }
        job = work
        work.start()
    }

    fun leave() {
        if (!dispatched) close()
    }

    fun close() {
        job?.cancel()
        job = null
        saving = null
    }
}

private fun ModelCatalog.routeFor(target: JsonElement): EngineRoute? {
    if (target is JsonObject) return target.subagentRoute()
    val selection = when (target) {
        JsonPrimitive("primary") -> defaultSelection
        JsonPrimitive("automatic") -> if (auxiliaryUsesPrimary) defaultSelection else auxiliaryAutomatic
        else -> null
    }
    return selection?.let { EngineRoute(it.provider, it.model) }
}

private fun AuxiliaryView.checkSelection(fresh: ModelCatalog, ns: String, level: Boolean, value: JsonElement?) {
    val task = catalog.auxiliarySlots?.singleOrNull { it.settingsNs == ns }
    val slots = fresh.auxiliarySlots ?: engineFailure(EngineIssue.Conflict)
    if (task != null && slots.none {
            it.settingsNs == ns && it.defaultModel == task.defaultModel &&
                it.defaultEffort == task.defaultEffort && it.notice == task.notice
        }) engineFailure(EngineIssue.Conflict)
    // A temporary failure or label change at an unrelated provider must not lock a valid choice.
    if (!level) {
        if (value !is JsonObject) return
        val route = value.subagentRoute() ?: invalidEngine()
        if (fresh.models.count { it.provider == route.provider && it.id == route.model } != 1)
            engineFailure(EngineIssue.UnavailableModel)
        return
    }
    if (value == null) return
    val preference = settings.sections[ns]?.get("model")?.value ?: JsonPrimitive(task?.defaultModel ?: "automatic")
    val target = if (preference == JsonPrimitive("auxiliary"))
        settings.sections[SHARED]?.get("model")?.value ?: JsonPrimitive("automatic") else preference
    val route = fresh.routeFor(target) ?: engineFailure(EngineIssue.UnavailableModel)
    if (route != catalog.routeFor(target)) engineFailure(EngineIssue.Conflict)
    val model = fresh.models.singleOrNull { it.provider == route.provider && it.id == route.model }
    if (model?.efforts?.any { JsonPrimitive(it.id) == value } != true) engineFailure(EngineIssue.UnavailableModel)
}

private suspend fun loadAuxiliary(carrier: DshCarrier, locale: String, current: () -> Boolean): AuxiliaryView {
    val catalog = readWhenReady(current) {
        SessionDirectory.from(carrier) {
            if (!current()) engineFailure(EngineIssue.Host)
        }.listModels()
    }
    val slots = catalog.auxiliarySlots ?: engineFailure(EngineIssue.Malformed)
    val api = EngineSettingsApi(carrier, locale, scoped = slots.map { it.settingsNs }.toSet() + SHARED, current = current)
    val settings = api.load()
    if (SHARED !in settings.sections) engineFailure(EngineIssue.Malformed)
    return AuxiliaryView(api, catalog, settings)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AuxiliaryModelSettings(
    carrier: DshCarrier, s: L10n, save: AuxiliarySave, current: () -> Boolean, back: () -> Unit, changed: () -> Unit,
) {
    val owns by rememberUpdatedState(current)
    var reload by remember { mutableIntStateOf(0) }
    var view by remember { mutableStateOf<AuxiliaryView?>(null) }
    val saving = save.saving
    var error by remember { mutableStateOf<String?>(null) }
    var expanded by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    LaunchedEffect(carrier, reload) {
        try {
            error = null
            save.problem = null
            view = loadAuxiliary(carrier, s.locale.tag) { owns() }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (failure: EngineFailure) {
            error = s.engineProblem(failure.issue)
        } catch (_: Exception) {
            error = s.engineSettingsReadFailed
        }
    }

    fun refresh() {
        if (saving == null && owns()) {
            view = null
            expanded = null
            error = null
            reload++
        }
    }
    fun choose(shown: AuxiliaryView, key: Pair<String, Boolean>, value: JsonElement?, selected: JsonElement?) {
        if (expanded != key || !owns() || view !== shown || save.saving != null) return
        expanded = null
        if (value == selected) return
        val (ns, level) = key
        save.start(ns) { onMutating ->
            try {
                val fresh = shown.api.models()
                shown.checkSelection(fresh, ns, level, value)
                val after = shown.api.save(shown.settings, ns, auxiliaryEdits(level, value), onMutating)
                if (!owns()) return@start
                view = shown.copy(catalog = fresh, settings = after)
                changed()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: EngineFailure) {
                currentCoroutineContext().ensureActive()
                if (owns()) save.problem = when (failure.issue) {
                    EngineIssue.Conflict, EngineIssue.Unconfirmed -> s.engineNewChatDefaultsUnconfirmed
                    else -> s.engineProblem(failure.issue)
                }
            } catch (_: Exception) {
                currentCoroutineContext().ensureActive()
                if (owns()) save.problem = s.commonSaveFailed
            }
        }
    }
    if (view != null && save.problem != null) {
        AlertDialog(onDismissRequest = ::refresh, title = { Text(s.commonSaveFailed) },
            text = { Text(save.problem.orEmpty()) },
            confirmButton = { TextButton(::refresh) { Text(s.engineAccountRefresh) } })
    }
    DshSettingsScaffold(title = s.auxiliaryModels, onNavigateBack = back,
        backContentDescription = s.commonBack,
        modifier = Modifier.testTag("provider-auxiliary-settings")) {
        if (view == null) item {
            if (error == null) LinearProgressIndicator()
            else DshSettingsRow(s.commonRetry, subtitle = error, onClick = ::refresh)
        }
        val shown = view ?: return@DshSettingsScaffold
        val catalog = shown.catalog
        val settings = shown.settings
        val shared = settings.sections.getValue(SHARED)
        val automatic = JsonPrimitive("automatic")
        val primary = JsonPrimitive("primary")
        val inherit = JsonPrimitive("auxiliary")
        val tasks = listOf<AuxiliaryModelTask?>(null) + catalog.auxiliarySlots.orEmpty()
        for (task in tasks) {
            val ns = task?.settingsNs ?: SHARED
            val section = settings.sections[ns] ?: continue
            val title = if (task == null) s.commonDefault else
                LocalizedPluginText.fromJson(task.label)?.resolve(s.locale.tag) ?: task.id
            val notice = when (task?.notice) {
                "history" -> s.auxiliaryHistory
                "fullAccess" -> s.auxiliaryAccess
                "sessionLog" -> s.titleProviderNotice
                else -> null
            }
            val saved = section["model"]?.value ?: JsonPrimitive(task?.defaultModel ?: "automatic")
            val target = if (saved == inherit) shared["model"]?.value ?: automatic else saved
            val route = catalog.routeFor(target)
            val model = catalog.models.singleOrNull { route != null && it.provider == route.provider && it.id == route.model }
            val efforts = model?.efforts.orEmpty()
            val inherited = when {
                task?.defaultEffort == "lowest" -> efforts.firstOrNull()?.name
                saved == inherit -> efforts.firstOrNull { JsonPrimitive(it.id) == shared[EFFORT]?.value }?.name
                else -> null
            }
            val picked = section[EFFORT]?.value?.takeUnless { it is JsonNull }
            val field = section["model"]
            val effort = section[EFFORT]
            val editable = effort != null && shown.api.writable(settings, section, effort)
            val modelEditable = editable && field != null && shown.api.writable(settings, section, field)
            val policies: List<Pair<JsonElement?, String>> = if (task == null)
                listOf(automatic to s.auxiliaryAutomatic)
            else listOf(inherit to s.auxiliaryShared, primary to s.auxiliaryPrimary)
            val policy = policies.firstOrNull { it.first == saved }?.second
            val exact = (saved as? JsonObject)?.let { listOfNotNull(it.engineText("provider"), it.engineText("model")).joinToString(" / ") }
            val group = catalog.groups.firstOrNull { it.id == model?.provider }
            val problem = when {
                section.locked -> s.engineFieldLocked
                !modelEditable -> s.engineSettingsReadOnly
                else -> null
            }
            val levels: List<Pair<JsonElement?, String>> = listOf(null to listOfNotNull(s.commonDefault, inherited).joinToString(" · ")) +
                efforts.map { JsonPrimitive(it.id) to it.name }
            val showEffort = efforts.isNotEmpty() || picked != null
            item(ns) {
                DshSettingsSection(title = title, footer = problem) {
                    if (notice != null) Text(notice, Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                    val enabled = saving == null && error == null && save.problem == null
                    val routeKey = ns to false
                    val levelKey = ns to true
                    DshSettingsRow(
                        policy ?: model?.name ?: exact ?: s.engineNewChatDefaultsSelectionUnavailable,
                        subtitle = when {
                            policy != null -> model?.name
                            model == null -> s.engineNewChatDefaultsSelectionUnavailable
                            else -> group?.let { catalog.providerLabel(it) } ?: model.provider
                        },
                        modifier = Modifier.testTag("auxiliary-$ns-false"), enabled = enabled && modelEditable,
                        onClick = { expanded = routeKey },
                    )
                    if (showEffort) {
                        val level = levels.firstOrNull { it.first == picked }?.second
                        DshSettingsRow(s.engineFieldReasoningEffort,
                            subtitle = level ?: listOfNotNull((picked as? JsonPrimitive)?.content,
                                s.engineNewChatDefaultsSelectionUnavailable).joinToString(" · "),
                            modifier = Modifier.testTag("auxiliary-$ns-true"), enabled = enabled && editable,
                            onClick = { expanded = levelKey })
                    }
                    if (saving == ns) LinearProgressIndicator()
                    if (expanded == routeKey) {
                        EngineRoutePicker(s, title, catalog, saved, policies, { expanded = null }) {
                            choose(shown, routeKey, it, saved)
                        }
                    } else if (expanded == levelKey) {
                        DshBottomSheet({ expanded = null }, title = s.engineFieldReasoningEffort, subtitle = title) {
                            LazyColumn {
                                itemsIndexed(levels) { index, (value, name) ->
                                    EngineChoiceRow(name, null, value == picked, "engine-effort-$index") {
                                        choose(shown, levelKey, value, picked)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

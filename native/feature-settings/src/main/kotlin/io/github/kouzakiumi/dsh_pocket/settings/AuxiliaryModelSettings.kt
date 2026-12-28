package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*

private const val SHARED = "auxiliary-model"
private const val EFFORT = "reasoningEffort"

internal fun auxiliaryEdits(level: Boolean, choice: JsonElement?): List<EngineChange> =
    if (level) listOf(EngineChange(EFFORT, choice))
    else listOf(EngineChange("model", checkNotNull(choice)), EngineChange(EFFORT, null))

private data class AuxiliaryView(val api: EngineSettingsApi, val catalog: ModelCatalog, val settings: EngineSnapshot)

@Composable
internal fun AuxiliaryModelSettings(
    carrier: DshCarrier, s: L10n, current: () -> Boolean, back: () -> Unit, changed: () -> Unit,
) {
    val owns by rememberUpdatedState(current)
    val scope = rememberCoroutineScope()
    var reload by remember { mutableIntStateOf(0) }
    var view by remember { mutableStateOf<AuxiliaryView?>(null) }
    var busy by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var expanded by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    LaunchedEffect(reload) {
        try {
            busy = true
            error = null
            check(owns())
            val catalog = SessionDirectory.from(carrier).listModels()
            val slots = checkNotNull(catalog.auxiliarySlots)
            val api = EngineSettingsApi(carrier, s.locale.tag, scoped = slots.map { it.settingsNs }.toSet() + SHARED) { owns() }
            val snapshot = api.load()
            check(SHARED in snapshot.sections)
            view = AuxiliaryView(api, catalog, snapshot)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            error = s.engineSettingsReadFailed
        } finally {
            busy = false
        }
    }

    DshSettingsScaffold(title = s.auxiliaryModels, onNavigateBack = back, backContentDescription = s.commonBack,
        modifier = Modifier.testTag("provider-auxiliary-settings")) {
        if (busy) item { LinearProgressIndicator() }
        if (error != null) item {
            DshSettingsRow(s.commonRetry, subtitle = error, onClick = {
                if (!busy && owns()) { view = null; expanded = null; reload++ }
            })
        }
        val shown = view ?: return@DshSettingsScaffold
        val catalog = shown.catalog
        val settings = shown.settings
        val shared = settings.sections.getValue(SHARED)
        val automatic = JsonPrimitive("automatic")
        val primary = JsonPrimitive("primary")
        val inherit = JsonPrimitive("auxiliary")
        val routes = catalog.groups.flatMap { group -> group.models.map { model ->
            buildJsonObject { put("provider", group.id); put("model", model.id) } to (model.name + " · " + group.name)
        } }
        val tasks = listOf<AuxiliaryModelTask?>(null) + catalog.auxiliarySlots.orEmpty()
        for (task in tasks) {
            val ns = task?.settingsNs ?: SHARED
            val section = settings.sections[ns] ?: continue
            val title = if (task == null) s.commonDefault else
                LocalizedPluginText.fromJson(task.label)?.resolve(s.locale.tag) ?: task.id
            val notice = when (task?.notice) {
                "history" -> s.auxiliaryHistory
                "fullAccess" -> s.auxiliaryAccess
                "sessionLog" -> s.auxiliarySessionLog
                else -> null
            }
            val saved = section["model"]?.value ?: JsonPrimitive(task?.defaultModel ?: "automatic")
            val target = if (saved == inherit) shared["model"]?.value ?: automatic else saved
            val route = when (target) {
                primary -> catalog.defaultSelection
                automatic -> if (catalog.auxiliaryUsesPrimary) catalog.defaultSelection else catalog.auxiliaryAutomatic
                else -> null
            }
            val model = catalog.models.singleOrNull {
                if (route != null) it.provider == route.provider && it.id == route.model
                else target is JsonObject && target["provider"] == JsonPrimitive(it.provider) &&
                    target["model"] == JsonPrimitive(it.id)
            }
            val efforts = model?.efforts.orEmpty()
            val inherited = when {
                task?.defaultEffort == "lowest" -> efforts.firstOrNull()?.name
                saved == inherit -> efforts.firstOrNull { JsonPrimitive(it.id) == shared[EFFORT]?.value }?.name
                else -> null
            }
            val picked = section[EFFORT]?.value?.takeUnless { it is JsonNull }
            val editable = section[EFFORT]?.let { shown.api.writable(settings, section, it) } == true
            item(ns) { DshSettingsSection(title = title) {
                if (notice != null) DshSettingsRow(notice)
                for (level in listOf(false, true)) {
                    if (level && efforts.isEmpty() && picked == null) continue
                    val choices: List<Pair<JsonElement?, String>> = if (level) {
                        listOf(null to listOfNotNull(s.commonDefault, inherited).joinToString(" · ")) +
                            efforts.map { JsonPrimitive(it.id) to it.name }
                    } else if (task == null) listOf(automatic to s.auxiliaryAutomatic) + routes
                    else listOf(inherit to s.auxiliaryShared, primary to s.auxiliaryPrimary) + routes
                    val selected = if (level) picked else saved
                    val text = choices.firstOrNull { it.first == selected }?.second ?: s.engineNewChatDefaultsSelectionUnavailable
                    val key = ns to level
                    val enabled = editable && (level || section["model"]?.let {
                        shown.api.writable(settings, section, it)
                    } == true) && !busy && error == null
                    DshSettingsRow(if (level) s.engineFieldReasoningEffort else text,
                        subtitle = if (level) text else model?.name?.takeIf { saved is JsonPrimitive },
                        modifier = Modifier.testTag("auxiliary-$ns-$level"), enabled = enabled,
                        onClick = { expanded = if (expanded == key) null else key })
                    if (expanded == key) for ((value, label) in choices) {
                        DshSettingsRow(label, enabled = enabled && value != selected, onClick = {
                            if (enabled && value != selected && expanded == key && owns() && view === shown && !busy) {
                                expanded = null
                                busy = true
                                scope.launch {
                                    try {
                                        check(shown.api.models() == catalog)
                                        val after = shown.api.save(settings, ns, auxiliaryEdits(level, value))
                                        view = shown.copy(settings = after)
                                        changed()
                                    } catch (cancel: CancellationException) {
                                        throw cancel
                                    } catch (_: Exception) {
                                        error = s.commonSaveFailed
                                    } finally {
                                        busy = false
                                    }
                                }
                            }
                        })
                    }
                }
            } }
        }
    }
}

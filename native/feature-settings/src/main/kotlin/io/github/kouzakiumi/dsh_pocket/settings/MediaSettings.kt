package io.github.kouzakiumi.dsh_pocket.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import kotlinx.serialization.json.*

@Composable
fun MediaSettings(
    carrier: DshCarrier, strings: L10n, onBack: () -> Unit, current: () -> Boolean, onPlugins: () -> Unit,
) {
    key(EngineOwner(carrier), strings.locale) {
        val scope = rememberCoroutineScope()
        val live by rememberUpdatedState(current)
        val state = remember {
            EngineScreen(EngineSettingsApi(carrier, strings.locale.tag, mediaOnly = true) { live() }, scope, null)
        }
        DisposableEffect(state) { onDispose { state.api.retire() } }
        LaunchedEffect(state) { state.load() }
        val data = state.snapshot
        val plugins = remember(data) { data?.mediaPlugins().orEmpty() }
        val models = remember(plugins) { generationModels(plugins) }
        val all = remember(plugins) { plugins.flatMap { it.services } }
        val back = { state.back(onBack) }
        BackHandler(onBack = back)
        DshSettingsScaffold(
            title = strings.mediaSettingsTitle, onNavigateBack = back, backContentDescription = strings.commonBack,
            actions = { TextButton(state::load, enabled = !state.busy) { Text(strings.pluginsRefresh) } },
            bottomBar = { EngineNotice(strings, state) },
        ) {
            if (data == null) {
                if (state.busy) item { DshSettingsSection { DshSettingsRow(strings.stateLoading) } }
            } else {
                for (plugin in plugins) item(plugin.ns) {
                    MediaGroup(strings, state, data, plugin, all, models.filter { it.ns == plugin.ns })
                }
                item {
                    DshSettingsSection {
                        DshSettingsRow(strings.pluginsMarketTitle, enabled = !state.busy,
                            subtitle = if (plugins.isEmpty()) strings.mediaInstallBody else null,
                            onClick = { if (live()) onPlugins() })
                    }
                }
            }
        }
        state.edit?.let { edit ->
            val field = edit.field
            val consumers = plugins.flatMap { plugin ->
                plugin.services.filter { it.keyRef == field.credential }.map { "${plugin.ns}/${it.id} · ${it.origin ?: strings.mediaConfigKeyUnknown}" }
            }
            EngineEditor(strings, edit, state.busy, state.problem, local = false,
                configured = data?.configured(field) == true,
                canClear = state.api.writable(edit.snapshot, edit.section, field, clear = true),
                labelOverride = strings.mediaLabel(field.name),
                secretNote = "${field.credential}\n${strings.mediaConfigConsumers(consumers.joinToString(", "))}\n${strings.mediaConfigKeyNote}",
                onDismiss = { state.edit = null; state.problem = null }, onSubmit = { state.submit(edit, it) })
        }
    }
}

private fun L10n.mediaLabel(name: String) = when (name) {
    "apiKey" -> mediaSettingsApiKey
    "dailyCny" -> mediaSettingsDailyBudget
    "unknownPriceHoldCny" -> mediaSettingsUnknownPriceHold
    "maxImages" -> mediaSettingsMaxImages
    "maxImageBytes" -> mediaSettingsMaxImageBytes
    "maxResponseBytes" -> mediaSettingsMaxResponseBytes
    "maxTotalImageBytes" -> mediaSettingsMaxTotalImageBytes
    "maxVideoBytes" -> mediaSettingsMaxVideoBytes
    else -> null
}

@Composable
private fun MediaGroup(
    s: L10n, state: EngineScreen, data: EngineSnapshot, plugin: MediaPlugin, all: List<MediaService>, options: List<GenerationModel>,
) {
    val section = plugin.section
    val services = section["services"]
    val editable = services != null && state.canEdit(data, section, services)
    val models = remember(plugin) { plugin.catalogModels() }
    val presets = remember(plugin) { plugin.presets(all, models.orEmpty(), !s.locale.tag.startsWith("zh")) }
    var editing by remember(plugin) { mutableStateOf<MediaService?>(null) }
    val catalogNote = when {
        services?.spec?.mediaCatalog == null -> s.mediaSettingsCatalogMissing
        models == null -> s.mediaSettingsCatalogBroken
        models.isEmpty() -> s.mediaSettingsCatalogEmpty
        else -> null
    }
    val note = when {
        section.locked || section.ns in state.denied -> s.engineFieldLocked
        !data.writable || !section.canWrite || services == null || !services.editable -> s.engineSettingsReadOnly
        catalogNote != null -> catalogNote
        plugin.services.isEmpty() -> s.mediaSettingsNoServices
        else -> null
    }
    DshSettingsSection(title = "${s.mediaSettingsServices} · ${plugin.ns}", footer = note) {
        for (service in plugin.services) {
            val unique = plugin.services.count { it.id == service.id } == 1
            val summary = service.models.joinToString(" · ") { models?.get(it)?.engineText("label") ?: it }
            DshSettingsRow(service.title, subtitle = "${service.id} · ${summary.ifBlank { s.mediaSettingsNoModels }}",
                enabled = unique && !state.busy, onClick = { editing = service },
                trailing = {
                    DshSwitch(service.enabled, enabled = editable && unique && service.origin != null && service.keyRef.isNotEmpty(),
                        onCheckedChange = { state.change(data, section, listOf(plugin.save(service.copy(enabled = it)))) })
                })
            val field = section.find(service.keyPath)
            val status = data.credentials[service.keyRef]
            val message = when {
                !service.keyRef.startsWith("DSH_MEDIA_") -> s.mediaSettingsKeyExternal
                status == null -> s.mediaConfigKeyUnknown
                status.environment -> s.engineFieldFromEnvironment
                service.configured -> s.mediaConfigKeySaved
                else -> s.mediaSettingsKeyMissing
            }
            DshSettingsRow(s.mediaSettingsApiKey, subtitle = "${service.keyRef} · $message",
                enabled = unique && field != null && state.canEdit(data, section, field),
                onClick = { if (field != null) state.edit = EngineEdit(data, section, field) })
            DshSettingsDivider()
        }
        val hint = when {
            plugin.full -> s.mediaSettingsServiceLimit(MEDIA_SERVICE_LIMIT.toLong())
            presets.isEmpty() -> s.mediaSettingsNoPresets
            else -> s.mediaSettingsAddServiceHint
        }
        MediaChoices(s.mediaSettingsAddService, hint, editable, presets,
            { "${it.title} · ${it.profile}" }) { editing = it }
    }
    section["defaults"]?.let { defaults ->
        Spacer(Modifier.height(DshSpace.lg))
        val kinds = "imageServiceId" in defaults.spec.members
        val prefixes = if (kinds) listOf("image", "video", "") else listOf("")
        DshSettingsSection(title = s.mediaSettingsDefaults,
            footer = if (kinds) s.mediaSettingsDefaultsFooter else s.mediaSettingsDefaultFooterLegacy) {
            for (prefix in prefixes) {
                val (sid, mid) = mediaPair(prefix)
                val service = plugin.defaults.engineText(sid).orEmpty()
                val model = plugin.defaults.engineText(mid).orEmpty()
                if (prefix.isEmpty() && kinds && service.isEmpty() && model.isEmpty()) continue
                if (sid !in defaults.spec.members || mid !in defaults.spec.members) continue
                val choices = options.filter { prefix.isEmpty() || it.video == (prefix == "video") }
                val title = when (prefix) {
                    "image" -> s.mediaKindImage
                    "video" -> s.mediaKindVideo
                    else -> if (kinds) s.mediaSettingsLegacyDefault else s.mediaSettingsDefaultModel
                }
                val selected = choices.find { it.id == model && it.service == service }
                val summary = selected?.let { "${it.name} · $service" }
                    ?: if (model.isNotEmpty() || service.isNotEmpty()) s.mediaSettingsLegacyDefaultStale else s.engineFieldAuto
                MediaChoices(title, summary, state.canEdit(data, section, defaults) && (models?.isNotEmpty() == true),
                    listOf<GenerationModel?>(null) + choices, { it?.let { m -> "${m.name} · ${m.service}" } ?: s.engineFieldAuto }) { next ->
                    val value = JsonObject(plugin.defaults + mapOf(sid to JsonPrimitive(next?.service.orEmpty()),
                        mid to JsonPrimitive(next?.id.orEmpty())))
                    state.change(data, section, listOf(EngineChange("defaults", value)))
                }
            }
        }
    }
    for (group in listOf("budget", "limits")) {
        val fields = section.fields.filter { it.group == group && s.mediaLabel(it.name) != null }
        if (fields.isNotEmpty()) {
            Spacer(Modifier.height(DshSpace.lg))
            DshSettingsSection(title = if (group == "budget") s.mediaSettingsBudget else s.mediaSettingsLimits) {
                for (field in fields) DshSettingsRow(s.mediaLabel(field.name).orEmpty(), value = s.engineValue(field),
                    enabled = state.canEdit(data, section, field), onClick = { state.edit = EngineEdit(data, section, field) })
            }
        }
    }
    editing?.let { service ->
        MediaServiceForm(s, service, plugin.services.find { it.id == service.id }, models.orEmpty(), all, editable,
            plugin.catalog, catalogNote,
            dismiss = { editing = null }, submit = { next ->
                editing = null
                state.change(data, section, if (next == null) plugin.delete(service.id) else listOf(plugin.save(next)))
            })
    }
}

@Composable
private fun <T> MediaChoices(
    title: String, subtitle: String, enabled: Boolean, values: List<T>, label: (T) -> String, choose: (T) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        DshSettingsRow(title, subtitle = subtitle, enabled = enabled && values.isNotEmpty(), onClick = { expanded = true })
        DropdownMenu(expanded, { expanded = false }) {
            values.forEach { value ->
                DropdownMenuItem(text = { Text(label(value)) }, onClick = { expanded = false; choose(value) })
            }
        }
    }
}

@Composable
private fun MediaServiceForm(
    s: L10n, initial: MediaService, previous: MediaService?, models: Map<String, JsonObject>, all: List<MediaService>,
    editable: Boolean, catalog: JsonObject, catalogNote: String?, dismiss: () -> Unit, submit: (MediaService?) -> Unit,
) {
    var row by remember(initial) { mutableStateOf(initial) }
    var checking by remember(initial) { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var targets by remember { mutableStateOf(emptyList<String>()) }
    val invalid = when {
        row.origin == null -> s.mediaConfigUrlInvalid
        !mediaReference.matches(row.keyRef) -> s.mediaSettingsKeyRefInvalid
        row.models.isEmpty() -> s.mediaSettingsModelKeepOne
        row.provider.isBlank() || row.provider.length > 80 || row.provider.any(Char::isISOControl) -> s.stateSettingsInvalidValue
        else -> null
    }
    AlertDialog(
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        onDismissRequest = dismiss,
        title = { Text(if (previous == null) s.mediaSettingsAddService else initial.title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("${row.id} · ${row.profile}")
                OutlinedTextField(row.provider, { row = row.copy(provider = it) }, singleLine = true,
                    enabled = editable, label = { Text(s.mediaSettingsProvider) })
                OutlinedTextField(row.baseUrl, { row = row.copy(baseUrl = it.trim()) }, singleLine = true,
                    enabled = editable, label = { Text(s.mediaSettingsBaseUrl) })
                Text(s.mediaConfigUrlHint, style = MaterialTheme.typography.bodySmall)
                Text(s.mediaConfigPreview)
                val preview = row.requestPreview(catalog)
                SelectionContainer { Text(if (preview == null) s.mediaConfigPreviewUnavailable else "POST $preview") }
                Text(s.mediaConfigPreviewNote, style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(row.keyRef, { row = row.copy(keyRef = it.trim()) }, singleLine = true,
                    enabled = editable, label = { Text(s.mediaSettingsKeyRef) })
                val donors = all.filter { it !== previous && it.provider == row.provider && it.keyRef.isNotBlank() }
                    .distinctBy { it.keyRef }
                if (donors.isNotEmpty()) MediaChoices(s.mediaSettingsReuseKey, s.mediaSettingsReuseKeyHint, editable,
                    donors, { "${it.title} · ${it.keyRef}" }) { row = row.copy(keyRef = it.keyRef) }
                if (row.profile == "openai-compatible") {
                    MediaChoices(s.mediaSettingsResponseFormat, row.responseFormat.ifEmpty { s.mediaSettingsResponseFormatAuto },
                        editable, listOf("", "url", "b64_json"), { it.ifEmpty { s.mediaSettingsResponseFormatAuto } }) {
                        row = row.copy(responseFormat = it)
                    }
                }
                Text(s.mediaSettingsModels)
                val matching = models.filterValues { it.acceptsProfile(row.profile) }
                for (id in matching.keys + row.models) {
                    val on = id in row.models
                    val model = matching[id]
                    DshSettingsSwitchRow(model?.engineText("label") ?: id, on,
                        subtitle = if (model == null) s.mediaSettingsModelMissing else id,
                        enabled = editable && if (on) row.models.size > 1 else row.models.size < 16,
                        onCheckedChange = { row = row.copy(models = if (it) row.models + id else row.models - id) })
                }
                if (invalid != null) Text(invalid, color = MaterialTheme.colorScheme.error)
                if (previous != null) {
                    TextButton({ checking = !checking }) { Text(s.mediaConfigCheck) }
                    if (checking) {
                        val issues = buildList {
                            if (previous.origin == null) add(s.mediaConfigUrlInvalid)
                            if (!previous.configured) add(s.mediaConfigCheckMissingKey)
                            if (!previous.enabled) add(s.mediaConfigCheckDisabled)
                            if (catalogNote != null) add(catalogNote)
                            if (previous.models.isEmpty() || previous.models.any { models[it]?.acceptsProfile(previous.profile) != true }) {
                                add(s.mediaConfigCheckModels)
                            }
                        }
                        Text(issues.joinToString("\n").ifEmpty { s.mediaConfigCheckReady })
                        Text(s.mediaConfigCheckNote, style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (previous != null && editable) TextButton({ deleting = true }) {
                    Text(s.mediaSettingsDelete, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            if (editable) Button(onClick = {
                targets = row.confirmOrigins(previous, all, s.mediaConfigKeyUnknown)
                if (targets.isEmpty()) submit(row)
            }, enabled = invalid == null && row != previous) { Text(s.commonSave) }
        },
        dismissButton = { TextButton(dismiss) { Text(if (editable) s.commonCancel else s.commonDone) } },
    )
    if (deleting) DshConfirmDialog(s.mediaSettingsDeleteTitle(initial.title), s.mediaSettingsDeleteBody,
        s.commonDelete, s.commonCancel, onConfirm = { submit(null) }, onDismiss = { deleting = false }, destructive = true)
    if (targets.isNotEmpty()) DshConfirmDialog(s.mediaConfigTargetTitle,
        s.mediaConfigTargetBody(targets.joinToString(", "), row.origin.orEmpty()), s.mediaConfigTargetConfirm,
        s.commonCancel, onConfirm = { submit(row) }, onDismiss = { targets = emptyList() })
}

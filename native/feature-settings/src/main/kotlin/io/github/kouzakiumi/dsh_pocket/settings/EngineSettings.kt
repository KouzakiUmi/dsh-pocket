package io.github.kouzakiumi.dsh_pocket.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.core.protocol.ModelCatalog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive
import kotlinx.serialization.json.JsonPrimitive

internal class EngineOwner(val host: DshCarrier) {
    override fun equals(other: Any?) = other is EngineOwner && other.host === host
    override fun hashCode() = System.identityHashCode(host)
}

/** The Host's explicit `ui-conversation.busyEnter` value (`steer`, `queue`, or null when unset/unavailable). */
@Composable
fun rememberHostBusyEnter(
    carrier: DshCarrier, strings: L10n, current: () -> Boolean = { true },
): String? = key(EngineOwner(carrier), strings.locale.tag) {
    val owns by rememberUpdatedState(current)
    val value by produceState<String?>(null) {
        val api = EngineSettingsApi(carrier, strings.locale.tag, current = { owns() })
        try {
            val preference = api.busyEnter()
            if (owns()) value = preference
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            if (owns()) value = null
        } finally {
            api.retire()
        }
    }
    value.takeIf { owns() }
}

/** The external Agent inherits this Host preference. A new login starts with the ordinary queue
 * behavior and cannot inherit the previous Host's permission to interrupt an ACP session. */
@Composable
fun rememberAgentBusySteer(
    carrier: DshCarrier, strings: L10n, current: () -> Boolean = { true },
): Boolean = rememberHostBusyEnter(carrier, strings, current) == "steer"

internal class EngineEdit(val snapshot: EngineSnapshot, val section: EngineSection, val field: EngineField)

internal class EngineScreen(
    val api: EngineSettingsApi,
    private val scope: CoroutineScope,
    private val initial: String?,
) {
    var page by mutableStateOf(initial?.let(::enginePage))
    var snapshot by mutableStateOf<EngineSnapshot?>(null)
    var catalog by mutableStateOf<ModelCatalog?>(null)
    var modelError by mutableStateOf(false)
    var loadingModels by mutableStateOf(false)
    var busy by mutableStateOf(false)
    var saved by mutableStateOf(false)
    var problem by mutableStateOf<EngineIssue?>(null)
    var edit by mutableStateOf<EngineEdit?>(null)
    var pendingModels by mutableStateOf(false)
    var denied by mutableStateOf<Set<String>>(emptySet())

    fun back(onBack: () -> Unit) {
        if (busy && snapshot != null) return
        when {
            edit != null -> edit = null
            initial != null || page == null -> onBack()
            else -> {
                page = null
                problem = null
                saved = false
                pendingModels = false
            }
        }
    }

    fun load() {
        if (busy) return
        work {
            val data = api.load()
            denied = emptySet()
            data
        }
    }

    fun loadModels() {
        if (loadingModels) return
        loadingModels = true
        modelError = false
        scope.launch {
            try {
                catalog = api.models()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                if (!isActive || !api.live()) return@launch
                catalog = null
                modelError = true
            } finally {
                if (isActive && api.live()) loadingModels = false
            }
        }
    }

    private fun work(ns: String? = null, action: suspend () -> EngineSnapshot) {
        if (busy) return
        busy = true
        saved = false
        problem = null
        scope.launch {
            try {
                snapshot = action()
                saved = ns != null
                if (snapshot?.sections?.get(SUBAGENT_MODELS)?.enabled("enabled") == true) pendingModels = false
                edit = null
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                if (!isActive || !api.live()) return@launch
                val issue = (error as? EngineFailure)?.issue ?: EngineIssue.Read
                if (issue == EngineIssue.Locked && ns != null) denied = denied + ns
                if (issue in setOf(EngineIssue.Host, EngineIssue.Target, EngineIssue.Conflict, EngineIssue.Unconfirmed,
                        EngineIssue.Locked, EngineIssue.ReadOnly, EngineIssue.Environment)) {
                    edit = null
                    pendingModels = false
                    val refreshed = if (issue == EngineIssue.Host) null else try {
                        api.load()
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: Exception) {
                        null
                    }
                    if (isActive && api.live()) snapshot = refreshed
                }
                if (isActive && api.live()) problem = issue
            } finally {
                if (isActive && api.live()) busy = false
            }
        }
    }

    fun change(snapshot: EngineSnapshot, section: EngineSection, edits: List<EngineChange>) {
        if (this.snapshot !== snapshot) return
        work(section.ns) { api.save(snapshot, section.ns, edits) }
    }

    fun pick(snapshot: EngineSnapshot, section: EngineSection, route: EngineRoute) {
        if (this.snapshot !== snapshot) return
        work(section.ns) { api.save(snapshot, section.ns, modelChanges(section, route, pendingModels)) }
    }

    fun submit(target: EngineEdit, value: kotlinx.serialization.json.JsonElement?) {
        if (snapshot !== target.snapshot || edit !== target) return
        val ns = target.section.ns
        work(ns) {
            if (target.field.secret) api.saveSecret(target.snapshot, ns, target.field.path, (value as? JsonPrimitive)?.content)
            else api.save(target.snapshot, ns, listOf(EngineChange(target.field.path, value)))
        }
    }

    fun canEdit(data: EngineSnapshot, section: EngineSection, field: EngineField) =
        !busy && snapshot === data && section.ns !in denied && api.writable(data, section, field)
}

@Composable
fun EngineSettings(
    carrier: DshCarrier,
    strings: L10n,
    onBack: () -> Unit,
    onProviders: () -> Unit,
    onMcp: () -> Unit,
    onPlugins: () -> Unit,
    initialNamespace: String? = null,
    current: () -> Boolean = { true },
    local: Boolean = false,
) {
    var inventory by remember(EngineOwner(carrier), initialNamespace) { mutableStateOf(initialNamespace == "plugin-inventory") }
    if (inventory) {
        PluginInventoryPage(carrier, strings, local, current,
            onBack = { if (initialNamespace == "plugin-inventory") onBack() else inventory = false },
            onProviders, onMcp, onPlugins)
        return
    }
    EngineScope(carrier, strings, local, initialNamespace, current) { state, data ->
        val page = state.page
        val models = data?.sections?.get(SUBAGENT_MODELS)
        val showModels = page == "subagent" && (models?.enabled("enabled") == true || state.pendingModels)
        val needsCatalog = showModels || page == "subagent" && data != null && models != null &&
            models[SUBAGENT_DEFAULT_MODEL]?.let { state.api.writable(data, models, it) } == true
        LaunchedEffect(needsCatalog) { if (needsCatalog) state.loadModels() }
        val back = { state.back(onBack) }
        BackHandler(onBack = back)
        DshSettingsScaffold(
            title = page?.let { strings.enginePageTitle(it, data?.sections?.get(it)?.title) } ?: strings.engineSettingsTitle,
            modifier = Modifier.testTag("engine.settings"),
            onNavigateBack = back, backContentDescription = strings.commonBack,
            actions = {
                TextButton({
                    state.load()
                    if (needsCatalog) state.loadModels()
                }, Modifier.testTag("engine.refresh"), enabled = !state.busy) { Text(strings.pluginsRefresh) }
            },
            bottomBar = {
                EngineNotice(strings, state)
            },
        ) {
            if (data == null) {
                if (state.busy) item { DshSettingsSection { DshSettingsRow(strings.stateLoading) } }
            } else {
                if (!data.writable) item { DshSettingsSection { DshSettingsRow(strings.engineSettingsReadOnly) } }
                if (page == null) {
                    engineDirectory(strings, data, state) { inventory = true }
                } else {
                    engineForm(strings, data, page, state, onProviders)
                    if (models != null && page == "subagent") {
                        modelSettings(strings, data, models, state, showModels, needsCatalog, onProviders)
                    }
                }
            }
        }
        EngineDialogs(state, data, strings)
    }
}

@Composable
private fun EngineScope(
    carrier: DshCarrier, strings: L10n, local: Boolean, initialNamespace: String?, current: () -> Boolean,
    remoteLogOptOut: Boolean = false,
    content: @Composable (EngineScreen, EngineSnapshot?) -> Unit,
) {
    key(EngineOwner(carrier), local, initialNamespace, strings.locale, remoteLogOptOut) {
        val scope = rememberCoroutineScope()
        val currentHost by rememberUpdatedState(current)
        val state = remember {
            val scoped = if (remoteLogOptOut) setOf(SESSION_LOG_NS) else null
            EngineScreen(EngineSettingsApi(carrier, strings.locale.tag, local, scoped = scoped) { currentHost() }, scope, initialNamespace)
        }
        DisposableEffect(state) { onDispose { state.api.retire() } }
        LaunchedEffect(state) { state.load() }
        val data = state.snapshot
        content(state, data)
    }
}

@Composable
private fun EngineDialogs(state: EngineScreen, data: EngineSnapshot?, strings: L10n) {
    state.edit?.let { edit ->
        EngineEditor(
            strings, edit, state.busy, state.problem, state.api.local,
            configured = data?.configured(edit.field) == true,
            canClear = state.api.writable(edit.snapshot, edit.section, edit.field, clear = true),
            onDismiss = { if (!state.busy) { state.edit = null; state.problem = null } },
            onSubmit = { state.submit(edit, it) },
        )
    }
}

/** The bundled engine has no logging control. A remote host can still have an active uploader. */
@Composable
fun InlineEngineSettings(
    carrier: DshCarrier, strings: L10n, local: Boolean, privacy: Boolean, current: () -> Boolean,
) {
    if (privacy && local) return
    EngineScope(carrier, strings, local, "general", current, remoteLogOptOut = privacy) { state, data ->
        if (privacy) {
            val section = data?.sections?.get(SESSION_LOG_NS)
            val field = section?.get("enabled")
            if (data != null && section != null && field != null && field.value == JsonPrimitive(true)) {
                val editable = state.canEdit(data, section, field)
                DshSettingsSection(title = strings.remoteHostFallback) {
                    DshSettingsRow(
                        strings.stopRemoteLogUpload, Modifier.testTag("engine.remote-log-stop"), enabled = editable,
                        subtitle = when {
                            section.locked -> strings.engineFieldLocked
                            !state.busy && !editable -> strings.engineSettingsReadOnly
                            else -> null
                        },
                        onClick = {
                            if (current() && state.canEdit(data, section, field)) {
                                state.change(data, section, listOf(EngineChange(field.path, JsonPrimitive(false))))
                            }
                        },
                    )
                }
            }
        } else if (data != null) {
            for (ns in enginePages.getValue("general")) {
                val section = data.sections[ns] ?: continue
                if (section.fields.isEmpty()) continue
                val footer = when {
                    section.locked || ns in state.denied -> strings.engineFieldLocked
                    !section.writable -> strings.engineSettingsReadOnly
                    else -> strings.engineGeneralWebOnlyHint
                }
                DshSettingsSection(title = strings.enginePageTitle(ns, section.title), footer = footer) {
                    for (field in section.fields) EngineRow(strings, data, section, field, state) {}
                }
            }
        }
        if (!privacy || data != null || state.problem == EngineIssue.Unconfirmed ||
            state.problem == EngineIssue.Conflict) EngineNotice(strings, state)
        EngineDialogs(state, data, strings)
    }
}

@Composable
internal fun EngineNotice(strings: L10n, state: EngineScreen) {
    val problem = state.problem
    if (state.edit != null || !state.busy && !state.saved && problem == null) return
    Surface(tonalElevation = 3.dp) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
            if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            else if (problem != null) {
                DshSettingsRow(
                    strings.engineProblem(problem), modifier = Modifier.testTag("engine.error"),
                    value = strings.commonRetry, onClick = state::load, danger = true, showChevron = false,
                )
            } else DshSettingsRow(strings.commonSaved, modifier = Modifier.testTag("engine.saved"))
        }
    }
}

private fun LazyListScope.engineDirectory(
    s: L10n, data: EngineSnapshot, state: EngineScreen, inventory: () -> Unit,
) {
    fun select(page: String) {
        if (state.busy) return
        state.saved = false
        state.problem = null
        state.page = page
    }
    item("runtime") {
        DshSettingsSection(title = s.engineSettingsRun) {
            for ((page, namespaces) in enginePages) {
                val available = namespaces.any { it in data.sections }
                val detail = when (page) {
                    "subagent" -> data.sections["subagent"]?.get("maxDepth")
                    "agent-loop" -> data.sections["agent-loop"]?.get("maxParallelToolCalls")
                    "shell" -> data.sections[data.shell]?.get("timeoutMs")
                    else -> null
                }
                DshSettingsRow(
                    s.enginePageTitle(page), modifier = Modifier.testTag("engine.page.$page"),
                    subtitle = if (!available) s.engineSettingsMissing else null,
                    value = detail?.let { s.engineValue(it) }, enabled = available && !state.busy, onClick = { select(page) },
                )
            }
        }
    }
    item("managed") {
        DshSettingsSection(title = s.engineSettingsPlugins) {
            DshSettingsRow(s.engineSettingsPluginInventory, Modifier.testTag("engine.inventory"), enabled = !state.busy, onClick = inventory)
        }
    }
    val generated = data.sections.values.filter { section ->
        enginePages.values.none { section.ns in it } && section.fields.isNotEmpty()
    }
    items(generated, key = { "extra:${it.ns}" }) { section ->
        DshSettingsSection {
            DshSettingsRow(
                s.enginePageTitle(section.ns, section.title), modifier = Modifier.testTag("engine.page.${section.ns}"),
                subtitle = if (section.locked) s.engineFieldLocked else s.engineSettingsGroupCount(section.fields.size.toLong()),
                enabled = !state.busy, onClick = { select(section.ns) },
            )
        }
    }
}

private fun LazyListScope.engineForm(
    s: L10n, data: EngineSnapshot, page: String, state: EngineScreen, providers: () -> Unit,
) {
    val web = data.sections["web"]
    if (page == "web" && web != null && API_SEARCH in data.sections) item("search-mode") {
        val editable = listOf("searchProvider", "fetchProvider").all {
            web[it]?.let { f -> state.canEdit(data, web, f) } == true
        }
        DshSettingsSection {
            DshSettingsSwitchRow(
                s.engineSearchNewApi, data.searchApi, modifier = Modifier.testTag("engine.search.api"),
                enabled = editable, subtitle = if (web.locked) s.engineFieldLocked else null,
                onCheckedChange = { state.change(data, web, searchChanges(web, it)) },
            )
        }
    }
    val targets = when (page) {
        "web" -> listOf(data.selectedSearch)
        "shell" -> listOf(data.shell)
        "subagent" -> listOf("subagent")
        else -> enginePages[page] ?: listOf(page)
    }
    val sections = targets.mapNotNull(data.sections::get)
    if (sections.isEmpty() && !(page == "subagent" && SUBAGENT_MODELS in data.sections)) item("missing") {
        DshSettingsSection { DshSettingsRow(if (page == "general") s.engineGeneralMissing else s.engineSettingsMissing) }
    }
    for (section in sections) {
        val ns = section.ns
        val groups = section.fields.groupBy { it.group }
        if (groups.isEmpty()) item("empty:$ns") {
            DshSettingsSection { DshSettingsRow(s.engineSettingsNoEditableFields) }
        }
        groups.entries.forEachIndexed { index, (group, fields) ->
            item("section:$ns:$index") {
                val title = group ?: when (ns) {
                    "subagent" -> s.engineSubagentLimits
                    "bash-sandbox", "pwsh-sandbox" -> s.engineShellTitle
                    else -> s.enginePageTitle(ns, section.title)
                }
                var expanded by remember(data.owner, ns, group) { mutableStateOf(fields.none { it.collapsed }) }
                val footer = when {
                    section.locked || ns in state.denied -> s.engineFieldLocked
                    !section.writable -> s.engineSettingsReadOnly
                    ns.startsWith("ui-") -> s.engineGeneralWebOnlyHint
                    ns == "system-prompt" -> s.enginePersonaFooter
                    else -> null
                }
                DshSettingsSection(title = title, footer = footer) {
                    if (fields.any { it.collapsed }) DshSettingsRow(
                        s.engineSettingsGroupCount(fields.size.toLong()),
                        value = if (expanded) s.commonHide else s.engineFieldShow,
                        onClick = { expanded = !expanded },
                    )
                    if (expanded) for (field in fields) {
                        EngineRow(s, data, section, field, state, providers)
                    }
                }
            }
        }
    }
}

@Composable
private fun EngineRow(
    s: L10n, data: EngineSnapshot, section: EngineSection, field: EngineField, state: EngineScreen,
    providers: () -> Unit,
) {
    val label = s.fieldTitle(section.ns, field)
    val tag = "${section.ns}.${field.path.joinToString(".")}"
    val modifier = Modifier.testTag("engine.field.$tag")
    val shared = state.api.shared(field)
    val credential = field.credential?.let { data.credentials[it] }
    val enabled = state.canEdit(data, section, field)
    val detail = when {
        shared -> s.engineFieldSharedWithModel
        field.unbound -> s.pluginConfigSecretUnbound
        credential?.environment == true -> s.stateCredentialFromEnvironment
        field.credential != null && credential == null -> s.agentApiKeysLoadFailed
        field.spec.disabled || section.locked -> s.engineFieldLocked
        field.modified -> s.engineFieldModified
        else -> field.spec.help?.takeUnless { it == label }
    }
    if (field.spec.kind == EngineKind.Switch) {
        DshSettingsSwitchRow(
            label, checked = field.value == JsonPrimitive(true), modifier = modifier, subtitle = detail, enabled = enabled,
            onCheckedChange = { next ->
                state.change(data, section, listOf(EngineChange(field.path, JsonPrimitive(next))))
            },
        )
    } else {
        val view = when {
            !field.secret -> s.engineValue(field)
            field.credential != null && credential == null -> ""
            data.configured(field) -> s.engineFieldConfigured
            else -> s.engineFieldNotConfigured
        }
        DshSettingsRow(
            label, modifier, subtitle = listOfNotNull(view.takeIf { it.isNotBlank() }, detail).joinToString(" · "),
            enabled = enabled || shared && !state.busy,
            onClick = if (shared) providers else if (enabled) ({
                state.problem = null
                state.edit = EngineEdit(data, section, field)
            }) else null,
        )
    }
}

private fun LazyListScope.modelSettings(
    s: L10n, data: EngineSnapshot, section: EngineSection, state: EngineScreen,
    on: Boolean, needsCatalog: Boolean, providers: () -> Unit,
) {
    val routes = runCatching { section.routes() }.getOrNull()
    val enabled = routes != null && listOf("enabled", "allowedModels").all { key ->
        section[key]?.let { state.canEdit(data, section, it) } == true
    }
    val parent = section.parentModelSetting()
    val automatic = section.includesDefaultModel
    val fixed = section.fixedAuthorization
    val canSetParent = parent != null && state.canEdit(data, section, parent)
    // A fresh installation can start with just the default. Existing exact lists are
    // upgraded only via the separate explicit action, never by editing a manual route.
    val startWithDefault = !on && !automatic && canSetParent && routes?.isEmpty() == true
    item("model-choice") {
        DshSettingsSection(
            title = s.engineSubagentModelSelection,
            footer = when {
                routes == null -> s.stateSettingsInvalidValue
                section.locked -> s.engineFieldLocked
                state.pendingModels -> s.engineSubagentPickFirstModel
                else -> null
            },
        ) {
            section[SUBAGENT_DEFAULT_MODEL]?.let { field ->
                SubagentDefaultModel(s, data, section, field, state)
            }
            DshSettingsSwitchRow(
                s.engineSubagentAllowModelChoice, on, modifier = Modifier.testTag("engine.models.toggle"),
                subtitle = if (startWithDefault) s.subagentIncludeDefault else null,
                enabled = enabled,
                onCheckedChange = { next ->
                    if (next && startWithDefault) state.change(data, section, listOf(
                        EngineChange("enabled", JsonPrimitive(true)), EngineChange(SUBAGENT_PARENT_MODEL, JsonPrimitive(false)),
                    ))
                    else if (next && routes.isNullOrEmpty() && !automatic) state.pendingModels = true
                    else if (!next && state.pendingModels) state.pendingModels = false
                    else state.change(data, section, listOf(EngineChange("enabled", JsonPrimitive(next))))
                },
            )
            if (on && parent != null && !state.pendingModels) {
                if (!automatic) {
                    DshSettingsRow(s.subagentIncludeDefault, Modifier.testTag("engine.models.include-default"),
                        enabled = canSetParent && enabled,
                        onClick = { state.change(data, section, listOf(EngineChange(SUBAGENT_PARENT_MODEL, JsonPrimitive(false)))) })
                } else {
                    DshSettingsSwitchRow(s.subagentParentAccess, fixed == null || section.enabled(SUBAGENT_PARENT_MODEL),
                        modifier = Modifier.testTag("engine.models.parent"),
                        subtitle = if (fixed == null) s.engineDefaultModelTitle else null,
                        enabled = fixed != null && canSetParent && enabled,
                        onCheckedChange = { next ->
                            state.change(data, section, listOf(EngineChange(SUBAGENT_PARENT_MODEL, JsonPrimitive(next))))
                        })
                }
            }
        }
    }
    if (!needsCatalog) return
    val offered = state.catalog?.models.orEmpty().map { EngineRoute(it.provider, it.id) }.toSet()
    if (state.loadingModels) item("catalog-progress") { LinearProgressIndicator(Modifier.fillMaxWidth()) }
    val retry = state.modelError || state.catalog?.failures?.isNotEmpty() == true
    if (!state.loadingModels && retry) item("catalog-retry") {
        DshSettingsSection {
            DshSettingsRow(s.engineSubagentReadModelsFailed, value = s.commonRetry, onClick = state::loadModels)
        }
    }
    if (!state.loadingModels && !retry && offered.isEmpty()) item("catalog-empty") {
        DshSettingsSection { DshSettingsRow(s.engineSubagentConnectModel, subtitle = s.engineSubagentNoModels, onClick = providers) }
    }
    if (!on || routes == null) return
    for ((index, group) in state.catalog?.groups.orEmpty().withIndex()) {
        if (group.models.isEmpty()) continue
        item("provider:$index") {
            DshSettingsSection(title = group.name) {
                val choices = group.models.map { EngineRoute(it.provider, it.id) }.distinct().filter { it != fixed }
                if (automatic && choices.size > 1) {
                    val count = choices.count { it in routes }
                    val select = count < choices.size
                    DshSettingsRow(if (select) s.engineProviderSelectAll else s.shellDeselectAll,
                        Modifier.testTag("engine.models.provider.${group.id}"), value = "$count / ${choices.size}",
                        showChevron = false, enabled = enabled && !state.loadingModels,
                        onClick = { state.change(data, section, providerModelChanges(section, choices, select)) })
                }
                for (model in group.models) {
                    val route = EngineRoute(model.provider, model.id)
                    DshSettingsSwitchRow(
                        model.name, route == fixed || route in routes, modifier = Modifier.testTag("engine.route.${model.provider}.${model.id}"),
                        subtitle = if (route == fixed) s.engineDefaultModelTitle else null,
                        enabled = route != fixed && enabled && !state.loadingModels,
                        onCheckedChange = { state.pick(data, section, route) },
                    )
                }
            }
        }
    }
    val missing = (routes + listOfNotNull(fixed)).distinct().filterNot { it in offered }
    if (missing.isNotEmpty() && !state.loadingModels) item("unavailable") {
        DshSettingsSection(title = s.engineSubagentSavedUnavailable) {
            for (route in missing) DshSettingsSwitchRow(
                route.model, true, { state.pick(data, section, route) },
                subtitle = listOfNotNull(route.provider, s.engineDefaultModelTitle.takeIf { route == fixed }).joinToString(" · "),
                enabled = enabled && route != fixed,
            )
        }
    }
}

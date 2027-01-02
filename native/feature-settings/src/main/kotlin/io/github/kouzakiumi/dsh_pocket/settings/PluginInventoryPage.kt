package io.github.kouzakiumi.dsh_pocket.settings

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.chat.ChatStatusDot
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import kotlinx.coroutines.CancellationException

@Composable
internal fun PluginInventoryPage(
    carrier: DshCarrier, s: L10n, local: Boolean, current: () -> Boolean, onBack: () -> Unit,
    providers: () -> Unit, mcp: () -> Unit, plugins: () -> Unit,
) = key(EngineOwner(carrier), s.locale, local) {
    var revision by remember { mutableIntStateOf(0) }
    var inventory by remember { mutableStateOf<PluginInventory?>(null, referentialEqualityPolicy()) }
    var failure by remember { mutableStateOf<PluginLoadFailure?>(null) }
    var loading by remember { mutableStateOf(true) }
    var query by remember { mutableStateOf("") }
    var showPresets by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<String?>(null) }
    val expanded = remember { mutableStateMapOf<String, Boolean>() }
    // A search opens matching groups temporarily, preserving the user's original choices.
    val folds = if (query.isBlank()) expanded else remember(query) { mutableStateMapOf<String, Boolean>() }
    val list = rememberLazyListState()
    var details by remember { mutableStateOf<InventoryComponent?>(null) }
    var voice by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<String?>(null) }
    val live by rememberUpdatedState(current)
    val available = live()
    var attached by remember { mutableStateOf(true) }
    DisposableEffect(Unit) { onDispose { attached = false } }
    val ticket = revision
    fun owns() = attached && ticket == revision && live()
    fun clearAccess() {
        inventory = null
        details = null
        voice = null
        editing = null
        selected = null
        query = ""
        expanded.clear()
    }
    fun refresh() {
        if (loading || !owns()) return
        details = null
        loading = true
        failure = null
        revision++
    }
    LaunchedEffect(ticket, available) {
        if (!available) {
            clearAccess()
            return@LaunchedEffect
        }
        loading = true
        failure = null
        try {
            val data = readInventory(carrier, s, onRoster = if (inventory != null) null else ({ early: PluginInventory ->
                if (owns()) inventory = early
            }), current = ::owns)
            if (owns()) inventory = data
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            if (owns()) {
                if (error.revokesPluginAccess()) clearAccess()
                failure = error.pluginLoadFailure()
            }
        } finally {
            if (owns()) loading = false
        }
    }
    val config = editing
    val data = inventory.takeIf { available }
    val voiceEntry = voice
    fun valid() = owns() && !loading && failure == null && data != null && data === inventory
    if (data != null && voiceEntry != null) {
        VoiceScribeSettings(carrier, voiceEntry, s,
            current = { valid() && voice == voiceEntry },
            onBack = { if (valid() && voice == voiceEntry) { voice = null; refresh() } })
    } else if (data != null && config != null) {
        val close: () -> Unit = { if (valid() && editing == config) { editing = null; refresh() } }
        val editingCurrent = { valid() && editing == config }
        val page = enginePage(config)
        if (page in enginePages) {
            EngineSettings(carrier, s, close, providers, mcp, plugins, initialNamespace = page, current = editingCurrent, local = local)
        } else {
            PluginSettings(carrier, s, close, current = editingCurrent, local = local, initialConfig = config)
        }
    } else {
        BackHandler(onBack = onBack)
        val chosen = if (!showPresets || data == null) null else data.presets.find { it.id == selected }
            ?: data.presets.find { it.isDefault } ?: data.presets.firstOrNull()
        val groups = remember(data, query, chosen) {
            if (data == null) emptyList() else data.inventorySections(s, chosen, query)
        }
        val issue = when {
            !available -> s.engineSettingsHostChanged
            loading -> null
            failure != null -> failure.description(s, s.pluginsInventoryReadFailed)
            data?.sourcesFailed == true -> s.pluginsListReadFailed
            data?.configurationFailed == true -> s.pluginsSettingsReadFailed
            else -> null
        }
        DshSettingsScaffold(
            s.pluginsInventoryTitle, modifier = Modifier.testTag("plugin-inventory"),
            onNavigateBack = onBack, backContentDescription = s.commonBack,
            listState = list, itemSpacing = 0.dp,
            actions = {
                if (loading && available) {
                    CircularProgressIndicator(Modifier.padding(horizontal = 16.dp).size(20.dp)
                        .testTag("inventory-progress"), strokeWidth = 2.dp)
                } else if (available) {
                    TextButton(::refresh, Modifier.testTag("inventory-refresh")) { Text(s.pluginsRefresh) }
                }
            },
            bottomBar = {
                if (issue != null) Surface(tonalElevation = 3.dp) {
                    DshSettingsRow(issue, Modifier.navigationBarsPadding().testTag("inventory-retry"),
                        leading = { Icon(DshIcons.Warning, null, tint = DshThemeTokens.colors.warning) },
                        value = s.commonRetry.takeIf { available }, enabled = available,
                        onClick = ::refresh, showChevron = false)
                }
            },
        ) {
            if (data == null) {
                if (loading && available) item { DshSettingsRow(s.pluginsReadingPlugins) }
                return@DshSettingsScaffold
            }
            item("inventory-filter") {
                InventoryFilter(s, data, chosen, query, { query = it },
                    { showPresets = it }, { selected = it })
            }
            when {
                chosen?.broken != null -> item { DshSettingsRow(s.pluginsPresetLoadFailed, subtitle = chosen.broken) }
                groups.isEmpty() -> item {
                    DshSettingsRow(when {
                        chosen != null && chosen.rows.isEmpty() -> s.pluginsPresetNoPlugins
                        chosen == null && data.global.isEmpty() -> s.pluginsNoPlugins
                        else -> s.pluginsNoMatchingPlugins
                    })
                }
                else -> groups.forEach { group ->
                    val open = folds[group.id] ?: (query.isNotBlank() || group.initiallyOpen)
                    inventoryGroup(s, group, open, toggle = { folds[group.id] = !open },
                        enabled = failure == null && !loading, select = { if (valid()) details = it })
                }
            }
        }
        val row = details
        if (row != null && data != null && valid()) {
            InventoryDetails(s, data, row, dismiss = { details = null },
                onVoice = { if (valid() && details === row) { details = null; voice = row.entryId } },
                onSettings = {
                    if (valid() && details === row) data.settingsId(row)?.let {
                        details = null
                        editing = it
                    }
                })
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun InventoryFilter(
    s: L10n, data: PluginInventory, chosen: InventoryPreset?, query: String, search: (String) -> Unit,
    switch: (Boolean) -> Unit, select: (String) -> Unit,
) {
    // Count every component in the selected roster, including disabled and failed rows.
    val rows = chosen?.rows ?: data.global
    Column(Modifier.padding(horizontal = DshSettingsMetrics.inset), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (data.presets.isNotEmpty()) SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            listOf(s.pluginsGlobalPlugins, s.pluginsAgentPresets).forEachIndexed { index, name ->
                SegmentedButton(
                    selected = (index == 1) == (chosen != null), onClick = { switch(index == 1) },
                    modifier = Modifier.testTag("inventory-tab-$index"),
                    shape = SegmentedButtonDefaults.itemShape(index, 2, DshThemeTokens.style.pillShape(40f)), icon = {},
                ) { Text(name) }
            }
        }
        if (chosen != null) Row(Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (preset in data.presets) FilterChip(chosen.id == preset.id, { select(preset.id) },
                label = { Text(preset.label) }, shape = DshThemeTokens.style.pillShape(32f),
                modifier = Modifier.testTag("inventory-preset-" + preset.id))
        }
        OutlinedTextField(query, search, placeholder = { Text(s.pluginsSearch) },
            singleLine = true, shape = DshThemeTokens.style.cardShape(),
            modifier = Modifier.fillMaxWidth().testTag("inventory-search"),
            trailingIcon = if (query.isEmpty()) null else {
                { IconButton({ search("") }) { Icon(DshIcons.Close, s.commonClear) } }
            })
        val errors = rows.count { it.state == ComponentState.Failed }
        Text(listOfNotNull(s.pluginsComponentCount(rows.size.toLong()),
            s.pluginsEnabledCount(rows.count { it.state == ComponentState.Running }.toLong()),
            s.pluginsErrorCount(errors.toLong()).takeIf { errors > 0 }).joinToString(" · "),
            modifier = Modifier.testTag("inventory-component-count"),
            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
    }
}

private data class InventorySection(
    val id: String, val title: String, val rows: List<InventoryComponent>, val initiallyOpen: Boolean = false,
)

private fun PluginInventory.inventorySections(
    s: L10n, chosen: InventoryPreset?, query: String,
): List<InventorySection> = buildList {
    if (chosen != null) {
        val rows = chosen.rows.filter { it.matches(query, it.state.label(s)) }
        if (rows.isNotEmpty()) add(InventorySection("preset-" + chosen.id, chosen.label, rows, true))
        return@buildList
    }
    val (sources, system) = groups(s, query)
    for ((title, rows) in sources) {
        val first = rows.first()
        val errors = first.state == ComponentState.Failed
        val id = if (errors) "errors" else "source-" + first.source?.length + "-" + first.source + "-" + first.version
        add(InventorySection(id, title, rows, errors))
    }
    if (system.isNotEmpty()) add(InventorySection("system", s.pluginsSystemComponents, system))
}

private fun LazyListScope.inventoryGroup(
    s: L10n, group: InventorySection, open: Boolean, toggle: () -> Unit,
    enabled: Boolean, select: (InventoryComponent) -> Unit,
) {
    item("group-" + group.id) {
        val angle by animateFloatAsState(if (open) 90f else 0f, label = "inventory-arrow")
        val running = group.rows.count { it.state == ComponentState.Running }
        DshSettingsSection(Modifier.padding(top = 14.dp)) {
            DshSettingsRow(group.title, Modifier.testTag("inventory-" + group.id),
                subtitle = if (group.id == "errors") s.pluginsErrorCount(group.rows.size.toLong())
                    else s.pluginsLoadRunningCount(running.toLong(), group.rows.size.toLong()),
                leading = {
                    if (group.id == "errors") Icon(DshIcons.Warning, null, tint = DshThemeTokens.colors.danger)
                    else PluginAvatar(group.id, group.title, null)
                },
                trailing = {
                    Icon(DshIcons.ChevronRight, if (open) s.commonCollapse else s.commonOpen,
                        Modifier.size(20.dp).rotate(angle))
                }, onClick = toggle)
        }
    }
    if (open) itemsIndexed(group.rows, key = { index, row -> group.id + "/" + row.entryId + "/" + index }) { index, row ->
        Surface(
            modifier = Modifier.fillMaxWidth().padding(horizontal = DshSettingsMetrics.inset),
            color = DshThemeTokens.surfaces.card.effectiveFill(DshThemeTokens.surfaces.blurEnabled),
        ) {
            Column {
                if (index != 0) DshSettingsDivider(indented = true)
                DshSettingsRow(row.title, Modifier.testTag("inventory-row-" + row.entryId).semantics {
                    contentDescription = s.pluginsInventorySemantics(row.title, row.state.label(s))
                }, leading = { PluginAvatar(row.module, row.title, row.icon) },
                    trailing = { InventoryState(s, row.state) }, enabled = enabled, onClick = { select(row) })
            }
        }
    }
}

@Composable
private fun InventoryState(s: L10n, state: ComponentState) {
    val colors = DshThemeTokens.colors
    val tone = when (state) {
        ComponentState.Failed -> colors.danger
        ComponentState.Waiting -> colors.warning
        ComponentState.Running -> colors.success
        ComponentState.Loading -> MaterialTheme.colorScheme.primary
        else -> colors.textTertiary
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        ChatStatusDot(state == ComponentState.Loading, tone, Modifier.size(7.dp))
        Spacer(Modifier.width(6.dp))
        Text(state.label(s), Modifier.widthIn(max = 92.dp), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun InventoryDetails(
    s: L10n, data: PluginInventory, row: InventoryComponent, dismiss: () -> Unit,
    onVoice: () -> Unit, onSettings: () -> Unit,
) {
    DshBottomSheet(dismiss, title = s.pluginsDetailsTitle, showDragHandle = false, closeContentDescription = s.commonClose) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = DshSettingsMetrics.inset)) {
            DshSettingsRow(row.title, leading = { PluginAvatar(row.module, row.title, row.icon) },
                trailing = { InventoryState(s, row.state) })
            Text(row.module, Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            row.description?.let { Text(it, Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium) }
            if (row.module == "dsh-voice-scribe") {
                DshSettingsRow(s.voiceScribeTitle, Modifier.testTag("inventory-voice"), onClick = onVoice)
            }
            if (data.hasSettings(row)) DshSettingsRow(s.commonSettings,
                Modifier.testTag("inventory-settings"), onClick = onSettings)
            row.source?.let { DshSettingsRow(s.pluginsSource, value = it) }
            row.version?.let { DshSettingsRow(s.commonVersion, value = it) }
            row.condition?.let { DshSettingsRow(s.pluginsDisableCondition, subtitle = it) }
            if (row.enabledIn.isNotEmpty()) DshSettingsRow(s.pluginsProvidedByPreset,
                subtitle = row.enabledIn.joinToString(s.pluginsListSeparator))
            row.metadataError?.let { DshSettingsRow(s.pluginsPackageInfoError(it), danger = true) }
        }
    }
}

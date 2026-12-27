package io.github.kouzakiumi.dsh_pocket.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import kotlinx.coroutines.CancellationException

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PluginInventoryPage(
    carrier: DshCarrier, s: L10n, local: Boolean, current: () -> Boolean, onBack: () -> Unit,
    providers: () -> Unit, mcp: () -> Unit, plugins: () -> Unit,
) = key(EngineOwner(carrier), s.locale, local) {
    var revision by remember { mutableIntStateOf(0) }
    var inventory by remember { mutableStateOf<PluginInventory?>(null) }
    var failed by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var showPresets by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<String?>(null) }
    var expanded by remember { mutableStateOf(false) }
    var details by remember { mutableStateOf<InventoryComponent?>(null) }
    var voice by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<String?>(null) }
    val live by rememberUpdatedState(current)
    LaunchedEffect(revision) {
        failed = false
        details = null
        inventory = null
        try {
            val data = readInventory(carrier, s) { live() }
            if (live()) inventory = data
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            if (live()) failed = true
        }
    }
    val config = editing
    val data = inventory
    val voiceEntry = voice
    if (voiceEntry != null) {
        VoiceScribeSettings(carrier, voiceEntry, s,
            current = { live() && voice == voiceEntry && data === inventory },
            onBack = { voice = null; revision++ })
    } else if (config != null) {
        val close = { editing = null; revision += 1 }
        val page = enginePage(config)
        if (page in enginePages) {
            EngineSettings(carrier, s, close, providers, mcp, plugins, initialNamespace = page, current = current, local = local)
        } else {
            PluginSettings(carrier, s, close, current = current, local = local, initialConfig = config)
        }
    } else {
        BackHandler(onBack = onBack)
        DshSettingsScaffold(
            s.pluginsInventoryTitle, modifier = Modifier.testTag("plugin-inventory"),
            onNavigateBack = onBack, backContentDescription = s.commonBack,
            actions = {
                TextButton({ revision++ }, enabled = data != null || failed) { Text(s.pluginsRefresh) }
            },
        ) {
            if (data == null) {
                item {
                    if (failed) DshSettingsRow(s.pluginsInventoryReadFailed, value = s.commonRetry,
                        modifier = Modifier.testTag("inventory-retry"), onClick = { revision++ })
                    else DshSettingsRow(s.pluginsReadingPlugins)
                }
            } else {
                val presets = data.presets
                val chosen = if (showPresets) presets.find { it.id == selected }
                    ?: presets.find { it.isDefault } ?: presets.firstOrNull() else null
                item {
                    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        val errors = data.global.count { it.state == ComponentState.Failed }
                        Text(listOfNotNull(s.pluginsComponentCount(data.global.size.toLong()),
                            s.pluginsEnabledCount(data.global.count { it.state == ComponentState.Running }.toLong()),
                            s.pluginsErrorCount(errors.toLong()).takeIf { errors > 0 }).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall)
                        OutlinedTextField(query, { query = it }, placeholder = { Text(s.pluginsSearch) },
                            singleLine = true, modifier = Modifier.fillMaxWidth().testTag("inventory-search"),
                            trailingIcon = if (query.isEmpty()) null else {
                                { IconButton({ query = "" }) { Icon(DshIcons.Close, s.commonClear) } }
                            })
                        if (presets.isNotEmpty()) SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                            listOf(s.pluginsGlobalPlugins, s.pluginsAgentPresets).forEachIndexed { index, name ->
                                SegmentedButton(
                                    selected = (index == 1) == (chosen != null), onClick = { showPresets = index == 1 },
                                    modifier = Modifier.testTag("inventory-tab-$index"),
                                    shape = SegmentedButtonDefaults.itemShape(index, 2), icon = {},
                                ) { Text(name) }
                            }
                        }
                        if (chosen != null) Row(Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            for (preset in presets) FilterChip(chosen.id == preset.id, { selected = preset.id },
                                label = { Text(preset.label) })
                        }
                    }
                }
                if (chosen != null) {
                    val matches = chosen.rows.filter { it.matches(query) }
                    item {
                        when {
                            chosen.broken != null -> DshSettingsRow(s.pluginsPresetLoadFailed, subtitle = chosen.broken)
                            chosen.rows.isEmpty() -> DshSettingsRow(s.pluginsPresetNoPlugins)
                            matches.isEmpty() -> DshSettingsRow(s.pluginsNoMatchingPlugins)
                            else -> DshSettingsSection(title = chosen.label + " · " + matches.size) {
                                InventoryRows(s, matches) { details = it }
                            }
                        }
                    }
                } else {
                    val (groups, system) = data.groups(s, query)
                    if (groups.isEmpty() && system.isEmpty()) item {
                        DshSettingsRow(if (data.global.isEmpty()) s.pluginsNoPlugins else s.pluginsNoMatchingPlugins)
                    }
                    for ((title, rows) in groups) item {
                        DshSettingsSection(title = title) { InventoryRows(s, rows) { details = it } }
                    }
                    if (system.isNotEmpty()) item {
                        DshSettingsSection {
                            DshSettingsRow(s.pluginsSystemComponents, Modifier.testTag("inventory-system"),
                                value = s.pluginsCount(system.size.toLong()), onClick = { expanded = !expanded })
                            if (expanded) InventoryRows(s, system) { details = it }
                        }
                    }
                }
            }
        }
        details?.let { row ->
            ModalBottomSheet({ details = null }) {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp)) {
                    Text(s.pluginsDetailsTitle, style = MaterialTheme.typography.titleLarge)
                    DshSettingsRow(row.title, subtitle = row.description, value = row.state.label(s))
                    Text(row.module, style = MaterialTheme.typography.bodySmall)
                    row.source?.let { DshSettingsRow(s.pluginsSource, value = it) }
                    row.version?.let { DshSettingsRow(s.commonVersion, value = it) }
                    row.condition?.let { DshSettingsRow(s.pluginsDisableCondition, subtitle = it) }
                    if (row.enabledIn.isNotEmpty()) DshSettingsRow(s.pluginsProvidedByPreset,
                        subtitle = row.enabledIn.joinToString(s.pluginsListSeparator))
                    row.metadataError?.let { DshSettingsRow(s.pluginsPackageInfoError(it)) }
                    if (row.module == "dsh-voice-scribe") {
                        DshSettingsRow(s.voiceScribeTitle, onClick = { if (live()) { details = null; voice = row.entryId } })
                    }
                    if (data?.configuration?.any { it.entryId == row.rowId && (it.configurable || enginePage(it.entryId) in enginePages) } == true) {
                        DshSettingsRow(s.commonSettings, onClick = { if (live()) { details = null; editing = row.rowId } })
                    }
                }
            }
        }
    }
}

@Composable
private fun InventoryRows(s: L10n, rows: List<InventoryComponent>, open: (InventoryComponent) -> Unit) {
    rows.forEachIndexed { index, row ->
        if (index != 0) DshSettingsDivider()
        val status = row.state.label(s)
        DshSettingsRow(row.title, Modifier.testTag("inventory-row-" + row.entryId).semantics {
            contentDescription = s.pluginsInventorySemantics(row.title, status)
        }, subtitle = row.description, value = status, onClick = { open(row) })
    }
}

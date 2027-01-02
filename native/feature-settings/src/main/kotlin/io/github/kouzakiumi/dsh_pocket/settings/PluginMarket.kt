package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.protocol.readWhenReady
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import io.github.kouzakiumi.dsh_pocket.core.design.AskGuideButton
import io.github.kouzakiumi.dsh_pocket.core.design.GuideTopic
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsRow
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsScaffold
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsSection
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.FlutterSharedPrefsStore
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.FlutterSecureSecretStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

private const val ACCEPTED = "plugin_market_disclaimer_accepted_v1"
private const val COMMUNITY = "market.community.source"

internal class PluginMarketUiState {
    var source by mutableStateOf(MarketSource.Official)
    var community by mutableStateOf(MarketSource.Pro)
    var query by mutableStateOf("")
    var officialFilter by mutableStateOf(MarketFilter())
    var communityFilter by mutableStateOf(MarketFilter())
    var catalogs by mutableStateOf<Map<MarketSource, List<MarketEntry>>>(emptyMap())

    fun resolveDetail(name: String?, active: MarketSource): MarketEntry? {
        if (name == null) return null
        return catalogs[active]?.firstOrNull { it.name == name }
            ?: catalogs.values.asSequence().flatten().firstOrNull { it.name == name }
    }
}

@Composable
internal fun PluginMarket(
    strings: L10n, state: PluginSettingsState, onBack: () -> Unit, reload: () -> Unit,
    linked: String?, onInstalled: () -> Unit, commandOnly: Boolean = false,
    uiState: PluginMarketUiState = remember { PluginMarketUiState() },
    onSelect: (PluginChange) -> Unit,
) = with(strings) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    val prefs = remember(context) { FlutterSharedPrefsStore(context) }
    val scope = rememberCoroutineScope()
    var accepted by remember { mutableStateOf<Boolean?>(null) }
    val source = uiState.source
    val community = uiState.community
    var refresh by remember { mutableIntStateOf(0) }
    val query = uiState.query
    val official = source == MarketSource.Official
    val filter = if (official) uiState.officialFilter else uiState.communityFilter
    val activeSource = if (linked == null) source else community
    val catalog = uiState.catalogs[activeSource]
    var details by remember(linked) { mutableStateOf(linked) }
    var stats by remember { mutableStateOf(emptyMap<String, MarketCounts>()) }
    var choices by remember { mutableStateOf<Map<String, MarketChoice>?>(null) }
    val votes = remember(context) { MarketVotes(FlutterSecureSecretStore(context.applicationContext)) }
    var loading by remember { mutableStateOf(false) }
    var failed by remember(activeSource) { mutableStateOf(false) }
    var lastLocale by remember(linked) { mutableStateOf(locale.tag) }
    LaunchedEffect(prefs) {
        val (savedCommunity, consent) = withContext(Dispatchers.IO) {
            runCatching { prefs.string(COMMUNITY) }.getOrNull() to
                runCatching { prefs.boolean(ACCEPTED) }.getOrNull()
        }
        if (savedCommunity == MarketSource.Dshfind.key) uiState.community = MarketSource.Dshfind
        accepted = consent == true
    }
    if (accepted == false) {
        PluginPrompt(
            marketDisclaimerTitle, marketDisclaimerBody, marketDisclaimerAccept, marketDisclaimerLeave,
            onConfirm = {
                accepted = true
                scope.launch(Dispatchers.IO) { runCatching { prefs.putBoolean(ACCEPTED, true) } }
            },
            onDismiss = if (linked == null) onInstalled else onBack,
        )
    }
    LaunchedEffect(accepted, activeSource, refresh, locale.tag, linked) {
        if (accepted != true) return@LaunchedEffect
        if (lastLocale != locale.tag) {
            lastLocale = locale.tag
            uiState.catalogs = emptyMap()
        }
        loading = true
        failed = false
        try {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            @Suppress("DEPRECATION")
            val version = "${info.versionName}+${info.versionCode}"
            val loaded = readWhenReady({ isActive && accepted == true }) {
                loadMarket(activeSource, locale.tag, version, linked)
            }
            uiState.catalogs = uiState.catalogs + (activeSource to loaded)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            if (isActive) failed = true
        } finally {
            if (isActive) loading = false
        }
    }
    LaunchedEffect(accepted) {
        if (accepted == true) choices = marketChoices(prefs)
    }
    LaunchedEffect(accepted, refresh) {
        if (accepted == true) stats = loadMarketStats(prefs, refresh = refresh > 0)
    }

    val installed = remember(state.bundles) { state.bundles.associateBy { it.name } }
    val results = remember(catalog, query, filter, official, linked, stats) {
        if (linked != null) MarketResults(catalog.orEmpty().filter { it.name == linked }, emptyList(), emptyList(), 0)
        else filter.apply(catalog.orEmpty(), official, query, stats)
    }
    val entries = results.entries
    fun label(entry: MarketEntry): String {
        val prior = installed[entry.name]
        return when {
            !entry.sourceReady -> marketSectionFailed
            prior?.version in entry.withdrawn || entry.version in entry.withdrawn -> marketBlockedBadge
            entry.needsApp != null -> marketNeedsApp(entry.needsApp)
            prior?.installed == true -> if (entry.allowsInstall(prior)) marketUpdateAvailable else commonInstalled
            entry.risk == "high" -> marketRiskHigh
            entry.risk == "medium" -> marketRiskMedium
            else -> entry.version
        }
    }
    val detail = uiState.resolveDetail(details, activeSource)
    if (detail != null) {
        val name = detail.name
        val target = "plugin:$name"
        val vote = MarketVote(choices?.get(target) ?: MarketChoice(), stats[name] ?: MarketCounts())
        MarketDetails(
            strings, detail, installed[name], label(detail), state.loading || state.busyKeys.isNotEmpty(),
            vote, choices != null,
            send = { next, like -> votes.send(name, next, like, prefs) },
            onConfirmed = { confirmed ->
                choices = choices.orEmpty() + (target to confirmed.choice)
                stats = stats + (name to confirmed.counts)
            },
            onSelect = onSelect,
            commandOnly = commandOnly,
            onDismiss = { if (linked == null) details = null else onBack() },
        )
    }
    DshSettingsScaffold(
        title = if (linked == null) pluginsTitle else pluginsDetailsTitle,
        onNavigateBack = onBack, backContentDescription = commonBack,
        actions = {
            if (linked == null) AskGuideButton(GuideTopic.Plugins, askAiTooltip, enabled = state.busyKeys.isEmpty())
            TextButton(enabled = accepted == true, onClick = { refresh++; reload() }) { Text(pluginsRefresh) }
        },
    ) {
        if (accepted == null) {
            if (linked == null) item { PluginTabs(strings, market = true, onInstalled) }
            item { DshSettingsRow(pluginsMarketLoading, trailing = { CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) }) }
            return@DshSettingsScaffold
        }
        if (accepted == false) {
            if (linked == null) item { PluginTabs(strings, market = true, onInstalled) }
            return@DshSettingsScaffold
        }
        if (linked == null) item { PluginTabs(strings, market = true, onInstalled) }
        if (linked == null) item {
            Column(Modifier.padding(horizontal = 16.dp)) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(source == MarketSource.Official, { uiState.source = MarketSource.Official }, { Text(marketViewOfficial) })
                    FilterChip(source != MarketSource.Official, { uiState.source = uiState.community }, { Text(marketViewCommunity) })
                }
                if (!official) {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (next in listOf(MarketSource.Pro, MarketSource.Dshfind)) {
                            FilterChip(source == next, {
                                if (source != next) {
                                    uiState.source = next
                                    uiState.community = next
                                    uiState.communityFilter = uiState.communityFilter.reset()
                                    scope.launch(Dispatchers.IO) { runCatching { prefs.putString(COMMUNITY, next.key) } }
                                }
                            }, { Text(if (next == MarketSource.Pro) marketSourcePro else marketSourceDshfind) })
                        }
                    }
                    Text(
                        if (source == MarketSource.Pro) marketSourceNotePro else marketSourceNoteDshfind,
                        style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(bottom = 12.dp),
                    )
                }
                OutlinedTextField(
                    value = query, onValueChange = { uiState.query = it }, singleLine = true,
                    placeholder = { Text(pluginsSearch) }, modifier = Modifier.fillMaxWidth(),
                )
                MarketFilterRows(strings, results, filter, official) {
                    if (official) uiState.officialFilter = it else uiState.communityFilter = it
                }
            }
        }
        if (state.error != null) item { PluginListRetry(strings, state.error, retry = reload) }
        if (loading && catalog != null) item {
            LinearProgressIndicator(Modifier.fillMaxWidth().testTag("market-refreshing"))
        }
        if (failed && catalog != null) item {
            DshSettingsRow(pluginsMarketLoadFailed, value = commonRetry, onClick = { refresh++ })
        }
        when {
            catalog == null && failed -> item { DshSettingsRow(pluginsMarketLoadFailed, value = commonRetry, onClick = { refresh++ }) }
            catalog == null -> item { DshSettingsRow(pluginsMarketLoading, trailing = { CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) }) }
            entries.isEmpty() -> item {
                DshSettingsSection {
                    DshSettingsRow(if (linked == null) marketNoFilteredPlugins else marketLinkNotFound(linked))
                }
            }
            else -> items(entries, key = { it.name }) { entry ->
                DshSettingsSection(Modifier.padding(vertical = 4.dp)) {
                    val metrics = marketMetrics(stats[entry.name], choices?.get("plugin:" + entry.name)?.liked == true)
                    DshSettingsRow(
                        title = entry.title, value = label(entry),
                        leading = { PluginAvatar(entry.name, entry.title, entry.icon ?: installed[entry.name]?.meta?.icon, 40) },
                        subtitle = listOfNotNull(metrics, entry.name + " · " + entry.summary).joinToString("\n"),
                        modifier = Modifier.testTag("market-row:" + entry.name), onClick = { details = entry.name },
                    )
                }
            }
        }
    }
}

@Composable
internal fun MarketFilterRows(
    s: L10n, results: MarketResults, filter: MarketFilter, official: Boolean, change: (MarketFilter) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    fun orderLabel(order: MarketOrder) = when (order) {
        MarketOrder.Default -> s.marketSortDefault
        MarketOrder.Trending -> s.marketSortTrending
        MarketOrder.Downloads -> s.marketSortDownloads
        MarketOrder.Likes -> s.marketSortLikes
        MarketOrder.Newest -> s.marketSortNewest
    }
    val gap = Arrangement.spacedBy(8.dp)
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = gap) {
        if (official) {
            for ((section, title) in listOf(null to s.marketSectionAll,
                MarketSection.Official to s.marketSectionOfficial, MarketSection.Adapted to s.marketSectionAdapted)) {
                FilterChip(filter.section == section, { change(filter.copy(section = section)) }, { Text(title) })
            }
        } else if (results.hidden > 0 || filter.web) {
            TextButton(onClick = { change(filter.copy(web = !filter.web)) }) {
                Text(if (filter.web) s.pluginsHideWeb else s.pluginsShowWebCount(results.hidden.toLong()))
            }
        }
        Box {
            TextButton(onClick = { expanded = true }, modifier = Modifier.testTag("market-sort")) {
                Text(s.marketSortLabel + " · " + orderLabel(filter.order))
            }
            DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
                for (order in MarketOrder.entries) DropdownMenuItem(
                    text = { Text(orderLabel(order)) },
                    onClick = { expanded = false; change(filter.copy(order = order)) },
                )
            }
        }
        if (filter.active) TextButton(onClick = { change(filter.reset()) }) { Text(s.marketResetFilters) }
    }
    if (results.categories.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = gap) {
        FilterChip(filter.category == null, { change(filter.copy(category = null)) }, { Text(s.marketAllCategories) })
        for (category in results.categories) {
            FilterChip(filter.category == category.id, { change(filter.copy(category = category.id)) }, { Text(category.text) })
        }
    }
    if (results.tags.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = gap) {
        for (tag in results.tags) {
            val selected = tag.id in filter.tags
            FilterChip(selected, {
                change(filter.copy(tags = if (selected) filter.tags - tag.id else filter.tags + tag.id))
            }, { Text(tag.text) })
        }
    }
}

@Composable
internal fun PluginTabs(strings: L10n, market: Boolean, onSwitch: () -> Unit) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        listOf(strings.commonInstalled, strings.pluginsMarketTitle).forEachIndexed { index, label ->
            val selected = market == (index == 1)
            SegmentedButton(
                selected = selected, onClick = { if (!selected) onSwitch() },
                shape = SegmentedButtonDefaults.itemShape(index, 2),
                modifier = Modifier.testTag(if (index == 0) "plugins-installed" else "plugins-market"),
                icon = {},
            ) { Text(label) }
        }
    }
}

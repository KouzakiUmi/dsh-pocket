package io.github.kouzakiumi.dsh_pocket.settings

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
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.FlutterSharedPrefsStore
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.FlutterSecureSecretStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val ACCEPTED = "plugin_market_disclaimer_accepted_v1"
private const val COMMUNITY = "market.community.source"

@Composable
internal fun PluginMarket(
    strings: L10n, state: PluginSettingsState, onBack: () -> Unit, reload: () -> Unit,
    linked: String?, onInstalled: () -> Unit, commandOnly: Boolean = false, onSelect: (PluginChange) -> Unit,
) = with(strings) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    val prefs = remember(context) { FlutterSharedPrefsStore(context) }
    val scope = rememberCoroutineScope()
    var accepted by remember { mutableStateOf<Boolean?>(null) }
    var source by remember { mutableStateOf(MarketSource.Official) }
    var community by remember { mutableStateOf(MarketSource.Pro) }
    var refresh by remember { mutableIntStateOf(0) }
    var query by remember { mutableStateOf("") }
    var officialFilter by remember { mutableStateOf(MarketFilter()) }
    var communityFilter by remember { mutableStateOf(MarketFilter()) }
    val official = source == MarketSource.Official
    val filter = if (official) officialFilter else communityFilter
    var details by remember(source, refresh, linked) { mutableStateOf(linked) }
    var stats by remember { mutableStateOf(emptyMap<String, MarketCounts>()) }
    var choices by remember { mutableStateOf<Map<String, MarketChoice>?>(null) }
    val votes = remember(context) { MarketVotes(FlutterSecureSecretStore(context.applicationContext)) }
    var catalog by remember(source, refresh) { mutableStateOf<List<MarketEntry>?>(null) }
    var failed by remember(source, refresh) { mutableStateOf(false) }
    LaunchedEffect(prefs) {
        withContext(Dispatchers.IO) {
            if (runCatching { prefs.string(COMMUNITY) }.getOrNull() == MarketSource.Dshfind.key) {
                community = MarketSource.Dshfind
            }
            accepted = runCatching { prefs.boolean(ACCEPTED) }.getOrNull() == true
        }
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
    LaunchedEffect(accepted, source, refresh, locale.tag) {
        if (accepted != true) return@LaunchedEffect
        try {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            @Suppress("DEPRECATION")
            val version = "${info.versionName}+${info.versionCode}"
            catalog = loadMarket(if (linked == null) source else community, locale.tag, version, linked)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            failed = true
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
    val detail = details?.let { name -> catalog?.firstOrNull { it.name == name } }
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
        if (accepted != true) return@DshSettingsScaffold
        if (linked == null) item { PluginTabs(strings, market = true, onInstalled) }
        if (linked == null) item {
            Column(Modifier.padding(horizontal = 16.dp)) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(source == MarketSource.Official, { source = MarketSource.Official }, { Text(marketViewOfficial) })
                    FilterChip(source != MarketSource.Official, { source = community }, { Text(marketViewCommunity) })
                }
                if (!official) {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (next in listOf(MarketSource.Pro, MarketSource.Dshfind)) {
                            FilterChip(source == next, {
                                if (source != next) {
                                    source = next
                                    community = next
                                    communityFilter = communityFilter.reset()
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
                    value = query, onValueChange = { query = it }, singleLine = true,
                    placeholder = { Text(pluginsSearch) }, modifier = Modifier.fillMaxWidth(),
                )
                MarketFilterRows(strings, results, filter, official) {
                    if (official) officialFilter = it else communityFilter = it
                }
            }
        }
        if (state.error != null) item { DshSettingsRow(pluginsListReadFailed, value = commonRetry, onClick = reload) }
        when {
            failed -> item { DshSettingsRow(pluginsMarketLoadFailed, value = commonRetry, onClick = { refresh++ }) }
            catalog == null -> item { DshSettingsRow(pluginsMarketLoading, trailing = { CircularProgressIndicator() }) }
            entries.isEmpty() -> item {
                DshSettingsRow(if (linked == null) marketNoFilteredPlugins else marketLinkNotFound(linked))
            }
            else -> items(entries, key = { it.name }) { entry ->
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

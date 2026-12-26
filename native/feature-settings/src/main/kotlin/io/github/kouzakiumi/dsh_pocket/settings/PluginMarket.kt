package io.github.kouzakiumi.dsh_pocket.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsRow
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsScaffold
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.FlutterSharedPrefsStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val ACCEPTED = "plugin_market_disclaimer_accepted_v1"
private const val COMMUNITY = "market.community.source"

@Composable
internal fun PluginMarket(
    strings: L10n, state: PluginSettingsState, onBack: () -> Unit, reload: () -> Unit,
    linked: String?, onSelect: (PluginChange) -> Unit,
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
    var showWeb by remember { mutableStateOf(false) }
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
            onDismiss = onBack,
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

    val installed = remember(state.bundles) { state.bundles.associateBy { it.name } }
    val count = remember(catalog) { catalog.orEmpty().count { it.webOnly } }
    val entries = remember(catalog, query, showWeb, linked) {
        if (linked != null) return@remember catalog.orEmpty().filter { it.name == linked }
        val terms = query.lowercase().trim().split(Regex("\\s+"))
        catalog.orEmpty().filter { entry -> (showWeb || !entry.webOnly) && terms.all(entry.search::contains) }
    }
    DshSettingsScaffold(
        title = if (linked == null) pluginsMarketTitle else pluginsDetailsTitle,
        onNavigateBack = onBack, backContentDescription = commonBack,
        actions = {
            TextButton(enabled = accepted == true, onClick = { refresh++; reload() }) { Text(pluginsRefresh) }
        },
    ) {
        if (accepted != true) return@DshSettingsScaffold
        if (linked == null) item {
            Column(Modifier.padding(horizontal = 16.dp)) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(source == MarketSource.Official, { source = MarketSource.Official }, { Text(marketViewOfficial) })
                    FilterChip(source != MarketSource.Official, { source = community }, { Text(marketViewCommunity) })
                    if (source != MarketSource.Official) {
                        TextButton(onClick = {
                            val next = if (source == MarketSource.Pro) MarketSource.Dshfind else MarketSource.Pro
                            source = next
                            community = next
                            scope.launch(Dispatchers.IO) { runCatching { prefs.putString(COMMUNITY, next.key) } }
                        }) { Text(marketSwitchSource) }
                    }
                }
                if (source != MarketSource.Official) Text(
                    if (source == MarketSource.Pro) marketSourceNotePro else marketSourceNoteDshfind,
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(bottom = 12.dp),
                )
                OutlinedTextField(
                    value = query, onValueChange = { query = it }, singleLine = true,
                    placeholder = { Text(pluginsSearch) }, modifier = Modifier.fillMaxWidth(),
                )
                if (count > 0) TextButton(onClick = { showWeb = !showWeb }) {
                    Text(if (showWeb) pluginsHideWeb else pluginsShowWebCount(count.toLong()))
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
                val prior = installed[entry.name]
                val label = when {
                    !entry.sourceReady -> marketSectionFailed
                    prior?.version in entry.withdrawn -> marketBlockedBadge
                    entry.version in entry.withdrawn -> marketBlockedBadge
                    entry.needsApp != null -> marketNeedsApp(entry.needsApp)
                    prior?.installed == true -> if (entry.allowsInstall(prior)) marketUpdateAvailable else commonInstalled
                    entry.risk == "high" -> marketRiskHigh
                    entry.risk == "medium" -> marketRiskMedium
                    else -> entry.version
                }
                if (linked != null) {
                    DshSettingsRow(entry.title, subtitle = entry.summary, value = label)
                    DshSettingsRow(pluginsSource, subtitle = entry.target.spec)
                    DshSettingsRow(pluginsDetailsTitle, subtitle = entry.name,
                        enabled = !state.loading, onClick = { onSelect(PluginChange(prior, entry)) })
                } else DshSettingsRow(
                    title = entry.title, subtitle = "${entry.name} · ${entry.summary}", value = label,
                    enabled = !state.loading, onClick = { onSelect(PluginChange(prior, entry)) },
                )
            }
        }
    }
}

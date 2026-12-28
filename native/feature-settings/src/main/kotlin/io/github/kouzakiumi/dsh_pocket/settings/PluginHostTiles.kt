package io.github.kouzakiumi.dsh_pocket.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.chat.LocalHostUiConfig
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.FlutterSharedPrefsStore
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Keep only the registration key. Recheck the plugin and its host when the destination mounts. */
class PluginHostPage internal constructor(
    internal val owner: PresetOwnerKey, internal val preferenceHost: String?, internal val features: Boolean,
    internal val id: String,
)

internal data class PluginHostRow(
    val id: String, val title: String, val subtitle: String? = null, val panel: ConversationPanelEntry? = null,
    val seam: PluginSeam? = null, val config: PluginConfigEntrySummary? = null,
)

internal data class PluginHostCatalog(
    val bundles: List<PluginBundle> = emptyList(), val plugins: ConversationPlugins = ConversationPlugins(),
    val configs: List<PluginConfigEntrySummary> = emptyList(), val failed: Boolean = false,
    // Include installed bundles without a visible settings page. A panel count would under-report these.
    val installed: Int? = null,
) {
    fun rows(features: Boolean, seats: PluginSeats, s: L10n, web: Boolean): List<PluginHostRow> {
        val enabled = bundles.filter { it.canOpenInPane() }.associateBy { it.name }
        val locale = s.locale.tag
        if (features) {
            val panels = plugins.panels.filter { it.features && it.pkg in enabled && seats.native(MAIN, it.pkg) }
            val owners = panels.map { it.pkg }.toSet()
            fun summary(name: String?, pkg: String, title: String) =
                name?.takeUnless { it.isBlank() || it == pkg || it == title } ?: s.catalogPluginPanel
            val native = panels.map {
                PluginHostRow(it.key, it.title, summary(it.source, it.pkg, it.title), panel = it.copy(sessionScoped = false))
            }
            if (!web) return native
            return native + plugins.globalPages.mapNotNull { page ->
                val bundle = enabled[page.pkg] ?: return@mapNotNull null
                if (page.pkg in owners || seats[MAIN, page.pkg] == "hidden") return@mapNotNull null
                val seam = PluginSeam(page.island(""), page.title, webOnly = !seats.embed(MAIN, page.pkg))
                PluginHostRow(page.key, page.title, summary(bundle.title(locale), page.pkg, page.title), seam = seam)
            }
        }

        val forms = configs.filter { it.configurable && it.entryId.isNotBlank() }.groupBy { config ->
            config.packageName ?: bundles.firstOrNull { b ->
                b.name == config.entryId || b.rows.any { it.entryId == config.entryId }
            }?.name
        }
        val results = linkedMapOf<String, PluginHostRow>()
        fun addForm(bundle: PluginBundle, entry: PluginConfigEntrySummary) {
            val title = entry.label?.resolve(locale)?.takeIf { it.isNotBlank() } ?: bundle.title(locale)
            val row = PluginHostRow("config|" + bundle.name + "|" + entry.entryId, title, s.stateConfigLabel, config = entry)
            results.putIfAbsent(row.id, row)
        }
        // A package can register several separate settings pages. Claim it only after each level:
        // settings entries, bundle config, then row config. Explicit hides also claim their level.
        val claimed = mutableSetOf<String>()
        val slots = plugins.webSlots
        if (slots != null) for (group in listOf(listOf(SETTINGS_SECTION, GENERAL_ITEM)) + configSlots.map { listOf(it) }) {
            val level = mutableSetOf<String>()
            for (slot in group) for (item in slots.seatOccupants(slot, enabled.keys)) {
                val pkg = item.field("package") ?: continue
                if (pkg in claimed || item.flag("inferred")) continue
                val mode = seats[slot, pkg]
                if (mode != null) level.add(pkg)
                if (mode == "hidden") continue
                val bundle = enabled.getValue(pkg)
                val cell = item.field("cell").orEmpty()
                if (slot != GENERAL_ITEM && (mode == "native" || mode == null && !web)) {
                    val matched = forms[pkg].orEmpty().filter {
                        when (slot) {
                            SETTINGS_SECTION -> cell == pkg || cell == it.entryId
                            "plugins.row.config" -> cell.substringAfterLast('#') == it.entryId
                            else -> true
                        }
                    }
                    if (matched.isNotEmpty()) {
                        matched.forEach { addForm(bundle, it) }
                        level.add(pkg)
                        continue
                    }
                }
                if (!web) continue
                val labels = LocalizedPluginText.fromJson(item["label"])
                val title = labels?.resolve(locale)?.caption(80)?.takeIf { it.isNotBlank() } ?: bundle.title(locale)
                val spec = PluginIsland(slot, pkg, cell, null, labels?.all.orEmpty().toList())
                val page = PluginSeam(spec, title, webOnly = mode == "web" || cell.isBlank())
                results.putIfAbsent(page.id, PluginHostRow(page.id, title, seam = page))
                level.add(pkg)
            }
            claimed.addAll(level)
        }
        for ((pkg, bundle) in enabled) {
            if (pkg !in claimed && seats[SETTINGS_SECTION, pkg] == null) forms[pkg]?.forEach { addForm(bundle, it) }
        }
        return results.values.toList()
    }
}

@Composable
private fun pluginHostCatalog(
    host: PresetHost, scope: PaneScope, web: PluginWebHost?, features: Boolean, retry: Int,
): PluginHostCatalog? {
    val context = LocalContext.current
    val revision = pluginSurfaceRevision.longValue
    val state by produceState<PluginHostCatalog?>(null, host, retry, revision) {
        try {
            host.verify()
            val api = CarrierPluginSettingsGateway(host.carrier, host::live)
            val installed = if (api.capabilities().canListBundles) api.listBundles() else emptyList()
            val bundles = installed.filter { it.canOpenInPane() }
            if (bundles.isEmpty()) {
                value = PluginHostCatalog(installed = installed.size)
                return@produceState
            }
            var failed = false
            val configs = if (features) emptyList() else try {
                api.listPluginConfig().orEmpty()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                failed = true
                emptyList()
            }
            host.verify()
            val plugins = try {
                when {
                    web == null -> ConversationPlugins()
                    !features -> conversationPluginsFrom(bundles, web.pluginInventory(scope.local, host::live), null, scope.locale)
                    else -> {
                        val hidden = withContext(Dispatchers.IO) {
                            val raw = FlutterSharedPrefsStore(context).string("native_plugins.off")
                            hiddenConversationPanels(raw, scope.preferenceHost)
                        }
                        val all = web.conversationPlugins(scope.local, scope.locale, bundles, scope.version, current = host::live)
                        all.copy(panels = all.panels.filterNot { it.pkg in hidden })
                    }
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                failed = true
                ConversationPlugins()
            }
            host.verify()
            value = PluginHostCatalog(bundles, plugins, configs, failed, installed.size)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            if (host.live()) value = PluginHostCatalog(failed = true)
        }
    }
    return state
}

@Composable
fun PluginHostTiles(
    carrier: DshCarrier, strings: L10n, current: () -> Boolean, local: Boolean, web: PluginWebHost?,
    safeMode: Boolean, preferenceHost: String?, features: Boolean,
    management: (@Composable (Int?) -> Unit)? = null, onOpen: (PluginHostPage) -> Unit,
) {
    if (safeMode || !current() || features && web == null) {
        management?.invoke(null)
        return
    }
    val scope = paneScope(carrier, "", strings.locale.tag, local, preferenceHost)
    val seats = LocalHostUiConfig.current.pluginSeats(scope.preferenceHost)
    key(scope, web, features) {
        val host = rememberPaneHost(carrier, current)
        var retry by remember { mutableIntStateOf(0) }
        val catalog = pluginHostCatalog(host, scope, web, features, retry)
        val views = PluginWebHost.views
        val render = web != null && views != null
        val rows = remember(catalog, seats, render) { catalog?.rows(features, seats, strings, render).orEmpty() }
        // Native declarations above are independent of WebView and of the browser's occupancy report.
        val boot = catalog?.plugins?.probeBoot
        if (boot != null && web != null && views != null && boot !in web.probedBoots) key(boot) {
            fun finish() {
                if (host.live() && web.probedBoots.add(boot)) retry++
            }
            Box(Modifier.size(0.dp).clipToBounds().clearAndSetSemantics {}) {
                // Clip the probe, not the web layout: the client must boot at a phone-sized viewport.
                Box(Modifier.requiredSize(360.dp, 640.dp)) {
                    PluginWebFrame(web, views, null, null, local, strings, host::live,
                        island = PluginIsland("probe", "", "", null, probeBoot = boot),
                        onIslandReady = ::finish, onIslandFailure = ::finish)
                }
            }
        }
        PluginHostRows(strings, catalog, rows, management, retry = { if (host.live()) retry++ }) { id ->
            if (host.live()) onOpen(PluginHostPage(scope.owner, scope.preferenceHost, features, id))
        }
    }
}

/** The hub owns the capabilities section. Only the standalone catalogue needs a section of its own. */
@Composable
internal fun PluginHostRows(
    strings: L10n, catalog: PluginHostCatalog?, rows: List<PluginHostRow>,
    management: (@Composable (Int?) -> Unit)?, retry: () -> Unit, open: (String) -> Unit,
) {
    management?.invoke(catalog?.installed?.takeIf { it > 0 })
    val failed = catalog?.failed == true
    if (rows.isEmpty() && !failed) return
    val entries: @Composable () -> Unit = {
        if (failed) {
            if (management != null) DshSettingsDivider(indented = true)
            DshSettingsRow(strings.pluginsListReadFailed, value = strings.commonRetry, onClick = retry)
        }
        for (row in rows) {
            if (management != null) DshSettingsDivider(indented = true)
            DshSettingsRow(row.title, Modifier.testTag("plugin-seat:" + row.id),
                subtitle = row.subtitle, value = if (row.seam?.webOnly == true) strings.commonWeb else null,
                leading = { PluginIcon(20) }, onClick = { open(row.id) })
        }
    }
    if (management != null) entries() else DshSettingsSection(title = strings.catalogPlugins) { entries() }
}

@Composable
fun PluginHostPageContent(
    page: PluginHostPage, carrier: DshCarrier, strings: L10n, current: () -> Boolean, local: Boolean,
    web: PluginWebHost?, safeMode: Boolean, preferenceHost: String?, onBack: () -> Unit,
) {
    val scope = paneScope(carrier, "", strings.locale.tag, local, preferenceHost)
    BackHandler(onBack = onBack)
    if (safeMode || page.owner != scope.owner || page.preferenceHost != scope.preferenceHost || !current()) {
        LaunchedEffect(page) { onBack() }
        return
    }
    val seats = LocalHostUiConfig.current.pluginSeats(scope.preferenceHost)
    key(scope, web, page) {
        val host = rememberPaneHost(carrier, current)
        var retry by remember { mutableIntStateOf(0) }
        val catalog = pluginHostCatalog(host, scope, web, page.features, retry)
        val views = PluginWebHost.views
        val row = remember(catalog, seats, views) {
            catalog?.rows(page.features, seats, strings, web != null && views != null)?.singleOrNull { it.id == page.id }
        }
        val seam = row?.seam
        var browser by remember(seam) { mutableStateOf(false) }
        when {
            // A full-height lazy item below a large title makes the loading page
            // scrollable. Keep the spinner in the space below the fixed header.
            catalog == null -> PluginIslandViewport(strings.catalogPlugins, strings, onBack) {
                CircularProgressIndicator(Modifier.testTag(PluginSettingsTags.Loading))
            }
            row?.config != null -> PluginHostForm(host, row.config, strings, onBack)
            seam != null && web != null && views != null -> {
                if (browser) AuthenticatedWeb(web, views, null, null, local, strings, host::live,
                    onClose = { browser = false }, landing = seam.spec)
                else PluginSeamPage(seam, scope.preferenceHost, true, web, views, local, strings, host::live,
                    onBack = onBack, onWeb = { browser = true })
            }
            row?.panel != null && web != null -> {
                val runtime = rememberPluginRuntime(host, scope, web, strings, catalog.plugins)
                DshSettingsScaffold(row.title, onNavigateBack = onBack, backContentDescription = strings.commonBack,
                    contentPadding = PaddingValues(0.dp)) {
                    // The scaffold owns scrolling, including the large title and the entire native form.
                    item(key = row.id) { NativeConversationPanel(row.panel, runtime, inline = true) }
                }
            }
            else -> DshSettingsScaffold(strings.catalogPlugins, onNavigateBack = onBack,
                backContentDescription = strings.commonBack) {
                item {
                    if (catalog.failed) DshSettingsRow(strings.pluginsListReadFailed, value = strings.commonRetry,
                        onClick = { if (host.live()) retry++ })
                    else DshSettingsRow(strings.catalogSeatGone)
                }
            }
        }
    }
}

@Composable
private fun PluginHostForm(host: PresetHost, form: PluginConfigEntrySummary, strings: L10n, onBack: () -> Unit) {
    val jobs = rememberCoroutineScope()
    val controller = remember(host, form.entryId) {
        PluginSettingsController(CarrierPluginSettingsGateway(host.carrier, host::live), jobs, initialConfig = form.entryId)
    }
    DisposableEffect(controller) {
        controller.openConfig(form.entryId)
        onDispose { controller.cancel() }
    }
    val state by controller.state.collectAsState()
    if (state.page is PluginScreenPage.Config) PluginSettingsContent(
        state.copy(configSummaries = mapOf(form.entryId to form)), strings, onBack,
        onRefresh = { controller.openConfig(form.entryId) }, onQueryChange = controller::updateQuery,
        onOpenDetail = controller::openDetail, onOpenConfig = controller::openConfig,
        onToggleBundle = controller::toggleBundle, onTogglePlugin = controller::togglePlugin,
        onDraftChange = controller::setDraftValue, onDraftUnset = controller::unsetDraftValue,
        onDiscardDraft = controller::discardDraft, onSaveConfig = controller::saveConfig,
        onDismissNotice = controller::dismissNotice,
    )
}

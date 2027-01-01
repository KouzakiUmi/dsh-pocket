package io.github.kouzakiumi.dsh_pocket.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.chat.LocalHostUiConfig
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.FlutterSharedPrefsStore
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.core.protocol.readWhenReady
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Keep the registration key and the clicked Web label. Recheck the plugin and host on entry. */
class PluginHostPage internal constructor(
    internal val owner: PresetOwnerKey, internal val preferenceHost: String?, internal val features: Boolean,
    internal val id: String, internal val webSelected: Boolean = false, internal val title: String? = null,
)

internal data class PluginHostRow(
    val id: String, val title: String, val subtitle: String? = null, val panel: ConversationPanelEntry? = null,
    val seam: PluginSeam? = null, val config: PluginConfigEntrySummary? = null,
    val pkg: String = id, val icon: String? = null,
)

internal data class PluginHostCatalog(
    val bundles: List<PluginBundle> = emptyList(), val plugins: ConversationPlugins = ConversationPlugins(),
    val configs: List<PluginConfigEntrySummary> = emptyList(), val failure: PluginLoadFailure? = null,
    // Include installed bundles without a visible settings page. A panel count would under-report these.
    val installed: Int? = null,
    val webRevision: String? = null,
) {
    val failed get() = failure != null

    /** Only a new host report can validate a Web seat. An unchanged boot needs manual retry. */
    fun afterProbe(boot: String?): PluginHostCatalog =
        if (!failed && boot != null && boot == plugins.probeBoot) copy(failure = PluginLoadFailure.Other) else this

    fun embeddedSetting(id: String, seats: PluginSeats, strings: L10n): PluginIsland? {
        val seam = rows(false, seats, strings, web = true).singleOrNull { it.id == id }?.seam ?: return null
        return seam.spec.takeUnless { seam.webOnly || seats[it.slot, it.pkg] == "native" }
    }

    fun rows(features: Boolean, seats: PluginSeats, s: L10n, web: Boolean): List<PluginHostRow> {
        val enabled = bundles.filter { it.canOpenInPane() }.associateBy { it.name }
        val locale = s.locale.tag
        if (features) {
            val panels = plugins.panels.filter { it.features && it.pkg in enabled && seats.native(MAIN, it.pkg) }
            val owners = panels.map { it.pkg }.toSet()
            fun summary(name: String?, pkg: String, title: String) =
                name?.takeUnless { it.isBlank() || it == pkg || it == title } ?: s.catalogPluginPanel
            val native = panels.map {
                PluginHostRow(it.key, it.title, summary(it.source, it.pkg, it.title), panel = it.copy(sessionScoped = false),
                    pkg = it.pkg, icon = it.icon ?: enabled[it.pkg]?.meta?.icon)
            }
            if (!web) return native
            return native + plugins.globalPages.mapNotNull { page ->
                val bundle = enabled[page.pkg] ?: return@mapNotNull null
                if (page.pkg in owners || seats[MAIN, page.pkg] == "hidden") return@mapNotNull null
                val seam = PluginSeam(page.island(""), page.title, webOnly = !seats.embed(MAIN, page.pkg))
                PluginHostRow(page.key, page.title, summary(bundle.title(locale), page.pkg, page.title), seam = seam,
                    pkg = page.pkg, icon = page.icon ?: bundle.meta?.icon)
            }
        }

        val uploadIds = uploadEntryIds(bundles, configs)
        val forms = configs.filter { it.configurable && it.entryId.isNotBlank() && it.entryId !in uploadIds }.groupBy { config ->
            config.packageName ?: bundles.firstOrNull { b ->
                b.name == config.entryId || b.rows.any { it.entryId == config.entryId }
            }?.name
        }
        val results = linkedMapOf<String, PluginHostRow>()
        fun addForm(bundle: PluginBundle, entry: PluginConfigEntrySummary) {
            val title = entry.label?.resolve(locale)?.takeIf { it.isNotBlank() } ?: bundle.title(locale)
            val row = PluginHostRow("config|" + bundle.name + "|" + entry.entryId, title, s.stateConfigLabel,
                config = entry, pkg = bundle.name, icon = bundle.meta?.icon)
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
                if (dshUploadModule(cell.substringAfterLast('#')) || cell.substringAfterLast('#') in uploadIds) continue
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
                results.putIfAbsent(page.id, PluginHostRow(page.id, title, seam = page, pkg = pkg,
                    icon = item.field("icon")?.takeIf { pluginGlyph(it) != null } ?: bundle.meta?.icon))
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

/** At most one successful declaration snapshot per surface, owned by a single shell login.
 * User seat preferences and actual availability are still evaluated at render/open time. */
class PluginHostDirectory {
    private data class Entry(
        val scope: PaneScope, val web: PluginWebHost?, val revision: Long, val catalog: PluginHostCatalog,
        val access: PluginWebHost.PanelAccess? = web?.panelAccess,
    )
    private val entries = mutableMapOf<Boolean, Entry>()

    internal fun read(scope: PaneScope, web: PluginWebHost?, features: Boolean, revision: Long): PluginHostCatalog? =
        entries[features]?.takeIf { it.scope == scope && it.web === web && it.revision == revision &&
            it.access === web?.panelAccess }?.catalog

    internal fun forget(scope: PaneScope, web: PluginWebHost?, features: Boolean, revision: Long) {
        if (read(scope, web, features, revision) != null) entries.remove(features)
    }

    internal fun publish(
        scope: PaneScope, web: PluginWebHost?, features: Boolean, revision: Long, catalog: PluginHostCatalog,
        detailOnly: Boolean = false,
    ) {
        if (revision != pluginSurfaceRevision.longValue) return
        // An unreported Web boot is provisional. Never let it outlive this entry in
        // the list, even when the user left before the offscreen probe completed.
        if (catalog.failed || catalog.plugins.probeBoot != null || catalog.plugins.pendingPanels.isNotEmpty()) {
            forget(scope, web, features, revision)
        } else if (detailOnly) {
            // Keep the complete directory only for unchanged registrations. A single page
            // lacks the native forms and must never replace the settings list.
            val previous = read(scope, web, features, revision)
            if (previous?.copy(configs = emptyList()) != catalog) forget(scope, web, features, revision)
        } else entries[features] = Entry(scope, web, revision, catalog)
    }
}

internal class PluginHostVisit(
    val catalog: PluginHostCatalog, val firstPage: PluginFirstPage? = null, val detailOnly: Boolean = false,
)

/** A known embedded setting cannot select a native config form. The directory can save a
 * second bundle/schema scan, but only a fresh signed inventory can grant this visit. */
internal suspend fun readLocalPluginSetting(
    api: PluginSettingsGateway, web: PluginWebHost, locale: String, current: () -> Boolean,
    bundles: List<PluginBundle>, installed: Int, previous: PluginHostCatalog?,
    target: (PluginHostCatalog) -> PluginIsland?, resources: (PluginIsland) -> Pair<String, IslandAssets?>,
): PluginHostVisit {
    val configure = api.capabilities().canConfigure
    val detailOnly = configure && previous != null && !previous.failed && previous.plugins.probeBoot == null &&
        !previous.webRevision.isNullOrBlank() && previous.installed == installed &&
        previous.bundles == bundles && target(previous) != null
    var firstPage: PluginFirstPage? = null
    var revision: String? = null
    val access = web.panelAccess
    val (plugins, configs) = try {
        readPluginDeclarations(api, current, configure && !detailOnly) {
            val (pages, prepared) = web.prepareLocalEntry(current, { inventory ->
                val pages = conversationPluginsFrom(bundles, inventory, null, locale)
                revision = inventory.field("currentRev")
                pages to target(PluginHostCatalog(bundles, pages))
            }, resources)
            firstPage = prepared
            pages
        }
    } catch (failure: Exception) {
        if (failure !is CancellationException && failure.revokesPluginAccess() &&
            current() && access === web.panelAccess) web.clearPanelAccess(failure.pluginLoadFailure())
        throw failure
    }
    val failure = (plugins.exceptionOrNull() ?: configs.exceptionOrNull())?.pluginLoadFailure()
    val catalog = PluginHostCatalog(bundles, plugins.getOrDefault(ConversationPlugins()), configs.getOrNull().orEmpty(),
        failure, installed, revision)
    return PluginHostVisit(catalog, firstPage?.takeUnless { catalog.failed }, detailOnly)
}

/** Reopen an embedded Web setting using only the package the user chose. A previous
 * directory identifies the target, never authorizes the page. The normal full read
 * handles changed registrations, older hosts and native forms. */
internal suspend fun readKnownWebSetting(
    api: CarrierPluginSettingsGateway, web: PluginWebHost, locale: String, current: () -> Boolean,
    previous: PluginHostCatalog, target: (PluginHostCatalog) -> PluginIsland?,
    resources: (PluginIsland) -> Pair<String, IslandAssets?>,
): PluginHostVisit? {
    if (previous.failed || previous.plugins.probeBoot != null || previous.webRevision.isNullOrBlank()) return null
    val island = target(previous) ?: return null
    val bundle = previous.bundles.singleOrNull { it.name == island.pkg && it.canOpenInPane() } ?: return null
    if (!readWhenReady(current) { api.confirmsBundle(bundle) }) return null
    val one = previous.copy(bundles = listOf(bundle), installed = 1, configs = emptyList())
    if (target(one) != island) return null
    return readLocalPluginSetting(api, web, locale, current, one.bundles, 1, one, target, resources)
}

@Composable
private fun pluginHostCatalog(
    host: PresetHost, scope: PaneScope, web: PluginWebHost?, features: Boolean, retry: Int,
    directory: PluginHostDirectory?, reuse: Boolean, probed: String? = null, requested: String? = null,
    target: ((PluginHostCatalog) -> PluginIsland?)? = null,
): PluginHostVisit? {
    val context = LocalContext.current
    val revision = pluginSurfaceRevision.longValue
    val access = remember(host, web, revision, retry) { web?.panelAccess }
    if (access !== web?.panelAccess) return PluginHostVisit(PluginHostCatalog(failure = web?.panelAccess?.failure))
    val initial = remember(host, directory, revision, access) {
        if (reuse) directory?.read(scope, web, features, revision)?.let { PluginHostVisit(it) } else null
    }
    val state by key(revision, directory) { produceState(initial, host, retry) {
        if (initial != null && retry == 0) return@produceState
        suspend fun publish(catalog: PluginHostCatalog, firstPage: PluginFirstPage? = null, detailOnly: Boolean = false) {
            host.verify()
            if (revision != pluginSurfaceRevision.longValue || access !== web?.panelAccess) return
            val result = catalog.afterProbe(probed)
            directory?.publish(scope, web, features, revision, result, detailOnly)
            value = PluginHostVisit(result, firstPage?.takeUnless { result.failed }, detailOnly)
        }
        try {
            host.verify()
            val api = CarrierPluginSettingsGateway(host.carrier, host::live)
            if (!reuse && !features && scope.local && web != null && target != null && api.capabilities().canListBundles) {
                val previous = directory?.read(scope, web, false, revision)
                if (previous != null) {
                    fun live() = host.live() && revision == pluginSurfaceRevision.longValue && access === web.panelAccess
                    val visit = readKnownWebSetting(api, web, scope.locale, ::live, previous, target) {
                        pluginBrowserResources(context, it)
                    }
                    if (visit != null) {
                        if (!live()) return@produceState
                        // A single package is never a replacement for the entire capabilities list.
                        val detail = visit.catalog
                        if (visit.firstPage == null || previous.webRevision != detail.webRevision ||
                            previous.plugins.webSlots != detail.plugins.webSlots) {
                            directory.forget(scope, web, false, revision)
                        }
                        value = visit
                        return@produceState
                    }
                }
            }
            val installed = if (api.capabilities().canListBundles) readWhenReady(host::live, api::listBundles) else emptyList()
            val installedCount = installed.installedPluginCount()
            val bundles = installed.filter { it.canOpenInPane() }
            if (bundles.isEmpty()) {
                publish(PluginHostCatalog(installed = installedCount))
            } else if (!features && scope.local && web != null && target != null) {
                fun active() = host.live() && revision == pluginSurfaceRevision.longValue
                val visit = readLocalPluginSetting(api, web, scope.locale, ::active, bundles, installedCount,
                    directory?.read(scope, web, features, revision), target) { pluginBrowserResources(context, it) }
                publish(visit.catalog, visit.firstPage, visit.detailOnly)
            } else {
                var webRevision: String? = null
                val (plugins, configs) = readPluginDeclarations(api, host::live, !features && api.capabilities().canConfigure) {
                    host.verify()
                    when {
                        web == null -> ConversationPlugins()
                        !features -> {
                            val inventory = web.pluginInventory(scope.local, host::live)
                            webRevision = inventory?.field("currentRev")
                            conversationPluginsFrom(bundles, inventory, null, scope.locale)
                        }
                        else -> {
                            val hidden = withContext(Dispatchers.IO) {
                                val raw = FlutterSharedPrefsStore(context).string("native_plugins.off")
                                hiddenConversationPanels(raw, scope.preferenceHost)
                            }
                            readRegisteredPanels(initial = retry == 0, requested = requested, interim = { partial ->
                                if (reuse) publish(PluginHostCatalog(bundles, partial, installed = installedCount))
                            }) {
                                host.verify()
                                val all = web.conversationPlugins(scope.local, scope.locale, bundles, scope.version, current = host::live)
                                all.copy(panels = all.panels.filterNot { it.pkg in hidden },
                                    pendingPanels = all.pendingPanels.filter { it.features && it.pkg !in hidden })
                            }
                        }
                    }
                }
                val failure = (plugins.exceptionOrNull() ?: configs.exceptionOrNull())?.pluginLoadFailure()
                    ?: PluginLoadFailure.Other.takeIf { reuse && features && plugins.getOrNull()?.pendingPanels?.isNotEmpty() == true }
                val previous = value?.catalog?.takeIf { reuse && it.bundles == bundles }
                publish(PluginHostCatalog(bundles, plugins.getOrDefault(previous?.plugins ?: ConversationPlugins()),
                    configs.getOrDefault(previous?.configs.orEmpty()),
                    failure, installedCount, webRevision))
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (failure: Exception) {
            if (host.live() && revision == pluginSurfaceRevision.longValue && access === web?.panelAccess) {
                if (failure.revokesPluginAccess()) web?.clearPanelAccess(failure.pluginLoadFailure())
                val previous = value?.catalog?.takeIf { reuse && !failure.revokesPluginAccess() }
                publish((previous ?: PluginHostCatalog()).copy(failure = failure.pluginLoadFailure()))
            }
        }
    } }
    return state
}

@Composable
fun PluginHostTiles(
    carrier: DshCarrier, strings: L10n, current: () -> Boolean, local: Boolean, web: PluginWebHost?,
    safeMode: Boolean, preferenceHost: String?, features: Boolean,
    management: (@Composable (Int?) -> Unit)? = null, directory: PluginHostDirectory? = null,
    onOpen: (PluginHostPage) -> Unit,
) {
    if (safeMode || !current() || features && web == null) {
        management?.invoke(null)
        return
    }
    val scope = paneScope(carrier, "", strings.locale.tag, local, preferenceHost)
    val seats = LocalHostUiConfig.current.pluginSeats(scope.preferenceHost)
    // Hold only the last measured space during refresh. Removing a tall group for one
    // frame would clamp the surrounding LazyColumn to its temporary, shorter range.
    val density = LocalDensity.current
    var reserved by remember(scope, features) { mutableStateOf(0.dp) }
    key(scope, web, features, directory) {
        val host = rememberPaneHost(carrier, current)
        val revision = pluginSurfaceRevision.longValue
        var retry by remember { mutableIntStateOf(0) }
        var probed by remember(revision) { mutableStateOf<String?>(null) }
        val catalog = pluginHostCatalog(host, scope, web, features, retry, directory, reuse = true, probed = probed)?.catalog
        val views = PluginWebHost.views
        val render = web != null && views != null
        val rows = remember(catalog, seats, render) { catalog?.rows(features, seats, strings, render).orEmpty() }
        val latestRows by rememberUpdatedState(rows)
        // Native declarations above are independent of WebView and of the browser's occupancy report.
        val boot = catalog?.takeUnless { it.failed }?.plugins?.probeBoot
        // The island sends "ready" even without a bridge. Recheck the signed directory
        // after either outcome, once per visit. An unchanged pending boot offers Retry.
        if (boot != null && web != null && views != null && probed != boot) key(boot, revision) {
            fun finish() {
                if (host.live() && revision == pluginSurfaceRevision.longValue && probed != boot) {
                    probed = boot
                    retry++
                }
            }
            Box(Modifier.size(0.dp).clipToBounds().clearAndSetSemantics {}) {
                // Clip the probe, not the web layout: the client must boot at a phone-sized viewport.
                Box(Modifier.requiredSize(360.dp, 640.dp)) {
                    PluginWebFrame(web, views, null, null, local, strings, host::live,
                        island = PluginIsland("probe", "", "", null, probeBoot = boot),
                        onIslandReady = ::finish, onIslandFailure = { finish() })
                }
            }
        }
        val geometry = if (catalog == null) Modifier.heightIn(min = reserved) else Modifier.onSizeChanged {
            reserved = with(density) { it.height.toDp() }
        }
        Column(geometry) {
            PluginHostRows(strings, catalog, rows, management, retry = {
                if (host.live() && revision == pluginSurfaceRevision.longValue) {
                    probed = null
                    retry++
                }
            }) { row ->
                if (host.live() && revision == pluginSurfaceRevision.longValue && row in latestRows)
                    onOpen(PluginHostPage(scope.owner, scope.preferenceHost, features, row.id,
                        webSelected = row.seam?.webOnly == true, title = row.title))
            }
        }
    }
}

/** The hub owns the capabilities section. Only the standalone catalogue needs a section of its own. */
@Composable
internal fun PluginHostRows(
    strings: L10n, catalog: PluginHostCatalog?, rows: List<PluginHostRow>,
    management: (@Composable (Int?) -> Unit)?, retry: () -> Unit, open: (PluginHostRow) -> Unit,
) {
    management?.invoke(catalog?.installed?.takeIf { it > 0 })
    val failed = catalog?.failed == true
    if (rows.isEmpty() && !failed) return
    val entries: @Composable () -> Unit = {
        for (row in rows) {
            if (management != null) DshSettingsDivider(indented = true)
            DshSettingsRow(row.title, Modifier.testTag("plugin-seat:" + row.id),
                subtitle = row.subtitle, value = if (row.seam?.webOnly == true) strings.commonWeb else null,
                leading = { PluginAvatar(row.pkg, row.title, row.icon) }, onClick = { open(row) })
        }
        if (failed) {
            if (management != null) DshSettingsDivider(indented = true)
            PluginListRetry(strings, catalog?.failure, retry = retry)
        }
    }
    if (management != null) entries() else DshSettingsSection(title = strings.catalogPlugins) { entries() }
}

@Composable
fun PluginHostPageContent(
    page: PluginHostPage, carrier: DshCarrier, strings: L10n, current: () -> Boolean, local: Boolean,
    web: PluginWebHost?, safeMode: Boolean, preferenceHost: String?, directory: PluginHostDirectory? = null,
    onBack: () -> Unit,
) {
    val scope = paneScope(carrier, "", strings.locale.tag, local, preferenceHost)
    BackHandler(onBack = onBack)
    if (safeMode || page.owner != scope.owner || page.preferenceHost != scope.preferenceHost || !current()) {
        LaunchedEffect(page) { onBack() }
        return
    }
    val seats = LocalHostUiConfig.current.pluginSeats(scope.preferenceHost)
    val views = PluginWebHost.views
    key(scope, web, page, seats, views) {
        val host = rememberPaneHost(carrier, current)
        var retry by remember { mutableIntStateOf(0) }
        // A cached tile never grants access. Always recheck registration and the live host.
        val visit = pluginHostCatalog(host, scope, web, page.features, retry, directory, reuse = false, requested = page.id) { snapshot ->
            // A native preference must still look up current config forms for this package.
            if (views == null) null else snapshot.embeddedSetting(page.id, seats, strings)
        }
        val catalog = visit?.catalog
        val firstPage = visit?.firstPage
        val row = remember(catalog, seats, views) {
            catalog?.takeUnless { it.failed }?.rows(page.features, seats, strings, web != null && views != null)
                ?.singleOrNull { it.id == page.id }
        }
        val seam = row?.seam
        when {
            // Keep loading inside this branch. Returning from Compose's inline key
            // can leave a non-local return marker in the bytecode passed to D8.
            catalog == null -> PluginIslandViewport(page.title ?: strings.catalogPlugins, strings, onBack) {
                CircularProgressIndicator(Modifier.testTag(PluginSettingsTags.Loading))
            }
            row?.config != null -> PluginHostForm(host, row.config, strings, onBack)
            seam != null && web != null && views != null -> {
                PluginSeamPage(seam, scope.preferenceHost, true, web, views, local, strings, host::live,
                    onBack = onBack, webSelected = page.webSelected, firstPage = firstPage) { close ->
                    AuthenticatedWeb(web, views, null, null, local, strings, host::live,
                        onClose = close, landing = seam.spec)
                }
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
                    if (catalog.failed || catalog.plugins.probeBoot != null || catalog.plugins.pendingPanels.any { it.key == page.id }) {
                        PluginListRetry(strings, catalog.failure) { if (host.live()) retry++ }
                    } else DshSettingsRow(strings.catalogSeatGone)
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

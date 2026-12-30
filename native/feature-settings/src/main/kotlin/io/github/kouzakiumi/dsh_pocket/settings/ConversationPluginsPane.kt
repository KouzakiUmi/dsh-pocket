package io.github.kouzakiumi.dsh_pocket.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.kouzakiumi.dsh_pocket.chat.ChatGlyph
import io.github.kouzakiumi.dsh_pocket.chat.LocalHostUiConfig
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.FlutterSharedPrefsStore
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.core.protocol.readWhenReady
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.isActive

internal data class PaneScope(
    val owner: PresetOwnerKey, val session: String, val locale: String, val local: Boolean, val preferenceHost: String?,
    val version: String?, val backend: String? = null,
) {
    fun target(panel: ConversationPanelEntry) = pluginScope(session.takeIf { panel.sessionScoped }, backend = backend)
    fun target(message: String? = null, turn: String? = null) = pluginScope(session, message, turn, backend)
}

@Composable
internal fun paneScope(
    carrier: DshCarrier, sessionId: String, locale: String, local: Boolean, preferenceHost: String?,
    backend: String? = null,
): PaneScope {
    val context = LocalContext.current
    val version = remember(context) { context.packageManager.getPackageInfo(context.packageName, 0).versionName }
    return PaneScope(PresetOwnerKey(carrier), sessionId, locale, local,
        preferenceHost ?: if (local) "local:local" else null, version, backend?.takeIf { it.isNotEmpty() })
}

internal class VisibleConversationPlugins(val scope: PaneScope, val panes: ConversationPlugins, val live: () -> Boolean) {
    val revision = pluginSurfaceRevision.longValue
}

internal data class PanelLoad(val panes: ConversationPlugins? = null, val failure: PluginLoadFailure? = null) {
    val failed get() = failure != null

    fun afterFailure(error: Exception, revision: Long) = PanelLoad(
        panes?.takeIf { it.revision == revision && !error.revokesPluginAccess() }, error.pluginLoadFailure(),
    )
}

/** A handler can register after its manifest becomes visible. Publish other usable
 * contributions immediately and give the missing handler one chance on a cold visit. */
internal suspend fun readRegisteredPanels(
    initial: Boolean, panelsOnly: Boolean = false, requested: String? = null,
    interim: suspend (ConversationPlugins) -> Unit,
    read: suspend () -> ConversationPlugins,
): ConversationPlugins {
    val first = read()
    val waiting = first.awaitingCatalog || first.pendingPanels.any { requested == null || it.key == requested }
    if (!initial || !waiting || (panelsOnly && first.panels.any { it.sessionScoped })) return first
    if (!panelsOnly && (first.choices > 0 || first.actions.isNotEmpty() || first.turnNotes.isNotEmpty() ||
        first.pluginPanels.isNotEmpty() || first.modelOptions.isNotEmpty() || first.overlays.isNotEmpty())) interim(first)
    delay(500)
    return read()
}

/** A cold host may be reachable before either the bundle list or its panel registrations. */
internal suspend fun readPaneCatalog(
    scope: PaneScope, host: PresetHost, web: PluginWebHost, panelsOnly: Boolean, initial: Boolean,
    interim: suspend (ConversationPlugins) -> Unit = {},
    readHidden: () -> String?,
): ConversationPlugins {
    host.verify()
    val gateway = CarrierPluginSettingsGateway(host.carrier, host::live)
    if (!gateway.capabilities().canListBundles) return ConversationPlugins()
    var followUp = initial
    var installed = readWhenReady(host::live, gateway::listBundles)
    if (panelsOnly && followUp && installed.isEmpty()) {
        followUp = false
        delay(500)
        installed = readWhenReady(host::live, gateway::listBundles)
    }
    val bundles = installed.filter { it.canOpenInPane() }
    if (bundles.isEmpty()) return ConversationPlugins()
    val hidden = withContext(Dispatchers.IO) {
        val raw = readHidden()
        (extensionSurfaces + "panels" + TURN_NOTE).associateWith {
            hiddenConversationPanels(raw, scope.preferenceHost, it)
        }
    }
    val hiddenPanels = hidden.getValue("panels")
    suspend fun read(): ConversationPlugins {
        host.verify()
        val all = web.conversationPlugins(scope.local, scope.locale, bundles, scope.version, !panelsOnly, scope.backend, host::live)
        return all.copy(
            panels = all.panels.filterNot { it.pkg in hiddenPanels },
            pluginPanels = all.pluginPanels.filterNot { it.pkg in hiddenPanels },
            pendingPanels = all.pendingPanels.filter { it.sessionScoped && it.pkg !in hiddenPanels },
            actions = all.actions.filterNot { it.pkg in hidden.getValue(it.surface) },
            turnNotes = all.turnNotes.filterKeys { it !in hidden.getValue(TURN_NOTE) },
        ).bindStripPanels()
    }
    return readRegisteredPanels(followUp, panelsOnly, interim = interim, read = ::read)
}

/** Only the mounted detail tab publishes its preloaded list. It belongs to one login,
 * session and locale, and is retired even when a new carrier compares equal. */
@Composable
internal fun loadPanes(
    scope: PaneScope, host: PresetHost, web: PluginWebHost, publish: Boolean, retry: Int = 0,
    panelsOnly: Boolean = false, deferLoad: Boolean = false,
): PanelLoad {
    val context = LocalContext.current
    val revision = pluginSurfaceRevision.longValue
    val access = remember(scope, web, revision, retry) { web.panelAccess }
    if (access !== web.panelAccess) return PanelLoad(failure = web.panelAccess.failure)
    val first = remember(scope, web, revision, panelsOnly, access) {
        PanelLoad(web.cachedPanes(scope, revision, panelsOnly))
    }
    val result by produceState(first, retry, revision, deferLoad) {
        val loaded = web.visiblePanes
        if (!panelsOnly && !publish && retry == 0 && loaded != null && loaded.scope == scope && loaded.live() &&
            loaded.revision == revision) {
            value = PanelLoad(loaded.panes)
            return@produceState
        }
        if (retry == 0 && !value.failed && value.panes?.let {
            it.revision == revision && !it.awaitingCatalog && it.pendingPanels.isEmpty()
        } == true) return@produceState
        if (deferLoad) return@produceState
        if (retry != 0 && panelsOnly && value.panes?.panels.isNullOrEmpty()) value = PanelLoad()
        try {
            val panes = readPaneCatalog(scope, host, web, panelsOnly, initial = retry == 0, interim = { partial ->
                host.verify()
                if (access === web.panelAccess && revision == pluginSurfaceRevision.longValue &&
                    value.panes == null) value = PanelLoad(partial)
            }) {
                FlutterSharedPrefsStore(context).string("native_plugins.off")
            }
            host.verify()
            if (revision != pluginSurfaceRevision.longValue || access !== web.panelAccess) return@produceState
            web.cachePanes(scope, revision, panelsOnly, panes)
            value = PanelLoad(panes)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            if (isActive && host.live() && access === web.panelAccess && revision == pluginSurfaceRevision.longValue) {
                if (error.revokesPluginAccess()) web.clearPanelAccess(error.pluginLoadFailure())
                value = value.afterFailure(error, revision)
            }
        }
    }
    val panes = result.panes
    if (publish && !result.failed && panes != null && panes.revision == revision) DisposableEffect(panes, host) {
        val visible = VisibleConversationPlugins(scope, panes, host::live)
        web.visiblePanes = visible
        onDispose { if (web.visiblePanes === visible) web.visiblePanes = null }
    }
    return result
}

// Cache declarations, not UI choices. Changing a seat must not restart action streams or an
// in-progress microphone request. Both the detail tab's visibility and its contents use this plan.
@Composable
private fun PanelLoad.visible(seats: PluginSeats): ConversationPlugins? {
    val web = PluginWebHost.views != null
    return remember(panes, seats, web) { panes?.arrangeSeats(seats, web) }
}

@Composable
internal fun rememberPaneHost(carrier: DshCarrier, current: () -> Boolean): PresetHost {
    val live by rememberUpdatedState(current)
    val host = remember { PresetHost(carrier) { live() } }
    DisposableEffect(host) { onDispose { host.retire() } }
    return host
}

@NonRestartableComposable
@Composable
fun hasSessionPlugins(
    carrier: DshCarrier,
    sessionId: String,
    current: () -> Boolean,
    local: Boolean,
    web: PluginWebHost?,
    safeMode: Boolean,
    preferenceHost: String?,
    strings: L10n? = null,
    backend: String? = null,
): Boolean {
    if (!validPluginSession(sessionId, backend) || safeMode || web == null || !current()) return false
    val locale = strings?.locale?.tag ?: LocalConfiguration.current.locales[0].toLanguageTag()
    val scope = paneScope(carrier, sessionId, locale, local, preferenceHost, backend)
    return key(scope, web) {
        val host = rememberPaneHost(carrier, current)
        val seats = LocalHostUiConfig.current.pluginSeats(scope.preferenceHost)
        val panes = loadPanes(scope, host, web, publish = true).visible(seats)
        panes != null && panes.detail().choices > 0
    }
}

private class OpenPane(val plugin: String?, val page: ConversationWebPage? = null, val sidebar: Boolean = false)

/** Resolve the sidebar without the DSH editor, actions or global seats.
 * Creating the view, subscribing and sharing the session id wait for an explicit tab selection. */
@Composable
fun rememberAgentPluginPane(
    carrier: DshCarrier, backend: String, sessionId: String, strings: L10n, current: () -> Boolean,
    local: Boolean, web: PluginWebHost?, safeMode: Boolean, preferenceHost: String,
): (@Composable () -> Unit)? {
    if (backend.isBlank() || backend == "dsh" || !validPluginSession(sessionId, backend) ||
        safeMode || web == null || !current()) return null
    val scope = paneScope(carrier, sessionId, strings.locale.tag, local, preferenceHost, backend)
    val revision = pluginSurfaceRevision.longValue
    // A changed declaration revokes the old runtime immediately. Retain the tab
    // during the new read so the sidebar does not silently switch to Overview.
    var keepTab by remember(scope, web) { mutableStateOf(false) }
    var picked by remember(scope, web) { mutableStateOf<String?>(null) }
    return key(scope, web, revision) {
        val discovery = rememberPaneHost(carrier) { current() && pluginSurfaceRevision.longValue == revision }
        val seats = LocalHostUiConfig.current.pluginSeats(scope.preferenceHost)
        var retry by remember { mutableIntStateOf(0) }
        val result = loadPanes(scope, discovery, web, publish = false, retry = retry, panelsOnly = true)
        val panes = remember(result.panes, seats) { result.panes?.agentPanels(seats) }
        val recheck: () -> Unit = { if (discovery.live()) retry++ }
        val showTab = result.failed || retry > 0 || if (panes == null) keepTab else
            panes.panels.isNotEmpty() || panes.awaitingCatalog || panes.pendingPanels.isNotEmpty()
        SideEffect { keepTab = showTab }
        val content: (@Composable () -> Unit)? = if (!showTab) null else ({
            when {
                result.failed && panes?.panels.isNullOrEmpty() ->
                    PluginReadFailure(result.failure.description(strings, strings.pluginsListReadFailed), strings, recheck)
                panes == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
                panes.panels.isEmpty() -> PluginReadFailure(strings.shellPanelNoPlugins, strings, recheck)
                // Retire callbacks on tab dismissal, but keep drafts across a passive recheck.
                else -> key(discovery) {
                    val host = rememberPaneHost(carrier, discovery::live)
                    val runtime = rememberPluginRuntime(host, scope, web, strings, panes, recheckPanels = recheck)
                    ConversationPluginContent(panes, strings, picked, select = { if (host.live()) picked = it },
                        onPlugins = {}, onWeb = {}, retry = recheck.takeIf { result.failed }) { panel ->
                        NativeConversationPanel(panel, runtime, recheckPanels = recheck)
                    }
                }
            }
        })
        content
    }
}

@NonRestartableComposable
@Composable
fun ConversationPluginsPane(
    carrier: DshCarrier,
    sessionId: String,
    strings: L10n,
    current: () -> Boolean,
    onPlugins: () -> Unit,
    local: Boolean = false,
    web: PluginWebHost? = null,
    safeMode: Boolean = false,
    modifier: Modifier = Modifier,
    preferenceHost: String? = if (local) "local:local" else null,
    detail: Boolean = false,
    extensions: ConversationExtensions? = LocalConversationExtensions.current,
    backend: String? = null,
    deferLoad: Boolean = false,
) {
    if (!current()) return
    val scope = paneScope(carrier, sessionId, strings.locale.tag, local, preferenceHost, backend)
    key(scope, web, safeMode, detail) {
        val host = rememberPaneHost(carrier, current)
        val settings = { if (host.live()) onPlugins() }
        Box(modifier.fillMaxSize()) {
            if (safeMode || web == null || !validPluginSession(sessionId, backend)) {
                NoConversationPlugins(strings, settings)
                return@Box
            }
            var retry by remember { mutableIntStateOf(0) }
            val result = loadPanes(scope, host, web, publish = false, retry, deferLoad = deferLoad)
            val seats = LocalHostUiConfig.current.pluginSeats(scope.preferenceHost)
            val panes = result.visible(seats)
            var opened by remember(seats) { mutableStateOf<OpenPane?>(null) }
            var picked by remember { mutableStateOf(web.selectedPane) }
            val target = opened
            val views = PluginWebHost.views
            val onWeb: (String?) -> Unit = { if (host.live() && views != null) opened = OpenPane(it) }
            val onPage: (ConversationWebPage) -> Unit = { page ->
                if (host.live() && views != null && panes?.pages?.contains(page) == true) {
                    opened = if (page.webOnly) OpenPane(null, sidebar = page.global) else OpenPane(null, page)
                }
            }
            val shared = extensions?.runtime?.takeIf { runtime ->
                runtime.scope == scope && runtime.web === web && runtime.host.live() &&
                    panes?.panels?.all(runtime::declares) == true
            }
            val recheck: () -> Unit = { if (host.live()) retry++ }
            val runtime = shared ?: rememberPluginRuntime(host, scope, web, strings, panes, recheckPanels = recheck)
            val body: @Composable (ConversationPanelEntry) -> Unit = { panel ->
                NativeConversationPanel(panel, runtime, recheckPanels = recheck)
            }
            when {
                result.failed && (panes == null || panes.choices == 0) ->
                    PluginReadFailure(result.failure.description(strings, strings.pluginsListReadFailed), strings, recheck)
                panes == null -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                panes.choices == 0 && panes.pendingPanels.isNotEmpty() ->
                    PluginReadFailure(strings.shellPanelNoPlugins, strings, recheck)
                target != null && views != null -> {
                    val live = { host.live() && opened === target }
                    val close = { opened = null }
                    if (target.page != null) {
                        BackHandler(onBack = close)
                        Column(Modifier.fillMaxSize()) {
                            TextButton(onClick = close) { Text(strings.commonBack) }
                            ConversationIsland(target.page, web, views, local, sessionId, strings, live) {
                                opened = OpenPane(null, sidebar = target.page.global)
                            }
                        }
                    } else if (target.plugin != null) PluginWeb(web, views, target.plugin, local, strings, live, close)
                    else SessionWeb(web, sessionId.takeUnless { target.sidebar }, local, false, strings, live, close,
                        sidebar = target.sidebar)
                }
                detail -> {
                    val pages = panes.detail()
                    if (views != null && pages.panels.isEmpty() && pages.pages.singleOrNull()?.webOnly == false) {
                        val page = pages.pages.single()
                        ConversationIsland(page, web, views, local, sessionId, strings, host::live) {
                            opened = OpenPane(null, sidebar = page.global)
                        }
                    } else ConversationPluginDetails(pages, strings, onWeb, onPage, body)
                }
                else -> ConversationPluginContent(
                    panes, strings, picked,
                    select = { if (host.live()) { picked = it; web.selectedPane = it } },
                    onPlugins = settings,
                    onWeb = onWeb,
                    onPage = onPage,
                    retry = recheck.takeIf { result.failed },
                    chatIsland = {
                        val source = panes.sources.firstOrNull()
                        if (source != null && views != null && panes.embedChat) {
                            var fallen by remember(seats, panes.sources) { mutableStateOf(false) }
                            if (!fallen) {
                                val spec = PluginIsland("dsh-go.chat", source.name, "", sessionId,
                                    seats = seats, packages = panes.sources.map { it.name }.toSet())
                                Box(Modifier.fillMaxWidth().height(240.dp).padding(horizontal = 16.dp)) {
                                    PluginWebFrame(web, views, null, sessionId, local, strings, host::live,
                                        island = spec, onIslandFailure = { fallen = true })
                                }
                            }
                        }
                    },
                    content = body,
                )
            }
        }
    }
}

@Composable
private fun ConversationIsland(
    page: ConversationWebPage, web: PluginWebHost, views: PluginWebViews, local: Boolean, session: String,
    strings: L10n, current: () -> Boolean, onWeb: () -> Unit,
) {
    val island = page.island(session)
    var failure by remember(web, island) { mutableStateOf<PluginLoadFailure?>(null) }
    Column(Modifier.fillMaxSize()) {
        Text(page.title, Modifier.padding(horizontal = 20.dp, vertical = 6.dp), style = MaterialTheme.typography.titleSmall)
        if (failure != null) {
            PluginReadFailure(failure.description(strings, strings.pluginsIslandFailed), strings) { failure = null }
            if (failure == PluginLoadFailure.Other) TextButton(onClick = onWeb) { Text(strings.commonOpenInWeb) }
        } else PluginWebFrame(web, views, null, island.session, local, strings, current, island = island,
            onIslandFailure = { failure = it })
    }
}

/** The full details tab is a page list. A sole native tab can fill the available height. */
@Composable
internal fun ConversationPluginDetails(
    panes: ConversationPlugins,
    strings: L10n,
    onWeb: (String?) -> Unit,
    onPage: ((ConversationWebPage) -> Unit)? = null,
    content: @Composable (ConversationPanelEntry) -> Unit,
) {
    val single = panes.panels.size == 1 && panes.pages.isEmpty()
    var selected by remember { mutableStateOf(if (single) panes.panels.first() else null) }
    val panel = if (single) panes.panels.first() else panes.panels.firstOrNull {
        it.key == selected?.key && it.sessionScoped == selected?.sessionScoped
    }
    if (selected != null && panel == null) LaunchedEffect(selected) { selected = null }
    if (panel != null) {
        Column(Modifier.fillMaxSize()) {
            if (!single) {
                BackHandler { selected = null }
                TextButton(onClick = { selected = null }) { Text(strings.commonBack) }
            }
            if (panel.title != panel.source) {
                Text(panel.title, Modifier.padding(horizontal = 20.dp, vertical = 4.dp), style = MaterialTheme.typography.titleSmall)
            }
            Box(Modifier.weight(1f)) { content(panel) }
        }
    } else LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 4.dp, bottom = 24.dp)) {
        item {
            DshSettingsSection {
                panes.panels.forEach { item ->
                    DshSettingsRow(item.title, modifier = Modifier.testTag(item.key),
                        leading = { PluginAvatar(item.pkg, item.source, item.icon) },
                        onClick = { selected = item })
                }
                panes.pages.forEach { page -> ConversationPageLink(page, strings, onWeb, onPage) }
            }
        }
    }
}

@Composable
private fun ConversationPageLink(
    page: ConversationWebPage, strings: L10n, onWeb: (String?) -> Unit, onPage: ((ConversationWebPage) -> Unit)?,
) {
    DshSettingsRow(page.title, modifier = Modifier.testTag(page.key), value = if (onPage == null || page.webOnly) strings.commonWeb else null,
        leading = { PluginAvatar(page.pkg, page.title, page.icon) },
        onClick = { if (onPage != null) onPage(page) else onWeb(if (page.global) page.pkg else null) })
}

@Composable
internal fun ConversationPluginContent(
    panes: ConversationPlugins,
    strings: L10n,
    picked: String?,
    select: (String) -> Unit,
    onPlugins: () -> Unit,
    onWeb: (String?) -> Unit,
    onPage: ((ConversationWebPage) -> Unit)? = null,
    chatIsland: (@Composable () -> Unit)? = null,
    retry: (() -> Unit)? = null,
    content: @Composable (ConversationPanelEntry) -> Unit,
) {
    if (panes.choices == 0) {
        NoConversationPlugins(strings, onPlugins)
        return
    }
    val selected = panes.selected(picked)
    Column(Modifier.fillMaxSize()) {
        if (panes.choices > 1) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                panes.panels.forEach { panel -> PaneChip(panel.key, panel.title, selected == panel, select, panel) }
                if (panes.web) PaneChip("plugins", strings.hubPlugins, selected == null, select)
            }
        }
        Box(Modifier.fillMaxWidth().weight(1f)) {
            if (selected == null) ConversationWebLinks(panes, strings, onWeb, onPage, chatIsland)
            else key(selected.key) { content(selected) }
        }
        if (retry != null) PluginListRetry(strings, null, retry = retry)
    }
}

@Composable
private fun PaneChip(
    id: String, title: String, selected: Boolean, select: (String) -> Unit, panel: ConversationPanelEntry? = null,
) {
    val colors = MaterialTheme.colorScheme
    val feedback = LocalHapticFeedback.current
    CompositionLocalProvider(LocalContentColor provides if (selected) colors.onSurface else colors.onSurfaceVariant) {
        Row(
            Modifier.testTag("pane-$id").clip(DshThemeTokens.style.pillShape(36f))
                .background(colors.onSurface.copy(alpha = if (selected) .10f else .04f))
                .selectable(selected, role = Role.Tab) {
                    feedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    select(id)
                }
                .heightIn(min = 36.dp).padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            val glyph = panel?.icon?.let(::pluginGlyph)
            if (glyph != null) ChatGlyph(glyph, size = 16, color = LocalContentColor.current) else PluginIcon(16)
            Text(title, style = MaterialTheme.typography.labelMedium, maxLines = 1)
        }
    }
}

@Composable
internal fun PluginIcon(size: Int) {
    val assets = LocalContext.current.assets
    val family = remember(assets) { DshBundledFontLoader.loadBundledFontFamily(assets, FontResolver.FAMILY_DSH_ICONS) }
    Text("\ue0a0", Modifier.clearAndSetSemantics {}, fontSize = size.sp, fontFamily = family)
}

@Composable
private fun NoConversationPlugins(strings: L10n, onPlugins: () -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurfaceVariant) {
            PluginIcon(28)
            Spacer(Modifier.height(12.dp))
            Text(strings.shellPanelNoPlugins, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
        }
        Spacer(Modifier.height(8.dp))
        TextButton(onClick = onPlugins, modifier = Modifier.testTag("pane-find-plugins")) { Text(strings.hubPlugins) }
    }
}

@Composable
private fun ConversationWebLinks(
    panes: ConversationPlugins, strings: L10n, onWeb: (String?) -> Unit,
    onPage: ((ConversationWebPage) -> Unit)?, chatIsland: (@Composable () -> Unit)?,
) {
    LazyColumn(Modifier.fillMaxSize().testTag("chat-plugins-pane"), contentPadding = PaddingValues(top = 4.dp, bottom = 16.dp)) {
        if (panes.sources.isNotEmpty()) item {
            val names = panes.sources.joinToString(strings.viewListSeparator) { it.title(strings.locale.tag) }
            Text(strings.plugslotsChatWebFrom(names), Modifier.testTag("chat-plugins-sources")
                .padding(horizontal = 20.dp).padding(bottom = 8.dp),
                color = DshThemeTokens.colors.textTertiary, style = MaterialTheme.typography.bodySmall, maxLines = 2)
        }
        if (panes.sources.isNotEmpty() && chatIsland != null) item { chatIsland() }
        item {
            DshSettingsSection(Modifier.testTag("chat-plugins-ways-in")) {
                panes.pages.forEachIndexed { index, page ->
                    ConversationPageLink(page, strings, onWeb, onPage)
                    if (index != panes.pages.lastIndex || panes.sources.isNotEmpty()) DshSettingsDivider(indented = true)
                }
                panes.sources.forEach { bundle ->
                    DshSettingsRow(strings.commonSettings, modifier = Modifier.testTag("chat-plugins-settings|${bundle.name}"),
                        value = if (panes.sources.size > 1) bundle.title(strings.locale.tag) else null,
                        leading = { PluginAvatar(bundle.name, bundle.title(strings.locale.tag), bundle.meta?.icon) },
                        onClick = { onWeb(bundle.name) })
                    DshSettingsDivider()
                }
                if (panes.sources.isNotEmpty()) {
                    DshSettingsRow(strings.commonOpenInWeb, modifier = Modifier.testTag("chat-plugins-web-link"),
                        value = strings.commonWeb, onClick = { onWeb(null) })
                }
            }
        }
    }
}

/** The initial hold spans the registration read, even when the live view has a different tree.
 * A later lifecycle start needs no passive connection if the panel already has a data source. */
@Composable
private fun ObserveStaticPanel(
    runtime: PluginRuntime, feed: PanelFeed, recheckPanels: () -> Unit, onDenied: (String) -> Unit,
) {
    val initiallyStatic = remember { feed == PanelFeed.Static }
    if (!initiallyStatic) return
    val recheck by rememberUpdatedState(recheckPanels.takeIf { feed == PanelFeed.Static })
    val denial by rememberUpdatedState(onDenied)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val mounted = { isActive && runtime.host.live() }
            if (recheck != null && runtime.web.supportsPanelStream(runtime.scope.local, mounted) && mounted()) {
                runtime.stream.observeCatalog(mounted, onDenied = { denial(it) }) { recheck?.invoke() }
            }
        }
    }
}

/** Keep the title and the retry target in the same row so a reconnect never pushes
 * a quota, input or active touch target down the screen. */
@Composable
internal fun PluginPanelHeader(
    panel: ConversationPanelEntry, state: PluginPanelState, hasContent: Boolean, strings: L10n, retry: () -> Unit,
) {
    var sustained by remember(state, state.generation, state.offline) { mutableStateOf(false) }
    if (state.offline) LaunchedEffect(state, state.generation) {
        delay(2_000)
        sustained = true
    }
    val disconnected = hasContent && (state.failure == "offline" || state.offline && sustained)
    val loading = hasContent && !state.ready && state.failure == null
    val tertiary = DshThemeTokens.colors.textTertiary
    val reconnect = if (disconnected) Modifier.testTag("panel-reconnect-" + panel.key)
        .clickable(role = Role.Button, onClickLabel = strings.commonRetry) {
            if (state.offline || state.failure == "offline") retry()
        } else Modifier
    Row(
        Modifier.fillMaxWidth().then(reconnect).padding(horizontal = 16.dp).heightIn(min = 48.dp).padding(top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) {
            val glyph = pluginGlyph(panel.icon)
            when {
                loading -> CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                glyph != null -> ChatGlyph(glyph, size = 16, color = tertiary)
                else -> CompositionLocalProvider(LocalContentColor provides tertiary) { PluginIcon(16) }
            }
        }
        Text(if (disconnected) strings.plugslotsPanelOffline else panel.source,
            Modifier.weight(1f), style = MaterialTheme.typography.labelMedium,
            color = if (disconnected) MaterialTheme.colorScheme.onSurfaceVariant else tertiary,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (disconnected) Text(strings.commonRetry, style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary, maxLines = 1)
    }
}

private class PanelContent(
    val document: PluginDocument, val tree: ControlNode,
    val publish: ((PluginDocument?) -> Unit)? = null,
)

@Composable
internal fun NativeConversationPanel(
    panel: ConversationPanelEntry, runtime: PluginRuntime, inline: Boolean = false, recheckPanels: (() -> Unit)? = null,
) {
    val scope = runtime.scope
    val s = runtime.strings
    // Registering a data handler does not replace the form or its unsubmitted edits.
    key(runtime, panel.copy(live = false)) {
        val revision = pluginSurfaceRevision.longValue
        val state = remember { PluginPanelState() }
        val read = state.generation
        val access = remember(runtime, read) { runtime.web.panelAccess }
        val cached = remember(runtime, panel.key, scope, revision) {
            runtime.web.cachedPanel(scope, panel, revision)
        }
        var model by remember { mutableStateOf(cached?.let { PanelContent(it, pluginTree(it.view, s)) }) }
        var requestedLive by remember { mutableStateOf(false) }
        fun refresh() { if (runtime.host.live()) state.refresh() }
        fun current() = runtime.host.live() && read == state.generation && access === runtime.web.panelAccess
        fun failed(reason: String) {
            if (!current()) return
            if (pluginAccessFailure(reason) != PluginLoadFailure.Other) {
                runtime.web.clearPanelAccess(pluginAccessFailure(reason))
                model = null
            } else if (reason in setOf("not-found", "not-native", "undeclared", "no-handler")) {
                model?.publish?.invoke(null)
                model = null
            }
            state.fail(read, reason)
        }
        DisposableEffect(runtime, panel) {
            val remove = runtime.observe(panel) { if (it.type == "refresh") refresh() }
            onDispose { remove() }
        }
        LaunchedEffect(read) {
            if (!isActive || state.failure != null || !current()) return@LaunchedEffect
            val publish = runtime.web.beginPanelRead(scope, panel, revision)
            try {
                val declaredLive = panel.live
                val doc = runtime.web.pluginView(scope, panel, ::current)
                val tree = withContext(Dispatchers.Default) { pluginTree(doc.view, s) }
                runtime.host.verify()
                if (current() && state.loaded(read)) {
                    publish(doc)
                    requestedLive = declaredLive
                    model = PanelContent(doc, tree, publish)
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                val reason = failure.panelFailureCode()
                failed(reason)
                if (model == null && state.failure == reason) publish(null)
            }
        }
        val content = model
        val feed = content?.document?.panelFeed(panel.live, requestedLive)
        if (feed != null && recheckPanels != null && state.failure == null) {
            ObserveStaticPanel(runtime, feed, recheckPanels, ::failed)
        }
        val container = if (inline) Modifier.fillMaxWidth() else Modifier.fillMaxSize().verticalScroll(rememberScrollState())
        Column(container.padding(top = 4.dp, bottom = 16.dp)) {
            DshSettingsSection(modifier = Modifier.testTag(panel.key)) {
                val failure = state.failure
                PluginPanelHeader(panel, state, content != null, s, ::refresh)
                if (failure != null && (failure != "offline" || content == null)) PluginReadFailure(
                    if (failure == "offline") s.plugslotsPanelOffline else
                        pluginAccessFailure(failure).description(s, s.pluginIssue(failure)), s, ::refresh)
                else if (!state.ready && content == null) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 16.dp))
                if (content != null) key(content.document.view) {
                    val jobs = rememberCoroutineScope()
                    val target = scope.target(panel)
                    val doc = content.document
                    val reportFailure by rememberUpdatedState<(String) -> Unit>(::failed)
                    val drafts = remember {
                        val assets = runtime.web.pluginAssets(scope.local, panel.pkg) { jobs.isActive && runtime.host.live() }
                        PluginDrafts(doc.data, s, jobs, assets, state) { action, gesture ->
                            val call = PluginInvocation(panel.pkg, panel.id, "panel", target, scope.locale, action.id, action.args)
                            val guard = PluginPanelGuard(state)
                            fun valid() = jobs.isActive && access === runtime.web.panelAccess &&
                                runtime.permits(panel) && guard.current()
                            try {
                                runtime.invoke(call, gesture, panel, guard, ::valid)
                            } catch (failure: Exception) {
                                if (valid() && failure.revokesPluginAccess()) reportFailure(failure.panelFailureCode())
                                throw failure
                            } finally {
                                if (!valid()) throw CancellationException()
                            }
                        }
                    }
                    DisposableEffect(runtime, drafts) {
                        val remove = runtime.observe(panel) { effect ->
                            if (state.ready && effect.data != null) drafts.patch(effect.data)
                        }
                        onDispose { remove() }
                    }
                    val lifecycle = LocalLifecycleOwner.current.lifecycle
                    LaunchedEffect(content, lifecycle, read, state.ready, feed) {
                        if (!current() || !state.ready) return@LaunchedEffect
                        if (feed == PanelFeed.Refresh) {
                            refresh()
                            return@LaunchedEffect
                        }
                        drafts.receive(doc.data)
                        val updates = PluginFeed(panel.pkg, panel.id, target, doc.data, doc.rev)
                        if (feed == PanelFeed.Live) lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                            if (!current()) return@repeatOnLifecycle
                            runtime.stream.watch(updates, ::current,
                                onData = { data ->
                                    state.synced(read)
                                    // Only the validated remote baseline belongs in the cache, never local edits.
                                    content.publish?.invoke(doc.copy(data = data, rev = updates.rev))
                                    drafts.receive(data)
                                },
                                onSynced = { state.synced(read) },
                                onStale = { refresh() }, onChanged = ::refresh,
                                onLost = { if (current()) state.lost(read) },
                                onEnd = ::failed)
                        }
                    }
                    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp)) {
                        for (code in doc.issues) Text(s.pluginIssue(code), style = MaterialTheme.typography.bodySmall)
                        PluginControl(content.tree, drafts)
                        val channel = panel.micro
                        val opened = runtime.openPanel
                        if (channel != null && (opened == null || opened.copy(live = panel.live) == panel)) {
                            var line by remember { mutableStateOf<String?>(null) }
                            LaunchedEffect(lifecycle, pluginSurfaceRevision.longValue) {
                                lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                                    try {
                                        runtime.stream.micro(panel.pkg, channel, target, runtime.host::live) {
                                            line = it.field("text")
                                        }
                                    } finally { line = null }
                                }
                            }
                            line?.let {
                                Text(it, Modifier.padding(top = 8.dp), maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PluginReadFailure(message: String, strings: L10n, retry: () -> Unit) {
    Column(Modifier.padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(message)
        TextButton(onClick = retry) { Text(strings.commonRetry) }
    }
}

package io.github.kouzakiumi.dsh_pocket.shell

import android.os.PowerManager
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.currentStateAsState
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.compose.currentBackStackEntryAsState
import io.github.kouzakiumi.dsh_pocket.chat.ChatGlyph
import io.github.kouzakiumi.dsh_pocket.chat.ChatHomeStatus
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.FlutterSharedPrefsStore
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentBackendInfo
import io.github.kouzakiumi.dsh_pocket.settings.rememberWallpaperRows
import io.github.kouzakiumi.dsh_pocket.settings.readVoiceModeLabel
import io.github.kouzakiumi.dsh_pocket.settings.LocalSettingsAccount
import io.github.kouzakiumi.dsh_pocket.settings.SettingsAccountSession
import io.github.kouzakiumi.dsh_pocket.settings.rememberSettingsAccountSession
import io.github.kouzakiumi.dsh_pocket.ssh.sshBookmarks
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The Android hub and search share a 56dp navigation bar. Only the body below it scrolls. */
@Composable
internal fun SettingsFrame(
    title: String, strings: L10n, back: () -> Unit, tag: String,
    content: @Composable ColumnScope.() -> Unit,
) {
    Box(
        Modifier.fillMaxSize().testTag(tag).dshBackdrop(),
        contentAlignment = Alignment.TopCenter,
    ) {
        LocalDshBackdropOverlay.current?.invoke()
        Column(Modifier.safeDrawingPadding().imePadding().widthIn(max = DshSpace.readingWidth).fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 8.dp, end = 16.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = back) { ChatGlyph(0xe000, strings.commonBack) }
                Text(title, Modifier.padding(horizontal = 4.dp, vertical = 6.dp).semantics { heading() },
                    style = MaterialTheme.typography.titleLarge, fontSize = 20.sp)
            }
            content()
        }
    }
}

@Composable
private fun engineOverview(host: EngineSettingsHost): EngineReport? {
    var revision by remember(host) { mutableIntStateOf(0) }
    LifecycleStartEffect(host) {
        val unsubscribe = host.observe { revision++ }
        revision++
        onStopOrDispose { unsubscribe() }
    }
    val report by produceState<EngineReport?>(null, host, revision) {
        value = withContext(Dispatchers.IO) { runCatching { host.read() }.getOrNull() }
    }
    return report
}

private class SettingsSummary(
    val report: EngineReport?, val version: String?, val account: SettingsAccountSession?,
    val blocked: BlockedAlerts?, val battery: Boolean?, val voice: String?, val sshCount: Int?,
)

private val LocalSettingsSummary = compositionLocalOf<SettingsSummary?> { null }

/** A child destination disposes Home's composition. Keep its reads above NavHost until
 * the menu is popped, including the last frame of the outgoing transition. */
@Composable
internal fun settingsMenuEntry(nav: NavController): NavBackStackEntry? {
    val current by nav.currentBackStackEntryAsState()
    val visible by nav.visibleEntries.collectAsState()
    return remember(nav, current, visible) {
        if (current == null) null
        else runCatching { nav.getBackStackEntry<Home>() }.getOrNull()
            ?: visible.lastOrNull { it.destination.hasRoute<Home>() }
    }
}

@Composable
internal fun SettingsMenuScope(
    nav: NavController, model: ShellModel, engine: EngineSettingsHost?, strings: L10n,
    content: @Composable () -> Unit,
) {
    val menu = if (engine != null) settingsMenuEntry(nav) else null
    val summary = if (menu != null && engine != null) key(menu) {
        val owner = remember { runCatching { nav.getBackStackEntry<Conversations>() }.getOrNull() }
        val host = if (owner == null) null else viewModel<ChatHostModel>(viewModelStoreOwner = owner)
        rememberSettingsSummary(menu, strings, model.device != null, engine, host)
    } else null
    CompositionLocalProvider(LocalSettingsSummary provides summary, LocalSettingsAccount provides summary?.account,
        content = content)
}

private fun ChatHostModel.connectedForMenu() = !safeMode && !connecting &&
    status != ChatHomeStatus.SignInRequired && carrier?.let(::owns) == true

@Composable
private fun rememberSettingsSummary(
    menu: NavBackStackEntry, strings: L10n, device: Boolean, engine: EngineSettingsHost, host: ChatHostModel?,
): SettingsSummary {
    val context = LocalContext.current
    val report = engineOverview(engine)
    val version by produceState<String?>(null, context) {
        value = withContext(Dispatchers.IO) {
            @Suppress("DEPRECATION")
            runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull()
        }
    }
    var blocked by remember { mutableStateOf<BlockedAlerts?>(null) }
    var battery by remember { mutableStateOf<Boolean?>(null) }
    var resume by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(context, lifecycleOwner = menu) {
        resume++
        blocked = blockedAlerts(context)
        battery = context.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(context.packageName)
        onPauseOrDispose {}
    }
    val connected = host?.takeIf { it.connectedForMenu() }
    val relay = connected?.takeIf { it.relayHost && !it.agentOnly }?.carrier
    val local = connected?.takeIf { !it.remoteHost && device && it.managedLocal && !it.agentOnly }
    val origin = local?.localOrigin
    val carrier = local?.carrier
    val login = local?.loginIdentity
    val appVersion = version
    val revision = local?.modelRevision
    val account = if (local != null && carrier != null && origin != null && appVersion != null && revision != null) {
        key(login) {
            rememberSettingsAccountSession(carrier, origin, appVersion, strings.locale.tag, revision,
                visible = menu.lifecycle.currentStateAsState().value.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) {
                local.loginIdentity == login && local.modelRevision == revision && local.carrier === carrier &&
                    local.connectedForMenu() && !local.agentOnly && local.localOrigin == origin
            }
        }
    } else null
    // These are local preferences. Re-read on return from the child pages without probing a host.
    val voice by key(connected?.loginIdentity, relay, strings) {
        produceState<String?>(null, resume) {
            if (resume == 0 || connected == null || connected.agentOnly) return@produceState
            value = withContext(Dispatchers.IO) {
                runCatching { readVoiceModeLabel(strings, FlutterSharedPrefsStore(context), relay) }.getOrNull()
            }
        }
    }
    val sshCount by produceState<Int?>(null, context, resume) {
        if (resume == 0) return@produceState
        value = try {
            withContext(Dispatchers.IO) { sshBookmarks(context).size.takeIf { it > 0 } }
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { null }
    }
    return SettingsSummary(report, version, account, blocked, battery, voice, sshCount)
}

@Composable
internal fun SettingsHome(
    strings: L10n, model: ShellModel, config: ShellConfiguration, mode: String,
    remote: Boolean, navigate: (ShellPage) -> Unit, back: () -> Unit, host: ChatHostModel? = null,
) {
    val options = config.options
    val plugins = rememberPluginEntries(host, strings, features = false)
    val scroll = androidx.compose.foundation.lazy.rememberLazyListState()
    val availability = SettingsAvailability(true, model.device != null, model.launcherIcons != null, options.simple)
    val summary = LocalSettingsSummary.current
    val report = summary?.report
    val phase = report?.statusLabel(strings)
    val blocked = summary?.blocked
    val battery = summary?.battery
    val update by model.updates.state.collectAsState()
    val failed by model.saveFailed.collectAsState()
    val saving by model.saving.collectAsState()
    val connected = host?.takeIf { it.connectedForMenu() }
    val accountOverview = if (!remote && connected?.managedLocal == true) summary?.account?.overview else null
    val remoteKind = when (connected?.remoteProfile?.kind) {
        "relay" -> strings.remotePathRelay
        "ssh" -> "SSH"
        "computer" -> strings.remotePairComputer
        else -> null
    }
    val hostName = if (remote) remoteKind ?: strings.commonRemoteHost else strings.commonThisPhone
    val appearanceAccent = model.hostUi.active.accent?.let(::hostAccent) ?: config.accent
    val appearanceDot = appearanceAccent.seedFor(DshThemeTokens.isDark)
    fun detail(page: ShellPage): String? = when (page) {
        ShellPage.Agents -> connected?.let { current ->
            val selected = current.chatView?.engine?.selected.takeIf { current.agentCarrier != null }
            settingsAgentLabel(strings, selected, current.knownAgents, current.agentOnly)
        }
        ShellPage.Voice -> summary?.voice
        ShellPage.Remote -> summary?.sshCount?.let { strings.hubValueHosts(it.toLong()) }
        ShellPage.Appearance -> appearanceSummary(strings, config, mode)
        ShellPage.ChatTextSize -> chatSizeLabel(options.chat.textScale)
        ShellPage.Language -> config.appearance.language.displayName(strings)
        ShellPage.Interface -> (if (options.webHome) strings.stateUiWeb else strings.stateUiNative).let {
            if (options.simple) strings.slimInterfaceValue(it) else it
        }
        ShellPage.Notifications -> when {
            !options.alerts.enabled -> strings.pluginsTurnedOff
            blocked == BlockedAlerts.App -> strings.pluginsNotificationsBlocked
            blocked != null -> strings.pluginsNotificationsPartlyBlocked
            else -> strings.pluginsTurnedOn
        }
        ShellPage.Performance -> when (options.performance) {
            PerformanceMode.Auto -> strings.performanceAuto
            PerformanceMode.Light -> strings.performanceLight
            PerformanceMode.Full -> strings.performanceFull
        }
        ShellPage.Background -> battery?.let { if (it) strings.hubValueAllowed else strings.hubValueNeedsSetup }
        ShellPage.Engine -> phase
        ShellPage.EngineSettings -> hostName
        ShellPage.About -> if (update.offer != null) strings.hubAboutNewVersion else summary?.version
        else -> null
    }

    PluginEntryHost(plugins?.page) {
        DshSettingsScaffold(
            title = strings.commonSettings,
            modifier = Modifier.testTag("settings-home"),
            onNavigateBack = back,
            backContentDescription = strings.commonBack,
            contentPadding = PaddingValues(top = DshSpace.sm, bottom = DshSpace.xxxl),
            listState = scroll,
        ) {
            item(key = "search") {
                Surface(
                    onClick = { navigate(ShellPage.Search) },
                    modifier = Modifier.padding(horizontal = 16.dp).fillMaxWidth().testTag("settings-search"),
                    shape = DshThemeTokens.style.pillShape(48f),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Row(
                        Modifier.heightIn(min = 48.dp).padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        val muted = MaterialTheme.colorScheme.onSurfaceVariant
                        ChatGlyph(0xe03a, size = 20, color = muted)
                        Text(strings.searchSettingsHint, fontSize = 15.sp, color = muted)
                    }
                }
            }
            item(key = "overview") {
                DshSettingsSection {
                    val account = if (remote || !availability.device) ShellPage.Remote else ShellPage.Account
                    DshSettingsRow(
                        if (account == ShellPage.Remote) strings.commonRemoteHost else strings.hubSettingsAccount,
                        Modifier.testTag("settings-overview").heightIn(min = 72.dp),
                        subtitle = remoteKind?.let { strings.remoteActiveHost(it) } ?: accountOverview?.label,
                        leading = {
                            if (accountOverview != null) accountOverview.Avatar() else DshSettingsIconBadge(tintIndex = 0) {
                                ChatGlyph(if (account == ShellPage.Remote) 0xe07b else 0xe0b9, color = LocalContentColor.current)
                            }
                        },
                        onClick = { navigate(account) },
                    )
                    DshSettingsDivider(indented = true)
                    HomeRow(ShellPage.Engine, strings, 0xe077, SettingsGroup.Hosts.hue,
                        listOfNotNull(phase, report?.installed).joinToString(" · "),
                        tag = "open-engine", navigate = navigate)
                }
            }
            model.localGit?.let { git -> item(key = "git-tools") { git.Banner(strings) } }
            if (failed) item { Text(strings.commonSaveFailedRetry, Modifier.padding(horizontal = 16.dp),
                color = MaterialTheme.colorScheme.error) }
            for (group in SettingsGroup.entries) {
                val links = availability.visibleLinks(group)
                if (links.isEmpty()) continue
                item(key = group.name) {
                    SettingsGroupRows(group, strings, links, plugins) { page, icon, installed ->
                        HomeRow(
                            page, strings, icon, group.hue, installed?.let { strings.hubValuePlugins(it.toLong()) } ?: detail(page),
                            enabled = !saving || (page != ShellPage.Language && page != ShellPage.ChatTextSize),
                            warning = (page == ShellPage.Background && battery == false) ||
                                (page == ShellPage.Notifications && options.alerts.enabled && blocked != null),
                            accentDot = appearanceDot.takeIf { page == ShellPage.Appearance },
                            navigate = navigate,
                        )
                        if (page == ShellPage.ChatTextSize) {
                            DshSettingsDivider(indented = true)
                            Toggle(strings.hubSettingsCollapseSteps, SwitchKey.FoldTurns,
                                options.chat.foldCompletedTurns, model, strings.hubSettingsCollapseStepsHint)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun SettingsGroupRows(
    group: SettingsGroup, strings: L10n, links: List<Pair<ShellPage, Int>>, plugins: PluginEntries?,
    row: @Composable (ShellPage, Int, Int?) -> Unit,
) {
    val guide = LocalAskGuide.current.takeIf { group == SettingsGroup.Help }
    DshSettingsSection(title = group.title(strings), modifier = Modifier.testTag("settings-group-" + group.name)) {
        if (guide != null) {
            DshSettingsRow(strings.askAiHelpTitle, Modifier.testTag("settings-ask-ai"), subtitle = strings.askAiTooltip,
                leading = { DshSettingsIconBadge(tintIndex = group.hue) { DshGlyph(0xe09e, color = LocalContentColor.current) } },
                onClick = { guide.open(GuideTopic.Overview) })
        }
        links.forEachIndexed { index, (page, icon) ->
            if (index > 0 || guide != null) DshSettingsDivider(indented = true)
            if (page == ShellPage.Plugins && plugins != null) {
                plugins.tiles { count -> row(page, icon, count) }
            } else row(page, icon, null)
        }
    }
}

internal fun settingsAgentLabel(
    strings: L10n, selected: String?, agents: List<AgentBackendInfo>, agentOnly: Boolean,
): String? {
    if (selected == null) return strings.agentBackendDsh.takeUnless { agentOnly }
    return agents.firstOrNull { it.id == selected }?.label?.trim()?.takeIf { it.isNotEmpty() && it.none(Char::isISOControl) }
}

internal fun appearanceSummary(strings: L10n, config: ShellConfiguration, mode: String): String {
    val name = config.pack?.displayName(strings.locale.tag) ?: accentLabel(strings, config.appearance)
    return listOf(name, mode).joinToString(" · ")
}

@Composable
private fun HomeRow(
    page: ShellPage, strings: L10n, icon: Int, hue: Int, detail: String?,
    enabled: Boolean = true, warning: Boolean = false, accentDot: Color? = null,
    tag: String = "settings-${page.name}",
    navigate: (ShellPage) -> Unit,
) {
    val below = LocalDensity.current.fontScale > 1.2f
    val tint = if (page == ShellPage.Appearance) MaterialTheme.colorScheme.primary else DshThemeTokens.colors.onIdentity[hue]
    DshSettingsRow(
        title = page.title(strings), modifier = Modifier.testTag(tag), enabled = enabled,
        leading = { DshSettingsIconBadge(tintIndex = hue) { ChatGlyph(icon, size = 20, color = tint) } },
        subtitle = detail?.takeIf { below },
        trailing = if (below || detail.isNullOrBlank()) null else ({
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (accentDot != null) {
                    Box(Modifier.size(10.dp).background(accentDot, CircleShape).testTag("settings-appearance-dot"))
                }
                Text(detail, Modifier.widthIn(max = 140.dp), style = MaterialTheme.typography.bodyMedium,
                    color = if (warning) DshThemeTokens.colors.warning else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }),
        showChevron = true, onClick = { navigate(page) },
    )
}

@Composable
internal fun SettingsAppearance(
    strings: L10n, model: ShellModel, config: ShellConfiguration,
    mode: io.github.kouzakiumi.dsh_pocket.core.platform.storage.ThemeModePreference,
    navigate: (ShellPage) -> Unit, back: () -> Unit,
) {
    val ui = model.hostUi.active
    val saving by model.saving.collectAsState()
    val failed by model.saveFailed.collectAsState()
    val wallpaper = rememberWallpaperSeed(
        config.appearance.accentSource == io.github.kouzakiumi.dsh_pocket.core.platform.storage.AccentSourcePreference.WALLPAPER,
    )
    // A lazy row may disappear while a picker, save or preview is active. Keep one owner per page.
    val launchRows = rememberWallpaperRows(strings, "launch-screen", !config.options.animations, config.options.lightweight)
    val wallpaperRows = rememberWallpaperRows(strings, "wallpaper", !config.options.animations, config.options.lightweight)
    val themeRows = rememberThemePackRows(model, config.pack, strings, saving)
    DshSettingsScaffold(
        title = strings.pluginsTheme, modifier = Modifier.testTag("page-Appearance"),
        listModifier = Modifier.testTag("appearance-sections"),
        onNavigateBack = back, backContentDescription = strings.commonBack,
    ) {
        if (failed) item(key = "save-failed") {
            Text(strings.commonSaveFailedRetry, Modifier.padding(horizontal = 16.dp),
                color = MaterialTheme.colorScheme.error)
        }
        item(key = "mode") {
            DshSettingsSection(title = strings.hubThemeLightDark) {
                HostModeSource(model.hostUi, strings)
                AppearanceModes(strings, mode, !saving && ui.themeMode == null,
                    ui.accent?.let(::hostAccent) ?: config.accent, config.pack) { selected ->
                    model.applyMode(selected)
                }
            }
        }
        item(key = "colors") {
            DshSettingsSection(title = strings.pluginsColors) {
                AccentPalette(strings, config.appearance, wallpaper, saving, showHeader = false) { source, preset, color ->
                    model.save { chooseAccent(source, preset, color) }
                }
            }
        }
        item(key = "fonts") {
            DshSettingsSection(title = strings.hubSettingsFonts) {
                FontChoiceRows(model, config.appearance, strings, saving)
            }
        }
        item(key = "tiles") {
            DshSettingsSection(settingFocus("pluginsFeatureIcons"), title = strings.pluginsFeatureIcons) {
                TileStylePicker(strings, LocalFeatureTileStyle.current, !saving, showHeader = false) {
                    model.change { tileStyle(it) }
                }
            }
        }
        if (model.launcherIcons != null) item(key = "launcher") { LauncherOptions(strings, model.launcherIcons) }
        item(key = "launch-screen") {
            DshSettingsSection(
                title = strings.launchScreenTitle, footer = strings.launchFooter,
                modifier = Modifier.testTag("appearance-launch-screen"),
            ) {
                launchRows()
            }
        }
        item(key = "wallpaper") {
            DshSettingsSection(
                title = strings.wallpaperTitle, footer = strings.wallpaperFooterMedia,
                modifier = Modifier.testTag("appearance-wallpaper"),
            ) {
                wallpaperRows()
            }
        }
        item(key = "theme-packs") {
            DshSettingsSection(settingFocus("themePacks"), title = strings.studio("主题包", "Theme Packs")) {
                themeRows()
            }
        }
    }
}

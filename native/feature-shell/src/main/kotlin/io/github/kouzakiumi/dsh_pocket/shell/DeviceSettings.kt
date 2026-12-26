package io.github.kouzakiumi.dsh_pocket.shell

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.phoneui.title as phoneTitle
import io.github.kouzakiumi.dsh_pocket.settings.ForumSettings
import io.github.kouzakiumi.dsh_pocket.settings.WallpaperSettings
import io.github.kouzakiumi.dsh_pocket.shell.NativeSettingsSearchIndex.Companion.normalizeQuery
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

internal val devicePages = setOf(
    ShellPage.Interface, ShellPage.Notifications, ShellPage.Performance, ShellPage.Background,
    ShellPage.SystemAccess, ShellPage.Privacy, ShellPage.Diagnostics, ShellPage.About, ShellPage.Licenses, ShellPage.Search,
    ShellPage.Forum, ShellPage.Wallpaper, ShellPage.LaunchScreen, ShellPage.Launcher,
)

private fun ShellPage.title(s: L10n): String = when (this) {
    ShellPage.Settings -> s.commonSettings
    ShellPage.Appearance -> s.hubSettingsAppearance
    ShellPage.Theme -> s.shellThemeMode
    ShellPage.Engine -> s.phoneEngineTitle
    ShellPage.Workspaces -> s.remoteWorkspaceManage
    ShellPage.Schedules -> s.viewScheduleTitle
    ShellPage.Plugins -> s.catalogPlugins
    ShellPage.Media -> s.mediaSettingsTitle
    ShellPage.Channels -> s.modelChannelsTitle
    ShellPage.Providers -> s.hubSettingsProviders
    ShellPage.Remote -> s.remoteManageHosts
    ShellPage.EngineSettings -> s.engineSettingsTitle
    ShellPage.Permissions -> s.featuresPermissions
    ShellPage.Presets -> s.featuresAgentPresets
    ShellPage.Account -> s.engineAccountTitle
    ShellPage.Personalization -> s.hubPersonalization
    ShellPage.ReplyPrefs -> s.hubSettingsPreferences
    ShellPage.Voice -> s.voiceSettingsTitle
    ShellPage.VoiceReading -> s.speechVoiceTitle
    ShellPage.WebSearch -> s.engineSearchTitle
    ShellPage.AgentLoop -> s.engineAgentLoopTitle
    ShellPage.Subagent -> s.engineSubagentTitle
    ShellPage.Shell -> s.engineShellTitle
    ShellPage.Search -> s.searchSettingsHint
    ShellPage.Interface -> s.hubSettingsInterface
    ShellPage.Notifications -> s.pluginsNotifications
    ShellPage.Performance -> s.performanceTitle
    ShellPage.Background -> s.phoneEngineKeepAlive
    ShellPage.SystemAccess -> s.accessPageTitle
    ShellPage.Privacy -> s.hubPrivacy
    ShellPage.Diagnostics -> s.phoneEngineDiagnostics
    ShellPage.Forum -> s.catalogForum
    ShellPage.SharedLinks -> s.remoteHostedMyLinks
    ShellPage.Wallpaper -> s.wallpaperTitle
    ShellPage.LaunchScreen -> s.launchScreenTitle
    ShellPage.Launcher -> s.pluginsAppIcon
    ShellPage.About -> s.hubAbout
    ShellPage.Licenses -> s.hubSettingsLicenses
    else -> s.phoneTitle(checkNotNull(phone))
}

private fun ShellPage.keywords(s: L10n): String = when (this) {
    ShellPage.Interface -> "${s.searchKwInterface} ${s.hubHardwareEnterSends} ${s.hubSettingsChatTextSize} ${s.hubSettingsVisualReplies}"
    ShellPage.Appearance -> "${s.engineLanguageTitle} ${s.hubSettingsUiFont} ${s.hubSettingsMonoFont} ${s.shellAccentColor}"
    ShellPage.Performance -> "${s.searchKwPerformance} ${s.performanceRefresh} ${s.performanceBlur} ${s.phoneEngineAutoStart}"
    ShellPage.Notifications -> "${s.searchKwNotifications} ${s.pluginsQuestions} ${s.commonWaitingApproval}"
    ShellPage.SystemAccess -> s.searchKwSystemAccess
    ShellPage.Privacy -> s.searchKwPrivacy
    ShellPage.Diagnostics -> "${s.phoneEngineLogs} ${s.systemImeTitle} ${s.phoneDiagnosticsExport}"
    ShellPage.Forum -> s.catalogForumSummary
    ShellPage.SharedLinks -> "${s.searchKwSharedLinks} ${s.stateShareCode}"
    ShellPage.Wallpaper -> s.searchKwWallpaper
    ShellPage.LaunchScreen -> s.searchKwLaunchScreen
    ShellPage.Launcher -> s.searchKwAppIcon
    ShellPage.About -> s.searchKwAbout
    ShellPage.Licenses -> s.searchKwLicenses
    ShellPage.Background -> s.searchKwBackground
    ShellPage.Remote -> "${s.remoteSshHosts} ${s.computerSectionTitle} ${s.remotePathRelay}"
    ShellPage.Account -> s.searchKwAccount
    ShellPage.Personalization -> s.searchKwPersonalization
    ShellPage.ReplyPrefs -> s.searchKwReplyPrefs
    ShellPage.Voice -> s.searchKwVoice
    ShellPage.VoiceReading -> s.searchKwVoiceReading
    else -> ""
}

@Composable
internal fun DeviceSettingsLinks(strings: L10n, device: DeviceSettingsHost?, simple: Boolean, navigate: (ShellPage) -> Unit) {
    DshSettingsSection(title = strings.commonSettings) {
        DshSettingsRow(strings.voiceSettingsTitle, onClick = { navigate(ShellPage.Voice) })
        for (page in devicePages) {
            if (page in setOf(ShellPage.Search, ShellPage.Licenses, ShellPage.Forum,
                ShellPage.Wallpaper, ShellPage.LaunchScreen, ShellPage.Launcher)) continue
            if ((page == ShellPage.Background || page == ShellPage.Diagnostics) && device == null) continue
            DshSettingsRow(page.title(strings), Modifier.testTag("settings-${page.name}"), onClick = { navigate(page) })
        }
    }
    DshSettingsSection(title = strings.catalogCommunitySharingSection) {
        if (!simple) DshSettingsRow(strings.catalogForum, subtitle = strings.catalogForumSummary,
            onClick = { navigate(ShellPage.Forum) })
        DshSettingsRow(strings.remoteHostedMyLinks, subtitle = strings.stateShareCode,
            onClick = { navigate(ShellPage.SharedLinks) })
    }
    DshSettingsSection(title = strings.catalogEngine) {
        for (page in listOf(ShellPage.Remote, ShellPage.EngineSettings, ShellPage.Account, ShellPage.Providers, ShellPage.Channels,
            ShellPage.Permissions, ShellPage.Personalization, ShellPage.Presets, ShellPage.Phone, ShellPage.SystemActions,
            ShellPage.Plugins, ShellPage.Media, ShellPage.Schedules, ShellPage.Workspaces)) {
            if ((page.phone != null || page == ShellPage.Account) && device == null) continue
            DshSettingsRow(page.title(strings), Modifier.testTag("settings-${page.name}"), onClick = { navigate(page) })
        }
    }
}

@Composable
internal fun DeviceSettingsPage(
    page: ShellPage, strings: L10n, model: ShellModel, options: ShellOptions, hasEngine: Boolean,
    navigate: (ShellPage) -> Unit, back: () -> Unit,
) {
    val saving by model.saving.collectAsState()
    val failed by model.saveFailed.collectAsState()
    val context = LocalContext.current
    var search by remember { mutableStateOf("") }
    var license by remember { mutableStateOf<String?>(null) }
    var problem by remember { mutableStateOf(false) }
    val device = model.device
    if (page == ShellPage.Launcher && model.launcherIcons != null) {
        LauncherSettings(strings, model.launcherIcons, back)
        return
    }
    if (page == ShellPage.Wallpaper || page == ShellPage.LaunchScreen) {
        WallpaperSettings(strings, if (page == ShellPage.Wallpaper) "wallpaper" else "launch-screen",
            !options.animations, options.lightweight, back)
        return
    }
    if (page == ShellPage.Forum) {
        val delivery = model.inbox.current?.takeIf { it.entry is ShellEntry.Forum }
        ForumSettings(strings, back, (delivery?.entry as? ShellEntry.Forum)?.link,
            onLinkHandled = { if (delivery != null) model.inbox.finish(delivery) }, onShare = model.inbox::openPage)
        return
    }
    if (page == ShellPage.Diagnostics && device != null) {
        DiagnosticsPage(device, strings, back)
        return
    }
    fun launch(intent: Intent) {
        problem = runCatching { context.startActivity(intent) }.isFailure
    }
    fun leave() {
        if (license == null) back() else license = null
    }
    BackHandler(enabled = license != null, onBack = ::leave)
    val matches = if (page != ShellPage.Search) emptyList() else {
        val pages = remember(hasEngine, device, options.simple, model.launcherIcons) {
            ShellPage.entries.filter { entry ->
                entry != ShellPage.Search && entry != ShellPage.Settings && (hasEngine || entry != ShellPage.Engine) &&
                    (!options.simple || entry != ShellPage.Forum) &&
                    (model.launcherIcons != null || entry != ShellPage.Launcher) &&
                    (device != null || (entry != ShellPage.Background && entry != ShellPage.Diagnostics &&
                        entry != ShellPage.Account && entry.phone == null))
            }
        }
        if (search.isBlank()) pages else {
            val index = remember(pages, strings) {
                NativeSettingsSearchIndex(pages.map { target ->
                    val words = L10nLocale.entries.map { locale ->
                        val labels = L10n.of(locale)
                        NativeSettingsSearchIndex.Words(
                            normalizeQuery(target.title(labels)), normalizeQuery(target.name),
                            target.keywords(labels).split(',', '，', '、').mapNotNull { keyword ->
                                keyword.trim().takeIf(String::isNotEmpty)?.let { NativeSettingsSearchIndex.Synonym(it) }
                            },
                        )
                    }
                    NativeSettingsSearchIndex.Entry(target.name, target.title(strings), words)
                })
            }
            index.search(search).map { ShellPage.valueOf(it.id) }
        }
    }
    DshSettingsScaffold(
        title = license ?: page.title(strings), onNavigateBack = ::leave, backContentDescription = strings.commonBack,
        modifier = Modifier.testTag("page-${page.name}"),
    ) {
        if (failed || problem) item {
            Text(if (failed) strings.commonSaveFailedRetry else strings.accessOpenFailed, Modifier.padding(16.dp),
                color = MaterialTheme.colorScheme.error)
        }
        when (page) {
            ShellPage.Search -> {
                item {
                    OutlinedTextField(search, { search = it.take(160) }, Modifier.fillMaxWidth().padding(16.dp).testTag("settings-query"),
                        singleLine = true, label = { Text(strings.searchSettingsHint) })
                }
                if (search.isBlank()) items(options.recentSearches) { recent ->
                    DshSettingsRow(recent, showChevron = false, onClick = { search = recent })
                }
                if (matches.isEmpty()) item { Text(strings.searchNoResults, Modifier.padding(16.dp)) }
                items(matches, key = { it.name }) { result ->
                    DshSettingsRow(result.title(strings), Modifier.testTag("result-${result.name}"), onClick = {
                        val query = search
                        if (query.isNotBlank()) model.change { rememberSearch(query) }
                        navigate(result)
                    })
                }
            }
            ShellPage.Interface -> item {
                DshSettingsSection(title = strings.hubSettingsChat) {
                    DshSettingsSwitchRow(strings.slimTitle, options.simple,
                        { value -> model.change { simple(value) } }, subtitle = strings.slimStepMessage, enabled = !saving)
                    val value = options.chat
                    var size by remember(value.textScale) { mutableFloatStateOf(value.textScale * 16) }
                    DshSettingsValueRow(strings.hubSettingsChatTextSize, size.roundToInt().toString())
                    Slider(size, { size = it }, Modifier.padding(horizontal = 20.dp).testTag("chat-text-size"),
                        enabled = !saving, valueRange = 8f..32f, steps = 23,
                        onValueChangeFinished = { val chosen = size.roundToInt(); model.change { textSize(chosen) } })
                    Toggle(strings.hubHardwareEnterSends, SwitchKey.HardwareEnter, value.hardwareEnterSends, model,
                        strings.hubHardwareEnterSendsHint)
                    if (hasEngine) Toggle(strings.hubSettingsVisualReplies, SwitchKey.VisualReplies, options.visualReplies,
                        model, "${strings.hubSettingsVisualRepliesHint} · ${strings.hubSettingsRestartRequired}")
                }
            }
            ShellPage.Notifications -> item {
                val a = options.alerts
                DshSettingsSection(footer = strings.pluginsNotificationsDescription) {
                    Toggle(strings.pluginsAllowNotifications, SwitchKey.Alerts, a.enabled, model)
                    Toggle(strings.pluginsTurnComplete, SwitchKey.Completed, a.done, model, enabled = a.enabled)
                    Toggle(strings.pluginsErrorOrStopped, SwitchKey.Failed, a.failed, model,
                        strings.pluginsErrorOrStoppedDescription, a.enabled)
                    Toggle(strings.commonWaitingApproval, SwitchKey.Approval, a.approval, model,
                        strings.pluginsApprovalDescription, a.enabled)
                    Toggle(strings.pluginsQuestions, SwitchKey.Question, a.question, model, strings.pluginsQuestionsDescription, a.enabled)
                }
                if (device != null) LiveSettings(strings, device, model, a, ::launch)
                AccessRows(strings, notificationsOnly = true, launch = ::launch)
            }
            ShellPage.Performance -> item {
                DshSettingsSection(footer = strings.performanceRefreshHint) {
                    ChoiceRow("performance", strings.performanceTitle, strings, options.performance, PerformanceMode.entries, saving, {
                        when (it) {
                            PerformanceMode.Auto -> strings.performanceAuto
                            PerformanceMode.Full -> strings.performanceFull
                            PerformanceMode.Light -> strings.performanceLight
                        }
                    }) { model.change { performance(it) } }
                    ChoiceRow("refresh", strings.performanceRefresh, strings, options.refresh, RefreshMode.entries, saving, {
                        when (it) {
                            RefreshMode.Auto -> strings.performanceAuto
                            RefreshMode.Max -> strings.performanceRefreshMax
                            RefreshMode.System -> strings.performanceRefreshSystem
                        }
                    }) { model.change { refresh(it) } }
                }
                DshSettingsSection(title = strings.performanceEffects) {
                    fun reset(key: SwitchKey) = model.change { set(key, null) }
                    for ((key, label, checked) in listOf(
                        Triple(SwitchKey.Blur, strings.performanceBlur, options.blur),
                        Triple(SwitchKey.Animations, strings.performanceAnimations, options.animations),
                        Triple(SwitchKey.AutoStart, strings.phoneEngineAutoStart, options.autoStart),
                    )) {
                        if (key == SwitchKey.AutoStart && device == null) continue
                        Toggle(label, key, checked, model)
                        if (key in options.overrides) TextButton(onClick = { reset(key) }, enabled = !saving) {
                            Text(strings.performanceFollowMode)
                        }
                    }
                }
            }
            ShellPage.SystemAccess -> item { AccessRows(strings, notificationsOnly = false, launch = ::launch) }
            ShellPage.Background -> item {
                if (device != null) ProtectionRows(strings, device, ::launch)
                else Text(strings.backgroundProtectionUnavailable, Modifier.padding(16.dp))
            }
            ShellPage.Privacy -> item {
                DshSettingsSection(title = strings.shellUsagePrivacyTitle, footer = strings.shellUsagePrivacyBody) {
                    DshSettingsRow(strings.accessPageTitle, onClick = { navigate(ShellPage.SystemAccess) })
                    DshSettingsRow(strings.pluginsNotifications, onClick = { navigate(ShellPage.Notifications) })
                }
                DshSettingsSection(title = strings.shellUsageDisclaimerTitle) {
                    Text(strings.shellUsageDisclaimerBody, Modifier.padding(16.dp))
                }
            }
            ShellPage.About -> item {
                DshSettingsSection(title = "DSH Pocket", footer = strings.shellUsageTermsBody) {
                    @Suppress("DEPRECATION")
                    val version = remember(context) { context.packageManager.getPackageInfo(context.packageName, 0).versionName }
                    DshSettingsValueRow(strings.commonVersion, version.orEmpty())
                    DshSettingsRow(strings.shellOfficialGithubRepo, onClick = {
                        launch(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/KouzakiUmi/dsh-pocket")))
                    })
                    DshSettingsRow(strings.hubSettingsLicenses, onClick = { navigate(ShellPage.Licenses) })
                    DshSettingsRow(strings.hubPrivacy, onClick = { navigate(ShellPage.Privacy) })
                }
                UpdateRows(model.updates, strings)
            }
            ShellPage.Licenses -> item { Licenses(license, strings) { license = it } }
            else -> Unit
        }
    }
}

@Composable
private fun Toggle(
    title: String, key: SwitchKey, value: Boolean, model: ShellModel, hint: String? = null, enabled: Boolean = true,
) {
    val busy by model.saving.collectAsState()
    DshSettingsSwitchRow(title, value, { model.change { set(key, it) } },
        Modifier.testTag("switch-${key.name}"), subtitle = hint, enabled = enabled && !busy)
}

@Composable
private fun LiveSettings(
    strings: L10n, device: DeviceSettingsHost, model: ShellModel, alerts: ShellNotificationPrefs, launch: (Intent) -> Unit,
) {
    var status by remember(device) { mutableStateOf<Map<String, Any?>?>(null) }
    val scope = rememberCoroutineScope()
    LifecycleResumeEffect(device) {
        val probe = scope.launch {
            status = withContext(Dispatchers.IO) { runCatching { device.liveStatus() }.getOrNull() }
        }
        onPauseOrDispose { probe.cancel() }
    }
    val supported = status?.get("supported") != false
    DshSettingsSection(title = strings.liveSettingsTitle) {
        Toggle(strings.liveSettingsSwitch, SwitchKey.Live, alerts.live && supported, model,
            if (supported) strings.liveSettingsSubtitle else strings.liveUnsupported, alerts.enabled && supported)
        if (alerts.liveEnabled && supported && status?.get("allowed") == false) {
            val channel = status?.get("channelBlocked") == true
            DshSettingsRow(if (channel) strings.liveChannelBlockedTitle else strings.liveBlockedTitle,
                subtitle = when {
                    channel -> strings.liveChannelBlockedText
                    status?.get("focusNeedsEnable") == true -> strings.liveBlockedTextXiaomi
                    else -> strings.liveBlockedText
                }, onClick = { launch(device.liveSettings()) })
        }
    }
}

@Composable
private fun AccessRows(strings: L10n, notificationsOnly: Boolean, launch: (Intent) -> Unit) {
    val context = LocalContext.current
    val pkg = context.packageName
    var notifications by remember { mutableStateOf(false) }
    var battery by remember { mutableStateOf(false) }
    LifecycleResumeEffect(pkg) {
        notifications = context.getSystemService(NotificationManager::class.java)?.areNotificationsEnabled() == true
        battery = context.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(pkg) == true
        onPauseOrDispose {}
    }
    fun status(enabled: Boolean) = if (enabled) strings.accessStateOn else strings.accessStateOff
    DshSettingsSection {
        DshSettingsValueRow(if (notificationsOnly) strings.pluginsSystemSettings else strings.accessNotifyTitle,
            status(notifications), onClick = {
                launch(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, pkg))
            })
        if (!notificationsOnly) {
            DshSettingsValueRow(strings.accessBatteryTitle, status(battery), onClick = {
                launch(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            })
            DshSettingsRow(strings.accessA11yTitle, subtitle = strings.accessA11yWhy,
                onClick = { launch(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) })
            DshSettingsRow(strings.accessOpenAppInfo, subtitle = strings.accessPageSubtitle,
                onClick = { launch(appInfo(context)) })
        }
    }
}

private fun appInfo(context: Context) =
    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))

@Composable
private fun ProtectionRows(strings: L10n, device: DeviceSettingsHost, launch: (Intent) -> Unit) {
    val context = LocalContext.current
    var status by remember { mutableStateOf<Map<String, Any?>>(emptyMap()) }
    var failed by remember { mutableStateOf(false) }
    fun refresh() {
        failed = runCatching { status = device.background() }.isFailure
    }
    LifecycleResumeEffect(device) {
        refresh()
        onPauseOrDispose {}
    }
    fun save(audio: Boolean? = null, location: Boolean? = null) {
        if (runCatching { device.protection(audio, location) }.isSuccess) refresh() else failed = true
    }
    DshSettingsSection(title = strings.androidBackgroundProtectionTitle, footer = strings.backgroundProtectionDescription) {
        DshSettingsSwitchRow(strings.backgroundProtectionAudio, status["audioEnabled"] == true,
            { save(audio = it) }, subtitle = strings.androidBackgroundProtectionAudioHint)
        val always = status["locationAuthorization"] == "authorizedAlways"
        val locationOff = status["error"] == "android_background_location_services_disabled"
        DshSettingsSwitchRow(strings.backgroundProtectionLocation, status["locationEnabled"] == true, {
            when {
                !it -> save(location = false)
                !always -> launch(appInfo(context))
                locationOff -> launch(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
                else -> save(location = true)
            }
        }, subtitle = when {
            !always -> strings.androidBackgroundProtectionNeedsAlways
            locationOff -> strings.backgroundProtectionLocationServicesOff
            else -> strings.androidBackgroundProtectionLocationHint
        })
        if (failed) DshSettingsRow(strings.backgroundProtectionUpdateFailed, onClick = ::refresh)
        DshSettingsRow(strings.accessBatteryTitle, subtitle = strings.accessBatteryWhy, onClick = {
            launch(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        })
    }
}

@Composable
private fun Licenses(selected: String?, strings: L10n, select: (String) -> Unit) {
    val assets = LocalContext.current.assets
    val lines by produceState<List<String>?>(null, selected) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                if (selected == null) {
                    listOf("", "jsch/").flatMap { dir ->
                        assets.list(("licenses/" + dir).trimEnd('/')).orEmpty()
                            .filter { it.endsWith(".md") || it.endsWith(".txt") || it.startsWith("LICENSE") }
                            .map { dir + it }
                    }
                } else assets.open("licenses/$selected").bufferedReader().use { it.readText().chunked(4000) }
            }.getOrDefault(emptyList())
        }
    }
    val data = lines
    when {
        data == null -> LinearProgressIndicator()
        data.isEmpty() -> Text(strings.commonFailed, Modifier.padding(16.dp))
        selected == null -> DshSettingsSection { data.forEach { name -> DshSettingsRow(name, onClick = { select(name) }) } }
        else -> SelectionContainer {
            androidx.compose.foundation.lazy.LazyColumn(Modifier.fillMaxWidth().heightIn(max = 560.dp).padding(16.dp)) {
                items(data) { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
        }
    }
}

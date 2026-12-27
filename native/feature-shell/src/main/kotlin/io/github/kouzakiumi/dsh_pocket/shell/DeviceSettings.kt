package io.github.kouzakiumi.dsh_pocket.shell

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import io.github.kouzakiumi.dsh_pocket.chat.ChatHomeStatus
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.chat.ChatTableTint
import io.github.kouzakiumi.dsh_pocket.chat.systemMotionAllowed
import io.github.kouzakiumi.dsh_pocket.chat.tableFills
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.phoneui.title as phoneTitle
import io.github.kouzakiumi.dsh_pocket.settings.ForumSettings
import io.github.kouzakiumi.dsh_pocket.settings.QuickPanelSettings
import io.github.kouzakiumi.dsh_pocket.settings.WallpaperSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

internal val devicePages = setOf(
    ShellPage.Interface, ShellPage.Notifications, ShellPage.Performance, ShellPage.Background,
    ShellPage.SystemAccess, ShellPage.Privacy, ShellPage.Diagnostics, ShellPage.About, ShellPage.Licenses, ShellPage.Search,
    ShellPage.Community, ShellPage.Forum, ShellPage.Appearance, ShellPage.Wallpaper, ShellPage.LaunchScreen, ShellPage.Launcher,
)

internal fun ShellPage.title(s: L10n): String = when (this) {
    ShellPage.Settings -> s.commonSettings
    ShellPage.Appearance -> s.pluginsTheme
    ShellPage.Theme -> s.hubThemeLightDark
    ShellPage.ChatTextSize -> s.hubSettingsChatTextSize
    ShellPage.Language -> s.localeTitle
    ShellPage.Engine -> s.hubSettingsEngine
    ShellPage.Workspaces -> s.remoteWorkspaceManage
    ShellPage.Schedules -> s.viewScheduleTitle
    ShellPage.Plugins -> s.hubPlugins
    ShellPage.Media -> s.mediaSettingsTitle
    ShellPage.Channels -> s.modelChannelsTitle
    ShellPage.Agents -> s.agentsTitle
    ShellPage.Providers -> s.hubSettingsProviders
    ShellPage.Remote -> s.commonRemoteHost
    ShellPage.EngineSettings -> s.engineSettingsTitle
    ShellPage.Permissions -> s.featuresPermissions
    ShellPage.Presets -> s.featuresAgentPresets
    ShellPage.Account -> s.engineAccountTitle
    ShellPage.Personalization -> s.hubPersonalization
    ShellPage.ReplyPrefs -> s.hubSettingsPreferences
    ShellPage.Voice -> s.voiceSettingsTitle
    ShellPage.VoiceReading -> s.speechVoiceTitle
    ShellPage.WebSearch -> s.engineSearchTitle
    ShellPage.PluginInventory -> s.engineSettingsPluginInventory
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
    ShellPage.Community -> s.hubSettingsCommunity
    ShellPage.Forum -> s.catalogForum
    ShellPage.SharedLinks -> s.remoteHostedMyLinks
    ShellPage.Wallpaper -> s.wallpaperTitle
    ShellPage.LaunchScreen -> s.launchScreenTitle
    ShellPage.Launcher -> s.pluginsAppIcon
    ShellPage.About -> s.hubAbout
    ShellPage.Licenses -> s.hubSettingsLicenses
    else -> s.phoneTitle(checkNotNull(phone))
}

internal fun ShellPage.keywords(s: L10n): String = when (this) {
    ShellPage.Interface -> "${s.searchKwInterface},${s.hubHardwareEnterSends},${s.hubSettingsVisualReplies}," +
        "${s.slimTitle},${s.searchKwSlimMode},${s.hubQuickPanel},${s.hubQuickPanelSwipe},${s.searchKwQuickPanel},${s.hubChatSuggestions}"
    ShellPage.Appearance -> "${s.searchKwTheme},${s.hubSettingsUiFont},${s.hubSettingsMonoFont},${s.shellAccentColor}"
    ShellPage.ChatTextSize -> "${s.searchKwTextSize},${s.searchSuggestTextSize}"
    ShellPage.Language -> "${s.searchKwLanguage},${s.engineLanguageTitle}"
    ShellPage.Theme -> "${s.searchKwDarkMode},${s.shellThemeMode},${s.searchSuggestDark}"
    ShellPage.Agents -> s.searchKwAgents
    ShellPage.Channels -> s.searchKwAgentChannels
    ShellPage.Providers -> s.searchKwModels
    ShellPage.Permissions -> "${s.searchKwPermission},${s.searchSuggestPermission}"
    ShellPage.Presets -> s.searchKwAgentPresets
    ShellPage.Phone -> s.searchKwPhone
    ShellPage.WebSearch -> s.searchKwWebSearch
    ShellPage.Media -> s.searchKwMediaGeneration
    ShellPage.Plugins -> "${s.searchKwPlugins},${s.catalogPlugins}"
    ShellPage.Engine -> "${s.searchKwEngine},${s.phoneEngineTitle}"
    ShellPage.EngineSettings -> s.searchKwEngineParams
    ShellPage.Subagent -> s.searchKwSubagent
    ShellPage.PluginInventory -> s.searchKwPluginInventory
    ShellPage.AgentLoop -> s.searchKwAgentLoop
    ShellPage.Shell -> s.searchKwShell
    ShellPage.Performance -> "${s.searchKwPerformance},${s.performanceRefresh},${s.performanceBlur},${s.phoneEngineAutoStart}"
    ShellPage.Notifications -> "${s.searchKwNotifications},${s.pluginsQuestions},${s.commonWaitingApproval}"
    ShellPage.SystemAccess -> s.searchKwSystemAccess
    ShellPage.Privacy -> s.searchKwPrivacy
    ShellPage.Diagnostics -> "${s.searchKwDiagnostics},${s.phoneEngineLogs},${s.systemImeTitle},${s.phoneDiagnosticsExport},${s.automaticDiagnosticsTitle}"
    ShellPage.Community -> "${s.searchKwCommunity},${s.catalogCommunitySummary}"
    ShellPage.Forum -> s.catalogForumSummary
    ShellPage.SharedLinks -> "${s.searchKwSharedLinks},${s.stateShareCode}"
    ShellPage.Wallpaper -> s.searchKwWallpaper
    ShellPage.LaunchScreen -> s.searchKwLaunchScreen
    ShellPage.Launcher -> s.searchKwAppIcon
    ShellPage.About -> s.searchKwAbout
    ShellPage.Licenses -> s.searchKwLicenses
    ShellPage.Background -> "${s.searchKwBackground},${s.searchSuggestBackground}"
    ShellPage.Remote -> "${s.searchKwRemote},${s.remoteSshHosts},${s.computerSectionTitle},${s.remotePathRelay},${s.remoteManageHosts},${s.backupTitle},${s.backupSearchKeywords},${s.remoteAutoConnectOnStartup},${s.remoteCompactHistory},${s.searchKwRemoteAutoConnect},${s.searchKwRemoteCompactHistory},${s.remoteWebConsole}"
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
            if (page in setOf(ShellPage.Search, ShellPage.Licenses, ShellPage.Community, ShellPage.Forum,
                ShellPage.Appearance, ShellPage.Wallpaper, ShellPage.LaunchScreen, ShellPage.Launcher)) continue
            if ((page == ShellPage.Background || page == ShellPage.Diagnostics) && device == null) continue
            DshSettingsRow(page.title(strings), Modifier.testTag("settings-${page.name}"), onClick = { navigate(page) })
        }
    }
    DshSettingsSection(title = strings.catalogCommunitySharingSection) {
        if (!simple) DshSettingsRow(strings.catalogCommunity, subtitle = strings.catalogCommunitySummary,
            onClick = { navigate(ShellPage.Community) })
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
    settingsChat: ChatHostModel? = null, returnHome: () -> Unit = back,
) {
    val saving by model.saving.collectAsState()
    val failed by model.saveFailed.collectAsState()
    val context = LocalContext.current
    var license by remember { mutableStateOf<String?>(null) }
    var problem by remember { mutableStateOf(false) }
    val device = model.device
    val source = settingsChat?.carrier
    fun ownsLogin() = source != null && settingsChat != null && settingsChat.owns(source) &&
        !settingsChat.safeMode && !settingsChat.agentOnly && settingsChat.status != ChatHomeStatus.SignInRequired
    val available = ownsLogin()
    var preview by remember(source, available) { mutableStateOf(false) }
    if (preview && available && source != null && settingsChat != null) {
        val close = { preview = false }
        if (settingsChat.relayHost) RelayWebPage(source, strings, ::ownsLogin, close)
        else {
            val host = remember(source) { settingsChat.pluginWeb(source) }
            io.github.kouzakiumi.dsh_pocket.settings.SessionWeb(host, null, settingsChat.managedLocal,
                false, strings, ::ownsLogin, close)
        }
        return
    }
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
        DiagnosticsPage(device, strings, back, settingsChat, returnHome)
        return
    }
    fun launch(intent: Intent) {
        problem = runCatching { context.startActivity(intent) }.isFailure
    }
    fun leave() {
        if (license == null) back() else license = null
    }
    BackHandler(enabled = license != null, onBack = ::leave)
    DshSettingsScaffold(
        title = license ?: page.title(strings), onNavigateBack = ::leave, backContentDescription = strings.commonBack,
        modifier = Modifier.testTag("page-${page.name}"),
    ) {
        if (failed || problem) item {
            Text(if (failed) strings.commonSaveFailedRetry else strings.accessOpenFailed, Modifier.padding(16.dp),
                color = MaterialTheme.colorScheme.error)
        }
        when (page) {
            ShellPage.Interface -> item {
                DshSettingsSection(Modifier.selectableGroup(), title = strings.hubInterfaceHome) {
                    for (web in listOf(false, true)) {
                        val active = web == options.webHome
                        val choose = { if (!saving && !active) model.change { interfaceMode(web) } }
                        DshSettingsRow(if (web) strings.stateUiWeb else strings.stateUiNative,
                            modifier = Modifier.testTag(if (web) "ui-mode-web" else "ui-mode-native")
                                .semantics { selected = active },
                            subtitle = if (web) strings.hubInterfaceWebHint else null,
                            role = Role.RadioButton, enabled = !saving, onClick = choose,
                            trailing = { RadioButton(active, onClick = null, enabled = !saving) })
                    }
                }
                DshSettingsSection(title = strings.commonWeb) {
                    DshSettingsRow(strings.hubInterfaceOpenWeb, Modifier.testTag("settings-open-web"),
                        enabled = options.webHome || available,
                        subtitle = if (options.webHome || available) null else strings.webHostUnavailable,
                        onClick = { if (options.webHome) returnHome() else if (ownsLogin()) preview = true })
                    DshSettingsSwitchRow(strings.hubInterfacePhoneLayout, options.webPhoneLayout,
                        { value -> model.change { phoneLayout(value) } }, enabled = !saving,
                        subtitle = strings.hubSettingsWebPhoneLayoutHint)
                }
                DshSettingsSection(title = strings.hubSettingsChat) {
                    DshSettingsSwitchRow(strings.slimTitle, options.simple,
                        { value -> model.change { simple(value) } }, subtitle = strings.slimStepMessage, enabled = !saving)
                    val value = options.chat
                    var size by remember(value.textScale) { mutableFloatStateOf(value.textScale * 16) }
                    DshSettingsValueRow(strings.hubSettingsChatTextSize, chatSizeLabel(size / 16f))
                    Slider(size, { size = it }, Modifier.padding(horizontal = 20.dp).testTag("chat-text-size"),
                        enabled = !saving, valueRange = 8f..32f, steps = 23,
                        onValueChangeFinished = { val chosen = size.roundToInt(); model.change { textSize(chosen) } })
                    Toggle(strings.hubSettingsCollapseSteps, SwitchKey.FoldTurns, value.foldCompletedTurns,
                        model, strings.hubSettingsCollapseStepsHint)
                    Toggle(strings.hubHardwareEnterSends, SwitchKey.HardwareEnter, value.hardwareEnterSends, model,
                        strings.hubHardwareEnterSendsHint)
                    if (hasEngine) Toggle(strings.hubSettingsVisualReplies, SwitchKey.VisualReplies, options.visualReplies,
                        model, "${strings.hubSettingsVisualRepliesHint} · ${strings.hubSettingsRestartRequired}")
                }
                TableTintSection(strings, options.chat.tableTint, !saving) { model.change { tableTint(it) } }
                DshSettingsSection(title = strings.hubStartPage) {
                    Toggle(strings.hubChatSuggestions, SwitchKey.Suggestions, options.chat.suggestions, model,
                        strings.hubChatSuggestionsHint)
                }
                DshSettingsSection(title = strings.feelSection) {
                    val fine = io.github.kouzakiumi.dsh_pocket.core.design.LocalDshFeedback.current.fineMotor
                    val prefs = options.feedback
                    Toggle(strings.feelHaptics, SwitchKey.Haptics, prefs.haptics, model, strings.feelHapticsHint)
                    Toggle(strings.feelStreamHaptics, SwitchKey.StreamHaptics, prefs.stream && prefs.haptics && fine, model,
                        if (fine) strings.feelStreamHapticsHint else strings.feelStreamHapticsCoarse, enabled = prefs.haptics && fine)
                    Toggle(strings.feelSounds, SwitchKey.Sounds, prefs.sounds, model, strings.feelSoundsHint)
                }
                QuickPanelSettings(model.quickPanel, strings)
                HostUiStatus(model.hostUi, strings)
                if (available && settingsChat != null && source != null) {
                    io.github.kouzakiumi.dsh_pocket.settings.InlineEngineSettings(
                        source, strings, settingsChat.managedLocal, privacy = false, current = ::ownsLogin)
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
                    val allow = options.animations && systemMotionAllowed()
                    val focus = LocalSettingFocus.current
                    val detailTarget = motionDetails.any { it.name == focus }
                    var expanded by rememberSaveable(focus) { mutableStateOf(detailTarget) }
                    Toggle(strings.performanceBlur, SwitchKey.Blur, options.blur, model)
                    val fallback = !allow && (detailTarget || focus == SwitchKey.Fluid.name)
                    CompositionLocalProvider(LocalSettingFocus provides if (fallback) SwitchKey.Animations.name else focus) {
                        Toggle(strings.performanceAnimations, SwitchKey.Animations, options.animations, model,
                            strings.performanceSystemMotion)
                    }
                    if (allow) {
                        val motion = options.chat.motion
                        Toggle(strings.performanceFluid, SwitchKey.Fluid, motion.fluid, model, strings.performanceFluidHint)
                        val count = listOf(motion.progressiveBlur, motion.textShimmer, motion.textScramble, motion.dynamicToolbar)
                            .count { it }
                        DshSettingsRow(strings.performanceMotionDetails, Modifier.testTag("performance-motion-details"),
                            subtitle = strings.performanceMotionDetailsHint, value = "$count/4", onClick = { expanded = !expanded },
                            trailing = { Text(if (expanded) "⌃" else "⌄") })
                        if (expanded) {
                            Toggle(strings.performanceProgressiveBlur, SwitchKey.ProgressiveBlur, motion.progressiveBlur, model,
                                strings.performanceProgressiveBlurHint, enabled = options.blur)
                            Toggle(strings.performanceTextShimmer, SwitchKey.TextShimmer, motion.textShimmer, model,
                                strings.performanceTextShimmerHint)
                            Toggle(strings.performanceTextScramble, SwitchKey.TextScramble, motion.textScramble, model,
                                strings.performanceTextScrambleHint)
                            Toggle(strings.performanceDynamicToolbar, SwitchKey.DynamicToolbar, motion.dynamicToolbar, model,
                                strings.performanceDynamicToolbarHint)
                        }
                    }
                    if (options.overrides.any { it in effectKeys }) {
                        DshSettingsRow(strings.performanceFollowMode, Modifier.testTag("performance-reset-effects"),
                            showChevron = false, enabled = !saving, onClick = { model.change { resetEffects() } })
                    }
                    if (device != null) {
                        Toggle(strings.phoneEngineAutoStart, SwitchKey.AutoStart, options.autoStart, model)
                        if (SwitchKey.AutoStart in options.overrides) TextButton(
                            onClick = { model.change { set(SwitchKey.AutoStart, null) } }, enabled = !saving,
                        ) {
                            Text(strings.performanceFollowMode)
                        }
                    }
                }
            }
            ShellPage.SystemAccess -> item { AccessRows(strings, notificationsOnly = false, launch = ::launch) }
            ShellPage.Background -> item {
                if (device != null) {
                    ProtectionRows(strings, device, ::launch)
                    device.remoteProtection?.let { RemoteProtectionRows(strings, it, ::launch) }
                }
                else Text(strings.backgroundProtectionUnavailable, Modifier.padding(16.dp))
            }
            ShellPage.Privacy -> item {
                DshSettingsSection(title = strings.shellUsagePrivacyTitle, footer = strings.shellUsagePrivacyBody) {
                    DshSettingsRow(strings.remoteHostedMyLinks, Modifier.testTag("settings-SharedLinks"),
                        onClick = { navigate(ShellPage.SharedLinks) })
                    if (available) DshSettingsRow(strings.hubSettingsShareConfig, Modifier.testTag("settings-share-profile"),
                        onClick = {
                            if (ownsLogin() && model.inbox.current == null) model.inbox.offer(ShellEntry.Share(profileOnly = true, source = source))
                        })
                    DshSettingsRow(strings.accessPageTitle, onClick = { navigate(ShellPage.SystemAccess) })
                    DshSettingsRow(strings.pluginsNotifications, onClick = { navigate(ShellPage.Notifications) })
                }
                if (available && settingsChat != null && source != null) {
                    io.github.kouzakiumi.dsh_pocket.settings.InlineEngineSettings(
                        source, strings, settingsChat.managedLocal, privacy = true, current = ::ownsLogin)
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
                    LocalAskGuide.current?.let { guide ->
                        DshSettingsRow(strings.askAiHelpTitle, Modifier.testTag("about-ask"), subtitle = strings.askAiHelpSubtitle,
                            onClick = { guide.open(GuideTopic.Overview) })
                    }
                    DshSettingsRow(strings.shellOfficialGithubRepo, onClick = {
                        launch(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/KouzakiUmi/dsh-pocket")))
                    })
                    DshSettingsRow(strings.hubSettingsLicenses, onClick = { navigate(ShellPage.Licenses) })
                    DshSettingsRow(strings.hubPrivacy, onClick = { navigate(ShellPage.Privacy) })
                }
                UpdateRows(model.updates, strings, onPair = { navigate(ShellPage.AndroidShell) })
            }
            ShellPage.Licenses -> item { Licenses(license, strings) { license = it } }
            else -> Unit
        }
    }
}

internal val LocalSettingFocus = staticCompositionLocalOf<String?> { null }

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
/** Retain the former NativeTableTintPanel's 58 × 38 dp thumbnail and radio semantics.
 * The preview and the Markdown renderer resolve the same header and stripe colors. */
@Composable
internal fun TableTintSection(s: L10n, selectedTint: ChatTableTint, enabled: Boolean, select: (ChatTableTint) -> Unit) {
    val colors = MaterialTheme.colorScheme
    DshSettingsSection(Modifier.selectableGroup(), title = s.hubTableTint) {
        for (tint in ChatTableTint.entries) {
            val (title, description) = when (tint) {
                ChatTableTint.Follow -> s.hubTableTintFollow to s.hubTableTintFollowHint
                ChatTableTint.Fill -> s.hubTableTintFill to s.hubTableTintFillHint
                ChatTableTint.None -> s.hubTableTintNone to s.hubTableTintNoneHint
            }
            val active = selectedTint == tint
            DshSettingsRow(title, Modifier.testTag("table-tint-" + tint.pref).semantics { selected = active },
                subtitle = description, enabled = enabled, role = Role.RadioButton, onClick = { select(tint) },
                trailing = {
                    val fills = tint.tableFills()
                    val shape = RoundedCornerShape(5.dp)
                    val line = colors.outlineVariant
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Canvas(Modifier.size(58.dp, 38.dp).clip(shape)
                            .border(if (active) 1.4.dp else .8.dp, if (active) colors.primary else line, shape)) {
                            val h = size.height / 3
                            drawRect(fills.header, size = Size(size.width, h))
                            drawRect(fills.stripe, Offset(0f, h * 2), Size(size.width, h))
                            drawLine(line, Offset(center.x, 0f), Offset(center.x, size.height), .7.dp.toPx())
                            for (y in listOf(h, 2 * h)) drawLine(line, Offset(0f, y), Offset(size.width, y), .7.dp.toPx())
                        }
                        Spacer(Modifier.width(10.dp))
                        RadioButton(active, onClick = null, enabled = enabled)
                    }
                })
        }
    }
}

@Composable
internal fun Toggle(
    title: String, key: SwitchKey, value: Boolean, model: ShellModel, hint: String? = null, enabled: Boolean = true,
) {
    val busy by model.saving.collectAsState()
    val target = LocalSettingFocus.current == key.name
    val focus = if (target) {
        val requester = remember { BringIntoViewRequester() }
        var highlighted by remember { mutableStateOf(true) }
        LaunchedEffect(requester) {
            withFrameNanos { }
            requester.bringIntoView()
            kotlinx.coroutines.delay(1500)
            highlighted = false
        }
        Modifier.bringIntoViewRequester(requester).then(
            if (highlighted) Modifier.background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)) else Modifier,
        )
    } else Modifier
    DshSettingsSwitchRow(title, value, { model.change { set(key, it) } },
        focus.testTag("switch-${key.name}"), subtitle = hint, enabled = enabled && !busy)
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

internal fun appInfo(context: Context) =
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

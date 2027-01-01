package io.github.kouzakiumi.dsh_pocket.shell

import android.content.Context
import android.content.Intent
import android.net.Uri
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
import androidx.compose.ui.Alignment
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
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.FlutterSecureSecretStore
import io.github.kouzakiumi.dsh_pocket.settings.share.visibleHostedLinkCount
import io.github.kouzakiumi.dsh_pocket.phoneui.title as phoneTitle
import io.github.kouzakiumi.dsh_pocket.settings.ForumSettings
import io.github.kouzakiumi.dsh_pocket.settings.LocalWebPhoneLayout
import io.github.kouzakiumi.dsh_pocket.settings.SessionWeb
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
    ShellPage.Background -> s.pluginsBackgroundTitle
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
    ShellPage.Background -> listOf(s.searchKwBackground, s.searchSuggestBackground, s.phoneEngineKeepAlive,
        s.pluginsSystemBatteryOptimization, s.backgroundProtectionAudio, s.backgroundProtectionLocation).joinToString(",")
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
internal fun ShellSaveErrorBanner(
    strings: L10n,
    saving: Boolean,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
            .testTag("shell-save-error"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            strings.commonSaveFailedRetry,
            modifier = Modifier.weight(1f),
            color = MaterialTheme.colorScheme.error,
        )
        TextButton(
            onClick = onRetry,
            enabled = !saving,
            modifier = Modifier.testTag("shell-save-retry"),
        ) { Text(strings.commonRetry) }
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
            CompositionLocalProvider(LocalWebPhoneLayout provides options.webPhoneLayout) {
                SessionWeb(host, null, settingsChat.managedLocal, false, strings, ::ownsLogin, close)
            }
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
        DiagnosticsPage(device, strings, back, settingsChat, returnHome, onPhone = { navigate(ShellPage.Phone) },
            theme = model.configuration.value?.getOrNull()?.appearance?.themeMode, autoStart = options.autoStart)
        return
    }
    if (page == ShellPage.SystemAccess) {
        SystemAccessPage(strings, back)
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
        if (failed) item { ShellSaveErrorBanner(strings, saving, model::retrySave) }
        if (problem) item {
            Text(strings.accessOpenFailed, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error)
        }
        when (page) {
            ShellPage.Interface -> item {
                SlimModeSection(strings, shown = !options.simple, enabled = !saving) { shown ->
                    model.change { simple(!shown) }
                }
                DshSettingsSection(settingFocus("hubInterfaceHome").selectableGroup(), title = strings.hubInterfaceHome) {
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
                DshSettingsSection(title = strings.hubStartPage) {
                    Toggle(strings.hubChatSuggestions, SwitchKey.Suggestions, options.chat.suggestions, model,
                        strings.hubChatSuggestionsHint)
                }
                DshSettingsSection(settingFocus("commonWeb"), title = strings.commonWeb) {
                    DshSettingsRow(strings.hubInterfaceOpenWeb, settingFocus("hubInterfaceOpenWeb").testTag("settings-open-web"),
                        enabled = options.webHome || available,
                        subtitle = if (options.webHome || available) null else strings.webHostUnavailable,
                        onClick = { if (options.webHome) returnHome() else if (ownsLogin()) preview = true })
                    DshSettingsSwitchRow(strings.hubInterfacePhoneLayout, options.webPhoneLayout,
                        { value -> model.change { phoneLayout(value) } }, settingFocus("hubInterfacePhoneLayout"),
                        enabled = !saving, subtitle = strings.hubSettingsWebPhoneLayoutHint)
                }
                DshSettingsSection(title = strings.hubSettingsChat) {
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
                DshSettingsSection(title = strings.feelSection) {
                    val fine = io.github.kouzakiumi.dsh_pocket.core.design.LocalDshFeedback.current.fineMotor
                    val prefs = options.feedback
                    Toggle(strings.feelHaptics, SwitchKey.Haptics, prefs.haptics, model, strings.feelHapticsHint)
                    Toggle(strings.feelStreamHaptics, SwitchKey.StreamHaptics, prefs.stream && prefs.haptics && fine, model,
                        if (fine) strings.feelStreamHapticsHint else strings.feelStreamHapticsCoarse, enabled = prefs.haptics && fine)
                    Toggle(strings.feelSounds, SwitchKey.Sounds, prefs.sounds, model, strings.feelSoundsHint)
                }
                Box(settingFocus("quickPanel")) {
                    QuickPanelSettings(model.quickPanel, strings)
                }
                TableTintSection(strings, options.chat.tableTint, !saving) { model.change { tableTint(it) } }
                HostUiStatus(model.hostUi, strings)
                if (available && settingsChat != null && source != null) {
                    io.github.kouzakiumi.dsh_pocket.settings.InlineEngineSettings(
                        source, strings, settingsChat.managedLocal, privacy = false, current = ::ownsLogin)
                }
            }
            ShellPage.Notifications -> item {
                NotificationSettings(strings, model, options.alerts, saving, ::launch)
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
                    val request = LocalSettingFocus.current
                    val focus = request?.target
                    val detailTarget = motionDetails.any { it.name == focus }
                    var expanded by rememberSaveable(focus) { mutableStateOf(detailTarget) }
                    Toggle(strings.performanceBlur, SwitchKey.Blur, options.blur, model)
                    val fallback = !allow && (detailTarget || focus == SwitchKey.Fluid.name)
                    val anchor = if (fallback) request?.copy(target = SwitchKey.Animations.name) else request
                    CompositionLocalProvider(LocalSettingFocus provides anchor) {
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
            ShellPage.Background -> item {
                if (device != null) {
                    BackgroundSettings(strings, device, ::launch)
                }
                else Text(strings.backgroundProtectionUnavailable, Modifier.padding(16.dp))
            }
            ShellPage.Privacy -> item {
                val count by produceState<Int?>(null, context) {
                    value = try {
                        withContext(Dispatchers.IO) { visibleHostedLinkCount(FlutterSecureSecretStore(context.applicationContext)) }
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        // Keep the link to the full list, where unreadable storage can be retried.
                        null
                    }
                }
                PrivacyRows(strings, count, available, navigate) {
                    if (ownsLogin() && model.inbox.current == null) model.inbox.offer(ShellEntry.Share(profileOnly = true, source = source))
                }
                DshSettingsSection(title = strings.shellUsagePrivacyTitle, footer = strings.shellUsagePrivacyBody) {
                    DshSettingsRow(strings.accessPageTitle, onClick = { navigate(ShellPage.SystemAccess) })
                    DshSettingsRow(strings.pluginsNotifications, onClick = { navigate(ShellPage.Notifications) })
                }
                if (available && settingsChat != null && !settingsChat.managedLocal && source != null) {
                    io.github.kouzakiumi.dsh_pocket.settings.InlineEngineSettings(
                        source, strings, local = false, privacy = true, current = ::ownsLogin)
                }
                DshSettingsSection(title = strings.shellUsageDisclaimerTitle) {
                    Text(strings.shellUsageDisclaimerBody, Modifier.padding(16.dp))
                }
            }
            ShellPage.About -> item {
                Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    AboutPage(model, strings, navigate)
                }
            }
            ShellPage.Licenses -> item { Licenses(license, strings) { license = it } }
            else -> Unit
        }
    }
}

/** The target keeps its group expanded. Only the first mounted anchor may scroll this visit. */
internal data class SettingFocus(val target: String, private val consumed: MutableState<Boolean>) {
    fun claim(): Boolean {
        if (consumed.value) return false
        consumed.value = true
        return true
    }
}

internal val LocalSettingFocus = staticCompositionLocalOf<SettingFocus?> { null }

@Composable
internal fun rememberSettingFocus(target: String?): SettingFocus? {
    if (target == null) return null
    // The navigation entry survives lazy item recycling and visiting a child page.
    val consumed = rememberSaveable(target) { mutableStateOf(false) }
    return remember(target, consumed) { SettingFocus(target, consumed) }
}

@Composable
internal fun SlimModeSection(
    strings: L10n,
    shown: Boolean,
    enabled: Boolean,
    onToggle: (Boolean) -> Unit,
) {
    DshSettingsSection(settingFocus("slimMode"), title = strings.slimTitle, footer = strings.pocketSlimFooter) {
        DshSettingsSwitchRow(
            strings.hubSettingsCommunity,
            checked = shown,
            onCheckedChange = onToggle,
            modifier = Modifier.testTag("switch-slim-community"),
            subtitle = strings.slimCommunityDetail,
            enabled = enabled,
        )
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
/** Retain the former NativeTableTintPanel's 58 × 38 dp thumbnail and radio semantics.
 * The preview and the Markdown renderer resolve the same header and stripe colors. */
@Composable
internal fun TableTintSection(s: L10n, selectedTint: ChatTableTint, enabled: Boolean, select: (ChatTableTint) -> Unit) {
    val colors = MaterialTheme.colorScheme
    DshSettingsSection(settingFocus("hubTableTint").selectableGroup(), title = s.hubTableTint) {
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

/**
 * Coalesces rapid switch taps against ShellModel's async SharedPreferences write.
 * The displayed value changes immediately; taps arriving while a write is in flight are queued
 * (ShellModel.persist drops concurrent writes) and flushed once the current write settles.
 * A failed write reverts to the persisted value once instead of retrying in a loop.
 */
internal class OptimisticSwitch(initial: Boolean) {
    var displayed by mutableStateOf(initial)
        private set
    private var inFlight = false
    private var inFlightTarget = initial
    private var target by mutableStateOf(initial)
    private var queued = false

    fun userToggle(next: Boolean, saving: Boolean): Boolean? {
        displayed = next
        target = next
        if (inFlight || saving) {
            queued = true
            return null
        }
        inFlight = true
        inFlightTarget = next
        queued = false
        return next
    }

    fun settled(persisted: Boolean, saving: Boolean): Boolean? {
        if (saving) return null
        if (!inFlight) {
            if (queued && target != persisted) {
                inFlight = true
                inFlightTarget = target
                queued = false
                return target
            }
            queued = false
            if (target != persisted) {
                target = persisted
                displayed = persisted
            }
            return null
        }
        inFlight = false
        when {
            target == persisted -> {
                displayed = persisted
                queued = false
            }
            queued || target != inFlightTarget -> {
                inFlight = true
                inFlightTarget = target
                queued = false
                return target
            }
            else -> {
                // The write for this exact target failed to persist; show the real stored value.
                displayed = persisted
                target = persisted
                queued = false
            }
        }
        return null
    }
}

@Composable
internal fun Toggle(
    title: String, key: SwitchKey, value: Boolean, model: ShellModel, hint: String? = null, enabled: Boolean = true,
) {
    val busy by model.saving.collectAsState()
    val feedback = LocalDshFeedback.current
    val state = remember(key) { OptimisticSwitch(value) }
    LaunchedEffect(value, busy, model) {
        val followUp = state.settled(value, busy)
        if (followUp != null) model.change { set(key, followUp) }
    }
    DshSettingsSwitchRow(title, state.displayed, { next ->
        val start = state.userToggle(next, model.saving.value)
        if (start != null) model.change { set(key, start) }
        if (next && key == SwitchKey.Haptics) feedback.emit(DshBeat.On, haptic = true, sound = false)
        if (next && key == SwitchKey.Sounds) feedback.emit(DshBeat.On, haptic = false, sound = true)
    }, settingFocus(key.name).testTag("switch-${key.name}"), subtitle = hint, enabled = enabled)
}

@Composable
internal fun PrivacyRows(
    strings: L10n, linkCount: Int?, available: Boolean, navigate: (ShellPage) -> Unit, shareProfile: () -> Unit,
) {
    DshSettingsSection(title = strings.hubPrivacySharing) {
        DshSettingsRow(strings.remoteHostedMyLinks, Modifier.testTag("settings-SharedLinks"),
            value = linkCount?.takeIf { it > 0 }?.toString(), onClick = { navigate(ShellPage.SharedLinks) })
        if (available) DshSettingsRow(strings.hubSettingsShareConfig,
            settingFocus("hubSettingsShareConfig").testTag("settings-share-profile"), onClick = shareProfile)
    }
    DshSettingsSection(title = strings.phoneLocalOcrTitle) {
        Text(strings.phoneLocalOcrDisclosure + "\n\n" + strings.phoneLocalOcrDetails, Modifier.padding(16.dp))
        DshSettingsRow(strings.phoneControlTitle, Modifier.testTag("privacy-phone-control"),
            subtitle = strings.phoneLocalOcrTitle, onClick = { navigate(ShellPage.Phone) })
    }
}

@Composable
internal fun settingFocus(key: String): Modifier {
    val request = LocalSettingFocus.current
    if (request == null || request.target != key) return Modifier
    val requester = remember { BringIntoViewRequester() }
    var highlighted by remember(request) { mutableStateOf(false) }
    LaunchedEffect(requester, request) {
        withFrameNanos { }
        if (!request.claim()) return@LaunchedEffect
        highlighted = true
        try {
            requester.bringIntoView()
            kotlinx.coroutines.delay(1500)
        } finally {
            highlighted = false
        }
    }
    return Modifier.bringIntoViewRequester(requester).then(
        if (highlighted) Modifier.background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)) else Modifier,
    )
}

internal fun appInfo(context: Context) =
    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))

@Composable
private fun Licenses(selected: String?, strings: L10n, select: (String) -> Unit) {
    val assets = LocalContext.current.assets
    LicensesContent(selected, strings, load = { target ->
        withContext(Dispatchers.IO) {
            if (target == null) {
                listOf("", "jsch/").flatMap { dir ->
                    assets.list(("licenses/" + dir).trimEnd('/')).orEmpty()
                        .filter { it.endsWith(".md") || it.endsWith(".txt") || it.startsWith("LICENSE") }
                        .map { dir + it }
                }
            } else assets.open("licenses/$target").bufferedReader().use { it.readText().chunked(4000) }
        }
    }, select = select)
}

@Composable
internal fun LicensesContent(
    selected: String?, strings: L10n, load: suspend (String?) -> List<String>, select: (String) -> Unit,
) {
    var attempt by remember(selected) { mutableIntStateOf(0) }
    val lines by produceState<List<String>?>(null, selected, attempt) {
        value = null
        value = try {
            load(selected)
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            throw cancel
        } catch (_: Exception) {
            emptyList()
        }
    }
    val data = lines
    when {
        data == null -> LinearProgressIndicator()
        data.isEmpty() -> DshSettingsSection {
            DshSettingsRow(
                strings.commonRetry,
                Modifier.testTag("licenses-retry"),
                subtitle = strings.commonFailedTryAgain,
                onClick = { attempt++ },
            )
        }
        selected == null -> DshSettingsSection { data.forEach { name -> DshSettingsRow(name, onClick = { select(name) }) } }
        else -> SelectionContainer {
            androidx.compose.foundation.lazy.LazyColumn(Modifier.fillMaxWidth().heightIn(max = 560.dp).padding(16.dp)) {
                items(data) { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
        }
    }
}

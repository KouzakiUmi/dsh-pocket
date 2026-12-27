package io.github.kouzakiumi.dsh_pocket.shell

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.shell.NativeSettingsSearchIndex.Companion.normalizeQuery
import io.github.kouzakiumi.dsh_pocket.shell.ShellPage.*
import io.github.kouzakiumi.dsh_pocket.shell.ShellPage.Appearance as AppearancePage

/** One definition for the six groups in the Android settings hub and search breadcrumbs. */
internal enum class SettingsGroup(val hue: Int, val links: List<Pair<ShellPage, Int>>) {
    Ai(0, listOf(Providers to 0xe09e, Agents to 0xe077, Permissions to 0xe083, Personalization to 0xe0ba)),
    Abilities(4, listOf(Phone to 0xe0be, WebSearch to 0xe0ab, Media to 0xe0d4, Plugins to 0xe0a0)),
    Look(1, listOf(AppearancePage to 0xe0ce, ChatTextSize to 0xe0b8)),
    General(5, listOf(
        Interface to 0xe011, Language to 0xe0ad, Notifications to 0xe05e, Voice to 0xe016,
        Performance to 0xe03b, Background to 0xe0c2, SystemAccess to 0xe085, Privacy to 0xe081,
    )),
    Hosts(6, listOf(Engine to 0xe077, Remote to 0xe07b, EngineSettings to 0xe03b)),
    Help(7, listOf(Community to 0xe0d6, Diagnostics to 0xe0b1, About to 0xe062));

    fun title(s: L10n): String = when (this) {
        Ai -> s.hubGroupAi
        Abilities -> s.hubGroupCapabilities
        Look -> s.hubSettingsAppearance
        General -> s.hubGroupGeneral
        Hosts -> s.hubGroupHosts
        Help -> s.hubGroupHelp
    }
}

internal data class SettingsAvailability(
    val engine: Boolean, val device: Boolean, val launcher: Boolean, val simple: Boolean,
) {
    fun supported(page: ShellPage) = when (page) {
        Settings, Search -> false
        Engine -> engine
        Launcher -> launcher
        Background, Diagnostics, Account -> device
        else -> device || page.phone == null
    }

    fun visibleLinks(group: SettingsGroup) = group.links.filter { (page, _) ->
        supported(page) && !(simple && page.communityDestination)
    }

    // A hidden community search result explains where to bring it back.
    fun destination(page: ShellPage) = if (simple && page.communityDestination) Interface else page
}

internal fun settingsSuggestions(s: L10n) = listOf(
    s.searchSuggestDark, s.searchSuggestBackground, s.searchSuggestPermission, s.searchSuggestTextSize,
)

private fun ShellPage.path(s: L10n): String {
    val parent = when (this) {
        Theme, Wallpaper, LaunchScreen, Launcher -> AppearancePage
        VoiceReading -> Voice
        SharedLinks -> Privacy
        Licenses -> About
        ReplyPrefs, Presets -> Personalization
        Channels -> Agents
        else -> when {
            engineNamespace != null && this != WebSearch -> EngineSettings
            phone != null && this != Phone -> Phone
            else -> null
        }
    }
    val group = SettingsGroup.entries.firstOrNull { it.links.any { (target, _) -> target == (parent ?: this) } }
    return listOfNotNull(
        s.commonSettings, group?.title(s), parent?.title(s),
        when (this) {
            Language, ChatTextSize, Agents, Community, Theme -> null
            else -> title(s)
        },
    ).joinToString(" › ")
}

private fun ShellPage.searchBonus() = when (this) {
    Providers, Permissions, Phone, SystemActions, WebSearch, Media, Plugins, AppearancePage, Notifications,
    Background, SystemAccess, Engine, Remote, Account, ChatTextSize, Theme -> 2
    else -> 0
}

internal val SwitchKey.settingsPage: ShellPage
    get() = when (this) {
        SwitchKey.HardwareEnter, SwitchKey.VisualReplies, SwitchKey.Suggestions, SwitchKey.FoldTurns,
        SwitchKey.Haptics, SwitchKey.StreamHaptics, SwitchKey.Sounds -> Interface
        SwitchKey.AutoStart, SwitchKey.Blur, SwitchKey.Animations, SwitchKey.Fluid, SwitchKey.ProgressiveBlur,
        SwitchKey.TextShimmer, SwitchKey.TextScramble, SwitchKey.DynamicToolbar -> Performance
        else -> Notifications
    }

private fun SwitchKey.searchLabels(s: L10n): Pair<String, String> = when (this) {
    SwitchKey.Alerts -> s.pluginsAllowNotifications to s.searchKwNotifyEnabled
    SwitchKey.Completed -> s.pluginsTurnComplete to s.searchKwNotifyDone
    SwitchKey.Failed -> s.pluginsErrorOrStopped to s.searchKwNotifyFailed
    SwitchKey.Approval -> s.commonWaitingApproval to s.searchKwNotifyApproval
    SwitchKey.Question -> s.pluginsQuestions to s.searchKwNotifyQuestion
    SwitchKey.Live -> s.liveSettingsSwitch to s.searchKwNotifyLive
    SwitchKey.Haptics -> s.feelHaptics to (s.feelHapticsHint + "," + s.searchKwFeelHaptics)
    SwitchKey.StreamHaptics -> s.feelStreamHaptics to (s.feelStreamHapticsHint + "," + s.searchKwFeelHaptics)
    SwitchKey.Sounds -> s.feelSounds to (s.feelSoundsHint + "," + s.searchKwFeelSounds)
    SwitchKey.FoldTurns -> s.hubSettingsCollapseSteps to s.searchKwFoldTurns
    SwitchKey.Suggestions -> s.hubChatSuggestions to (s.hubChatSuggestionsHint + "," + s.searchKwChatSuggestions)
    SwitchKey.HardwareEnter -> s.hubHardwareEnterSends to s.hubHardwareEnterSendsHint
    SwitchKey.VisualReplies -> s.hubSettingsVisualReplies to s.searchKwVisualReplies
    SwitchKey.AutoStart -> s.phoneEngineAutoStart to s.searchKwAutoStart
    SwitchKey.Blur -> s.performanceBlur to s.searchKwBlur
    SwitchKey.Animations -> s.performanceAnimations to s.searchKwAnimations
    SwitchKey.Fluid -> s.performanceFluid to s.searchKwFluidMotion
    SwitchKey.ProgressiveBlur -> s.performanceProgressiveBlur to s.searchKwMotionDetails
    SwitchKey.TextShimmer -> s.performanceTextShimmer to s.searchKwMotionDetails
    SwitchKey.TextScramble -> s.performanceTextScramble to s.searchKwMotionDetails
    SwitchKey.DynamicToolbar -> s.performanceDynamicToolbar to s.searchKwMotionDetails
}

private fun searchWords(title: String, path: String, keywords: String) = NativeSettingsSearchIndex.Words(
    normalizeQuery(title), normalizeQuery(path),
    keywords.split(',', '，', '、').mapNotNull { keyword ->
        keyword.trim().takeIf(String::isNotEmpty)?.let { NativeSettingsSearchIndex.Synonym(it) }
    },
)

private fun ShellPage.extraSearchWords(s: L10n): String = when (this) {
    SystemActions -> s.searchKwSystemActions
    Rules -> s.searchKwAppRules
    PhoneDnd -> s.searchKwDnd
    PhoneSkills -> s.searchKwPhoneSkills
    PhoneUnlocks -> s.searchKwPhoneUnlock
    PhoneRestore -> s.searchKwA11yRestore
    PhoneBackground -> s.searchKwPhoneBackgroundGuide
    PhoneConfirm -> s.searchKwPhoneConfirm + "," + s.searchKwPhoneConfirmEntry
    else -> ""
}

internal fun NativeSettingsHit.targetPage() = if (id.startsWith("switch-")) {
    SwitchKey.valueOf(id.removePrefix("switch-")).settingsPage
} else ShellPage.valueOf(id.substringBefore('/'))

// Keep each row separate. A user can find a setting by its exact name or a
// translated alias, while the breadcrumb still names the containing page.
private fun searchRows(strings: L10n, locales: List<L10n>, availability: SettingsAvailability) = buildList {
    fun row(page: ShellPage, key: String, labels: (L10n) -> Pair<String, String>) {
        if (!availability.supported(page)) return
        val title = labels(strings).first
        if (title == page.title(strings)) return
        val words = locales.map {
            val (label, keywords) = labels(it)
            searchWords(label, page.path(it), keywords)
        }
        add(NativeSettingsSearchIndex.Entry(page.name + "/" + key, title, words, detail = page.path(strings)))
    }
    row(About, "askAiHelpTitle") { it.askAiHelpTitle to it.searchKwHelp }
    row(Providers, "engineProviderAdd") { it.engineProviderAdd to it.searchKwAddProvider }
    row(Permissions, "featuresCurrentChat") { it.featuresCurrentChat to it.searchKwPermissionCurrent }
    row(Permissions, "featuresNewChatDefault") { it.featuresNewChatDefault to it.searchKwPermissionDefault }
    row(Permissions, "hubSettingsPhoneFiles") { it.hubSettingsPhoneFiles to it.searchKwPhoneFiles }
    row(Phone, "phoneAutoCollapse") { it.phoneAutoCollapse to it.searchKwPhoneAutoCollapse }
    row(Phone, "phoneEdgeGlow") { it.phoneEdgeGlow to it.searchKwPhoneEdgeGlow }
    row(Phone, "phoneSystemIsland") { it.phoneSystemIsland to it.searchKwPhoneSystemIsland }
    row(Phone, "phoneReturnAfterDone") { it.phoneReturnAfterDone to it.searchKwPhoneReturn }
    row(Plugins, "pluginsMarketTitle") { it.pluginsMarketTitle to it.searchKwPluginsMarket }
    row(WebSearch, "searchApiKey") { it.searchApiKey to it.searchKwWebSearchKey }
    row(AppearancePage, "shellAccentColor") { it.shellAccentColor to it.searchKwAccent }
    row(Launcher, "iconShortcutRow") { it.iconShortcutRow to it.searchKwIconShortcut }
    row(AppearancePage, "pluginsFeatureIcons") { it.pluginsFeatureIcons to it.searchKwTileStyle }
    row(AppearancePage, "hubSettingsUiFont") { it.hubSettingsUiFont to it.searchKwUiFont }
    row(AppearancePage, "hubSettingsMonoFont") { it.hubSettingsMonoFont to it.searchKwMonoFont }
    row(AppearancePage, "themePacks") {
        it.studio("主题包", "Theme Packs") to (it.searchKwTheme + ",theme pack,主题包,晨雾玻璃,素纸,竹青,墨黑,樱卡,琥珀")
    }
    row(Interface, "hubTableTint") { it.hubTableTint to it.searchKwTableTint }
    row(Interface, "hubInterfaceHome") { it.hubInterfaceHome to it.searchKwUiMode }
    row(Interface, "commonWeb") { it.commonWeb to it.searchKwGeneral }
    row(Interface, "hubInterfaceOpenWeb") { it.hubInterfaceOpenWeb to it.searchKwOpenWeb }
    row(Interface, "hubInterfacePhoneLayout") { it.hubInterfacePhoneLayout to it.searchKwWebPhoneLayout }
    row(Interface, "engineGeneralShowCodingView") { it.engineGeneralShowCodingView to it.searchKwWebCodingView }
    row(Interface, "engineGeneralCollapseTiming") { it.engineGeneralCollapseTiming to it.searchKwWebCollapse }
    row(Interface, "engineGeneralBusySend") { it.engineGeneralBusySend to it.searchKwWebBusySend }
    row(Performance, "performanceRefresh") { it.performanceRefresh to it.searchKwRefreshRate }
    row(Notifications, "pluginsSystemSettings") {
        it.pluginsSoundBannerLockScreen to (it.searchKwNotifySystem + "," + it.pluginsSystemSettings)
    }
    row(Privacy, "hubSettingsShareConfig") { it.hubSettingsShareConfig to it.searchKwShareConfig }
    row(Privacy, "engineChatLogUpload") { it.engineChatLogUpload to it.searchKwChatLogUpload }
    row(Engine, "phoneSafeAutoSettings") { it.phoneSafeAutoSettings to it.searchKwAutoSafe }
    row(Engine, "phoneSafeStartSettings") { it.phoneSafeStartSettings to it.searchKwSafeMode }
    row(Engine, "workspaceRecoveryEnable") { it.workspaceRecoveryEnable to it.searchKwWorkspaceRecovery }
    row(Engine, "fileSharingWorkspaceTitle") { it.fileSharingWorkspaceTitle to it.searchKwWorkspaceShare }
    row(Engine, "fileSharingRootMaintenanceTitle") { it.fileSharingRootMaintenanceTitle to it.searchKwRootMaintenance }
    row(Engine, "fileSharingOpenFilesTitle") { it.fileSharingOpenFilesTitle to it.searchKwOpenDocumentsUi }
    row(Engine, "phoneEngineReset") { it.phoneEngineReset to it.searchKwEngineReset }
    row(Engine, "localEnvUninstall") { it.localEnvUninstall to it.searchKwEngineUninstall }
    row(Remote, "computerPairEntry") { it.computerPairEntry to it.searchKwPairComputer }
    row(Remote, "remoteAddSshHost") { it.remoteAddSshHost to it.searchKwAddSshHost }
    row(Remote, "remoteAutoConnectOnStartup") { it.remoteAutoConnectOnStartup to it.searchKwRemoteAutoConnect }
    row(Remote, "remoteCompactHistory") { it.remoteCompactHistory to it.searchKwRemoteCompactHistory }
    row(Remote, "sessionBackup") { it.backupTitle to it.backupSearchKeywords }
    row(Subagent, "engineSubagentMaxDepth") { it.engineSubagentMaxDepth to it.searchKwSubagentDepth }
    row(AgentLoop, "engineAgentMaxParallelCalls") { it.engineAgentMaxParallelCalls to it.searchKwParallelCalls }
    row(Shell, "engineFieldCommandTimeout") { it.engineFieldCommandTimeout to it.searchKwCommandTimeout }
    row(About, "commonVersion") { it.commonVersion to it.searchKwVersion }
    row(About, "updateCheck") { it.updateCheck to it.searchKwUpdate }
    row(About, "updateAutoCheck") { it.updateAutoCheck to it.searchKwUpdateAuto }
}

/** Built once per language/availability change. Text edits only rerank the resident catalog. */
internal fun settingsSearchIndex(strings: L10n, availability: SettingsAvailability): NativeSettingsSearchIndex {
    val locales = L10nLocale.entries.map { L10n.of(it) }
    val pages = ShellPage.entries.filter(availability::supported).map { target ->
        val feature = target == Workspaces || target == Schedules || target == Forum
        val words = locales.map { labels ->
            searchWords(target.title(labels), target.path(labels) + " " + target.name, target.keywords(labels) + "," + target.extraSearchWords(labels))
        }
        val detail = when {
            availability.destination(target) != target -> strings.searchNeedsSlimShown
            feature -> strings.hubSettingsAllFeatures
            else -> target.path(strings)
        }
        NativeSettingsSearchIndex.Entry(
            target.name, target.title(strings), words, detail = detail, feature = feature, bonus = target.searchBonus(),
        )
    }
    val switches = SwitchKey.entries.filter {
        when (it) {
            SwitchKey.Live, SwitchKey.AutoStart -> availability.device
            SwitchKey.VisualReplies -> availability.engine
            else -> true
        }
    }.map { key ->
        val words = locales.map { labels ->
            val (title, keywords) = key.searchLabels(labels)
            searchWords(title, key.settingsPage.path(labels), keywords)
        }
        NativeSettingsSearchIndex.Entry("switch-${key.name}", key.searchLabels(strings).first, words,
            detail = key.settingsPage.path(strings))
    }
    return NativeSettingsSearchIndex(pages + switches + searchRows(strings, locales, availability))
}

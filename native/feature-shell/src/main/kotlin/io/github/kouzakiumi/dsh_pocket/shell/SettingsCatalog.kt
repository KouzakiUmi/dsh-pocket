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
    SwitchKey.Haptics -> s.feelHaptics to s.feelHapticsHint
    SwitchKey.StreamHaptics -> s.feelStreamHaptics to s.feelStreamHapticsHint
    SwitchKey.Sounds -> s.feelSounds to s.feelSoundsHint
    SwitchKey.FoldTurns -> s.hubSettingsCollapseSteps to s.searchKwFoldTurns
    SwitchKey.Suggestions -> s.hubChatSuggestions to s.hubChatSuggestionsHint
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

/** Built once per language/availability change. Text edits only rerank the resident catalog. */
internal fun settingsSearchIndex(strings: L10n, availability: SettingsAvailability): NativeSettingsSearchIndex {
    val locales = L10nLocale.entries.map { L10n.of(it) }
    val pages = ShellPage.entries.filter(availability::supported).map { target ->
        val feature = target == Workspaces || target == Schedules || target == Forum
        val words = locales.map { labels ->
            searchWords(target.title(labels), target.path(labels) + " " + target.name, target.keywords(labels))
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
    return NativeSettingsSearchIndex(pages + switches)
}

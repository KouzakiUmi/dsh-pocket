package io.github.kouzakiumi.dsh_pocket.shell

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentBackendInfo
import io.github.kouzakiumi.dsh_pocket.shell.NativeSettingsSearchIndex.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeSettingsSearchIndexTest {
    @Test fun backupAndRemotePreferencesAreIndividuallyAddressableFromOtherLanguages() {
        val en = L10n.forTag("en")
        val zh = L10n.forTag("zh")
        val index = settingsSearchIndex(en, full)
        for ((title, key) in listOf(
            zh.backupTitle to "sessionBackup",
            zh.remoteAutoConnectOnStartup to "remoteAutoConnectOnStartup",
            zh.remoteCompactHistory to "remoteCompactHistory",
            en.computerPairEntry to "computerPairEntry",
            en.remoteAddSshHost to "remoteAddSshHost",
        )) {
            val hit = index.search(title).first()
            assertEquals("Remote/$key", hit.id)
            assertEquals(ShellPage.Remote, hit.targetPage())
            assertTrue(hit.enabled)
        }
    }

    @Test fun translatedRowKeywordsPointToTheRightPageAndRespectHostAvailability() {
        val s = L10n.forTag("zh")
        val en = L10n.forTag("en")
        val full = SettingsAvailability(true, true, true, false)
        val index = settingsSearchIndex(s, full)
        fun result(query: String, title: String) = index.search(query).first { it.title == title }
        assertEquals(ShellPage.Interface, result(en.hubInterfaceOpenWeb, s.hubInterfaceOpenWeb).targetPage())
        assertEquals(ShellPage.Interface, result(en.engineGeneralBusySend, s.engineGeneralBusySend).targetPage())
        for (query in listOf(en.engineChatLogUpload, s.engineChatLogUpload, "telemetry", "上传日志")) {
            assertTrue(index.search(query).none { it.id == "Privacy/engineChatLogUpload" || it.title == s.engineChatLogUpload })
        }
        assertEquals(ShellPage.Privacy, result(en.hubSettingsShareConfig, s.hubSettingsShareConfig).targetPage())
        assertEquals(ShellPage.Engine, result(en.phoneEngineReset, s.phoneEngineReset).targetPage())
        assertEquals(ShellPage.Phone, result(en.phoneAutoCollapse, s.phoneAutoCollapse).targetPage())
        assertEquals(ShellPage.Rules, result("blocklist", ShellPage.Rules.title(s)).targetPage())
        assertEquals("switch-Suggestions", result("suggestion cards", s.hubChatSuggestions).id)
        assertEquals(ShellPage.Interface, result("suggestion cards", s.hubChatSuggestions).targetPage())
        assertEquals(ShellPage.Notifications,
            result(en.pluginsSoundBannerLockScreen, s.pluginsSoundBannerLockScreen).targetPage())
        val limited = settingsSearchIndex(s, full.copy(engine = false, device = false))
        assertTrue(limited.search(en.phoneEngineReset).none { it.title == s.phoneEngineReset })
        assertTrue(limited.search(en.phoneAutoCollapse).none { it.title == s.phoneAutoCollapse })
    }

    @Test fun guideQuestionsReachTheEditableDraftWithTheOriginalHostAndLocaleRules() {
        val topic = io.github.kouzakiumi.dsh_pocket.core.design.GuideTopic.PhoneControl
        val strings = L10n.forTag("zh")
        val question = ShellEntry.Guide(topic, topic.question(strings))
        val local = question.prepare(strings, true, true) { error("local uses the installed skill") }
        assertEquals("/dsh-go-guide " + strings.askAiQuestionPhoneControl, local.text)
        assertNull(local.file)
        val attached = question.prepare(strings, false, true) { path ->
            assertEquals("skills/dsh-go-guide/zh-04-phone-control.md", path)
            byteArrayOf(1)
        }
        assertEquals("dsh-go-guide-phone-control.md", attached.file?.name)
        assertEquals("text/markdown", attached.file?.mime)
        val none = question.prepare(strings, false, false) { error("files unavailable") }
        assertEquals(strings.askAiNoGuide, none.note)
        assertEquals("draft\n\n" + strings.askAiAboutApp(question.question), mergeGuideText("draft  ", none.text))
        val english = L10n.forTag("ko")
        val missing = question.prepare(english, false, true) { path ->
            assertEquals("skills/dsh-go-guide/en-04-phone-control.md", path)
            throw java.io.FileNotFoundException()
        }
        assertNull(missing.file)
        assertEquals(english.askAiNoGuide, missing.note)
    }

    private val full = SettingsAvailability(engine = true, device = true, launcher = true, simple = false)

    @Test fun agentSummaryNeverShowsAnUnknownBackendIdOrClaimsDshOnAnAgentOnlyHost() {
        val s = L10n.forTag("en")
        val row = AgentBackendInfo("agent-id", "Agent label", acp = true, installed = true)
        assertEquals(s.agentBackendDsh, settingsAgentLabel(s, null, listOf(row), false))
        assertNull(settingsAgentLabel(s, null, listOf(row), true))
        assertEquals("Agent label", settingsAgentLabel(s, row.id, listOf(row), true))
        assertNull(settingsAgentLabel(s, row.id, emptyList(), false))
        assertNull(settingsAgentLabel(s, "another-host", listOf(row), false))
        assertNull(settingsAgentLabel(s, row.id, listOf(row.copy(label = " ")), false))
        assertNull(settingsAgentLabel(s, row.id, listOf(row.copy(label = "bad\nlabel")), false))
    }

    @Test fun androidHubKeepsItsOriginalGroupOrderAndNestedDestinations() {
        assertEquals(listOf(0, 4, 1, 5, 6, 7), SettingsGroup.entries.map { it.hue })
        assertEquals(
            listOf(
                "Providers Agents Permissions Personalization",
                "Phone WebSearch Media Plugins",
                "Appearance ChatTextSize",
                "Interface Language Notifications Voice Performance Background SystemAccess Privacy",
                "Engine Remote EngineSettings",
                "Community Diagnostics About",
            ),
            SettingsGroup.entries.map { group -> full.visibleLinks(group).joinToString(" ") { it.first.name } },
        )
        assertTrue(ShellPage.Appearance in devicePages)
        assertFalse(ShellPage.Agents in devicePages)
        val preview = SettingsAvailability(engine = false, device = false, launcher = false, simple = true)
        for (page in listOf(ShellPage.Account, ShellPage.Diagnostics, ShellPage.Engine, ShellPage.Launcher,
            ShellPage.Phone, ShellPage.Background, ShellPage.PhoneSkills)) assertFalse(preview.supported(page))
        assertFalse(preview.visibleLinks(SettingsGroup.Help).any { it.first.communityDestination })
    }

    @Test fun suggestionsReachAnActualSettingInEveryLanguage() {
        val targets = listOf(ShellPage.Theme, ShellPage.Background, ShellPage.Permissions, ShellPage.ChatTextSize)
        for (locale in L10nLocale.entries) {
            val labels = L10n.of(locale)
            val index = settingsSearchIndex(labels, full)
            settingsSuggestions(labels).zip(targets).forEach { (word, target) ->
                assertTrue("$locale $word → $target", index.search(word).any { it.id == target.name })
            }
        }
    }

    @Test fun searchShowsLocalizedBreadcrumbsAndKeepsTheHiddenCommunityExplanation() {
        val labels = L10n.forTag("zh")
        val simple = full.copy(simple = true)
        val index = settingsSearchIndex(labels, simple)
        val notice = index.search("notifications").first()
        assertEquals(ShellPage.Notifications.name, notice.id)
        assertEquals(listOf(labels.commonSettings, labels.hubGroupGeneral, labels.pluginsNotifications).joinToString(" › "),
            notice.detail)
        assertEquals(ShellPage.Agents.name, index.search(labels.agentsTitle).first().id)
        assertEquals(ShellPage.Interface.name, index.search(labels.hubQuickPanel).first().id)
        val toggle = index.search(labels.pluginsAllowNotifications).first()
        assertEquals("switch-Alerts", toggle.id)
        assertEquals(notice.detail, toggle.detail)
        assertEquals(ShellPage.Notifications, SwitchKey.Alerts.settingsPage)
        assertEquals(ShellPage.Performance, SwitchKey.Blur.settingsPage)
        assertEquals(ShellPage.Interface, SwitchKey.HardwareEnter.settingsPage)
        assertEquals(ShellPage.Interface, SwitchKey.FoldTurns.settingsPage)
        assertTrue(index.search(labels.hubSettingsCollapseSteps).any { it.id == "switch-FoldTurns" })
        assertEquals(labels.searchNeedsSlimShown,
            index.search(labels.hubSettingsCommunity).first { it.id == ShellPage.Community.name }.detail)
        assertEquals(ShellPage.Interface, simple.destination(ShellPage.Community))
        assertEquals(ShellPage.Community, full.destination(ShellPage.Community))
        assertEquals(ShellPage.Interface, simple.destination(ShellPage.Forum))
        assertEquals(ShellPage.Forum, full.destination(ShellPage.Forum))
        assertTrue(index.search(labels.viewScheduleTitle).first { it.id == ShellPage.Schedules.name }.feature)
    }

    @Test fun themePacksSearchAndAppearanceSummaryReflectActiveAccentOrPack() {
        val zh = L10n.forTag("zh")
        val index = settingsSearchIndex(zh, full)
        val hit = index.search("主题包").first { it.id == "Appearance/themePacks" }
        assertEquals(ShellPage.Appearance, hit.targetPage())
        assertTrue(index.search("素纸").any { it.id == "Appearance/themePacks" })

        val base = io.github.kouzakiumi.dsh_pocket.core.platform.storage.AppearanceSnapshot(
            language = io.github.kouzakiumi.dsh_pocket.core.platform.storage.AppLanguagePreference.ZH,
            themeMode = io.github.kouzakiumi.dsh_pocket.core.platform.storage.ThemeModePreference.SYSTEM,
            accentSource = io.github.kouzakiumi.dsh_pocket.core.platform.storage.AccentSourcePreference.PRESET,
            accentPresetId = "daiqing",
            accentCustomColor = 0xff4b67b4L,
            themePackId = null,
            notifyColor = null,
            uiFont = io.github.kouzakiumi.dsh_pocket.core.platform.storage.UiFontPreference.FOLLOW_THEME,
            monoFont = io.github.kouzakiumi.dsh_pocket.core.platform.storage.MonoFontPreference.FOLLOW_THEME,
        )
        val opts = ShellOptions(
            alerts = ShellNotificationPrefs(),
            chat = io.github.kouzakiumi.dsh_pocket.chat.ChatPreferences(),
            visualReplies = true,
            performance = PerformanceMode.Auto,
            refresh = RefreshMode.Auto,
            autoStart = true,
            blur = true,
            animations = true,
            lightweight = false,
            simple = false,
            recentSearches = emptyList(),
            overrides = emptySet(),
        )
        val presetConfig = ShellConfiguration(base, opts, io.github.kouzakiumi.dsh_pocket.core.design.DshAccent.DAIQING, null)
        assertEquals("${zh.shellAccentDaiqing} · ${zh.commonFollowSystem}",
            appearanceSummary(zh, presetConfig, zh.commonFollowSystem))

        val paper = io.github.kouzakiumi.dsh_pocket.core.design.ThemePack.PAPER
        val packConfig = ShellConfiguration(base.copy(themePackId = paper.id), opts,
            io.github.kouzakiumi.dsh_pocket.core.design.DshAccent.fromThemePack(paper), paper)
        assertEquals("${paper.displayName(zh.locale.tag)} · ${zh.commonFollowSystem}",
            appearanceSummary(zh, packConfig, zh.commonFollowSystem))
    }

    private fun synonym(text: String, normalized: String) = Synonym(text, normalized)

    private fun words(title: String, path: String = "", synonyms: List<Synonym> = emptyList()) =
        Words(title, path, synonyms)

    private fun entry(
        id: String, title: String, normalizedTitle: String, detail: String = "$id detail",
        feature: Boolean = false, enabled: Boolean = true, bonus: Int = 0, path: String = "",
        synonyms: List<Synonym> = emptyList(), extraWords: List<Words> = emptyList(),
    ) = Entry(id, title, listOf(words(normalizedTitle, path, synonyms)) + extraWords, detail, feature, enabled, bonus)

    @Test fun normalizesFullWidthDiacriticsWhitespaceAndCyrillic() {
        val spanish = entry(
            "spanish",
            "Configuración",
            "configuracion",
            bonus = 2,
            synonyms = listOf(synonym("Búsqueda", "busqueda")),
        )
        val index = NativeSettingsSearchIndex(listOf(spanish))
        for (query in listOf("ＣＯＮＦＩＧＵＲＡＣＩＯＮ", "configuracio\u0301n", " Configuración ")) {
            val hit = index.search(query).single()
            assertEquals("spanish", hit.id)
            assertEquals(102, hit.score)
            assertNull(hit.synonym)
        }
        val synonym = index.search("ＢＵＳＱＵＥＤＡ").single()
        assertEquals("Búsqueda", synonym.synonym)
        assertEquals(52, synonym.score)

        val multilingual = NativeSettingsSearchIndex(
            listOf(
                entry("cyrillic", "Ещё", "еще"),
                entry("chinese", "深色模式", "深色模式"),
            ),
        )
        assertEquals("cyrillic", multilingual.search("Ещё").single().id)
        assertEquals(80, multilingual.search("深 色").single().score)
    }

    @Test fun ranksTitleMatchesAboveSynonymsAndPath() {
        val index = NativeSettingsSearchIndex(
            listOf(
                entry("exact", "Alpha", "alpha"),
                entry("prefix", "Alphabet", "alphabet"),
                entry("contains", "Beta Alpha", "betaalpha"),
                entry("synonym-exact", "Other", "other", synonyms = listOf(synonym(" Alpha ", "alpha"))),
                entry("synonym", "Other too", "othertoo", synonyms = listOf(synonym("Alphabet", "alphabet"))),
                entry("path", "Elsewhere", "elsewhere", path = "settings/alpha"),
            ),
        )
        val hits = index.search("alpha")
        assertEquals(
            listOf("exact", "prefix", "contains", "synonym-exact", "synonym", "path"),
            hits.map { it.id },
        )
        assertEquals(listOf(100, 80, 60, 50, 40, 20), hits.map { it.score })
        assertEquals(" Alpha ", hits[3].synonym)
        assertEquals("Alphabet", hits[4].synonym)
        for (index in listOf(0, 1, 2, 5)) assertNull(hits[index].synonym)
    }

    @Test fun titleWinsAcrossLanguagesAndSynonymOnlySurvivesWhenBest() {
        val index = NativeSettingsSearchIndex(
            listOf(
                entry(
                    "multilingual",
                    "Alpha",
                    "unused",
                    extraWords = listOf(
                        words("other", synonyms = listOf(synonym("Alpha", "alpha"))),
                        words("alpha"),
                    ),
                ),
            ),
        )
        val hit = index.search("alpha").single()
        assertEquals(100, hit.score)
        assertNull(hit.synonym)
    }

    @Test fun onlySettingsReceiveBonusAndTiesKeepOriginalOrder() {
        val feature = entry("feature", "Feature", "alpha", feature = true, enabled = false, bonus = 99)
        val frequent = entry("frequent", "Frequent", "alpha", bonus = 2)
        val stable = entry("stable", "Stable", "alpha")
        val hits = NativeSettingsSearchIndex(listOf(feature, frequent, stable)).search("alpha")
        assertEquals(listOf("frequent", "feature", "stable"), hits.map { it.id })
        assertEquals(listOf(102, 100, 100), hits.map { it.score })
        assertTrue(hits[1].feature)
        assertFalse(hits[1].enabled)
        assertEquals("feature detail", hits[1].detail)
    }

    @Test fun returnsAtMostTwentyHitsWithoutReorderingEqualScores() {
        val entries = List(25) { index -> entry("entry-$index", "Entry $index", "alpha") }
        val hits = NativeSettingsSearchIndex(entries).search("alpha")
        assertEquals(20, hits.size)
        assertEquals(List(20) { "entry-$it" }, hits.map { it.id })
        assertTrue(hits.all { it.score == 100 })
    }

    @Test fun pastedWhitespaceAndDottedIUseDartRuneRules() {
        val index = NativeSettingsSearchIndex(listOf(entry("api", "API", "api")))
        for (query in listOf("APİ", "\uFEFFAPI", "AP\u0085I")) {
            assertEquals("api", index.search(query).single().id)
        }
        assertTrue(index.search("A\u001cPI").isEmpty())
    }

    @Test fun blankNormalizedQueriesReturnNoHits() {
        val index = NativeSettingsSearchIndex(listOf(entry("alpha", "Alpha", "alpha")))
        for (query in listOf("", " ", "\u3000", "\u0301", "\t\n")) {
            assertTrue(index.search(query).isEmpty())
        }
    }

    @Test fun focusRowsRouteEngineSwitchAndDeviceAnchorsWithoutCrossPageLeak() {
        val template = settingsSearchIndex(L10n.forTag("zh"), SettingsAvailability(true, true, true, false))
            .search("API").first()
        val engine = template.copy(id = "Engine/phoneEngineReset")
        assertEquals("phoneEngineReset", settingsSearchFocusRow(engine, ShellPage.Engine, ShellPage.Engine))
        assertNull(settingsSearchFocusRow(engine, ShellPage.Engine, ShellPage.Interface))

        val key = SwitchKey.Animations
        val switch = template.copy(id = "switch-${key.name}")
        val page = key.settingsPage
        assertEquals(key.name, settingsSearchFocusRow(switch, page, page))
        assertNull(settingsSearchFocusRow(switch, page, ShellPage.Settings))
        assertNull(settingsSearchFocusRow(template.copy(id = "Remote"), ShellPage.Remote, ShellPage.Remote))
    }
}

package io.github.kouzakiumi.dsh_pocket.shell

import io.github.kouzakiumi.dsh_pocket.core.platform.entry.IncomingShare
import io.github.kouzakiumi.dsh_pocket.settings.CommunityMarketEntry
import org.junit.Assert.*
import org.junit.Test

class ShellInboxTest {
    @Test fun switchingToAnAgentSupersedesALateDshShortcutButKeepsTheNextDraft() {
        val inbox = ShellInbox()
        val recent = checkNotNull(inbox.offer(ShellEntry.Recent("host", "old")))
        val draft = checkNotNull(inbox.offer(ShellEntry.Compose()))
        inbox.choseAgent()
        assertSame(recent, inbox.current)
        recent.routed = true
        inbox.choseAgent()
        assertSame(draft, inbox.current)
        draft.routed = true
        inbox.choseAgent()
        assertFalse(inbox.finish(recent))
        assertSame(draft, inbox.current)
    }

    @Test fun communityDropsUntrustedLinksAndKeepsThePromptAsAnUnsentDraft() {
        val source = """
            {
              "schema":1,"revision":4,
              "plugins":[{"name":"@org/useful"},{"name":"bad/package"},{"name":"https://example.org/run"}],
              "prompts":[{"title":"Debug","prompt":"  Check this   \n\n"},{"title":"missing"}],
              "groups":[{"title":"Blank"},{"title":"insecure","url":"javascript:void()"},
                {"title":"bad QR","url":"https://example.org","qr":"http://example.org"},
                {"title":"QQ","kind":"QQ","url":"https://example.org","copy":"123"},
                {"title":"Account","qr":"handle"}],
              "updates":[{"title":"old","date":"2025-12-01","url":"file:///tmp/private"},
                {"title":"now","date":"2026-01-01T00:00:00Z"},{"title":"wrong","date":"yesterday"}]
            }
        """.trimIndent()
        val feed = CommunityFeed.parse(source)
        val plugin = feed.plugins.single().open()
        assertEquals(ShellPage.Plugins, plugin.page)
        assertEquals("@org/useful", plugin.plugin)
        val draft = feed.prompts.single().draft()
        assertEquals("Check this\n\n", draft.share?.text)
        assertFalse(draft.voice)
        val inbox = ShellInbox()
        inbox.offer(draft)
        assertTrue(inbox.awaitingSelection)
        assertEquals(listOf("QQ", "Account"), feed.groups.map { it.title })
        assertEquals("qq", feed.groups.first().kind)
        assertEquals("https://example.org", feed.groups.first().qrData)
        assertEquals("123", feed.groups.first().copy)
        assertEquals("handle", feed.groups.last().qrData)
        assertTrue(communityQr(checkNotNull(feed.groups.first().qrData)).width > 20)
        assertEquals(listOf("now", "old"), feed.updates.map { it.title })
        assertNull(feed.updates.last().url)
    }

    @Test fun communityRequiresTheOriginalSchemaAndLimitsIndividualSections() {
        for (text in listOf("{}", "[]", """{"schema":2,"revision":0}""", """{"schema":1,"revision":"0"}""",
            """{"schema":1,"revision":-1}""", """{"schema":1,"revision":1}""" + " ".repeat(COMMUNITY_MAX_BYTES))) {
            assertTrue(runCatching { CommunityFeed.parse(text) }.isFailure)
        }
        val rows = (1..64).joinToString { """{"title":"row $it","prompt":"do $it","date":"2026-01-01"}""" }
        val feed = CommunityFeed.parse("""{"schema":1,"revision":1,"prompts":[$rows],"updates":[$rows]}""")
        assertEquals(50, feed.prompts.size)
        assertEquals(8, feed.updates.size)
    }

    @Test fun communityResolvesOnlyKnownMarketPicksAndRanksRecentActivityBeforeLikes() {
        val listings = ('a'..'g').map { CommunityMarketEntry(it.toString(), it.uppercase(), "summary") }
        val picks = listOf("a", "unknown", "b", "c").map { CommunityPlugin(it, "note $it") }
        val stats = parseCommunityStats("""
            {"schema":1,"plugins":{"a":{"l":99},"b":{"d":5,"t":3},"c":{"d":2,"l":2,"t":3},
                "d":{"d":4},"e":{"d":3},"f":{"d":1},"g":{"t":4}}}
        """)
        val matched = communityListings(picks, listings, stats)
        assertEquals(listOf("C", "B", "A"), matched.map { it.title })
        assertEquals("note c", matched.first().summary)
        assertEquals(listOf("C", "B", "A", "D", "E"), communityListings(emptyList(), listings, stats).map { it.title })
        assertEquals(listOf("A", "B", "C"), communityListings(picks, listings, emptyMap()).map { it.title })
    }

    @Test fun linksOnlySelectKnownPages() {
        assertEquals(ShellPage.PluginInventory, ShellPage.parse("dshgo://open/plugin-inventory"))
        assertEquals(ShellPage.Plugins, ShellPage.parse("dshgo://open/plugins"))
        assertEquals(ShellPage.Settings, ShellPage.parse("dshgo://open/settings"))
        assertEquals(ShellPage.Interface, ShellPage.parse("dshgo://open/chat-text-size"))
        assertEquals(ShellPage.Permissions, ShellPage.parse("dshgo://open/phone-files"))
        assertEquals(ShellPage.Search, ShellPage.parse("dshgo://open/all-features"))
        assertEquals(ShellPage.Theme, ShellPage.parse("DSHGO://OPEN/dark-mode/"))
        assertEquals(ShellPage.Appearance, ShellPage.parse("dshgo://open/mono-font"))
        assertEquals(ShellPage.Workspaces, ShellPage.parse("dshgo://open/workspaces"))
        assertEquals(WorkspacesPage, ShellEntry.Page(ShellPage.Workspaces).hostRoute())
        assertEquals(WorkspacesPage, ShellPage.Workspaces.menuRoute())
        assertFalse(ShellPage.Workspaces.availableBeforeLogin)
        assertEquals(ShellPage.Channels, ShellPage.parse("dshgo://open/agent-channels"))
        assertEquals(ShellPage.Agents, ShellPage.parse("dshgo://open/agents"))
        assertFalse(ShellPage.Agents.availableBeforeLogin)
        assertNull(ShellPage.parse("dshgo://open/agents?login=1"))
        assertEquals(ShellPage.Providers, ShellPage.parse("dshgo://open/models"))
        assertEquals(ShellPage.Remote, ShellPage.parse("dshgo://open/remote"))
        assertEquals(ShellPage.Notifications, ShellPage.parse("dshgo://open/notifications"))
        assertEquals(ShellPage.Community, ShellPage.parse("dshgo://open/community"))
        assertEquals(ShellPage.Forum, ShellPage.parse("dshgo://open/forum"))
        assertTrue(ShellPage.Community.communityDestination)
        assertTrue(ShellPage.Forum.communityDestination)
        assertFalse(ShellPage.Community.availableBeforeLogin)
        assertEquals(ShellPage.Diagnostics, ShellPage.parse("dshgo://open/diagnostics"))
        assertEquals(ShellPage.Wallpaper, ShellPage.parse("dshgo://open/wallpaper"))
        assertEquals(ShellPage.LaunchScreen, ShellPage.parse("dshgo://open/launch-screen"))
        assertEquals(ShellPage.PhoneSkills, ShellPage.parse("dshgo://open/phone-skills"))
        assertEquals(ShellPage.EngineSettings, ShellPage.parse("dshgo://open/engine-settings"))
        assertNull(ShellPage.parse("dshgo://open/phone-unlocks?grant=all"))
        assertNull(ShellPage.parse("dshgo://open/models?key=external"))
        for (uri in listOf(
            "https://open/appearance", "dshgo://share/appearance", "dshgo://open",
            "dshgo://open:80/settings", "dshgo://name@open/settings", "dshgo://open/settings?x=1",
            "dshgo://open/settings#session", "dshgo://open/plugins/%2e%2e/settings",
            "dshgo://open/voice-input", "dshgo://open/Settings", "dshgo://open/files",
            "dshgo://open/workspaces%2fprivate", "dshgo://open//settings", "dshgo://open/new",
        )) assertNull(uri, ShellPage.parse(uri))
    }

    @Test fun agentOnlyDesktopAcceptsAgentSettingsAndChannelLinksWithoutOpeningDshPages() {
        fun destination(link: String): Any? {
            val inbox = ShellInbox()
            inbox.openPage(link)
            return inbox.current?.entry?.agentOnlyRoute()
        }
        assertSame(AgentSettingsPage, destination("dshgo://open/agents"))
        assertSame(ChannelSettingsPage, destination("dshgo://open/agent-channels"))
        assertNull(destination("dshgo://open/models"))
        assertNull(destination("dshgo://open/agents?login=1"))
        assertNull(ShellEntry.Compose().agentOnlyRoute())
    }

    @Test fun externalRemoteLinksCannotSupplyASettingsCallerOrSearchTarget() {
        val inbox = ShellInbox()
        inbox.openPage("dshgo://open/remote")
        val page = inbox.current?.entry as ShellEntry.Page
        assertFalse(page.fromSettings)
        assertNull(page.focus)
        inbox.clear()
        inbox.openPage("dshgo://open/remote?fromSettings=true&focus=sessionBackup")
        assertSame(ShellEntry.Invalid, inbox.current?.entry)
    }

    @Test fun browserReturnsAndPrivateSharesOnlyEnterTheInMemoryQueue() {
        val inbox = ShellInbox()
        for (url in listOf("dshgo://go.dshtui.com/p/%40dsh-go%2Fmedia", "https://go.chimneys.ai/p/@dsh-go/media")) {
            inbox.openPage(url)
            val delivery = checkNotNull(inbox.current)
            val page = delivery.entry as ShellEntry.Page
            assertEquals(ShellPage.Plugins, page.page)
            assertEquals("@dsh-go/media", page.plugin)
            assertTrue(inbox.finish(delivery))
        }
        for (url in listOf("dshgo://go.dshtui.com.invalid/p/demo", "dshgo://user@go.chimneys.ai/p/demo",
            "dshgo://go.dshtui.com/p/demo?install=1", "dshgo://go.dshtui.com/p/%2e%2e%2ffile")) {
            inbox.openPage(url)
            assertSame(ShellEntry.Invalid, inbox.current?.entry)
            inbox.clear()
        }
        val link = "https://go.chimneys.ai/c/0123456789#k=" + "a".repeat(43)
        inbox.openPage("dshgo://forum/auth?payload=abc%3D")
        inbox.openPage(link)
        inbox.openPage(link.replace("go.chimneys.ai", "go.chimneys.ai.invalid"))
        val auth = checkNotNull(inbox.current)
        assertTrue(auth.entry is ShellEntry.Forum)
        assertTrue(inbox.finish(auth))
        val request = checkNotNull(inbox.current)
        assertEquals(link, (request.entry as ShellEntry.Share).link)
        assertFalse(request.entry.toString().contains("#k="))
        assertTrue(inbox.finish(request))
        assertSame(ShellEntry.Invalid, inbox.current?.entry)
    }

    @Test fun pairingIsAnOpaqueConsentRequestAndNeverAPageOrChatSelection() {
        val inbox = ShellInbox()
        val code = "cGFpci1zZWNyZXQtMTIzNA"
        val offer = "dshgo://pair?v=1&k=OS0XSjizsb6vrx_oJIcIQcX6UxvG6v22QCwSRmRIjBw" +
            "&s=$code&n=Desk&a=127.0.0.1:47116"
        assertNull(ShellPage.parse(offer))
        inbox.openPage(offer)
        val delivery = checkNotNull(inbox.current)
        val entry = delivery.entry as ShellEntry.Pairing
        assertTrue(entry.opensRemote())
        assertFalse(entry.toString().contains(code))
        assertEquals(offer, entry.link)
        assertFalse(inbox.awaitingSelection)
        assertTrue(inbox.finish(delivery))
        for (invalid in listOf(offer + "&s=$code", offer + "#extra", offer.replace("pair?", "pair/path?"),
            offer.replace("pair?", "user@pair?"), offer.replace("dshgo", "https"), offer + "a".repeat(8192))) {
            inbox.openPage(invalid)
            assertSame(ShellEntry.Invalid, inbox.current?.entry)
            inbox.clear()
        }
    }

    @Test fun lateOrDuplicateAnswersNeverConsumeTheNextShare() {
        val inbox = ShellInbox()
        val first = checkNotNull(inbox.offer(ShellEntry.Loading))
        val next = checkNotNull(inbox.offer(ShellEntry.Compose()))
        assertTrue(inbox.awaitingSelection)
        assertFalse(inbox.finish(next))
        assertSame(first, inbox.current)
        first.entry = ShellEntry.Compose()
        assertTrue(inbox.finish(first))
        assertFalse(inbox.finish(first))
        assertSame(next, inbox.current)
        inbox.clear()
        assertFalse(inbox.finish(next))
        assertFalse(inbox.awaitingSelection)
    }

    @Test fun aBurstDoesNotReplaceAPendingChoiceOrGrowWithoutBound() {
        val inbox = ShellInbox()
        val first = checkNotNull(inbox.offer(ShellEntry.Recent("local:engine-a", "s")))
        repeat(7) { assertNotNull(inbox.offer(ShellEntry.Resume)) }
        assertNull(inbox.offer(ShellEntry.Compose()))
        assertSame(first, inbox.current)
        assertTrue(inbox.finish(first))
        assertFalse(inbox.awaitingSelection)
        assertNotNull(inbox.offer(ShellEntry.Compose()))
    }

    @Test fun shareReadExceptionsSurfaceAnUnreadableComposeNoticeInsteadOfDroppingSilently() {
        val failedSend = resolveIncomingShare(view = false, shareMime = false, result = null, readFailed = true)
        assertTrue(failedSend is ShellEntry.Compose)
        assertEquals(1, (failedSend as ShellEntry.Compose).share?.skipped)

        assertSame(ShellEntry.Invalid, resolveIncomingShare(view = true, shareMime = false, result = null, readFailed = true))
        assertSame(ShellEntry.Invalid, resolveIncomingShare(view = false, shareMime = true, result = null, readFailed = false))
        assertNull(resolveIncomingShare(view = false, shareMime = false, result = null, readFailed = false))
    }
}

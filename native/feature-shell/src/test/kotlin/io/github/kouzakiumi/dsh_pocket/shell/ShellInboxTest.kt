package io.github.kouzakiumi.dsh_pocket.shell

import org.junit.Assert.*
import org.junit.Test

class ShellInboxTest {
    @Test fun linksOnlySelectKnownPages() {
        assertEquals(ShellPage.Settings, ShellPage.parse("dshgo://open/settings"))
        assertEquals(ShellPage.Interface, ShellPage.parse("dshgo://open/chat-text-size"))
        assertEquals(ShellPage.Permissions, ShellPage.parse("dshgo://open/phone-files"))
        assertEquals(ShellPage.Search, ShellPage.parse("dshgo://open/all-features"))
        assertEquals(ShellPage.Theme, ShellPage.parse("DSHGO://OPEN/dark-mode/"))
        assertEquals(ShellPage.Appearance, ShellPage.parse("dshgo://open/mono-font"))
        assertEquals(ShellPage.Workspaces, ShellPage.parse("dshgo://open/workspaces"))
        assertEquals(ShellPage.Channels, ShellPage.parse("dshgo://open/agent-channels"))
        assertEquals(ShellPage.Agents, ShellPage.parse("dshgo://open/agents"))
        assertFalse(ShellPage.Agents.availableBeforeLogin)
        assertNull(ShellPage.parse("dshgo://open/agents?login=1"))
        assertEquals(ShellPage.Providers, ShellPage.parse("dshgo://open/models"))
        assertEquals(ShellPage.Remote, ShellPage.parse("dshgo://open/remote"))
        assertEquals(ShellPage.Notifications, ShellPage.parse("dshgo://open/notifications"))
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
}

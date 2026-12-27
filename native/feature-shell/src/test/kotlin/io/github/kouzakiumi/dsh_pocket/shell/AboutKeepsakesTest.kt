package io.github.kouzakiumi.dsh_pocket.shell

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class AboutKeepsakesTest {
    @Test fun eachKnockExtendsTheWindowButWaitingTheWholeWindowResetsIt() {
        var taps = AuthorKnocks()
        repeat(9) { taps = taps.tap(it * 2199L) }
        assertEquals(9, taps.count)
        assertEquals(REQUIRED_KNOCKS, taps.tap(taps.last + 2199).count)
        assertEquals(1, taps.tap(taps.last + 2200).count)
    }

    @Test fun boardingPassRetainsItsCodeFirstDatesAndOnlyGrantsTheLocalBadgesOnce() {
        val now = 1700000000000L
        val initial = AboutKeepsakes()
        assertEquals(initial, initial.sync(now, remote = true, hour = 2))
        val unlocked = initial.sync(now, remote = false, unlock = true, hour = 5)
        assertEquals("EC47", unlocked.callsign)
        assertEquals(mapOf(KeepsakeBadge.Knocker to now), unlocked.badges)
        val next = unlocked.sync(now + 10, remote = true, hour = 0)
        assertEquals(now + 10, next.badges[KeepsakeBadge.Night])
        assertEquals(now + 10, next.badges[KeepsakeBadge.Voyager])
        assertEquals(next, next.sync(now + 20, remote = true, unlock = true, hour = 4))
        assertEquals(next, AboutKeepsakes.restore(next.saveOver(null)))
        assertEquals("3 / 4", next.count)
    }

    @Test fun projectVisitsCountOnBothSidesOfUnlockAndUseTheExistingSshRoster() {
        val visit = AboutKeepsakes().visit(19)
        assertTrue(visit.visited)
        assertTrue(visit.badges.isEmpty())
        val saved = AboutKeepsakes.restore(visit.saveOver(null))
        val before = saved.sync(23, remote = false, unlock = true, hour = 11)
        assertEquals(23L, before.badges[KeepsakeBadge.Voyager])
        val after = AboutKeepsakes().sync(21, remote = false, unlock = true, hour = 11).visit(30)
        assertEquals(30L, after.badges[KeepsakeBadge.Voyager])
        assertEquals(after, after.visit(31))
        assertFalse(hasSavedSshHost(null))
        assertFalse(hasSavedSshHost("[]"))
        assertFalse(hasSavedSshHost("broken"))
        assertFalse(hasSavedSshHost("""{"id":"lab"}"""))
        assertTrue(hasSavedSshHost("""[{"id":"lab"}]"""))
    }

    @Test fun oldVerifiedEngravingSurvivesLocalEditsWithoutReactivatingRemovedCollectibles() {
        val legacy = """{
            "unlockedAtMs":1700000000000, "pendingCompanionEcho":true,
            "badges":{"chimney_knocker":7, "workshop_creator":3, "cabin_friend":8, "night_watch":"1"},
            "stargazer":{"githubId":42, "login":"octocat", "starredAtMs":5, "verifiedAtMs":6, "serialNo":12}
        }"""
        val restored = AboutKeepsakes.restore(legacy)
        assertEquals("EC47", restored.callsign)
        assertEquals("octocat", restored.starLogin)
        assertEquals(mapOf(KeepsakeBadge.Stargazer to 5L, KeepsakeBadge.Knocker to 7L), restored.badges)
        val raw = restored.visit(11).saveOver(legacy)
        val updated = Json.parseToJsonElement(raw).jsonObject
        assertEquals(Json.parseToJsonElement(legacy).jsonObject["stargazer"], updated["stargazer"])
        assertEquals(JsonPrimitive(true), updated["pendingCompanionEcho"])
        assertEquals(restored.visit(11), AboutKeepsakes.restore(raw))
        assertEquals("042A", AboutKeepsakes.restore("""{"unlockedAtMs":9,"callsign":"042A"}""").callsign)
    }

    @Test fun neitherAnOrphanStarNorMalformedCredentialsCanRepresentVerification() {
        for (raw in listOf(null, "", "bad", "[]", """{"badges":{"stargazer":1}}""",
            """{"stargazer":{"githubId":"42","login":"test","verifiedAtMs":6,"starredAtMs":5}}""",
            """{"stargazer":{"githubId":42,"login":"test","starredAtMs":5},"badges":{"stargazer":5}}""")) {
            val data = AboutKeepsakes.restore(raw).visit(2).sync(3, remote = true, unlock = true, hour = 4)
            assertNull(data.starLogin)
            assertFalse(KeepsakeBadge.Stargazer in AboutKeepsakes.restore(data.saveOver(raw)).badges)
        }
    }

    @Test fun profileUrlsAndBrowserFailureMessagesMatchTheOriginalAboutPage() {
        val s = L10n.forTag("en")
        val links = authorProfiles(s) + upstreamProfiles(s)
        assertEquals(listOf(
            "https://github.com/KouzakiUmi/dsh-pocket", "https://github.com/KouzakiUmi",
            "https://space.bilibili.com/3044708", "https://github.com/ccch1mneyyy/dsh-go", "https://chimneys.ai",
            "https://github.com/ccch1mneyyy", "https://b23.tv/9WBns6Y", "https://x.com/cccch1mneyyyy",
        ), links.map { it.url })
        val link = links.first().url
        var copied: String? = null
        assertNull(openAboutLink(s, link, {}, { copied = it }))
        assertNull(copied)
        assertEquals(s.shellBrowserUrlCopied, openAboutLink(s, link, { error("No browser") }, { copied = it }))
        assertEquals(link, copied)
        assertEquals(s.stateBrowserOpenFailed, openAboutLink(s, link, { error("No browser") }, { error("No clipboard") }))
    }
}

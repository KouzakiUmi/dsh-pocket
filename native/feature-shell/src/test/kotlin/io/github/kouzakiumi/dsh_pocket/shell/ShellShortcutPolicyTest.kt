package io.github.kouzakiumi.dsh_pocket.shell

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatVoiceInput
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonNewChat
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShellShortcutPolicyTest {
    private val strings = L10n.forTag("en")
    private val first = ShellRecent("local.local", "same", "A  short\n title")

    @Test fun timerRestoresTheOriginalHostAndNeverAssumesLocalAfterAnUpgrade() {
        val old = """{"kind":"ssh","id":"work","name":"office"}"""
        assertEquals(ShellShortcut.Recent("ssh:work", "chat"), ShellShortcutPolicy.timerRecent(old, "chat"))
        assertEquals(ShellShortcutPolicy.timerRecent(old, "chat"), ShellShortcutPolicy.timerRecent("ssh:work", "chat"))
        assertNull(ShellShortcutPolicy.timerRecent(null, "chat"))
        assertNull(ShellShortcutPolicy.timerRecent("{malformed", "chat"))
        assertNull(ShellShortcutPolicy.timerRecent("ssh:work", " "))
    }

    @Test fun defaultsStayFirstAndOnlyThreeValidDistinctRecentsFit() {
        val items = listOf(
            first.copy(title = " "), first, first.copy(title = "duplicate"),
            first.copy(host = ""), first.copy(sessionId = "bad\nkey"),
            first.copy(host = "remote.office"), first.copy(sessionId = "third"), first.copy(sessionId = "fourth"),
        )
        val specs = ShellShortcutPolicy.specs(strings, items, 20)
        assertEquals(listOf(
            ShellShortcut.NewChat, ShellShortcut.Voice, ShellShortcut.Recent("local.local", "same"),
            ShellShortcut.Recent("remote.office", "same"), ShellShortcut.Recent("local.local", "third"),
        ), specs.map { it.shortcut })
        assertEquals(strings.commonNewChat, specs.first().shortLabel)
        assertEquals(strings.chatVoiceInput, specs[1].shortLabel)
        assertEquals("A short title", specs[2].longLabel)
        assertEquals("A short t…", specs[2].shortLabel)
        for (limit in 0..5) assertEquals(specs.take(limit), ShellShortcutPolicy.specs(strings, items, limit))
    }

    @Test fun retitlingKeepsPinnedIdentityAndEqualSessionIdsOnDistinctHostsStaySeparate() {
        fun spec(item: ShellRecent) = ShellShortcutPolicy.specs(strings, listOf(item), 5).last()
        val original = spec(first)
        val changed = spec(first.copy(title = "🎉".repeat(30)))
        assertEquals(original.id, changed.id)
        assertEquals("🎉".repeat(9) + "…", changed.shortLabel)
        assertEquals("🎉".repeat(24) + "…", changed.longLabel)
        assertNotEquals(original.id, spec(first.copy(host = "remote.office")).id)
        assertNotEquals(
            spec(first.copy(host = "a:b", sessionId = "c")).id,
            spec(first.copy(host = "a", sessionId = "b:c")).id,
        )
        assertNull(ShellShortcutPolicy.validatedRecent(null, first.sessionId))
        assertNull(ShellShortcutPolicy.validatedRecent("host", "a\u0000b"))
    }

    @Test fun ticketsAreIndependentOneShotAndLostOnExpiryOrProcessReplacement() {
        var now = 100L
        val tickets = ShellShortcutTickets { now }
        val voice = tickets.issue(ShellShortcut.Voice)
        val chat = tickets.issue(ShellShortcut.NewChat)
        assertNotEquals(voice, chat)
        assertNull(tickets.take("invented"))
        assertNull(ShellShortcutTickets { now }.take(voice))
        assertEquals(ShellShortcut.Voice, tickets.take(voice))
        assertNull(tickets.take(voice))
        now += 30_001L
        assertNull(tickets.take(chat))
        val abandoned = tickets.issue(ShellShortcut.Voice)
        repeat(16) { tickets.issue(ShellShortcut.NewChat) }
        assertNull(tickets.take(abandoned))
    }

    @Test fun aNewRequestDuringAWriteRetiresItsCompletion() = runBlocking {
        val updates = ShellShortcutUpdates()
        val old = updates.reserve(strings, defaultsOnly = false)
        var replacement: ShellShortcutUpdates.Request? = null
        assertFalse(updates.applyIfCurrent(old) {
            replacement = updates.reserve(strings, defaultsOnly = false)
            true
        })
        assertTrue(updates.applyIfCurrent(checkNotNull(replacement)) { true })
    }

    @Test fun aLateSnapshotCannotRestoreRecentsAfterLogoutAndPreparationPreservesPendingRecents() = runBlocking {
        val updates = ShellShortcutUpdates()
        val old = updates.reserve(strings, defaultsOnly = false)
        val logout = updates.reserve(strings, defaultsOnly = false)
        assertTrue(updates.applyIfCurrent(logout) { true })
        assertFalse(updates.applyIfCurrent(old) { error("stale write") })

        val labels = L10n.forTag("ja")
        val snapshot = updates.reserve(strings, defaultsOnly = false)
        val prepare = updates.reserve(labels, defaultsOnly = true)
        assertTrue(updates.applyIfCurrent(prepare) { it == labels })
        assertTrue(updates.applyIfCurrent(snapshot) { it == labels })
        updates.reserve(strings, defaultsOnly = false)
        assertFalse(updates.applyIfCurrent(prepare) { error("stale labels") })
    }
}

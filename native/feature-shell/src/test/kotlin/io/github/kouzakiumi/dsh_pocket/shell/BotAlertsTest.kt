package io.github.kouzakiumi.dsh_pocket.shell

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class BotAlertsTest {
    private fun notice(seq: Int, id: String = "a") = buildJsonObject {
        put("seq", seq); put("kind", "message"); put("botId", id); put("text", "private")
    }

    @Test fun cursorSurvivesLiveEventsDuringCatchUpButDoesNotCarryToANewBoot() {
        val inbox = BotInbox()
        assertEquals("""dsbot_cursor_{"kind":"local","id":"local"}""", botCursorKey("local:local"))
        inbox.start("one", 5)
        assertTrue(inbox.accept(notice(8), null))
        assertFalse(inbox.accept(notice(8), null))
        assertFalse(inbox.accept(notice(6), null))
        assertEquals(2, inbox.unread("a"))
        assertEquals(8, inbox.last("a")?.intField("seq"))
        assertEquals(5, inbox.cursor)
        inbox.advance(7)
        assertEquals(8, inbox.cursor)
        assertFalse(inbox.accept(notice(7), null))
        inbox.seen("a")
        assertTrue(inbox.accept(notice(9), "a"))
        assertEquals(0, inbox.unread("a"))
        inbox.start("two", 2)
        assertNull(inbox.last("a"))
        assertTrue(inbox.accept(notice(3), null))
    }

    @Test fun tapIsBoundToOpaqueCurrentCategoryAndNeverReplays() {
        val taps = BotTapRegistry()
        var opened = 0
        fun register(id: String): String {
            val effect = botNotification("hostKey", id, ShellAlertKind.QUESTION, "public")
            val spec = ShellNotificationPublisherPolicy.toSpec(effect)
            assertFalse(spec.tag.contains("hostKey"))
            assertEquals("public", spec.text)
            assertFalse(spec.text.contains(id))
            taps.register(effect) { opened++ }
            return spec.tag
        }
        val stale = register("old-bot")
        val current = register("old-bot")
        assertNotEquals(stale, current)
        assertNull(taps.take(stale) { true })
        assertNull(taps.take("forged") { true })
        taps.take(current) { true }?.invoke()
        assertNull(taps.take(current) { true })
        val blocked = register("blocked")
        assertNull(taps.take(blocked) { false })
        assertNull(taps.take(blocked) { true })
        val retired = register("retired")
        taps.clear()
        assertNull(taps.take(retired) { true })
        assertEquals(1, opened)
    }
}

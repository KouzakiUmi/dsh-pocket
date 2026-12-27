package io.github.kouzakiumi.dsh_pocket.shell

import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionSummary
import io.github.kouzakiumi.dsh_pocket.core.protocol.Workspace
import io.github.kouzakiumi.dsh_pocket.core.protocol.WorkspaceSnapshot
import java.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class BotAlertsTest {
    private fun notice(seq: Int, id: String = "a") = buildJsonObject {
        put("seq", seq); put("kind", "message"); put("botId", id); put("text", "private")
    }

    @Test fun noticeCatchUpDoesNotBlockLiveRepliesAndRetiresAtTheNextHello(): Unit = runBlocking {
        val first = buildJsonObject { put("boot", "first") }
        val next = buildJsonObject { put("boot", "next") }
        val started = CompletableDeferred<Unit>()
        val retired = CompletableDeferred<Unit>()
        val synced = CompletableDeferred<Unit>()
        val seen = mutableListOf<String>()
        withTimeout(5_000) {
            flow {
                emit("hello" to first)
                started.await()
                emit("stream" to first)
                emit("room" to first)
                emit("hello" to next)
                retired.await()
                synced.await()
                emit("message" to next)
            }.collectBotFeed(catchUp = { data ->
                if (data == first) {
                    started.complete(Unit)
                    try { awaitCancellation() } finally { retired.complete(Unit) }
                } else synced.complete(Unit)
            }) { kind, _ -> seen.add(kind) }
        }
        assertEquals(listOf("hello", "stream", "room", "hello", "message"), seen)
    }

    @Test fun cursorSurvivesLiveEventsDuringCatchUpButDoesNotCarryToANewBoot() {
        val inbox = BotInbox()
        assertEquals("""dsbot_cursor_{"kind":"local","id":"local"}""", botCursorKey("local:local"))
        inbox.start("one", 5)
        assertTrue(inbox.accept(notice(8), null))
        assertFalse(inbox.accept(notice(8), null))
        assertFalse(inbox.accept(notice(6), null))
        assertEquals(2, inbox.unread("a"))
        assertEquals(2, inbox.total)
        assertEquals(8, inbox.last("a")?.intField("seq"))
        assertEquals(5, inbox.cursor)
        inbox.advance(7)
        assertEquals(8, inbox.cursor)
        assertFalse(inbox.accept(notice(7), null))
        inbox.seen("a")
        assertEquals(0, inbox.total)
        assertTrue(inbox.accept(notice(9), "a"))
        assertEquals(0, inbox.unread("a"))
        inbox.start("two", 2)
        assertNull(inbox.last("a"))
        assertTrue(inbox.accept(notice(3), null))
    }

    @Test fun botDrawerCollapsesDmAndHiddenGroupPartsAndScopesRunningToCurrentWorkspace() {
        val index = BotSessionIndex()
        val team = Json.parseToJsonElement("""{
            "revision": 4,
            "bots": [{"id":"b","sessionId":"b1","parts":["b0","b1"]}],
            "rooms": [{"id":"g","parts":["g1","g2"]}]
        }""").jsonObject
        index.hello(buildJsonObject { put("boot", "one") })
        index.observe("one", team)
        index.observe("one", buildJsonObject { put("revision", 2); putJsonArray("bots") {} })
        assertEquals(setOf("b", "b0", "b1", "g", "g1", "g2"), index.owned)
        val rows = listOf("b", "b0", "b1", "g", "g1", "g2", "ordinary").map {
            SessionSummary(it, Instant.EPOCH, it in listOf("b0", "g1"), false, true)
        }
        val workspace = WorkspaceSnapshot(listOf(
            Workspace("chat", "/app", "", listOf("ordinary")),
            Workspace("group", "/group", "", listOf("g", "g1", "g2")),
        ), emptyList(), setOf("g1"))
        fun drawer(id: String?) = botDrawerRows(rows, workspace, id, index.owned)
        assertEquals(listOf(rows.last()), drawer(null).sessions)
        assertTrue(drawer(null).showBots)
        assertTrue(drawer(null).running)
        assertTrue(drawer("group").showBots)
        assertFalse(drawer("group").running)
        assertFalse(drawer("chat").showBots)
        assertFalse(drawer("missing").showBots)
        index.hello(buildJsonObject { put("boot", "two") })
        index.observe("one", team)
        assertFalse(drawer(null).showBots)
        assertEquals(rows, drawer(null).sessions)
        index.observe("two", buildJsonObject { putJsonArray("bots") {} })
        assertTrue(drawer(null).showBots)
        assertFalse(drawer("group").showBots)
    }

    @Test fun tapIsBoundToOpaqueCurrentCategoryAndNeverReplays() {
        val taps = NotificationTaps()
        var opened = 0
        fun register(id: String): String {
            val effect = botNotification("hostKey", id, ShellAlertKind.QUESTION, "public")
            val spec = ShellNotificationPublisherPolicy.toSpec(effect)
            assertFalse(spec.tag.contains("hostKey"))
            assertEquals("public", spec.text)
            assertFalse(spec.text.contains(id))
            taps.clear(effect.group)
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

package io.github.kouzakiumi.dsh_pocket.shell

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class BotFeedTest {
    private val feed = BotFeed(BotAddress("a", false, "p", emptyList()))
    private fun obj(raw: String) = Json.parseToJsonElement(raw).jsonObject
    private val row = obj("""{"kind":"bot","text":"new","time":123}""")
    private val empty = obj("""{"sessionId":"p","items":[]}""")

    @Test fun conditionalTeamRefreshReplacesLiveWorkAndCannotReuseAnotherRevision() {
        val saved = obj("""{"revision":7,"modelsKey":"m","bots":[{"id":"a"}],"activity":{"a":"thinking"},
            "work":{"approvals":[{"id":"old"}]},"memoryReviews":2}""")
        assertEquals(obj("""{"locale":"zh","avatars":"ref","since":7,"models":"m"}"""), botStateRequest("zh", saved))
        assertEquals(obj("""{"locale":"en","avatars":"ref"}"""), botStateRequest("en", null))
        val live = obj("""{"unchanged":true,"revision":7,"activity":{"a":"tool"}}""")
        assertEquals(obj("""{"revision":7,"modelsKey":"m","bots":[{"id":"a"}],"activity":{"a":"tool"}}"""),
            botTeamSnapshot(saved, live))
        assertTrue(runCatching { botTeamSnapshot(null, live) }.isFailure)
        assertTrue(runCatching { botTeamSnapshot(obj("""{"revision":9}"""), live) }.isFailure)
        val full = obj("""{"revision":8,"bots":[]}""")
        assertSame(full, botTeamSnapshot(saved, full))
    }

    @Test fun roomRunComesFromTheChatPageAndACompletedRunCannotStopANewerOne(): Unit = runBlocking {
        val room = BotFeed(BotAddress("r", true, null, listOf("a")))
        val active = obj("""{"roomId":"r","items":[],"running":true}""")
        room.load(1) { active }
        val first = checkNotNull(room.run)
        room.load(1) { active }
        assertSame(first, room.run)
        room.load(1) { obj("""{"roomId":"r","items":[],"running":false}""") }
        assertFalse(room.running)
        room.load(1) { active }
        assertTrue(room.running)
        assertNotSame(first, room.run)
    }

    @Test fun roomChangesRefreshOnlyTheirAddressAndDeltasDoNotReloadTheTranscript() {
        val room = BotFeed(BotAddress("r", true, null, listOf("a")))
        for (target in listOf(room, feed)) {
            target.event("room", obj("""{"roomId":"elsewhere"}"""))
            target.event("live", obj("{}"))
            target.event("revision", obj("""{"revision":2}"""))
            target.event("stream", obj("""{"botId":"a","sessionId":"p","attemptId":"1","phase":"start"}"""))
            target.event("stream", obj("""{"botId":"a","sessionId":"p","attemptId":"1","text":"delta"}"""))
            assertEquals(0, target.reload)
            target.event("room", obj("""{"roomId":"r"}"""))
        }
        assertEquals(1, room.reload)
        assertNull(room.streaming)
        assertEquals("delta", feed.streaming)
        assertEquals(0, feed.reload)
        feed.event("message", obj("""{"botId":"a","sessionId":"other","item":{"text":"old"}}"""))
        assertEquals(1, feed.reload)
        assertTrue(feed.messages.isEmpty())
        feed.event("hello", obj("{}"))
        assertNull(feed.streaming)
        assertEquals(2, feed.reload)
        room.event("hello", obj("{}"))
        assertEquals(2, room.reload)
    }

    @Test fun visualReplyCannotOvertakeNewerMessagesPendingSendsOrPartChanges() {
        val team = obj("""{"bots":[{"id":"a","sessionId":"p"}]}""")
        val latest = JsonObject(empty + ("items" to JsonArray(listOf(row))))
        append()
        assertTrue(feed.canReply(row, team, latest))
        val local = feed.queued("sent")
        assertFalse(feed.canReply(row, team, latest))
        feed.failed(local)
        assertFalse(feed.canReply(row, obj("""{"bots":[{"id":"a","sessionId":"new"}]}"""), latest))
        val changed = JsonObject(latest + ("running" to JsonPrimitive(true)))
        assertFalse(feed.canReply(row, team, changed))
        val newer = obj("""{"kind":"user","text":"remote"}""")
        assertFalse(feed.canReply(row, team, JsonObject(latest + ("items" to JsonArray(listOf(row, newer))))))
        append(newer)
        assertFalse(feed.canReply(row, team, latest))
    }
    private fun append(item: JsonObject = row, part: String = "p") {
        feed.event("message", buildJsonObject { put("botId", "a"); put("sessionId", part); put("item", item) })
    }

    @Test fun arrivalDuringSnapshotIsRetainedOnlyForThatRead(): Unit = runBlocking {
        feed.load(1) { append(); empty }
        assertEquals(listOf(row), feed.messages)
        feed.load(1) { empty }
        assertTrue(feed.messages.isEmpty())
        feed.load(1) { append(); JsonObject(empty + ("items" to JsonArray(listOf(row)))) }
        assertEquals(listOf(row), feed.messages)
        feed.load(1) { append(part = "other"); empty }
        assertTrue(feed.messages.isEmpty())
        assertTrue(runCatching { feed.load(1) { append(); error("lost") } }.isFailure)
        feed.load(1) { empty }
        assertTrue(feed.messages.isEmpty())
    }

    @Test fun oldAttemptPartAndConnectionCannotAppend() {
        fun delta(phase: String, attempt: String = "active", part: String = "p") {
            feed.event("stream", buildJsonObject {
                put("botId", "a"); put("sessionId", part); put("attemptId", attempt); put("phase", phase); put("text", "A")
            })
        }
        delta("start")
        delta("text", "other")
        delta("text", part = "old")
        assertEquals("", feed.streaming)
        delta("text")
        delta("end", "old")
        assertEquals("A", feed.streaming)
        append()
        delta("text")
        assertNull(feed.streaming)
        delta("start")
        feed.resetStream()
        delta("text")
        assertNull(feed.streaming)
    }

    @Test fun settleOnlyOneEchoAndProtectQuotedRoomMentions() {
        val body = botMessage("Hi @amy @\u2060amy", " @amy go ", room = true)
        assertEquals("> Hi @\u2060amy @\u2060amy\n\n@amy go", body)
        feed.queued(body)
        val second = feed.queued(body)
        append(buildJsonObject { put("kind", "user"); put("text", body) })
        assertEquals(2, feed.displayRows(false).size)
        feed.failed(second)
        assertEquals(1, feed.displayRows(false).size)
    }
}

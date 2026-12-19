package io.github.kouzakiumi.dsh_pocket.nativeclient

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/// Regressions for the composite live projection returned by
/// [ChatTranscript.items] while a draft is streaming: a long durable history
/// must be shared by reference across streaming appends instead of copied per
/// chunk, the durable/draft index boundary must stay exact, an earlier
/// snapshot must keep its captured rows, a commit must replace the draft
/// without duplicating the row, and a non-resync reset must rebuild (not reuse)
/// the durable prefix.
class LiveChatItemsTest {
    private fun messageWire(seq: Int, turn: Int, step: Int, text: String): JSONObject = JSONObject()
        .put("seq", seq)
        .put("time", 1000L + seq)
        .put("type", "assistant/message")
        .put(
            "data",
            JSONObject()
                .put("turn", turn)
                .put("step", step)
                .put(
                    "message",
                    JSONObject()
                        .put("role", "assistant")
                        .put("content", JSONArray().put(JSONObject().put("type", "text").put("text", text)))
                        .put("source", JSONObject().put("kind", "model"))
                        .put("id", "msg$seq"),
                ),
        )

    private fun historySnapshot(count: Int): JSONObject {
        val records = JSONArray()
        for (i in 0 until count) {
            records.put(JSONObject().put("type", "event").put("event", messageWire(i, 1, i + 1, "history $i")))
        }
        return JSONObject()
            .put("type", "snapshot")
            .put("header", JSONObject().put("id", "s").put("createdAt", 0))
            .put("cursor", count - 1)
            .put("records", records)
            .put("hasMore", false)
    }

    private fun streamedHistory(count: Int): ChatTranscript {
        val transcript = ChatTranscript()
        transcript.apply(SessionSnapshotEvent.fromJson("s", historySnapshot(count)))
        transcript.apply(AssistantStreamStarted("a1", 1, turn = 1, step = count + 1, startedAfterSeq = count - 1))
        transcript.apply(AssistantChunkEvent("a1", 2, 0, 0L, TextDeltaChunk(0, "one")))
        return transcript
    }

    @Test
    fun streamingAppendsShareTheDurablePrefixAndLeaveOldSnapshotsStable() {
        val transcript = streamedHistory(200)
        val first = transcript.items as LiveChatItems
        assertEquals(200, first.durableLength)
        assertEquals(201, first.size)
        assertEquals("history 0", (first[0] as AssistantChatItem).text)
        assertEquals("one", (first[200] as AssistantChatItem).text)

        transcript.apply(AssistantChunkEvent("a1", 3, 1, 0L, TextDeltaChunk(0, " two")))
        val second = transcript.items as LiveChatItems
        assertTrue(second.sharesDurablePrefix(first))
        assertTrue(first.sharesDurablePrefix(second))
        assertEquals(200, second.durableLength)
        assertEquals(201, second.size)
        assertEquals("one two", (second[200] as AssistantChatItem).text)

        // The earlier snapshot keeps its captured tail and the shared prefix.
        assertEquals(201, first.size)
        assertEquals("one", (first[200] as AssistantChatItem).text)
        assertEquals("history 199", (first[199] as AssistantChatItem).text)
    }

    @Test
    fun indexBoundariesSeparateTheDurablePrefixFromTheDraftTail() {
        val transcript = streamedHistory(5)
        val live = transcript.items as LiveChatItems
        assertEquals(5, live.durableLength)
        assertEquals(6, live.size)
        assertEquals("history 0", (live[0] as AssistantChatItem).text)
        assertEquals("history 4", (live[live.durableLength - 1] as AssistantChatItem).text)
        val firstDraft = live[live.durableLength] as AssistantChatItem
        assertEquals("draft", firstDraft.text)
        assertTrue(firstDraft.streaming)
        assertEquals("m1.6", firstDraft.key)
        assertSame(firstDraft, live[live.size - 1])
        assertThrows(IndexOutOfBoundsException::class.java) { live[live.size] }
        assertThrows(IndexOutOfBoundsException::class.java) { live[-1] }
    }

    @Test
    fun committingTheDraftReplacesItWithTheDurableRowWithoutDuplicating() {
        val transcript = streamedHistory(3)
        val live = transcript.items as LiveChatItems
        assertEquals(3, live.durableLength)
        assertEquals(4, live.size)
        assertEquals("m1.4", (live[3] as AssistantChatItem).key)

        transcript.apply(SessionLogEvent.fromJson(messageWire(3, 1, 4, "committed")))
        val replies = transcript.items.filterIsInstance<AssistantChatItem>()
        assertEquals(4, replies.size)
        assertEquals("m1.4", replies.last().key)
        assertEquals("committed", replies.last().text)
        assertEquals("a3", replies.last().id)
        assertFalse(replies.last().streaming)
        assertEquals(replies.size, transcript.items.map { it.key }.toSet().size)
    }

    @Test
    fun aNonResyncResetRebuildsTheDurablePrefixInsteadOfReusingIt() {
        val transcript = streamedHistory(4)
        val before = transcript.items as LiveChatItems
        assertEquals(4, before.durableLength)

        transcript.apply(SessionSnapshotEvent.fromJson("s", historySnapshot(4)))
        transcript.apply(AssistantStreamStarted("a2", 1, turn = 1, step = 5, startedAfterSeq = 3))
        transcript.apply(AssistantChunkEvent("a2", 2, 0, 0L, TextDeltaChunk(0, "new")))
        val after = transcript.items as LiveChatItems
        assertEquals(4, after.durableLength)
        assertEquals(5, after.size)
        assertEquals("new", (after[4] as AssistantChatItem).text)
        assertFalse(after.sharesDurablePrefix(before))
        assertFalse(before.sharesDurablePrefix(after))
    }
}
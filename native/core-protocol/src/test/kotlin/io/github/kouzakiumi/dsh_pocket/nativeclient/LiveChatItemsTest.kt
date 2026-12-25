package io.github.kouzakiumi.dsh_pocket.nativeclient

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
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
/// the durable prefix. The cached [ChatTranscript.draftItems] tail must always
/// match the live suffix, stay immutable, and leave earlier snapshots stable.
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

    private fun snapshot(cursor: Int, records: List<JSONObject>, hasMore: Boolean = false): JSONObject = JSONObject()
        .put("type", "snapshot")
        .put("header", JSONObject().put("id", "s").put("createdAt", 0))
        .put("cursor", cursor)
        .put("records", JSONArray().also { rows -> for (record in records) rows.put(record) })
        .put("hasMore", hasMore)

    private fun event(message: JSONObject): JSONObject = JSONObject().put("type", "event").put("event", message)

    private fun draftTail(transcript: ChatTranscript): List<ChatItem> {
        val tail = transcript.draftItems
        val items = transcript.items
        if (items is LiveChatItems) {
            assertEquals(items.drop(items.durableLength), tail)
        } else {
            assertTrue(tail.isEmpty())
        }
        assertSame(tail, transcript.draftItems)
        if (tail.isNotEmpty()) {
            assertThrows(UnsupportedOperationException::class.java) { (tail as MutableList<ChatItem>).clear() }
        }
        return tail
    }

    @Test
    fun streamingAppendsShareTheDurablePrefixAndLeaveOldSnapshotsStable() {
        val transcript = streamedHistory(200)
        val first = transcript.items as LiveChatItems
        val firstTail = draftTail(transcript)
        assertEquals(200, first.durableLength)
        assertEquals(201, first.size)
        assertEquals("history 0", (first[0] as AssistantChatItem).text)
        assertEquals("one", (first[200] as AssistantChatItem).text)

        transcript.apply(AssistantChunkEvent("a1", 3, 1, 0L, TextDeltaChunk(0, " two")))
        val second = transcript.items as LiveChatItems
        val secondTail = draftTail(transcript)
        assertNotSame(firstTail, secondTail)
        assertTrue(second.sharesDurablePrefix(first))
        assertTrue(first.sharesDurablePrefix(second))
        assertEquals(200, second.durableLength)
        assertEquals(201, second.size)
        assertEquals("one two", (second[200] as AssistantChatItem).text)

        // The earlier snapshot keeps its captured tail and the shared prefix.
        assertEquals(201, first.size)
        assertEquals("one", (first[200] as AssistantChatItem).text)
        assertEquals("one", (firstTail.single() as AssistantChatItem).text)
        assertEquals("history 199", (first[199] as AssistantChatItem).text)
    }

    @Test
    fun indexBoundariesSeparateTheDurablePrefixFromTheDraftTail() {
        val transcript = streamedHistory(5)
        val live = transcript.items as LiveChatItems
        val tail = draftTail(transcript)
        assertEquals(5, live.durableLength)
        assertEquals(6, live.size)
        assertEquals("history 0", (live[0] as AssistantChatItem).text)
        assertEquals("history 4", (live[live.durableLength - 1] as AssistantChatItem).text)
        val firstDraft = live[live.durableLength] as AssistantChatItem
        assertEquals("one", firstDraft.text)
        assertTrue(firstDraft.streaming)
        assertEquals("m1.6", firstDraft.key)
        assertSame(firstDraft, live[live.size - 1])
        assertSame(firstDraft, tail.single())
        assertThrows(IndexOutOfBoundsException::class.java) { live[live.size] }
        assertThrows(IndexOutOfBoundsException::class.java) { live[-1] }
    }

    @Test
    fun committingTheDraftReplacesItWithTheDurableRowWithoutDuplicating() {
        val transcript = streamedHistory(3)
        val live = transcript.items as LiveChatItems
        val beforeTail = draftTail(transcript)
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
        assertTrue(draftTail(transcript).isEmpty())
        assertEquals("one", (beforeTail.single() as AssistantChatItem).text)
        assertEquals("m1.4", (live[3] as AssistantChatItem).key)
    }

    @Test
    fun prependingTheSameStepMovesTheDraftOffTheSharedKeyAndKeepsOldSnapshotsStable() {
        val transcript = ChatTranscript()
        transcript.apply(
            SessionSnapshotEvent.fromJson(
                "s",
                snapshot(2, listOf(event(messageWire(2, 1, 1, "later"))), hasMore = true),
            ),
        )
        transcript.apply(AssistantStreamStarted("a1", 1, turn = 1, step = 2, startedAfterSeq = 2))
        transcript.apply(AssistantChunkEvent("a1", 2, 0, 0L, TextDeltaChunk(0, "draft")))
        val before = transcript.items as LiveChatItems
        val beforeTail = draftTail(transcript)
        assertEquals(listOf("m1.1", "m1.2"), before.map { it.key })

        transcript.prependHistory(
            HistoryPage(
                listOf(
                    SessionLogEvent.fromJson(messageWire(0, 1, 1, "earlier")),
                    SessionLogEvent.fromJson(messageWire(1, 1, 2, "same step")),
                ),
                hasMore = false,
            ),
        )
        val after = transcript.items as LiveChatItems
        val afterTail = draftTail(transcript)
        assertEquals(listOf("m1.1", "m1.2", "a2", "da1"), after.map { it.key })
        assertEquals(listOf("da1"), afterTail.map { it.key })
        assertNotSame(beforeTail, afterTail)
        assertEquals(listOf("m1.1", "m1.2"), before.map { it.key })
        assertEquals("draft", (beforeTail.single() as AssistantChatItem).text)
        assertEquals("draft", (afterTail.single() as AssistantChatItem).text)
    }

    @Test
    fun multipleAttemptsCacheOneImmutableTailAndACommitRemovesIt() {
        val transcript = ChatTranscript()
        transcript.apply(SessionSnapshotEvent.fromJson("s", historySnapshot(2)))
        transcript.apply(AssistantStreamStarted("a1", 1, turn = 1, step = 3, startedAfterSeq = 1))
        transcript.apply(AssistantChunkEvent("a1", 2, 0, 0L, TextDeltaChunk(0, "one")))
        transcript.apply(AssistantStreamStarted("a2", 1, turn = 1, step = 3, startedAfterSeq = 1))
        transcript.apply(AssistantChunkEvent("a2", 2, 0, 0L, TextDeltaChunk(0, "two")))
        val firstTail = draftTail(transcript)
        assertEquals(listOf("da1", "m1.3"), firstTail.map { it.key })
        assertSame(firstTail, transcript.draftItems)

        transcript.apply(AssistantChunkEvent("a1", 3, 1, 0L, TextDeltaChunk(0, " one")))
        val secondTail = draftTail(transcript)
        assertNotSame(firstTail, secondTail)
        assertEquals(listOf("da1", "m1.3"), secondTail.map { it.key })
        assertEquals("one", (firstTail[0] as AssistantChatItem).text)
        assertEquals("one one", (secondTail[0] as AssistantChatItem).text)
        assertEquals("two", (secondTail[1] as AssistantChatItem).text)

        transcript.apply(SessionLogEvent.fromJson(messageWire(2, 1, 3, "committed")))
        assertTrue(draftTail(transcript).isEmpty())
        assertEquals(listOf("m1.1", "m1.2", "m1.3"), transcript.items.map { it.key })
        assertEquals("one", (firstTail[0] as AssistantChatItem).text)
        assertEquals("two", (secondTail[1] as AssistantChatItem).text)
    }

    @Test
    fun anEmptyDraftTailNeverAddsAPersistentRow() {
        val transcript = ChatTranscript()
        assertTrue(transcript.items.isEmpty())
        assertTrue(draftTail(transcript).isEmpty())
        transcript.apply(SessionSnapshotEvent.fromJson("s", historySnapshot(1)))
        val durable = transcript.items
        assertEquals(listOf("m1.1"), durable.map { it.key })

        transcript.apply(AssistantStreamStarted("a1", 1, turn = 1, step = 2, startedAfterSeq = 0))
        assertTrue(draftTail(transcript).isEmpty())
        assertEquals(durable.map { it.key }, transcript.items.map { it.key })
        transcript.apply(AssistantChunkEvent("a1", 2, 0, 0L, TextDeltaChunk(0, "")))
        assertTrue(draftTail(transcript).isEmpty())
        assertEquals(1, transcript.items.size)

        transcript.apply(AssistantChunkEvent("a1", 3, 1, 0L, TextDeltaChunk(0, "draft")))
        assertEquals(listOf("m1.2"), draftTail(transcript).map { it.key })
        assertEquals(listOf("m1.1", "m1.2"), transcript.items.map { it.key })
    }

    @Test
    fun aNonResyncResetRebuildsTheDurablePrefixInsteadOfReusingIt() {
        val transcript = streamedHistory(4)
        val before = transcript.items as LiveChatItems
        val beforeTail = draftTail(transcript)
        assertEquals(4, before.durableLength)

        transcript.apply(SessionSnapshotEvent.fromJson("s", historySnapshot(4)))
        transcript.apply(AssistantStreamStarted("a2", 1, turn = 1, step = 5, startedAfterSeq = 3))
        transcript.apply(AssistantChunkEvent("a2", 2, 0, 0L, TextDeltaChunk(0, "new")))
        val after = transcript.items as LiveChatItems
        val afterTail = draftTail(transcript)
        assertEquals(4, after.durableLength)
        assertEquals(5, after.size)
        assertEquals("new", (after[4] as AssistantChatItem).text)
        assertEquals("new", (afterTail.single() as AssistantChatItem).text)
        assertEquals("one", (beforeTail.single() as AssistantChatItem).text)
        assertFalse(after.sharesDurablePrefix(before))
        assertFalse(before.sharesDurablePrefix(after))
    }
}
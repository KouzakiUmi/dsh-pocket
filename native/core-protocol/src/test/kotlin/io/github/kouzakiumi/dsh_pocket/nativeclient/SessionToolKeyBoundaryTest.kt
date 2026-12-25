package io.github.kouzakiumi.dsh_pocket.nativeclient

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row-key boundaries for durable tools and live draft tools. A provider call ID
 * identifies a call within the fold, but it is not a row key: dispatch sequence
 * and the phone-task surface can make equal call IDs intentionally distinct.
 */
class SessionToolKeyBoundaryTest {
    private fun event(seq: Int, type: String, data: JSONObject): JSONObject = JSONObject()
        .put("type", "event")
        .put(
            "event",
            JSONObject().put("type", type).put("seq", seq).put("time", 1_000L + seq).put("data", data),
        )

    private fun assistantToolCall(
        seq: Int,
        callId: String,
        name: String = "probe",
    ): JSONObject = event(
        seq,
        "assistant/message",
        JSONObject().put("turn", 1).put("step", seq).put(
            "message",
            JSONObject().put("id", "m$seq").put("role", "assistant")
                .put(
                    "content",
                    JSONArray().put(
                        JSONObject().put("type", "tool-call").put("id", callId)
                            .put("name", name).put("arguments", "{}"),
                    ),
                )
                .put("source", JSONObject().put("kind", "model")),
        ),
    )

    private fun toolCall(
        seq: Int,
        callId: String,
        name: String = "probe",
        phoneRunId: String? = null,
    ): JSONObject {
        val data = JSONObject().put("turn", 1).put("step", 1)
            .put("callId", callId).put("name", name).put("arguments", "{}")
        if (phoneRunId != null) data.put("phoneRunId", phoneRunId)
        return event(seq, "tool/call", data)
    }

    private fun transcript(records: List<JSONObject>): ChatTranscript {
        val snapshot = JSONObject()
            .put("type", "snapshot")
            .put("header", JSONObject().put("id", "s").put("createdAt", 0))
            .put("cursor", records.size - 1)
            .put("records", JSONArray().also { array -> records.forEach(array::put) })
            .put("hasMore", false)
        return ChatTranscript().also { transcript ->
            assertTrue(transcript.apply(SessionSnapshotEvent.fromJson("s", snapshot)))
        }
    }

    private fun append(transcript: ChatTranscript, record: JSONObject) {
        assertTrue(transcript.apply(SessionLogEvent.fromJson(record.getJSONObject("event"))))
    }

    private fun tools(transcript: ChatTranscript): List<ToolChatItem> =
        transcript.items.filterIsInstance<ToolChatItem>()

    @Suppress("UNCHECKED_CAST")
    private fun durableRows(transcript: ChatTranscript): List<Map<String, Any?>> =
        checkNotNull(SessionRows.snapshot(1, "s", transcript, 0, true))["items"] as List<Map<String, Any?>>

    @Suppress("UNCHECKED_CAST")
    private fun draftRows(transcript: ChatTranscript): List<Map<String, Any?>> =
        checkNotNull(SessionRows.draft(transcript))["items"] as List<Map<String, Any?>>

    @Test
    fun durableToolStartsWithProviderKeyAndChangesOnlyItsOwnRowAtDispatch() {
        val transcript = transcript(listOf(assistantToolCall(0, "same")))
        assertEquals(listOf("tsame"), tools(transcript).map { it.key })
        assertEquals(listOf(null), tools(transcript).map { it.callSeq })

        append(transcript, toolCall(1, "same"))
        assertEquals(listOf("tool-call:1:same"), tools(transcript).map { it.key })
        assertEquals(listOf(1), tools(transcript).map { it.callSeq })

        // A later invocation may reuse the provider ID. Before its dispatch it
        // has a different key from the first invocation, so neither row may be
        // discarded by a callId-only deduplication pass.
        append(transcript, assistantToolCall(2, "same"))
        assertEquals(listOf("tool-call:1:same", "tsame"), tools(transcript).map { it.key })
        assertEquals(listOf("same", "same"), tools(transcript).map { it.callId })
        assertEquals(2, tools(transcript).map { it.key }.toSet().size)

        append(transcript, toolCall(3, "same"))
        val items = tools(transcript)
        assertEquals(listOf("tool-call:1:same", "tool-call:3:same"), items.map { it.key })
        assertEquals(listOf(1, 3), items.map { it.callSeq })
        assertEquals(listOf(0, 2), items.map { it.seq })
        assertEquals(items.map { it.key }, durableRows(transcript).map { it["key"] })
    }

    @Test
    fun dispatchedPhoneTaskUsesDispatchSequenceInItsDistinctRowKey() {
        val transcript = transcript(
            listOf(
                toolCall(0, "same"),
                toolCall(1, "same", name = "mcp__phone__task", phoneRunId = "run-1"),
            ),
        )
        val items = tools(transcript)
        assertEquals(listOf("tool-call:0:same", "phone-call:1:same"), items.map { it.key })
        assertEquals(listOf("same", "same"), items.map { it.callId })
        assertEquals(listOf(0, 1), items.map { it.callSeq })
        assertEquals(listOf(0, 1), items.map { it.seq })
        assertEquals(listOf("run-1"), items.mapNotNull { it.phoneRunId })
        assertEquals(items.map { it.key }, durableRows(transcript).map { it["key"] })
    }

    @Test
    fun draftWithADurableCallIdKeepsTheUndispatchedKey() {
        val transcript = transcript(
            listOf(
                toolCall(0, "same"),
                toolCall(1, "same", name = "mcp__phone__task", phoneRunId = "run-1"),
            ),
        )
        assertTrue(
            transcript.apply(
                AssistantStreamStarted("live", 1, turn = 2, step = 1, startedAfterSeq = 1),
            ),
        )
        assertTrue(
            transcript.apply(
                AssistantChunkEvent(
                    "live",
                    2,
                    0,
                    0L,
                    ToolCallDeltaChunk(blockIndex = 0, id = "same", name = "probe", argumentsDelta = "{}"),
                ),
            ),
        )

        val allItems = tools(transcript)
        assertEquals(listOf("tool-call:0:same", "phone-call:1:same", "tsame"), allItems.map { it.key })
        assertEquals(listOf("same", "same", "same"), allItems.map { it.callId })
        assertEquals(3, allItems.map { it.key }.toSet().size)
        assertEquals(1, allItems.map { it.callId }.toSet().size)

        val draftItems = transcript.draftItems.filterIsInstance<ToolChatItem>()
        assertEquals(listOf("tsame"), draftItems.map { it.key })
        assertEquals(listOf(null), draftItems.map { it.callSeq })
        assertEquals(listOf(null), draftItems.map { it.seq })
        val durableKeys = transcript.items.let { items ->
            val live = items as LiveChatItems
            (0 until live.durableLength).map { live[it].key }.toSet()
        }
        assertTrue(draftItems.none { it.key in durableKeys })

        val rows = draftRows(transcript)
        assertEquals(listOf("tsame"), rows.map { it["key"] })
        assertEquals(listOf("same"), rows.map { it["callId"] })
        assertEquals(listOf("STREAMING"), rows.map { it["status"] })
        assertFalse(rows.single().containsKey("callSeq"))
    }
}

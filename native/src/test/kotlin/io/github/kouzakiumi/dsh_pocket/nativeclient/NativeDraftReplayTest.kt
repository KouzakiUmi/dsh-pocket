package io.github.kouzakiumi.dsh_pocket.nativeclient

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeDraftReplayTest {
    private fun textRecord(index: Int, vararg texts: String): Map<String, Any> =
        mapOf("type" to "text-chunks", "index" to index, "texts" to texts.toList())

    private fun reasoningRecord(index: Int, vararg texts: String): Map<String, Any> =
        mapOf("type" to "reasoning-chunks", "index" to index, "texts" to texts.toList())

    private fun applyReduced(transcript: ChatTranscript, attemptId: String, reduced: List<Map<String, Any>>): Int {
        var nextIndex = 0
        for (entry in reduced) {
            val blockIndex = entry["index"] as Int
            val text = entry["text"] as String
            val chunk: StreamChunk = when (entry["type"]) {
                "text-delta" -> TextDeltaChunk(blockIndex, text)
                "reasoning-delta" -> ReasoningDeltaChunk(blockIndex, text)
                else -> throw AssertionError("unexpected delta type: ${entry["type"]}")
            }
            assertTrue(transcript.apply(AssistantChunkEvent(attemptId, nextIndex + 1, nextIndex, 0L, chunk)))
            nextIndex++
        }
        return nextIndex
    }

    @Test fun mergesSameTypeSameIndexAndSortsByAscendingIndex() {
        val records = listOf(
            textRecord(5, "hello ", "wo"),
            reasoningRecord(1, "think "),
            textRecord(5, "rld"),
            reasoningRecord(1, "more", "!"),
            textRecord(10, "\uD83D", "\uDE00"),
            textRecord(0, ""),
        )
        val reduced = NativeDraftReplay.reduce(records)
        assertEquals(
            listOf(
                mapOf("type" to "text-delta", "index" to 0, "text" to ""),
                mapOf("type" to "reasoning-delta", "index" to 1, "text" to "think more!"),
                mapOf("type" to "text-delta", "index" to 5, "text" to "hello world"),
                mapOf("type" to "text-delta", "index" to 10, "text" to "\uD83D\uDE00"),
            ),
            reduced,
        )
    }

    @Test fun replayMatchesDirectChatTranscriptAndContinuesWithLiveDeltas() {
        val records = listOf(
            reasoningRecord(0, "step 1", " -> "),
            textRecord(1, "part A "),
            reasoningRecord(0, "step 2"),
            textRecord(1, "part B"),
        )
        val reduced = NativeDraftReplay.reduce(records)
        assertNotNull(reduced)

        val direct = ChatTranscript()
        val replayed = ChatTranscript()
        direct.apply(AssistantStreamStarted("a1", 0, turn = 1, step = 1, startedAfterSeq = 0))
        replayed.apply(AssistantStreamStarted("a1", 0, turn = 1, step = 1, startedAfterSeq = 0))

        var directIdx = 0
        for (record in records) {
            val blockIndex = record["index"] as Int
            val isText = record["type"] == "text-chunks"
            for (part in record["texts"] as List<*>) {
                val chunk: StreamChunk = if (isText) {
                    TextDeltaChunk(blockIndex, part as String)
                } else {
                    ReasoningDeltaChunk(blockIndex, part as String)
                }
                direct.apply(AssistantChunkEvent("a1", directIdx + 1, directIdx, 0L, chunk))
                directIdx++
            }
        }
        val replayIdx = applyReduced(replayed, "a1", reduced!!)

        val live = listOf(
            ReasoningDeltaChunk(0, " + live-r"),
            TextDeltaChunk(1, " + live-t"),
        )
        for ((offset, chunk) in live.withIndex()) {
            direct.apply(AssistantChunkEvent("a1", directIdx + offset + 1, directIdx + offset, 0L, chunk))
            replayed.apply(AssistantChunkEvent("a1", replayIdx + offset + 1, replayIdx + offset, 0L, chunk))
        }

        val expected = direct.items.single() as AssistantChatItem
        val actual = replayed.items.single() as AssistantChatItem
        assertEquals(expected.key, actual.key)
        assertEquals(expected.text, actual.text)
        assertEquals(expected.reasoning, actual.reasoning)
        assertEquals(expected.streaming, actual.streaming)
        assertEquals("step 1 -> step 2 + live-r", actual.reasoning)
        assertEquals("part A part B + live-t", actual.text)
    }

    @Test fun rejectsEmptyMalformedAndCrossTypeSameIndexRecords() {
        // Empty input.
        assertNull(NativeDraftReplay.reduce(emptyList<Any>()))
        // Non-map entry.
        assertNull(NativeDraftReplay.reduce(listOf("bad")))
        // Extra or missing keys.
        assertNull(NativeDraftReplay.reduce(listOf(mapOf("type" to "text-chunks", "index" to 0))))
        assertNull(
            NativeDraftReplay.reduce(
                listOf(mapOf("type" to "text-chunks", "index" to 0, "texts" to listOf("a"), "dt" to listOf(1))),
            ),
        )
        assertNull(
            NativeDraftReplay.reduce(
                listOf(mapOf("type" to "text-chunks", "index" to 0, "texts" to listOf("a"), "extra" to null)),
            ),
        )
        // Unsupported types.
        assertNull(
            NativeDraftReplay.reduce(
                listOf(mapOf("type" to "tool-call-chunks", "index" to 0, "texts" to listOf("{}"))),
            ),
        )
        assertNull(
            NativeDraftReplay.reduce(
                listOf(mapOf("type" to "chunk", "index" to 0, "texts" to listOf("a"))),
            ),
        )
        // Invalid index (negative, Long, Double, String).
        assertNull(NativeDraftReplay.reduce(listOf(textRecord(-1, "a"))))
        assertNull(NativeDraftReplay.reduce(listOf(mapOf("type" to "text-chunks", "index" to 0L, "texts" to listOf("a")))))
        assertNull(NativeDraftReplay.reduce(listOf(mapOf("type" to "text-chunks", "index" to 0.0, "texts" to listOf("a")))))
        assertNull(NativeDraftReplay.reduce(listOf(mapOf("type" to "text-chunks", "index" to "0", "texts" to listOf("a")))))
        // Empty or non-string texts.
        assertNull(NativeDraftReplay.reduce(listOf(mapOf("type" to "text-chunks", "index" to 0, "texts" to emptyList<String>()))))
        assertNull(NativeDraftReplay.reduce(listOf(mapOf("type" to "text-chunks", "index" to 0, "texts" to listOf("ok", 1)))))
        assertNull(NativeDraftReplay.reduce(listOf(mapOf("type" to "text-chunks", "index" to 0, "texts" to listOf("ok", null)))))
        assertNull(NativeDraftReplay.reduce(listOf(mapOf("type" to "text-chunks", "index" to 0, "texts" to "nope"))))
        // Cross-type collision on the same block index.
        assertNull(NativeDraftReplay.reduce(listOf(textRecord(2, "a"), reasoningRecord(2, "b"))))
        assertNull(NativeDraftReplay.reduce(listOf(reasoningRecord(0, "a"), textRecord(0, "b"))))
    }

    @Test fun enforcesExactRecordChunkUtf16AndBlockLimits() {
        // Record limit: 4096 allowed, 4097 rejected.
        val maxRecords = List(NativeDraftReplay.MAX_RECORDS) { textRecord(0, "a") }
        val reducedMaxRecords = NativeDraftReplay.reduce(maxRecords)
        assertEquals(NativeDraftReplay.MAX_RECORDS, (reducedMaxRecords!!.single()["text"] as String).length)
        assertNull(NativeDraftReplay.reduce(maxRecords + listOf(textRecord(0, "a"))))

        // Chunk limit: 16384 allowed, 16385 rejected.
        val exactChunks = List(16) { textRecord(0, *Array(1024) { "" }) }
        assertNotNull(NativeDraftReplay.reduce(exactChunks))
        assertNull(NativeDraftReplay.reduce(exactChunks + listOf(textRecord(0, ""))))

        // UTF-16 limit: 256000 allowed, 256001 rejected.
        val block = "x".repeat(64_000)
        assertNotNull(NativeDraftReplay.reduce(listOf(textRecord(0, block, block, block, block))))
        assertNull(NativeDraftReplay.reduce(listOf(textRecord(0, block, block, block, block, "y"))))

        // Block limit: 128 allowed, 129 rejected.
        val exactBlocks = List(NativeDraftReplay.MAX_BLOCKS) { i -> textRecord(i * 2, "b") }
        assertEquals(NativeDraftReplay.MAX_BLOCKS, NativeDraftReplay.reduce(exactBlocks)!!.size)
        assertNull(NativeDraftReplay.reduce(exactBlocks + listOf(textRecord(999, "overflow"))))
    }
}

package io.github.kouzakiumi.dsh_pocket.nativeclient

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SessionPulseTest {
    private fun snapshot(revision: Int = 0, activeAttempt: JSONObject? = null): JSONObject {
        val stream = JSONObject().put("revision", revision)
        if (activeAttempt != null) stream.put("activeAttempt", activeAttempt)
        return JSONObject()
            .put("type", "snapshot")
            .put("header", JSONObject().put("id", "s").put("createdAt", 0))
            .put("cursor", 0)
            .put("records", JSONArray())
            .put("hasMore", false)
            .put("assistantStream", stream)
    }

    private fun stream(frame: JSONObject): JSONObject =
        JSONObject().put("type", "assistant-stream").put("frame", frame)

    private fun start(revision: Int, attemptId: String = "a", startedAfterSeq: Int = 0): JSONObject = stream(
        JSONObject()
            .put("type", "start")
            .put("attemptId", attemptId)
            .put("revision", revision)
            .put("turn", 1)
            .put("step", 1)
            .put("startedAfterSeq", startedAfterSeq),
    )

    private fun chunk(
        revision: Int,
        index: Int,
        chunk: JSONObject,
        attemptId: String = "a",
        time: Long = 1000L + index,
    ): JSONObject = stream(
        JSONObject()
            .put("type", "chunk")
            .put("attemptId", attemptId)
            .put("revision", revision)
            .put("index", index)
            .put("time", time)
            .put("chunk", chunk),
    )

    private fun textChunk(text: String) =
        JSONObject().put("type", "text-delta").put("index", 0).put("text", text)

    private fun reasoningChunk(text: String) =
        JSONObject().put("type", "reasoning-delta").put("index", 0).put("text", text)

    private fun toolChunk(arguments: String) = JSONObject()
        .put("type", "tool-call-delta")
        .put("index", 0)
        .put("id", "call")
        .put("argumentsDelta", arguments)

    private fun usageChunk(outputTokens: Int) = JSONObject()
        .put("type", "usage")
        .put("usage", JSONObject().put("inputTokens", 99).put("outputTokens", outputTokens))

    private fun end(revision: Int, index: Int, attemptId: String = "a"): JSONObject = stream(
        JSONObject()
            .put("type", "end")
            .put("attemptId", attemptId)
            .put("revision", revision)
            .put("index", index)
            .put("outcome", JSONObject().put("kind", "committed")),
    )

    @Test
    fun acceptedStreamEventsProduceSanitizedPulseAndClearAfterRead() {
        val follow = SessionFollow("s")
        val epoch = follow.begin()
        assertEquals(SessionFollow.Result.APPLIED, epoch.accept(snapshot()))
        assertFalse(
            checkNotNull(follow.sync.read(-1, follow.transcript, follow.revision, follow.ready))
                .containsKey("pulse"),
        )

        assertEquals(SessionFollow.Result.APPLIED, epoch.accept(start(revision = 1)))
        assertEquals(
            SessionFollow.Result.APPLIED,
            epoch.accept(chunk(2, 0, textChunk("SECRET"), time = 1234L)),
        )
        assertEquals(
            SessionFollow.Result.APPLIED,
            epoch.accept(chunk(3, 1, reasoningChunk("中a"), time = 1300L)),
        )
        assertEquals(
            SessionFollow.Result.APPLIED,
            epoch.accept(chunk(4, 2, toolChunk(" x "), time = 1400L)),
        )
        assertEquals(
            SessionFollow.Result.APPLIED,
            epoch.accept(chunk(5, 3, textChunk(" \n\t\u3000"), time = 1500L)),
        )
        assertEquals(SessionFollow.Result.APPLIED, epoch.accept(chunk(6, 4, usageChunk(12), time = 1600L)))
        assertEquals(SessionFollow.Result.APPLIED, epoch.accept(end(7, 5)))

        val result = checkNotNull(follow.sync.read(0, follow.transcript, follow.revision, follow.ready))
        @Suppress("UNCHECKED_CAST")
        val pulse = result["pulse"] as List<Map<String, Any?>>
        assertEquals(5, pulse.size)
        assertEquals(setOf("attemptId", "index", "time", "units"), pulse[0].keys)
        assertEquals(mapOf("attemptId" to "a", "index" to 0, "time" to 1234L, "units" to 18), pulse[0])
        assertEquals(setOf("attemptId", "index", "time", "units"), pulse[1].keys)
        assertEquals(mapOf("attemptId" to "a", "index" to 1, "time" to 1300L, "units" to 9), pulse[1])
        assertEquals(setOf("attemptId", "index", "time", "units"), pulse[2].keys)
        assertEquals(mapOf("attemptId" to "a", "index" to 2, "time" to 1400L, "units" to 3), pulse[2])
        assertEquals(setOf("attemptId", "index", "outputTokens"), pulse[3].keys)
        assertEquals(mapOf("attemptId" to "a", "index" to 4, "outputTokens" to 12), pulse[3])
        assertEquals(setOf("attemptId", "index", "ended"), pulse[4].keys)
        assertEquals(mapOf("attemptId" to "a", "index" to 5, "ended" to true), pulse[4])
        assertFalse(pulse.toString().contains("SECRET"))
        assertFalse(pulse.toString().contains("中a"))
        assertFalse(pulse.toString().contains(" x "))

        val again = checkNotNull(follow.sync.read(0, follow.transcript, follow.revision, follow.ready))
        assertFalse(again.containsKey("pulse"))
    }

    @Test
    fun rejectedChunksAndSnapshotHistoryNeverBecomePulse() {
        val historical = JSONObject()
            .put("attemptId", "hist")
            .put("startedAfterSeq", 0)
            .put("turn", 1)
            .put("step", 1)
            .put("nextIndex", 1)
            .put(
                "stream",
                JSONArray().put(
                    JSONObject()
                        .put("type", "chunk")
                        .put("time", 111L)
                        .put("chunk", textChunk("HISTORY")),
                ),
            )
        val follow = SessionFollow("s")
        val epoch = follow.begin()
        assertEquals(SessionFollow.Result.APPLIED, epoch.accept(snapshot(activeAttempt = historical)))
        assertFalse(
            checkNotNull(follow.sync.read(-1, follow.transcript, follow.revision, follow.ready))
                .containsKey("pulse"),
        )

        assertEquals(SessionFollow.Result.APPLIED, epoch.accept(start(1, attemptId = "live")))
        assertEquals(
            SessionFollow.Result.APPLIED,
            epoch.accept(chunk(2, 0, textChunk("ok"), attemptId = "live", time = 222L)),
        )
        // Same attempt and index is rejected by the transcript and must not pulse.
        assertEquals(
            SessionFollow.Result.APPLIED,
            epoch.accept(chunk(3, 0, textChunk("dup"), attemptId = "live", time = 333L)),
        )
        assertEquals(SessionFollow.Result.APPLIED, epoch.accept(end(4, 1, attemptId = "live")))

        val result = checkNotNull(follow.sync.read(0, follow.transcript, follow.revision, follow.ready))
        @Suppress("UNCHECKED_CAST")
        val pulse = result["pulse"] as List<Map<String, Any?>>
        assertEquals(2, pulse.size)
        assertEquals(mapOf("attemptId" to "live", "index" to 0, "time" to 222L, "units" to 6), pulse[0])
        assertEquals(mapOf("attemptId" to "live", "index" to 1, "ended" to true), pulse[1])
        assertFalse(pulse.toString().contains("HISTORY"))
        assertFalse(pulse.toString().contains("dup"))
        assertFalse(pulse.toString().contains("ok"))
    }

    @Test
    fun pulseCapacityDropsOldestAndSnapshotOrRetireClearsIt() {
        val follow = SessionFollow("s")
        val epoch = follow.begin()
        assertEquals(SessionFollow.Result.APPLIED, epoch.accept(snapshot()))
        checkNotNull(follow.sync.read(-1, follow.transcript, follow.revision, follow.ready))

        assertEquals(SessionFollow.Result.APPLIED, epoch.accept(start(1)))
        repeat(258) { index ->
            assertEquals(
                SessionFollow.Result.APPLIED,
                epoch.accept(chunk(index + 2, index, textChunk("x"), time = 1000L + index)),
            )
        }
        val result = checkNotNull(follow.sync.read(0, follow.transcript, follow.revision, follow.ready))
        @Suppress("UNCHECKED_CAST")
        val pulse = result["pulse"] as List<Map<String, Any?>>
        assertEquals(256, pulse.size)
        assertEquals(2, pulse.first()["index"])
        assertEquals(257, pulse.last()["index"])
        assertEquals(1002L, pulse.first()["time"])
        assertFalse(
            checkNotNull(follow.sync.read(0, follow.transcript, follow.revision, follow.ready))
                .containsKey("pulse"),
        )

        assertEquals(
            SessionFollow.Result.APPLIED,
            epoch.accept(chunk(260, 258, textChunk("y"), time = 2000L)),
        )
        val next = follow.begin()
        assertEquals(SessionFollow.Result.APPLIED, next.accept(snapshot()))
        assertFalse(
            checkNotNull(follow.sync.read(-1, follow.transcript, follow.revision, follow.ready))
                .containsKey("pulse"),
        )

        assertEquals(SessionFollow.Result.APPLIED, next.accept(start(1)))
        assertEquals(SessionFollow.Result.APPLIED, next.accept(chunk(2, 0, textChunk("z"))))
        val third = follow.begin()
        assertEquals(SessionFollow.Result.APPLIED, third.accept(snapshot()))
        assertFalse(
            checkNotNull(follow.sync.read(-1, follow.transcript, follow.revision, follow.ready))
                .containsKey("pulse"),
        )
    }

    @Test
    fun unitsMatchDartEstimateForWhitespaceCjkAndOtherRunes() {
        assertEquals(0, SessionPulse.units(" \n\t\u3000"))
        assertEquals(3, SessionPulse.units("a"))
        assertEquals(6, SessionPulse.units("中"))
        assertEquals(9, SessionPulse.units("a中"))
        assertEquals(6, SessionPulse.units("あ"))
        assertEquals(6, SessionPulse.units("한"))
        assertEquals(6, SessionPulse.units("\uD840\uDC00"))
        assertEquals(3, SessionPulse.units("🌱"))
    }
}

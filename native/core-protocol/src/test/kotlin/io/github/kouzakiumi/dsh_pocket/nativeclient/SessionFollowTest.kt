package io.github.kouzakiumi.dsh_pocket.nativeclient

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Unit tests for [SessionFollow] epoch fencing, ordering, and resync handling. */
class SessionFollowTest {
    private fun snapshotFrame(
        cursor: Int,
        assistantRevision: Int? = 0,
        title: String = "Initial",
    ): JSONObject {
        val values = JSONObject().put("title", title)
        val projections = JSONObject()
            .put("asOfSeq", cursor)
            .put("values", values)
        val frame = JSONObject()
            .put("type", "snapshot")
            .put(
                "header",
                JSONObject()
                    .put("version", 4)
                    .put("id", "s")
                    .put("createdAt", 1000L)
                    .put("cwd", "/w")
                    .put("isSeeded", false),
            )
            .put("cursor", cursor)
            .put("records", JSONArray())
            .put("hasMore", false)
            .put("projections", projections)
        if (assistantRevision != null) {
            frame.put("assistantStream", JSONObject().put("revision", assistantRevision))
        }
        return frame
    }

    private fun eventFrame(seq: Int, title: String): JSONObject = JSONObject()
        .put("type", "event")
        .put(
            "event",
            JSONObject()
                .put("type", "session/title")
                .put("seq", seq)
                .put("time", 1000L + seq)
                .put(
                    "data",
                    JSONObject()
                        .put("title", title)
                        .put("messageSeqs", JSONArray())
                        .put("source", JSONObject().put("kind", "user")),
                ),
        )

    private fun streamStartFrame(
        revision: Int,
        startedAfterSeq: Int,
        attemptId: String = "a1",
    ): JSONObject = JSONObject()
        .put("type", "assistant-stream")
        .put(
            "frame",
            JSONObject()
                .put("type", "start")
                .put("attemptId", attemptId)
                .put("revision", revision)
                .put("turn", 1)
                .put("step", 1)
                .put("startedAfterSeq", startedAfterSeq),
        )

    private fun streamChunkFrame(
        revision: Int,
        index: Int,
        text: String,
        attemptId: String = "a1",
    ): JSONObject = JSONObject()
        .put("type", "assistant-stream")
        .put(
            "frame",
            JSONObject()
                .put("type", "chunk")
                .put("attemptId", attemptId)
                .put("revision", revision)
                .put("index", index)
                .put("time", 2000L + index)
                .put(
                    "chunk",
                    JSONObject()
                        .put("type", "text-delta")
                        .put("index", 0)
                        .put("text", text),
                ),
        )

    @Test
    fun firstFrameNotSnapshotResyncsAndRetiresEpoch() {
        val follow = SessionFollow("s")
        val epoch = follow.begin()

        assertEquals(SessionFollow.Result.RESYNC, epoch.accept(eventFrame(seq = 1, title = "Early")))
        assertEquals(
            SessionFollow.Result.RETIRED,
            epoch.accept(snapshotFrame(cursor = 4, assistantRevision = 0)),
        )
        assertNull(follow.revision)
    }

    @Test
    fun duplicateSnapshotInSameEpochResyncsAndRetires() {
        val follow = SessionFollow("s")
        val epoch = follow.begin()

        assertEquals(
            SessionFollow.Result.APPLIED,
            epoch.accept(snapshotFrame(cursor = 4, assistantRevision = 0)),
        )
        assertEquals(4, follow.transcript.cursor)
        assertEquals(0, follow.revision)

        assertEquals(
            SessionFollow.Result.RESYNC,
            epoch.accept(snapshotFrame(cursor = 5, assistantRevision = 1, title = "Second")),
        )
        assertEquals(SessionFollow.Result.RETIRED, epoch.accept(eventFrame(seq = 5, title = "After")))
        assertEquals(4, follow.transcript.cursor)
        assertEquals(0, follow.revision)
        assertEquals("Initial", follow.transcript.title)
    }

    @Test
    fun duplicateSeqReturnsDuplicateAndSeqJumpResyncsAndRetires() {
        val follow = SessionFollow("s")
        val epoch = follow.begin()

        assertEquals(
            SessionFollow.Result.APPLIED,
            epoch.accept(snapshotFrame(cursor = 4, assistantRevision = 0)),
        )
        assertEquals(SessionFollow.Result.APPLIED, epoch.accept(eventFrame(seq = 5, title = "Five")))
        assertEquals("Five", follow.transcript.title)
        assertEquals(5, follow.transcript.cursor)

        assertEquals(SessionFollow.Result.DUPLICATE, epoch.accept(eventFrame(seq = 5, title = "Dup 5")))
        assertEquals(SessionFollow.Result.DUPLICATE, epoch.accept(eventFrame(seq = 4, title = "Old 4")))
        assertEquals("Five", follow.transcript.title)
        assertEquals(5, follow.transcript.cursor)

        assertEquals(SessionFollow.Result.RESYNC, epoch.accept(eventFrame(seq = 7, title = "Skip 6")))
        assertEquals(SessionFollow.Result.RETIRED, epoch.accept(eventFrame(seq = 6, title = "Too late")))
        assertEquals("Five", follow.transcript.title)
        assertEquals(5, follow.transcript.cursor)
    }

    @Test
    fun revisionJumpResyncsAndRetiresEpoch() {
        val follow = SessionFollow("s")
        val epoch = follow.begin()

        assertEquals(
            SessionFollow.Result.APPLIED,
            epoch.accept(snapshotFrame(cursor = 4, assistantRevision = 0)),
        )
        assertEquals(
            SessionFollow.Result.APPLIED,
            epoch.accept(streamStartFrame(revision = 1, startedAfterSeq = 4)),
        )
        assertEquals(1, follow.revision)

        assertEquals(
            SessionFollow.Result.RESYNC,
            epoch.accept(streamChunkFrame(revision = 3, index = 0, text = "jump")),
        )
        assertEquals(1, follow.revision)

        assertEquals(
            SessionFollow.Result.RETIRED,
            epoch.accept(streamChunkFrame(revision = 2, index = 0, text = "late")),
        )
        assertEquals(1, follow.revision)
    }

    @Test
    fun beginRetiresPreviousEpochAndAcceptsFreshSnapshot() {
        val follow = SessionFollow("s")
        val oldEpoch = follow.begin()

        assertEquals(
            SessionFollow.Result.APPLIED,
            oldEpoch.accept(snapshotFrame(cursor = 4, assistantRevision = 0, title = "Old")),
        )
        assertEquals(SessionFollow.Result.APPLIED, oldEpoch.accept(eventFrame(seq = 5, title = "Old 5")))

        val newEpoch = follow.begin()
        assertEquals(SessionFollow.Result.RETIRED, oldEpoch.accept(eventFrame(seq = 6, title = "Stale 6")))
        assertEquals(
            SessionFollow.Result.RETIRED,
            oldEpoch.accept(snapshotFrame(cursor = 99, assistantRevision = 9, title = "Stale snap")),
        )
        assertEquals(5, follow.transcript.cursor)
        assertEquals(0, follow.revision)
        assertEquals("Old 5", follow.transcript.title)

        assertEquals(
            SessionFollow.Result.APPLIED,
            newEpoch.accept(
                snapshotFrame(cursor = 10, assistantRevision = 2, title = "New")
                    .put("records", JSONArray().also { records ->
                        for (seq in 6..10) records.put(eventFrame(seq, "New"))
                    }),
            ),
        )
        assertEquals(10, follow.transcript.cursor)
        assertEquals(2, follow.revision)
        assertEquals("New", follow.transcript.title)

        assertEquals(SessionFollow.Result.APPLIED, newEpoch.accept(eventFrame(seq = 11, title = "New 11")))
        assertEquals(SessionFollow.Result.RETIRED, oldEpoch.accept(eventFrame(seq = 12, title = "Stale 12")))
        assertEquals(11, follow.transcript.cursor)
        assertEquals("New 11", follow.transcript.title)
    }

    @Test
    fun snapshotEventAndStreamApplyInOrder() {
        val follow = SessionFollow("s")
        val epoch = follow.begin()

        assertEquals(
            SessionFollow.Result.APPLIED,
            epoch.accept(snapshotFrame(cursor = 4, assistantRevision = 0, title = "Start")),
        )
        assertEquals(4, follow.transcript.cursor)
        assertEquals(0, follow.revision)
        assertEquals("Start", follow.transcript.title)

        assertEquals(SessionFollow.Result.APPLIED, epoch.accept(eventFrame(seq = 5, title = "Updated")))
        assertEquals(5, follow.transcript.cursor)
        assertEquals("Updated", follow.transcript.title)

        assertEquals(
            SessionFollow.Result.APPLIED,
            epoch.accept(streamStartFrame(revision = 1, startedAfterSeq = 5)),
        )
        assertEquals(1, follow.revision)

        assertEquals(
            SessionFollow.Result.APPLIED,
            epoch.accept(streamChunkFrame(revision = 2, index = 0, text = "hello")),
        )
        assertEquals(2, follow.revision)
        assertEquals(5, follow.transcript.cursor)
    }
}

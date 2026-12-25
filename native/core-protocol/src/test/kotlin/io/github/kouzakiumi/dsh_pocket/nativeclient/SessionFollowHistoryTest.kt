package io.github.kouzakiumi.dsh_pocket.nativeclient

import io.github.kouzakiumi.dsh_pocket.nativeclient.SessionFollow.Result
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SessionFollowHistoryTest {
    private val follow = SessionFollow("s")

    private fun event(seq: Int) = JSONObject().put("seq", seq).put("type", "test")
    private fun page(vararg seq: Int, more: Boolean = false) =
        HistoryPage(seq.map { SessionLogEvent.fromJson(event(it)) }, more)

    private fun snapshot(cursor: Int, revision: Int, vararg seq: Int) = JSONObject()
        .put("type", "snapshot")
        .put("cursor", cursor)
        .put("assistantStream", JSONObject().put("revision", revision))
        .put("records", JSONArray().also { rows ->
            for (id in seq) rows.put(JSONObject().put("event", event(id)))
        })

    private fun gap(): SessionFollow.Epoch {
        assertEquals(Result.APPLIED, follow.begin().accept(snapshot(2, 10, 1, 2)))
        val next = follow.begin()
        assertEquals(Result.HISTORY, next.accept(snapshot(8, 15, 7, 8)))
        return next
    }

    @Test fun pagesPublishOnlyWhenTheWholeGapIsCovered() {
        val next = gap()
        val request = next.history!!
        assertEquals(SessionFollow.HistoryRequest(3, 7, 8), request)
        assertEquals(Result.HISTORY, next.repair(request, page(5, 6, 7, more = true)))
        assertEquals(SessionFollow.HistoryRequest(3, 5, 8), next.history)
        assertEquals(Result.RETIRED, next.repair(request, page(5, 6)))
        assertEquals(10, follow.revision)
        assertEquals(2, follow.transcript.cursor)
        assertEquals(listOf(1, 2), follow.transcript.events.map { it.seq })
        assertEquals(Result.APPLIED, next.repair(next.history!!, page(1, 2, 3, 4)))
        assertEquals((1..8).toList(), follow.transcript.events.map { it.seq })
        assertEquals(8, follow.transcript.cursor)
        assertEquals(15, follow.revision)
        assertNull(next.history)
    }

    @Test fun incompleteHistoryNeverCommitsAPartialBaseline() {
        for (invalid in listOf(page(), page(3, 5, 6), page(3, 4, 4, 5, 6), page(5, 6), page(3, 4, more = true))) {
            val next = gap()
            val request = next.history!!
            assertEquals(Result.RESYNC, next.repair(request, invalid))
            assertEquals(Result.RETIRED, next.repair(request, page(3, 4, 5, 6)))
            assertEquals(2, follow.transcript.cursor)
            assertEquals(10, follow.revision)
        }
    }

    @Test fun supersededRepairCannotWriteIntoAnotherEpochEvenWithIdenticalBounds() {
        val old = gap()
        val request = old.history!!
        val next = follow.begin()
        assertEquals(Result.HISTORY, next.accept(snapshot(8, 30, 7, 8)))
        assertEquals(Result.RETIRED, old.repair(request, page(3, 4, 5, 6)))
        assertEquals(Result.RETIRED, next.repair(request, page(3, 4, 5, 6)))
        assertEquals(Result.APPLIED, next.repair(next.history!!, page(3, 4, 5, 6)))
        assertEquals(30, follow.revision)
    }

    @Test fun invalidSnapshotWindowsNeverAdvanceTheCursorOrStartPageRepair() {
        assertEquals(Result.APPLIED, follow.begin().accept(snapshot(2, 10, 1, 2)))
        for (invalid in listOf(
            snapshot(5, 20, 3, 5),
            snapshot(6, 20, 4, 4, 5, 6),
            snapshot(5, 20, 3, 4),
            snapshot(5, 20, 6),
            snapshot(5, 20).put("cursor", "broken"),
            snapshot(5, 20).put("records", "broken"),
        )) {
            val next = follow.begin()
            assertEquals(Result.RESYNC, next.accept(invalid))
            assertNull(next.history)
            assertEquals(2, follow.transcript.cursor)
            assertEquals(10, follow.revision)
            assertEquals(listOf(1, 2), follow.transcript.events.map { it.seq })
        }
    }

    @Test fun emptyTailIncludesTheSnapshotCursorEvenAtTheLastInt() {
        val end = Int.MAX_VALUE
        follow.begin().accept(snapshot(end - 1, 1, end - 1))
        val next = follow.begin()
        assertEquals(Result.HISTORY, next.accept(snapshot(end, 2)))
        assertEquals(end.toLong() + 1, next.history!!.before)
        assertEquals(Result.APPLIED, next.repair(next.history!!, page(end)))
        assertEquals(end, follow.transcript.cursor)
    }
}

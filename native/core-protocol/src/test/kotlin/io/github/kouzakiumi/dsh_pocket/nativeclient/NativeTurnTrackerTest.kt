package io.github.kouzakiumi.dsh_pocket.nativeclient

import io.github.kouzakiumi.dsh_pocket.nativeclient.SessionFollow.Result
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class NativeTurnTrackerTest {
    private val follow = SessionFollow("s")
    private val tracker = NativeTurnTracker()
    private fun current() = tracker.advance(follow.transcript)

    private fun event(seq: Int, type: String, turn: Int, kind: String = "completed") =
        JSONObject().put("seq", seq).put("type", type).put("data", JSONObject()
            .put("turn", turn).put("reason", JSONObject().put("kind", kind)))

    private fun snapshot(cursor: Int, vararg events: JSONObject) = JSONObject()
        .put("type", "snapshot").put("cursor", cursor)
        .put("records", JSONArray().also { rows ->
            for (event in events) rows.put(JSONObject().put("event", event))
        })

    private fun retry(seq: Int, code: String = "TRANSPORT", time: Long = 100L) =
        event(seq, "llm/retry", 1).put("time", time).also {
            it.getJSONObject("data").put("failure", JSONObject().put("code", code).put("message", "private"))
        }

    @Test fun onlyNewTransportRetriesSurviveTurnChangesAndReplayedSnapshots() {
        val first = follow.begin()
        assertEquals(Result.APPLIED, first.accept(snapshot(3, retry(3))))
        current()
        assertNull(tracker.transportRetry)
        follow.transcript.prependHistory(HistoryPage(listOf(SessionLogEvent.fromJson(retry(2))), false))
        current()
        assertNull(tracker.transportRetry)

        fun append(row: JSONObject) {
            assertEquals(Result.APPLIED, first.accept(JSONObject().put("type", "event").put("event", row)))
            current()
        }
        append(retry(4, "RATE_LIMIT"))
        append(retry(5, time = 0L))
        append(event(6, "llm/retry", 1).put("time", 101L))
        assertNull(tracker.transportRetry)
        append(retry(7, time = 102L))
        val observed = tracker.transportRetry
        assertEquals(NativeTransportRetry(7, 102L), observed)
        append(event(8, "turn/end", 1))
        assertEquals(NativeTurnEnd(8, 1, "completed", null), current())
        append(event(9, "turn/start", 2))
        assertNull(current())
        assertSame(observed, tracker.transportRetry)

        // Roll back the snapshot and replay the same sequence with a different wall clock.
        assertEquals(Result.APPLIED, follow.begin().accept(snapshot(7, retry(7, time = 200L))))
        current()
        assertSame(observed, tracker.transportRetry)
    }

    @Test fun repairedGapKeepsTransportEvidenceEvenWhenOnlyTheTurnEndIsInTheTail() {
        assertEquals(Result.APPLIED, follow.begin().accept(snapshot(0, event(0, "turn/start", 1))))
        current()
        val resume = follow.begin()
        assertEquals(Result.HISTORY, resume.accept(snapshot(2, event(2, "turn/end", 1))))
        current()
        assertNull(tracker.transportRetry)
        val page = HistoryPage(listOf(SessionLogEvent.fromJson(retry(1))), false)
        assertEquals(Result.APPLIED, resume.repair(checkNotNull(resume.history), page))
        assertEquals(NativeTurnEnd(2, 1, "completed", null), current())
        assertEquals(NativeTransportRetry(1, 100L), tracker.transportRetry)
    }

    @Test fun initialHistoryAndScrollbackAreSilentAndReplaysCannotRewindTheCut() {
        val old = event(8, "turn/end", 3)
        val first = follow.begin()
        assertEquals(Result.APPLIED, first.accept(snapshot(8, old)))
        assertNull(current())
        follow.transcript.prependHistory(HistoryPage(
            listOf(SessionLogEvent.fromJson(event(7, "turn/end", 2))), false,
        ))
        assertNull(current())

        val end = event(9, "turn/end", 4, "error")
        val live = JSONObject().put("type", "event").put("event", end)
        assertEquals(Result.APPLIED, first.accept(live))
        val observed = current()
        assertEquals(NativeTurnEnd(9, 4, "error", null), observed)
        assertEquals(Result.DUPLICATE, first.accept(live))
        assertSame(observed, current())
        val resumed = follow.begin()
        assertEquals(Result.APPLIED, resumed.accept(snapshot(8, old)))
        assertSame(observed, current())
        assertEquals(Result.APPLIED, resumed.accept(live))
        assertSame(observed, current())
        assertEquals(Result.APPLIED, follow.begin().accept(snapshot(10, end, event(10, "turn/start", 5))))
        assertNull(current())
    }

    @Test fun gapRepairFindsAnEndBeforeBookkeepingAndANewerTurnSupersedesIt() {
        assertEquals(Result.APPLIED, follow.begin().accept(snapshot(0, event(0, "turn/start", 1))))
        assertNull(current())
        val next = follow.begin()
        assertEquals(Result.HISTORY, next.accept(snapshot(2, event(2, "usage", 1))))
        assertNull(current())
        val page = HistoryPage(listOf(SessionLogEvent.fromJson(event(1, "turn/end", 1))), false)
        assertEquals(Result.APPLIED, next.repair(checkNotNull(next.history), page))
        assertEquals(NativeTurnEnd(1, 1, "completed", null), current())
        assertEquals(Result.APPLIED, follow.begin().accept(snapshot(5,
            event(3, "turn/start", 2), event(4, "turn/end", 2), event(5, "turn/start", 3),
        )))
        assertNull(current())
    }
}

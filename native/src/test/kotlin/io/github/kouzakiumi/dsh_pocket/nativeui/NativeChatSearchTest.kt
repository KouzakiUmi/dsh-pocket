package io.github.kouzakiumi.dsh_pocket.nativeui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeChatSearchTest {
    private fun row(text: String) = NativeChatRow(false, "agent", text)

    @Test fun aLongMissOnlySearchesTheJoinAndNewTextThenReusesTheFirstHit() {
        val term = "日本🌱End"
        val ranges = mutableListOf<Int>()
        val search = NativeChatSearch(term) { text, start ->
            ranges.add(text.length - start)
            text.indexOf(term, start, ignoreCase = true) >= 0
        }
        val old = listOf(row("x".repeat(15_000)))
        val hidden = search.rebuild(old)
        assertEquals(listOf(15_000), ranges)
        ranges.clear()
        var previous = old
        var shown = hidden
        for ((step, part) in listOf("日", "本🌱", "eN", "D", " and more").withIndex()) {
            val next = listOf(row(previous.single().text + part))
            shown = search.update(previous, next, shown, 0)
            if (step < 3) assertSame(hidden, shown) else assertSame(next.single(), shown.single())
            previous = next
        }
        // The emoji occupies two UTF-16 units. No new search after the hit.
        assertEquals(listOf(7, 9, 8, 7), ranges)
        val rewritten = listOf(row("entirely different"))
        assertTrue(search.update(previous, rewritten, shown, 0).isEmpty())
        assertEquals(rewritten.single().text.length, ranges.last())
    }

    @Test fun aMiddleAppendChecksTheJoinWithoutTrustingUnrelatedSuffixRows() {
        val starts = mutableListOf<Int>()
        val search = NativeChatSearch("hit") { text, start ->
            starts.add(start)
            text.indexOf("hit", start, ignoreCase = true) >= 0
        }
        val old = listOf(row("hit"), row("x".repeat(1_000) + "hi"), row("hit"))
        val shown = search.rebuild(old)
        starts.clear()
        val next = listOf(old.first(), row(old[1].text + "T"), row("hidden"))
        val hits = search.update(old, next, shown, changedFrom = 1)
        assertEquals(listOf(1_000, 0), starts)
        assertEquals(2, hits.size)
        assertSame(old.first(), hits.first())
        assertSame(next[1], hits.last())
    }

    @Test fun slidingAFullWindowWithANewDraftOnlyTestsTheIncomingRows() {
        var checked = 0
        val search = NativeChatSearch("hit") { text, start ->
            checked++
            text.indexOf("hit", start, ignoreCase = true) >= 0
        }
        var rows = List(500) { i -> row(if (i in 2..496) "hit" else "hidden") }
        val original = search.rebuild(rows)
        assertEquals(500, checked)
        val next = rows.subList(2, 499) + listOf(row("hidden+"), row("plain"), row("draft"))
        val shown = search.update(rows, next, original, 0)
        assertSame(original, shown)
        assertEquals(503, checked)
        rows = next
        val revised = rows.subList(1, 499) + listOf(row("draft hit"), row("HIT"))
        val changed = search.update(rows, revised, shown, 0)
        assertEquals(505, checked)
        val expected = NativeChatReaderState.filterRows(revised, "hit")
        assertEquals(expected.size, changed.size)
        expected.indices.forEach { assertSame(expected[it], changed[it]) }
    }

    @Test fun clearingSearchDuringASlideKeepsTheAnchorFromTheVisibleResults() {
        val dropped = row("hit before")
        val context = row("context")
        val selected = row("hit selected")
        val later = row("hit later")
        val state = NativeChatReaderState(listOf(dropped, context, selected, later), "start")
        state.jumpToStart()
        state.applySearch("hit", 0, 0)
        assertSame(selected, state.shown[1])
        val next = listOf(context, selected, later, row("new"))
        val plan = state.applyRender(next, "new", 1, -18, changedFrom = 0, nextQuery = "")
        assertEquals(ReaderScrollAction.KEEP_ANCHOR, plan.action)
        assertSame(selected, plan.shown[plan.anchorPosition])
        assertEquals(-18, plan.anchorOffsetTop)
        assertSame(next, plan.shown)
    }
}

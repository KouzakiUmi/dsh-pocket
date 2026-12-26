package io.github.kouzakiumi.dsh_pocket.nativeui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeChatReaderTest {
    private val user = mapOf("mine" to true, "author" to "You", "text" to "给 Codex 的问题")
    private val reply = mapOf("mine" to false, "author" to "Codex", "text" to "Answer")

    private fun parse(rows: List<Map<String, Any>>) = NativeChatPayload.parse(
        mapOf(
            "rows" to rows,
            "labels" to listOf(
                "title", "subtitle", "start", "end", "copy", "copied", "close", "search", "empty", "clear", "failed",
            ).associateWith { it },
            "colors" to listOf("surface", "text", "muted", "mine", "mineText", "other")
                .associateWith { 0xff123456L },
        )
    )

    @Test fun searchIncludesAuthorsAndPreservesOrderAndRoles() {
        val snapshot = checkNotNull(parse(listOf(user, reply)))
        assertEquals(0xff123456.toInt(), snapshot.colors["text"])
        assertEquals(listOf(true, false), snapshot.matching(" cOdEX ").map { it.mine })
        assertEquals("Answer", snapshot.matching("answer").single().text)
        assertEquals("You", snapshot.matching("问题").single().author)
        assertEquals(0, snapshot.matching("not found").size)
        assertSame(snapshot.rows, snapshot.matching(" "))
    }

    @Test fun rejectsUnknownRoleOrUnboundedSnapshot() {
        assertNull(parse(emptyList()))
        assertNull(parse(listOf(user - "mine")))
        assertNull(parse(listOf(user + ("mine" to "false"))))
        assertNull(parse(listOf(user + ("author" to "a".repeat(97)))))
        assertNull(parse(List(501) { reply }))
        assertNull(parse(listOf(reply + ("text" to "x".repeat(16001)))))
        val longRow = reply + ("text" to "x".repeat(16000))
        assertEquals(15, parse(List(15) { longRow })?.rows?.size)
        assertNull(parse(List(16) { longRow }))
    }

    @Test fun passesThroughOptionalQuoteLabelWithoutBreakingExistingPayloads() {
        val baseLabels = listOf(
            "title", "subtitle", "start", "end", "copy", "copied", "close", "search", "empty", "clear", "failed",
        ).associateWith { it }
        val colors = listOf("surface", "text", "muted", "mine", "mineText", "other").associateWith { 0xff123456L }

        val withoutQuote = NativeChatPayload.parse(mapOf("rows" to listOf(user), "labels" to baseLabels, "colors" to colors))
        assertNull(withoutQuote?.labels?.get("quote"))

        val withQuote = NativeChatPayload.parse(
            mapOf("rows" to listOf(user), "labels" to baseLabels + ("quote" to "引用"), "colors" to colors),
        )
        assertEquals("引用", withQuote?.labels?.get("quote"))

        val invalidQuote = NativeChatPayload.parse(
            mapOf("rows" to listOf(user), "labels" to baseLabels + ("quote" to ""), "colors" to colors),
        )
        assertNull(invalidQuote?.labels?.get("quote"))
    }

    @Test fun followsBottomUntilUserScrollsAndHandlesEmptyAndUltraLongUpdates() {
        val r1 = NativeChatRow(true, "You", "Hello")
        val r2 = NativeChatRow(false, "Codex", "A".repeat(4000))
        val state = NativeChatReaderState(listOf(r1, r2), "Streaming")

        val grown = NativeChatRow(false, "Codex", "A".repeat(12000))
        val p1 = state.applyRender(listOf(r1, grown), "Streaming 2", firstVisible = 1, firstTop = -2500)
        assertEquals(ReaderScrollAction.BOTTOM, p1.action)
        assertEquals("Streaming 2", state.subtitle)
        assertEquals(listOf(r1, grown), state.shown)

        val emptyPlan = state.applyRender(emptyList(), "Empty", firstVisible = 0, firstTop = 0)
        assertEquals(ReaderScrollAction.NONE, emptyPlan.action)
        assertEquals(0, state.shown.size)
        assertEquals("Empty", state.subtitle)

        val backPlan = state.applyRender(listOf(r1, r2), "Restored", firstVisible = 0, firstTop = 0)
        assertEquals(ReaderScrollAction.BOTTOM, backPlan.action)

        state.onUserScroll(atBottom = false)
        val p2 = state.applyRender(listOf(r1, grown), "Manual", firstVisible = 1, firstTop = -800)
        assertEquals(ReaderScrollAction.KEEP_ANCHOR, p2.action)
        assertEquals(1, p2.anchorPosition)
        assertEquals(-800, p2.anchorOffsetTop)

        state.onUserScroll(atBottom = true)
        val p3 = state.applyRender(listOf(r1, grown, NativeChatRow(false, "Codex", "tail")), "Following", 1, -800)
        assertEquals(ReaderScrollAction.BOTTOM, p3.action)

        state.jumpToStart()
        val p4 = state.applyRender(listOf(r1, grown), "Top", firstVisible = 0, firstTop = 0)
        assertEquals(ReaderScrollAction.KEEP_ANCHOR, p4.action)
        state.jumpToEnd()
        val p5 = state.applyRender(listOf(r1, grown), "End", firstVisible = 0, firstTop = 0)
        assertEquals(ReaderScrollAction.BOTTOM, p5.action)
    }

    @Test fun preservesManualAnchorAcrossFrontTrimDuplicatesAndStreamingPrefix() {
        val dup = NativeChatRow(true, "You", "ok")
        val target = NativeChatRow(false, "Codex", "Target reply")
        val after = NativeChatRow(true, "You", "After target")
        val initial = listOf(
            dup,
            NativeChatRow(false, "Codex", "Earlier"),
            dup,
            target,
            after,
        )
        val state = NativeChatReaderState(initial, "Live")
        state.onUserScroll(atBottom = false)

        // Front trimmed first item: `dup` at index 2 shifts to index 1, neighbors disambiguate from index 0.
        val trimmed = initial.drop(1) + NativeChatRow(false, "Codex", "New tail")
        val shifted = state.applyRender(trimmed, "Live", firstVisible = 2, firstTop = -42)
        assertEquals(ReaderScrollAction.KEEP_ANCHOR, shifted.action)
        assertEquals(1, shifted.anchorPosition)
        assertEquals(-42, shifted.anchorOffsetTop)

        // Streaming growth on the currently visible anchor bubble keeps the same slot & top offset.
        val longAnchor = NativeChatRow(false, "Codex", "Start of ultra-long")
        val stateLong = NativeChatReaderState(listOf(dup, longAnchor), "Live")
        stateLong.onUserScroll(atBottom = false)
        val expanded = stateLong.applyRender(
            listOf(dup, NativeChatRow(false, "Codex", "Start of ultra-long\nmore lines")),
            "Live",
            firstVisible = 1,
            firstTop = -600,
        )
        assertEquals(ReaderScrollAction.KEEP_ANCHOR, expanded.action)
        assertEquals(1, expanded.anchorPosition)
        assertEquals(-600, expanded.anchorOffsetTop)
    }

    @Test fun searchRefreshesChangedDraftWhileKeepingRepeatedMessagesDistinct() {
        val a = NativeChatRow(true, "You", "same")
        val b = a.copy()
        val draft = NativeChatRow(false, "Agent", "gap")
        val state = NativeChatReaderState(listOf(a, b, draft), "Live")
        state.applySearch("same", 0, 0)
        val grown = draft.copy(text = "gap same")
        val changed = state.applyRender(listOf(b, grown), "Live", 1, -8)
        assertSame(b, changed.shown[0])
        assertSame(grown, changed.shown[1])
        assertEquals(0, changed.anchorPosition)
        state.applySearch("gap", 0, 0)
        assertSame(grown, state.shown.single())
        state.applyRender(listOf(b), "Live", 0, 0)
        assertTrue(state.shown.isEmpty())
    }

    @Test fun hiddenDraftDoesNotInvalidateVisibleSelectionAndQuoteRowsKeepIdentity() {
        val older = NativeChatRow(false, "agent", "one hit")
        val initial = listOf(older, older.copy(), NativeChatRow(false, "agent", "no match"))
        val state = NativeChatReaderState(initial, "start")
        state.applySearch("hit", 0, 0)
        val selected = state.shown
        val changed = initial.take(2) + initial.last().copy(text = "different")
        state.applyRender(changed, "draft", 1, -14, changedFrom = 2)
        assertSame(selected, state.shown)
        state.applyRender(changed, "done", 1, -14, changedFrom = 0)
        assertSame(selected, state.shown)
        assertEquals("done", state.subtitle)
        val matching = changed.take(2) + older.copy()
        state.applyRender(matching, "hit", 1, -14, changedFrom = 2)
        assertEquals(3, state.shown.size)
        assertSame(matching.last(), state.shown.last())
        val replaced = matching.take(2) + older.copy()
        state.applyRender(replaced, "hit", 1, -14, changedFrom = 2)
        assertSame(replaced.last(), state.shown.last())
        state.applyRender(replaced.dropLast(1), "end", 1, -14, changedFrom = 2)
        assertEquals(2, state.shown.size)
        assertSame(initial[1], state.shown.last())
    }

    @Test fun incrementalSearchMatchesFullFilterAcrossMixedRevisions() {
        val random = kotlin.random.Random(21)
        val initial = List(160) { NativeChatRow(false, if (it % 5 == 0) "Hit" else "agent", "row") }
        val state = NativeChatReaderState(initial, "start")
        val feed = NativeChatFeed(1, NativeChatPayload(initial, mapOf("subtitle" to "start"), emptyMap()))
        state.applySearch("hit", 0, 0)
        repeat(350) { index ->
            val count = feed.rows.size
            val start = when {
                count == 0 -> 0
                index % 17 == 0 -> random.nextInt(count)
                index % 7 == 0 -> count
                else -> count - 1
            }
            val patch = mutableMapOf<String, Any>("token" to 1, "revision" to index + 1,
                "subtitle" to "step $index", "start" to start)
            if (index % 3 == 0 && start < count) {
                patch["append"] = if (index % 6 == 0) "hit" else "x"
            } else {
                patch["delete"] = if (start < count) 1 else 0
                val text = if (random.nextBoolean()) "HIT" else "miss"
                patch["rows"] = if (index % 13 == 0) emptyList<Map<String, Any>>()
                    else listOf(mapOf("mine" to false, "author" to "AGY", "text" to text))
            }
            assertTrue(feed.update(patch))
            state.applyRender(feed.rows, feed.subtitle, 0, 0, feed.changedFrom)
            val expected = NativeChatReaderState.filterRows(feed.rows, "hit")
            assertEquals(expected.size, state.shown.size)
            expected.indices.forEach { assertSame(expected[it], state.shown[it]) }
        }
    }

    @Test fun searchHoldsPositionAcrossLiveUpdatesAndRestoresFollowOnClear() {
        val r1 = NativeChatRow(true, "You", "Check error 1")
        val r2 = NativeChatRow(false, "Codex", "Unrelated")
        val r3 = NativeChatRow(false, "Codex", "Check error 2")
        val state = NativeChatReaderState(listOf(r1, r2, r3), "Live")

        val enterSearch = checkNotNull(state.applySearch("error", firstVisible = 2, firstTop = 0))
        assertEquals(ReaderScrollAction.TOP, enterSearch.action)
        assertEquals(listOf(r1, r3), state.shown)

        // Scrolling inside short search results must not overwrite pre-search follow state.
        state.onUserScroll(atBottom = false)

        // Live updates matching search filter refresh shown rows but keep position instead of jumping.
        val r4 = NativeChatRow(false, "Codex", "Check error 3")
        val liveDuringSearch = state.applyRender(listOf(r1, r2, r3, r4), "Updated", firstVisible = 1, firstTop = -30)
        assertEquals(ReaderScrollAction.KEEP_ANCHOR, liveDuringSearch.action)
        assertEquals(listOf(r1, r3, r4), state.shown)
        assertEquals(1, liveDuringSearch.anchorPosition)
        assertEquals(-30, liveDuringSearch.anchorOffsetTop)

        // Clearing search returns to bottom when user was following before searching.
        val cleared = checkNotNull(state.applySearch("", firstVisible = 1, firstTop = -30))
        assertEquals(ReaderScrollAction.BOTTOM, cleared.action)
        assertEquals(4, state.shown.size)
    }

    @Test fun clearingEmptySearchRestoresPreSearchViewportAcrossQueryEdits() {
        val rows = List(6) { NativeChatRow(false, "Agent", "row $it", anchorId = it + 1) }
        val state = NativeChatReaderState(rows, "live")
        state.onUserScroll(atBottom = false)
        assertEquals(ReaderScrollAction.NONE, checkNotNull(state.applySearch("missing", 3, -123)).action)
        assertEquals(ReaderScrollAction.NONE, checkNotNull(state.applySearch("absent", 0, 0)).action)
        assertNull(state.applySearch(" absent ", 0, 0))
        val clear = checkNotNull(state.applySearch(" ", 0, 0))
        assertEquals(ReaderScrollAction.KEEP_ANCHOR, clear.action)
        assertEquals(3, clear.anchorPosition)
        assertEquals(-123, clear.anchorOffsetTop)
        assertSame(rows, clear.shown)

        // A new search session must capture its own viewport.
        state.applySearch("missing", 1, -17)
        val secondClear = checkNotNull(state.applySearch("", 0, 0))
        assertEquals(1, secondClear.anchorPosition)
        assertEquals(-17, secondClear.anchorOffsetTop)
    }

    @Test fun emptySearchRestoresStableIdentityAfterHistoryInsertionAndRewrite() {
        val rows = List(4) { NativeChatRow(false, "Agent", "same", anchorId = it + 10) }
        val state = NativeChatReaderState(rows, "live")
        state.onUserScroll(atBottom = false)
        state.applySearch("missing", 2, -81)
        val next = listOf(NativeChatRow(false, "Agent", "same", anchorId = 1)) +
            rows.map { if (it.anchorId == 12) it.copy(text = "rewritten") else it.copy() }
        state.applyRender(next, "history", 0, 0, changedFrom = 0)
        val clear = checkNotNull(state.applySearch("", 0, 0))
        assertEquals(ReaderScrollAction.KEEP_ANCHOR, clear.action)
        assertEquals(3, clear.anchorPosition)
        assertEquals(12, clear.shown[clear.anchorPosition].anchorId)
        assertEquals(-81, clear.anchorOffsetTop)
    }

    @Test fun pendingSearchAndHistoryRevisionCaptureTheViewportActuallyOnScreen() {
        val rows = List(4) { NativeChatRow(false, "Agent", "row $it", anchorId = it + 10) }
        val state = NativeChatReaderState(rows, "live")
        state.onUserScroll(atBottom = false)
        val next = listOf(NativeChatRow(true, "You", "history", anchorId = 1)) + rows.map { it.copy() }
        state.applyRender(next, "history", 2, -45, changedFrom = 0, nextQuery = "missing")
        // Clear may itself arrive with another revision before the debounce runs.
        val newer = listOf(NativeChatRow(true, "You", "earlier", anchorId = 2)) + next
        val clear = state.applyRender(newer, "more history", 0, 0, changedFrom = 0, nextQuery = "")
        assertEquals(ReaderScrollAction.KEEP_ANCHOR, clear.action)
        assertEquals(4, clear.anchorPosition)
        assertEquals(12, clear.shown[clear.anchorPosition].anchorId)
        assertEquals(-45, clear.anchorOffsetTop)
    }

    @Test fun clearingAfterHitsDisappearUsesOriginalViewport() {
        val rows = List(5) { NativeChatRow(false, "Agent", "row $it", anchorId = it + 1) }
        val state = NativeChatReaderState(rows, "live")
        state.onUserScroll(atBottom = false)
        state.applySearch("row", 3, -70)
        state.applySearch("missing", 1, -20)
        val clear = checkNotNull(state.applySearch("", 0, 0))
        assertEquals(3, clear.anchorPosition)
        assertEquals(-70, clear.anchorOffsetTop)

        state.applySearch("row 0", 4, -60)
        state.applyRender(rows.drop(1), "removed hit", 0, -12, changedFrom = 0)
        assertTrue(state.shown.isEmpty())
        val removedHitClear = checkNotNull(state.applySearch("", 0, 0))
        assertEquals(3, removedHitClear.anchorPosition)
        assertEquals(-60, removedHitClear.anchorOffsetTop)
    }

    @Test fun clearingWithHitsKeepsSearchViewportRatherThanOriginalViewport() {
        val rows = List(5) { NativeChatRow(false, "Agent", "row $it", anchorId = it + 1) }
        val state = NativeChatReaderState(rows, "live")
        state.onUserScroll(atBottom = false)
        state.applySearch("missing", 4, -70)
        state.applySearch("row 1", 0, 0)
        val clear = checkNotNull(state.applySearch("", 0, -19))
        assertEquals(ReaderScrollAction.KEEP_ANCHOR, clear.action)
        assertEquals(1, clear.anchorPosition)
        assertEquals(-19, clear.anchorOffsetTop)
    }

    @Test fun missingSearchOriginFallsBackWithinBoundsWithoutStalePixelOffset() {
        val rows = List(5) { NativeChatRow(false, "Agent", "same", anchorId = it + 1) }
        for (remaining in listOf(rows.take(2), rows.take(4))) {
            val state = NativeChatReaderState(rows, "live")
            state.onUserScroll(atBottom = false)
            state.applySearch("missing", 3, -300)
            // Same text is not the same stable identity; never reuse its offset.
            val replacement = remaining.map { it.copy(anchorId = it.anchorId!! + 100) }
            state.applyRender(replacement, "trimmed", 0, 0, changedFrom = 0)
            val clear = checkNotNull(state.applySearch("", 0, 0))
            assertEquals(ReaderScrollAction.KEEP_ANCHOR, clear.action)
            assertEquals(minOf(3, replacement.lastIndex), clear.anchorPosition)
            assertEquals(0, clear.anchorOffsetTop)
        }
    }

    @Test fun emptyFeedAndInvalidPreSearchViewportClearSafely() {
        val row = NativeChatRow(false, "Agent", "row", anchorId = 1)
        for (first in listOf(-1, 1, Int.MAX_VALUE)) {
            val state = NativeChatReaderState(listOf(row), "live")
            state.onUserScroll(atBottom = false)
            state.applySearch("missing", first, -500)
            val clear = checkNotNull(state.applySearch("", 0, 0))
            assertEquals(ReaderScrollAction.KEEP_ANCHOR, clear.action)
            assertEquals(0, clear.anchorPosition)
            assertEquals(0, clear.anchorOffsetTop)
        }
        val state = NativeChatReaderState(listOf(row), "live")
        state.onUserScroll(atBottom = false)
        state.applySearch("missing", 0, -40)
        state.applyRender(emptyList(), "empty", 0, 0)
        assertEquals(ReaderScrollAction.NONE, checkNotNull(state.applySearch("", 0, 0)).action)
        // Clearing while empty must discard the old search session's viewport.
        state.applyRender(listOf(row), "restored", 0, 0)
        state.applySearch("missing", 0, -9)
        assertEquals(-9, checkNotNull(state.applySearch("", 0, 0)).anchorOffsetTop)
    }

    @Test fun clearingEmptySearchStillFollowsBottomWhenEnabled() {
        val rows = List(3) { NativeChatRow(false, "Agent", "row $it") }
        val state = NativeChatReaderState(rows, "live")
        state.applySearch("missing", 1, -50)
        state.onUserScroll(atBottom = false)
        state.applyRender(rows + rows.last().copy(text = "tail"), "live", 0, 0)
        assertEquals(ReaderScrollAction.BOTTOM, checkNotNull(state.applySearch("", 0, 0)).action)
        state.onUserScroll(atBottom = false)
        state.applySearch("missing", 1, -50)
        state.jumpToEnd()
        assertEquals(ReaderScrollAction.BOTTOM, checkNotNull(state.applySearch("", 0, 0)).action)
    }

    @Test fun slidingSearchKeepsTheSelectedDuplicateAndSkipsHiddenWindowChanges() {
        val hidden = reply + ("text" to "nothing")
        val hit = reply + ("text" to "hit")
        val head = reply + ("text" to "first hit")
        val initial = checkNotNull(parse(listOf(hidden, head, hit, hit)))
        val feed = NativeChatFeed(7, initial)
        val state = NativeChatReaderState(initial.rows, "live")
        state.applySearch("hit", 0, 0)
        fun update(revision: Int, vararg inserted: Map<String, Any>): ReaderRenderPlan {
            assertTrue(feed.update(mapOf("token" to 7, "revision" to revision, "subtitle" to "step $revision",
                "start" to 0, "delete" to feed.rows.size, "rows" to inserted.toList())))
            return state.applyRender(feed.rows, feed.subtitle, 1, -27, feed.changedFrom)
        }
        val selected = state.shown
        val unchanged = update(1, head, hit, hit, hidden)
        assertSame(selected, unchanged.shown)
        assertEquals("step 1", state.subtitle)
        val shifted = update(2, hit, hit, hidden, hit)
        assertEquals(ReaderScrollAction.KEEP_ANCHOR, shifted.action)
        assertEquals(0, shifted.anchorPosition)
        assertEquals(-27, shifted.anchorOffsetTop)
        assertSame(selected[1], shifted.shown[0])
        assertSame(selected[2], shifted.shown[1])
        assertSame(feed.rows.last(), shifted.shown[2])
        assertTrue(shifted.shown.none { it === selected[0] })

        state.applySearch("nothing", 0, 0)
        assertSame(feed.rows[2], state.shown.single())
        val cleared = checkNotNull(state.applySearch("", 0, 0))
        assertSame(feed.rows, cleared.shown)
    }

    @Test fun repeatedFullWindowSlidesMatchFreshSearchAfterEachRevision() {
        val initial = checkNotNull(parse(List(500) { reply + ("text" to "row $it") }))
        val feed = NativeChatFeed(3, initial)
        val state = NativeChatReaderState(initial.rows, "live")
        state.applySearch("hit", 0, 0)
        val random = kotlin.random.Random(82)
        repeat(100) { step ->
            val old = feed.rows
            val count = random.nextInt(1, 12)
            val rows = old.drop(count).map { reply + ("text" to it.text) } +
                List(count) { reply + ("text" to if (random.nextBoolean()) "hit" else "miss") }
            assertTrue(feed.update(mapOf("token" to 3, "revision" to step + 1, "subtitle" to "live",
                "start" to 0, "delete" to old.size, "rows" to rows)))
            state.applyRender(feed.rows, feed.subtitle, 0, -12, feed.changedFrom)
            val expected = NativeChatReaderState.filterRows(feed.rows, state.query)
            assertEquals(expected.size, state.shown.size)
            expected.indices.forEach { assertSame(expected[it], state.shown[it]) }
            assertEquals(rows.map { it["text"] }, feed.rows.map { it.text })
            val seen = java.util.IdentityHashMap<NativeChatRow, Boolean>()
            for (row in feed.rows) assertNull(seen.put(row, true))
            assertEquals(500, feed.rows.size)
        }
    }

    // A dropAndReplace slide drops the head and the old draft tail while the
    // middle row objects survive. The window is rebuilt directly so the test
    // does not depend on the new patch interface; changedFrom=0 marks the
    // whole front as changed, exactly as the feed reports for such a slide.
    @Test fun dropAndReplaceKeepsMiddleHitsIdentityAndAnchorWhileHeadAndDraftAreReplaced() {
        val headHit = NativeChatRow(false, "Codex", "hit middle")
        val headMiss = NativeChatRow(false, "Codex", "plain")
        val mid0 = NativeChatRow(false, "Codex", "hit middle")
        val mid1 = NativeChatRow(true, "You", "hit middle")
        val draft = NativeChatRow(false, "Codex", "hit draft")
        val previous = listOf(headHit, headMiss, mid0, mid1, draft)
        val replacement = NativeChatRow(false, "Codex", "hit draft grown")
        val appended = NativeChatRow(true, "You", "miss new")
        val next = listOf(mid0, mid1, replacement, appended)

        val state = NativeChatReaderState(previous, "live")
        state.applySearch("hit", 0, 0)
        assertEquals(listOf(headHit, mid0, mid1, draft), state.shown)

        val plan = state.applyRender(next, "slide", firstVisible = 2, firstTop = -42, changedFrom = 0)
        assertEquals(listOf(mid0, mid1, replacement), state.shown)
        assertSame(mid0, state.shown[0])
        assertSame(mid1, state.shown[1])
        assertSame(replacement, state.shown[2])
        assertTrue(state.shown.none { it === headHit || it === draft })
        assertEquals(ReaderScrollAction.KEEP_ANCHOR, plan.action)
        assertEquals(1, plan.anchorPosition)
        assertEquals(-42, plan.anchorOffsetTop)
        assertEquals("slide", state.subtitle)
    }

    @Test fun dropAndReplaceAnchorsDroppedHeadToEqualTextAndReplacedDraftToGrownPrefix() {
        val headHit = NativeChatRow(false, "Codex", "hit middle")
        val headMiss = NativeChatRow(false, "Codex", "plain")
        val mid0 = NativeChatRow(false, "Codex", "hit middle")
        val mid1 = NativeChatRow(true, "You", "hit middle")
        val draft = NativeChatRow(false, "Codex", "hit draft")
        val previous = listOf(headHit, headMiss, mid0, mid1, draft)
        val replacement = NativeChatRow(false, "Codex", "hit draft grown")
        val appended = NativeChatRow(true, "You", "miss new")
        val next = listOf(mid0, mid1, replacement, appended)

        val headState = NativeChatReaderState(previous, "live")
        headState.applySearch("hit", 0, 0)
        val headPlan = headState.applyRender(next, "live", firstVisible = 0, firstTop = -17, changedFrom = 0)
        assertEquals(ReaderScrollAction.KEEP_ANCHOR, headPlan.action)
        assertEquals(0, headPlan.anchorPosition)
        assertEquals(-17, headPlan.anchorOffsetTop)
        assertSame(mid0, headState.shown[0])

        val draftState = NativeChatReaderState(previous, "live")
        draftState.applySearch("hit", 0, 0)
        val draftPlan = draftState.applyRender(next, "live", firstVisible = 3, firstTop = -9, changedFrom = 0)
        assertEquals(ReaderScrollAction.KEEP_ANCHOR, draftPlan.action)
        assertEquals(2, draftPlan.anchorPosition)
        assertEquals(-9, draftPlan.anchorOffsetTop)
        assertSame(replacement, draftState.shown[2])
    }

    @Test fun dropAndReplaceDropsReplacedDraftHitAndAddsNewMatchingRows() {
        val headHit = NativeChatRow(false, "Codex", "hit head")
        val mid0 = NativeChatRow(false, "Codex", "hit middle")
        val draft = NativeChatRow(false, "Codex", "hit draft")
        val previous = listOf(headHit, mid0, draft)
        val replacement = NativeChatRow(false, "Codex", "draft finished")
        val appendedHit = NativeChatRow(true, "You", "hit new")
        val appendedMiss = NativeChatRow(false, "Codex", "miss new")
        val next = listOf(mid0, replacement, appendedHit, appendedMiss)

        val state = NativeChatReaderState(previous, "live")
        state.applySearch("hit", 0, 0)
        assertEquals(listOf(headHit, mid0, draft), state.shown)

        val plan = state.applyRender(next, "live", firstVisible = 0, firstTop = 0, changedFrom = 0)
        assertEquals(listOf(mid0, appendedHit), state.shown)
        assertSame(mid0, state.shown[0])
        assertSame(appendedHit, state.shown[1])
        assertTrue(state.shown.none { it === draft || it === headHit || it === replacement })
        assertEquals(ReaderScrollAction.KEEP_ANCHOR, plan.action)
        assertEquals(0, plan.anchorPosition)
        assertEquals(0, plan.anchorOffsetTop)
    }

    @Test fun dropAndReplaceReplacementWithEqualTextStillGetsFreshIdentity() {
        val headHit = NativeChatRow(false, "Codex", "hit head")
        val mid0 = NativeChatRow(false, "Codex", "hit middle")
        val draft = NativeChatRow(false, "Codex", "hit draft")
        val previous = listOf(headHit, mid0, draft)
        val replacement = draft.copy()
        val next = listOf(mid0, replacement)

        val state = NativeChatReaderState(previous, "live")
        state.applySearch("hit", 0, 0)
        state.applyRender(next, "live", firstVisible = 0, firstTop = 0, changedFrom = 0)
        assertEquals(listOf(mid0, replacement), state.shown)
        assertSame(mid0, state.shown[0])
        assertSame(replacement, state.shown[1])
        assertNotSame(draft, state.shown[1])
    }

    @Test fun dropAndReplaceWithoutSearchKeepsMiddleObjectsAndShiftsAnchor() {
        val head = NativeChatRow(false, "Codex", "head")
        val mid0 = NativeChatRow(false, "Codex", "middle")
        val mid1 = NativeChatRow(true, "You", "middle")
        val draft = NativeChatRow(false, "Codex", "draft")
        val previous = listOf(head, mid0, mid1, draft)
        val replacement = NativeChatRow(false, "Codex", "draft grown")
        val next = listOf(mid0, mid1, replacement)

        val state = NativeChatReaderState(previous, "live")
        state.onUserScroll(atBottom = false)
        val plan = state.applyRender(next, "live", firstVisible = 2, firstTop = -33, changedFrom = 0)
        assertEquals(listOf(mid0, mid1, replacement), state.shown)
        assertSame(mid0, state.shown[0])
        assertSame(mid1, state.shown[1])
        assertSame(replacement, state.shown[2])
        assertEquals(ReaderScrollAction.KEEP_ANCHOR, plan.action)
        assertEquals(1, plan.anchorPosition)
        assertEquals(-33, plan.anchorOffsetTop)
    }

    @Test fun appendCrossesOldNewTextBoundaryAndReplacesTheHitObject() {
        val head = NativeChatRow(false, "Codex", "prefix")
        val draft = NativeChatRow(false, "Codex", "hello")
        val state = NativeChatReaderState(listOf(head, draft), "live")
        state.applySearch("hello world", 0, 0)
        assertTrue(state.shown.isEmpty())

        // The appended suffix completes a term spanning the old/new text boundary.
        val grown = draft.copy(text = "hello world")
        state.applyRender(listOf(head, grown), "live", 0, 0, changedFrom = 1)
        assertSame(grown, state.shown.single())

        // A same-text rebuild must swap in the fresh object, not keep the old hit.
        val rebuilt = grown.copy()
        state.applyRender(listOf(head, rebuilt), "live", 0, 0, changedFrom = 1)
        assertSame(rebuilt, state.shown.single())
        assertNotSame(grown, state.shown.single())
    }

    @Test fun searchIgnoresCaseAndMatchesAuthorOnTheAppendedLastLine() {
        val head = NativeChatRow(true, "You", "question")
        val draft = NativeChatRow(false, "Codex", "Answer")
        val state = NativeChatReaderState(listOf(head, draft), "live")
        state.applySearch("answer", 0, 0)
        assertSame(draft, state.shown.single())
        state.applySearch("ANSWER", 0, 0)
        assertSame(draft, state.shown.single())

        // A rewrite removes the text hit but keeps a separately searchable author.
        val renamed = draft.copy(text = "plain")
        state.applyRender(listOf(head, renamed), "live", 0, 0, changedFrom = 1)
        assertTrue(state.shown.isEmpty())
        state.applySearch("codex", 0, 0)
        assertSame(renamed, state.shown.single())
        state.applySearch("nomatch", 0, 0)
        assertTrue(state.shown.isEmpty())
    }

    @Test fun unicodeTermMatchesAndSameTextRebuildSwapsTheHitObject() {
        val head = NativeChatRow(false, "Codex", "前言")
        val draft = NativeChatRow(false, "Codex", "🌱答案")
        val state = NativeChatReaderState(listOf(head, draft), "live")
        state.applySearch("🌱", 0, 0)
        assertSame(draft, state.shown.single())

        val grown = draft.copy(text = "🌱答案🌱")
        state.applyRender(listOf(head, grown), "live", 0, 0, changedFrom = 1)
        assertSame(grown, state.shown.single())

        val rebuilt = grown.copy()
        state.applyRender(listOf(head, rebuilt), "live", 0, 0, changedFrom = 1)
        assertSame(rebuilt, state.shown.single())
        assertNotSame(grown, state.shown.single())

        // Replacing the body can remove a hit.
        val cleared = rebuilt.copy(text = "答案")
        state.applyRender(listOf(head, cleared), "live", 0, 0, changedFrom = 1)
        assertTrue(state.shown.isEmpty())
    }

    @Test fun parsesOptionalPositiveIntAnchorIdAndRejectsInvalidValues() {
        assertNull(NativeChatRow(true, "You", "Hello").anchorId)
        assertNull(checkNotNull(NativeChatRow.parse(user)).anchorId)
        assertNull(checkNotNull(parse(listOf(user))).rows.single().anchorId)

        for (id in listOf(1, 42, Int.MAX_VALUE)) {
            assertEquals(id, checkNotNull(NativeChatRow.parse(user + ("anchorId" to id))).anchorId)
        }
        assertEquals(42, checkNotNull(parse(listOf(reply + ("anchorId" to 42)))).rows.single().anchorId)

        val withNull: Map<String, Any?> = linkedMapOf(
            "mine" to true,
            "author" to "You",
            "text" to "给 Codex 的问题",
            "anchorId" to null,
        )
        assertNull(NativeChatRow.parse(withNull))

        val invalidValues: List<Any> = listOf(
            0,
            -1,
            Int.MIN_VALUE,
            1L,
            Int.MAX_VALUE.toLong() + 1L,
            1.0,
            1.5,
            1f,
            "1",
            true,
            emptyList<Int>(),
        )
        for (invalid in invalidValues) {
            assertNull("Expected anchorId=$invalid to be rejected", NativeChatRow.parse(user + ("anchorId" to invalid)))
            assertNull("Expected payload with anchorId=$invalid to be rejected", parse(listOf(user + ("anchorId" to invalid))))
        }

        val labels = listOf(
            "title", "subtitle", "start", "end", "copy", "copied", "close", "search", "empty", "clear", "failed",
        ).associateWith { it }
        val colors = listOf("surface", "text", "muted", "mine", "mineText", "other").associateWith { 0xff123456L }
        assertNull(NativeChatPayload.parse(mapOf("rows" to listOf(withNull), "labels" to labels, "colors" to colors)))
    }

    @Test fun searchLocatesAnchoredRowAfterSameTextPrependAndBodyRewrite() {
        val hidden = NativeChatRow(false, "Codex", "unrelated", anchorId = 1)
        val target = NativeChatRow(false, "Codex", "same hit", anchorId = 10)
        val other = NativeChatRow(false, "Codex", "same hit", anchorId = 20)
        val state = NativeChatReaderState(listOf(hidden, target, other), "live")
        state.applySearch("hit", firstVisible = 0, firstTop = 0)
        assertEquals(listOf(target, other), state.shown)

        // Prepending a non-matching row and a same-text matching row with rebuilt
        // objects must follow anchorId instead of sticking to slot 0 or old text.
        val prependedMiss = NativeChatRow(true, "You", "noise", anchorId = 4)
        val prependedSame = NativeChatRow(false, "Codex", "same hit", anchorId = 5)
        val targetCopy = target.copy()
        val otherCopy = other.copy()
        val prependedPlan = state.applyRender(
            listOf(prependedMiss, prependedSame, targetCopy, otherCopy),
            "prepended",
            firstVisible = 0,
            firstTop = -24,
            changedFrom = 0,
        )
        assertEquals(listOf(prependedSame, targetCopy, otherCopy), state.shown)
        assertEquals(ReaderScrollAction.KEEP_ANCHOR, prependedPlan.action)
        assertEquals(1, prependedPlan.anchorPosition)
        assertEquals(-24, prependedPlan.anchorOffsetTop)
        assertEquals(10, state.shown[prependedPlan.anchorPosition].anchorId)
        assertSame(targetCopy, state.shown[prependedPlan.anchorPosition])

        // Rewriting the body without a shared prefix while a same-text row takes
        // the old slot must still anchor on the matching anchorId.
        val anotherSame = NativeChatRow(false, "Codex", "same hit", anchorId = 6)
        val rewrittenTarget = NativeChatRow(false, "Codex", "rewritten hit body", anchorId = 10)
        val rewrittenPlan = state.applyRender(
            listOf(prependedMiss, prependedSame, anotherSame, rewrittenTarget, otherCopy),
            "rewritten",
            firstVisible = 1,
            firstTop = -36,
            changedFrom = 0,
        )
        assertEquals(listOf(prependedSame, anotherSame, rewrittenTarget, otherCopy), state.shown)
        assertEquals(ReaderScrollAction.KEEP_ANCHOR, rewrittenPlan.action)
        assertEquals(2, rewrittenPlan.anchorPosition)
        assertEquals(-36, rewrittenPlan.anchorOffsetTop)
        assertEquals(10, state.shown[rewrittenPlan.anchorPosition].anchorId)
        assertSame(rewrittenTarget, state.shown[rewrittenPlan.anchorPosition])

        // Truncating the body and removing an earlier hit must shift cleanly to the new slot.
        val truncatedTarget = rewrittenTarget.copy(text = "hit")
        val truncatedPlan = state.applyRender(
            listOf(prependedMiss, prependedSame, truncatedTarget, otherCopy),
            "truncated",
            firstVisible = 2,
            firstTop = -12,
            changedFrom = 0,
        )
        assertEquals(listOf(prependedSame, truncatedTarget, otherCopy), state.shown)
        assertEquals(ReaderScrollAction.KEEP_ANCHOR, truncatedPlan.action)
        assertEquals(1, truncatedPlan.anchorPosition)
        assertEquals(-12, truncatedPlan.anchorOffsetTop)
        assertEquals(10, state.shown[truncatedPlan.anchorPosition].anchorId)
        assertSame(truncatedTarget, state.shown[truncatedPlan.anchorPosition])
    }

    @Test fun findAnchorIndexReturnsMinusOneWhenAnchoredTargetDisappears() {
        val target = NativeChatRow(false, "Codex", "same hit", anchorId = 10)
        val neighbor = NativeChatRow(true, "You", "other hit", anchorId = 20)
        val oldShown = listOf(target, neighbor)

        // Same text with a different anchorId must not be mistaken for the vanished target.
        val differentIdSameText = listOf(NativeChatRow(false, "Codex", "same hit", anchorId = 99), neighbor)
        assertEquals(-1, NativeChatReaderState.findAnchorIndex(oldShown, 0, differentIdSameText))

        // Prefix match with a different anchorId must not match either.
        val differentIdPrefix = listOf(NativeChatRow(false, "Codex", "same hit extended", anchorId = 99), neighbor)
        assertEquals(-1, NativeChatReaderState.findAnchorIndex(oldShown, 0, differentIdPrefix))

        // An unanchored row with equal text must not match an anchored target.
        val unanchoredSameText = listOf(NativeChatRow(false, "Codex", "same hit"), neighbor)
        assertEquals(-1, NativeChatReaderState.findAnchorIndex(oldShown, 0, unanchoredSameText))

        // Empty list and out-of-range anchor index return -1.
        assertEquals(-1, NativeChatReaderState.findAnchorIndex(oldShown, 0, emptyList()))
        assertEquals(-1, NativeChatReaderState.findAnchorIndex(oldShown, 5, differentIdSameText))

        // Same anchorId matches even when role, author, text, and position all changed.
        val relocated = listOf(
            NativeChatRow(false, "Codex", "same hit", anchorId = 99),
            NativeChatRow(true, "You", "completely different", anchorId = 10),
        )
        assertEquals(1, NativeChatReaderState.findAnchorIndex(oldShown, 0, relocated))

        // Unanchored legacy anchors keep exact-text matching.
        val legacyOld = listOf(NativeChatRow(false, "Codex", "same hit"))
        val legacyNew = listOf(NativeChatRow(false, "Codex", "same hit"))
        assertEquals(0, NativeChatReaderState.findAnchorIndex(legacyOld, 0, legacyNew))
    }
}

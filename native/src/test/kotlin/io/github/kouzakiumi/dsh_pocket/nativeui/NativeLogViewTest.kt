package io.github.kouzakiumi.dsh_pocket.nativeui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeLogViewTest {
    @Test fun stripsAnsiAndClassifiesRowsLikeFlutterLogView() {
        assertEquals("ok\nhere", NativeLogText.stripAnsi("\u001B[31mok\u001B[0m\nhere"))
        assertEquals(1, NativeLogText.kindOf("[dsh-app] ready"))
        assertEquals(2, NativeLogText.kindOf("Runtime ERROR: boom"))
        assertEquals(2, NativeLogText.kindOf("Fatal exception"))
        assertEquals(0, NativeLogText.kindOf("plain line"))
        val buffer = NativeLogBuffer()
        buffer.replace(listOf("\u001B[32mplain\u001B[0m", "[dsh-app] tick", "error happened"))
        assertEquals(listOf("plain", "[dsh-app] tick", "error happened"), buffer.allRows().map { it.text })
        assertEquals(listOf(0, 1, 2), buffer.allRows().map { it.kind })
    }

    @Test fun incrementalUpdateDropsFrontAndAppendsOnlyNewRows() {
        val buffer = NativeLogBuffer()
        buffer.replace((0 until 1000).map { "line $it" })
        assertEquals(1000, buffer.visibleCount)
        assertFalse(buffer.update(false, 0, emptyList()))
        assertTrue(buffer.update(false, 2, listOf("new 1", "new 2")))
        assertEquals(1000, buffer.visibleCount)
        assertEquals("line 2", buffer.rowAtVisible(0).text)
        assertEquals("line 999", buffer.rowAtVisible(997).text)
        assertEquals("new 2", buffer.rowAtVisible(999).text)
        // A pure front trim keeps the remaining suffix.
        assertTrue(buffer.update(false, 1, emptyList()))
        assertEquals(999, buffer.visibleCount)
        assertEquals("line 3", buffer.rowAtVisible(0).text)
        // Reset replaces everything in one update.
        assertTrue(buffer.update(true, 0, listOf("only")))
        assertEquals(1, buffer.visibleCount)
        assertEquals("only", buffer.copyText())
        assertTrue(buffer.update(false, 1, emptyList()))
        assertEquals(0, buffer.visibleCount)
        assertEquals("", buffer.copyText())
    }

    @Test fun filterMatchesStrippedCaseInsensitivelyAndCopyUsesVisibleRows() {
        val buffer = NativeLogBuffer()
        buffer.replace(listOf("\u001B[32mok\u001B[0m", "Error one", "[dsh-app] boot", "another ERROR"))
        assertTrue(buffer.setFilter("ERROR"))
        assertFalse(buffer.setFilter("error"))
        assertEquals(0, buffer.visibleBefore(1))
        assertEquals(1, buffer.visibleBefore(3))
        assertEquals(2, buffer.visibleCount)
        assertEquals("Error one", buffer.rowAtVisible(0).text)
        assertEquals("another ERROR", buffer.rowAtVisible(1).text)
        assertEquals("Error one\nanother ERROR", buffer.copyText())
        // Filtering survives incremental append and front trim.
        assertTrue(buffer.update(false, 1, listOf("new error")))
        assertEquals(3, buffer.visibleCount)
        assertEquals("Error one", buffer.rowAtVisible(0).text)
        assertEquals("another ERROR", buffer.rowAtVisible(1).text)
        assertEquals("new error", buffer.rowAtVisible(2).text)
        assertTrue(buffer.setFilter(null))
        assertEquals(4, buffer.visibleCount)
    }

    @Test fun filteredTailIgnoresInvisibleUpdatesAndOnlyDropsExpiredDuplicates() {
        val buffer = NativeLogBuffer()
        buffer.replace(listOf("discard", "hit", "hit", "unrelated"))
        buffer.setFilter("HIT")
        val second = buffer.rowAtVisible(1)
        assertFalse(buffer.update(false, 1, listOf("invisible")))
        assertEquals(1, buffer.visibleBefore(1))
        assertTrue(buffer.update(false, 1, listOf("new hit")))
        assertTrue(buffer.rowAtVisible(0) === second)
        assertEquals("hit\nnew hit", buffer.copyText())
        buffer.setFilter(null)
        assertEquals("hit\nunrelated\ninvisible\nnew hit", buffer.copyText())
    }

    @Test fun ringAndVisibleRowsMatchAFullScanAcrossFilterChanges() {
        val buffer = NativeLogBuffer()
        val random = kotlin.random.Random(99)
        val sample = listOf("line", "FATAL", "\u001B[31mError\u001B[0m", "line", "消息", "")
        val expected = mutableListOf<String>()
        var term = ""
        repeat(500) { step ->
            if (step % 31 == 0) {
                term = listOf("line", "error", "消息", "", "fAtAL").random(random)
                buffer.setFilter(term)
            }
            val reset = step % 117 == 0
            val drop = random.nextInt(-1, 6)
            val removed = drop.coerceIn(0, expected.size)
            val added = List(random.nextInt(0, 7)) { sample.random(random) }
            fun hit(text: String) = text.lowercase().contains(term.lowercase())
            assertEquals(expected.take(removed).count(::hit), buffer.visibleBefore(drop))
            if (reset) expected.clear() else expected.subList(0, removed).clear()
            expected.addAll(added.map(NativeLogText::stripAnsi))
            buffer.update(reset, drop, added)
            assertEquals(expected.size, buffer.size)
            assertEquals(expected.filter(::hit).joinToString("\n"), buffer.copyText())
        }
    }

    private fun viewport(
        first: Int,
        firstTop: Int = -12,
        visible: Int = 4,
        total: Int = 10,
        lastBottom: Int = 200,
        viewportBottom: Int = 200,
        laidOut: Boolean = true,
    ) = NativeLogViewport(
        firstVisiblePosition = first,
        firstChildTop = firstTop,
        lastVisiblePosition = first + visible - 1,
        visibleItemCount = visible,
        totalItemCount = total,
        lastChildBottom = lastBottom,
        viewportBottom = viewportBottom,
        laidOut = laidOut,
    )

    private fun scrollUpTo(state: NativeLogScrollState, visibleCount: Int, vp: NativeLogViewport) {
        assertEquals(NativeLogScrollCommand.Cancel, state.onScrollStateChanged(true, visibleCount, vp))
        state.onScroll(visibleCount, vp)
        assertEquals(NativeLogScrollCommand.None, state.onScrollStateChanged(false, visibleCount, vp))
        assertFalse(state.follow)
    }

    @Test fun consecutiveIncrementalTrimsShiftExistingAnchorInsteadOfRereadingStaleViewport() {
        val state = NativeLogScrollState()
        val stale = viewport(first = 5, firstTop = -12, visible = 3, total = 10, lastBottom = 260, viewportBottom = 200)
        scrollUpTo(state, visibleCount = 10, vp = stale)

        // First trim drops 2 visible rows above the anchor (5 -> 3).
        val cmd1 = state.onUpdate(filterChanged = false, reset = false, removedVisible = 2, visibleCount = 10, viewport = stale)
        assertTrue(cmd1 is NativeLogScrollCommand.Schedule)
        val ticket1 = (cmd1 as NativeLogScrollCommand.Schedule).ticket
        assertEquals(NativeLogScrollAction.Anchor(3, -12), state.pendingAction)

        // Second trim arrives before layout updates `stale`, dropping 3 more (3 -> 0).
        val cmd2 = state.onUpdate(filterChanged = false, reset = false, removedVisible = 3, visibleCount = 10, viewport = stale)
        assertTrue(cmd2 is NativeLogScrollCommand.Schedule)
        val ticket2 = (cmd2 as NativeLogScrollCommand.Schedule).ticket
        assertEquals(NativeLogScrollAction.Anchor(0, -12), state.pendingAction)
        assertEquals(null, state.consumePending(ticket1))

        // An append with no front trim keeps the pending anchor intact and reschedules.
        val cmd3 = state.onUpdate(filterChanged = false, reset = false, removedVisible = 0, visibleCount = 11, viewport = stale)
        assertTrue(cmd3 is NativeLogScrollCommand.Schedule)
        val ticket3 = (cmd3 as NativeLogScrollCommand.Schedule).ticket
        assertEquals(null, state.consumePending(ticket2))
        assertEquals(NativeLogScrollAction.Anchor(0, -12), state.consumePending(ticket3))
        assertEquals(null, state.consumePending(ticket3))

        // Trimming past the anchored row clamps to (0, 0) so row 0 is not clipped.
        val afterConsume = stale.copy(firstVisiblePosition = 2)
        val cmd4 = state.onUpdate(filterChanged = false, reset = false, removedVisible = 2, visibleCount = 9, viewport = afterConsume)
        val ticket4 = (cmd4 as NativeLogScrollCommand.Schedule).ticket
        assertEquals(NativeLogScrollAction.Anchor(0, -12), state.pendingAction)
        val cmd5 = state.onUpdate(filterChanged = false, reset = false, removedVisible = 6, visibleCount = 9, viewport = stale)
        val ticket5 = (cmd5 as NativeLogScrollCommand.Schedule).ticket
        assertEquals(null, state.consumePending(ticket4))
        assertEquals(NativeLogScrollAction.Anchor(0, 0), state.consumePending(ticket5))
    }

    @Test fun filterAndResetSupersedeQueuedAnchorAndPreserveTopAcrossFollowupUpdates() {
        val state = NativeLogScrollState()
        val mid = viewport(first = 6, firstTop = -8, visible = 3, total = 10, lastBottom = 250, viewportBottom = 200)
        scrollUpTo(state, visibleCount = 10, vp = mid)

        val anchorCmd = state.onUpdate(filterChanged = false, reset = false, removedVisible = 2, visibleCount = 10, viewport = mid)
        val anchorTicket = (anchorCmd as NativeLogScrollCommand.Schedule).ticket

        // Filter change supersedes the queued anchor with ToTop.
        val filterCmd = state.onUpdate(filterChanged = true, reset = false, removedVisible = 0, visibleCount = 4, viewport = NativeLogViewport.EMPTY)
        val filterTicket = (filterCmd as NativeLogScrollCommand.Schedule).ticket
        assertEquals(null, state.consumePending(anchorTicket))
        assertEquals(NativeLogScrollAction.ToTop, state.pendingAction)

        // Incremental update before ToTop executes must keep ToTop, not capture stale viewport 6.
        val followUpCmd = state.onUpdate(filterChanged = false, reset = false, removedVisible = 1, visibleCount = 4, viewport = mid)
        val followUpTicket = (followUpCmd as NativeLogScrollCommand.Schedule).ticket
        assertEquals(null, state.consumePending(filterTicket))
        assertEquals(NativeLogScrollAction.ToTop, state.consumePending(followUpTicket))

        // Filter returning zero visible rows cancels pending scroll without flipping follow on.
        val anchorCmd2 = state.onUpdate(filterChanged = false, reset = false, removedVisible = 1, visibleCount = 4, viewport = mid)
        val anchorTicket2 = (anchorCmd2 as NativeLogScrollCommand.Schedule).ticket
        val emptyCmd = state.onUpdate(filterChanged = true, reset = false, removedVisible = 0, visibleCount = 0, viewport = NativeLogViewport.EMPTY)
        assertEquals(NativeLogScrollCommand.Cancel, emptyCmd)
        assertEquals(null, state.consumePending(anchorTicket2))
        assertFalse(state.follow)
    }

    @Test fun userScrollCancelsQueuedCallbacksAndDefersInGestureUpdatesUntilIdle() {
        val state = NativeLogScrollState()
        val bottom = viewport(first = 6, firstTop = 0, visible = 4, total = 10, lastBottom = 200, viewportBottom = 200)
        val mid = viewport(first = 2, firstTop = 0, visible = 4, total = 10, lastBottom = 260, viewportBottom = 200)

        // Initial load schedules ToBottom; starting a user drag cancels it immediately.
        val initCmd = state.onInitialLoad(10)
        val initTicket = (initCmd as NativeLogScrollCommand.Schedule).ticket
        assertEquals(NativeLogScrollCommand.Cancel, state.onScrollStateChanged(true, 10, bottom))
        assertEquals(null, state.consumePending(initTicket))

        // While dragging at the bottom, an append defers ToBottom instead of interrupting touch.
        assertEquals(
            NativeLogScrollCommand.Cancel,
            state.onUpdate(filterChanged = false, reset = false, removedVisible = 0, visibleCount = 11, viewport = bottom),
        )
        assertEquals(NativeLogScrollAction.ToBottom, state.pendingAction)
        // Transitioning TOUCH_SCROLL -> FLING does not drop the deferred gesture update.
        assertEquals(NativeLogScrollCommand.None, state.onScrollStateChanged(true, 11, bottom))
        assertEquals(NativeLogScrollAction.ToBottom, state.pendingAction)
        // Scrolling away from the bottom cancels deferred ToBottom and stops following.
        assertEquals(NativeLogScrollCommand.Cancel, state.onScroll(11, mid.copy(totalItemCount = 11)))
        assertFalse(state.follow)
        assertEquals(null, state.pendingAction)
        assertEquals(NativeLogScrollCommand.None, state.onScrollStateChanged(false, 11, mid.copy(totalItemCount = 11)))

        // A reset arriving during an active gesture is deferred until IDLE.
        assertEquals(NativeLogScrollCommand.Cancel, state.onScrollStateChanged(true, 11, mid.copy(totalItemCount = 11)))
        assertEquals(
            NativeLogScrollCommand.Cancel,
            state.onUpdate(filterChanged = false, reset = true, removedVisible = 0, visibleCount = 5, viewport = NativeLogViewport.EMPTY),
        )
        assertEquals(
            NativeLogScrollCommand.ApplyNow(NativeLogScrollAction.ToTop),
            state.onScrollStateChanged(false, 5, viewport(first = 1, visible = 4, total = 5, lastBottom = 200)),
        )
        assertFalse(state.follow)
    }

    @Test fun staleEmptyAndUnlaidOutViewportsNeverFlipFollowBackOn() {
        val state = NativeLogScrollState()
        val mid = viewport(first = 2, firstTop = 0, visible = 4, total = 10, lastBottom = 260, viewportBottom = 200)
        scrollUpTo(state, visibleCount = 10, vp = mid)

        // Empty list, not laid out, zero height, stale totalItemCount, and out-of-range lastVisiblePosition.
        assertEquals(null, state.isAtBottom(visibleCount = 0, viewport = mid))
        assertEquals(null, state.isAtBottom(visibleCount = 10, viewport = mid.copy(laidOut = false)))
        assertEquals(null, state.isAtBottom(visibleCount = 10, viewport = mid.copy(viewportBottom = 0)))
        assertEquals(null, state.isAtBottom(visibleCount = 10, viewport = mid.copy(totalItemCount = 12, lastVisiblePosition = 9)))
        assertEquals(null, state.isAtBottom(visibleCount = 5, viewport = viewport(first = 2, visible = 4, total = 5, lastBottom = 180)))

        state.onScrollStateChanged(false, visibleCount = 0, viewport = NativeLogViewport.EMPTY)
        assertFalse(state.follow)
        state.onScrollStateChanged(false, visibleCount = 10, viewport = mid.copy(laidOut = false))
        assertFalse(state.follow)

        // Invisible trim while unlaid out schedules nothing.
        assertEquals(
            NativeLogScrollCommand.None,
            state.onUpdate(filterChanged = false, reset = false, removedVisible = 2, visibleCount = 10, viewport = mid.copy(laidOut = false)),
        )

        // Invisible drop (removedVisible == 0) with no pending anchor schedules nothing.
        assertEquals(
            NativeLogScrollCommand.None,
            state.onUpdate(filterChanged = false, reset = false, removedVisible = 0, visibleCount = 10, viewport = mid),
        )

        // Reaching bottom with a valid, synced viewport re-enables following.
        val bottom = viewport(first = 6, firstTop = 0, visible = 4, total = 10, lastBottom = 200, viewportBottom = 200)
        assertEquals(NativeLogScrollCommand.Cancel, state.onScrollStateChanged(true, 10, bottom))
        assertEquals(NativeLogScrollCommand.None, state.onScroll(10, bottom))
        assertTrue(state.follow)
    }

    @Test fun bufferAndScrollStatePreserveAnchorAcrossMixedFilteredRingTrimsAndDispose() {
        val buffer = NativeLogBuffer()
        val state = NativeLogScrollState()
        buffer.replace(listOf("err 0", "skip 1", "err 2", "skip 3", "err 4", "err 5", "skip 6"))
        assertTrue(buffer.setFilter("err"))
        assertEquals(4, buffer.visibleCount)

        // User scrolls up to view "err 2" (index 1, top -6).
        val stale = viewport(first = 1, firstTop = -6, visible = 2, total = 4, lastBottom = 260, viewportBottom = 200)
        scrollUpTo(state, visibleCount = buffer.visibleCount, vp = stale)

        // Update 1 drops "err 0" (visible match -> removed 1) and appends "err 7".
        val removed1 = buffer.visibleBefore(1)
        assertEquals(1, removed1)
        assertTrue(buffer.update(false, 1, listOf("err 7")))
        val cmd1 = state.onUpdate(false, false, removed1, buffer.visibleCount, stale)
        val ticket1 = (cmd1 as NativeLogScrollCommand.Schedule).ticket
        assertEquals(NativeLogScrollAction.Anchor(0, -6), state.pendingAction)
        assertEquals("err 2", buffer.rowAtVisible(0).text)

        // Update 2 drops "skip 1" (invisible -> removed 0) and appends "err 8".
        val removed2 = buffer.visibleBefore(1)
        assertEquals(0, removed2)
        assertTrue(buffer.update(false, 1, listOf("err 8")))
        val cmd2 = state.onUpdate(false, false, removed2, buffer.visibleCount, stale)
        val ticket2 = (cmd2 as NativeLogScrollCommand.Schedule).ticket
        assertEquals(null, state.consumePending(ticket1))
        assertEquals(NativeLogScrollAction.Anchor(0, -6), state.consumePending(ticket2))

        // Dispose cancels queued work and turns future calls into no-ops.
        val cmd3 = state.onUpdate(filterChanged = true, reset = false, removedVisible = 0, visibleCount = buffer.visibleCount, viewport = stale)
        val ticket3 = (cmd3 as NativeLogScrollCommand.Schedule).ticket
        assertEquals(NativeLogScrollCommand.Cancel, state.dispose())
        assertEquals(null, state.consumePending(ticket3))
        assertEquals(NativeLogScrollCommand.None, state.onInitialLoad(buffer.visibleCount))
        assertEquals(
            NativeLogScrollCommand.Cancel,
            state.onUpdate(filterChanged = false, reset = true, removedVisible = 0, visibleCount = 1, viewport = stale),
        )
    }
}

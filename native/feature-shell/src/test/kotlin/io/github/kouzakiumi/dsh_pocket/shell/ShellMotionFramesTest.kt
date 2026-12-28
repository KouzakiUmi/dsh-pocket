package io.github.kouzakiumi.dsh_pocket.shell

import org.junit.Assert.*
import org.junit.Test

class ShellMotionFramesTest {
    @Test fun automaticModeRequiresTwoConsecutiveShortGapsAndNeverRenewsForAnIdleCursor() {
        val frames = ShellMotionFrames()
        assertTrue(frames.update(resumed = true, focused = true))
        assertFalse(frames.draw(0))
        assertFalse(frames.draw(45))
        assertTrue(frames.draw(90))
        assertTrue(frames.draw(106))
        assertFalse(frames.draw(152))
        assertFalse(frames.draw(202))
        assertFalse(frames.draw(702))
        assertFalse(frames.draw(1202))
        assertEquals(700L, ShellMotionFrames.IDLE_MS)
    }

    @Test fun swipeHomeStopsSamplingOnFocusLossBeforePauseAndCancelledSwipeStartsFresh() {
        val frames = ShellMotionFrames()
        assertFalse(frames.update(true, false))
        assertTrue(frames.update(true, true))
        assertFalse(frames.update(true, true))
        frames.draw(100); frames.draw(116)
        assertTrue(frames.draw(132))
        assertTrue(frames.update(true, false))
        assertFalse(frames.active)
        repeat(80) { assertFalse(frames.draw(148 + 16L * it)) }
        assertTrue(frames.update(true, true))
        assertFalse(frames.draw(1500))
        assertFalse(frames.draw(1516))
        assertTrue(frames.draw(1532))
    }

    @Test fun focusReturningBeforeResumeDoesNotReenableWindowUpdates() {
        val frames = ShellMotionFrames()
        frames.update(true, true)
        assertTrue(frames.update(false, true))
        assertFalse(frames.update(false, false))
        assertFalse(frames.update(false, true))
        assertFalse(frames.active)
        assertTrue(frames.update(true, true))
        assertTrue(frames.active)
    }

    @Test fun aQueuedVoteOrReleaseCannotRelayoutTheWindowOnTheWayHome() {
        val frames = ShellMotionFrames()
        frames.update(true, true)
        assertTrue(frames.canChangeWindow(attached = true, focused = true))
        // Focus or attachment may already be lost before the lifecycle/focus listener runs.
        assertFalse(frames.canChangeWindow(attached = false, focused = true))
        assertFalse(frames.canChangeWindow(attached = true, focused = false))
        frames.update(false, true) // pause while the outgoing decor still reports focus
        assertFalse(frames.canChangeWindow(attached = true, focused = true))
        frames.update(false, false) // stop, disposal and a repeated late release
        assertFalse(frames.canChangeWindow(attached = true, focused = true))
        frames.update(true, false)
        assertFalse(frames.canChangeWindow(attached = true, focused = true))
        frames.update(true, true)
        assertTrue(frames.canChangeWindow(attached = true, focused = true))
    }
}

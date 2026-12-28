package io.github.kouzakiumi.dsh_pocket.shell

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OptimisticSwitchTest {
    @Test fun firstTapDisplaysImmediatelyBeforePersistenceCompletes() {
        val s = OptimisticSwitch(false)
        val start = s.userToggle(true, saving = false)
        assertEquals(true, start)
        assertEquals(true, s.displayed)
        // Recomposition with stale persisted value while write is running keeps optimistic display.
        assertNull(s.settled(persisted = false, saving = true))
        assertEquals(true, s.displayed)
        // Persisted value catches up; nothing left to write.
        assertNull(s.settled(persisted = true, saving = false))
        assertEquals(true, s.displayed)
    }

    @Test fun rapidSecondTapDuringInFlightWriteIsCoalescedNotDropped() {
        val s = OptimisticSwitch(false)
        assertEquals(true, s.userToggle(true, saving = false))
        assertNull(s.userToggle(false, saving = true))
        assertEquals(false, s.displayed)
        // While first write runs, display stays on latest tap.
        assertNull(s.settled(persisted = false, saving = true))
        assertEquals(false, s.displayed)
        // First write finishes with first value; second value is flushed next.
        assertEquals(false, s.settled(persisted = true, saving = false))
        assertEquals(false, s.displayed)
        // Second write publishes value and settles cleanly.
        assertNull(s.settled(persisted = false, saving = false))
        assertEquals(false, s.displayed)
    }

    @Test fun threeRapidTogglesCoalesceMiddleWriteAndEndAtLatestTap() {
        val s = OptimisticSwitch(false)
        s.userToggle(true, saving = false)
        s.userToggle(false, saving = true)
        s.userToggle(true, saving = true)
        assertEquals(true, s.displayed)
        // Persisted result equals latest tap; no redundant follow-up write needed.
        assertNull(s.settled(persisted = true, saving = false))
        assertEquals(true, s.displayed)
    }

    @Test fun failedWriteRevertsToPersistedValueOnceWithoutLooping() {
        val s = OptimisticSwitch(false)
        assertEquals(true, s.userToggle(true, saving = false))
        // First write fails (persisted still false and saving finished).
        assertNull(s.settled(persisted = false, saving = false))
        assertEquals(false, s.displayed)
        // Subsequent idle notifications do not retrigger writes or flicker.
        assertNull(s.settled(persisted = false, saving = false))
        assertEquals(false, s.displayed)
    }

    @Test fun externalChangeWhileIdleUpdatesDisplayWithoutWriting() {
        val s = OptimisticSwitch(false)
        assertNull(s.settled(persisted = true, saving = false))
        assertEquals(true, s.displayed)
    }

    @Test fun tapDuringExternalWriteIsQueuedAndFlushedWhenThatWriteSettles() {
        val s = OptimisticSwitch(false)
        assertNull(s.userToggle(true, saving = true))
        assertEquals(true, s.displayed)
        // The unrelated write finishes without changing this preference.
        assertEquals(true, s.settled(persisted = false, saving = false))
        assertNull(s.settled(persisted = true, saving = false))
        assertEquals(true, s.displayed)
    }

    @Test fun failedWriteRetriesWhenALaterTapReaffirmsTheSameTarget() {
        val s = OptimisticSwitch(false)
        assertEquals(true, s.userToggle(true, saving = false))
        assertNull(s.userToggle(false, saving = true))
        assertNull(s.userToggle(true, saving = true))
        // The first write failed, but the person's latest tap still asks for true.
        assertEquals(true, s.settled(persisted = false, saving = false))
        assertNull(s.settled(persisted = true, saving = false))
        assertEquals(true, s.displayed)
    }
}

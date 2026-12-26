package io.github.kouzakiumi.dsh_pocket.core.platform.background

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkAccessRunTest {
    private val access = NetworkAccess()

    @Test fun stopRevokesTheWatchBeforeServiceTeardown() {
        assertNull(access.startWatch())
        assertTrue(access.setRun(7))
        val watch = checkNotNull(access.startWatch())
        access.onBlocked(watch, true, false, 100)
        assertTrue(access.setRun(null))
        assertFalse(access.isCurrent(watch))
        assertNull(access.onBlocked(watch, true, false, 200))
        assertNull(access.startWatch())
        assertEquals(NetworkAccess.Snapshot(null), access.snapshot())
    }

    @Test fun survivingServiceMustRegisterAgainEvenWhenTheSameEndpointRestarts() {
        access.setRun(7)
        val previous = checkNotNull(access.startWatch())
        access.onBlocked(previous, true, false, 100)
        val before = access.snapshot()
        assertTrue(access.setRun(8))
        assertEquals(NetworkAccess.Snapshot(8), access.snapshot())
        assertNull(access.onBlocked(previous, true, false, 150))
        val current = checkNotNull(access.startWatch())
        access.onBlocked(current, true, false, 200)
        assertFalse(access.reset(previous))
        assertNull(access.onBlocked(previous, false, true, 300))
        assertEquals(NetworkAccess.Snapshot(8, true, 200), access.snapshot())
        assertEquals(NetworkAccess.Snapshot(7, true, 100), before)
    }

    @Test fun liftingABlockAndRepeatingAStartKeepEvidenceOnlyForThisRun() {
        access.setRun(7)
        val watch = checkNotNull(access.startWatch())
        access.onBlocked(watch, true, false, 100)
        access.onBlocked(watch, false, true, 200)
        assertFalse(access.setRun(7))
        assertTrue(access.isCurrent(watch))
        assertEquals(NetworkAccess.Snapshot(7, false, 100), access.snapshot())
        access.setRun(8)
        assertEquals(NetworkAccess.Snapshot(8), access.snapshot())
    }

    @Test fun failedRegistrationAfterAnImmediateCallbackClearsEvidenceButKeepsTheRun() {
        access.setRun(7)
        val failed = checkNotNull(access.startWatch())
        access.onBlocked(failed, true, false, 100)
        assertTrue(access.reset(failed))
        assertFalse(access.reset(failed))
        assertNull(access.onBlocked(failed, true, false, 200))
        assertEquals(NetworkAccess.Snapshot(7), access.snapshot())
        val retry = checkNotNull(access.startWatch())
        assertTrue(access.isCurrent(retry))
    }
}

package io.github.kouzakiumi.dsh_pocket.core.platform.background

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class BackgroundWorkPolicyTest {
    private class FakeClockScheduler {
        var acquires = 0
        var releases = 0
        var acquireResult = true
        var pendingDelayMs: Long? = null
        var pendingTask: Runnable? = null
        var schedules = 0
        var cancels = 0
        var throwOnNextSchedule: RuntimeException? = null

        fun gate(graceMs: Long = BackgroundWorkPolicy.IDLE_WAKELOCK_GRACE_MS) = DemandWakeLock(
            idleGraceMs = graceMs,
            acquire = {
                acquires++
                acquireResult
            },
            release = { releases++ },
            schedule = { delay, task ->
                throwOnNextSchedule?.let { error ->
                    throwOnNextSchedule = null
                    throw error
                }
                schedules++
                pendingDelayMs = delay
                pendingTask = task
            },
            cancel = { task ->
                cancels++
                if (pendingTask === task) {
                    pendingTask = null
                    pendingDelayMs = null
                }
            },
        )

        fun firePending() {
            val task = pendingTask ?: return
            pendingTask = null
            pendingDelayMs = null
            task.run()
        }
    }

    @Test fun idleNeverAcquiresAndActiveAcquiresOnce() {
        val fake = FakeClockScheduler()
        val gate = fake.gate()

        gate.update(false)
        assertFalse(gate.isHeld)
        assertEquals(0, fake.acquires)

        gate.update(true)
        gate.update(true)
        assertTrue(gate.isHeld)
        assertFalse(gate.isGracePending)
        assertEquals(1, fake.acquires)
        assertEquals(0, fake.releases)
    }

    @Test fun idleGraceDelaysReleaseAndNewWorkCancelsGrace() {
        val fake = FakeClockScheduler()
        val gate = fake.gate(graceMs = 8_000L)

        gate.update(true)
        gate.update(false)
        assertTrue(gate.isHeld)
        assertTrue(gate.isGracePending)
        assertEquals(8_000L, fake.pendingDelayMs)
        assertEquals(1, fake.schedules)
        assertEquals(0, fake.releases)

        gate.update(false)
        assertEquals(1, fake.schedules)

        gate.update(true)
        assertTrue(gate.isHeld)
        assertFalse(gate.isGracePending)
        assertEquals(1, fake.acquires)
        assertEquals(1, fake.cancels)
        assertNull(fake.pendingTask)

        gate.update(false)
        assertEquals(2, fake.schedules)
        fake.firePending()
        assertFalse(gate.isHeld)
        assertFalse(gate.isGracePending)
        assertEquals(1, fake.releases)
    }

    @Test fun staleCancelledTaskFromEarlierRoundCannotPrematurelyReleaseNewRound() {
        val fake = FakeClockScheduler()
        val gate = fake.gate(graceMs = 8_000L)

        gate.update(true)
        gate.update(false)
        val round1Task = checkNotNull(fake.pendingTask)

        // New work cancels round 1's timer; becoming idle again starts round 2's grace window.
        gate.update(true)
        gate.update(false)
        val round2Task = checkNotNull(fake.pendingTask)
        assertNotSame(round1Task, round2Task)

        // If round 1's callback fires late while round 2 is idle waiting for grace, round 2 stays held.
        round1Task.run()
        assertTrue(gate.isHeld)
        assertTrue(gate.isGracePending)
        assertEquals(0, fake.releases)

        // Only round 2's own timer may release the lock.
        round2Task.run()
        assertFalse(gate.isHeld)
        assertFalse(gate.isGracePending)
        assertEquals(1, fake.releases)
    }

    @Test fun staleTaskAfterReleaseNowAndRestartCannotReleaseNewRound() {
        val fake = FakeClockScheduler()
        val gate = fake.gate(graceMs = 8_000L)

        gate.update(true)
        gate.update(false)
        val round1Task = checkNotNull(fake.pendingTask)

        gate.releaseNow()
        assertFalse(gate.isHeld)
        assertEquals(1, fake.releases)

        gate.update(true)
        gate.update(false)
        val round2Task = checkNotNull(fake.pendingTask)
        assertNotSame(round1Task, round2Task)

        round1Task.run()
        assertTrue(gate.isHeld)
        assertTrue(gate.isGracePending)
        assertEquals(1, fake.releases)

        round2Task.run()
        assertFalse(gate.isHeld)
        assertFalse(gate.isGracePending)
        assertEquals(2, fake.releases)
    }

    @Test fun duplicateRunOfExpiredTaskCannotReleaseNewRound() {
        val fake = FakeClockScheduler()
        val gate = fake.gate(graceMs = 8_000L)

        gate.update(true)
        gate.update(false)
        val round1Task = checkNotNull(fake.pendingTask)
        fake.firePending()
        assertFalse(gate.isHeld)
        assertEquals(1, fake.releases)

        gate.update(true)
        gate.update(false)
        val round2Task = checkNotNull(fake.pendingTask)

        round1Task.run()
        assertTrue(gate.isHeld)
        assertTrue(gate.isGracePending)
        assertEquals(1, fake.releases)

        round2Task.run()
        assertFalse(gate.isHeld)
        assertEquals(2, fake.releases)
    }

    @Test fun releaseNowReleasesImmediatelyAndCancelsGrace() {
        val fake = FakeClockScheduler()
        val gate = fake.gate(graceMs = 8_000L)

        gate.update(true)
        gate.update(false)
        val staleTask = checkNotNull(fake.pendingTask)

        gate.releaseNow()
        assertFalse(gate.isHeld)
        assertFalse(gate.isGracePending)
        assertEquals(1, fake.releases)
        assertEquals(1, fake.cancels)

        staleTask.run()
        assertEquals(1, fake.releases)
    }

    @Test fun nonPositiveGraceReleasesImmediatelyWithoutScheduling() {
        for (grace in listOf(0L, -1L)) {
            val fake = FakeClockScheduler()
            val gate = fake.gate(graceMs = grace)

            gate.update(true)
            assertTrue(gate.isHeld)
            gate.update(false)
            assertFalse(gate.isHeld)
            assertFalse(gate.isGracePending)
            assertEquals(0, fake.schedules)
            assertEquals(1, fake.releases)
        }
    }

    @Test fun failedAcquireLeavesGateUnheldAndDoesNotSchedule() {
        val fake = FakeClockScheduler().apply { acquireResult = false }
        val gate = fake.gate()

        gate.update(true)
        gate.update(false)
        assertFalse(gate.isHeld)
        assertFalse(gate.isGracePending)
        assertEquals(1, fake.acquires)
        assertEquals(0, fake.schedules)
        gate.releaseNow()
        assertEquals(0, fake.releases)
    }

    @Test fun schedulerFailureClearsPendingStateAndAllowsRetry() {
        val fake = FakeClockScheduler().apply {
            throwOnNextSchedule = IllegalStateException("looper unavailable")
        }
        val gate = fake.gate(graceMs = 8_000L)

        gate.update(true)
        try {
            gate.update(false)
            fail("Expected scheduler failure")
        } catch (_: IllegalStateException) {
            // Expected
        }
        assertTrue(gate.isHeld)
        assertFalse(gate.isGracePending)

        gate.update(false)
        assertTrue(gate.isGracePending)
        fake.firePending()
        assertFalse(gate.isHeld)
        assertEquals(1, fake.releases)
    }

    @Test fun localAndRemoteWakeLockPoliciesRespectWorkSignalsAndForegroundLimits() {
        assertEquals(8_000L, BackgroundWorkPolicy.IDLE_WAKELOCK_GRACE_MS)

        assertFalse(
            BackgroundWorkPolicy.localNeedsWakeLock(
                installing = false,
                starting = false,
                turnRunning = false,
                phoneTaskActive = false,
                voiceDownloadActive = false,
                protectionEnabled = false,
            ),
        )
        assertTrue(BackgroundWorkPolicy.localNeedsWakeLock(true, false, false, false, false))
        assertTrue(BackgroundWorkPolicy.localNeedsWakeLock(false, true, false, false, false))
        assertTrue(BackgroundWorkPolicy.localNeedsWakeLock(false, false, true, false, false))
        assertTrue(BackgroundWorkPolicy.localNeedsWakeLock(false, false, false, true, false))
        assertTrue(BackgroundWorkPolicy.localNeedsWakeLock(false, false, false, false, true))
        assertTrue(BackgroundWorkPolicy.localNeedsWakeLock(false, false, false, false, false, protectionEnabled = true))

        assertFalse(BackgroundWorkPolicy.remoteNeedsWakeLock(true, false, false, false))
        assertTrue(BackgroundWorkPolicy.remoteNeedsWakeLock(true, true, false, false))
        assertTrue(BackgroundWorkPolicy.remoteNeedsWakeLock(true, false, true, false))
        assertTrue(BackgroundWorkPolicy.remoteNeedsWakeLock(true, false, false, true))
        assertFalse(BackgroundWorkPolicy.remoteNeedsWakeLock(false, true, true, true))
    }
}

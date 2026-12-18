package io.github.kouzakiumi.dsh_pocket.runtime

import org.junit.Assert.*
import org.junit.Test

class NativeStartupReadinessTest {
    private val ms = 1_000_000L

    @Test fun tokenParsingRedactionAddressAndMessagesKeepTheirOriginalRules() {
        assertNull(NativeStartupReadiness.tokenFromLine("no url here"))
        assertNull(NativeStartupReadiness.tokenFromLine("http://127.0.0.1:3080/?notoken=abc"))
        assertEquals("abc_-.~%", NativeStartupReadiness.tokenFromLine(
            "listening at http://127.0.0.1:3080/?x=1&token=abc_-.~%&other=2"))
        assertEquals("second", NativeStartupReadiness.tokenFromLine(
            "first https://example.test/p#token=second then tail"))
        assertFalse(NativeStartupReadiness.redactToken(
            "DSH ready at http://127.0.0.1:3080/?token=sensitive&x=1").contains("sensitive"))
        assertEquals("DSH ready at http://127.0.0.1:3080/?token=***&x=1",
            NativeStartupReadiness.redactToken("DSH ready at http://127.0.0.1:3080/?token=sensitive&x=1"))
        assertEquals("http://127.0.0.1:3080", NativeStartupReadiness.baseUrl(3080))
        assertEquals(180_000L, NativeStartupReadiness.TOKEN_TIMEOUT_MS)
        assertEquals(90_000L, NativeStartupReadiness.READY_TIMEOUT_MS)
        assertEquals(90_000L * 1_000_000L, NativeStartupReadiness.READY_TIMEOUT_NANOS)
        assertEquals("no startup token received within 180s", NativeStartupReadiness.tokenTimeoutMessage())
        assertEquals("token seen but port 3080 never accepted connections",
            NativeStartupReadiness.portTimeoutMessage(3080))
    }

    @Test fun probeBackoffFollowsOriginalScheduleAndUsesMonotonicTime() {
        val probe = NativeStartupReadiness.Probe()
        val start = 123_456_789_000_000L // arbitrary monotonic origin, not a wall-clock value
        probe.start(start)
        assertEquals(NativeStartupReadiness.Decision(NativeStartupReadiness.ProbeAction.PROBE),
            probe.poll(start, current = true))

        var now = start + 3 * ms
        var decision = probe.afterProbe(now, connected = false, current = true)
        assertEquals(NativeStartupReadiness.ProbeAction.WAIT, decision.action)
        assertEquals(20L, decision.waitMs)
        assertEquals(1, probe.probes)
        assertEquals(NativeStartupReadiness.Decision(NativeStartupReadiness.ProbeAction.WAIT, 1L),
            probe.poll(now + 19 * ms, current = true))
        assertEquals(NativeStartupReadiness.ProbeAction.PROBE, probe.poll(now + 20 * ms, current = true).action)

        now += 20 * ms
        decision = probe.afterProbe(now, connected = false, current = true)
        assertEquals(50L, decision.waitMs)
        assertEquals(NativeStartupReadiness.ProbeAction.WAIT, probe.poll(now + 49 * ms, current = true).action)
        assertEquals(NativeStartupReadiness.ProbeAction.PROBE, probe.poll(now + 50 * ms, current = true).action)

        now += 50 * ms
        decision = probe.afterProbe(now, connected = false, current = true)
        assertEquals(100L, decision.waitMs)
        now += 100 * ms
        decision = probe.afterProbe(now, connected = false, current = true)
        assertEquals(250L, decision.waitMs)
        now += 250 * ms
        decision = probe.afterProbe(now, connected = false, current = true)
        assertEquals(250L, decision.waitMs)
        assertEquals(5, probe.probes)

        // Waiting never issues a probe, and a connected probe is the only READY transition.
        val waiting = NativeStartupReadiness.Probe()
        waiting.start(start)
        val first = waiting.poll(start + ms, current = true)
        assertEquals(NativeStartupReadiness.ProbeAction.PROBE, first.action)
        assertEquals(NativeStartupReadiness.ProbeAction.READY,
            waiting.afterProbe(start + 2 * ms, connected = true, current = true).action)
        assertEquals(1, waiting.probes)
    }

    @Test fun deadlineCapsWaitTimeAndNeverAllowsLaterProbes() {
        val probe = NativeStartupReadiness.Probe()
        val start = 900_000_000_000L
        probe.start(start)
        val nearDeadline = start + 89_990L * ms
        val scheduled = probe.afterProbe(nearDeadline, connected = false, current = true)
        assertEquals(NativeStartupReadiness.ProbeAction.WAIT, scheduled.action)
        assertEquals(10L, scheduled.waitMs)
        assertEquals(NativeStartupReadiness.Decision(NativeStartupReadiness.ProbeAction.WAIT, 1L),
            probe.poll(start + 89_999L * ms, current = true))
        assertEquals(NativeStartupReadiness.ProbeAction.TIMED_OUT,
            probe.poll(start + 90_000L * ms, current = true).action)
        assertEquals(1, probe.probes)
        assertEquals(NativeStartupReadiness.ProbeAction.TIMED_OUT,
            probe.poll(start + 91_000L * ms, current = true).action)
        assertEquals(1, probe.probes)
    }

    @Test fun monotonicClockWrapKeepsTheOriginalDeadline() {
        val probe = NativeStartupReadiness.Probe(timeoutNanos = 30 * ms)
        probe.start(Long.MAX_VALUE - 10 * ms + 1)
        assertEquals(20L, probe.afterProbe(Long.MAX_VALUE - 10 * ms + 1, false, true).waitMs)
        assertEquals(10L, probe.poll(Long.MIN_VALUE, true).waitMs)
        assertEquals(NativeStartupReadiness.ProbeAction.PROBE, probe.poll(Long.MIN_VALUE + 10 * ms, true).action)
        assertEquals(NativeStartupReadiness.ProbeAction.TIMED_OUT, probe.poll(Long.MIN_VALUE + 20 * ms, true).action)
    }

    @Test fun staleProcessWinsOverBothConnectedAndDeadline() {
        val probe = NativeStartupReadiness.Probe()
        val start = 42L * ms
        probe.start(start)
        assertEquals(NativeStartupReadiness.ProbeAction.STALE, probe.poll(start, current = false).action)
        // A socket that is already listening must not report ready for an old/stopped process.
        assertEquals(NativeStartupReadiness.ProbeAction.STALE,
            probe.afterProbe(start + ms, connected = true, current = false).action)
        // Even after the deadline an old process is stale, not a fresh port-timeout failure.
        assertEquals(NativeStartupReadiness.ProbeAction.STALE,
            probe.poll(start + 90_001L * ms, current = false).action)
        assertEquals(NativeStartupReadiness.ProbeAction.STALE,
            probe.afterProbe(start + 90_002L * ms, connected = false, current = false).action)
        assertEquals(2, probe.probes)
    }
}

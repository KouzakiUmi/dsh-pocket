package io.github.kouzakiumi.dsh_pocket.runtime

/**
 * Pure startup-readiness policy for the local DSH process:
 * token-line detection/redaction, the loopback ready URL, monotonic probe backoff
 * and both startup deadlines. No sockets, sleeps, wall clock, logging or Android APIs.
 *
 * A probe is allowed only while the captured process run is still current and alive.
 * Stale/stopped runs become [ProbeAction.STALE] and never turn a successful socket
 * probe into a ready callback or a timeout failure.
 */
object NativeStartupReadiness {
    const val PROBE_HOST = "127.0.0.1"
    const val TOKEN_TIMEOUT_MS = 180_000L
    const val READY_TIMEOUT_MS = 90_000L
    const val INITIAL_DELAY_MS = 20L
    const val READY_TIMEOUT_NANOS = READY_TIMEOUT_MS * 1_000_000L
    private val BACKOFF_MS = longArrayOf(50L, 100L, 250L)
    private val TOKEN_URL = Regex("""https?://[^\s'"]*[?&#]token=[A-Za-z0-9._~%-]+""")
    private val TOKEN_PARAM = Regex("""[?&#]token=([A-Za-z0-9._~%-]+)""")

    enum class ProbeAction { PROBE, WAIT, READY, TIMED_OUT, STALE }

    data class Decision(val action: ProbeAction, val waitMs: Long = 0L)

    fun baseUrl(port: Int): String = "http://$PROBE_HOST:$port"

    /** First URL token in one log line, exactly as the existing launcher identifies it. */
    fun tokenFromLine(line: String): String? {
        val url = TOKEN_URL.find(line)?.value ?: return null
        return TOKEN_PARAM.find(url)?.groupValues?.get(1)
    }

    /** Preserve the historical root-session log redaction for token parameters. */
    fun redactToken(line: String): String = TOKEN_PARAM.replace(line) { "token=***" }

    fun tokenTimeoutMessage(): String = "no startup token received within ${TOKEN_TIMEOUT_MS / 1000}s"

    fun portTimeoutMessage(port: Int): String = "token seen but port $port never accepted connections"

    /**
     * Deterministic probe schedule over a caller-supplied monotonic nanosecond clock.
     * Every failed probe waits in the original 20/50/100/250 ms progression; waits are
     * capped at the deadline so no probe can run after it and the deadline is reported
     * promptly. Polling before [nextProbeAt] returns WAIT without probing.
     */
    class Probe(
        private val timeoutNanos: Long = READY_TIMEOUT_NANOS,
        private val initialDelayMs: Long = INITIAL_DELAY_MS,
        private val backoffMs: LongArray = BACKOFF_MS,
    ) {
        private var started = false
        private var startedAtNanos = 0L
        private var nextProbeAtNanos = 0L
        private var failedProbes = 0

        var probes: Int = 0
            private set

        init {
            require(timeoutNanos > 0) { "readiness timeout must be positive" }
            require(initialDelayMs > 0) { "readiness delay must be positive" }
            require(backoffMs.isNotEmpty() && backoffMs.all { it > 0 }) { "readiness backoff must be positive" }
        }

        fun start(nowNanos: Long) {
            started = true
            startedAtNanos = nowNanos
            nextProbeAtNanos = nowNanos
            failedProbes = 0
            probes = 0
        }

        fun poll(nowNanos: Long, current: Boolean): Decision {
            require(started) { "readiness probe has not started" }
            if (!current) return Decision(ProbeAction.STALE)
            val deadline = startedAtNanos + timeoutNanos
            if (nowNanos >= deadline) return Decision(ProbeAction.TIMED_OUT)
            if (nowNanos < nextProbeAtNanos) return Decision(ProbeAction.WAIT, waitMillis(nextProbeAtNanos - nowNanos))
            return Decision(ProbeAction.PROBE)
        }

        fun afterProbe(nowNanos: Long, connected: Boolean, current: Boolean): Decision {
            require(started) { "readiness probe has not started" }
            probes += 1
            if (!current) return Decision(ProbeAction.STALE)
            if (connected) return Decision(ProbeAction.READY)
            val deadline = startedAtNanos + timeoutNanos
            if (nowNanos >= deadline) return Decision(ProbeAction.TIMED_OUT)
            val delayMs = if (failedProbes == 0) initialDelayMs
                else backoffMs[(failedProbes - 1).coerceAtMost(backoffMs.lastIndex)]
            failedProbes += 1
            val requested = nowNanos + delayMs * 1_000_000L
            nextProbeAtNanos = minOf(requested, deadline)
            return Decision(ProbeAction.WAIT, waitMillis(nextProbeAtNanos - nowNanos))
        }

        private fun waitMillis(waitNanos: Long): Long {
            if (waitNanos <= 0L) return 0L
            return ((waitNanos + 999_999L) / 1_000_000L).coerceAtLeast(1L)
        }
    }
}

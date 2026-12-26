package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.kouzakiumi.dsh_pocket.nativeclient.NativeTransportRetry

/**
 * Owned by one selected conversation. A loopback login does not establish that the
 * engine runs under this app's UID. Only a kept, managed chat may check system evidence.
 */
internal class BackgroundTransportNotice {
    private companion object {
        // Same ceiling as BackgroundNetPolicy, scoped to the selected session in this shell.
        const val MAX_SHOWS = 2
    }

    private var since: Long? = null
    private var through = -1
    private var shown = 0
    private var lastShownSeq = -1
    private var lastShownBlock = 0L
    private var runAtHide: ManagedEngineRun? = null
    var checking by mutableStateOf<LongRange?>(null)
        private set
    var restrictedAt by mutableStateOf<Long?>(null)
        private set
    var pending by mutableStateOf<NativeTransportRetry?>(null)
        private set

    fun hide(keepSession: Boolean, latest: NativeTransportRetry?, now: Long, run: ManagedEngineRun? = null) {
        pending = null
        checking = null
        restrictedAt = null
        runAtHide = run.takeIf { keepSession }
        since = if (keepSession) now else null
        through = maxOf(lastShownSeq, latest?.seq ?: -1)
    }

    fun resume(latest: NativeTransportRetry?, now: Long, run: ManagedEngineRun? = null) {
        val start = since ?: return
        since = null
        val previous = runAtHide
        runAtHide = null
        if (shown >= MAX_SHOWS || start > now) return
        if (run != null && previous === run) checking = start..now
        // Sequence also excludes retries already visible in the same millisecond as STOP.
        if (latest == null || latest.seq <= through || latest.time !in start..now) return
        pending = latest
    }

    fun checked(window: LongRange, blockedAt: Long?) {
        if (checking !== window) return
        checking = null
        if (blockedAt != null && blockedAt > lastShownBlock && blockedAt in window) {
            restrictedAt = blockedAt
            pending = null
        }
    }

    fun presented(at: Long) {
        if (restrictedAt != at || at <= lastShownBlock) return
        lastShownBlock = at
        shown++
    }

    fun dismiss(at: Long) {
        if (restrictedAt == at) restrictedAt = null
    }

    // A service error can occupy the row for the entire foreground visit.
    fun presented(retry: NativeTransportRetry) {
        if (pending !== retry || retry.seq <= lastShownSeq) return
        lastShownSeq = retry.seq
        shown++
    }

    fun dismiss(retry: NativeTransportRetry) {
        if (pending === retry) pending = null
    }
}

package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.kouzakiumi.dsh_pocket.nativeclient.NativeTransportRetry

/**
 * Owned by one selected conversation. A loopback login does not establish that the
 * engine runs under this app's UID. Report the retry without inferring an Android block.
 */
internal class BackgroundTransportNotice {
    private companion object {
        // Same ceiling as BackgroundNetPolicy, scoped to the selected session in this shell.
        const val MAX_SHOWS = 2
    }

    private var since: Long? = null
    private var through = -1
    private var shown = 0
    var pending by mutableStateOf<NativeTransportRetry?>(null)
        private set

    fun hide(keepSession: Boolean, latest: NativeTransportRetry?, now: Long) {
        pending = null
        since = if (keepSession) now else null
        through = latest?.seq ?: -1
    }

    fun resume(latest: NativeTransportRetry?, now: Long) {
        val start = since ?: return
        since = null
        // Sequence also excludes retries already visible in the same millisecond as STOP.
        if (latest == null || latest.seq <= through || latest.time !in start..now || shown >= MAX_SHOWS) return
        pending = latest
        shown++
    }

    fun dismiss(retry: NativeTransportRetry) {
        if (pending === retry) pending = null
    }
}

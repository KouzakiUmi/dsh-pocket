package io.github.kouzakiumi.dsh_pocket.core.platform.background

/**
 * Network access for a locally managed engine running under this app's UID.
 * A loopback endpoint alone does not establish that ownership.
 *
 * Android cuts a uid off per firewall chain (Doze, App Standby, Data Saver, the Android 15+
 * background chain, vendor deny chains). The engine inside proot runs as this uid and only sees
 * failed requests and retries; the default network callback's blocked status says the system did
 * it. A running foreground service keeps the uid allowed on stock Android (process state FGS is
 * below TOP_SLEEPING, the background chain's threshold), so a block while DSH runs points at the
 * vendor's battery / background-network policy.
 */
class NetworkAccess {
    class Watch internal constructor()

    /** Keep the latest block's start after it lifts, but only within the same registration and run. */
    data class Snapshot(val runId: Int?, val isBlocked: Boolean = false, val blockedAt: Long? = null)

    private var activeWatch: Watch? = null
    private var state = Snapshot(null)

    @Synchronized
    fun snapshot(): Snapshot = state

    /** The service can survive an engine restart. Retire its old callbacks before registering again. */
    @Synchronized
    fun setRun(runId: Int?): Boolean {
        if (state.runId == runId) return false
        activeWatch = null
        state = Snapshot(runId)
        return true
    }

    /** Identity is fixed before registration, including callbacks arriving during registration. */
    @Synchronized
    fun startWatch(): Watch? {
        val runId = state.runId ?: return null
        state = Snapshot(runId)
        return Watch().also { activeWatch = it }
    }

    @Synchronized
    fun isCurrent(watch: Watch): Boolean = activeWatch === watch

    /** One `onBlockedStatusChanged`; the line to log when it changes what was known, else null. */
    @Synchronized
    fun onBlocked(watch: Watch, nowBlocked: Boolean, inForeground: Boolean, now: Long = System.currentTimeMillis()): String? {
        if (activeWatch !== watch || nowBlocked == state.isBlocked) return null
        state = state.copy(isBlocked = nowBlocked, blockedAt = if (nowBlocked) now else state.blockedAt)
        val where = if (inForeground) "app in foreground" else "app in background"
        return if (nowBlocked) {
            "[dsh-app] the system blocked this app's network ($where); engine requests fail until it is lifted"
        } else {
            "[dsh-app] the system lifted the network block ($where)"
        }
    }

    /** Return true if retiring this registration cleared previously observable evidence. */
    @Synchronized
    fun reset(watch: Watch): Boolean {
        if (activeWatch !== watch) return false
        activeWatch = null
        val changed = state.blockedAt != null
        state = Snapshot(state.runId)
        return changed
    }

    companion object {
        // ConnectivityManager.RESTRICT_BACKGROUND_STATUS_*
        private const val DATA_SAVER_OFF = 1
        private const val DATA_SAVER_EXEMPT = 2
        private const val DATA_SAVER_ON = 3

        /** What decides background network access, logged at each engine start. */
        fun policyLine(batteryExempt: Boolean, dataSaverStatus: Int, notifications: Boolean): String {
            val dataSaver = when (dataSaverStatus) {
                DATA_SAVER_OFF -> "off"
                DATA_SAVER_EXEMPT -> "on, app exempt"
                DATA_SAVER_ON -> "on"
                else -> "unknown"
            }
            return "[dsh-app] background policy: battery optimization ${if (batteryExempt) "off" else "on"}, " +
                "data saver $dataSaver, notifications ${if (notifications) "on" else "off"}"
        }
    }
}

package io.github.kouzakiumi.dsh_pocket.core.platform.background

/** Pure background wake-lock policy shared by the local runtime and remote transport services. */
object BackgroundWorkPolicy {
    const val IDLE_WAKELOCK_GRACE_MS = 8_000L

    /** Whether the local runtime foreground service should hold a partial wake lock. */
    fun localNeedsWakeLock(
        installing: Boolean,
        starting: Boolean,
        turnRunning: Boolean,
        phoneTaskActive: Boolean,
        voiceDownloadActive: Boolean,
        protectionEnabled: Boolean = false,
    ): Boolean = installing ||
        starting ||
        turnRunning ||
        phoneTaskActive ||
        voiceDownloadActive ||
        protectionEnabled

    /** Whether the remote transport foreground service should hold a partial wake lock. */
    fun remoteNeedsWakeLock(
        backgroundActive: Boolean,
        remoteWorkActive: Boolean,
        audioEnabled: Boolean,
        locationEnabled: Boolean,
    ): Boolean = backgroundActive && (remoteWorkActive || audioEnabled || locationEnabled)
}

/**
 * Demand-driven WakeLock gate (main-thread / single-threaded caller).
 * Acquires immediately when active, waits [idleGraceMs] after becoming idle before releasing,
 * and releases immediately on [releaseNow] (stop, foreground, or destroy).
 *
 * Each grace period allocates a distinct [Runnable] guarded by a monotonic generation token so a
 * cancelled callback from an earlier round that still fires late cannot release a newer round's
 * wake lock or clear its pending grace timer.
 */
class DemandWakeLock(
    private val idleGraceMs: Long,
    private val acquire: () -> Boolean,
    private val release: () -> Unit,
    private val schedule: (Long, Runnable) -> Unit,
    private val cancel: (Runnable) -> Unit,
) {
    private var held = false
    private var lastActive = false
    private var generation = 0L
    private var pendingTask: Runnable? = null

    val isHeld: Boolean get() = held
    val isGracePending: Boolean get() = pendingTask != null

    private fun cancelPending() {
        val task = pendingTask ?: return
        pendingTask = null
        generation++
        cancel(task)
    }

    fun update(active: Boolean) {
        lastActive = active
        if (active) {
            cancelPending()
            if (!held && acquire()) {
                held = true
            }
            return
        }
        if (!held) {
            cancelPending()
            return
        }
        if (idleGraceMs <= 0L) {
            cancelPending()
            held = false
            release()
            return
        }
        if (pendingTask == null) {
            val token = ++generation
            lateinit var task: Runnable
            task = Runnable {
                if (pendingTask !== task || token != generation) return@Runnable
                pendingTask = null
                if (!lastActive && held) {
                    held = false
                    release()
                }
            }
            pendingTask = task
            try {
                schedule(idleGraceMs, task)
            } catch (error: Throwable) {
                if (pendingTask === task) pendingTask = null
                throw error
            }
        }
    }

    fun releaseNow() {
        lastActive = false
        cancelPending()
        if (held) {
            held = false
            release()
        }
    }
}

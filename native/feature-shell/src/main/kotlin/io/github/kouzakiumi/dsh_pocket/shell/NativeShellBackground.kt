package io.github.kouzakiumi.dsh_pocket.shell

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import io.github.kouzakiumi.dsh_pocket.core.platform.background.BackgroundWorkPolicy
import io.github.kouzakiumi.dsh_pocket.core.platform.background.DemandWakeLock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Pure demand decisions for the standalone shell's background service. */
internal object NativeShellBackgroundPolicy {
    fun serviceNeeded(connected: Boolean, activityVisible: Boolean): Boolean =
        connected && !activityVisible

    fun wakeLockNeeded(
        connected: Boolean,
        activityVisible: Boolean,
        workActive: Boolean,
    ): Boolean = BackgroundWorkPolicy.remoteNeedsWakeLock(
        backgroundActive = serviceNeeded(connected, activityVisible),
        remoteWorkActive = workActive,
        audioEnabled = false,
        locationEnabled = false,
    )
}

internal enum class NativeShellServiceAction {
    NONE,
    START_FOREGROUND,
    STOP_SELF,
    STOP_SERVICE,
}

/**
 * Pure lifecycle/race state machine for [NativeShellBackgroundService].
 * A start ID belongs to a single request, even across disconnects. Late service callbacks and
 * retry clicks must never consume a later request or report a failure on another connection.
 */
internal class NativeShellServiceState {
    var connected: Boolean = false
        private set
    var activityVisible: Boolean = true
        private set
    var workActive: Boolean = false
        private set
    private var lastAttempt = 0L
    var pendingStart: Long? = null
        private set
    // A visible retry promotes and stops in the same callback, so running alone cannot
    // distinguish it from a request Android has not delivered yet.
    var lastPromotedAttempt: Long? = null
        private set
    val startRequested: Boolean get() = pendingStart != null
    private val failedAttempt = MutableStateFlow<Long?>(null)
    val failure = failedAttempt.asStateFlow()
    var running: Boolean = false
        private set

    fun serviceNeeded(): Boolean = NativeShellBackgroundPolicy.serviceNeeded(connected, activityVisible)

    fun wakeLockNeeded(): Boolean =
        NativeShellBackgroundPolicy.wakeLockNeeded(connected, activityVisible, workActive)

    fun onStart(): NativeShellServiceAction {
        if (connected) return NativeShellServiceAction.NONE
        connected = true
        return reconcile()
    }

    fun onStop(): NativeShellServiceAction {
        connected = false
        workActive = false
        lastPromotedAttempt = null
        failedAttempt.value = null
        return stop()
    }

    fun onActivityVisible(visible: Boolean): NativeShellServiceAction {
        // Multiple lifecycle events can report the same visibility. Do not retry a rejected
        // start in a loop or cancel a user-requested foreground retry on ON_RESUME.
        if (activityVisible == visible) return NativeShellServiceAction.NONE
        activityVisible = visible
        return reconcile()
    }

    fun onRetry(failureId: Long): NativeShellServiceAction {
        if (!connected || !activityVisible || failedAttempt.value != failureId) {
            return NativeShellServiceAction.NONE
        }
        return requestStart()
    }

    fun onWorkActive(active: Boolean) {
        workActive = active
    }

    /** Returns true when this start command should keep the service promoted and running. */
    fun onServiceStarted(attempt: Long): Boolean {
        if (pendingStart != attempt) return false
        pendingStart = null
        lastPromotedAttempt = attempt
        // A manual retry while visible tests promotion, without keeping an idle service.
        running = serviceNeeded()
        return running
    }

    fun onStartFailed(attempt: Long) {
        if (pendingStart != attempt) return
        pendingStart = null
        failedAttempt.value = attempt
    }

    fun onServiceDestroyed(): NativeShellServiceAction {
        // The instance being destroyed might have failed promotion or been cancelled
        // before a newer start. Its teardown must not erase or reissue that request.
        if (!running) return NativeShellServiceAction.NONE
        running = false
        return reconcile()
    }

    private fun reconcile(): NativeShellServiceAction {
        if (!serviceNeeded()) return stop()
        return requestStart()
    }

    private fun requestStart(): NativeShellServiceAction {
        if (running || startRequested) return NativeShellServiceAction.NONE
        pendingStart = ++lastAttempt
        failedAttempt.value = null
        return NativeShellServiceAction.START_FOREGROUND
    }

    private fun stop(): NativeShellServiceAction = when {
        running -> NativeShellServiceAction.STOP_SELF
        startRequested -> {
            // Clear pendingStart because stopService may drop the queued start without invoking
            // onStartCommand/onDestroy; if the old start still arrives, onStartCommand promotes
            // first and stops cleanly when serviceNeeded() is false.
            pendingStart = null
            NativeShellServiceAction.STOP_SERVICE
        }
        else -> NativeShellServiceAction.NONE
    }
}

/**
 * Keeps a standalone native shell alive while its activity is backgrounded.
 *
 * The production Flutter host has its own services. This service belongs to the debug/smoke
 * native shell only and is deliberately driven by the shell's connection lifecycle. A wake lock
 * is held only while the shell reports active work, with the shared grace period and stale-callback
 * fencing from [DemandWakeLock].
 */
class NativeShellBackgroundService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private var wakeLock: PowerManager.WakeLock? = null
    private val wakeLockGate = DemandWakeLock(
        idleGraceMs = BackgroundWorkPolicy.IDLE_WAKELOCK_GRACE_MS,
        acquire = ::acquireWakeLock,
        release = ::releaseWakeLock,
        schedule = { delay, task -> main.postDelayed(task, delay) },
        cancel = { task -> main.removeCallbacks(task) },
    )

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Satisfy Android's startForegroundService() contract before evaluating whether to stop,
        // so a rapid foreground return or disconnect never triggers ForegroundServiceDidNotStartInTimeException.
        val promoted = promoteForeground()
        val attempt = intent?.getLongExtra(EXTRA_ATTEMPT, 0L) ?: 0L
        val keepRunning = synchronized(lock) {
            if (promoted) state.onServiceStarted(attempt) else {
                state.onStartFailed(attempt)
                false
            }
        }
        if (!keepRunning) {
            // A stale command cannot tear down a different start already owned by this instance.
            if (running === this && synchronized(lock) { state.serviceNeeded() }) return START_NOT_STICKY
            if (promoted) runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
            stopSelf(startId)
            return START_NOT_STICKY
        }
        running = this
        refreshWakeLock()
        return START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // A foreground service is the explicit opt-in for keeping the native shell connected.
        // Do not interpret a task swipe as a user disconnect.
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        wakeLockGate.releaseNow()
        releaseWakeLock()
        val followUp = synchronized(lock) {
            if (running !== this) return@synchronized NativeShellServiceAction.NONE
            running = null
            state.onServiceDestroyed()
        }
        if (followUp == NativeShellServiceAction.START_FOREGROUND) {
            applyAction(applicationContext, followUp)
        }
        super.onDestroy()
    }

    private fun promoteForeground(): Boolean = try {
        createChannel()
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        true
    } catch (failure: RuntimeException) {
        Log.w(TAG, "Could not promote native shell service", failure)
        false
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, CHANNEL_NAME, NotificationManager.IMPORTANCE_LOW).apply {
                setShowBadge(false)
                description = CHANNEL_DESCRIPTION
            },
        )
    }

    private fun buildNotification(): Notification {
        val launch = packageManager.getLaunchIntentForPackage(packageName)?.let {
            PendingIntent.getActivity(
                this,
                NOTIFICATION_ID,
                it.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        }
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION") Notification.Builder(this)
        }
        return builder
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle(CHANNEL_NAME)
            .setContentText(CHANNEL_DESCRIPTION)
            .setContentIntent(launch)
            .setOngoing(true)
            .setCategory(Notification.CATEGORY_SERVICE)
            .build()
    }

    private fun refreshWakeLock() {
        val shouldHold = synchronized(lock) { state.wakeLockNeeded() }
        wakeLockGate.update(shouldHold)
    }

    private fun acquireWakeLock(): Boolean = try {
        releaseWakeLock()
        val power = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "$packageName:native-shell").apply {
            setReferenceCounted(false)
            acquire()
        }
        wakeLock?.isHeld == true
    } catch (failure: RuntimeException) {
        Log.w(TAG, "Could not acquire native shell wake lock", failure)
        false
    }

    private fun releaseWakeLock() {
        wakeLock?.let { current ->
            if (current.isHeld) runCatching { current.release() }
        }
        wakeLock = null
    }

    companion object {
        private const val TAG = "DshNativeShell"
        private const val EXTRA_ATTEMPT = "nativeShellStartAttempt"
        private const val CHANNEL_ID = "dsh-native-shell"
        private const val CHANNEL_NAME = "DSH Pocket native chat"
        private const val CHANNEL_DESCRIPTION = "Keeps the native chat connected in the background"
        private const val NOTIFICATION_ID = 3194
        private val lock = Any()
        private val mainHandler = Handler(Looper.getMainLooper())
        private val state = NativeShellServiceState()
        internal val failure = state.failure
        @Volatile private var running: NativeShellBackgroundService? = null

        fun start(context: Context) {
            val app = context.applicationContext
            runOnMain {
                val action = synchronized(lock) { state.onStart() }
                applyAction(app, action)
            }
        }

        fun stop(context: Context) {
            val app = context.applicationContext
            runOnMain {
                val action = synchronized(lock) { state.onStop() }
                running?.wakeLockGate?.releaseNow()
                applyAction(app, action)
            }
        }

        internal fun retry(context: Context, failureId: Long) {
            val app = context.applicationContext
            runOnMain {
                val action = synchronized(lock) { state.onRetry(failureId) }
                applyAction(app, action)
            }
        }

        fun setActivityVisible(context: Context, visible: Boolean) {
            val app = context.applicationContext
            runOnMain {
                val action = synchronized(lock) { state.onActivityVisible(visible) }
                applyAction(app, action)
                running?.refreshWakeLock()
            }
        }

        fun setWorkActive(active: Boolean) {
            runOnMain {
                synchronized(lock) { state.onWorkActive(active) }
                running?.refreshWakeLock()
            }
        }

        /** Read-only lifecycle evidence for the standalone smoke application's device tests. */
        fun snapshot(): Snapshot = synchronized(lock) {
            Snapshot(
                state.connected, state.activityVisible, state.workActive, state.running,
                state.failure.value, state.lastPromotedAttempt,
            )
        }

        private fun runOnMain(block: () -> Unit) {
            if (Looper.myLooper() == Looper.getMainLooper()) block()
            else mainHandler.post(block)
        }

        private fun applyAction(context: Context, action: NativeShellServiceAction) {
            when (action) {
                NativeShellServiceAction.NONE -> Unit
                NativeShellServiceAction.START_FOREGROUND -> {
                    val attempt = synchronized(lock) { state.pendingStart } ?: return
                    val intent = Intent(context, NativeShellBackgroundService::class.java)
                        .putExtra(EXTRA_ATTEMPT, attempt)
                    runCatching {
                        val component = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                            context.startForegroundService(intent)
                        } else {
                            context.startService(intent)
                        }
                        checkNotNull(component) { "Native shell service unavailable" }
                    }.onFailure { failure ->
                        synchronized(lock) { state.onStartFailed(attempt) }
                        Log.w(TAG, "Could not start native shell service", failure)
                    }
                }
                NativeShellServiceAction.STOP_SELF -> running?.stopSelf()
                NativeShellServiceAction.STOP_SERVICE -> {
                    runCatching {
                        context.stopService(Intent(context, NativeShellBackgroundService::class.java))
                    }.onFailure { failure ->
                        Log.w(TAG, "Could not stop native shell service", failure)
                    }
                }
            }
        }

        data class Snapshot(
            val connected: Boolean,
            val activityVisible: Boolean,
            val workActive: Boolean,
            val running: Boolean,
            val failedAttempt: Long?,
            val lastPromotedAttempt: Long?,
        )
    }
}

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

/**
 * Keeps a standalone native shell alive while its activity is backgrounded.
 *
 * The production Flutter host has its own services. This service belongs to the debug/smoke
 * native shell only and is deliberately driven by the shell's connection lifecycle. A wake lock
 * is held only while the shell reports active work, with the shared grace period and stale-callback
 * fencing from [DemandWakeLock].
 */
internal class NativeShellBackgroundService : Service() {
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
        val shouldRun = synchronized(lock) {
            NativeShellBackgroundPolicy.serviceNeeded(connected, activityVisible)
        }
        if (!shouldRun) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        try {
            createChannel()
            val notification = buildNotification()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (failure: RuntimeException) {
            Log.w(TAG, "Could not promote native shell service", failure)
            stopSelf(startId)
            return START_NOT_STICKY
        }
        synchronized(lock) { running = this }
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
        synchronized(lock) {
            if (running === this) running = null
        }
        super.onDestroy()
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
        val shouldHold = synchronized(lock) {
            NativeShellBackgroundPolicy.wakeLockNeeded(connected, activityVisible, workActive)
        }
        wakeLockGate.update(shouldHold)
    }

    private fun acquireWakeLock(): Boolean = try {
        val power = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "$packageName:native-shell").apply {
            setReferenceCounted(false)
            acquire()
        }
        wakeLock?.isHeld == true
    } catch (failure: SecurityException) {
        Log.w(TAG, "Could not acquire native shell wake lock", failure)
        false
    }

    private fun releaseWakeLock() {
        wakeLock?.let { lock ->
            if (lock.isHeld) runCatching { lock.release() }
        }
        wakeLock = null
    }

    companion object {
        private const val TAG = "DshNativeShell"
        private const val CHANNEL_ID = "dsh-native-shell"
        private const val CHANNEL_NAME = "DSH Pocket native chat"
        private const val CHANNEL_DESCRIPTION = "Keeps the native chat connected in the background"
        private const val NOTIFICATION_ID = 3194
        private val lock = Any()
        private var connected = false
        private var activityVisible = true
        private var workActive = false
        private var running: NativeShellBackgroundService? = null

        fun start(context: Context) {
            synchronized(lock) { connected = true }
            reconcile(context.applicationContext)
        }

        fun stop(context: Context) {
            synchronized(lock) {
                connected = false
                workActive = false
            }
            running?.stopSelf()
            // Also cancel a startForegroundService call that is still waiting for onStartCommand.
            context.applicationContext.stopService(Intent(context, NativeShellBackgroundService::class.java))
        }

        fun setActivityVisible(context: Context, visible: Boolean) {
            synchronized(lock) { activityVisible = visible }
            reconcile(context.applicationContext)
            running?.refreshWakeLock()
        }

        fun setWorkActive(active: Boolean) {
            synchronized(lock) { workActive = active }
            running?.refreshWakeLock()
        }

        internal fun snapshot(): Snapshot = synchronized(lock) {
            Snapshot(connected, activityVisible, workActive, running != null)
        }

        private fun reconcile(context: Context) {
            val shouldRun = synchronized(lock) {
                NativeShellBackgroundPolicy.serviceNeeded(connected, activityVisible)
            }
            if (!shouldRun) {
                running?.stopSelf()
                return
            }
            if (running != null) return
            val intent = Intent(context, NativeShellBackgroundService::class.java)
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(intent)
                else context.startService(intent)
            }.onFailure { failure ->
                Log.w(TAG, "Could not start native shell service", failure)
            }
        }

        internal data class Snapshot(
            val connected: Boolean,
            val activityVisible: Boolean,
            val workActive: Boolean,
            val running: Boolean,
        )
    }
}

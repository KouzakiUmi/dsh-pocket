package io.github.kouzakiumi.dsh_pocket.runtime

import io.github.kouzakiumi.dsh_pocket.i18n.AppStrings
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import io.github.kouzakiumi.dsh_pocket.MainActivity
import io.github.kouzakiumi.dsh_pocket.R
import io.github.kouzakiumi.dsh_pocket.notify.LiveActivity
import io.github.kouzakiumi.dsh_pocket.notify.umiIcons
import io.github.kouzakiumi.dsh_pocket.phone.PhoneControl
import io.github.kouzakiumi.dsh_pocket.phone.a11y.StatusLines

/** Foreground service that keeps the local DSH process alive in the background. */
class DshService : Service() {

    private val protection by lazy { AndroidBackgroundProtection.get(this) }
    private val main = Handler(Looper.getMainLooper())
    private var locationForeground = false
    private var wakeLock: PowerManager.WakeLock? = null
    private val wakeLockGate = DemandWakeLock(
        idleGraceMs = IDLE_WAKELOCK_GRACE_MS,
        acquire = ::acquireWakeLock,
        release = ::releaseWakeLock,
        schedule = { delay, task -> main.postDelayed(task, delay) },
        cancel = { task -> main.removeCallbacks(task) },
    )
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var networkWatch: NetworkAccess.Watch? = null
    private var installSink: RuntimeController.EventSink? = null
    private var installPercent = -1
    private var installUpgrade = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val controller = RuntimeController.get(this)
        when (intent?.action) {
            ACTION_INSTALL -> if (!controller.rootMaintenanceBlocksRuntime()) {
                protection.detach(this)
                controller.clearServiceRecovery()
                // First unpack or an upgrade: keep the process (and the CPU) up until it is done.
                ensureChannel(this)
                installUpgrade = intent.getBooleanExtra("upgrade", false)
                installPercent = -1
                // The last unpack's "ready" / "stopped" is old news now.
                (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(INSTALL_ALERT_ID)
                foreground(buildInstallNotification(this, installUpgrade, installPercent))
                routeStandalone(this, shared = false)
                activeService = this
                wakeLockGate.update(true)
                if (installSink == null) {
                    val sink = RuntimeController.EventSink { event ->
                        if (event["type"] == "progress") {
                            val done = (event["done"] as? Number)?.toLong() ?: 0L
                            val total = (event["total"] as? Number)?.toLong() ?: 0L
                            val percent = if (total > 0) (done * 100 / total).toInt().coerceIn(0, 100) else -1
                            if (percent != installPercent) {
                                installPercent = percent
                                val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                                nm.notify(NOTIFICATION_ID, buildInstallNotification(this, installUpgrade, percent))
                            }
                        }
                    }
                    installSink = sink
                    controller.addSink(sink)
                }
            }
            ACTION_INSTALL_DONE -> {
                installSink?.let { controller.removeSink(it) }
                installSink = null
                if (controller.phase != RuntimeController.Phase.STARTING && controller.phase != RuntimeController.Phase.RUNNING) {
                    running = false
                    wakeLockGate.releaseNow()
                    stopForegroundCompat()
                } else {
                    syncWakeLock()
                    updateNotification(this)
                }
                postInstallAlert(this, intent.getBooleanExtra(EXTRA_INSTALL_OK, true))
            }
            ACTION_PHONE_STOP -> {
                // 「停止操作」 on the notification: stop the task it was shown for, keep the engine.
                val taskId = intent.data?.takeIf { it.scheme == PHONE_TASK_SCHEME }?.schemeSpecificPart?.toLongOrNull()
                // l10n:keep agent stop reason
                if (taskId != null) PhoneControl.get(this).stopShownTask("用户在通知里停止", taskId)
            }
            ACTION_PHONE_PAUSE -> {
                // 暂停 / 继续 on the live activity (the phone's own island): only the task it was shown for.
                val taskId = intent.data?.takeIf { it.scheme == PHONE_TASK_SCHEME }?.schemeSpecificPart?.toLongOrNull()
                if (taskId != null) PhoneControl.get(this).pauseTask(taskId, intent.getBooleanExtra(EXTRA_PAUSE, true))
            }
            ACTION_PHONE_BACK -> {
                // A tap on the live activity: back to the chat, as the floating bar's 回到 DSH Go — a task on
                // the person's own screen pauses first, or it would go on tapping in DSH Go itself.
                val taskId = intent.data?.takeIf { it.scheme == PHONE_TASK_SCHEME }?.schemeSpecificPart?.toLongOrNull()
                if (taskId != null) {
                    val control = PhoneControl.get(this)
                    val live = control.liveTask()?.takeIf { it.id == taskId }
                    if (live != null && !live.paused && control.background.previewTarget(taskId) == null) control.pauseTask(taskId, true)
                    control.reopen(control.taskSession(taskId), null)
                }
            }
            ACTION_STOP -> {
                if (controller.phase != RuntimeController.Phase.INSTALLING) {
                    val expected = if (intent.hasExtra(EXTRA_STOP_GENERATION))
                        intent.getIntExtra(EXTRA_STOP_GENERATION, -1) else null
                    // A manual Root stop must keep the foreground owner alive while cleanup drains;
                    // only the generation-fenced STOP posted after the supervisor exits tears it down.
                    val stoppingRoot = expected == null && controller.stopAttachedRoot()
                    if (!stoppingRoot && controller.stopProcess(expected, intent.getStringExtra(EXTRA_STOP_OWNER))) {
                        protection.detach(this)
                        running = false
                        wakeLockGate.releaseNow()
                        stopForegroundCompat()
                    }
                }
            }
            ACTION_START, null -> if (controller.prepareServiceStart(recreated = intent == null)) {
                ensureChannel(this)
                val notification = buildNotification(this, controller)
                foreground(notification)
                activeService = this
                running = true
                routeStandalone(this, shared = notification === liveCard)
                protection.attach(this)
                wakeLockGate.update(true)
                registerNetworkCallback(controller)
                logBackgroundPolicy(controller)
                if (!controller.startRequestedProcess() &&
                    controller.phase !in setOf(RuntimeController.Phase.STARTING, RuntimeController.Phase.RUNNING)) {
                    protection.detach(this)
                    running = false
                    wakeLockGate.releaseNow()
                    stopForegroundCompat()
                    stopSelf(startId)
                } else {
                    syncWakeLock()
                }
            }
            else -> {
                // Unknown actions cannot start the runtime or change its wake policy.
                if (controller.phase !in setOf(RuntimeController.Phase.STARTING, RuntimeController.Phase.RUNNING, RuntimeController.Phase.INSTALLING)) {
                    stopSelf(startId)
                }
            }
        }
        // A newer accepted command may still be waiting for onStartCommand, including a no-op stop.
        if (!running && installSink == null) stopSelf(startId)
        return if (running && installSink == null && controller.canRecreateService()) START_STICKY else START_NOT_STICKY
    }

    override fun onDestroy() {
        if (activeService === this) {
            activeService = null
            routeStandalone(this, shared = false)
        }
        protection.detach(this)
        running = false
        installSink?.let { RuntimeController.get(this).removeSink(it) }
        installSink = null
        networkWatch?.let { RuntimeController.get(this).onNetworkWatchStopped(it) }
        networkWatch = null
        networkCallback?.let { callback ->
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            runCatching { cm.unregisterNetworkCallback(callback) }
        }
        networkCallback = null
        wakeLockGate.releaseNow()
        releaseWakeLock()
        super.onDestroy()
    }

    private fun foreground(notification: Notification, location: Boolean = locationForeground) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification)
            return
        }
        val baseType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else ServiceInfo.FOREGROUND_SERVICE_TYPE_NONE
        val locationType = if (location) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0
        startForeground(NOTIFICATION_ID, notification, baseType or locationType)
    }

    internal fun setLocationForeground(enabled: Boolean): Boolean = runCatching {
        foreground(buildNotification(this, RuntimeController.get(this)), location = enabled)
        locationForeground = enabled
    }.isSuccess

    private fun registerNetworkCallback(controller: RuntimeController) {
        if (networkCallback != null) return
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val watch = controller.onNetworkWatchStarted()
        networkWatch = watch
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onLinkPropertiesChanged(network: Network, properties: LinkProperties) {
                controller.refreshDns(watch, properties)
            }

            // API 29+: the system cut (or restored) this uid's network, e.g. a vendor background policy.
            override fun onBlockedStatusChanged(network: Network, blocked: Boolean) {
                controller.onNetworkBlocked(watch, blocked, MainActivity.inForeground)
            }
        }
        if (runCatching { cm.registerDefaultNetworkCallback(callback) }.isSuccess) {
            networkCallback = callback
        } else {
            controller.onNetworkWatchStopped(watch)
            networkWatch = null
        }
    }

    private fun logBackgroundPolicy(controller: RuntimeController) {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val line = runCatching {
            NetworkAccess.policyLine(
                batteryExempt = pm.isIgnoringBatteryOptimizations(packageName),
                dataSaverStatus = cm.restrictBackgroundStatus,
                notifications = nm.areNotificationsEnabled(),
            )
        }.getOrNull() ?: return
        controller.note(line)
    }

    internal fun syncWakeLock() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post { syncWakeLock() }
            return
        }
        if (!running && installSink == null) {
            wakeLockGate.releaseNow()
            return
        }
        val needed = dshServiceNeedsWakeLock(
            installing = installSink != null,
            phase = RuntimeController.peekPhase(),
            turnRunning = AndroidBackgroundProtection.peek()?.isTurnRunning == true,
            phoneTaskActive = PhoneControl.peek()?.hasActiveTask() == true,
            voiceDownloadActive = voiceLine != null,
            protectionEnabled = AndroidBackgroundProtection.peek()?.isProtectionEnabled == true,
        )
        wakeLockGate.update(needed)
    }

    private fun acquireWakeLock(): Boolean {
        if (wakeLock?.isHeld == true) return true
        return runCatching {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "dsh-app:runtime").apply {
                setReferenceCounted(false)
                acquire()
            }
            wakeLock?.isHeld == true
        }.getOrDefault(false)
    }

    private fun releaseWakeLock() {
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
    }

    private fun stopForegroundCompat() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) stopForeground(STOP_FOREGROUND_REMOVE)
        else @Suppress("DEPRECATION") stopForeground(true)
        routeStandalone(this, shared = false)
    }

    companion object {
        const val ACTION_INSTALL = "io.github.kouzakiumi.dsh_pocket.INSTALL"
        const val ACTION_INSTALL_DONE = "io.github.kouzakiumi.dsh_pocket.INSTALL_DONE"
        const val ACTION_START = "io.github.kouzakiumi.dsh_pocket.START"
        const val ACTION_STOP = "io.github.kouzakiumi.dsh_pocket.STOP"
        const val ACTION_PHONE_STOP = "io.github.kouzakiumi.dsh_pocket.PHONE_STOP"
        const val ACTION_PHONE_PAUSE = "io.github.kouzakiumi.dsh_pocket.PHONE_PAUSE"
        const val ACTION_PHONE_BACK = "io.github.kouzakiumi.dsh_pocket.PHONE_BACK"
        private const val PHONE_TASK_SCHEME = "dsh-phone-task"
        private const val EXTRA_PAUSE = "pause"
        private const val EXTRA_STOP_GENERATION = "stopGeneration"
        private const val EXTRA_STOP_OWNER = "stopOwner"

        /** 停止操作 for exactly [taskId]. The id is the intent's data, so every task gets its own
         * PendingIntent: a newer task's button never rewrites the one still on screen. */
        fun phoneStopIntent(context: Context, taskId: Long): Intent = Intent(context, DshService::class.java)
            .setAction(ACTION_PHONE_STOP).setData(Uri.fromParts(PHONE_TASK_SCHEME, taskId.toString(), null))

        /** 暂停 ([pause]) or 继续 for exactly [taskId], from the live activity. */
        fun phonePauseIntent(context: Context, taskId: Long, pause: Boolean): Intent = Intent(context, DshService::class.java)
            .setAction(ACTION_PHONE_PAUSE).setData(Uri.fromParts(PHONE_TASK_SCHEME, taskId.toString(), null)).putExtra(EXTRA_PAUSE, pause)

        /** A tap on the live activity for [taskId]: back to its chat, the task paused first when it is on the person's screen. */
        fun phoneBackIntent(context: Context, taskId: Long): Intent = Intent(context, DshService::class.java)
            .setAction(ACTION_PHONE_BACK).setData(Uri.fromParts(PHONE_TASK_SCHEME, taskId.toString(), null))

        /** With [ACTION_INSTALL_DONE]: the unpack finished (true) or stopped. */
        const val EXTRA_INSTALL_OK = "ok"
        private const val CHANNEL_ID = "dsh-runtime"
        private const val NOTIFICATION_ID = 3080
        private const val ALERT_ID = 3081
        private const val ALERT_CHANNEL = "dsh-runtime-alert"
        private const val INSTALL_ALERT_ID = 3082
        private const val INSTALL_CHANNEL = "dsh-runtime-ready"

        private fun openApp(context: Context, id: Int): PendingIntent = PendingIntent.getActivity(
            context, id, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        /** The unpack ended while the app was away: ready, or stopped (see [InstallAlert]). */
        private fun postInstallAlert(context: Context, ok: Boolean) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val alert = InstallAlert.choose(ok, MainActivity.inForeground, nm.areNotificationsEnabled()) ?: return
            nm.createNotificationChannel(
                NotificationChannel(INSTALL_CHANNEL, AppStrings.get(context, R.string.install_alert_channel), NotificationManager.IMPORTANCE_DEFAULT),
            )
            val (title, text) = when (alert) {
                InstallAlert.READY -> R.string.install_ready_title to R.string.install_ready_text
                InstallAlert.FAILED -> R.string.install_failed_title to R.string.install_failed_text
            }
            val notification = Notification.Builder(context, INSTALL_CHANNEL)
                .umiIcons(context, if (ok) R.drawable.umi_joy else R.drawable.umi_sad)
                .setContentTitle(AppStrings.get(context, title))
                .setContentText(AppStrings.get(context, text))
                .setContentIntent(openApp(context, INSTALL_ALERT_ID))
                .setAutoCancel(true)
                .build()
            nm.notify(INSTALL_ALERT_ID, notification)
        }

        fun cancelStoppedAlert(context: Context) {
            (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(ALERT_ID)
        }

        /** DSH died and won't come back by itself; in the app the failure card says so instead. */
        fun postStoppedAlert(context: Context) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (MainActivity.inForeground || !nm.areNotificationsEnabled()) return
            nm.createNotificationChannel(NotificationChannel(ALERT_CHANNEL, AppStrings.get(context, R.string.service_stopped_channel), NotificationManager.IMPORTANCE_DEFAULT))
            val open = PendingIntent.getActivity(
                context, ALERT_ID, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val notification = Notification.Builder(context, ALERT_CHANNEL)
                .umiIcons(context, R.drawable.umi_sad)
                .setContentTitle(AppStrings.get(context, R.string.service_stopped_title))
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
            nm.notify(ALERT_ID, notification)
        }

        /** Unpacking the runtime: progress, no 停止 (an interrupted unpack only starts over). */
        private fun buildInstallNotification(context: Context, upgrade: Boolean, percent: Int): Notification =
            Notification.Builder(context, CHANNEL_ID)
                .umiIcons(context, R.drawable.umi_work)
                .setContentTitle(AppStrings.get(context, if (upgrade) R.string.service_updating else R.string.service_preparing))
                .setProgress(100, percent.coerceAtLeast(0), percent < 0)
                .setContentIntent(openApp(context, NOTIFICATION_ID))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .build()

        private const val IDLE_WAKELOCK_GRACE_MS = 8_000L
        private val notificationMain = Handler(Looper.getMainLooper())
        @Volatile private var running = false
        @Volatile private var activeService: DshService? = null

        // Only the main looper owns notification IDs. Never cancel the foreground
        // slot to hide an idle card: replace it, retaining task actions and privacy.
        private var liveCard: Notification? = null
        private var standaloneCard: Notification? = null
        private var livePhoneTask: Long? = null
        private val standalone = StandaloneNotice<Notification>()

        internal fun showLiveNotification(
            context: Context, card: Notification?, foreground: Notification? = null, phoneTask: Long? = null,
        ) {
            val app = context.applicationContext
            notificationMain.post {
                if (card == null && standaloneCard == null && standalone.cleared) return@post
                standaloneCard = card
                liveCard = foreground
                livePhoneTask = phoneTask
                if (running && activeService?.installSink == null) updateNotification(app)
                else routeStandalone(app, shared = false)
            }
        }

        private fun routeStandalone(context: Context, shared: Boolean) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val stalePhone = livePhoneTask != null && livePhoneTask != PhoneControl.peek()?.liveTask()?.id
            standalone.update(standaloneCard, shared || stalePhone) { next ->
                runCatching {
                    if (next != null) nm.notify(LiveActivity.ID, next) else nm.cancel(LiveActivity.ID)
                }.isSuccess
            }
        }

        /**
         * A line about the voice model download (texts come from Dart, in the app's language): shown
         * instead of the engine line, with a bar when [voiceProgress] is 0..100 (-1: indeterminate).
         */
        @Volatile private var voiceLine: String? = null
        @Volatile private var voiceProgress: Int? = null

        /** Sets (or with null [text] clears) the voice model line and redraws the notification. */
        fun setVoiceLine(context: Context, text: String?, progress: Int?) {
            voiceLine = text?.take(120)
            voiceProgress = if (text == null) null else progress?.coerceIn(-1, 100)
            updateNotification(context)
            refreshWakeLock()
        }

        fun refreshWakeLock() {
            val service = activeService ?: return
            if (Looper.myLooper() == Looper.getMainLooper()) service.syncWakeLock()
            else notificationMain.post { activeService?.syncWakeLock() }
        }

        /** The service is in the foreground (so the controller may start DSH directly). */
        val isRunning: Boolean get() = running

        fun updateNotification(context: Context) {
            if (!running) return
            // Build and publish with Service start/stop on the main looper, without an old snapshot.
            if (Looper.myLooper() != Looper.getMainLooper()) {
                val app = context.applicationContext
                notificationMain.post { updateNotification(app) }
                return
            }
            if (activeService?.installSink != null) return
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val controller = RuntimeController.get(context)
            val notice = buildNotification(context, controller)
            val shared = notice === liveCard
            try {
                nm.notify(NOTIFICATION_ID, notice)
            } catch (error: RuntimeException) {
                if (!shared) throw error
                liveCard = null
                nm.notify(NOTIFICATION_ID, buildNotification(context, controller))
            }
            routeStandalone(context, shared = notice === liveCard)
        }

        fun stopSelfIfRunning(context: Context, generation: Int, owner: String) {
            if (running) context.startService(Intent(context, DshService::class.java).setAction(ACTION_STOP)
                .putExtra(EXTRA_STOP_GENERATION, generation)
                .putExtra(EXTRA_STOP_OWNER, owner))
        }

        private fun ensureChannel(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, AppStrings.get(context, R.string.service_channel), NotificationManager.IMPORTANCE_LOW).apply {
                    description = AppStrings.get(context, R.string.service_channel_description)
                    setShowBadge(false)
                },
            )
        }

        private fun buildNotification(context: Context, controller: RuntimeController): Notification {
            val phoneTask = PhoneControl.peek()?.liveTask()
            val voice = if (phoneTask == null) voiceLine else null
            val role = serviceNoticeRole(
                phase = controller.phase,
                live = liveCard != null && livePhoneTask == phoneTask?.id,
                phone = phoneTask != null,
                voice = voice != null,
                busy = AndroidBackgroundProtection.peek()?.isTurnRunning == true || LiveActivity.hasWork() ||
                    PhoneControl.peek()?.hasActiveTask() == true,
            )
            if (role == ServiceNoticeRole.LIVE) return checkNotNull(liveCard)
            val text = when (controller.phase) {
                RuntimeController.Phase.STARTING -> if (controller.safeRun) AppStrings.get(context, R.string.service_starting_safe) else AppStrings.get(context, R.string.service_starting)
                RuntimeController.Phase.RUNNING -> if (controller.safeRun) AppStrings.get(context, R.string.service_running_safe) else AppStrings.get(context, R.string.service_running)
                RuntimeController.Phase.STOPPING -> AppStrings.get(context, R.string.service_stopping)
                else -> AppStrings.get(context, R.string.service_title)
            }
            val open = PendingIntent.getActivity(
                context, 0, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val stop = PendingIntent.getService(
                context, 1, Intent(context, DshService::class.java).setAction(ACTION_STOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Notification.Builder(context, CHANNEL_ID)
            } else {
                @Suppress("DEPRECATION") Notification.Builder(context)
            }
            // While DSH operates the phone: say what it does and offer 停止操作 for that task.
            val phoneLine = phoneTask?.line?.let { raw ->
                val line = StatusLines(AppStrings.get(context, R.string.phone_waived_status), AppStrings.get(context, R.string.phone_acting)).parse(raw)
                if (line.waived) AppStrings.get(context, R.string.phone_waived_status, line.text) else line.text
            } ?: phoneTask?.app
            if (phoneTask != null) {
                val stopPhone = PendingIntent.getService(
                    context, 2, phoneStopIntent(context, phoneTask.id),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
                builder.addAction(Notification.Action.Builder(null, AppStrings.get(context, R.string.service_stop_phone), stopPhone).build())
            }
            // Phone control speaks first; then a voice model download (with its bar).
            val progress = voiceProgress
            if (voice != null && progress != null) builder.setProgress(100, progress.coerceAtLeast(0), progress < 0)
            builder.setOnlyAlertOnce(true)
            return builder
                .umiIcons(context, when {
                    phoneTask != null -> R.drawable.umi_work
                    voice != null -> R.drawable.umi_listen
                    role == ServiceNoticeRole.WORK -> R.drawable.umi_work
                    controller.phase == RuntimeController.Phase.STARTING -> R.drawable.umi_think
                    else -> R.drawable.umi_idle
                })
                .setContentTitle(when (role) {
                    ServiceNoticeRole.PHONE -> AppStrings.get(context, R.string.phone_running)
                    ServiceNoticeRole.WORK -> AppStrings.get(context, R.string.service_working)
                    else -> text
                })
                .setContentText(phoneLine ?: voice)
                .setOngoing(true)
                .setContentIntent(open)
                .addAction(Notification.Action.Builder(null, AppStrings.get(context, R.string.service_stop), stop).build())
                .build()
        }
    }
}

/** The live-only ID is independent of the service ID. A previous process may
 * have left it up, and a failed post must be retried rather than memoized. */
internal class StandaloneNotice<T : Any> {
    private var posted: T? = null
    private var known = false
    val cleared: Boolean get() = known && posted == null

    fun update(card: T?, suppressed: Boolean, publish: (T?) -> Boolean) {
        val next = if (suppressed) null else card
        if (known && posted === next) return
        if (publish(next)) {
            known = true
            posted = next
        }
    }
}

internal enum class ServiceNoticeRole { ENGINE, WORK, PHONE, LIVE }

internal fun serviceNoticeRole(
    phase: RuntimeController.Phase,
    live: Boolean,
    phone: Boolean,
    voice: Boolean,
    busy: Boolean,
): ServiceNoticeRole = when {
    phase == RuntimeController.Phase.RUNNING && live && !voice -> ServiceNoticeRole.LIVE
    phone -> ServiceNoticeRole.PHONE
    phase == RuntimeController.Phase.RUNNING && (busy || voice) -> ServiceNoticeRole.WORK
    else -> ServiceNoticeRole.ENGINE
}

internal fun dshServiceNeedsWakeLock(
    installing: Boolean,
    phase: RuntimeController.Phase?,
    turnRunning: Boolean,
    phoneTaskActive: Boolean,
    voiceDownloadActive: Boolean,
    protectionEnabled: Boolean = false,
): Boolean = installing ||
    phase == RuntimeController.Phase.INSTALLING ||
    phase == RuntimeController.Phase.STARTING ||
    turnRunning ||
    phoneTaskActive ||
    voiceDownloadActive ||
    protectionEnabled

/**
 * Demand-driven WakeLock gate (main-thread / single-threaded caller).
 * Acquires immediately when active, waits [idleGraceMs] after becoming idle before releasing,
 * and releases immediately on [releaseNow] (stop, foreground, or destroy).
 */
internal class DemandWakeLock(
    private val idleGraceMs: Long,
    private val acquire: () -> Boolean,
    private val release: () -> Unit,
    private val schedule: (Long, Runnable) -> Unit,
    private val cancel: (Runnable) -> Unit,
) {
    private var held = false
    private var releasePending = false
    private var lastActive = false
    private val releaseTask = Runnable {
        releasePending = false
        if (!lastActive && held) {
            held = false
            release()
        }
    }

    val isHeld: Boolean get() = held
    val isGracePending: Boolean get() = releasePending

    fun update(active: Boolean) {
        lastActive = active
        if (active) {
            if (releasePending) {
                cancel(releaseTask)
                releasePending = false
            }
            if (!held && acquire()) {
                held = true
            }
            return
        }
        if (!held) return
        if (idleGraceMs <= 0L) {
            if (releasePending) {
                cancel(releaseTask)
                releasePending = false
            }
            held = false
            release()
            return
        }
        if (!releasePending) {
            releasePending = true
            schedule(idleGraceMs, releaseTask)
        }
    }

    fun releaseNow() {
        lastActive = false
        if (releasePending) {
            cancel(releaseTask)
            releasePending = false
        }
        if (held) {
            held = false
            release()
        }
    }
}

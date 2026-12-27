package io.github.kouzakiumi.dsh_pocket.update

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import io.github.kouzakiumi.dsh_pocket.R
import io.github.kouzakiumi.dsh_pocket.i18n.AppStrings
import io.github.kouzakiumi.dsh_pocket.shell.PocketUpdateInstaller
import io.github.kouzakiumi.dsh_pocket.update.privileged.PrivilegedSelfUpdater
import io.github.kouzakiumi.dsh_pocket.update.privileged.SelfUpdateException
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/** The former UpdatePlugin confirmation path. No Flutter engine or general phone-control permission. */
class AndroidPocketUpdateInstaller(context: Context) : PocketUpdateInstaller {
    private val app = context.applicationContext
    private val updater = PrivilegedSelfUpdater(app)
    private val busy = AtomicBoolean(false)
    private val main = Handler(Looper.getMainLooper())

    override fun status() = updater.status()
    override fun reconcile() = updater.reconcile()
    override fun authorize(activity: Activity) = !activity.isFinishing && !activity.isDestroyed &&
        activity.hasWindowFocus() && !busy.get() && updater.requestShizukuPermission()

    override fun acknowledge(activity: Activity, current: () -> Boolean): Map<String, Any?> {
        if (!busy.compareAndSet(false, true)) return updater.reconcile()
        return try {
            val before = updater.reconcile()
            val accepted = before["state"] == "unknown" && before["canAcknowledge"] == true &&
                SelfUpdateConfirmation(main) { activity }.ask(
                    R.string.self_update_wait_title, AppStrings.get(app, R.string.self_update_wait_confirm),
                    R.string.self_update_wait_end, current,
                )
            if (accepted && current()) updater.acknowledgeUnknown() else before
        } finally {
            busy.set(false)
        }
    }

    override fun install(
        activity: Activity, file: File, digest: String, code: Long, route: String, port: Int?,
        current: () -> Boolean,
    ): Map<String, Any?> {
        fun failure(error: String, unknown: Boolean = false) = mapOf(
            "status" to if (unknown) "unknown" else if (error == "storage") "storage" else "failure",
            "errorCode" to error, "submitted" to unknown, "outcomeUnknown" to unknown,
        )
        val request = SelfUpdateArguments.parse(mapOf("path" to file.path, "sha256" to digest,
            "versionCode" to code, "backend" to route, "port" to port)) ?: return failure("invalidArguments")
        if (!busy.compareAndSet(false, true)) return failure("busy")
        var attempted = false
        return try {
            if (!current()) return failure("unavailable")
            updater.prepare(request.path, request.sha256, request.versionCode, request.backend, request.port).use { prepared ->
                val message = AppStrings.get(app, R.string.self_update_confirm, prepared.backend, prepared.uid,
                    prepared.versionName, prepared.versionCode, prepared.sha256)
                if (!SelfUpdateConfirmation(main) { activity }.ask(
                        R.string.self_update_confirm_title, message, R.string.self_update_allow_once, current,
                    ) || !current()) {
                    mapOf("status" to "aborted", "errorCode" to "declined", "submitted" to false, "outcomeUnknown" to false)
                } else {
                    attempted = true
                    updater.install(prepared)
                }
            }
        } catch (error: SelfUpdateException) {
            failure(error.code, attempted)
        } catch (_: Exception) {
            failure(if (attempted) "outcomeUnknown" else "unavailable", attempted)
        } finally {
            busy.set(false)
        }
    }
}

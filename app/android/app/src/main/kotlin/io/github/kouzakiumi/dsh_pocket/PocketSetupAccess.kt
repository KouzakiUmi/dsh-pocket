package io.github.kouzakiumi.dsh_pocket

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.FlutterSharedPrefsStore
import io.github.kouzakiumi.dsh_pocket.phone.AppVisibility
import io.github.kouzakiumi.dsh_pocket.phone.PhoneControl
import io.github.kouzakiumi.dsh_pocket.phone.RestrictedSettings
import io.github.kouzakiumi.dsh_pocket.phoneui.PhoneDevice
import io.github.kouzakiumi.dsh_pocket.runtime.LaunchStart
import io.github.kouzakiumi.dsh_pocket.runtime.PhoneStorage
import io.github.kouzakiumi.dsh_pocket.runtime.RuntimeController
import io.github.kouzakiumi.dsh_pocket.runtime.RuntimeController.Phase
import io.github.kouzakiumi.dsh_pocket.runtime.VendorSettings
import io.github.kouzakiumi.dsh_pocket.shell.SetupAccessHost
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull

internal class PocketSetupAccess(private val app: Context) : SetupAccessHost {
    override val vendor = VendorSettings.vendorOf(Build.MANUFACTURER, Build.BRAND)
    override fun readDevice() = PhoneDevice(
        Build.MANUFACTURER, Build.VERSION.SDK_INT, PhoneControl.readSideloaded(app), RestrictedSettings.read(app),
    )
    override fun storageGranted() = PhoneStorage.isGranted(app)

    override suspend fun refreshMounts() {
        val runtime = RuntimeController.get(app)
        runtime.awaitInitialProbe()
        val prefs = FlutterSharedPrefsStore(app)
        // A launch already in progress has captured its old preferences. Wait for an exact
        // live owner. Installing and stopped engines will read the new preferences naturally.
        check(withTimeoutOrNull(30_000) {
            while (runtime.phase == Phase.STARTING) delay(150)
            true
        } == true)
        currentCoroutineContext().ensureActive()
        synchronized(runtime) {
            if (runtime.phase != Phase.RUNNING) return
            val status = runtime.statusSnapshot()
            check(status["mode"] == "normal" && AppVisibility.visible && !runtime.rootMaintenanceBlocksRuntime())
            check(runtime.withRunningEngine { _, _, current -> current() } == true)
            val rootOwner = status["rootRestartOwner"] as? String
            if (rootOwner != null) {
                check(runtime.requestRootRestart(rootOwner, null,
                    storage = prefs.boolean("phone_storage") == true && storageGranted(),
                    visual = prefs.boolean("visual_replies") != false))
                return
            }
            // The monitor still covers the original live-owner check. Do not enqueue an
            // unscoped service STOP that could arrive after a replacement engine was started.
            check(runtime.stopProcess())
        }
        check(withTimeoutOrNull(15_000) {
            while (runtime.phase == Phase.STOPPING) delay(100)
            true
        } == true)
        currentCoroutineContext().ensureActive()
        synchronized(runtime) {
            if (runtime.phase == Phase.INSTALLED && AppVisibility.visible && !runtime.rootMaintenanceBlocksRuntime() &&
                runtime.statusSnapshot()["mode"] == "normal") {
                LaunchStart.startWithPreferences(app, runtime)
            }
        }
    }

    override fun storageFallback(): Intent? {
        if (app.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED ||
            storageGranted()) return null
        return PhoneStorage.allFilesAccessIntent(app)
    }

    override fun vendorPages(switch: String): List<Intent> {
        val target = VendorSettings.Switch.parse(switch) ?: return emptyList()
        return VendorSettings.pages(vendor, target).map { page ->
            Intent(page.action).apply {
                val component = page.cls
                if (component != null) setClassName(page.pkg, component) else setPackage(page.pkg)
                page.packageExtra?.let { putExtra(it, app.packageName) }
                page.labelExtra?.let { putExtra(it, app.applicationInfo.loadLabel(app.packageManager).toString()) }
            }
        }
    }
}

package io.github.kouzakiumi.dsh_pocket

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import io.github.kouzakiumi.dsh_pocket.runtime.PhoneStorage
import io.github.kouzakiumi.dsh_pocket.runtime.VendorSettings
import io.github.kouzakiumi.dsh_pocket.shell.SetupAccessHost

internal class PocketSetupAccess(private val app: Context) : SetupAccessHost {
    override val vendor = VendorSettings.vendorOf(Build.MANUFACTURER, Build.BRAND)
    override fun storageGranted() = PhoneStorage.isGranted(app)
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

package io.github.kouzakiumi.dsh_pocket.notify

import android.app.Notification
import android.content.Context
import android.graphics.drawable.Icon
import android.os.Build
import io.github.kouzakiumi.dsh_pocket.R
import io.github.kouzakiumi.dsh_pocket.runtime.VendorSettings

// HyperOS reads an Icon from this extra for the application badge. It may
// ignore third-party overrides, so the package icon itself must also be Umi.
internal const val MIUI_APP_ICON = "miui.appIcon"

/** One identity slot. Never put the app portrait in the trailing content image. */
internal fun Notification.Builder.umiIcons(
    context: Context,
    portrait: Int = R.drawable.umi_idle,
    statusIcon: Int = R.drawable.ic_stat_dsh,
): Notification.Builder =
    setSmallIcon(statusIcon).apply {
        if (VendorSettings.vendorOf(Build.MANUFACTURER, Build.BRAND) == VendorSettings.XIAOMI) {
            extras.putParcelable(MIUI_APP_ICON, Icon.createWithResource(context, portrait))
        }
    }

internal fun alertPortrait(kind: String): Int = when (kind) {
    "done" -> R.drawable.umi_joy
    "failed" -> R.drawable.umi_sad
    "approval", "question" -> R.drawable.umi_wait
    else -> R.drawable.umi_idle
}

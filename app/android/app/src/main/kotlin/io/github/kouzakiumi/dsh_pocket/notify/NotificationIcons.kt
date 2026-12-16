package io.github.kouzakiumi.dsh_pocket.notify

import android.app.Notification
import android.content.Context
import android.graphics.drawable.Icon
import io.github.kouzakiumi.dsh_pocket.R

/** SystemUI masks the status icon. Supply the full-colour portrait separately,
 * including on devices where the live activity template is unavailable. */
internal fun Notification.Builder.umiIcons(context: Context, portrait: Int = R.drawable.umi_idle): Notification.Builder =
    setSmallIcon(R.drawable.ic_stat_dsh).setLargeIcon(Icon.createWithResource(context, portrait))

internal fun alertPortrait(kind: String): Int = when (kind) {
    "done" -> R.drawable.umi_joy
    "failed" -> R.drawable.umi_sad
    "approval", "question" -> R.drawable.umi_wait
    else -> R.drawable.umi_idle
}

package io.github.kouzakiumi.dsh_pocket.notify

import android.content.Context
import android.graphics.drawable.Icon
import io.github.kouzakiumi.dsh_pocket.R

/** A single local portrait per state. Never post notifications just to animate. */
internal object WorkMark {
    fun portrait(ctx: Context, c: LiveContent): Icon = Icon.createWithResource(ctx, portraitRes(c))

    fun portraitRes(c: LiveContent): Int = when (c.kind) {
        LiveContent.Kind.WAITING -> R.drawable.umi_wait
        LiveContent.Kind.DONE -> R.drawable.umi_joy
        LiveContent.Kind.FAILED -> R.drawable.umi_sad
        LiveContent.Kind.PHONE -> R.drawable.umi_idle
        LiveContent.Kind.RUNNING -> when (c.phase ?: c.mood) {
            "think", "thinking", "plan", "compact", "sweeping" -> R.drawable.umi_think
            "read", "search", "connect", "team" -> R.drawable.umi_listen
            "retry", "stop" -> R.drawable.umi_wait
            else -> R.drawable.umi_work
        }
    }
}

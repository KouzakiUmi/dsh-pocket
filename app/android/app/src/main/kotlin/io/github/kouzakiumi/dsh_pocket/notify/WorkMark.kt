package io.github.kouzakiumi.dsh_pocket.notify

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.Icon
import io.github.kouzakiumi.dsh_pocket.R

/** Keep the small progress glyph legible even on systems that strip all colour. */
internal object WorkMark {
    /** A single local portrait per state. Never post notifications just to animate. */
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

    fun icon(ctx: Context, c: LiveContent): Icon {
        if (c.kind == LiveContent.Kind.PHONE) return Icon.createWithResource(ctx, R.drawable.ic_stat_dsh)
        val image = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(image)
        canvas.scale(4f, 4f)
        val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeWidth = 2.4f
        }
        if (c.hasSteps) {
            ink.alpha = 80
            canvas.drawCircle(12f, 12f, 10.5f, ink)
            ink.alpha = 255
            canvas.drawArc(1.5f, 1.5f, 22.5f, 22.5f, -90f, 360f * c.done / c.total, false, ink)
            canvas.scale(.59f, .59f, 12f, 12f)
            ink.strokeWidth = 3f
        }
        fun line(a: Int, b: Int, x: Int, y: Int) = canvas.drawLine(a.toFloat(), b.toFloat(), x.toFloat(), y.toFloat(), ink)
        fun dot(x: Int, y: Int) = line(x, y, x, y)
        when (if (c.kind == LiveContent.Kind.RUNNING) c.phase ?: c.mood else c.kind.wire) {
            "done" -> { line(3, 12, 9, 18); line(9, 18, 21, 5) }
            "failed" -> { line(5, 5, 19, 19); line(19, 5, 5, 19) }
            "waiting" -> { canvas.drawCircle(12f, 12f, 9f, ink); line(12, 7, 12, 12); dot(12, 16) }
            "shell" -> { line(4, 5, 11, 12); line(11, 12, 4, 19); line(13, 19, 21, 19) }
            "edit" -> { line(12, 4, 12, 14); line(7, 9, 17, 9); line(4, 19, 20, 19) }
            "search" -> { canvas.drawCircle(10f, 10f, 6.5f, ink); line(15, 15, 21, 21) }
            "read" -> { canvas.drawRoundRect(3f, 4f, 21f, 20f, 2f, 2f, ink); line(12, 4, 12, 20) }
            "plan" -> for (y in 5..19 step 7) { dot(4, y); line(10, y, 20, y) }
            "team", "juggling" -> { line(12, 4, 12, 10); line(4, 10, 20, 10); line(4, 10, 4, 18); line(20, 10, 20, 18) }
            "reply" -> { line(4, 5, 20, 5); line(4, 11, 16, 11); line(4, 17, 10, 17); line(16, 20, 21, 15) }
            "retry" -> { canvas.drawArc(4f, 4f, 20f, 20f, 10f, 290f, false, ink); line(16, 2, 16, 7); line(16, 7, 11, 7) }
            "stop" -> canvas.drawRoundRect(5f, 5f, 19f, 19f, 2f, 2f, ink)
            "compact", "sweeping" -> { line(4, 4, 12, 9); line(12, 9, 20, 4); line(4, 20, 12, 15); line(12, 15, 20, 20) }
            else -> { line(4, 10, 4, 14); line(9, 5, 9, 19); line(14, 8, 14, 16); line(19, 10, 19, 14) }
        }
        return Icon.createWithBitmap(image)
    }
}

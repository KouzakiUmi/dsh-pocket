package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View

/** Only normalized meter readings cross the channel. Recording stays with the voice controller. */
class NativeComposerLevels(context: Context) : View(context) {
    private val levels = FloatArray(5)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var disposed = false

    fun render(data: Map<*, *>) {
        if (disposed) return
        val next = data["levels"] as List<*>
        require(next.size == levels.size)
        val label = data["label"] as String
        if (contentDescription != label) contentDescription = label
        paint.color = (data["fg"] as Number).toInt()
        for (i in levels.indices) {
            val level = (next[i] as Number).toFloat()
            require(level in 0f..1f)
            levels[i] = level
        }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val density = resources.displayMetrics.density
        val radius = 1.5f * density
        for (i in levels.indices) {
            val x = width * .5f + (i - 2) * 6.5f * density
            val half = (2f + 10f * levels[i]) * density
            canvas.drawRoundRect(x - radius, height * .5f - half, x + radius, height * .5f + half, radius, radius, paint)
        }
    }

    fun dispose() { disposed = true }
}

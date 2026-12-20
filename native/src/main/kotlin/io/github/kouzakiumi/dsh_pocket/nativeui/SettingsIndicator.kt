package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.Switch
import kotlin.math.roundToInt

/**
 * Read-only trailing indicator. The host's legacy theme may supply no switch
 * drawables, leaving only tiny on/off text. Keep geometry independent of it.
 * A switch has a track, a radio button only has a ring and a selected dot.
 */
internal class SettingsIndicator(
    context: Context,
    private val checked: Boolean,
    private val ink: Int,
    private val track: Int? = null,
) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    init {
        val density = resources.displayMetrics.density
        val widthDp = if (track == null) 24 else 44
        layoutParams = LinearLayout.LayoutParams((widthDp * density).roundToInt(), (24 * density).roundToInt()).apply {
            marginStart = (12 * density).roundToInt()
        }
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onDraw(canvas: Canvas) {
        val radius = height / 2f
        if (track != null) {
            paint.color = track
            canvas.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), radius, radius, paint)
            val right = checked != (layoutDirection == LAYOUT_DIRECTION_RTL)
            paint.color = ink
            canvas.drawCircle(if (right) width - radius else radius, radius, radius * 0.75f, paint)
        } else {
            paint.color = ink
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = radius / 6
            canvas.drawCircle(radius, radius, radius * 0.8f, paint)
            paint.style = Paint.Style.FILL
            if (checked) canvas.drawCircle(radius, radius, radius * 0.45f, paint)
        }
    }

    /** The whole row owns the action, including any disabled-state checks. */
    fun describeRow(row: LinearLayout, title: String, hint: String) {
        row.isFocusable = true
        row.contentDescription = listOf(title, hint).filter { it.isNotBlank() }.joinToString(", ")
        row.accessibilityDelegate = object : AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = if (track == null) RadioButton::class.java.name else Switch::class.java.name
                info.isCheckable = true
                info.isChecked = checked
            }
        }
    }
}

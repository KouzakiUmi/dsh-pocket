package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.Space
import android.widget.TextView
import java.util.TreeSet
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Multi-select grid for weekly (7) or monthly (31) schedule days, at most 7
 * columns per row. The caller owns any surrounding scroll container and confirmation button.
 */
internal class NativeScheduleDays(
    context: Context,
    initial: List<Int>,
    labels: List<String>,
    descriptions: List<String>,
    private val fg: Int,
    private val accent: Int,
    private val onAccent: Int,
    private val font: Typeface,
    private val onReady: (Boolean) -> Unit,
) : LinearLayout(context) {
    private val chosen = TreeSet<Int>()
    private val cells = ArrayList<TextView>(labels.size)
    private val boldFont = Typeface.create(font, Typeface.BOLD)
    private val rippleColor = ColorStateList.valueOf(withAlpha(fg, 0x22))
    private val unselectedFill = withAlpha(fg, 0x10)
    private val unselectedStroke = withAlpha(fg, 0x1f)
    private val strokeWidth = max(1, (resources.displayMetrics.density * 1f).roundToInt())
    private val cornerRadiusPx = dp(10).toFloat()
    private var disposed = false

    init {
        require(labels.size == 7 || labels.size == 31) { "Expected 7 or 31 day labels" }
        require(descriptions.size == labels.size) { "Expected ${labels.size} day descriptions" }
        require(labels.all { it.isNotBlank() } && descriptions.all { it.isNotBlank() }) {
            "Day labels and descriptions must not be blank"
        }
        require(initial.all { it in 1..labels.size }) { "Initial day out of range 1..${labels.size}" }
        chosen.addAll(initial)

        orientation = VERTICAL
        setPaddingRelative(dp(8), dp(12), dp(8), dp(12))
        val columns = 7
        val rowCount = ceil(labels.size / columns.toDouble()).toInt()
        val columnGap = dp(3)
        val rowGap = dp(6)
        val minCellHeight = dp(48)
        val padH = dp(2)
        val padV = dp(6)

        for (rowIndex in 0 until rowCount) {
            val row = LinearLayout(context).apply {
                orientation = HORIZONTAL
                isBaselineAligned = false
            }
            for (col in 0 until columns) {
                val index = rowIndex * columns + col
                val lp = LayoutParams(0, WRAP_CONTENT, 1f).apply {
                    if (col > 0) marginStart = columnGap
                }
                if (index < labels.size) {
                    val day = index + 1
                    val cell = object : TextView(context) {
                        override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
                            super.onInitializeAccessibilityNodeInfo(info)
                            info.className = CheckBox::class.java.name
                            // Preserve the full localized label even when the short cell text is clipped.
                            info.contentDescription = this.contentDescription
                            info.isCheckable = true
                            info.isChecked = isSelected
                        }
                    }.apply {
                        tag = "day-$day"
                        text = labels[index]
                        contentDescription = descriptions[index]
                        gravity = Gravity.CENTER
                        includeFontPadding = false
                        setSingleLine()
                        ellipsize = TextUtils.TruncateAt.END
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                        minimumHeight = minCellHeight
                        setPaddingRelative(padH, padV, padH, padV)
                        isFocusable = true
                        isClickable = true
                        setOnClickListener { toggle(day, this) }
                    }
                    styleCell(cell, day in chosen)
                    cells.add(cell)
                    row.addView(cell, lp)
                } else {
                    row.addView(Space(context).apply {
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    }, lp)
                }
            }
            addView(row, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                if (rowIndex > 0) topMargin = rowGap
            })
        }
    }

    fun selection(): List<Int> = chosen.toList()

    fun dispose() {
        disposed = true
        for (cell in cells) {
            cell.setOnClickListener(null)
            cell.isEnabled = false
            cell.isClickable = false
        }
    }

    private fun toggle(day: Int, cell: TextView) {
        if (disposed) return
        if (!chosen.add(day)) chosen.remove(day)
        styleCell(cell, day in chosen)
        onReady(chosen.isNotEmpty())
    }

    private fun styleCell(cell: TextView, selected: Boolean) {
        cell.isSelected = selected
        cell.setTextColor(if (selected) onAccent else fg)
        cell.typeface = if (selected) boldFont else font
        val shape = GradientDrawable().apply {
            cornerRadius = cornerRadiusPx
            if (selected) {
                setColor(accent)
            } else {
                setColor(unselectedFill)
                setStroke(strokeWidth, unselectedStroke)
            }
        }
        val mask = GradientDrawable().apply {
            cornerRadius = cornerRadiusPx
            setColor(Color.WHITE)
        }
        cell.background = RippleDrawable(rippleColor, shape, mask)
    }

    private fun withAlpha(color: Int, alpha: Int): Int =
        (color and 0x00FFFFFF) or (alpha.coerceIn(0, 255) shl 24)

    private fun dp(value: Int): Int = (resources.displayMetrics.density * value).roundToInt()
}

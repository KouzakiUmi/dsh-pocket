package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.Context
import android.graphics.Typeface
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.NumberPicker
import java.time.YearMonth
import java.util.Locale

/**
 * The run-time editor's wheels: a 24-hour clock ([hour, minute]) when [first]
 * is null, otherwise a calendar date ([year, month, day], month 1..12) from
 * [first] through December 31 of first.year + 5.
 *
 * Only the content: the caller owns the sheet, the done key and the channel.
 * Dates are plain calendar numbers ([YearMonth] for month lengths, leap years
 * included); nothing here reads the system time zone, so changing it cannot
 * move a value. [onReady] reports false as soon as any wheel starts moving and
 * true once every wheel has settled, so a done key can wait for the value the
 * user actually sees. The inner text fields are blocked from focus: a tap on
 * the middle row never opens the keyboard or accepts typed digits.
 */
internal class NativeScheduleWheel(
    context: Context,
    initial: List<Int>,
    private val first: List<Int>?,
    labels: List<String>,
    fg: Int,
    font: Typeface,
    private val onReady: (Boolean) -> Unit,
) : LinearLayout(context) {
    private val pickers: List<NumberPicker>
    private val moving = mutableSetOf<NumberPicker>()
    private var ready = true
    private var disposed = false
    private var last: List<Int> = initial

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER
        isSaveEnabled = false
        val count = if (first == null) 2 else 3
        pickers = List(count) { index ->
            NumberPicker(context).apply {
                id = View.generateViewId()
                isSaveEnabled = false
                descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                contentDescription = labels.getOrNull(index)
                style(this, fg, font)
            }
        }
        if (first == null) {
            setRange(pickers[0], 0, 23, initial[0], wrap = true)
            setRange(pickers[1], 0, 59, initial[1], wrap = true)
            // Fixed ranges, so the padded labels never go out of step with them.
            pickers[0].displayedValues = Array(24) { pad(it) }
            pickers[1].displayedValues = Array(60) { pad(it) }
        } else {
            setRange(pickers[0], first[0], first[0] + YEARS, initial[0], wrap = false)
            clampDate(initial[1], initial[2])
        }
        for ((index, picker) in pickers.withIndex()) {
            addView(picker, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            picker.setOnScrollListener { view, state -> scrollChanged(view, state) }
            picker.setOnValueChangedListener { _, _, _ ->
                if (disposed) return@setOnValueChangedListener
                if (first != null && index < 2) clampDate(pickers[1].value, pickers[2].value)
                last = pickers.map { it.value }
            }
        }
        last = pickers.map { it.value }
    }

    /** What the wheels show now: [hour, minute] or [year, month, day]. */
    fun selection(): List<Int> = if (disposed) last else pickers.map { it.value }

    /** Stops reporting and lets go of the listeners. */
    fun dispose() {
        if (disposed) return
        last = pickers.map { it.value }
        disposed = true
        moving.clear()
        for (picker in pickers) {
            picker.setOnScrollListener(null)
            picker.setOnValueChangedListener(null)
            picker.isEnabled = false
        }
    }

    private fun scrollChanged(picker: NumberPicker, state: Int) {
        if (disposed) return
        if (state == NumberPicker.OnScrollListener.SCROLL_STATE_IDLE) moving.remove(picker) else moving.add(picker)
        val now = moving.isEmpty()
        if (now == ready) return
        ready = now
        onReady(now)
    }

    /**
     * Month and day ranges follow the chosen year and month: the first year
     * starts at the first month, the first month at the first day, and the
     * last day is the month's own length.
     */
    private fun clampDate(month: Int, day: Int) {
        val start = first ?: return
        val year = pickers[0].value
        val minMonth = if (year == start[0]) start[1] else 1
        setRange(pickers[1], minMonth, 12, month.coerceIn(minMonth, 12), wrap = false)
        val chosenMonth = pickers[1].value
        val minDay = if (year == start[0] && chosenMonth == start[1]) start[2] else 1
        val maxDay = YearMonth.of(year, chosenMonth).lengthOfMonth()
        setRange(pickers[2], minDay, maxDay, day.coerceIn(minDay, maxDay), wrap = false)
    }

    private fun setRange(picker: NumberPicker, min: Int, max: Int, value: Int, wrap: Boolean) {
        // Avoid even a transient inverted range when the first day is 31
        // and the previously selected month ended in February.
        if (min > picker.maxValue) picker.maxValue = max
        picker.minValue = min
        picker.maxValue = max
        picker.value = value.coerceIn(min, max)
        // A range change resets wrapping; dates stop at their ends.
        picker.wrapSelectorWheel = wrap
    }

    private companion object {
        const val YEARS = 5

        fun pad(value: Int) = String.format(Locale.ROOT, "%02d", value)

        fun style(picker: NumberPicker, fg: Int, font: Typeface) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) picker.setTextColor(fg)
            for (i in 0 until picker.childCount) {
                val child = picker.getChildAt(i)
                if (child is EditText) {
                    child.setTextColor(fg)
                    child.typeface = font
                    child.isFocusable = false
                    child.isCursorVisible = false
                }
            }
        }
    }
}

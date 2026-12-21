package io.github.kouzakiumi.dsh_pocket.nativeui

import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.test.InstrumentationTestCase
import android.view.ContextThemeWrapper
import android.view.View
import android.widget.LinearLayout
import android.widget.RadioButton
import kotlin.math.roundToInt

@Suppress("DEPRECATION")
class NativeModelPickerViewTest : InstrumentationTestCase() {
    private val surface = 0x14FFFFFF.toInt()
    private val primary = 0xFF60A5FA.toInt()
    private val colors = mapOf(
        "surface" to surface,
        "primary" to primary,
        "text" to Color.WHITE,
        "muted" to 0xFFA1A1AA.toInt(),
        "outline" to 0xFF3F3F46.toInt(),
    )

    private fun View.layoutAt(widthDp: Int, heightDp: Int) {
        val density = resources.displayMetrics.density
        measure(
            View.MeasureSpec.makeMeasureSpec((widthDp * density).roundToInt(), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec((heightDp * density).roundToInt(), View.MeasureSpec.EXACTLY),
        )
        layout(0, 0, measuredWidth, measuredHeight)
    }

    fun testTransparentPillGridEqualWidthOddSpanAndSelectionCallback() = runTestOnUiThread {
        val picks = mutableListOf<Pair<Int, String>>()
        val context = ContextThemeWrapper(instrumentation.targetContext, android.R.style.Theme_Material_Light)
        val density = context.resources.displayMetrics.density
        val picker = NativeModelPicker(context) { rev, id -> picks.add(rev to id) }

        // Root and ListView backgrounds are transparent with 12dp gap between pill rows.
        assertEquals(Color.TRANSPARENT, (picker.background as ColorDrawable).color)
        assertEquals(Color.TRANSPARENT, (picker.listView.background as ColorDrawable).color)
        assertEquals((12 * density).roundToInt(), picker.listView.dividerHeight)

        // 5 plain-title models in 2 columns -> 3 rows, 52dp each, odd last pill spans full width.
        val models = (1..5).map { mapOf("id" to "m$it", "label" to "Model $it") }
        picker.render(
            mapOf(
                "revision" to 1,
                "models" to models,
                "current" to "m2",
                "compact" to true,
                "columns" to 2,
                "colors" to colors,
            ),
        )
        picker.layoutAt(320, 220)
        assertEquals(3, picker.listView.childCount)

        val row0 = picker.listView.getChildAt(0) as LinearLayout
        val pill0 = row0.getChildAt(0)
        val gap0 = row0.getChildAt(1)
        val pill1 = row0.getChildAt(2)
        assertEquals((52 * density).roundToInt(), row0.measuredHeight)
        assertEquals(View.VISIBLE, gap0.visibility)
        assertEquals(View.VISIBLE, pill1.visibility)
        assertTrue(kotlin.math.abs(pill0.measuredWidth - pill1.measuredWidth) <= 1)
        val shape = pill0.background.current as GradientDrawable
        assertEquals(row0.measuredHeight / 2f, shape.cornerRadius, 0.5f)
        assertEquals(surface, shape.color!!.defaultColor)

        val node1 = pill1.createAccessibilityNodeInfo()
        assertEquals(RadioButton::class.java.name, node1.className)
        assertTrue(node1.isCheckable)
        assertTrue(node1.isChecked)

        // Clicking an unselected pill invokes callback with (revision, id); active pill is a no-op.
        pill1.performClick()
        assertTrue(picks.isEmpty())
        pill0.performClick()
        assertEquals(listOf(1 to "m1"), picks)

        // Odd trailing item spans full width.
        val row2 = picker.listView.getChildAt(2) as LinearLayout
        assertEquals(View.GONE, row2.getChildAt(1).visibility)
        assertEquals(View.GONE, row2.getChildAt(2).visibility)
        assertEquals(row2.measuredWidth, row2.getChildAt(0).measuredWidth)

        // Large text scale forces 1 column and non-compact height.
        picker.render(
            mapOf(
                "revision" to 2,
                "models" to models,
                "current" to "m1",
                "compact" to true,
                "columns" to 2,
                "textScale" to 1.5,
                "colors" to colors,
            ),
        )
        picker.layoutAt(320, 400)
        val largeRow = picker.listView.getChildAt(0) as LinearLayout
        assertEquals(View.GONE, largeRow.getChildAt(2).visibility)
        assertTrue(largeRow.measuredHeight >= (68 * density).roundToInt())
        picker.dispose()
    }
}

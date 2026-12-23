package io.github.kouzakiumi.dsh_pocket.nativeui

import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.test.InstrumentationTestCase
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.View
import android.widget.TextView
import android.widget.LinearLayout
import android.widget.RadioButton
import kotlin.math.roundToInt

@Suppress("DEPRECATION")
class NativeModelPickerViewTest : InstrumentationTestCase() {
    // A detached TextView may resolve its alignment to GRAVITY before it
    // gets a layout direction. Check the effective alignment in either case.
    private fun assertLabelAlignment(view: TextView, start: Boolean) {
        val gravity = if (start) Gravity.START else Gravity.CENTER_HORIZONTAL
        assertEquals(gravity, view.gravity and Gravity.RELATIVE_HORIZONTAL_GRAVITY_MASK)
        if (view.textAlignment != View.TEXT_ALIGNMENT_GRAVITY) {
            assertEquals(if (start) View.TEXT_ALIGNMENT_VIEW_START else View.TEXT_ALIGNMENT_CENTER, view.textAlignment)
        }
    }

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

    fun testOnlySelectedDshCardsRepaint() = runTestOnUiThread {
        val context = ContextThemeWrapper(instrumentation.targetContext, android.R.style.Theme_Material_Light)
        val picks = mutableListOf<Pair<Int, String>>()
        val picker = NativeModelPicker(context) { rev, id -> picks.add(rev to id) }
        val models = (1..4).map { mapOf("id" to "m$it", "label" to "M$it") }
        val data = mapOf("models" to models, "colors" to colors, "columns" to 2,
            "dshRowHeights" to intArrayOf(60, 60))
        picker.render(data + mapOf("revision" to 1, "current" to "m1"))
        picker.layoutAt(360, 160)
        fun card(row: Int, child: Int) = (picker.listView.getChildAt(row) as LinearLayout).getChildAt(child)
        val first = card(0, 0).background
        val second = card(0, 2).background
        val third = card(1, 0)
        val unchanged = third.background
        picker.render(data + mapOf("revision" to 2, "current" to "m2"))
        picker.layoutAt(360, 160)
        assertNotSame(first, card(0, 0).background)
        assertNotSame(second, card(0, 2).background)
        assertSame(third, card(1, 0))
        assertSame(unchanged, third.background)
        third.performClick()
        assertEquals(listOf(2 to "m3"), picks)
        val refresh = data + mapOf("current" to "m2", "revision" to 3, "enabled" to false)
        picker.render(refresh)
        third.performClick()
        assertEquals(1, picks.size)
        assertEquals(1f, picker.listView.alpha, 0f)
        picker.render(data + mapOf("revision" to 4, "current" to "m2"))
        assertSame(unchanged, third.background)
        third.performClick()
        assertEquals(4 to "m3", picks.last())
        picker.dispose()
    }

    fun testDshUsesMeasuredRowsAndThemeShapeAtLargeScale() = runTestOnUiThread {
        val context = ContextThemeWrapper(instrumentation.targetContext, android.R.style.Theme_Material_Light)
        val picks = mutableListOf<Pair<Int, String>>()
        val picker = NativeModelPicker(context) { rev, id -> picks.add(rev to id) }
        val style = mapOf("shape" to "bevel", "radius" to 8, "stroke" to Color.CYAN, "width" to 1, "rim" to 0)
        val models = (1..3).map { mapOf("id" to "m$it", "label" to "M$it") }
        picker.render(mapOf(
            "revision" to 1, "models" to models, "current" to "m1", "textScale" to 2.0,
            "columns" to 2, "colors" to colors + ("cardStyle" to style), "dshRowHeights" to intArrayOf(85, 72),
        ))
        picker.layoutAt(360, 180)
        assertEquals(2, picker.listView.adapter.count)
        val row = picker.listView.getChildAt(0) as LinearLayout
        val card = row.getChildAt(0) as LinearLayout
        card.performClick()
        assertEquals(listOf(1 to "m1"), picks)
        assertEquals((85 * context.resources.displayMetrics.density).roundToInt(), row.height)
        val title = (card.getChildAt(0) as LinearLayout).getChildAt(0) as TextView
        assertLabelAlignment(title, start = true)
        assertEquals(Color.WHITE, title.currentTextColor)
        assertEquals(View.GONE, card.getChildAt(1).visibility)
        val image = android.graphics.Bitmap.createBitmap(card.width, card.height, android.graphics.Bitmap.Config.ARGB_8888)
        // View.draw sets the background bounds on the first draw after layout.
        card.draw(android.graphics.Canvas(image))
        assertEquals(0, Color.alpha(image.getPixel(0, 0)))
        // The top edge starts after the bevel cut, much earlier than a stadium arc.
        assertTrue(Color.alpha(image.getPixel((12 * context.resources.displayMetrics.density).roundToInt(), 0)) > 0)
    }

    fun testAgentCardDescriptionAndCheckResetOnPillReuse() = runTestOnUiThread {
        val context = ContextThemeWrapper(instrumentation.targetContext, android.R.style.Theme_Material_Light)
        val picker = NativeModelPicker(context) { _, _ -> }
        val models = (1..2).map { mapOf("id" to "m$it", "label" to "Model $it", "description" to "Demo") }
        val model = mapOf("models" to models, "current" to "m1", "colors" to colors, "columns" to 2)
        picker.render(model + mapOf("revision" to 1, "agentCards" to true))
        val adapter = picker.listView.adapter
        assertEquals(2, adapter.count)
        val row = adapter.getView(0, null, picker.listView) as LinearLayout
        val card = row.getChildAt(0) as LinearLayout
        val labels = card.getChildAt(0) as LinearLayout
        val detail = labels.getChildAt(1) as TextView
        assertEquals(2, detail.maxLines)
        assertLabelAlignment(detail, start = true)
        assertEquals(View.VISIBLE, card.getChildAt(1).visibility)
        assertEquals(View.GONE, row.getChildAt(2).visibility)
        picker.render(model + ("revision" to 2))
        assertEquals(1, adapter.count)
        assertSame(row, adapter.getView(0, row, picker.listView))
        assertEquals(View.GONE, card.getChildAt(1).visibility)
        assertEquals(View.VISIBLE, row.getChildAt(2).visibility)
        assertEquals(1, detail.maxLines)
        assertLabelAlignment(detail, start = false)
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

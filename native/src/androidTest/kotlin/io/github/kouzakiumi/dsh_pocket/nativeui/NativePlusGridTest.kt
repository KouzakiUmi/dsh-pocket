package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.Typeface
import android.os.SystemClock
import android.test.InstrumentationTestCase
import android.view.ContextThemeWrapper
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.roundToInt

@Suppress("DEPRECATION")
class NativePlusGridTest : InstrumentationTestCase() {
    private fun data(revision: Int, tools: Int, labelSize: Double = 14.0) = mapOf(
        "revision" to revision,
        "builtinCount" to 5,
        "labelColor" to 0xff010203L,
        "labelSize" to labelSize,
        "tiles" to List(5 + tools) {
            mapOf("label" to "Long label $it", "icon" to 0xe012, "fill" to 0xffbbccddL, "fg" to -1)
        },
    )

    private fun NativePlusGrid.layoutNarrow() {
        val density = resources.displayMetrics.density
        measure(
            View.MeasureSpec.makeMeasureSpec((288 * density).roundToInt(), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec((108 * density).roundToInt(), View.MeasureSpec.EXACTLY),
        )
        layout(0, 0, measuredWidth, measuredHeight)
    }

    fun testPlusGridNarrowRtlLargeLabelsAndHeight() = runTestOnUiThread {
        val context = object : ContextThemeWrapper(instrumentation.targetContext, android.R.style.Theme_Material) {
            override fun getApplicationInfo() = ApplicationInfo(super.getApplicationInfo()).apply {
                flags = flags or ApplicationInfo.FLAG_SUPPORTS_RTL
            }
        }
        val heights = mutableListOf<Double>()
        val picks = mutableListOf<Any?>()
        val grid = NativePlusGrid(context, { _, args -> picks.add(args["index"]) }, { heights.add(it) })
        grid.layoutDirection = View.LAYOUT_DIRECTION_RTL
        grid.render(data(1, 5), Typeface.SERIF, Typeface.MONOSPACE)
        grid.layoutNarrow()
        // 288dp inner width at 14sp -> 4 columns: 5 builtins wrap into 2 rows,
        // 5 plugin tools into 2 rows below them.
        assertEquals(4, grid.childCount)
        val fourRowHeight = heights.single()
        assertTrue(fourRowHeight > 200)
        val first = grid.getChildAt(0) as LinearLayout
        assertEquals(4, first.childCount)
        val cell = first.getChildAt(0) as LinearLayout
        assertTrue(cell.left > first.getChildAt(3).left)
        assertTrue(abs(cell.width - first.getChildAt(3).width) <= 1)
        assertEquals(Button::class.java.name, cell.accessibilityClassName)
        assertEquals("Long label 0", cell.contentDescription)
        val icon = cell.getChildAt(0) as TextView
        assertEquals(icon.width, icon.height)
        assertTrue(icon.width in 1..cell.width)
        assertEquals(Typeface.MONOSPACE, icon.typeface)
        val label = cell.getChildAt(1) as TextView
        assertEquals(1, label.lineCount)
        assertEquals(0xff010203.toInt(), label.currentTextColor)
        assertEquals(Typeface.SERIF, label.typeface)

        // Second builtin row: 1 real tile aligned to column 0 + 3 inert fillers.
        val builtinRest = grid.getChildAt(1) as LinearLayout
        assertEquals(4, builtinRest.childCount)
        assertTrue(builtinRest.getChildAt(0).isClickable)
        assertEquals("Long label 4", (builtinRest.getChildAt(0) as LinearLayout).contentDescription)
        assertFalse(builtinRest.getChildAt(1).isClickable)
        // First plugin row starts with global index 5 on the next row.
        val pluginRow = grid.getChildAt(2) as LinearLayout
        assertEquals("Long label 5", (pluginRow.getChildAt(0) as LinearLayout).contentDescription)
        assertEquals(4, (grid.getChildAt(3) as LinearLayout).childCount)
        assertFalse((grid.getChildAt(3) as LinearLayout).getChildAt(1).isClickable)

        // Large labels (>= 24 logical px) drop to 2 columns and more rows.
        grid.render(data(2, 5, labelSize = 28.0), Typeface.SERIF, Typeface.MONOSPACE)
        grid.layoutNarrow()
        assertEquals(6, grid.childCount)
        assertEquals(2, (grid.getChildAt(0) as LinearLayout).childCount)
        assertTrue(heights.last() > fourRowHeight)

        // Measured width change reflows without a fresh render call: at 18.2sp
        // 288dp gives 3 columns (5 builtins + 4 tools -> 2 + 2 rows), while
        // 358dp gives 4 columns (2 + 1 = 3 rows).
        grid.render(data(3, 4, labelSize = 18.2), Typeface.DEFAULT, Typeface.DEFAULT)
        grid.layoutNarrow()
        assertEquals(4, grid.childCount)
        val density = context.resources.displayMetrics.density
        grid.measure(
            View.MeasureSpec.makeMeasureSpec((358 * density).roundToInt(), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        assertEquals(3, grid.childCount)
        assertTrue(picks.isEmpty())
        grid.dispose()
    }

    fun testPlusGridDragWithinTileCancelsOnlyThatGesture() {
        val intent = Intent(instrumentation.targetContext, MessageTouchActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val activity = instrumentation.startActivitySync(intent)
        val picks = mutableListOf<Any?>()
        lateinit var cell: View
        try {
            runTestOnUiThread {
                val grid = NativePlusGrid(activity, { _, args -> picks.add(args["index"]) }, {})
                grid.render(data(1, 0), Typeface.DEFAULT, Typeface.DEFAULT)
                grid.render(data(1, 0) + ("labelColor" to 0xffaabbccL), Typeface.SERIF, Typeface.DEFAULT)
                cell = (grid.getChildAt(0) as LinearLayout).getChildAt(0)
                val label = (cell as LinearLayout).getChildAt(1) as TextView
                assertEquals(0xffaabbcc.toInt(), label.currentTextColor)
                activity.setContentView(grid)
            }
            instrumentation.waitForIdleSync()
            fun gesture(drag: Boolean, end: Int) {
                runTestOnUiThread {
                    val down = SystemClock.uptimeMillis()
                    val start = cell.height / 2f
                    val stop = if (drag) start + ViewConfiguration.get(activity).scaledTouchSlop + 2 else start
                    assertTrue(start > 0 && stop < cell.height)
                    fun send(action: Int, y: Float) {
                        val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, cell.width / 2f, y, 0)
                        try {
                            assertTrue(cell.dispatchTouchEvent(event))
                        } finally {
                            event.recycle()
                        }
                    }
                    send(MotionEvent.ACTION_DOWN, start)
                    if (drag) send(MotionEvent.ACTION_MOVE, stop)
                    send(end, stop)
                }
                instrumentation.waitForIdleSync()
            }
            gesture(true, MotionEvent.ACTION_UP)
            gesture(false, MotionEvent.ACTION_CANCEL)
            assertTrue(picks.isEmpty())
            runTestOnUiThread { assertTrue(cell.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null)) }
            assertEquals(listOf(0), picks)
            gesture(false, MotionEvent.ACTION_UP)
            assertEquals(listOf(0, 0), picks)
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
        }
    }

    fun testPlusGridGlobalIndexAndRetiredButtons() = runTestOnUiThread {
        val calls = mutableListOf<Pair<String, Map<String, Any>>>()
        val grid = NativePlusGrid(instrumentation.targetContext, { method, args -> calls.add(method to args) }, {})
        grid.render(data(1, 5), Typeface.DEFAULT, Typeface.DEFAULT)
        // 4 columns: rows 0-1 are builtins, rows 2-3 are plugins (index 9 starts row 3).
        val old = (grid.getChildAt(3) as LinearLayout).getChildAt(0)
        old.performClick()
        grid.render(data(2, 1), Typeface.DEFAULT, Typeface.DEFAULT)
        old.performClick()
        grid.render(data(1, 5), Typeface.DEFAULT, Typeface.DEFAULT)
        val current = (grid.getChildAt(2) as LinearLayout).getChildAt(0)
        current.performClick()
        grid.dispose()
        current.performClick()
        assertEquals(
            listOf("pick" to mapOf("revision" to 1, "index" to 9), "pick" to mapOf("revision" to 2, "index" to 5)),
            calls,
        )
    }
}

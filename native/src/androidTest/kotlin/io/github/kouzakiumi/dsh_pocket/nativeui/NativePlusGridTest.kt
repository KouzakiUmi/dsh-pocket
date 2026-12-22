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
    private fun data(revision: Int, tools: Int) = mapOf(
        "revision" to revision,
        "builtinCount" to 5,
        "labelColor" to 0xff010203L,
        "labelSize" to 28.0,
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
        val grid = NativePlusGrid(context, { _, _ -> fail() }, { heights.add(it) })
        grid.layoutDirection = View.LAYOUT_DIRECTION_RTL
        grid.render(data(1, 5), Typeface.SERIF, Typeface.MONOSPACE)
        grid.layoutNarrow()
        assertEquals(3, grid.childCount)
        assertTrue(heights.single() > 300)
        val first = grid.getChildAt(0) as LinearLayout
        val cell = first.getChildAt(0) as LinearLayout
        assertTrue(cell.left > first.getChildAt(4).left)
        assertTrue(abs(cell.width - first.getChildAt(4).width) <= 1)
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
        val last = grid.getChildAt(2) as LinearLayout
        assertEquals(4, last.childCount)
        assertFalse(last.getChildAt(1).isClickable)
        grid.render(data(2, 0), Typeface.DEFAULT, Typeface.DEFAULT)
        grid.layoutNarrow()
        assertEquals(1, grid.childCount)
        assertTrue(heights.last() < heights.first())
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
        val old = (grid.getChildAt(2) as LinearLayout).getChildAt(0)
        old.performClick()
        grid.render(data(2, 1), Typeface.DEFAULT, Typeface.DEFAULT)
        old.performClick()
        grid.render(data(1, 5), Typeface.DEFAULT, Typeface.DEFAULT)
        val current = (grid.getChildAt(1) as LinearLayout).getChildAt(0)
        current.performClick()
        grid.dispose()
        current.performClick()
        assertEquals(
            listOf("pick" to mapOf("revision" to 1, "index" to 9), "pick" to mapOf("revision" to 2, "index" to 5)),
            calls,
        )
    }
}

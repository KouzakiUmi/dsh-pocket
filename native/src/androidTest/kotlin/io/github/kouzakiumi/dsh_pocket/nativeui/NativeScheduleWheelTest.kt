package io.github.kouzakiumi.dsh_pocket.nativeui

import android.graphics.Typeface
import android.os.SystemClock
import android.test.InstrumentationTestCase
import android.view.ContextThemeWrapper
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.EditText
import android.widget.NumberPicker
import java.util.TimeZone
import kotlin.math.roundToInt

@Suppress("DEPRECATION")
class NativeScheduleWheelTest : InstrumentationTestCase() {
    private val readiness = mutableListOf<Boolean>()

    private fun wheel(initial: List<Int>, first: List<Int>?, labels: List<String>): NativeScheduleWheel {
        var made: NativeScheduleWheel? = null
        instrumentation.runOnMainSync {
            val context = ContextThemeWrapper(instrumentation.targetContext, android.R.style.Theme_Material_Light)
            made = NativeScheduleWheel(context, initial, first, labels, 0xff222222.toInt(), Typeface.DEFAULT) {
                readiness.add(it)
            }
            layout(made!!, widthDp = 320, heightDp = 200)
        }
        return made!!
    }

    private fun picker(wheel: NativeScheduleWheel, index: Int) = wheel.getChildAt(index) as NumberPicker

    private fun range(picker: NumberPicker) = picker.minValue..picker.maxValue

    private fun selection(wheel: NativeScheduleWheel): List<Int> {
        var value = emptyList<Int>()
        instrumentation.runOnMainSync { value = wheel.selection() }
        return value
    }

    /** One accessibility step, then the snap animation driven to its end. */
    private fun step(wheel: NativeScheduleWheel, index: Int, forward: Boolean) {
        val action = if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        instrumentation.runOnMainSync {
            val provider = picker(wheel, index).accessibilityNodeProvider
                ?: throw AssertionError("NumberPicker must use the selector wheel")
            assertTrue(provider.performAction(View.NO_ID, action, null))
        }
        settle(wheel)
    }

    private fun settle(wheel: NativeScheduleWheel) {
        repeat(50) {
            SystemClock.sleep(16)
            instrumentation.runOnMainSync {
                for (i in 0 until wheel.childCount) wheel.getChildAt(i).computeScroll()
            }
        }
    }

    fun testClockShowsInitialTwentyFourHourValuesWithLabels() {
        val wheel = wheel(listOf(23, 59), null, listOf("小时", "分钟"))
        instrumentation.runOnMainSync {
            assertEquals(2, wheel.childCount)
            val hour = picker(wheel, 0)
            val minute = picker(wheel, 1)
            assertEquals(0..23, range(hour))
            assertEquals(0..59, range(minute))
            assertTrue(hour.wrapSelectorWheel)
            assertTrue(minute.wrapSelectorWheel)
            assertEquals("23", hour.displayedValues[hour.value])
            assertEquals("05", minute.displayedValues[5])
            assertEquals("小时", hour.contentDescription)
            assertEquals("分钟", minute.contentDescription)
        }
        assertEquals(listOf(23, 59), selection(wheel))
        step(wheel, 0, forward = true)
        assertEquals(listOf(0, 59), selection(wheel))
    }

    fun testDateBoundsStartAtFirstAndEndFiveYearsLater() {
        val first = listOf(2026, 12, 31)
        val start = wheel(first, first, listOf("年", "月", "日"))
        instrumentation.runOnMainSync {
            assertEquals(3, start.childCount)
            assertEquals(2026..2031, range(picker(start, 0)))
            assertEquals(12..12, range(picker(start, 1)))
            assertEquals(31..31, range(picker(start, 2)))
            for (i in 0 until 3) assertFalse(picker(start, i).wrapSelectorWheel)
            assertEquals("日", picker(start, 2).contentDescription)
        }
        assertEquals(first, selection(start))

        val end = wheel(listOf(2031, 12, 31), first, listOf("年", "月", "日"))
        instrumentation.runOnMainSync {
            assertEquals(1..12, range(picker(end, 1)))
            assertEquals(1..31, range(picker(end, 2)))
        }
        assertEquals(listOf(2031, 12, 31), selection(end))
        instrumentation.runOnMainSync {
            val provider = picker(end, 0).accessibilityNodeProvider!!
            assertFalse("the last year is the end", provider.performAction(View.NO_ID, AccessibilityNodeInfo.ACTION_SCROLL_FORWARD, null))
        }
        assertEquals(listOf(2031, 12, 31), selection(end))
    }

    fun testSwitchingYearAndMonthClampsDaysIncludingLeapYears() {
        val wheel = wheel(listOf(2028, 1, 31), listOf(2027, 2, 15), listOf("年", "月", "日"))
        instrumentation.runOnMainSync {
            assertEquals(1..12, range(picker(wheel, 1)))
            assertEquals(1..31, range(picker(wheel, 2)))
        }
        step(wheel, 1, forward = true)
        assertEquals("2028 is a leap year", listOf(2028, 2, 29), selection(wheel))
        instrumentation.runOnMainSync { assertEquals(1..29, range(picker(wheel, 2))) }
        step(wheel, 0, forward = true)
        assertEquals(listOf(2029, 2, 28), selection(wheel))
        instrumentation.runOnMainSync { assertEquals(1..28, range(picker(wheel, 2))) }
        step(wheel, 0, forward = false)
        step(wheel, 0, forward = false)
        assertEquals(listOf(2027, 2, 28), selection(wheel))
        instrumentation.runOnMainSync {
            assertEquals("the first year starts at the first month", 2..12, range(picker(wheel, 1)))
            assertEquals("the first month starts at the first day", 15..28, range(picker(wheel, 2)))
        }
        step(wheel, 1, forward = true)
        assertEquals(listOf(2027, 3, 28), selection(wheel))
        instrumentation.runOnMainSync { assertEquals(1..31, range(picker(wheel, 2))) }
    }

    fun testSystemTimeZoneDoesNotMoveCalendarValues() {
        val saved = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("Pacific/Kiritimati"))
            val date = wheel(listOf(2026, 12, 31), listOf(2026, 12, 31), listOf("年", "月", "日"))
            TimeZone.setDefault(TimeZone.getTimeZone("Pacific/Pago_Pago"))
            assertEquals(listOf(2026, 12, 31), selection(date))
            val clock = wheel(listOf(0, 0), null, listOf("小时", "分钟"))
            TimeZone.setDefault(TimeZone.getTimeZone("Asia/Kolkata"))
            assertEquals(listOf(0, 0), selection(clock))
        } finally {
            TimeZone.setDefault(saved)
        }
    }

    fun testReadyIsFalseWhileDraggingAndTrueOnceSettled() {
        val wheel = wheel(listOf(12, 30), null, listOf("小时", "分钟"))
        assertTrue(readiness.isEmpty())
        drag(wheel, 1, release = true)
        assertEquals(listOf(false, true), readiness)
        settle(wheel)
        assertEquals(listOf(false, true), readiness)
    }

    fun testCenterTapNeverOpensTheTextField() {
        val wheel = wheel(listOf(8, 15), null, listOf("小时", "分钟"))
        instrumentation.runOnMainSync {
            for (i in 0 until wheel.childCount) {
                val picker = picker(wheel, i)
                assertEquals(ViewGroup.FOCUS_BLOCK_DESCENDANTS, picker.descendantFocusability)
                picker.performClick()
                for (c in 0 until picker.childCount) {
                    val child = picker.getChildAt(c)
                    if (child is EditText) {
                        assertFalse(child.isFocusable)
                        assertFalse(child.hasFocus())
                    }
                }
            }
        }
        assertEquals(listOf(8, 15), selection(wheel))
        assertTrue(readiness.isEmpty())
    }

    fun testNarrowScreenKeepsEveryColumnUsable() {
        val wheel = wheel(listOf(2027, 6, 15), listOf(2026, 1, 1), listOf("年", "月", "日"))
        instrumentation.runOnMainSync {
            layout(wheel, widthDp = 240, heightDp = 180)
            var right = 0
            for (i in 0 until wheel.childCount) {
                val child = wheel.getChildAt(i)
                assertTrue("column $i must have width", child.width > 0)
                assertTrue("column $i must have height", child.height > 0)
                assertTrue(child.left >= right)
                right = child.right
            }
            assertTrue(right <= wheel.width)
        }
        step(wheel, 2, forward = true)
        assertEquals(listOf(2027, 6, 16), selection(wheel))
    }

    fun testDisposeStopsReportsAndKeepsTheLastSelection() {
        val wheel = wheel(listOf(2028, 2, 29), listOf(2026, 1, 1), listOf("年", "月", "日"))
        instrumentation.runOnMainSync { wheel.dispose() }
        drag(wheel, 0, release = false)
        assertTrue(readiness.isEmpty())
        instrumentation.runOnMainSync {
            for (i in 0 until wheel.childCount) assertFalse(picker(wheel, i).isEnabled)
            wheel.dispose()
        }
        assertEquals(listOf(2028, 2, 29), selection(wheel))
    }

    /** A slow drag of three touch slops: it scrolls, and lifting does not fling. */
    private fun drag(wheel: NativeScheduleWheel, index: Int, release: Boolean) {
        instrumentation.runOnMainSync {
            val picker = picker(wheel, index)
            val x = picker.width / 2f
            val y = picker.height / 2f
            val distance = ViewConfiguration.get(picker.context).scaledTouchSlop * 3f
            val down = SystemClock.uptimeMillis()
            val events = buildList {
                add(MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, x, y, 0))
                add(MotionEvent.obtain(down, down + 400, MotionEvent.ACTION_MOVE, x, y + distance, 0))
                add(MotionEvent.obtain(down, down + 2_000, MotionEvent.ACTION_MOVE, x, y + distance, 0))
                if (release) add(MotionEvent.obtain(down, down + 2_400, MotionEvent.ACTION_UP, x, y + distance, 0))
            }
            for (event in events) {
                picker.dispatchTouchEvent(event)
                if (event.actionMasked == MotionEvent.ACTION_MOVE && event.eventTime == down + 400 && picker.isEnabled) {
                    assertEquals("dragging must report not ready", false, readiness.lastOrNull())
                }
                event.recycle()
            }
        }
    }

    private fun layout(view: View, widthDp: Int, heightDp: Int) {
        val density = view.resources.displayMetrics.density
        val width = (widthDp * density).roundToInt()
        val height = (heightDp * density).roundToInt()
        view.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.AT_MOST),
        )
        view.layout(0, 0, view.measuredWidth, view.measuredHeight)
    }
}

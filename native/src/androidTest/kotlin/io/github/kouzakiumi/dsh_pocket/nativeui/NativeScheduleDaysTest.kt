package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.res.Configuration
import android.graphics.Typeface
import android.test.InstrumentationTestCase
import android.view.ContextThemeWrapper
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.Space
import kotlin.math.roundToInt

@Suppress("DEPRECATION")
class NativeScheduleDaysTest : InstrumentationTestCase() {
    private val weekLabels = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")
    private val weekDescriptions = listOf("星期一", "星期二", "星期三", "星期四", "星期五", "星期六", "星期日")
    private val monthLabels = (1..31).map { "$it" }
    private val monthDescriptions = (1..31).map { "每月 $it 日" }

    private fun layoutAt(view: View, widthDp: Int) {
        val density = view.resources.displayMetrics.density
        val width = (widthDp * density).roundToInt()
        view.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        view.layout(0, 0, view.measuredWidth, view.measuredHeight)
    }

    private fun assertDayNode(view: View, description: String, checked: Boolean) {
        val node = view.createAccessibilityNodeInfo()
        assertEquals(CheckBox::class.java.name, node.className.toString())
        assertTrue(node.isCheckable)
        assertEquals(checked, node.isChecked)
        assertEquals(description, node.contentDescription?.toString())
    }

    private fun makeDays(
        initial: List<Int>,
        labels: List<String> = weekLabels,
        descriptions: List<String> = weekDescriptions,
        fontScale: Float = 1f,
        onReady: (Boolean) -> Unit,
    ): NativeScheduleDays {
        val base = instrumentation.targetContext
        val config = Configuration(base.resources.configuration).apply { this.fontScale = fontScale }
        val context = ContextThemeWrapper(base.createConfigurationContext(config), android.R.style.Theme_Material_Light)
        return NativeScheduleDays(
            context = context,
            initial = initial,
            labels = labels,
            descriptions = descriptions,
            fg = 0xff111111.toInt(),
            accent = 0xff2563eb.toInt(),
            onAccent = 0xffffffff.toInt(),
            font = Typeface.DEFAULT,
            onReady = onReady,
        )
    }

    fun testEmptySelectionToggleAndImmutableInitialInput() = runTestOnUiThread {
        val initial = mutableListOf(5, 2, 5)
        val ready = mutableListOf<Boolean>()
        val days = makeDays(initial, onReady = ready::add)
        layoutAt(days, widthDp = 320)

        assertEquals(1, days.childCount)
        assertEquals(7, (days.getChildAt(0) as ViewGroup).childCount)
        assertEquals(listOf(2, 5), days.selection())

        val day2 = days.findViewWithTag<View>("day-2")
        val day5 = days.findViewWithTag<View>("day-5")
        val day7 = days.findViewWithTag<View>("day-7")
        assertDayNode(day2, "星期二", checked = true)
        assertDayNode(day5, "星期五", checked = true)
        assertDayNode(day7, "星期日", checked = false)

        assertTrue(day5.performClick())
        assertEquals(listOf(2), days.selection())
        assertEquals(listOf(true), ready)
        assertDayNode(day5, "星期五", checked = false)

        assertTrue(day2.performClick())
        assertEquals(emptyList<Int>(), days.selection())
        assertEquals(listOf(true, false), ready)
        assertDayNode(day2, "星期二", checked = false)

        assertTrue(day7.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null))
        assertEquals(listOf(7), days.selection())
        assertEquals(listOf(true, false, true), ready)
        assertDayNode(day7, "星期日", checked = true)

        assertEquals(listOf(5, 2, 5), initial)
        initial.add(1)
        assertEquals(listOf(7), days.selection())
    }

    fun testMonthGrid31DaysNarrowLayoutAndAscendingSelection() = runTestOnUiThread {
        for (scale in listOf(1f, 1.5f)) {
            val ready = mutableListOf<Boolean>()
            val days = makeDays(
                initial = emptyList(),
                labels = monthLabels,
                descriptions = monthDescriptions,
                fontScale = scale,
                onReady = ready::add,
            )
            layoutAt(days, widthDp = 280)

            assertEquals(5, days.childCount)
            assertEquals(emptyList<Int>(), days.selection())
            for (r in 0 until days.childCount) {
                val row = days.getChildAt(r) as LinearLayout
                assertEquals(7, row.childCount)
                for (c in 0 until row.childCount) {
                    val cell = row.getChildAt(c)
                    assertTrue(cell.width > 0)
                    if (r < 4 || c < 3) {
                        assertTrue(cell.height > 0)
                        assertTrue(cell.isClickable)
                    } else {
                        assertTrue(cell is Space)
                        assertFalse(cell.isClickable)
                    }
                    if (c > 0) {
                        assertTrue(cell.left > row.getChildAt(c - 1).left)
                    }
                }
            }

            assertTrue(days.findViewWithTag<View>("day-31").performClick())
            assertTrue(days.findViewWithTag<View>("day-1").performClick())
            assertTrue(days.findViewWithTag<View>("day-15").performClick())
            assertEquals(listOf(1, 15, 31), days.selection())
            assertEquals(listOf(true, true, true), ready)
            assertDayNode(days.findViewWithTag("day-31"), "每月 31 日", checked = true)

            assertTrue(days.findViewWithTag<View>("day-1").performClick())
            assertTrue(days.findViewWithTag<View>("day-15").performClick())
            assertTrue(days.findViewWithTag<View>("day-31").performClick())
            assertEquals(emptyList<Int>(), days.selection())
            assertEquals(false, ready.last())
        }
    }

    fun testDisposeIgnoresClicksAndRejectsInvalidInputs() = runTestOnUiThread {
        for (attempt in listOf<() -> Unit>(
            { makeDays(emptyList(), labels = weekLabels.drop(1), descriptions = weekDescriptions.drop(1)) {} },
            { makeDays(emptyList(), labels = weekLabels, descriptions = weekDescriptions.drop(1)) {} },
            { makeDays(emptyList(), labels = listOf("") + weekLabels.drop(1), descriptions = weekDescriptions) {} },
            { makeDays(emptyList(), labels = weekLabels, descriptions = listOf(" ") + weekDescriptions.drop(1)) {} },
            { makeDays(listOf(0)) {} },
            { makeDays(listOf(8)) {} },
            { makeDays(listOf(32), labels = monthLabels, descriptions = monthDescriptions) {} },
        )) {
            try {
                attempt()
                fail("Expected IllegalArgumentException")
            } catch (_: IllegalArgumentException) {
            }
        }

        val ready = mutableListOf<Boolean>()
        val days = makeDays(listOf(3), onReady = ready::add)
        layoutAt(days, widthDp = 320)
        val day1 = days.findViewWithTag<View>("day-1")
        val day3 = days.findViewWithTag<View>("day-3")

        days.dispose()
        assertFalse(day1.isEnabled)
        assertFalse(day1.isClickable)
        assertFalse(day3.isEnabled)
        assertFalse(day3.isClickable)

        day1.performClick()
        day3.performClick()
        day1.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null)
        day3.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null)
        assertEquals(listOf(3), days.selection())
        assertTrue(ready.isEmpty())
    }
}

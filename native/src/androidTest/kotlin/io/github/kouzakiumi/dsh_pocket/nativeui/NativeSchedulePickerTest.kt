package io.github.kouzakiumi.dsh_pocket.nativeui

import android.graphics.Typeface
import android.test.InstrumentationTestCase
import android.view.ContextThemeWrapper
import android.view.View
import java.time.DateTimeException

@Suppress("DEPRECATION")
class NativeSchedulePickerTest : InstrumentationTestCase() {
    private val base = mapOf(
        "viewEpoch" to 1, "title" to "日期", "backLabel" to "返回", "doneLabel" to "完成",
        "mode" to "monthly", "initial" to listOf(31), "labels" to (1..31).map { "$it" },
        "descriptions" to (1..31).map { "$it 日" },
    )

    fun testSchedulePickerEmptyDaysRebindAndSingleCommit() = runTestOnUiThread {
        val context = ContextThemeWrapper(instrumentation.targetContext, android.R.style.Theme_Material_Light)
        val events = mutableListOf<Pair<String, Map<String, Any>>>()
        val page = NativeSchedulePicker(context) { method, args -> events.add(method to args) }
        page.render(base, Typeface.DEFAULT)
        val last = checkNotNull(page.findViewWithTag<View>("day-31"))
        last.performClick()
        page.render(base, Typeface.DEFAULT)
        assertFalse(page.done.isEnabled)
        page.done.performClick()
        assertTrue(events.isEmpty())
        checkNotNull(page.findViewWithTag<View>("day-2")).performClick()
        assertTrue(page.done.isEnabled)
        page.done.performClick()
        page.done.performClick()
        assertEquals("pick", events.single().first)
        assertEquals(mapOf("viewEpoch" to 1, "mode" to "monthly", "value" to listOf(2)), events.single().second)
        page.dispose()
        assertFalse(last.isEnabled)
    }

    fun testSchedulePickerReplacesGridAndRejectsBadClock() = runTestOnUiThread {
        val context = ContextThemeWrapper(instrumentation.targetContext, android.R.style.Theme_Material_Light)
        val events = mutableListOf<Map<String, Any>>()
        val page = NativeSchedulePicker(context) { _, args -> events.add(args) }
        page.render(base, Typeface.DEFAULT)
        val old = checkNotNull(page.findViewWithTag<View>("day-31"))
        val date = base + mapOf("viewEpoch" to 2, "mode" to "date", "labels" to listOf("年", "月", "日"),
            "initial" to listOf(2027, 2, 29), "first" to listOf(2026, 10, 24))
        try {
            page.render(date, Typeface.DEFAULT)
            fail("Invalid leap day accepted")
        } catch (_: DateTimeException) {
            assertTrue(old.isEnabled)
        }
        val clock = base + mapOf("viewEpoch" to 2, "mode" to "clock", "labels" to listOf("时", "分"))
        try {
            page.render(clock + ("initial" to listOf(24, 0)), Typeface.DEFAULT)
            fail("Invalid hour accepted")
        } catch (_: IllegalArgumentException) {
            assertTrue(old.isEnabled)
        }
        page.render(clock + ("initial" to listOf(0, 59)), Typeface.DEFAULT)
        assertFalse(old.isEnabled)
        old.performClick()
        page.render(base, Typeface.DEFAULT)
        assertTrue(page.done.isEnabled)
        page.done.performClick()
        assertEquals(mapOf("viewEpoch" to 2, "mode" to "clock", "value" to listOf(0, 59)), events.single())
        page.dispose()
    }
}

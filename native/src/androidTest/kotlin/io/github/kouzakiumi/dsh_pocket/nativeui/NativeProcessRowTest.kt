package io.github.kouzakiumi.dsh_pocket.nativeui

import android.graphics.Color
import android.graphics.Typeface
import android.test.InstrumentationTestCase
import android.view.ContextThemeWrapper
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

@Suppress("DEPRECATION")
class NativeProcessRowTest : InstrumentationTestCase() {
    private val data = mapOf(
        "kind" to "tool", "label" to "Run", "semantics" to "Run echo", "tappable" to true,
        "revision" to 1, "icon" to 65, "iconColor" to Color.WHITE, "iconFill" to Color.BLUE,
        "fg" to Color.GREEN, "muted" to Color.GRAY, "accent" to Color.CYAN,
        "summary" to "echo", "mono" to true, "highlights" to listOf(0, 4, Color.RED),
    )

    fun testSpinnerRequiresBusyModelAndStopsOnDispose() = runTestOnUiThread {
        val context = ContextThemeWrapper(instrumentation.targetContext, android.R.style.Theme_Material_Light)
        val row = NativeProcessRow(context, { _, _ -> }, {})
        val main = (row.getChildAt(0) as LinearLayout).getChildAt(0) as LinearLayout
        val progress = main.getChildAt(4)
        assertEquals(View.GONE, progress.visibility)
        row.render(data + ("busy" to true))
        assertEquals("Run · echo", (main.getChildAt(1) as TextView).text.toString())
        assertEquals(View.VISIBLE, progress.visibility)
        row.render(data + mapOf("revision" to 2, "busy" to false))
        assertEquals(View.GONE, progress.visibility)
        row.render(data + mapOf("revision" to 3, "busy" to true))
        row.dispose()
        assertEquals(View.GONE, progress.visibility)
        assertFalse(main.isClickable)
    }

    fun testDetachedSnapshotReusesRowAndRejectsLiveContent() = runTestOnUiThread {
        val context = ContextThemeWrapper(instrumentation.targetContext, android.R.style.Theme_Material_Light)
        val row = NativeProcessRow(context, { _, _ -> fail("snapshot dispatched an action") }, {})
        val model = data + mapOf("busy" to false, "widthPx" to 640)
        fun draw(values: Map<*, *>) = row.snapshot(values, Typeface.DEFAULT, Typeface.DEFAULT, Typeface.MONOSPACE)
        val first = draw(model)
        assertEquals(640 * row.height * 4, first.size)
        assertTrue(first.any { it != 0.toByte() })
        val second = draw(model + mapOf("kind" to "group", "label" to "Other", "rtl" to true))
        assertFalse(first.contentEquals(second))
        assertTrue(first.contentEquals(draw(model)))
        for (bad in listOf("busy" to true, "result" to "output", "actionLabel" to "retry",
                "widthPx" to 0, "widthPx" to 8193, "kind" to "notice")) {
            assertTrue(runCatching { draw(model + bad) }.exceptionOrNull() is IllegalArgumentException)
        }
        row.dispose()
    }

    fun testProcessRowVariantsAndInvalidPayloads() = runTestOnUiThread {
        val context = ContextThemeWrapper(instrumentation.targetContext, android.R.style.Theme_Material_Light)
        val row = NativeProcessRow(context, { _, _ -> }, {})
        val main = (row.getChildAt(0) as LinearLayout).getChildAt(0) as LinearLayout
        val title = main.getChildAt(1) as TextView
        val status = main.getChildAt(3) as TextView
        val arrow = main.getChildAt(5)
        row.render(data + mapOf("kind" to "command", "added" to 2, "removed" to 1,
            "success" to Color.GREEN, "danger" to Color.RED), Typeface.SERIF)
        assertEquals(Typeface.MONOSPACE, title.typeface)
        assertEquals("+2 −1", status.text.toString())
        for ((kind, expanded) in listOf("group" to false, "turn" to true)) {
            row.render(data + mapOf("kind" to kind, "chevron" to 66, "expanded" to expanded))
            assertEquals(if (expanded) 180f else 0f, arrow.rotation, 0f)
        }
        for (bad in listOf("revision" to 0, "kind" to "unknown", "icon" to 0xD800,
                "iconFill" to 0x100000000L, "highlights" to listOf(0, 99, Color.RED))) {
            assertTrue(runCatching { row.render(data + bad) }.exceptionOrNull() is IllegalArgumentException)
        }
        row.dispose()
    }

    fun testProcessRowThemeSelectionAndRevision() = runTestOnUiThread {
        val context = ContextThemeWrapper(instrumentation.targetContext, android.R.style.Theme_Material_Light)
        val actions = mutableListOf<Pair<String, Any?>>()
        val heights = mutableListOf<Double>()
        val row = NativeProcessRow(context, { key, args -> actions.add(key to args["revision"]) }, { heights.add(it) })
        val header = row.getChildAt(0) as LinearLayout
        val main = header.getChildAt(0) as LinearLayout
        val title = main.getChildAt(1) as TextView
        val button = header.getChildAt(1)
        val result = row.getChildAt(1) as TextView
        row.render(data, Typeface.SERIF)
        assertEquals("Run · echo", title.text.toString())
        assertEquals(Color.GREEN, title.currentTextColor)
        assertEquals(Typeface.SERIF, title.typeface)
        main.performClick()
        row.layoutDirection = View.LAYOUT_DIRECTION_RTL
        row.render(data + mapOf("revision" to 2, "kind" to "notice", "actionLabel" to "Retry",
            "result" to "check\noutput", "tappable" to false))
        row.render(data)
        row.measure(View.MeasureSpec.makeMeasureSpec((200 * context.resources.displayMetrics.density).toInt(),
            View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        row.layout(0, 0, row.measuredWidth, row.measuredHeight)
        assertTrue(heights.last() > 32)
        assertEquals(LinearLayout.VERTICAL, header.orientation)
        assertTrue(result.isTextSelectable)
        assertEquals("check\noutput", result.text.toString())
        main.performClick()
        button.performClick()
        row.dispose()
        button.performClick()
        assertEquals(listOf("tap" to 1, "action" to 2), actions)
    }
}

package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.pm.ApplicationInfo
import android.content.res.Configuration
import android.graphics.Typeface
import android.test.InstrumentationTestCase
import android.text.Spanned
import android.util.TypedValue
import android.text.style.ForegroundColorSpan
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.roundToInt

@Suppress("DEPRECATION")
class NativeTurnFootnoteTest : InstrumentationTestCase() {

    private fun payload(
        revision: Int = 1,
        options: List<String> = listOf("47 秒 · 12 步 · 插件", "47 秒 · 12 步", "47 秒"),
        semantics: String = "打开本轮轨迹",
        enabled: Boolean = true,
        end: Boolean = false,
        icon: Int = 0xE123,
        notes: List<Map<String, Any>> = emptyList(),
    ): Map<String, Any> = mapOf(
        "revision" to revision,
        "options" to options,
        "semantics" to semantics,
        "enabled" to enabled,
        "end" to end,
        "fg" to 0xFF111827L,
        "icon" to icon,
        "notes" to notes,
    )

    private fun View.layoutAt(widthDp: Int = 360, heightDp: Int = 36) {
        val density = resources.displayMetrics.density
        measure(
            View.MeasureSpec.makeMeasureSpec((widthDp * density).toInt(), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec((heightDp * density).toInt(), View.MeasureSpec.EXACTLY),
        )
        layout(0, 0, measuredWidth, measuredHeight)
    }

    private fun lightContext(rtl: Boolean = false): ContextThemeWrapper {
        val base = instrumentation.targetContext
        val wrapped = base.createConfigurationContext(Configuration(base.resources.configuration))
        return if (!rtl) {
            ContextThemeWrapper(wrapped, android.R.style.Theme_Light_NoTitleBar)
        } else {
            object : ContextThemeWrapper(wrapped, android.R.style.Theme_Light_NoTitleBar) {
                override fun getApplicationInfo() = ApplicationInfo(super.getApplicationInfo()).apply {
                    flags = flags or ApplicationInfo.FLAG_SUPPORTS_RTL
                }
            }
        }
    }

    fun testWideNotesNarrowFallbackAndTurn() = runTestOnUiThread {
        val calls = mutableListOf<Pair<String, Map<String, Any>>>()
        val panel = NativeTurnFootnote(lightContext()) { method, args -> calls.add(method to args) }
        val full = "47 秒 · 12 步 · 插件"
        val start = full.indexOf("插件")
        panel.render(
            payload(
                revision = 3,
                options = listOf(full, "47 秒 · 12 步", "47 秒"),
                notes = listOf(mapOf("start" to start, "end" to start + 2, "color" to 0xFF2563EBL)),
            ),
            Typeface.SERIF,
            Typeface.MONOSPACE,
        )
        panel.layoutAt(widthDp = 360)

        val text = panel.findViewWithTag<TextView>("turn-footnote-text")
        val arrow = panel.findViewWithTag<TextView>("turn-footnote-arrow")
        assertEquals(full, text.text.toString())
        assertEquals(Typeface.SERIF, text.typeface)
        assertEquals("tnum", text.fontFeatureSettings)
        val size = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 12f, panel.resources.displayMetrics)
        assertEquals(size, text.textSize, 0.01f)
        assertEquals(String(Character.toChars(0xE123)), arrow.text.toString())
        assertEquals(Typeface.MONOSPACE, arrow.typeface)
        assertEquals(dp(panel, 16), arrow.layoutParams.width)
        assertEquals(View.VISIBLE, arrow.visibility)
        assertTrue(text.left < arrow.left)
        assertEquals("打开本轮轨迹", panel.contentDescription)
        assertEquals(Button::class.java.name, panel.createAccessibilityNodeInfo().className)
        val styled = text.text as Spanned
        val spans = styled.getSpans(start, start + 2, ForegroundColorSpan::class.java)
        assertTrue(spans.any { it.foregroundColor == 0xFF2563EB.toInt() })

        panel.performClick()
        assertEquals(listOf("turn" to mapOf("revision" to 3)), calls)

        panel.layoutAt(widthDp = 50)
        assertEquals("47 秒", text.text.toString())
        assertTrue(text.text !is Spanned)
        panel.dispose()
    }

    fun testEndRtlAndDisabledArrow() = runTestOnUiThread {
        val calls = mutableListOf<Pair<String, Map<String, Any>>>()
        val panel = NativeTurnFootnote(lightContext(rtl = true)) { method, args -> calls.add(method to args) }
        panel.layoutDirection = View.LAYOUT_DIRECTION_RTL
        panel.render(payload(revision = 1, end = true), Typeface.DEFAULT, Typeface.DEFAULT)
        panel.layoutAt(widthDp = 200)

        val row = panel.findViewWithTag<LinearLayout>("turn-footnote-row")
        val text = panel.findViewWithTag<TextView>("turn-footnote-text")
        val arrow = panel.findViewWithTag<TextView>("turn-footnote-arrow")
        assertEquals(Gravity.END or Gravity.CENTER_VERTICAL, row.gravity)
        assertTrue(text.left > arrow.left)
        panel.performClick()
        assertEquals(1, calls.size)

        panel.render(payload(revision = 2, enabled = false), Typeface.DEFAULT, Typeface.DEFAULT)
        panel.layoutAt(widthDp = 200)
        assertEquals(View.GONE, arrow.visibility)
        assertFalse(panel.isEnabled)
        panel.performClick()
        assertEquals(1, calls.size)
        panel.dispose()
    }

    fun testStaleRevisionAndDispose() = runTestOnUiThread {
        val calls = mutableListOf<Pair<String, Map<String, Any>>>()
        val panel = NativeTurnFootnote(lightContext()) { method, args -> calls.add(method to args) }
        panel.render(payload(revision = 2), Typeface.DEFAULT, Typeface.DEFAULT)
        panel.performClick()
        assertEquals(listOf("turn" to mapOf("revision" to 2)), calls)

        panel.render(payload(revision = 1), Typeface.DEFAULT, Typeface.DEFAULT)
        panel.performClick()
        assertEquals(2, calls.size)
        assertEquals(mapOf("revision" to 2), calls.last().second)

        panel.render(payload(revision = 3), Typeface.DEFAULT, Typeface.DEFAULT)
        panel.performClick()
        assertEquals(mapOf("revision" to 3), calls.last().second)
        panel.dispose()
        panel.render(payload(revision = 4), Typeface.DEFAULT, Typeface.DEFAULT)
        panel.performClick()
        assertEquals(3, calls.size)
        assertEquals(0, panel.childCount)
    }

    fun testInvalidTurnFootnoteModelsAreRejected() = runTestOnUiThread {
        val panel = NativeTurnFootnote(lightContext()) { _, _ -> }
        fun invalid(data: Map<String, Any>) {
            try {
                panel.render(data, Typeface.DEFAULT, Typeface.DEFAULT)
                fail("Expected invalid model to be rejected")
            } catch (_: IllegalArgumentException) {
                // Expected.
            }
        }
        invalid(payload(revision = 0))
        invalid(payload(options = emptyList()))
        invalid(payload(icon = -1))
        invalid(
            payload(
                notes = listOf(mapOf("start" to 0, "end" to 999, "color" to 0xFF2563EBL)),
            ),
        )
        invalid(
            mapOf(
                "revision" to 1,
                "options" to listOf("47 秒"),
                "semantics" to "轨迹",
                "end" to false,
                "fg" to 0xFF111827L,
                "icon" to 0xE123,
            ),
        )
        panel.dispose()
    }

    private fun dp(view: View, value: Int): Int = (value * view.resources.displayMetrics.density).roundToInt()
}

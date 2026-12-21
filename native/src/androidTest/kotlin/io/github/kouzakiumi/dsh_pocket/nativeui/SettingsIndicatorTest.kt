package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.test.InstrumentationTestCase
import android.view.ContextThemeWrapper
import android.view.View
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.Switch

@Suppress("DEPRECATION")
class SettingsIndicatorTest : InstrumentationTestCase() {
    private val colors = mapOf(
        "fg" to Color.WHITE, "card" to Color.BLACK, "accent" to Color.CYAN,
        "muted" to Color.LTGRAY, "selection" to Color.BLUE, "track" to Color.DKGRAY,
    )

    private fun View.row(id: String) = findViewWithTag<LinearLayout>(id)!!

    private fun View.layoutPanel() {
        val density = resources.displayMetrics.density
        measure(
            View.MeasureSpec.makeMeasureSpec((320 * density).toInt(), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec((640 * density).toInt(), View.MeasureSpec.AT_MOST),
        )
        layout(0, 0, measuredWidth, measuredHeight)
    }

    // Sample actual pixels under the app's pre-Material host themes.
    private fun LinearLayout.indicator(checked: Boolean, radio: Boolean = false): Bitmap {
        val node = createAccessibilityNodeInfo()
        assertEquals(if (radio) RadioButton::class.java.name else Switch::class.java.name, node.className)
        assertTrue(node.isCheckable)
        assertEquals(checked, node.isChecked)
        val trailing = getChildAt(childCount - 1)
        val view = if (trailing is LinearLayout) trailing.getChildAt(trailing.childCount - 1) else trailing
        assertFalse(view.isClickable)
        assertFalse(view.isFocusable)
        val density = resources.displayMetrics.density
        assertTrue(view.height >= 23 * density)
        assertTrue(view.width >= (if (radio) 23 else 43) * density)
        return Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) }
    }

    fun testThemeSwitchUsesPackTrackThumbAndCheck() = runTestOnUiThread {
        val context = ContextThemeWrapper(instrumentation.targetContext, android.R.style.Theme_Black_NoTitleBar)
        val panel = PerformancePanel(context) { _, _ -> }
        panel.layoutDirection = View.LAYOUT_DIRECTION_LTR
        val style = mapOf("onTrack" to Color.GREEN, "onThumb" to Color.WHITE, "check" to Color.RED)
        panel.render(colors + mapOf("switchStyle" to style, "animations" to true, "motionAllowed" to true))
        panel.layoutPanel()
        val on = panel.row("animations").indicator(true)
        assertEquals(Color.GREEN, on.getPixel(on.width / 4, on.height / 2))
        val center = on.width - on.height / 2
        assertEquals(Color.WHITE, on.getPixel(center, on.height / 4))
        assertTrue((center until on.width).any { x ->
            (0 until on.height).any { y ->
                val pixel = on.getPixel(x, y)
                Color.red(pixel) > 200 && Color.green(pixel) < 128
            }
        })
    }

    fun testPerformanceModeAndEffectIndicators() = runTestOnUiThread {
        val calls = mutableListOf<Pair<String, Any?>>()
        val context = ContextThemeWrapper(instrumentation.targetContext, android.R.style.Theme_Black_NoTitleBar)
        val panel = PerformancePanel(context) { key, value -> calls.add(key to value) }
        panel.layoutDirection = View.LAYOUT_DIRECTION_LTR
        panel.render(colors + mapOf("mode" to "full", "animations" to true, "blur" to false, "motionAllowed" to true))
        panel.layoutPanel()
        val selected = panel.row("full").indicator(true, radio = true)
        assertEquals(Color.CYAN, selected.getPixel(selected.width / 2, selected.height / 2))
        val other = panel.row("auto").indicator(false, radio = true)
        assertEquals(Color.TRANSPARENT, other.getPixel(other.width / 2, other.height / 2))
        val off = panel.row("blur").indicator(false)
        assertEquals(Color.LTGRAY, off.getPixel(off.width / 4, off.height / 2))
        assertEquals(Color.DKGRAY, off.getPixel(3 * off.width / 4, off.height / 2))
        val on = panel.row("animations").indicator(true)
        assertEquals(Color.BLUE, on.getPixel(on.width / 4, on.height / 2))
        assertEquals(Color.CYAN, on.getPixel(3 * on.width / 4, on.height / 2))
        panel.row("blur").performClick()
        panel.row("details").performClick()
        assertFalse(panel.row("progressiveBlur").performClick())
        assertEquals(listOf("blur" to true), calls)
    }

    fun testPerformanceSearchRevealsRowOnlyOnce() = runTestOnUiThread {
        val context = ContextThemeWrapper(instrumentation.targetContext, android.R.style.Theme_Material_Light)
        val panel = PerformancePanel(context) { _, _ -> fail("Search cannot change preferences") }
        val model = colors + mapOf("animations" to true, "motionAllowed" to true, "target" to "text-scramble")
        panel.render(model)
        panel.layoutPanel()
        assertNotNull(panel.row("textScramble").background)
        assertTrue(panel.scrollY > 0)
        panel.row("details").performClick()
        panel.layoutPanel()
        assertNull(panel.findViewWithTag<View>("textScramble"))
        panel.scrollTo(0, 0)
        panel.render(model)
        panel.layoutPanel()
        assertEquals(0, panel.scrollY)
        assertNull(panel.findViewWithTag<View>("textScramble"))
        val reduced = PerformancePanel(context) { _, _ -> fail("Motion setting changed") }
        reduced.render(model + ("motionAllowed" to false))
        reduced.layoutPanel()
        assertNotNull(reduced.row("animations").background)
        assertNull(reduced.findViewWithTag<View>("textScramble"))
    }

    fun testDeveloperSwitchMirrorsInRtlAndRespectsAvailability() = runTestOnUiThread {
        val calls = mutableListOf<Pair<String, Any?>>()
        // The host may force LTR for compatibility. Opt in for this view
        // without changing the application's manifest or shared flags.
        val context = object : ContextThemeWrapper(instrumentation.targetContext, android.R.style.Theme_Light_NoTitleBar) {
            override fun getApplicationInfo() = ApplicationInfo(super.getApplicationInfo()).apply {
                flags = flags or ApplicationInfo.FLAG_SUPPORTS_RTL
            }
        }
        val row = NativeSettingsRow(context)
        row.layoutDirection = View.LAYOUT_DIRECTION_RTL
        fun bind(id: String, enabled: Boolean) {
            row.bind(
                mapOf("id" to id, "title" to id, "kind" to "toggle", "enabled" to enabled, "value" to !enabled),
                colors + mapOf("onAccent" to Color.BLUE),
            ) { key, value -> calls.add(key to value) }
            row.layoutPanel()
        }
        bind("root", false)
        val on = row.headerRow.indicator(true)
        assertEquals(Color.BLUE, on.getPixel(on.width / 4, on.height / 2))
        assertEquals(Color.CYAN, on.getPixel(3 * on.width / 4, on.height / 2))
        assertFalse(row.headerRow.performClick())
        bind("direct", true)
        row.headerRow.performClick()
        assertEquals(listOf("direct" to true), calls)
        row.dispose()
    }
}

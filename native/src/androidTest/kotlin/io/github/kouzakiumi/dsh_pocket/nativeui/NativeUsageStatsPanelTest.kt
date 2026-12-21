package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.pm.ApplicationInfo
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import android.test.InstrumentationTestCase
import android.view.ContextThemeWrapper
import android.view.View
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView

@Suppress("DEPRECATION")
class NativeUsageStatsPanelTest : InstrumentationTestCase() {
    private fun model(
        viewEpoch: Int = 1,
        ackSeq: Int = 0,
        enabled: Boolean = true,
        interactive: Boolean = true,
        reducedMotion: Boolean = false,
        target: String? = null,
        sectionTitle: String = "改进 DSH Pocket",
        switchTitle: String = "发送匿名使用统计",
        footer: String = "上报匿名功能统计（不含对话、文件和账号）。关闭后 Android 仅统计基础日活。",
    ): Map<String, Any?> = mapOf(
        "viewEpoch" to viewEpoch,
        "ackSeq" to ackSeq,
        "enabled" to enabled,
        "interactive" to interactive,
        "reducedMotion" to reducedMotion,
        "target" to target,
        "sectionTitle" to sectionTitle,
        "switchTitle" to switchTitle,
        "footer" to footer,
        "fg" to Color.WHITE,
        "muted" to Color.LTGRAY,
        "card" to Color.BLACK,
        "accent" to Color.CYAN,
        "selection" to Color.BLUE,
        "track" to Color.DKGRAY,
    )

    private fun View.layoutAt(widthDp: Int, heightDp: Int = 640) {
        val density = resources.displayMetrics.density
        measure(
            View.MeasureSpec.makeMeasureSpec((widthDp * density).toInt(), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec((heightDp * density).toInt(), View.MeasureSpec.AT_MOST),
        )
        layout(0, 0, measuredWidth, measuredHeight)
    }

    fun testTalkBackSemanticsHeadingAndRapidTogglePreservesRowIdentity() = runTestOnUiThread {
        val actions = mutableListOf<Pair<String, Any?>>()
        var visibleNow = false
        val context = ContextThemeWrapper(instrumentation.targetContext, android.R.style.Theme_Material_Light)
        val panel = NativeUsageStatsPanel(
            context,
            action = { method, value -> actions.add(method to value) },
            visibilityCheck = { visibleNow },
        )
        panel.render(model(enabled = true, interactive = true))
        panel.layoutAt(320)

        val header = panel.getChildAt(0) as TextView
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            assertTrue(header.createAccessibilityNodeInfo().isHeading)
        }

        val row = panel.findViewWithTag<LinearLayout>("usage-stats")!!
        val initialNode = row.createAccessibilityNodeInfo()
        assertEquals(Switch::class.java.name, initialNode.className)
        assertTrue(initialNode.isCheckable)
        assertTrue(initialNode.isChecked)
        assertTrue(initialNode.contentDescription.toString().contains("发送匿名使用统计"))

        // Rapid taps keep the exact same row view instance for TalkBack focus stability.
        row.performClick()
        row.performClick()
        row.performClick()
        assertSame(row, panel.findViewWithTag<LinearLayout>("usage-stats"))
        assertFalse(row.createAccessibilityNodeInfo().isChecked)
        assertEquals(
            listOf(
                "setEnabled" to mapOf("enabled" to false, "seq" to 1),
                "setEnabled" to mapOf("enabled" to true, "seq" to 2),
                "setEnabled" to mapOf("enabled" to false, "seq" to 3),
            ),
            actions,
        )

        // Stale render must not overwrite the latest local tap.
        panel.render(model(enabled = true, ackSeq = 1))
        assertFalse(row.createAccessibilityNodeInfo().isChecked)

        // Confirmed render snaps to provider truth.
        panel.render(model(enabled = true, ackSeq = 3))
        assertTrue(row.createAccessibilityNodeInfo().isChecked)
        panel.dispose()
    }

    fun testVisibleNoticeAndSearchHighlightWaitUntilActuallyVisible() = runTestOnUiThread {
        val actions = mutableListOf<Pair<String, Any?>>()
        var visibleNow = false
        val context = ContextThemeWrapper(instrumentation.targetContext, android.R.style.Theme_Material_Light)
        val panel = NativeUsageStatsPanel(
            context,
            action = { method, value -> actions.add(method to value) },
            visibilityCheck = { visibleNow },
        )
        panel.render(model(viewEpoch = 4, target = "usage-stats", reducedMotion = true))
        panel.layoutAt(320)
        panel.checkVisibleAndHighlight()
        val row = panel.findViewWithTag<LinearLayout>("usage-stats")!!
        assertNull(row.background)
        assertTrue(actions.none { it.first == "visible" })

        visibleNow = true
        panel.checkVisibleAndHighlight()
        panel.checkVisibleAndHighlight()
        val (method, payload) = actions.single()
        assertEquals("visible", method)
        val bounds = payload as Map<*, *>
        assertEquals(4, bounds["viewEpoch"])
        val center = (bounds["center"] as Double) * panel.resources.displayMetrics.density
        assertTrue(center > panel.getChildAt(0).bottom && center < panel.getChildAt(2).top)
        assertNotNull(row.background)
        panel.dispose()
    }

    fun testDynamicFontScaleAndRtlAtNarrowWidthMeasureWithoutClipping() = runTestOnUiThread {
        val base = instrumentation.targetContext
        val scaledConfig = Configuration(base.resources.configuration).apply { fontScale = 2.0f }
        val scaledContext = object : ContextThemeWrapper(base.createConfigurationContext(scaledConfig), android.R.style.Theme_Light_NoTitleBar) {
            override fun getApplicationInfo() = ApplicationInfo(super.getApplicationInfo()).apply {
                flags = flags or ApplicationInfo.FLAG_SUPPORTS_RTL
            }
        }
        val heights = mutableListOf<Double>()
        val panel = NativeUsageStatsPanel(
            scaledContext,
            action = { _, _ -> },
            onHeightChanged = { heights.add(it) },
            visibilityCheck = { false },
        )
        panel.layoutDirection = View.LAYOUT_DIRECTION_RTL
        panel.render(model(switchTitle = "Send anonymous usage stats for app diagnostics", footer = "Long footer copy that wraps across multiple lines at 320dp with 2x text scale."))
        panel.layoutAt(320, 1200)
        val row = panel.findViewWithTag<LinearLayout>("usage-stats")!!
        val title = row.getChildAt(0) as TextView
        assertTrue(title.lineCount >= 1)
        assertTrue(panel.measuredHeight > 0)
        assertTrue(panel.measuredWidth == (320 * scaledContext.resources.displayMetrics.density).toInt())
        panel.dispose()
    }

    fun testInvalidRenderThrowsWithoutEmittingVisible() = runTestOnUiThread {
        val actions = mutableListOf<Pair<String, Any?>>()
        val context = ContextThemeWrapper(instrumentation.targetContext, android.R.style.Theme_Material_Light)
        val panel = NativeUsageStatsPanel(
            context,
            action = { method, value -> actions.add(method to value) },
            visibilityCheck = { true },
        )
        try {
            panel.render(mapOf("viewEpoch" to 1))
            fail("Expected IllegalArgumentException for incomplete model")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }
        assertTrue(actions.isEmpty())
        panel.dispose()
    }
}

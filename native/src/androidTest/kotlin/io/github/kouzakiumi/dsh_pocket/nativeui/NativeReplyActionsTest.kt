package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.pm.ApplicationInfo
import android.content.res.Configuration
import android.graphics.Typeface
import android.os.Build
import android.test.InstrumentationTestCase
import android.view.ContextThemeWrapper
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ProgressBar
import android.widget.TextView
import kotlin.math.roundToInt

@Suppress("DEPRECATION")
class NativeReplyActionsTest : InstrumentationTestCase() {

    private fun row(
        label: String,
        icon: Int = 0xE123,
        active: Boolean = false,
        busy: Boolean = false,
        enabled: Boolean = true,
    ): Map<String, Any> = mapOf(
        "label" to label,
        "icon" to icon,
        "active" to active,
        "busy" to busy,
        "enabled" to enabled,
    )

    private fun payload(
        revision: Int = 1,
        rows: List<Map<String, Any>> = listOf(row("复制")),
        fg: Long = 0xFF111827L,
        accent: Long = 0xFF2563EBL,
    ): Map<String, Any> = mapOf(
        "revision" to revision,
        "fg" to fg,
        "accent" to accent,
        "rows" to rows,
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
        val config = Configuration(base.resources.configuration)
        val wrapped = base.createConfigurationContext(config)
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

    fun testEqualButtonsIconsActiveBusyAndStop() = runTestOnUiThread {
        val calls = mutableListOf<Pair<String, Map<String, Any>>>()
        val panel = NativeReplyActions(lightContext()) { method, args -> calls.add(method to args) }
        val rows = listOf(
            row("复制", icon = 0xE123),
            row("朗读", icon = 0xE456, active = true, busy = true),
            row("停止禁用", icon = 0xE789, busy = true, enabled = false),
            row("引用", icon = 0xE100, active = true),
            row("分享", icon = 0xE101),
            row("更多", icon = 0xE102),
        )
        panel.render(payload(revision = 3, rows = rows), Typeface.MONOSPACE)
        panel.layoutAt(widthDp = 360, heightDp = 36)

        assertEquals(6, panel.childCount)
        val expectedWidth = panel.measuredWidth / 6
        for (index in rows.indices) {
            val button = panel.findViewWithTag<FrameLayout>("reply-action:$index")
            assertTrue(kotlin.math.abs(button.measuredWidth - expectedWidth) <= 1)
            assertEquals(dp(panel, 36), button.measuredHeight)
            assertEquals(rows[index]["label"], button.contentDescription)
            assertEquals(Button::class.java.name, button.createAccessibilityNodeInfo().className)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                assertEquals(rows[index]["label"], button.tooltipText)
            }
        }
        val firstIcon = panel.findViewWithTag<TextView>("reply-icon:0")
        assertEquals(String(Character.toChars(0xE123)), firstIcon.text.toString())
        assertEquals(Typeface.MONOSPACE, firstIcon.typeface)
        assertEquals(0xFF111827.toInt(), firstIcon.currentTextColor)
        assertEquals(dp(panel, 20), firstIcon.layoutParams.width)

        val busy = panel.findViewWithTag<FrameLayout>("reply-action:1")
        assertNull(panel.findViewWithTag<View>("reply-icon:1"))
        assertNull(panel.findViewWithTag<View>("reply-progress:0"))
        assertEquals(View.VISIBLE, panel.findViewWithTag<ProgressBar>("reply-progress:1").visibility)
        assertEquals(dp(panel, 16), panel.findViewWithTag<ProgressBar>("reply-progress:1").layoutParams.width)
        assertTrue(busy.isSelected)
        busy.performClick()
        assertEquals(listOf("pick" to mapOf("revision" to 3, "index" to 1)), calls)

        val disabled = panel.findViewWithTag<FrameLayout>("reply-action:2")
        assertFalse(disabled.isEnabled)
        disabled.performClick()
        assertEquals(1, calls.size)
        assertEquals(0xFF2563EB.toInt(), panel.findViewWithTag<TextView>("reply-icon:3").currentTextColor)
        panel.dispose()
    }

    fun testStaleRevisionAndDisposeBlockOldButtons() = runTestOnUiThread {
        val calls = mutableListOf<Pair<String, Map<String, Any>>>()
        val panel = NativeReplyActions(lightContext()) { method, args -> calls.add(method to args) }
        panel.render(payload(revision = 2), Typeface.DEFAULT)
        panel.layoutAt()
        val old = panel.findViewWithTag<FrameLayout>("reply-action:0")

        panel.render(payload(revision = 1, rows = listOf(row("旧界面"))), Typeface.DEFAULT)
        old.performClick()
        assertEquals(listOf("pick" to mapOf("revision" to 2, "index" to 0)), calls)

        panel.render(payload(revision = 3, rows = listOf(row("新界面"))), Typeface.DEFAULT)
        old.performClick()
        assertEquals(1, calls.size)
        val current = panel.findViewWithTag<FrameLayout>("reply-action:0")
        current.performClick()
        assertEquals(mapOf("revision" to 3, "index" to 0), calls.last().second)

        panel.dispose()
        panel.render(payload(revision = 4), Typeface.DEFAULT)
        current.performClick()
        assertEquals(2, calls.size)
        assertEquals(0, panel.childCount)
    }

    fun testRtlAccessibilityAndDisabledButton() = runTestOnUiThread {
        val calls = mutableListOf<Pair<String, Map<String, Any>>>()
        val panel = NativeReplyActions(lightContext(rtl = true)) { method, args -> calls.add(method to args) }
        panel.layoutDirection = View.LAYOUT_DIRECTION_RTL
        panel.render(
            payload(
                revision = 1,
                rows = listOf(row("甲", active = true), row("乙", enabled = false)),
            ),
            Typeface.DEFAULT,
        )
        panel.layoutAt(widthDp = 200, heightDp = 36)

        val first = panel.findViewWithTag<FrameLayout>("reply-action:0")
        val second = panel.findViewWithTag<FrameLayout>("reply-action:1")
        assertTrue(first.left > second.left)
        assertTrue(first.isSelected)
        assertEquals("甲", first.contentDescription)
        assertTrue(first.createAccessibilityNodeInfo().isSelected)
        assertFalse(second.createAccessibilityNodeInfo().isEnabled)
        second.performClick()
        assertTrue(calls.isEmpty())
        panel.dispose()
    }

    fun testInvalidModelsAreRejected() = runTestOnUiThread {
        val panel = NativeReplyActions(lightContext()) { _, _ -> }
        fun invalid(data: Map<String, Any>) {
            try {
                panel.render(data, Typeface.DEFAULT)
                fail("Expected invalid model to be rejected")
            } catch (_: IllegalArgumentException) {
                // Expected.
            }
        }
        invalid(payload(revision = 0))
        invalid(payload(rows = emptyList()))
        invalid(payload(rows = List(7) { row("动作$it") }))
        invalid(payload(rows = listOf(row("坏图标", icon = -1))))
        invalid(
            mapOf(
                "revision" to 1,
                "fg" to 0xFF111827L,
                "accent" to 0xFF2563EBL,
                "rows" to listOf(mapOf("label" to "缺状态", "icon" to 0xE123)),
            ),
        )
        panel.dispose()
    }

    private fun dp(view: View, value: Int): Int = (value * view.resources.displayMetrics.density).roundToInt()
}

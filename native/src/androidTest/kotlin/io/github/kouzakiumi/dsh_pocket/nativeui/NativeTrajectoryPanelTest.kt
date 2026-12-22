package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.pm.ApplicationInfo
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.test.InstrumentationTestCase
import android.view.ContextThemeWrapper
import android.view.View
import android.widget.Button
import android.widget.ScrollView
import android.widget.TextView

@Suppress("DEPRECATION")
class NativeTrajectoryPanelTest : InstrumentationTestCase() {

    private fun bar(
        start: Double = 0.0,
        length: Double = 0.5,
        head: Double? = null,
        open: Boolean = false,
        color: Long = 0xFF2563EBL,
    ): Map<String, Any?> = mutableMapOf<String, Any?>(
        "start" to start,
        "length" to length,
        "open" to open,
        "color" to color,
    ).apply {
        if (head != null) this["head"] = head
    }

    private fun row(
        title: String,
        detail: String = "",
        time: String = "1.2s",
        semantics: String = title,
        icon: Int = 0xE100,
        iconBg: Long = 0xFFDBEAFEL,
        iconFg: Long = 0xFF1D4ED8L,
        code: Boolean = false,
        failed: Boolean = false,
        waiting: Boolean = false,
        group: Boolean = false,
        expanded: Boolean = false,
        child: Boolean = false,
        enabled: Boolean = true,
        bars: List<Map<String, Any?>> = listOf(bar()),
    ): Map<String, Any?> = mapOf(
        "title" to title,
        "detail" to detail,
        "time" to time,
        "semantics" to semantics,
        "icon" to icon,
        "iconBg" to iconBg,
        "iconFg" to iconFg,
        "code" to code,
        "failed" to failed,
        "waiting" to waiting,
        "group" to group,
        "expanded" to expanded,
        "child" to child,
        "enabled" to enabled,
        "bars" to bars,
    )

    private fun payload(
        revision: Int = 1,
        embedded: Boolean = false,
        running: Boolean = false,
        title: String? = "本轮轨迹",
        time: String? = "12 秒",
        note: String? = null,
        noteColor: Long? = null,
        empty: String? = "暂无步骤",
        footer: String? = null,
        expandIcon: Int = 0xE900,
        cardStyle: Map<String, Any>? = null,
        parts: List<Map<String, Any?>> = emptyList(),
        stats: List<Map<String, Any?>> = emptyList(),
        rows: List<Map<String, Any?>> = emptyList(),
    ): Map<String, Any?> = mutableMapOf<String, Any?>(
        "revision" to revision,
        "embedded" to embedded,
        "running" to running,
        "fg" to 0xFF111827L,
        "muted" to 0xFF6B7280L,
        "accent" to 0xFF2563EBL,
        "card" to 0xFFFFFFFFL,
        "divider" to 0xFFD1D5DBL,
        "danger" to 0xFFDC2626L,
        "expandIcon" to expandIcon,
        "parts" to parts,
        "stats" to stats,
        "rows" to rows,
    ).apply {
        if (title != null) this["title"] = title
        if (time != null) this["time"] = time
        if (note != null) this["note"] = note
        if (noteColor != null) this["noteColor"] = noteColor
        if (empty != null) this["empty"] = empty
        if (footer != null) this["footer"] = footer
        if (cardStyle != null) this["cardStyle"] = cardStyle
    }

    private fun View.layoutAt(widthDp: Int = 360, heightDp: Int = 640) {
        val density = resources.displayMetrics.density
        measure(
            View.MeasureSpec.makeMeasureSpec((widthDp * density).toInt(), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec((heightDp * density).toInt(), View.MeasureSpec.EXACTLY),
        )
        layout(0, 0, measuredWidth, measuredHeight)
    }

    private fun lightContext(fontScale: Float = 1f, widthDp: Int = 360, rtl: Boolean = false): ContextThemeWrapper {
        val base = instrumentation.targetContext
        val config = Configuration(base.resources.configuration).apply {
            this.fontScale = fontScale
            this.screenWidthDp = widthDp
        }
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

    fun testFullModeHeaderPartsRowsStatsPickAndCardStyle() = runTestOnUiThread {
        val calls = mutableListOf<Pair<String, Map<String, Any>>>()
        val heights = mutableListOf<Double>()
        val panel = NativeTrajectoryPanel(
            lightContext(),
            action = { method, args -> calls.add(method to args) },
            height = { heights.add(it) },
        )

        val bevel = mapOf(
            "shape" to "bevel",
            "radius" to 8.0,
            "stroke" to 0xFF55BB88L,
            "rim" to 0x66FFFFFFL,
            "width" to 1.0,
        )
        val rows = listOf(
            row("模型思考", detail = "TTFT 0.4s", bars = listOf(bar(0.0, 0.4, head = 0.25))),
            row("终端", detail = "ls -la", code = true, failed = true, bars = listOf(bar(0.4, 0.2, open = true))),
            row("等你确认", waiting = true, iconBg = 0xFFFEF3C7L, iconFg = 0xFFB45309L, enabled = false),
            row("工具组", group = true, expanded = true),
            row("子步骤", child = true),
        )
        panel.render(
            payload(
                revision = 2,
                note = "进行中",
                noteColor = 0xFF2563EBL,
                footer = "输入含缓存",
                cardStyle = bevel,
                parts = listOf(
                    mapOf("label" to "模型 8s", "ratio" to 0.6, "color" to 0xFF2563EBL),
                    mapOf("label" to "工具 4s", "ratio" to 0.4, "color" to 0xFF0EA5E9L),
                ),
                stats = listOf(
                    mapOf("label" to "输入", "value" to "1.2k"),
                    mapOf("label" to "输出", "value" to "320"),
                ),
                rows = rows,
            ),
            font = Typeface.SERIF,
            icons = Typeface.MONOSPACE,
        )
        panel.layoutAt()

        assertEquals(Color.TRANSPARENT, (panel.background as ColorDrawable).color)
        assertTrue(heights.isNotEmpty())
        assertTrue(heights.last() > 0.0)
        assertEquals("本轮轨迹", panel.findViewWithTag<TextView>("trajectory-title").text.toString())
        assertEquals("12 秒", panel.findViewWithTag<TextView>("trajectory-time").text.toString())
        assertEquals(0xFF2563EB.toInt(), panel.findViewWithTag<TextView>("trajectory-note").currentTextColor)
        assertNotNull(panel.findViewWithTag<View>("trajectory-composition"))
        assertFalse(panel.findViewWithTag<View>("trajectory-stats-card").background is GradientDrawable)

        assertEquals(Typeface.MONOSPACE, panel.findViewWithTag<TextView>("trajectory-row-detail:1").typeface)
        assertNotNull(panel.findViewWithTag<View>("trajectory-row-failed:1"))
        assertEquals(180f, panel.findViewWithTag<View>("trajectory-row-chevron:3").rotation)
        assertEquals(Typeface.MONOSPACE, panel.findViewWithTag<TextView>("trajectory-row-chevron:3").typeface)

        // Waiting disabled row emits nothing.
        val disabledRow = panel.findViewWithTag<View>("trajectory-row:2")
        assertFalse(disabledRow.isEnabled)
        disabledRow.performClick()
        assertTrue(calls.isEmpty())

        panel.findViewWithTag<View>("trajectory-row:0").performClick()
        panel.findViewWithTag<View>("trajectory-row:3").performClick()
        assertEquals(
            listOf(
                "pick" to mapOf("revision" to 2, "index" to 0),
                "pick" to mapOf("revision" to 2, "index" to 3),
            ),
            calls,
        )

        // Clearing cardStyle restores GradientDrawable on stats card.
        panel.render(
            payload(
                revision = 3,
                stats = listOf(mapOf("label" to "输入", "value" to "1.2k")),
                rows = rows,
            ),
        )
        panel.layoutAt()
        assertTrue(panel.findViewWithTag<View>("trajectory-stats-card").background is GradientDrawable)
        panel.dispose()
    }

    fun testEmbeddedModeShowsOnlyRowsOrEmptyNonScrolling() = runTestOnUiThread {
        val calls = mutableListOf<Pair<String, Map<String, Any>>>()
        val heights = mutableListOf<Double>()
        val panel = NativeTrajectoryPanel(
            lightContext(),
            action = { method, args -> calls.add(method to args) },
            height = { heights.add(it) },
        )

        panel.render(
            payload(
                revision = 1,
                embedded = true,
                title = "Hidden",
                parts = listOf(mapOf("label" to "模型", "ratio" to 1.0, "color" to 0xFF2563EBL)),
                stats = listOf(mapOf("label" to "输入", "value" to "1k")),
                rows = listOf(row("步骤一"), row("步骤二")),
            ),
        )
        panel.layoutAt()

        assertEquals(View.GONE, panel.findViewWithTag<ScrollView>("trajectory-scroll").visibility)
        assertNull(panel.findViewWithTag<View>("trajectory-title"))
        assertNull(panel.findViewWithTag<View>("trajectory-stats-card"))
        assertTrue(heights.last() > 0.0)

        panel.findViewWithTag<View>("trajectory-row:1").performClick()
        assertEquals(listOf("pick" to mapOf("revision" to 1, "index" to 1)), calls)

        // Empty embedded state.
        panel.render(payload(revision = 2, embedded = true, empty = "没有步骤", rows = emptyList()))
        panel.layoutAt()
        assertEquals("没有步骤", panel.findViewWithTag<TextView>("trajectory-empty").text.toString())
        panel.dispose()
    }

    fun testRunningStaleRevisionDisposeAndInvalidModels() = runTestOnUiThread {
        val calls = mutableListOf<Pair<String, Map<String, Any>>>()
        val panel = NativeTrajectoryPanel(
            lightContext(),
            action = { method, args -> calls.add(method to args) },
            height = {},
        )

        try {
            panel.render(payload(revision = 0))
            fail("Expected IllegalArgumentException for revision=0")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }
        try {
            panel.render(payload(revision = 1, expandIcon = -1))
            fail("Expected IllegalArgumentException for invalid expandIcon")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }
        try {
            panel.render(payload(revision = 1, rows = listOf(row("Bad", bars = listOf(bar(start = 1.5))))))
            fail("Expected IllegalArgumentException for bar start > 1")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }

        panel.render(payload(revision = 1, running = true, rows = listOf(row("A"))))
        panel.layoutAt()
        val staleRow = panel.findViewWithTag<View>("trajectory-row:0")!!

        panel.render(payload(revision = 2, running = true, rows = listOf(row("A"), row("B"))))
        staleRow.performClick()
        assertTrue(calls.isEmpty())

        // Stale lower revision render ignored.
        panel.render(payload(revision = 1, rows = listOf(row("OLD"))))
        assertEquals("A", panel.findViewWithTag<TextView>("trajectory-row-title:0").text.toString())

        panel.layoutAt()
        val liveRow = panel.findViewWithTag<View>("trajectory-row:0")!!
        panel.render(payload(revision = 3, running = true, time = "13 秒", rows = listOf(row("A", time = "2s"), row("B"))))
        assertSame(liveRow, panel.findViewWithTag<View>("trajectory-row:0"))
        assertEquals("2s", panel.findViewWithTag<TextView>("trajectory-row-time:0").text.toString())
        liveRow.performClick()
        assertEquals(mapOf("revision" to 3, "index" to 0), calls.single().second)
        calls.clear()
        panel.dispose()
        panel.render(payload(revision = 3, rows = listOf(row("NEW"))))
        liveRow.performClick()
        assertTrue(calls.isEmpty())
    }

    fun testRtlLargeFontNarrowScreen() = runTestOnUiThread {
        val panel = NativeTrajectoryPanel(
            lightContext(fontScale = 2.0f, widthDp = 320, rtl = true),
            action = { _, _ -> },
            height = {},
        )
        panel.layoutDirection = View.LAYOUT_DIRECTION_RTL
        panel.render(
            payload(
                revision = 1,
                stats = listOf(
                    mapOf("label" to "输入", "value" to "1.2k"),
                    mapOf("label" to "命中", "value" to "80%"),
                    mapOf("label" to "输出", "value" to "320"),
                ),
                rows = listOf(row("超长步骤标题", detail = "详细说明信息", semantics = "超长步骤标题，详细说明信息")),
            ),
        )
        panel.layoutAt(widthDp = 320, heightDp = 640)

        assertEquals(View.LAYOUT_DIRECTION_RTL, panel.layoutDirection)
        val rowView = panel.findViewWithTag<View>("trajectory-row:0")
        assertEquals(Button::class.java.name, rowView.createAccessibilityNodeInfo().className)
        assertEquals("超长步骤标题，详细说明信息", rowView.contentDescription.toString())
        panel.layoutAt(widthDp = 320, heightDp = 160)
        val scroll = panel.findViewWithTag<ScrollView>("trajectory-scroll")
        assertTrue(scroll.height > 0)
        assertTrue(scroll.canScrollVertically(1))
        assertSame(rowView, scroll.findViewWithTag<View>("trajectory-row:0"))
        panel.dispose()
    }
}

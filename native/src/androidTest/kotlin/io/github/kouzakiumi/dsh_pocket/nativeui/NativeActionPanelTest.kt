package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.pm.ApplicationInfo
import android.content.res.Configuration
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.test.InstrumentationTestCase
import android.view.ContextThemeWrapper
import android.view.View
import android.widget.Button
import android.widget.ProgressBar
import android.widget.TextView

@Suppress("DEPRECATION")
class NativeActionPanelTest : InstrumentationTestCase() {

    private fun basePayload(
        revision: Int = 1,
        busy: Boolean = false,
        title: String? = null,
        detail: String? = null,
        preview: String? = null,
        cardStyle: Map<String, Any>? = null,
        groups: List<Map<String, Any?>> = emptyList(),
    ): Map<String, Any?> {
        val map = mutableMapOf<String, Any?>(
            "revision" to revision,
            "fg" to 0xFF111827L,
            "muted" to 0xFF6B7280L,
            "accent" to 0xFF2563EBL,
            "danger" to 0xFFDC2626L,
            "card" to 0xFFFFFFFFL,
            "divider" to 0xFFD1D5DBL,
            "busy" to busy,
            "groups" to groups,
        )
        if (title != null) map["title"] = title
        if (detail != null) map["detail"] = detail
        if (preview != null) map["preview"] = preview
        if (cardStyle != null) map["cardStyle"] = cardStyle
        return map
    }

    private fun row(
        label: String,
        hint: String? = null,
        icon: Int? = null,
        enabled: Boolean = true,
        danger: Boolean = false,
    ): Map<String, Any?> = mutableMapOf<String, Any?>(
        "label" to label,
        "enabled" to enabled,
        "danger" to danger,
    ).apply {
        if (hint != null) this["hint"] = hint
        if (icon != null) this["icon"] = icon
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

    fun testUsageMeterIsReadableButNeverAnAction() = runTestOnUiThread {
        val panel = NativeActionPanel(lightContext(1.6f, 320), { _, _ -> fail("info row dispatched") }, {})
        val info = row("34%", "68K / 200K", enabled = false) + mapOf("info" to true, "meterColor" to 0xFF009988L)
        fun model(value: Double) = basePayload(groups = listOf(mapOf("rows" to listOf(info + ("fraction" to value)))))
        assertNull(NativeActionPanelModel.parse(model(Double.NaN)))
        assertNull(NativeActionPanelModel.parse(model(1.1)))
        panel.render(model(0.34))
        panel.layoutAt(320)
        val item = panel.findViewWithTag<View>("row:0:0")
        assertFalse(item.performClick())
        assertTrue(item.isEnabled)
        assertEquals(TextView::class.java.name, item.createAccessibilityNodeInfo().className)
        assertEquals("34%, 68K / 200K", item.contentDescription)
        val bar = panel.findViewWithTag<ProgressBar>("row-meter:0:0")
        assertEquals(3400, bar.progress)
        assertEquals(0xFF009988.toInt(), bar.progressTintList?.defaultColor)
        panel.dispose()
    }

    fun testRenderGroupsPickPayloadIconsCardStyleAndHeight() = runTestOnUiThread {
        val calls = mutableListOf<Pair<String, Map<String, Any>>>()
        val heights = mutableListOf<Double>()
        val panel = NativeActionPanel(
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
        val iconCp = 0xE123
        val groups = listOf(
            mapOf(
                "title" to "操作",
                "rows" to listOf(
                    row("重命名", hint = "修改标题", icon = iconCp) + mapOf("longPress" to true, "selected" to true),
                    row("导出", hint = "暂不可用", enabled = false, danger = false),
                ),
            ),
            mapOf(
                "rows" to listOf(
                    row("删除会话", icon = 0xE456, enabled = true, danger = true),
                ),
            ),
        )

        panel.render(
            basePayload(
                revision = 3,
                title = "会话操作",
                detail = "删除后无法恢复",
                preview = "这是一段用于确认的预览内容，最多显示三行",
                cardStyle = bevel,
                groups = groups,
            ),
            font = Typeface.SERIF,
            icons = Typeface.MONOSPACE,
        )
        panel.layoutAt()

        assertTrue(heights.isNotEmpty())
        assertTrue(heights.last() > 0.0)
        assertFalse(panel.findViewWithTag<View>("group-card:0").background is GradientDrawable)
        assertEquals(Typeface.create(Typeface.SERIF, Typeface.BOLD), panel.findViewWithTag<TextView>("panel-title").typeface)
        assertEquals(Typeface.SERIF, panel.findViewWithTag<TextView>("row-label:0:0").typeface)
        assertEquals(3, panel.findViewWithTag<TextView>("panel-preview").maxLines)

        val iconView = panel.findViewWithTag<TextView>("row-icon:0:0")
        assertEquals(String(Character.toChars(iconCp)), iconView.text.toString())
        assertEquals(Typeface.MONOSPACE, iconView.typeface)

        assertEquals(0xFFDC2626.toInt(), panel.findViewWithTag<TextView>("row-label:1:0").currentTextColor)
        assertEquals(0xFFDC2626.toInt(), panel.findViewWithTag<TextView>("row-icon:1:0").currentTextColor)

        val disabledRow = panel.findViewWithTag<View>("row:0:1")
        assertTrue(panel.findViewWithTag<View>("row:0:0").isSelected)
        assertFalse(disabledRow.isSelected)
        assertFalse(disabledRow.isEnabled)
        disabledRow.performClick()
        assertTrue(calls.isEmpty())

        panel.findViewWithTag<View>("row:0:0").performClick()
        panel.findViewWithTag<View>("row:1:0").performClick()
        assertEquals(
            listOf(
                "pick" to mapOf("revision" to 3, "group" to 0, "index" to 0),
                "pick" to mapOf("revision" to 3, "group" to 1, "index" to 0),
            ),
            calls,
        )

        val held = panel.findViewWithTag<View>("row:0:0")
        assertTrue(held.performLongClick())
        assertEquals("longPress" to mapOf("revision" to 3, "group" to 0, "index" to 0), calls.last())
        assertFalse(disabledRow.isLongClickable)

        // Removing cardStyle restores GradientDrawable.
        panel.render(basePayload(revision = 4, groups = groups))
        panel.layoutAt()
        held.performLongClick()
        assertEquals(3, calls.size)
        assertTrue(panel.findViewWithTag<View>("group-card:0").background is GradientDrawable)
        panel.dispose()
    }

    fun testChannelSelectionAndMoreMenuCoordinates() = runTestOnUiThread {
        val calls = mutableListOf<Pair<String, Map<String, Any>>>()
        val panel = NativeActionPanel(lightContext(), { method, args -> calls.add(method to args) }, {})
        fun routes(revision: Int, selected: Boolean) {
            val official = row("Official", enabled = false) + ("selected" to true)
            val route = row("DeepSeek") + ("selected" to selected)
            panel.render(basePayload(revision, groups = listOf(
                mapOf("rows" to listOf(official)), mapOf("rows" to listOf(route)),
            )))
            panel.layoutAt(320)
        }
        routes(1, false)
        val official = panel.findViewWithTag<View>("row:0:0")
        assertTrue(official.isSelected)
        assertFalse(official.isEnabled)
        official.performClick()
        panel.findViewWithTag<View>("row:1:0").performClick()
        routes(2, true)
        val selected = panel.findViewWithTag<View>("row:1:0")
        assertTrue(selected.isSelected)
        selected.performClick()
        routes(3, false)
        assertFalse(panel.findViewWithTag<View>("row:1:0").isSelected)
        val menu = listOf(row("Edit"), row("Probe", hint = "Latency"), row("Remove", danger = true))
        panel.render(basePayload(4, groups = listOf(mapOf("rows" to menu))))
        panel.layoutAt(320)
        panel.findViewWithTag<View>("row:0:1").performClick()
        panel.findViewWithTag<View>("row:0:2").performClick()
        assertEquals(listOf(
            "pick" to mapOf("revision" to 1, "group" to 1, "index" to 0),
            "pick" to mapOf("revision" to 2, "group" to 1, "index" to 0),
            "pick" to mapOf("revision" to 4, "group" to 0, "index" to 1),
            "pick" to mapOf("revision" to 4, "group" to 0, "index" to 2),
        ), calls)
        panel.dispose()
    }

    fun testBusyHidesRowsBlocksStaleAndDisposedClicks() = runTestOnUiThread {
        val calls = mutableListOf<Pair<String, Map<String, Any>>>()
        val panel = NativeActionPanel(
            lightContext(),
            action = { method, args -> calls.add(method to args) },
            height = {},
        )
        val groups = listOf(mapOf("rows" to listOf(row("恢复并打开"))))

        panel.render(basePayload(revision = 1, preview = "Preview", groups = groups))
        panel.layoutAt()
        val staleRow = panel.findViewWithTag<View>("row:0:0")!!

        // Busy shows only progress and explanation, hides preview/groups, and blocks stale clicks.
        panel.render(
            basePayload(
                revision = 2,
                busy = true,
                title = "正在删除",
                detail = "请稍候",
                preview = "Hidden preview",
                groups = groups,
            ),
        )
        panel.layoutAt()
        assertNotNull(panel.findViewWithTag<View>("panel-progress"))
        assertEquals("请稍候", panel.findViewWithTag<TextView>("panel-detail").text.toString())
        assertNull(panel.findViewWithTag<View>("panel-preview"))
        assertNull(panel.findViewWithTag<View>("row:0:0"))
        staleRow.performClick()
        assertTrue(calls.isEmpty())

        // Advancing revision still rejects staleRow.
        panel.render(basePayload(revision = 3, groups = groups))
        panel.layoutAt()
        staleRow.performClick()
        assertTrue(calls.isEmpty())

        // Stale lower revision render is ignored.
        panel.render(basePayload(revision = 2, busy = true, detail = "Old"))
        assertNull(panel.findViewWithTag<View>("panel-progress"))
        assertNotNull(panel.findViewWithTag<View>("row:0:0"))

        val liveRow = panel.findViewWithTag<View>("row:0:0")!!
        liveRow.performClick()
        assertEquals("pick" to mapOf("revision" to 3, "group" to 0, "index" to 0), calls.single())
        calls.clear()
        panel.dispose()
        panel.render(basePayload(revision = 4, groups = groups))
        liveRow.performClick()
        assertTrue(calls.isEmpty())
    }

    fun testRtlLargeFontAccessibilityAndInvalidModels() = runTestOnUiThread {
        val panel = NativeActionPanel(
            lightContext(fontScale = 2.0f, widthDp = 320, rtl = true),
            action = { _, _ -> },
            height = {},
        )
        panel.layoutDirection = View.LAYOUT_DIRECTION_RTL

        try {
            panel.render(basePayload(revision = 0))
            fail("Expected IllegalArgumentException for revision=0")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }
        try {
            panel.render(basePayload(revision = 1, groups = listOf(mapOf("rows" to listOf(row("Bad", icon = -1))))))
            fail("Expected IllegalArgumentException for invalid icon codePoint")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }

        val longTitle = "很长的操作面板标题用于验证大字号和窄屏下能够完整阅读而不被单行截断"
        val longDetail = "这是一段很长的警告说明文字，必须完整展示给用户阅读，不能在底部操作面板里被省略"
        panel.render(
            basePayload(
                revision = 1,
                title = longTitle,
                detail = longDetail,
                groups = listOf(
                    mapOf(
                        "title" to "危险操作",
                        "rows" to listOf(row("永久删除", hint = "不可撤销", danger = true)),
                    ),
                ),
            ),
        )
        panel.layoutAt(widthDp = 320, heightDp = 640)

        assertEquals(View.LAYOUT_DIRECTION_RTL, panel.layoutDirection)
        assertEquals(Int.MAX_VALUE, panel.findViewWithTag<TextView>("panel-title").maxLines)
        assertEquals(Int.MAX_VALUE, panel.findViewWithTag<TextView>("panel-detail").maxLines)
        val rowView = panel.findViewWithTag<View>("row:0:0")
        assertEquals(Button::class.java.name, rowView.createAccessibilityNodeInfo().className)
        assertTrue(rowView.contentDescription.toString().contains("不可撤销"))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            assertTrue(panel.findViewWithTag<View>("group-title:0").createAccessibilityNodeInfo().isHeading)
        }
        panel.dispose()
    }
}

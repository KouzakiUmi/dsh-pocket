package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.pm.ApplicationInfo
import android.content.res.Configuration
import android.graphics.Typeface
import android.os.SystemClock
import android.test.InstrumentationTestCase
import android.view.ContextThemeWrapper
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import kotlin.math.roundToInt

@Suppress("DEPRECATION")
class NativeChatHeaderTest : InstrumentationTestCase() {
    private fun item(kind: String, label: String, vararg extras: Pair<String, Any?>): Map<String, Any?> {
        val base = mutableMapOf<String, Any?>(
            "kind" to kind,
            "label" to label,
            "enabled" to true,
        )
        if (kind != "title") base["icon"] = 0xe001
        for ((key, value) in extras) base[key] = value
        return base
    }

    private fun items(
        hive: Map<String, Any?> = item("hive", "蜂群", "longPress" to true),
    ): List<Map<String, Any?>> = listOf(
        item("menu", "菜单"),
        item("back", "返回", "text" to "上一页"),
        item(
            "title", "对话标题",
            "text" to "示例会话",
            "detail" to "5 个会话 · 2 个运行中",
            "dot" to 0xff00aa00L,
        ),
        item("schedule", "定时任务"),
        item("agents", "子代理", "text" to "2 个"),
        item(
            "model", "切换模型",
            "text" to "deepseek-chat",
            "detail" to "high",
        ),
        hive,
        item("call", "语音通话"),
        item("panel", "面板"),
    )

    private fun model(
        revision: Int = 1,
        items: List<Map<String, Any?>> = items(),
    ): Map<String, Any?> = mapOf(
        "revision" to revision,
        "fg" to 0xff111111L,
        "muted" to 0xff666666L,
        "fill" to 0x11000000,
        "stroke" to 0x33000000,
        "titleSize" to 16.0,
        "statusSize" to 11.0,
        "labelSize" to 13.0,
        "items" to items,
    )

    private fun render(header: NativeChatHeader, data: Map<String, Any?>) {
        header.render(data, Typeface.DEFAULT, Typeface.DEFAULT)
    }

    fun testHeaderActionsAndStalePress() = runTestOnUiThread {
        val calls = mutableListOf<Pair<String, Map<String, Any>>>()
        val context = instrumentation.targetContext
        val header = NativeChatHeader(context) { method, args -> calls.add(method to args) }
        render(header, model())
        layout(header, widthDp = 420, heightDp = 56)

        // Every kind exposes a clickable root tagged "header-$kind" in item order.
        val kinds = listOf("menu", "back", "title", "schedule", "agents", "model", "hive", "call", "panel")
        val roots = kinds.map { kind ->
            header.findViewWithTag<View>("header-$kind")
                ?: throw AssertionError("Missing clickable root header-$kind")
        }
        assertEquals(kinds.size, roots.toSet().size)
        for ((index, root) in roots.withIndex()) {
            assertTrue("header-${kinds[index]} must be clickable", root.isClickable)
        }

        // Tap a few items: the callback carries revision, kind, an incrementing
        // positive event counter and a non-long-press flag.
        assertTrue(roots[0].performClick())
        assertTrue(roots[2].performClick())
        assertTrue(roots[6].performClick())
        assertEquals(
            listOf(
                "pick" to mapOf("revision" to 1, "kind" to "menu", "event" to 1, "longPress" to false),
                "pick" to mapOf("revision" to 1, "kind" to "title", "event" to 2, "longPress" to false),
                "pick" to mapOf("revision" to 1, "kind" to "hive", "event" to 3, "longPress" to false),
            ),
            calls,
        )

        // Long press fires only for items declaring longPress: true.
        val hive = roots[6]
        assertTrue("hive must be long-clickable", hive.isLongClickable)
        assertTrue(hive.performLongClick())
        assertEquals(
            "pick" to mapOf("revision" to 1, "kind" to "hive", "event" to 4, "longPress" to true),
            calls.last(),
        )
        assertFalse("menu must not be long-clickable", roots[0].isLongClickable)
        assertFalse(roots[0].performLongClick())
        assertFalse("title must not be long-clickable", roots[2].isLongClickable)
        assertEquals(4, calls.size)

        // Keep the menu stable for accessibility, retire only removed keys.
        val retired = roots[1]
        render(header, model(revision = 2, items = items().filterNot { it["kind"] == "back" }))
        assertFalse(retired.performClick())
        assertEquals(4, calls.size)
        val freshMenu = header.findViewWithTag<View>("header-menu")!!
        assertSame(roots[0], freshMenu)
        assertTrue(freshMenu.performClick())
        assertEquals(
            "pick" to mapOf("revision" to 2, "kind" to "menu", "event" to 5, "longPress" to false),
            calls.last(),
        )

        // A stale revision must not replace the current render.
        render(header, model(revision = 1))
        assertTrue(header.findViewWithTag<View>("header-menu")!!.performClick())
        assertEquals(2, calls.last().second["revision"])

        // Touch started on the old revision and released after a re-render is rejected.
        calls.clear()
        val tile = header.findViewWithTag<View>("header-menu")!!
        val downTime = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, 8f, 8f, 0)
        val up = MotionEvent.obtain(downTime, downTime + 30, MotionEvent.ACTION_UP, 8f, 8f, 0)
        try {
            tile.dispatchTouchEvent(down)
            render(header, model(revision = 3))
            tile.dispatchTouchEvent(up)
        } finally {
            down.recycle()
            up.recycle()
        }
        assertTrue(calls.isEmpty())

        // Disabled items keep their semantics visible but never emit picks.
        val disabled = items().toMutableList()
        disabled[3] = item("schedule", "定时任务", "enabled" to false)
        render(header, model(revision = 4, items = disabled))
        val locked = header.findViewWithTag<View>("header-schedule")!!
        assertFalse(locked.isEnabled)
        locked.performClick()
        assertTrue(calls.isEmpty())
    }

    fun testHeaderRejectsMalformedModels() = runTestOnUiThread {
        val context = instrumentation.targetContext
        val header = NativeChatHeader(context) { _, _ -> }
        val titleOnly = listOf(item("title", "标题", "text" to "T", "detail" to "D"))
        render(header, model(items = titleOnly))
        val original = header.findViewWithTag<View>("header-title")!!
        assertEquals("标题", original.contentDescription)
        assertEquals(View.ACCESSIBILITY_LIVE_REGION_POLITE, original.accessibilityLiveRegion)
        val malformed = listOf<Map<String, Any?>>(
            model(revision = 0),
            model(revision = -1),
            model(items = items() + item("menu", "重复菜单")),
            model(items = items().filterNot { it["kind"] == "title" }),
            model(items = listOf(item("menu", "菜单"))),  // no title item
            model(items = listOf(item("title", "标题", "detail" to "D"))),  // title without text
            model(items = listOf(item("title", "标题", "text" to "T", "detail" to false))),
            model(items = listOf(item("menu", "菜单", "longPress" to true)) + item("title", "标题", "text" to "T", "detail" to "D")),  // longPress is exclusive to hive
            model(items = listOf(item("hive", "蜂群", "longPress" to "yes")) + item("title", "标题", "text" to "T", "detail" to "D")),  // longPress must be boolean
            model(items = listOf(item("title", "标题", "text" to "T", "detail" to "D", "icon" to 0xe001))),
            model(items = listOf(item("menu", "菜单").minus("icon")) + item("title", "标题", "text" to "T", "detail" to "D")),
            model(items = listOf(item("bogus", "未知") ) + item("title", "标题", "text" to "T", "detail" to "D")),
            model(items = listOf(item("menu", " ") ) + item("title", "标题", "text" to "T", "detail" to "D")),
            model(items = titleOnly, revision = 1) - "fg",
            model(items = titleOnly) + ("titleSize" to 0.0),
            model(items = titleOnly) + ("statusSize" to -1.0),
            model(items = titleOnly) + ("labelSize" to Double.NaN),
        )
        for (bad in malformed) {
            try {
                render(header, bad)
                fail("Expected IllegalArgumentException for $bad")
            } catch (_: IllegalArgumentException) {
                assertSame(original, header.findViewWithTag<View>("header-title"))
            }
        }
        header.dispose()
    }

    fun testHeaderDisposeSuppressesLateActions() = runTestOnUiThread {
        val calls = mutableListOf<Pair<String, Map<String, Any>>>()
        val context = instrumentation.targetContext
        val header = NativeChatHeader(context) { method, args -> calls.add(method to args) }
        render(header, model())
        layout(header, widthDp = 420, heightDp = 56)
        val menu = header.findViewWithTag<View>("header-menu")!!
        val hive = header.findViewWithTag<View>("header-hive")!!
        header.dispose()
        menu.performClick()
        hive.performLongClick()
        render(header, model(revision = 2))
        assertTrue(calls.isEmpty())
    }

    fun testHeaderNarrowRtlLargeFontHorizontalScroll() = runTestOnUiThread {
        val base = instrumentation.targetContext
        val scaledConfig = Configuration(base.resources.configuration).apply { fontScale = 2.0f }
        val scaledContext = object : ContextThemeWrapper(
            base.createConfigurationContext(scaledConfig),
            android.R.style.Theme_Light_NoTitleBar,
        ) {
            override fun getApplicationInfo() = ApplicationInfo(super.getApplicationInfo()).apply {
                flags = flags or ApplicationInfo.FLAG_SUPPORTS_RTL
            }
        }
        val calls = mutableListOf<Pair<String, Map<String, Any>>>()
        val header = NativeChatHeader(scaledContext) { method, args -> calls.add(method to args) }
        header.layoutDirection = View.LAYOUT_DIRECTION_RTL
        render(header, model() + mapOf("titleSize" to 30.0, "statusSize" to 22.0, "labelSize" to 26.0))
        layout(header, widthDp = 160, heightDp = 88)
        assertEquals(View.LAYOUT_DIRECTION_RTL, header.layoutDirection)

        // The content may overflow horizontally on a very narrow screen; it must
        // remain reachable through a horizontal scroll rather than being dropped.
        val scroll = findHorizontalScroll(header)
        assertTrue(
            "scrollable content should exceed the narrow width",
            scroll.getChildAt(0).measuredWidth > scroll.measuredWidth,
        )
        scroll.scrollTo(0, 0)
        val startX = scroll.scrollX
        scroll.scrollTo(scroll.getChildAt(0).measuredWidth, 0)
        assertTrue("horizontal scroll must move", scroll.scrollX > startX)

        // Items are still actionable in the overflowed layout.
        val panel = header.findViewWithTag<View>("header-panel")!!
        assertTrue(panel.performClick())
        assertEquals("panel", calls.last().second["kind"])
        header.dispose()
    }

    private fun layout(view: View, widthDp: Int, heightDp: Int) {
        val density = view.resources.displayMetrics.density
        val width = (widthDp * density).roundToInt()
        val height = (heightDp * density).roundToInt()
        view.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
        )
        view.layout(0, 0, view.measuredWidth, view.measuredHeight)
    }

    private fun findHorizontalScroll(root: View): HorizontalScrollView {
        if (root is HorizontalScrollView) return root
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                try {
                    return findHorizontalScroll(root.getChildAt(i))
                } catch (_: AssertionError) {
                    // Keep searching the remaining children.
                }
            }
        }
        throw AssertionError("No HorizontalScrollView inside the header")
    }
}

package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.pm.ApplicationInfo
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.widget.TextView
import android.test.InstrumentationTestCase
import android.view.ContextThemeWrapper
import android.view.View
import android.widget.Button

@Suppress("DEPRECATION")
class NativeSettingsSearchPageTest : InstrumentationTestCase() {
    private val sampleEntries = listOf(
        mapOf(
            "id" to "text_size",
            "title" to "对话字号",
            "detail" to "界面 › 显示",
            "feature" to false,
            "enabled" to true,
            "bonus" to 10,
            "words" to listOf(mapOf("title" to "对话字号", "path" to "界面显示", "synonyms" to listOf(mapOf("text" to "字体大小", "normalized" to "字体大小")))),
        ),
        mapOf(
            "id" to "disabled_item",
            "title" to "不可用项",
            "detail" to "仅本机可用",
            "feature" to false,
            "enabled" to false,
            "bonus" to 0,
            "words" to listOf(mapOf("title" to "不可用项", "path" to "界面", "synonyms" to emptyList<Map<String, Any>>())),
        ),
        mapOf(
            "id" to "feat_export",
            "title" to "导出记录",
            "detail" to "全部功能 › 对话",
            "feature" to true,
            "enabled" to true,
            "bonus" to 5,
            "words" to listOf(mapOf("title" to "导出记录", "path" to "全部功能对话", "synonyms" to emptyList<Map<String, Any>>())),
        ),
    )

    private fun model(
        viewEpoch: Int = 1,
        askTemplate: String? = "问 AI：{query}",
        suggestions: List<String> = listOf("深色", "字号"),
        recent: List<String> = listOf("权限"),
    ): Map<String, Any?> = mapOf(
        "viewEpoch" to viewEpoch,
        "title" to "搜索设置",
        "hint" to "搜索设置项",
        "backLabel" to "返回",
        "clearLabel" to "清除",
        "commonLabel" to "常用",
        "recentLabel" to "最近搜索",
        "settingsLabel" to "设置",
        "featuresLabel" to "功能",
        "noResults" to "未找到相关设置",
        "askTemplate" to askTemplate,
        "suggestions" to suggestions,
        "recent" to recent,
        "bg" to 0xFFF4F5F7L,
        "card" to Color.WHITE,
        "fg" to Color.BLACK,
        "muted" to Color.DKGRAY,
        "accent" to Color.BLUE,
        "divider" to Color.LTGRAY,
    )

    private fun View.layoutAt(widthDp: Int, heightDp: Int = 640) {
        val density = resources.displayMetrics.density
        measure(
            View.MeasureSpec.makeMeasureSpec((widthDp * density).toInt(), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec((heightDp * density).toInt(), View.MeasureSpec.EXACTLY),
        )
        layout(0, 0, measuredWidth, measuredHeight)
    }

    fun testIdleChipsRecentGroupedHitsAskAiClearAndPreservedState() = runTestOnUiThread {
        val actions = mutableListOf<Pair<String, Map<String, Any>>>()
        val context = ContextThemeWrapper(instrumentation.targetContext, android.R.style.Theme_Material_Light)
        val index = NativeSettingsSearchIndex(sampleEntries)
        val page = NativeSettingsSearchPage(context) { method, args -> actions.add(method to args) }

        page.render(model(viewEpoch = 1), index)
        page.layoutAt(360, 640)

        assertEquals(Button::class.java.name, page.backButton.createAccessibilityNodeInfo().className)
        assertEquals(View.GONE, page.clearButton.visibility)
        assertNotNull(page.contentLayout.findViewWithTag<View>("suggestion:深色"))
        assertNotNull(page.contentLayout.findViewWithTag<View>("recent:权限"))

        // Tapping a suggestion chip fills query and shows grouped hits.
        page.contentLayout.findViewWithTag<View>("suggestion:字号")!!.performClick()
        assertEquals("字号", page.searchInput.text.toString())
        assertEquals(View.VISIBLE, page.clearButton.visibility)

        val enabledHit = page.contentLayout.findViewWithTag<View>("hit:text_size")!!
        enabledHit.performClick()
        assertEquals(
            listOf("open" to mapOf("viewEpoch" to 1, "query" to "字号", "id" to "text_size")),
            actions,
        )

        // Disabled hit is non-clickable and emits no action.
        actions.clear()
        page.searchInput.setText("字体大小")
        assertNotNull(page.contentLayout.findViewWithTag<View>("hit:text_size"))
        page.searchInput.setText("不可用")
        enabledHit.performClick()
        assertTrue(actions.isEmpty())
        val disabledHit = page.contentLayout.findViewWithTag<View>("hit:disabled_item")!!
        assertFalse(disabledHit.isEnabled)
        disabledHit.performClick()
        assertTrue(actions.isEmpty())

        // No-results state displays Ask AI button when askTemplate is present.
        page.searchInput.setText("不存在XYZ")
        assertNotNull(page.contentLayout.findViewWithTag<View>("no-results"))
        page.contentLayout.findViewWithTag<View>("ask-ai")!!.performClick()
        assertEquals(
            listOf("ask" to mapOf("viewEpoch" to 1, "query" to "不存在XYZ")),
            actions,
        )

        // Re-render on same epoch preserves typed query, cursor, and hides Ask AI when askTemplate is null.
        page.searchInput.setSelection(2)
        page.render(model(viewEpoch = 1, askTemplate = null), index, Typeface.SERIF)
        assertEquals(Typeface.SERIF, page.searchInput.typeface)
        assertEquals("不存在XYZ", page.searchInput.text.toString())
        assertEquals(2, page.searchInput.selectionStart)
        assertNull(page.contentLayout.findViewWithTag<View>("ask-ai"))

        // Back emits viewEpoch and current query.
        actions.clear()
        page.backButton.performClick()
        assertEquals(
            listOf("back" to mapOf("viewEpoch" to 1, "query" to "不存在XYZ")),
            actions,
        )

        // Clear restores idle state.
        page.clearButton.performClick()
        assertEquals("", page.searchInput.text.toString())
        assertEquals(View.GONE, page.clearButton.visibility)
        assertNotNull(page.contentLayout.findViewWithTag<View>("suggestion:深色"))

        assertEquals(Typeface.SERIF, page.contentLayout.findViewWithTag<TextView>("suggestion:深色")!!.typeface)

        // Stale epoch render ignored; dispose blocks callbacks.
        page.render(model(viewEpoch = 2), index)
        page.render(model(viewEpoch = 1, askTemplate = "old:{query}"), index)
        actions.clear()
        page.dispose()
        page.backButton.performClick()
        assertTrue(actions.isEmpty())
    }

    fun testSettingsSearchRtlLargeFontAndInvalidModelThrows() = runTestOnUiThread {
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
        val page = NativeSettingsSearchPage(scaledContext) { _, _ -> }
        val index = NativeSettingsSearchIndex(sampleEntries)
        try {
            page.render(mapOf("viewEpoch" to 0), index)
            fail("Expected IllegalArgumentException for invalid viewEpoch")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }
        page.layoutDirection = View.LAYOUT_DIRECTION_RTL
        page.render(model(viewEpoch = 1), index)
        page.layoutAt(320, 480)
        assertEquals(View.LAYOUT_DIRECTION_RTL, page.layoutDirection)
        page.dispose()
    }
}

package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.pm.ApplicationInfo
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.test.InstrumentationTestCase
import kotlin.math.roundToInt
import android.view.ContextThemeWrapper
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

@Suppress("DEPRECATION")
class NativeSettingsPageTest : InstrumentationTestCase() {
    private fun row(
        id: String,
        title: String,
        kind: String = "toggle",
        spot: String? = null,
        value: Any? = true,
        enabled: Boolean = true,
    ): Map<String, Any?> = buildMap {
        put("id", id)
        put("title", title)
        put("kind", kind)
        put("enabled", enabled)
        if (spot != null) put("spot", spot)
        if (value != null) put("value", value)
    }

    private fun pageModel(
        viewEpoch: Int = 1,
        title: String = "界面",
        backLabel: String = "返回",
        target: String? = null,
        groups: List<Map<String, Any?>> = listOf(
            mapOf(
                "id" to "panel-group",
                "title" to "首页",
                "spot" to "ui_mode",
                "panel" to mapOf("selected" to "native"),
            ),
            mapOf(
                "id" to "rows-group",
                "title" to "常规",
                "footer" to "修改立即生效",
                "rows" to listOf(
                    row("suggestions", "启动页推荐", spot = "chat_suggestions", value = true),
                    row("about", "打开网页", kind = "action", value = null),
                ),
            ),
        ),
    ): Map<String, Any?> = buildMap {
        put("viewEpoch", viewEpoch)
        put("title", title)
        put("backLabel", backLabel)
        if (target != null) put("target", target)
        put("bg", 0xFFF4F5F7L)
        put("card", Color.WHITE)
        put("fg", Color.BLACK)
        put("muted", Color.DKGRAY)
        put("accent", Color.BLUE)
        put("divider", Color.LTGRAY)
        put("groups", groups)
    }

    private fun View.layoutAt(widthDp: Int, heightDp: Int = 360) {
        val density = resources.displayMetrics.density
        measure(
            View.MeasureSpec.makeMeasureSpec((widthDp * density).toInt(), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec((heightDp * density).toInt(), View.MeasureSpec.EXACTLY),
        )
        layout(0, 0, measuredWidth, measuredHeight)
    }

    fun testFilterKeepsCursorAcrossResultsAndRetiresWithPage() = runTestOnUiThread {
        val events = mutableListOf<Triple<Int, String, Any>>()
        val context = ContextThemeWrapper(instrumentation.targetContext, android.R.style.Theme_Material_Light)
        val page = NativeSettingsPage(context, {}, { epoch, id, value -> events.add(Triple(epoch, id, value)) })
        fun model(epoch: Int, query: String) = pageModel(viewEpoch = epoch, groups = emptyList()) +
            ("filter" to mapOf("hint" to "搜索", "clear" to "清空", "query" to query))
        page.render(model(1, ""), emptyMap())
        page.layoutAt(320)
        val input = checkNotNull(page.filterField)
        input.setText("周报")
        input.setSelection(1)
        page.render(model(1, "周"), emptyMap())
        assertEquals("周报", input.text.toString())
        assertEquals(1, input.selectionStart)
        assertEquals(listOf(Triple(1, "filter-query", "周报")), events)
        page.render(model(2, "周报"), emptyMap())
        input.text.clear()
        assertEquals(Triple(2, "filter-query", ""), events.last())
        page.dispose()
        input.setText("late")
        assertEquals(2, events.size)
    }

    fun testPanelInjectionRowReuseDynamicRemovalEpochIsolationAndTargetHighlight() = runTestOnUiThread {
        val backs = mutableListOf<Int>()
        val rowEvents = mutableListOf<Triple<Int, String, Any>>()
        val context = ContextThemeWrapper(instrumentation.targetContext, android.R.style.Theme_Material_Light)
        val injectedPanel = TextView(context).apply { text = "injected" }
        val page = NativeSettingsPage(
            context,
            onBack = { backs.add(it) },
            onRow = { epoch, id, value -> rowEvents.add(Triple(epoch, id, value)) },
        )

        page.render(pageModel(viewEpoch = 1, target = "chat_suggestions"), mapOf("panel-group" to injectedPanel))
        page.layoutAt(360, 480)

        // Top bar heading & accessible back button.
        assertEquals("界面", page.titleView.text.toString())
        assertEquals(Button::class.java.name, page.backButton.createAccessibilityNodeInfo().className)
        assertEquals("返回", page.backButton.contentDescription.toString())
        page.backButton.performClick()
        assertEquals(listOf(1), backs)

        // Panel view injected cleanly into panel group.
        assertSame(injectedPanel.parent.parent, page.contentLayout.findViewWithTag<View>("panel-group"))

        // Target highlights exactly once per epoch.
        assertTrue(page.applyPendingTargetHighlight())
        assertFalse(page.applyPendingTargetHighlight())

        // Row identity is reused across re-renders of the same group/row id.
        val firstRow = page.contentLayout.findViewWithTag<NativeSettingsRow>("suggestions")!!
        page.render(pageModel(viewEpoch = 1, target = "chat_suggestions"), mapOf("panel-group" to injectedPanel))
        assertSame(firstRow, page.contentLayout.findViewWithTag<NativeSettingsRow>("suggestions"))
        assertFalse(page.applyPendingTargetHighlight())

        // Removing a row detaches it cleanly; advancing epoch blocks stale epoch renders.
        page.render(
            pageModel(
                viewEpoch = 2,
                groups = listOf(
                    mapOf(
                        "id" to "rows-group",
                        "title" to "常规",
                        "rows" to listOf(row("about", "打开网页", kind = "action", value = null)),
                    ),
                ),
            ),
            emptyMap(),
        )
        assertNull(page.contentLayout.findViewWithTag<View>("suggestions"))
        assertNull(page.contentLayout.findViewWithTag<View>("panel-group"))

        firstRow.headerRow.performClick()
        assertTrue(rowEvents.isEmpty())

        // Stale epoch render is ignored completely.
        page.render(pageModel(viewEpoch = 1, title = "旧标题"), emptyMap())
        assertEquals("界面", page.titleView.text.toString())

        // Back button carries new epoch 2.
        backs.clear()
        page.backButton.performClick()
        assertEquals(listOf(2), backs)
        page.dispose()

        // Disposed page ignores late renders and back clicks.
        backs.clear()
        page.render(pageModel(viewEpoch = 3), emptyMap())
        page.backButton.performClick()
        assertTrue(backs.isEmpty())
        assertTrue(rowEvents.isEmpty())
    }

    fun testRtlLargeFontAndInvalidModelThrows() = runTestOnUiThread {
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
        val page = NativeSettingsPage(scaledContext, onBack = {}, onRow = { _, _, _ -> })
        val badPayloads = listOf(
            mapOf("viewEpoch" to 1),
            pageModel(viewEpoch = 0),
            pageModel(groups = listOf(mapOf("id" to "g1", "title" to "bad"))),
            pageModel(groups = listOf(mapOf("id" to "dup", "rows" to emptyList<Any>()), mapOf("id" to "dup", "rows" to emptyList<Any>()))),
        )
        for (bad in badPayloads) {
            try {
                page.render(bad, emptyMap())
                fail("Expected IllegalArgumentException for $bad")
            } catch (_: IllegalArgumentException) {
                // Expected.
            }
        }

        page.layoutDirection = View.LAYOUT_DIRECTION_RTL
        page.render(pageModel(viewEpoch = 1), emptyMap())
        page.layoutAt(320, 480)
        assertEquals(View.LAYOUT_DIRECTION_RTL, page.layoutDirection)
        assertTrue(page.contentLayout.childCount == 2)
        assertTrue(page.findViewWithTag<LinearLayout>("rows-group")!!.measuredHeight > 0)
        page.dispose()
    }

    fun testHubPageSearchCapsuleOverviewIconTypefaceDividerAndNonHubUnchanged() = runTestOnUiThread {
        val context = ContextThemeWrapper(instrumentation.targetContext, android.R.style.Theme_Material_Light)
        val density = context.resources.displayMetrics.density
        val events = mutableListOf<Triple<Int, String, Any>>()
        val page = NativeSettingsPage(
            context,
            onBack = {},
            onRow = { epoch, id, value -> events.add(Triple(epoch, id, value)) },
        )

        val hubModel = pageModel(
            viewEpoch = 1,
            title = "设置",
            groups = listOf(
                mapOf(
                    "id" to "search-group",
                    "title" to "",
                    "rows" to listOf(
                        mapOf(
                            "id" to "search",
                            "title" to "搜索设置",
                            "kind" to "action",
                            "enabled" to true,
                            "icon" to 0xE100,
                            "style" to "search",
                        ),
                    ),
                ),
                mapOf(
                    "id" to "overview-group",
                    "title" to "",
                    "rows" to listOf(
                        mapOf(
                            "id" to "account",
                            "title" to "DeepSeek 账号",
                            "detail" to "余额 ¥10.00",
                            "kind" to "action",
                            "enabled" to true,
                            "icon" to 0xE200,
                            "tint" to Color.BLUE,
                            "style" to "overview",
                        ),
                    ),
                ),
                mapOf(
                    "id" to "ai-group",
                    "title" to "AI",
                    "rows" to listOf(
                        mapOf(
                            "id" to "models",
                            "title" to "模型",
                            "kind" to "action",
                            "enabled" to true,
                            "icon" to 0xE300,
                            "tint" to Color.MAGENTA,
                        ),
                        mapOf(
                            "id" to "perm",
                            "title" to "权限",
                            "detail" to "完全权限",
                            "detailColor" to Color.RED,
                            "kind" to "action",
                            "enabled" to true,
                            "icon" to 0xE301,
                            "tint" to Color.MAGENTA,
                        ),
                    ),
                ),
            ),
        ) + ("hub" to true)

        page.render(hubModel, emptyMap(), Typeface.MONOSPACE, Typeface.SERIF)
        page.layoutAt(360, 640)

        // Search group drops its outer card background so only the capsule draws.
        val searchGroup = page.contentLayout.findViewWithTag<LinearLayout>("search-group")!!
        val searchCard = searchGroup.getChildAt(1) as LinearLayout
        assertEquals(Color.TRANSPARENT, (searchCard.background as ColorDrawable).color)
        assertFalse(searchCard.clipToOutline)
        val searchRow = searchGroup.findViewWithTag<NativeSettingsRow>("search")!!
        assertEquals(Typeface.MONOSPACE, searchRow.iconView.typeface)
        assertEquals(Typeface.SERIF, searchRow.titleView.typeface)
        assertEquals(Typeface.create(Typeface.SERIF, Typeface.BOLD), page.titleView.typeface)
        assertEquals(View.VISIBLE, searchRow.iconBadge.visibility)
        assertTrue(searchRow.headerRow.background is GradientDrawable)

        // Overview group keeps its rounded outer card and shows a bold overview row.
        val overviewGroup = page.contentLayout.findViewWithTag<LinearLayout>("overview-group")!!
        val overviewCard = overviewGroup.getChildAt(1) as LinearLayout
        assertTrue(overviewCard.background is GradientDrawable)
        assertTrue(overviewCard.clipToOutline)
        val overviewRow = overviewGroup.findViewWithTag<NativeSettingsRow>("account")!!
        assertTrue(overviewRow.titleView.typeface.isBold)

        // Normal hub group aligns divider past the leading icon badge.
        val aiGroup = page.contentLayout.findViewWithTag<LinearLayout>("ai-group")!!
        val aiCard = aiGroup.getChildAt(1) as LinearLayout
        val divider = aiCard.getChildAt(1)
        val dividerLp = divider.layoutParams as LinearLayout.LayoutParams
        assertEquals((density * 58).roundToInt(), dividerLp.marginStart)
        val permRow = aiGroup.findViewWithTag<NativeSettingsRow>("perm")!!
        assertEquals(Color.RED, permRow.detailView.currentTextColor)
        permRow.headerRow.performClick()
        assertEquals(listOf(Triple(1, "perm", true)), events)

        // Non-hub page remains completely unaffected (card background + 16dp divider inset).
        page.render(
            pageModel(
                viewEpoch = 2,
                groups = listOf(
                    mapOf(
                        "id" to "plain-group",
                        "title" to "常规",
                        "rows" to listOf(
                            row("r1", "第一项", kind = "action", value = null),
                            row("r2", "第二项", kind = "action", value = null),
                        ),
                    ),
                ),
            ),
            emptyMap(),
        )
        val plainGroup = page.contentLayout.findViewWithTag<LinearLayout>("plain-group")!!
        val plainCard = plainGroup.getChildAt(1) as LinearLayout
        assertTrue(plainCard.background is GradientDrawable)
        val plainDividerLp = plainCard.getChildAt(1).layoutParams as LinearLayout.LayoutParams
        assertEquals((density * 16).roundToInt(), plainDividerLp.marginStart)
        assertEquals(View.GONE, plainGroup.findViewWithTag<NativeSettingsRow>("r1")!!.iconBadge.visibility)
        page.dispose()
    }

    fun testHubPageRtlLargeFontAndInvalidHubFlag() = runTestOnUiThread {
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
        val page = NativeSettingsPage(scaledContext, onBack = {}, onRow = { _, _, _ -> })
        try {
            page.render(pageModel(viewEpoch = 1) + ("hub" to "yes"), emptyMap())
            fail("Expected IllegalArgumentException for non-boolean hub flag")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }

        page.layoutDirection = View.LAYOUT_DIRECTION_RTL
        val model = pageModel(
            viewEpoch = 1,
            title = "设置",
            groups = listOf(
                mapOf(
                    "id" to "search-group",
                    "title" to "",
                    "rows" to listOf(
                        mapOf(
                            "id" to "search",
                            "title" to "搜索设置",
                            "kind" to "action",
                            "enabled" to true,
                            "icon" to 0xE100,
                            "style" to "search",
                        ),
                    ),
                ),
                mapOf(
                    "id" to "overview-group",
                    "title" to "",
                    "rows" to listOf(
                        mapOf(
                            "id" to "account",
                            "title" to "账户概览",
                            "detail" to "运行中",
                            "kind" to "action",
                            "enabled" to true,
                            "icon" to 0xE200,
                            "style" to "overview",
                        ),
                    ),
                ),
            ),
        ) + ("hub" to true)
        page.render(model, emptyMap(), Typeface.DEFAULT)
        page.layoutAt(320, 480)
        assertEquals(View.LAYOUT_DIRECTION_RTL, page.layoutDirection)
        assertTrue(page.findViewWithTag<LinearLayout>("search-group")!!.measuredHeight > 0)
        assertTrue(page.findViewWithTag<LinearLayout>("overview-group")!!.measuredHeight > 0)
        page.dispose()
    }

    fun testUsageNoticeAndToggleRemainAccessibleOnNarrowSettingsPage() = runTestOnUiThread {
        val base = instrumentation.targetContext
        val config = Configuration(base.resources.configuration).apply { fontScale = 2f }
        val context = ContextThemeWrapper(base.createConfigurationContext(config), android.R.style.Theme_Material_Light)
        val events = mutableListOf<Pair<String, Any>>()
        val notices = mutableListOf<String>()
        val page = NativeSettingsPage(
            context, onBack = {},
            onRow = { _, id, value -> events.add(id to value) },
            onVisible = { _, id -> notices.add(id) },
        )
        val id = "usage-stats"
        val label = "Send anonymous usage statistics"
        val group = mapOf("id" to "privacy", "title" to "Privacy", "rows" to listOf(row(id, label, spot = id)))
        val payload = pageModel(target = id, groups = listOf(group)) + ("observeRow" to id)
        page.render(payload, emptyMap())
        page.layoutAt(320, 640)
        assertTrue(page.applyPendingTargetHighlight())
        page.checkObservedRowVisible()
        assertEquals(listOf(id), notices)
        val view = page.contentLayout.findViewWithTag<NativeSettingsRow>(id)!!
        val node = view.headerRow.createAccessibilityNodeInfo()
        assertTrue(node.isCheckable)
        assertTrue(node.isChecked)
        assertEquals(label, node.contentDescription.toString())
        assertTrue(view.titleView.lineCount > 1)
        view.headerRow.performClick()
        view.headerRow.performClick()
        assertEquals(listOf(id to false, id to true), events)
        page.render(payload, emptyMap())
        page.layoutAt(320, 640)
        assertSame(view, page.contentLayout.findViewWithTag<NativeSettingsRow>(id))
        assertFalse(page.checkObservedRowVisible())
        assertEquals(listOf(id), notices)
        page.dispose()
    }

    fun testObserveRowVisibleCallbackDeduplicationScrollReturnAndMissingRow() = runTestOnUiThread {
        val context = ContextThemeWrapper(instrumentation.targetContext, android.R.style.Theme_Material_Light)
        val rowEvents = mutableListOf<Triple<Int, String, Any>>()
        val visibleEvents = mutableListOf<Pair<Int, String>>()
        val page = NativeSettingsPage(
            context,
            onBack = {},
            onRow = { epoch, id, value -> rowEvents.add(Triple(epoch, id, value)) },
            onVisible = { epoch, id -> visibleEvents.add(epoch to id) },
        )
        val rows = (0 until 20).map { i ->
            mapOf(
                "id" to "r$i",
                "title" to "诊断项 $i",
                "detail" to "只读说明 $i",
                "kind" to "info",
            )
        }
        val groups = listOf(mapOf("id" to "diag-group", "title" to "诊断", "rows" to rows))

        // Non-existent observeRow never fires.
        page.render(pageModel(viewEpoch = 1, groups = groups) + ("observeRow" to "missing"), emptyMap())
        page.layoutAt(360, 320)
        assertFalse(page.checkObservedRowVisible())
        assertTrue(visibleEvents.isEmpty())

        // Offscreen observed row waits until its center enters the scroll viewport.
        page.render(pageModel(viewEpoch = 1, groups = groups) + ("observeRow" to "r18"), emptyMap())
        page.layoutAt(360, 320)
        assertFalse(page.checkObservedRowVisible())
        assertTrue(visibleEvents.isEmpty())

        page.scrollView.scrollTo(0, page.contentLayout.height)
        page.checkObservedRowVisible()
        assertEquals(listOf(1 to "r18"), visibleEvents)
        assertTrue(rowEvents.isEmpty())

        // Same viewEpoch + id is deduplicated across re-checks and re-renders.
        assertFalse(page.checkObservedRowVisible())
        page.render(pageModel(viewEpoch = 1, groups = groups) + ("observeRow" to "r18"), emptyMap())
        page.layoutAt(360, 320)
        assertFalse(page.checkObservedRowVisible())
        assertEquals(listOf(1 to "r18"), visibleEvents)

        // New viewEpoch (e.g. returning to the page) reports again once visible.
        page.scrollView.scrollTo(0, 0)
        page.render(pageModel(viewEpoch = 2, groups = groups) + ("observeRow" to "r18"), emptyMap())
        page.layoutAt(360, 320)
        assertFalse(page.checkObservedRowVisible())
        assertEquals(listOf(1 to "r18"), visibleEvents)

        page.scrollView.scrollTo(0, page.contentLayout.height)
        page.checkObservedRowVisible()
        assertEquals(listOf(1 to "r18", 2 to "r18"), visibleEvents)
        assertTrue(rowEvents.isEmpty())

        page.dispose()
        assertFalse(page.checkObservedRowVisible())
        assertEquals(listOf(1 to "r18", 2 to "r18"), visibleEvents)
    }
}

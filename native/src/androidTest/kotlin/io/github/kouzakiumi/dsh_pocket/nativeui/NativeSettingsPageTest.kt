package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.pm.ApplicationInfo
import android.content.res.Configuration
import android.graphics.Color
import android.test.InstrumentationTestCase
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
}

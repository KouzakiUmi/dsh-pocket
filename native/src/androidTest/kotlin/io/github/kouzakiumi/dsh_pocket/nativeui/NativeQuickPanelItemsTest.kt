package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.pm.ApplicationInfo
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Rect
import android.os.SystemClock
import android.test.InstrumentationTestCase
import android.view.ContextThemeWrapper
import android.view.MotionEvent
import android.view.View
import android.widget.CheckBox
import android.widget.LinearLayout

@Suppress("DEPRECATION")
class NativeQuickPanelItemsTest : InstrumentationTestCase() {
    private val defaultLabels = mapOf(
        "web" to "Web 界面",
        "remote" to "远程连接",
        "plugins" to "插件管理",
        "engine" to "本地引擎",
        "settings" to "系统设置",
        "settingsSearch" to "搜索设置",
        "features" to "更多功能",
    )

    private fun rows(
        order: List<String> = NativeQuickPanelItemsModel.EXPECTED_IDS,
        checked: Set<String> = setOf("plugins", "engine", "settings"),
    ): List<Map<String, Any?>> = order.map { id ->
        mapOf("id" to id, "label" to defaultLabels.getValue(id), "checked" to (id in checked))
    }

    private fun model(
        viewEpoch: Int = 1,
        revision: Int = 0,
        items: List<Map<String, Any?>> = rows(),
    ): Map<String, Any?> = mapOf(
        "viewEpoch" to viewEpoch,
        "revision" to revision,
        "rows" to items,
        "dragLabel" to "拖动排序",
        "moveUp" to "上移",
        "moveDown" to "下移",
        "fg" to Color.BLACK,
        "muted" to Color.DKGRAY,
        "card" to Color.WHITE,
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

    private fun currentOrder(panel: NativeQuickPanelItems): List<String> {
        val ids = mutableListOf<String>()
        for (i in 0 until panel.cardView.childCount) {
            val child = panel.cardView.getChildAt(i)
            val tag = child.tag as? String ?: continue
            if (tag != NativeQuickPanelItems.DIVIDER_TAG) ids.add(tag)
        }
        return ids
    }

    private fun drag(panel: NativeQuickPanelItems, id: String, distance: Float, cancel: Boolean = false) {
        val grip = panel.findViewWithTag<View>("drag-handle-$id")!!
        val bounds = Rect()
        grip.getDrawingRect(bounds)
        panel.offsetDescendantRectToMyCoords(grip, bounds)
        val start = SystemClock.uptimeMillis()
        fun send(action: Int, dy: Float) {
            val event = MotionEvent.obtain(
                start, SystemClock.uptimeMillis(), action, bounds.exactCenterX(), bounds.exactCenterY() + dy, 0,
            )
            try {
                assertTrue(panel.dispatchTouchEvent(event))
            } finally {
                event.recycle()
            }
        }
        send(MotionEvent.ACTION_DOWN, 0f)
        send(MotionEvent.ACTION_MOVE, distance * 0.6f)
        send(MotionEvent.ACTION_MOVE, distance)
        send(if (cancel) MotionEvent.ACTION_CANCEL else MotionEvent.ACTION_UP, distance)
    }

    fun testContinuousToggleMoveStaleRevisionAndEpochIsolation() = runTestOnUiThread {
        val actions = mutableListOf<Pair<String, Map<String, Any>>>()
        val context = ContextThemeWrapper(instrumentation.targetContext, android.R.style.Theme_Material_Light)
        val panel = NativeQuickPanelItems(
            context,
            action = { method, value -> actions.add(method to value) },
            onHeightChanged = {},
        )

        // All unchecked is valid.
        panel.render(model(viewEpoch = 1, revision = 0, items = rows(checked = emptySet())))
        panel.layoutAt(360, 640)

        val webRow = panel.findViewWithTag<LinearLayout>("web")!!
        val remoteRow = panel.findViewWithTag<LinearLayout>("remote")!!
        assertFalse(webRow.createAccessibilityNodeInfo().isChecked)

        // Rapid consecutive toggles increment seq locally.
        webRow.performClick()
        remoteRow.performClick()
        assertTrue(webRow.createAccessibilityNodeInfo().isChecked)
        assertTrue(remoteRow.createAccessibilityNodeInfo().isChecked)
        assertEquals(
            listOf(
                "toggle" to mapOf("viewEpoch" to 1, "seq" to 1, "id" to "web", "checked" to true),
                "toggle" to mapOf("viewEpoch" to 1, "seq" to 2, "id" to "remote", "checked" to true),
            ),
            actions,
        )

        // Stale revision (0 and 1 < localSeq 2) must NOT revert optimistic state.
        panel.render(model(viewEpoch = 1, revision = 0, items = rows(checked = emptySet())))
        panel.render(model(viewEpoch = 1, revision = 1, items = rows(checked = setOf("web"))))
        assertTrue(webRow.createAccessibilityNodeInfo().isChecked)
        assertTrue(remoteRow.createAccessibilityNodeInfo().isChecked)

        // TalkBack move-down / move-up actions emit move with sequential seq.
        actions.clear()
        val webNode = webRow.createAccessibilityNodeInfo()
        assertEquals(CheckBox::class.java.name, webNode.className)
        assertTrue(webNode.actionList.any { it.id == NativeQuickPanelItems.ACTION_MOVE_DOWN })
        assertFalse(webNode.actionList.any { it.id == NativeQuickPanelItems.ACTION_MOVE_UP })

        assertTrue(webRow.performAccessibilityAction(NativeQuickPanelItems.ACTION_MOVE_DOWN, null))
        assertEquals("remote", currentOrder(panel)[0])
        assertEquals("web", currentOrder(panel)[1])
        assertEquals(
            listOf("move" to mapOf("viewEpoch" to 1, "seq" to 3, "id" to "web", "to" to 1)),
            actions,
        )

        // Row view identity preserved across reorder.
        assertSame(webRow, panel.findViewWithTag<LinearLayout>("web"))

        // Last row exposes moveUp but not moveDown.
        val featuresRow = panel.findViewWithTag<LinearLayout>("features")!!
        val featuresNode = featuresRow.createAccessibilityNodeInfo()
        assertTrue(featuresNode.actionList.any { it.id == NativeQuickPanelItems.ACTION_MOVE_UP })
        assertFalse(featuresNode.actionList.any { it.id == NativeQuickPanelItems.ACTION_MOVE_DOWN })

        // Epoch bump resets seq and ignores stale previous epoch.
        actions.clear()
        panel.render(model(viewEpoch = 2, revision = 0, items = rows(checked = setOf("settings"))))
        panel.render(model(viewEpoch = 1, revision = 99, items = rows(checked = setOf("web"))))
        assertEquals(NativeQuickPanelItemsModel.EXPECTED_IDS, currentOrder(panel))
        val freshWeb = panel.findViewWithTag<LinearLayout>("web")!!
        assertFalse(freshWeb.createAccessibilityNodeInfo().isChecked)
        assertTrue(panel.findViewWithTag<LinearLayout>("settings")!!.createAccessibilityNodeInfo().isChecked)

        webRow.performClick()
        assertTrue(actions.isEmpty())
        freshWeb.performClick()
        assertEquals(
            listOf("toggle" to mapOf("viewEpoch" to 2, "seq" to 1, "id" to "web", "checked" to true)),
            actions,
        )
        panel.dispose()
    }

    fun testDragHandleReordersWithoutConsumingSeqOnStart() = runTestOnUiThread {
        val actions = mutableListOf<Pair<String, Map<String, Any>>>()
        val context = ContextThemeWrapper(instrumentation.targetContext, android.R.style.Theme_Material_Light)
        val panel = NativeQuickPanelItems(
            context,
            action = { method, value -> actions.add(method to value) },
            onHeightChanged = {},
        )
        panel.render(model(viewEpoch = 1, revision = 0))
        panel.layoutAt(360, 640)

        val webRow = panel.findViewWithTag<LinearLayout>("web")!!
        val step = webRow.height.toFloat()
        assertTrue(step > 0f)

        drag(panel, "web", step * 2.1f)

        assertEquals(
            listOf(
                "dragStart" to mapOf("viewEpoch" to 1, "id" to "web"),
                "move" to mapOf("viewEpoch" to 1, "seq" to 1, "id" to "web", "to" to 2),
            ),
            actions,
        )
        assertEquals(listOf("remote", "plugins", "web"), currentOrder(panel).take(3))

        // Cancel emits dragStart only and leaves order untouched.
        actions.clear()
        panel.layoutAt(360, 640)
        drag(panel, "remote", step * 2f, cancel = true)
        assertEquals(listOf("dragStart" to mapOf("viewEpoch" to 1, "id" to "remote")), actions)
        assertEquals(listOf("remote", "plugins", "web"), currentOrder(panel).take(3))
        panel.dispose()
    }

    fun testDragAcrossWrappedLabelUsesMeasuredHeight() = runTestOnUiThread {
        val actions = mutableListOf<String>()
        val panel = NativeQuickPanelItems(
            ContextThemeWrapper(instrumentation.targetContext, android.R.style.Theme_Material_Light),
            action = { method, _ -> actions.add(method) },
            onHeightChanged = {},
        )
        val items = rows().toMutableList()
        items[1] = items[1] + ("label" to "Remote host with a long display name ".repeat(5))
        panel.render(model(items = items))
        panel.layoutAt(320, 320)
        val web = panel.findViewWithTag<LinearLayout>("web")!!
        val remote = panel.findViewWithTag<LinearLayout>("remote")!!
        assertTrue(remote.height > web.height * 1.5f)
        // Moving by most of one short row should not cross the wrapped neighbour.
        drag(panel, "web", web.height * 0.7f)
        assertEquals(listOf("dragStart"), actions)
        assertEquals("web", currentOrder(panel).first())
        drag(panel, "web", remote.height * 0.6f)
        assertEquals(listOf("dragStart", "dragStart", "move"), actions)
        assertEquals(listOf("remote", "web"), currentOrder(panel).take(2))
        panel.dispose()
    }

    fun testNarrowScreenLargeFontRtlScrollAndInvalidRenderDispose() = runTestOnUiThread {
        val actions = mutableListOf<Pair<String, Map<String, Any>>>()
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
        val panel = NativeQuickPanelItems(
            scaledContext,
            action = { method, value -> actions.add(method to value) },
            onHeightChanged = {},
        )

        val badPayloads = listOf(
            mapOf("viewEpoch" to 1),
            model(viewEpoch = 0),
            model(revision = -1),
            model(items = rows().drop(1)),
            model(items = rows().toMutableList().apply { this[6] = this[0] }),
        )
        for (bad in badPayloads) {
            try {
                panel.render(bad)
                fail("Expected IllegalArgumentException for $bad")
            } catch (_: IllegalArgumentException) {
                // Expected.
            }
        }

        panel.layoutDirection = View.LAYOUT_DIRECTION_RTL
        panel.render(model(viewEpoch = 1, revision = 0))
        panel.layoutAt(320, 260)
        assertEquals(View.LAYOUT_DIRECTION_RTL, panel.layoutDirection)
        val content = panel.getChildAt(0)
        assertTrue(
            "Expected scrollable content (${content.measuredHeight} > ${panel.measuredHeight})",
            content.measuredHeight > panel.measuredHeight,
        )

        // Dispose suppresses late renders and actions.
        panel.dispose()
        panel.render(model(viewEpoch = 2, revision = 0))
        panel.findViewWithTag<LinearLayout>("web")!!.performClick()
        assertTrue(actions.isEmpty())
    }
}

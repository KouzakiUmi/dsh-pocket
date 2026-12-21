package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.pm.ApplicationInfo
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.test.InstrumentationTestCase
import android.view.ContextThemeWrapper
import android.view.View
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView

@Suppress("DEPRECATION")
class NativeSlimModePanelTest : InstrumentationTestCase() {
    private val defaultMeta = listOf(
        Triple("companion", "伙伴小屋", "她的房间、常驻和门廊"),
        Triple("tavern", "酒馆", "角色卡和故事"),
        Triple("pets", "桌宠", "对话里的桌面宠物"),
        Triple("community", "社区", "论坛与群组"),
        Triple("workshop", "工坊", "主题和角色"),
    )

    private fun rows(shown: Set<String> = setOf("community")): List<Map<String, Any?>> =
        defaultMeta.mapIndexed { index, (id, title, detail) ->
            mapOf(
                "id" to id,
                "title" to title,
                "detail" to detail,
                "icon" to (0xe000 + index),
                "shown" to (id in shown),
            )
        }

    private fun model(
        viewEpoch: Int = 1,
        revision: Int = 0,
        loaded: Boolean = true,
        items: List<Map<String, Any?>> = rows(),
    ): Map<String, Any?> = mapOf(
        "viewEpoch" to viewEpoch,
        "revision" to revision,
        "loaded" to loaded,
        "rows" to items,
        "fg" to Color.BLACK,
        "muted" to Color.DKGRAY,
        "accent" to Color.BLUE,
        "onAccent" to Color.WHITE,
        "track" to Color.LTGRAY,
        "thumb" to Color.GRAY,
        "divider" to Color.LTGRAY,
    )

    private fun View.layoutAt(widthDp: Int) {
        val density = resources.displayMetrics.density
        measure(
            View.MeasureSpec.makeMeasureSpec((widthDp * density).toInt(), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        layout(0, 0, measuredWidth, measuredHeight)
    }

    fun testLoadedGuardRapidToggleStaleRevisionAndEpochIsolation() = runTestOnUiThread {
        val actions = mutableListOf<Pair<String, Map<String, Any>>>()
        val context = ContextThemeWrapper(instrumentation.targetContext, android.R.style.Theme_Material_Light)
        val panel = NativeSlimModePanel(
            context,
            action = { method, value -> actions.add(method to value) },
            onHeightChanged = {},
        )

        // While loaded=false, rows are disabled and emit no toggles.
        panel.render(model(viewEpoch = 1, revision = 0, loaded = false), Typeface.DEFAULT)
        panel.layoutAt(320)
        val companionRow = panel.findViewWithTag<LinearLayout>("companion")!!
        val petsRow = panel.findViewWithTag<LinearLayout>("pets")!!
        assertFalse(companionRow.isEnabled)
        companionRow.performClick()
        assertTrue(actions.isEmpty())

        // Once loaded=true, Switch TalkBack semantics apply and rapid toggles emit sequential seq.
        panel.render(model(viewEpoch = 1, revision = 0, loaded = true), Typeface.DEFAULT)
        assertTrue(companionRow.isEnabled)
        val initialNode = companionRow.createAccessibilityNodeInfo()
        assertEquals(Switch::class.java.name, initialNode.className)
        assertTrue(initialNode.isCheckable)
        assertFalse(initialNode.isChecked)
        assertEquals("伙伴小屋, 她的房间、常驻和门廊", initialNode.contentDescription.toString())

        companionRow.performClick()
        petsRow.performClick()
        assertSame(companionRow, panel.findViewWithTag<LinearLayout>("companion"))
        assertTrue(companionRow.createAccessibilityNodeInfo().isChecked)
        assertTrue(petsRow.createAccessibilityNodeInfo().isChecked)
        assertEquals(
            listOf(
                "toggle" to mapOf("viewEpoch" to 1, "seq" to 1, "id" to "companion", "shown" to true),
                "toggle" to mapOf("viewEpoch" to 1, "seq" to 2, "id" to "pets", "shown" to true),
            ),
            actions,
        )

        // Stale revisions (0 and 1 < localSeq 2) do not roll back optimistic state.
        panel.render(model(viewEpoch = 1, revision = 0, loaded = false, items = rows(emptySet())), Typeface.DEFAULT)
        assertTrue(companionRow.isEnabled)
        panel.render(model(viewEpoch = 1, revision = 1, items = rows(setOf("companion"))), Typeface.DEFAULT)
        assertTrue(companionRow.createAccessibilityNodeInfo().isChecked)
        assertTrue(petsRow.createAccessibilityNodeInfo().isChecked)

        // Newer epoch resets seq and isolates stale previous epoch.
        actions.clear()
        panel.render(model(viewEpoch = 2, revision = 0, items = rows(setOf("tavern"))), Typeface.DEFAULT)
        panel.render(model(viewEpoch = 1, revision = 99, items = rows(setOf("companion"))), Typeface.DEFAULT)
        val currentRow = panel.findViewWithTag<LinearLayout>("companion")!!
        assertFalse(currentRow.createAccessibilityNodeInfo().isChecked)
        assertTrue(panel.findViewWithTag<LinearLayout>("tavern")!!.createAccessibilityNodeInfo().isChecked)

        companionRow.performClick()
        assertTrue(actions.isEmpty())
        currentRow.performClick()
        assertEquals(
            listOf("toggle" to mapOf("viewEpoch" to 2, "seq" to 1, "id" to "companion", "shown" to true)),
            actions,
        )
        panel.dispose()
    }

    fun testDynamicFontScaleRtlIconTypefaceInvalidRenderAndDispose() = runTestOnUiThread {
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
        val panel = NativeSlimModePanel(
            scaledContext,
            action = { method, value -> actions.add(method to value) },
            onHeightChanged = {},
        )

        val badPayloads = listOf(
            mapOf("viewEpoch" to 1),
            model(viewEpoch = 0),
            model(revision = -1),
            model(items = rows().drop(1)),
            model(items = rows().reversed()),
            model(items = rows().toMutableList().apply { this[0] = this[0] + ("icon" to -1) }),
            model(items = rows().toMutableList().apply { this[4] = this[0] }),
        )
        for (bad in badPayloads) {
            try {
                panel.render(bad, Typeface.DEFAULT)
                fail("Expected IllegalArgumentException for $bad")
            } catch (_: IllegalArgumentException) {
                // Expected.
            }
        }

        panel.layoutDirection = View.LAYOUT_DIRECTION_RTL
        panel.render(model(viewEpoch = 1, revision = 0), Typeface.MONOSPACE)
        panel.layoutAt(320)
        assertEquals(View.LAYOUT_DIRECTION_RTL, panel.layoutDirection)
        val row = panel.findViewWithTag<LinearLayout>("companion")!!
        val iconView = row.getChildAt(0) as TextView
        assertSame(Typeface.MONOSPACE, iconView.typeface)
        assertEquals(String(Character.toChars(0xe000)), iconView.text.toString())
        assertTrue(row.measuredHeight >= (56 * scaledContext.resources.displayMetrics.density).toInt())

        panel.dispose()
        panel.render(model(viewEpoch = 2, revision = 0), Typeface.DEFAULT)
        row.performClick()
        assertTrue(actions.isEmpty())
    }
}

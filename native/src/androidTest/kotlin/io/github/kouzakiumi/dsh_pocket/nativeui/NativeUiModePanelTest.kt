package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.pm.ApplicationInfo
import android.content.res.Configuration
import android.graphics.Color
import android.test.InstrumentationTestCase
import android.view.ContextThemeWrapper
import android.view.View
import android.widget.LinearLayout
import android.widget.RadioButton

@Suppress("DEPRECATION")
class NativeUiModePanelTest : InstrumentationTestCase() {
    private val defaultRows = listOf(
        mapOf("id" to "native", "title" to "原生界面", "detail" to ""),
        mapOf("id" to "web", "title" to "网页界面", "detail" to "返回主界面并切换为内嵌网页"),
    )

    private fun model(
        viewEpoch: Int = 1,
        revision: Int = 0,
        loaded: Boolean = true,
        selected: String = "native",
        rows: List<Map<String, Any?>> = defaultRows,
    ): Map<String, Any?> = mapOf(
        "viewEpoch" to viewEpoch,
        "revision" to revision,
        "loaded" to loaded,
        "selected" to selected,
        "rows" to rows,
        "fg" to Color.BLACK,
        "muted" to Color.DKGRAY,
        "accent" to Color.BLUE,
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

    fun testLoadedGuardSingleFlightSwitchStaleEpochAndDetachedRows() = runTestOnUiThread {
        val actions = mutableListOf<Pair<String, Map<String, Any>>>()
        val context = ContextThemeWrapper(instrumentation.targetContext, android.R.style.Theme_Material_Light)
        val panel = NativeUiModePanel(
            context,
            action = { method, value -> actions.add(method to value) },
            onHeightChanged = {},
        )

        // While loaded=false, rows are disabled and emit no action.
        panel.render(model(viewEpoch = 1, revision = 0, loaded = false, selected = "native"))
        panel.layoutAt(320)
        val oldNative = panel.findViewWithTag<LinearLayout>("native")!!
        val oldWeb = panel.findViewWithTag<LinearLayout>("web")!!
        assertFalse(oldNative.isEnabled)
        assertFalse(oldWeb.isEnabled)
        oldWeb.performClick()
        assertTrue(actions.isEmpty())

        // Loaded state exposes RadioButton TalkBack semantics; tapping current option is a no-op.
        panel.render(model(viewEpoch = 1, revision = 0, loaded = true, selected = "native"))
        assertTrue(oldNative.isEnabled)
        val nativeNode = oldNative.createAccessibilityNodeInfo()
        assertEquals(RadioButton::class.java.name, nativeNode.className)
        assertTrue(nativeNode.isCheckable)
        assertTrue(nativeNode.isChecked)
        assertEquals("原生界面", nativeNode.contentDescription.toString())
        assertEquals("网页界面, 返回主界面并切换为内嵌网页", oldWeb.createAccessibilityNodeInfo().contentDescription.toString())

        oldNative.performClick()
        assertTrue(actions.isEmpty())

        // First valid switch emits select once with seq=revision+1 and waits for ack.
        oldWeb.performClick()
        oldNative.performClick()
        assertFalse(oldNative.isEnabled)
        assertFalse(oldWeb.isEnabled)
        assertTrue(oldWeb.createAccessibilityNodeInfo().isChecked)
        assertEquals(
            listOf("select" to mapOf("viewEpoch" to 1, "seq" to 1, "id" to "web")),
            actions,
        )

        // Stale same-epoch render does not unlock or roll back pending selection.
        panel.render(model(viewEpoch = 1, revision = 0, loaded = true, selected = "native"))
        assertFalse(oldNative.isEnabled)
        assertTrue(oldWeb.createAccessibilityNodeInfo().isChecked)

        // Advancing viewEpoch replaces rows and invalidates old row references.
        actions.clear()
        panel.render(model(viewEpoch = 2, revision = 0, loaded = true, selected = "native"))
        val newWeb = panel.findViewWithTag<LinearLayout>("web")!!
        assertNotSame(oldWeb, newWeb)
        oldWeb.performClick()
        assertTrue(actions.isEmpty())

        // Stale previous epoch render is ignored.
        panel.render(model(viewEpoch = 1, revision = 9, loaded = true, selected = "web"))
        assertTrue(panel.findViewWithTag<LinearLayout>("native")!!.createAccessibilityNodeInfo().isChecked)

        newWeb.performClick()
        assertEquals(
            listOf("select" to mapOf("viewEpoch" to 2, "seq" to 1, "id" to "web")),
            actions,
        )
        // Ack unlocks the panel for subsequent updates.
        panel.render(model(viewEpoch = 2, revision = 1, loaded = true, selected = "web"))
        val newNative = panel.findViewWithTag<LinearLayout>("native")!!
        assertTrue(newNative.isEnabled)

        // A late loading model must not disable the confirmed choice.
        panel.render(model(viewEpoch = 2, revision = 0, loaded = false))
        assertTrue(newNative.isEnabled)
        assertTrue(newWeb.createAccessibilityNodeInfo().isChecked)
        newNative.performClick()
        assertEquals("select" to mapOf("viewEpoch" to 2, "seq" to 2, "id" to "native"), actions.last())
        panel.dispose()
    }

    fun testNarrowScreenLargeFontRtlInvalidPayloadAndDispose() = runTestOnUiThread {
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
        val panel = NativeUiModePanel(
            scaledContext,
            action = { method, value -> actions.add(method to value) },
            onHeightChanged = {},
        )

        val badPayloads = listOf(
            mapOf("viewEpoch" to 1),
            model(viewEpoch = 0),
            model(revision = -1),
            model(selected = "bad"),
            model(rows = defaultRows.drop(1)),
            model(rows = listOf(defaultRows[1], defaultRows[0])),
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
        panel.render(model(viewEpoch = 1, revision = 0, loaded = true, selected = "native"))
        panel.layoutAt(320)
        assertEquals(View.LAYOUT_DIRECTION_RTL, panel.layoutDirection)
        val webRow = panel.findViewWithTag<LinearLayout>("web")!!
        assertTrue(webRow.measuredHeight >= (56 * scaledContext.resources.displayMetrics.density).toInt())

        panel.dispose()
        panel.render(model(viewEpoch = 2, revision = 0, loaded = true, selected = "native"))
        webRow.performClick()
        assertTrue(actions.isEmpty())
    }
}

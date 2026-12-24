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
    private val defaultMeta = listOf(Triple("community", "社区", "论坛与群组"))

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
        val panel = NativeSlimModePanel(context, { method, value -> actions.add(method to value) }, {})

        panel.render(model(loaded = false), Typeface.DEFAULT)
        panel.layoutAt(320)
        val oldRow = panel.findViewWithTag<LinearLayout>("community")!!
        assertFalse(oldRow.isEnabled)
        oldRow.performClick()
        assertTrue(actions.isEmpty())

        panel.render(model(loaded = true), Typeface.DEFAULT)
        assertTrue(oldRow.isEnabled)
        val initialNode = oldRow.createAccessibilityNodeInfo()
        assertEquals(Switch::class.java.name, initialNode.className)
        assertTrue(initialNode.isCheckable)
        assertTrue(initialNode.isChecked)
        assertEquals("社区, 论坛与群组", initialNode.contentDescription.toString())

        oldRow.performClick()
        oldRow.performClick()
        assertSame(oldRow, panel.findViewWithTag<LinearLayout>("community"))
        assertTrue(oldRow.createAccessibilityNodeInfo().isChecked)
        assertEquals(
            listOf(
                "toggle" to mapOf("viewEpoch" to 1, "seq" to 1, "id" to "community", "shown" to false),
                "toggle" to mapOf("viewEpoch" to 1, "seq" to 2, "id" to "community", "shown" to true),
            ),
            actions,
        )

        panel.render(model(revision = 0, loaded = false, items = rows(emptySet())), Typeface.DEFAULT)
        assertTrue(oldRow.isEnabled)
        panel.render(model(revision = 1, items = rows(emptySet())), Typeface.DEFAULT)
        assertTrue(oldRow.createAccessibilityNodeInfo().isChecked)

        actions.clear()
        panel.render(model(viewEpoch = 2, revision = 0, items = rows(emptySet())), Typeface.DEFAULT)
        panel.render(model(viewEpoch = 1, revision = 99), Typeface.DEFAULT)
        val currentRow = panel.findViewWithTag<LinearLayout>("community")!!
        assertNotSame(oldRow, currentRow)
        assertFalse(currentRow.createAccessibilityNodeInfo().isChecked)
        oldRow.performClick()
        assertTrue(actions.isEmpty())
        currentRow.performClick()
        assertEquals(
            listOf("toggle" to mapOf("viewEpoch" to 2, "seq" to 1, "id" to "community", "shown" to true)),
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
        val panel = NativeSlimModePanel(scaledContext, { method, value -> actions.add(method to value) }, {})

        val badPayloads = listOf(
            mapOf("viewEpoch" to 1),
            model(viewEpoch = 0),
            model(revision = -1),
            model(items = emptyList()),
            model(items = rows() + rows()),
            model(items = listOf(rows().single() + ("id" to "unknown"))),
            model(items = rows().toMutableList().apply { this[0] = this[0] + ("icon" to -1) }),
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
        panel.render(model(), Typeface.MONOSPACE)
        panel.layoutAt(320)
        assertEquals(View.LAYOUT_DIRECTION_RTL, panel.layoutDirection)
        val row = panel.findViewWithTag<LinearLayout>("community")!!
        val iconView = row.getChildAt(0) as TextView
        assertSame(Typeface.MONOSPACE, iconView.typeface)
        assertEquals(String(Character.toChars(0xe000)), iconView.text.toString())
        assertTrue(row.measuredHeight >= (56 * scaledContext.resources.displayMetrics.density).toInt())

        panel.dispose()
        panel.render(model(viewEpoch = 2), Typeface.DEFAULT)
        row.performClick()
        assertTrue(actions.isEmpty())
    }
}

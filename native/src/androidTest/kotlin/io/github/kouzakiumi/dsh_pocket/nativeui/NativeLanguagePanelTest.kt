package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.pm.ApplicationInfo
import android.content.res.Configuration
import android.graphics.Color
import android.test.InstrumentationTestCase
import android.view.ContextThemeWrapper
import android.view.View
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.TextView

@Suppress("DEPRECATION")
class NativeLanguagePanelTest : InstrumentationTestCase() {
    private val labels = mapOf(
        "system" to "跟随系统",
        "zh" to "简体中文",
        "en" to "English",
        "ja" to "日本語",
        "ru" to "Русский",
        "es" to "Español",
        "ko" to "한국어",
    )

    private fun model(
        viewEpoch: Int = 1,
        selectedId: String = "zh",
    ): Map<String, Any?> = mapOf(
        "viewEpoch" to viewEpoch,
        "selectedId" to selectedId,
        "options" to NativeLanguageModel.EXPECTED_IDS.map { id -> mapOf("id" to id, "label" to labels[id]) },
        "fg" to Color.BLACK,
        "muted" to Color.DKGRAY,
        "card" to Color.WHITE,
        "accent" to Color.BLUE,
        "selection" to Color.CYAN,
        "divider" to Color.LTGRAY,
    )

    private fun View.layoutAt(widthDp: Int, heightDp: Int = 800) {
        val density = resources.displayMetrics.density
        measure(
            View.MeasureSpec.makeMeasureSpec((widthDp * density).toInt(), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec((heightDp * density).toInt(), View.MeasureSpec.AT_MOST),
        )
        layout(0, 0, measuredWidth, measuredHeight)
    }

    fun testSevenRadioRowsTalkBackCollectionAndSingleShotSelection() = runTestOnUiThread {
        val actions = mutableListOf<Pair<String, Any?>>()
        val context = ContextThemeWrapper(instrumentation.targetContext, android.R.style.Theme_Material_Light)
        val panel = NativeLanguagePanel(context, action = { method, value -> actions.add(method to value) })
        panel.render(model(viewEpoch = 1, selectedId = "ja"))
        panel.layoutAt(320)

        for ((index, id) in NativeLanguageModel.EXPECTED_IDS.withIndex()) {
            val row = panel.findViewWithTag<LinearLayout>(id)!!
            val node = row.createAccessibilityNodeInfo()
            assertEquals(RadioButton::class.java.name, node.className)
            assertTrue(node.isCheckable)
            assertEquals(id == "ja", node.isChecked)
            assertEquals(labels[id], node.contentDescription.toString())
            assertEquals(index, node.collectionItemInfo.rowIndex)
            assertEquals(id == "ja", node.collectionItemInfo.isSelected)
        }

        // Rapid taps on two options emit exactly one select action.
        val enRow = panel.findViewWithTag<LinearLayout>("en")!!
        val koRow = panel.findViewWithTag<LinearLayout>("ko")!!
        enRow.performClick()
        koRow.performClick()
        assertEquals(listOf("select" to mapOf("viewEpoch" to 1, "language" to "en")), actions)
        assertTrue(enRow.createAccessibilityNodeInfo().isChecked)
        assertFalse(koRow.isEnabled)

        // Row identity stays intact across re-render.
        panel.render(model(viewEpoch = 2, selectedId = "en"))
        assertSame(enRow, panel.findViewWithTag<LinearLayout>("en"))
        assertTrue(koRow.isEnabled)
        panel.dispose()
    }

    fun testDynamicFontScaleAndRtlAt320dp() = runTestOnUiThread {
        val base = instrumentation.targetContext
        val scaledConfig = Configuration(base.resources.configuration).apply { fontScale = 2.0f }
        val scaledContext = object : ContextThemeWrapper(base.createConfigurationContext(scaledConfig), android.R.style.Theme_Light_NoTitleBar) {
            override fun getApplicationInfo() = ApplicationInfo(super.getApplicationInfo()).apply {
                flags = flags or ApplicationInfo.FLAG_SUPPORTS_RTL
            }
        }
        val panel = NativeLanguagePanel(scaledContext, action = { _, _ -> })
        panel.layoutDirection = View.LAYOUT_DIRECTION_RTL
        panel.render(model(selectedId = "ru"))
        panel.layoutAt(320, 1200)

        val row = panel.findViewWithTag<LinearLayout>("ru")!!
        val label = row.getChildAt(0) as TextView
        assertTrue(row.measuredHeight >= (52 * scaledContext.resources.displayMetrics.density).toInt())
        assertEquals("Русский", label.text.toString())
        assertEquals(View.LAYOUT_DIRECTION_RTL, panel.layoutDirection)
        panel.dispose()
    }

    fun testInvalidRenderThrowsWithoutEmittingActions() = runTestOnUiThread {
        val actions = mutableListOf<Pair<String, Any?>>()
        val context = ContextThemeWrapper(instrumentation.targetContext, android.R.style.Theme_Material_Light)
        val panel = NativeLanguagePanel(context, action = { method, value -> actions.add(method to value) })
        try {
            panel.render(mapOf("viewEpoch" to 1, "selectedId" to "zh"))
            fail("Expected IllegalArgumentException for missing options")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }
        assertTrue(actions.isEmpty())
        panel.dispose()
    }
}

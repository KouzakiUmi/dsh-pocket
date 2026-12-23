package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.pm.ApplicationInfo
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.test.InstrumentationTestCase
import android.view.ContextThemeWrapper
import android.view.View
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.TextView

@Suppress("DEPRECATION")
class NativeFontPickerPanelTest : InstrumentationTestCase() {
    private val uiOptions = listOf(
        mapOf("id" to "followTheme", "label" to "跟随主题"),
        mapOf("id" to "system", "label" to "跟随系统"),
        mapOf("id" to "sourceHan", "label" to "思源黑体"),
    )

    private val monoOptions = listOf(
        mapOf("id" to "followTheme", "label" to "跟随主题"),
        mapOf("id" to "jetBrains", "label" to "JetBrains Mono"),
        mapOf("id" to "maple", "label" to "Maple Mono NF"),
        mapOf("id" to "system", "label" to "系统等宽"),
    )

    private fun model(
        viewEpoch: Int = 1,
        kind: String = "ui",
        selectedId: String = "followTheme",
        options: List<Map<String, Any?>> = if (kind == "ui") uiOptions else monoOptions,
        sample: String = "Ag 永 01",
    ): Map<String, Any?> = mapOf(
        "viewEpoch" to viewEpoch,
        "kind" to kind,
        "selectedId" to selectedId,
        "options" to options,
        "sample" to sample,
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
            View.MeasureSpec.makeMeasureSpec((heightDp * density).toInt(), View.MeasureSpec.AT_MOST),
        )
        layout(0, 0, measuredWidth, measuredHeight)
    }

    private fun rowTextViews(row: LinearLayout): Pair<TextView, TextView> {
        val column = row.getChildAt(0) as LinearLayout
        return column.getChildAt(0) as TextView to column.getChildAt(1) as TextView
    }

    fun testNotoPreviewUsesCompactBaselines() = runTestOnUiThread {
        val face = NativeBundledFont.load(instrumentation.context.assets, NativeBundledFont.NOTO_SANS_SC) {
            it.substringAfterLast('/')
        }
        val themeFace = Typeface.SERIF
        val context = ContextThemeWrapper(instrumentation.targetContext, android.R.style.Theme_Material_Light)
        val panel = NativeFontPickerPanel(context, action = { _, _ -> }, onHeightChanged = {},
            typefaceFor = { _, id -> if (id == "sourceHan") face else if (id == "followTheme") themeFace else Typeface.DEFAULT })
        panel.render(model(options = uiOptions.map {
            if (it["id"] == "sourceHan") it + ("label" to "思源黑体 · Noto Sans SC") else it
        }))
        panel.layoutAt(320)
        val followRow = panel.findViewWithTag<LinearLayout>("followTheme")!!
        assertSame(themeFace, rowTextViews(followRow).second.typeface)
        assertTrue(followRow.createAccessibilityNodeInfo().isChecked)
        val row = panel.findViewWithTag<LinearLayout>("sourceHan")!!
        val (label, sample) = rowTextViews(row)
        assertSame(face, sample.typeface)
        assertFalse(label.includeFontPadding)
        assertFalse(sample.includeFontPadding)
        val lastBaseline = label.top + label.baseline + (label.lineCount - 1) * label.lineHeight
        val distance = sample.top + sample.baseline - lastBaseline
        assertTrue(distance > 0 && distance <= 1.65f * label.textSize)
        panel.dispose()
    }

    fun testFontPreviewRadioSemanticsSingleShotAndStaleEpochIsolation() = runTestOnUiThread {
        val actions = mutableListOf<Pair<String, Map<String, Any>>>()
        val heights = mutableListOf<Double>()
        val faces = mapOf(
            ("mono" to "followTheme") to Typeface.SERIF,
            ("mono" to "jetBrains") to Typeface.MONOSPACE,
            ("mono" to "maple") to Typeface.SERIF,
            ("mono" to "system") to Typeface.SANS_SERIF,
        )
        val context = ContextThemeWrapper(instrumentation.targetContext, android.R.style.Theme_Material_Light)
        val panel = NativeFontPickerPanel(
            context,
            action = { method, value -> actions.add(method to value) },
            onHeightChanged = { heights.add(it) },
            typefaceFor = { kind, id -> faces.getValue(kind to id) },
        )

        panel.render(model(viewEpoch = 2, kind = "mono", selectedId = "maple"))
        panel.layoutAt(320)

        for ((index, option) in monoOptions.withIndex()) {
            val id = option["id"] as String
            val row = panel.findViewWithTag<LinearLayout>(id)!!
            val (label, sample) = rowTextViews(row)
            val node = row.createAccessibilityNodeInfo()
            assertEquals(RadioButton::class.java.name, node.className)
            assertTrue(node.isCheckable)
            assertEquals(id == "maple", node.isChecked)
            assertEquals(index, node.collectionItemInfo.rowIndex)
            assertEquals(id == "maple", node.collectionItemInfo.isSelected)
            assertEquals("${option["label"]}, Ag 永 01", node.contentDescription.toString())
            assertSame(faces.getValue("mono" to id), label.typeface)
            assertSame(faces.getValue("mono" to id), sample.typeface)
            assertEquals("Ag 永 01", sample.text.toString())
        }

        // Rapid taps emit at most one select action and lock rows.
        val jbRow = panel.findViewWithTag<LinearLayout>("jetBrains")!!
        val sysRow = panel.findViewWithTag<LinearLayout>("system")!!
        jbRow.performClick()
        sysRow.performClick()
        assertEquals(
            listOf("select" to mapOf("viewEpoch" to 2, "kind" to "mono", "id" to "jetBrains")),
            actions,
        )
        assertTrue(jbRow.createAccessibilityNodeInfo().isChecked)
        assertFalse(sysRow.isEnabled)

        // Stale epoch render is ignored.
        panel.render(model(viewEpoch = 1, kind = "mono", selectedId = "system"))
        assertTrue(jbRow.createAccessibilityNodeInfo().isChecked)
        assertFalse(sysRow.isEnabled)

        // Same-epoch rerender keeps locked state and row identity.
        panel.render(model(viewEpoch = 2, kind = "mono", selectedId = "maple"))
        assertSame(jbRow, panel.findViewWithTag<LinearLayout>("jetBrains"))
        assertTrue(jbRow.createAccessibilityNodeInfo().isChecked)
        assertFalse(sysRow.isEnabled)

        // Newer retry epoch unlocks rows cleanly.
        panel.render(model(viewEpoch = 3, kind = "mono", selectedId = "jetBrains"))
        assertTrue(sysRow.isEnabled)
        assertSame(jbRow, panel.findViewWithTag<LinearLayout>("jetBrains"))
        panel.findViewWithTag<LinearLayout>("followTheme")!!.performClick()
        assertEquals(
            listOf(
                "select" to mapOf("viewEpoch" to 2, "kind" to "mono", "id" to "jetBrains"),
                "select" to mapOf("viewEpoch" to 3, "kind" to "mono", "id" to "followTheme"),
            ),
            actions,
        )
        panel.dispose()
    }

    fun testTypefaceFailureIsRetryableAndInvalidPayloadThrows() = runTestOnUiThread {
        val actions = mutableListOf<Pair<String, Map<String, Any>>>()
        var shouldFail = true
        val context = ContextThemeWrapper(instrumentation.targetContext, android.R.style.Theme_Material_Light)
        val panel = NativeFontPickerPanel(
            context,
            action = { method, value -> actions.add(method to value) },
            onHeightChanged = {},
            typefaceFor = { _, id ->
                if (shouldFail && id == "sourceHan") {
                    throw IllegalStateException("font asset missing")
                }
                Typeface.DEFAULT
            },
        )

        val badPayloads = listOf(
            mapOf("viewEpoch" to 1, "kind" to "ui"),
            model(viewEpoch = 0, kind = "ui"),
            model(kind = "bad", selectedId = "system", options = uiOptions),
            model(kind = "ui", selectedId = "maple", options = uiOptions),
            model(kind = "ui", selectedId = "system", options = monoOptions),
            model(kind = "ui", options = uiOptions.reversed()),
            model(kind = "ui", options = listOf(uiOptions.first(), uiOptions.first())),
            model(kind = "ui", selectedId = "system", sample = "   "),
        )
        for (bad in badPayloads) {
            try {
                panel.render(bad)
                fail("Expected IllegalArgumentException for $bad")
            } catch (_: IllegalArgumentException) {
                // Expected.
            }
        }

        // Initial font loading failure throws cleanly without locking retry.
        try {
            panel.render(model(viewEpoch = 1, kind = "ui", selectedId = "system"))
            fail("Expected IllegalStateException when typefaceFor fails")
        } catch (_: IllegalStateException) {
            // Expected.
        }
        assertTrue(actions.isEmpty())

        // Retry with incremented epoch succeeds cleanly and can select.
        shouldFail = false
        panel.render(model(viewEpoch = 2, kind = "ui", selectedId = "system"))
        panel.layoutAt(320)
        val shRow = panel.findViewWithTag<LinearLayout>("sourceHan")!!
        shRow.performClick()
        assertEquals(
            listOf("select" to mapOf("viewEpoch" to 2, "kind" to "ui", "id" to "sourceHan")),
            actions,
        )

        // Dispose blocks late clicks and renders.
        actions.clear()
        panel.dispose()
        panel.render(model(viewEpoch = 3, kind = "ui", selectedId = "system"))
        shRow.performClick()
        assertTrue(actions.isEmpty())
    }

    fun testRetiredSystemFontRowCannotSelectInAnotherCategory() = runTestOnUiThread {
        val actions = mutableListOf<Map<String, Any>>()
        val panel = NativeFontPickerPanel(
            ContextThemeWrapper(instrumentation.targetContext, android.R.style.Theme_Material_Light),
            action = { _, value -> actions.add(value) },
            onHeightChanged = {},
            typefaceFor = { _, _ -> Typeface.DEFAULT },
        )
        panel.render(model(kind = "ui", selectedId = "sourceHan"))
        val oldSystem = panel.findViewWithTag<LinearLayout>("system")!!
        panel.render(model(viewEpoch = 2, kind = "mono", selectedId = "maple"))
        oldSystem.performClick()
        assertTrue(actions.isEmpty())
        panel.findViewWithTag<LinearLayout>("system")!!.performClick()
        assertEquals(listOf(mapOf("viewEpoch" to 2, "kind" to "mono", "id" to "system")), actions)
        panel.dispose()
    }

    fun testDynamicFontScaleRtlAndScrollAtNarrowWidth() = runTestOnUiThread {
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
        val density = scaledContext.resources.displayMetrics.density
        val panel = NativeFontPickerPanel(
            scaledContext,
            action = { _, _ -> },
            onHeightChanged = {},
            typefaceFor = { _, _ -> Typeface.MONOSPACE },
        )
        panel.layoutDirection = View.LAYOUT_DIRECTION_RTL
        panel.render(
            model(
                kind = "mono",
                selectedId = "maple",
                options = listOf(
                    mapOf("id" to "followTheme", "label" to "跟随主题等宽"),
                    mapOf("id" to "jetBrains", "label" to "JetBrains Mono 编程等宽字体"),
                    mapOf("id" to "maple", "label" to "Maple Mono NF 中文等宽预览"),
                    mapOf("id" to "system", "label" to "系统默认等宽字体"),
                ),
            ),
        )
        panel.layoutAt(320, 220)

        assertEquals(View.LAYOUT_DIRECTION_RTL, panel.layoutDirection)
        val row = panel.findViewWithTag<LinearLayout>("maple")!!
        assertTrue(row.measuredHeight >= (56 * density).toInt())
        val content = panel.getChildAt(0)
        assertTrue(
            "Expected scrollable content (${content.measuredHeight} > ${panel.measuredHeight})",
            content.measuredHeight > panel.measuredHeight,
        )
        panel.dispose()
    }
}

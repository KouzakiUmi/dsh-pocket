package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.pm.ApplicationInfo
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.test.InstrumentationTestCase
import android.text.InputType
import android.view.ContextThemeWrapper
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.Button
import kotlin.math.abs

@Suppress("DEPRECATION")
class NativeChatTextSizePanelTest : InstrumentationTestCase() {
    private fun model(
        viewEpoch: Int = 1,
        draft: String = "16",
        initialSize: Double = 16.0,
        base: Double = 16.0,
        min: Int = 8,
        max: Int = 32,
        systemSize: Double = 24.0,
        title: String = "聊天字号（可按小数微调）",
        range: String = "范围 8 – 32",
        previewTitle: String = "预览",
        previewText: String = "这是聊天正文预览文本，用于确认字号大小。",
        reset: String = "恢复默认",
        cancel: String = "取消",
        save: String = "保存",
    ): Map<String, Any?> = mapOf(
        "viewEpoch" to viewEpoch,
        "draft" to draft,
        "initialSize" to initialSize,
        "base" to base,
        "min" to min,
        "max" to max,
        "systemSize" to systemSize,
        "title" to title,
        "range" to range,
        "previewTitle" to previewTitle,
        "previewText" to previewText,
        "reset" to reset,
        "cancel" to cancel,
        "save" to save,
        "fg" to Color.BLACK,
        "muted" to Color.DKGRAY,
        "card" to Color.WHITE,
        "accent" to Color.BLUE,
        "onAccent" to Color.WHITE,
        "error" to Color.RED,
    )

    private fun View.layoutAt(widthDp: Int, heightDp: Int = 340) {
        val density = resources.displayMetrics.density
        measure(
            View.MeasureSpec.makeMeasureSpec((widthDp * density).toInt(), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec((heightDp * density).toInt(), View.MeasureSpec.EXACTLY),
        )
        layout(0, 0, measuredWidth, measuredHeight)
    }

    private fun assertApprox(expected: Float, actual: Float, tolerance: Float = 0.25f) {
        assertTrue(
            "Expected $expected ± $tolerance but was $actual",
            abs(expected - actual) <= tolerance,
        )
    }

    fun testInitialSelectAllDecimalKeyboardPreviewDpAndActions() = runTestOnUiThread {
        val actions = mutableListOf<Pair<String, Map<String, Any>>>()
        val context = ContextThemeWrapper(instrumentation.targetContext, android.R.style.Theme_Material_Light)
        val panel = NativeChatTextSizePanel(context) { method, value -> actions.add(method to value) }
        val density = context.resources.displayMetrics.density

        panel.render(model(viewEpoch = 1, draft = "16", initialSize = 16.0, base = 16.0, systemSize = 24.0))
        panel.layoutAt(360, 480)

        // Full title, label association, and Button semantics.
        assertEquals("聊天字号（可按小数微调）", panel.titleView.text.toString())
        assertEquals(panel.editText.id, panel.titleView.labelFor)
        assertEquals(Button::class.java.name, panel.resetButton.createAccessibilityNodeInfo().className)
        assertEquals(Button::class.java.name, panel.cancelButton.createAccessibilityNodeInfo().className)
        assertEquals(Button::class.java.name, panel.saveButton.createAccessibilityNodeInfo().className)
        assertEquals(View.ACCESSIBILITY_LIVE_REGION_POLITE, panel.rangeView.accessibilityLiveRegion)

        // Decimal numeric keyboard and default select-all.
        assertEquals(
            InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL,
            panel.editText.inputType,
        )
        assertEquals(0, panel.editText.selectionStart)
        assertEquals(2, panel.editText.selectionEnd)
        assertTrue(actions.isEmpty())

        // Initial preview uses systemSize * (initialSize / base) in dp (not sp).
        assertApprox(24.0f * density, panel.previewTextView.textSize)

        // Valid decimal draft updates preview in dp and emits changed.
        panel.editText.setText("20.75")
        assertApprox(24.0f * (20.75f / 16.0f) * density, panel.previewTextView.textSize)
        assertTrue(panel.saveButton.isEnabled)
        assertEquals(Color.DKGRAY, panel.rangeView.currentTextColor)
        assertEquals(listOf("changed" to mapOf("viewEpoch" to 1, "draft" to "20.75")), actions)

        // Buttons stay unlocked after tapping Save (Dart handles dedup/pop).
        actions.clear()
        panel.saveButton.performClick()
        panel.saveButton.performClick()
        assertTrue(panel.saveButton.isEnabled)
        assertTrue(panel.cancelButton.isEnabled)
        assertEquals(
            listOf(
                "save" to mapOf("viewEpoch" to 1, "draft" to "20.75"),
                "save" to mapOf("viewEpoch" to 1, "draft" to "20.75"),
            ),
            actions,
        )

        // Finishing input dismisses the keyboard. Only Save commits.
        actions.clear()
        panel.editText.onEditorAction(EditorInfo.IME_ACTION_DONE)
        assertTrue(actions.isEmpty())

        // Cancel emits viewEpoch and never locks buttons.
        actions.clear()
        panel.cancelButton.performClick()
        panel.cancelButton.performClick()
        assertEquals(
            listOf(
                "cancel" to mapOf("viewEpoch" to 1),
                "cancel" to mapOf("viewEpoch" to 1),
            ),
            actions,
        )

        // Reset sets base text, selects all, and emits changed.
        actions.clear()
        panel.resetButton.performClick()
        assertEquals("16", panel.editText.text.toString())
        assertEquals(0, panel.editText.selectionStart)
        assertEquals(2, panel.editText.selectionEnd)
        assertEquals(listOf("changed" to mapOf("viewEpoch" to 1, "draft" to "16")), actions)

        // Reset again when already at default keeps selection without duplicate changed.
        actions.clear()
        panel.editText.setSelection(1)
        panel.resetButton.performClick()
        assertEquals(0, panel.editText.selectionStart)
        assertEquals(2, panel.editText.selectionEnd)
        assertTrue(actions.isEmpty())

        panel.dispose()
    }

    fun testValidationBoundsDecimalsAndInvalidFallbackToInitialSize() = runTestOnUiThread {
        val actions = mutableListOf<Pair<String, Map<String, Any>>>()
        val context = ContextThemeWrapper(instrumentation.targetContext, android.R.style.Theme_Material_Light)
        val panel = NativeChatTextSizePanel(context) { method, value -> actions.add(method to value) }
        val density = context.resources.displayMetrics.density

        panel.render(model(viewEpoch = 1, draft = "20.75", initialSize = 20.75, base = 16.0, systemSize = 24.0))
        panel.layoutAt(320, 340)

        // Pasting malformed text must not turn it into another, valid value.
        panel.editText.text.replace(0, panel.editText.length(), "1e1")
        assertEquals("1e1", panel.editText.text.toString())
        assertFalse(panel.saveButton.isEnabled)

        for (invalid in listOf("", "bad", "21..5", "1e1", "NaN", "Infinity", "7.99", "32.01")) {
            actions.clear()
            panel.editText.setText(invalid)
            assertFalse("Expected Save disabled for '$invalid'", panel.saveButton.isEnabled)
            assertEquals("Expected error color for '$invalid'", Color.RED, panel.rangeView.currentTextColor)
            assertApprox(24.0f * (20.75f / 16.0f) * density, panel.previewTextView.textSize)
            panel.saveButton.performClick()
            panel.editText.onEditorAction(EditorInfo.IME_ACTION_DONE)
            assertTrue(
                "No save expected for '$invalid'",
                actions.none { it.first == "save" },
            )
        }

        for ((input, expectedSize) in listOf("8" to 8.0f, "9.5" to 9.5f, "32" to 32.0f, " 18.25 " to 18.25f)) {
            panel.editText.setText(input)
            assertTrue("Expected Save enabled for '$input'", panel.saveButton.isEnabled)
            assertEquals(Color.DKGRAY, panel.rangeView.currentTextColor)
            assertApprox(24.0f * (expectedSize / 16.0f) * density, panel.previewTextView.textSize)
        }

        panel.dispose()
    }

    fun testSameEpochRerenderPreservesCursorAndStaleEpochIgnored() = runTestOnUiThread {
        val actions = mutableListOf<Pair<String, Map<String, Any>>>()
        val context = ContextThemeWrapper(instrumentation.targetContext, android.R.style.Theme_Material_Light)
        val panel = NativeChatTextSizePanel(context) { method, value -> actions.add(method to value) }

        panel.render(model(viewEpoch = 2, draft = "20.75"), Typeface.SERIF)
        assertSame(Typeface.SERIF, panel.previewTextView.typeface)
        val originalEdit = panel.editText
        panel.editText.setSelection(2, 4)

        // Same-epoch rerender with matching draft preserves exact selection and view identity.
        panel.render(model(viewEpoch = 2, draft = "20.75", title = "Updated Title"), Typeface.MONOSPACE)
        assertSame(Typeface.MONOSPACE, panel.previewTextView.typeface)
        assertSame(originalEdit, panel.editText)
        assertEquals(2, panel.editText.selectionStart)
        assertEquals(4, panel.editText.selectionEnd)
        assertEquals("Updated Title", panel.titleView.text.toString())
        assertTrue(actions.isEmpty())

        // Stale epoch render is completely ignored.
        panel.render(model(viewEpoch = 1, draft = "9", title = "Stale Title"))
        assertSame(Typeface.MONOSPACE, panel.previewTextView.typeface)
        assertEquals("20.75", panel.editText.text.toString())
        assertEquals("Updated Title", panel.titleView.text.toString())
        assertEquals(2, panel.editText.selectionStart)
        assertEquals(4, panel.editText.selectionEnd)

        // Newer epoch selects all of the new draft.
        panel.render(model(viewEpoch = 3, draft = "12.5", title = "Recovered Title"))
        assertEquals("12.5", panel.editText.text.toString())
        assertEquals(0, panel.editText.selectionStart)
        assertEquals(4, panel.editText.selectionEnd)
        assertEquals("Recovered Title", panel.titleView.text.toString())
        assertTrue(actions.isEmpty())

        // A delayed same-epoch render cannot roll back a local edit or move the cursor.
        panel.editText.setText("24.5")
        panel.editText.setSelection(2)
        actions.clear()
        panel.render(model(viewEpoch = 3, draft = "12.5", systemSize = 32.0))
        assertEquals("24.5", panel.editText.text.toString())
        assertTrue(actions.isEmpty())
        assertApprox(49f * context.resources.displayMetrics.density, panel.previewTextView.textSize)
        assertEquals(2, panel.editText.selectionStart)
        assertEquals(2, panel.editText.selectionEnd)

        panel.dispose()
    }

    fun testNarrowScreenLargeFontScrollableAndRtl() = runTestOnUiThread {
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
        val panel = NativeChatTextSizePanel(scaledContext) { _, _ -> }
        panel.layoutDirection = View.LAYOUT_DIRECTION_RTL
        panel.render(
            model(
                draft = "32",
                initialSize = 32.0,
                base = 16.0,
                systemSize = 24.0,
                title = "聊天正文显示字号设置（支持小数并完整换行显示标题）",
                previewText = "这是一段用于测试窄屏、大字体与可滚动区域的较长预览文案。".repeat(3),
            ),
        )
        panel.layoutAt(320, 340)

        assertEquals(View.LAYOUT_DIRECTION_RTL, panel.layoutDirection)
        // Preview uses dp (48dp) rather than being scaled again by fontScale=2.0.
        assertApprox(48.0f * density, panel.previewTextView.textSize)
        // Content exceeds the keyboard-constrained viewport so ScrollView can scroll.
        val scrollContent = panel.scrollView.getChildAt(0)
        assertTrue(
            "Expected scrollable content (${scrollContent.measuredHeight} > ${panel.scrollView.measuredHeight})",
            scrollContent.measuredHeight > panel.scrollView.measuredHeight,
        )
        // Title displays in full without single-line truncation.
        assertTrue(panel.titleView.lineCount >= 2)
        // Action buttons stay pinned inside the bottom of the 340dp viewport.
        assertTrue(panel.bottomBar.bottom <= (340 * density).toInt() + 1)
        assertTrue(panel.saveButton.measuredHeight >= (48 * density).toInt())
        assertTrue(panel.cancelButton.measuredHeight >= (48 * density).toInt())
        panel.dispose()
    }

    fun testShortKeyboardViewportScrollsActionsWithoutRecreatingEditor() = runTestOnUiThread {
        val context = ContextThemeWrapper(instrumentation.targetContext, android.R.style.Theme_Material_Light)
        val actions = mutableListOf<String>()
        val panel = NativeChatTextSizePanel(context) { method, _ -> actions.add(method) }
        panel.render(model())
        panel.layoutAt(640, 320)
        assertSame(panel, panel.bottomBar.parent)
        panel.editText.setText("18.5")
        panel.editText.setSelection(2)

        panel.layoutAt(640, 40)
        val body = panel.scrollView.getChildAt(0)
        assertSame(body, panel.bottomBar.parent)
        assertEquals(panel.height, panel.scrollView.height)
        assertTrue(body.height > panel.scrollView.height)
        panel.scrollView.scrollTo(0, body.height)
        assertTrue(panel.bottomBar.bottom <= panel.scrollView.scrollY + panel.scrollView.height)
        assertTrue(panel.saveButton.height > 0)

        panel.layoutAt(640, 320)
        assertSame(panel, panel.bottomBar.parent)
        assertTrue(panel.scrollView.height > 0)
        assertEquals("18.5", panel.editText.text.toString())
        assertEquals(2, panel.editText.selectionStart)
        assertEquals(listOf("changed"), actions)
        panel.dispose()
    }

    fun testInvalidRenderAndDisposeEmitNoActions() = runTestOnUiThread {
        val actions = mutableListOf<Pair<String, Map<String, Any>>>()
        val context = ContextThemeWrapper(instrumentation.targetContext, android.R.style.Theme_Material_Light)
        val panel = NativeChatTextSizePanel(context) { method, value -> actions.add(method to value) }

        val badPayloads = listOf(
            mapOf("viewEpoch" to 1),
            model(viewEpoch = 0),
            model(min = 32, max = 8),
            model(base = 0.0),
            model(systemSize = Double.NaN),
            model(initialSize = Double.POSITIVE_INFINITY),
            model(title = "   "),
        )
        for (bad in badPayloads) {
            try {
                panel.render(bad)
                fail("Expected IllegalArgumentException for $bad")
            } catch (_: IllegalArgumentException) {
                // Expected.
            }
        }
        assertTrue(actions.isEmpty())

        panel.render(model(viewEpoch = 1, draft = "16"))
        panel.dispose()
        panel.render(model(viewEpoch = 2, draft = "20"))
        panel.editText.setText("24")
        panel.resetButton.performClick()
        panel.cancelButton.performClick()
        panel.saveButton.performClick()
        assertTrue(actions.isEmpty())
    }
}

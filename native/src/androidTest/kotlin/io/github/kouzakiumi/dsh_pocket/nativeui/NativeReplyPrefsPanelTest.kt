package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.pm.ApplicationInfo
import android.content.res.Configuration
import android.graphics.Color
import android.test.InstrumentationTestCase
import android.view.ContextThemeWrapper
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

@Suppress("DEPRECATION")
class NativeReplyPrefsPanelTest : InstrumentationTestCase() {
    private fun model(
        viewEpoch: Int = 1,
        ackEditSeq: Int = 0,
        ackSaveSeq: Int = 0,
        maxChars: Int = 65536,
        loaded: Boolean = true,
        saving: Boolean = false,
        text: String = "用中文回答。",
        savedText: String = "用中文回答。",
        error: String = "",
        retryLabel: String = "",
    ): Map<String, Any?> = mapOf(
        "viewEpoch" to viewEpoch,
        "ackEditSeq" to ackEditSeq,
        "ackSaveSeq" to ackSaveSeq,
        "maxChars" to maxChars,
        "loaded" to loaded,
        "saving" to saving,
        "text" to text,
        "savedText" to savedText,
        "description" to "新对话会照这里的要求回答",
        "hint" to "比如：用中文回答，我主要写 Flutter",
        "saveLabel" to "保存",
        "savingLabel" to "正在保存",
        "error" to error,
        "retryLabel" to retryLabel,
        "fg" to Color.BLACK,
        "muted" to Color.DKGRAY,
        "card" to Color.WHITE,
        "border" to Color.LTGRAY,
        "accent" to Color.BLUE,
        "onAccent" to Color.WHITE,
        "danger" to Color.RED,
        "disabledBg" to Color.LTGRAY,
        "disabledFg" to Color.DKGRAY,
    )

    private fun View.layoutAt(widthDp: Int, heightDp: Int = 640) {
        val density = resources.displayMetrics.density
        measure(
            View.MeasureSpec.makeMeasureSpec((widthDp * density).toInt(), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec((heightDp * density).toInt(), View.MeasureSpec.EXACTLY),
        )
        layout(0, 0, measuredWidth, measuredHeight)
    }

    fun testTalkBackSemanticsSingleFlightSaveAndRetryButton() = runTestOnUiThread {
        val actions = mutableListOf<Pair<String, Any?>>()
        val context = ContextThemeWrapper(instrumentation.targetContext, android.R.style.Theme_Material_Light)
        val panel = NativeReplyPrefsPanel(context) { method, value -> actions.add(method to value) }
        panel.render(model(maxChars = 20, loaded = false, error = "加载失败", retryLabel = "重试"))
        panel.layoutAt(320, 640)

        val scroll = panel.getChildAt(0) as ScrollView
        val content = scroll.getChildAt(0) as LinearLayout
        val description = content.getChildAt(0) as TextView
        val errorView = content.getChildAt(2) as TextView
        assertEquals(panel.editText.id, description.labelFor)
        assertEquals(View.ACCESSIBILITY_LIVE_REGION_POLITE, errorView.accessibilityLiveRegion)
        assertEquals(Button::class.java.name, panel.retryButton.createAccessibilityNodeInfo().className)
        assertEquals(Button::class.java.name, panel.saveButton.createAccessibilityNodeInfo().className)
        assertEquals(View.VISIBLE, panel.retryButton.visibility)
        assertFalse(panel.editText.isEnabled)
        panel.retryButton.performClick()
        assertEquals(listOf("retryLoad" to mapOf("viewEpoch" to 1)), actions)
        actions.clear()

        panel.render(model(maxChars = 20, loaded = true, error = "", retryLabel = ""))
        assertEquals(View.GONE, panel.retryButton.visibility)
        assertFalse(panel.saveButton.isEnabled)

        val input: EditText = panel.editText
        input.setText("回答简短。")
        assertSame(input, panel.editText)
        assertTrue(panel.saveButton.isEnabled)

        // Stale render must not overwrite the user's unsaved typing.
        panel.render(model(maxChars = 20, ackEditSeq = 0, text = "用中文回答。", savedText = "用中文回答。"))
        assertEquals("回答简短。", panel.editText.text.toString())

        // Rapid double-tap on Save emits exactly one save request.
        panel.saveButton.performClick()
        panel.saveButton.performClick()
        assertFalse(panel.saveButton.isEnabled)
        assertFalse(panel.editText.isEnabled)
        val saves = actions.filter { it.first == "save" }
        assertEquals(1, saves.size)
        assertEquals(
            mapOf("viewEpoch" to 1, "text" to "回答简短。", "editSeq" to 1, "saveSeq" to 1),
            saves.single().second,
        )

        // Acknowledged failure unlocks editing and announces the error.
        panel.render(model(maxChars = 20, ackEditSeq = 1, ackSaveSeq = 1, text = "回答简短。", error = "没能保存"))
        assertTrue(panel.editText.isEnabled)
        assertTrue(panel.saveButton.isEnabled)
        assertEquals(View.VISIBLE, errorView.visibility)
        assertEquals("没能保存", errorView.text.toString())
        panel.dispose()
    }

    fun testGraphemeFilterAllowsEmojiAndCombiningAndDoesNotTruncatePreexistingLongFile() = runTestOnUiThread {
        val base = instrumentation.targetContext
        val scaledConfig = Configuration(base.resources.configuration).apply { fontScale = 2.0f }
        val scaledContext = object : ContextThemeWrapper(base.createConfigurationContext(scaledConfig), android.R.style.Theme_Light_NoTitleBar) {
            override fun getApplicationInfo() = ApplicationInfo(super.getApplicationInfo()).apply {
                flags = flags or ApplicationInfo.FLAG_SUPPORTS_RTL
            }
        }
        val panel = NativeReplyPrefsPanel(scaledContext) { _, _ -> }
        panel.layoutDirection = View.LAYOUT_DIRECTION_RTL

        // Programmatic load of an existing file longer than maxChars must NOT be truncated.
        val preexisting = "1234567890"
        panel.render(model(maxChars = 3, text = preexisting, savedText = preexisting))
        panel.layoutAt(320, 640)
        assertEquals(preexisting, panel.editText.text.toString())
        assertTrue(panel.saveButton.measuredHeight >= (48 * scaledContext.resources.displayMetrics.density).toInt())

        // Rejecting a replacement in an over-limit existing file preserves the selection.
        panel.editText.text.replace(1, 2, "X")
        assertEquals(preexisting, panel.editText.text.toString())

        // User input allows complex graphemes (3 clusters = 15 UTF-16 units) and blocks a 4th cluster.
        panel.render(model(maxChars = 3, text = "", savedText = ""))
        panel.editText.text.replace(0, 0, "aa🌙")
        assertEquals("aa🌙", panel.editText.text.toString())
        assertTrue(panel.saveButton.isEnabled)

        panel.editText.text.replace(0, panel.editText.text.length, "e\u0301👨‍👩‍👧‍👦🇨🇳x")
        assertEquals("e\u0301👨‍👩‍👧‍👦🇨🇳", panel.editText.text.toString())
        assertTrue(panel.saveButton.isEnabled)

        // Combining mark merging into the final cluster keeps grapheme count at 3.
        panel.editText.text.replace(0, panel.editText.text.length, "aae")
        panel.editText.text.insert(3, "\u0301")
        assertEquals("aae\u0301", panel.editText.text.toString())
        panel.dispose()

        // Regional-indicator boundaries are decided in the full replacement context.
        val riPanel = NativeReplyPrefsPanel(base) { _, _ -> }
        riPanel.render(model(maxChars = 2, text = "🇨", savedText = ""))
        riPanel.editText.text.insert(riPanel.editText.text.length, "🇳🇺🇸🇦")
        assertEquals("🇨🇳🇺🇸", riPanel.editText.text.toString())
        riPanel.dispose()
    }

    fun testInvalidRenderThrowsWithoutMutatingPanel() = runTestOnUiThread {
        val actions = mutableListOf<Pair<String, Any?>>()
        val context = ContextThemeWrapper(instrumentation.targetContext, android.R.style.Theme_Material_Light)
        val panel = NativeReplyPrefsPanel(context) { method, value -> actions.add(method to value) }
        try {
            panel.render(mapOf("viewEpoch" to 1))
            fail("Expected IllegalArgumentException for malformed model")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }
        assertTrue(actions.isEmpty())
        panel.dispose()
    }
}

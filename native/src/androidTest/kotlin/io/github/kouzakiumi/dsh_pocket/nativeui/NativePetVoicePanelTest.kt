package io.github.kouzakiumi.dsh_pocket.nativeui

import android.graphics.Color
import android.graphics.Typeface
import android.test.InstrumentationTestCase
import android.view.ContextThemeWrapper
import android.view.View
import android.widget.Button
import kotlin.math.abs

@Suppress("DEPRECATION")
class NativePetVoicePanelTest : InstrumentationTestCase() {
    private fun model(
        viewEpoch: Int = 1,
        text: String = "初始文字",
        title: String = "语音输入",
        message: String = "",
        returnLabel: String = "返回",
        actionLabel: String = "开始",
        editable: Boolean = true,
        actionEnabled: Boolean = true,
        bg: Int = Color.WHITE,
        fg: Int = Color.BLACK,
        muted: Int = Color.DKGRAY,
        accent: Int = Color.BLUE,
        onAccent: Int = Color.WHITE,
    ): Map<String, Any?> = mapOf(
        "viewEpoch" to viewEpoch,
        "text" to text,
        "title" to title,
        "message" to message,
        "returnLabel" to returnLabel,
        "actionLabel" to actionLabel,
        "editable" to editable,
        "actionEnabled" to actionEnabled,
        "bg" to bg,
        "fg" to fg,
        "muted" to muted,
        "accent" to accent,
        "onAccent" to onAccent,
    )

    private fun View.measureAndLayout(
        widthDp: Int = 420,
        heightDp: Int = 600,
        widthMode: Int = View.MeasureSpec.AT_MOST,
        heightMode: Int = View.MeasureSpec.AT_MOST,
    ) {
        val density = resources.displayMetrics.density
        measure(
            View.MeasureSpec.makeMeasureSpec((widthDp * density).toInt(), widthMode),
            View.MeasureSpec.makeMeasureSpec((heightDp * density).toInt(), heightMode),
        )
        layout(0, 0, measuredWidth, measuredHeight)
    }

    private fun newPanel(actions: MutableList<Pair<String, Map<String, Any>>>): NativePetVoicePanel {
        val context = ContextThemeWrapper(instrumentation.targetContext, android.R.style.Theme_Material_Light)
        return NativePetVoicePanel(context) { method, value -> actions.add(method to value) }
    }

    fun testReadyFiresOnceAfterFirstLayoutAndButtonsEmitCloseAndToggle() = runTestOnUiThread {
        val actions = mutableListOf<Pair<String, Map<String, Any>>>()
        val panel = newPanel(actions)

        // Render before layout must not emit ready prematurely.
        panel.render(model(viewEpoch = 1, text = "你好", message = ""))
        assertTrue(actions.isEmpty())
        assertEquals(View.GONE, panel.messageView.visibility)
        assertEquals(panel.editText.id, panel.titleView.labelFor)
        assertEquals(Button::class.java.name, panel.returnButton.createAccessibilityNodeInfo().className)
        assertEquals(Button::class.java.name, panel.actionButton.createAccessibilityNodeInfo().className)

        panel.measureAndLayout()
        assertEquals(listOf("ready" to mapOf("viewEpoch" to 1)), actions)

        // Second layout or same-epoch re-render does not duplicate ready.
        panel.measureAndLayout()
        panel.render(model(viewEpoch = 1, text = "你好", message = "正在准备"))
        panel.measureAndLayout()
        assertEquals(1, actions.count { it.first == "ready" })
        assertEquals(View.VISIBLE, panel.messageView.visibility)
        assertEquals("正在准备", panel.messageView.text.toString())

        panel.editText.setText("用户修改后")
        panel.actionButton.performClick()
        panel.returnButton.performClick()
        assertEquals(
            listOf(
                "ready" to mapOf("viewEpoch" to 1),
                "toggle" to mapOf("viewEpoch" to 1, "text" to "用户修改后"),
                "close" to mapOf("viewEpoch" to 1, "text" to "用户修改后"),
            ),
            actions,
        )
    }

    fun testRerenderWhileEditableKeepsInputAndSyncsOnlyWhenDisabledOrNewEpoch() = runTestOnUiThread {
        val actions = mutableListOf<Pair<String, Map<String, Any>>>()
        val panel = newPanel(actions)

        panel.render(model(viewEpoch = 1, text = "初始", editable = true))
        panel.measureAndLayout()
        panel.editText.setText("正在编辑的内容")
        panel.editText.setSelection(3)

        // Re-rendering while editable must not clobber user text or cursor.
        panel.render(model(viewEpoch = 1, text = "旧快照", message = "状态更新", editable = true), Typeface.SERIF)
        assertEquals(Typeface.SERIF, panel.editText.typeface)
        assertEquals("正在编辑的内容", panel.editText.text.toString())
        assertEquals(3, panel.editText.selectionStart)
        assertEquals(3, panel.editText.selectionEnd)

        // Disabling editing syncs recognized/status text and disables input.
        panel.render(model(viewEpoch = 1, text = "识别中…", editable = false, actionLabel = "停止"))
        assertEquals("识别中…", panel.editText.text.toString())
        assertFalse(panel.editText.isEnabled)

        // Returning to editable after disabled syncs the final recognized text.
        panel.render(model(viewEpoch = 1, text = "识别结果", editable = true, actionLabel = "开始"))
        assertEquals("识别结果", panel.editText.text.toString())
        assertTrue(panel.editText.isEnabled)

        // New epoch resets text and emits ready once for the new epoch.
        panel.editText.setText("上一轮编辑")
        panel.render(model(viewEpoch = 2, text = "新一轮初始", editable = true))
        panel.measureAndLayout()
        assertEquals("新一轮初始", panel.editText.text.toString())
        assertEquals(
            listOf(
                "ready" to mapOf("viewEpoch" to 1),
                "ready" to mapOf("viewEpoch" to 2),
            ),
            actions,
        )
    }

    fun testActiveAndDisabledActionStillAllowsCloseAndBlocksToggle() = runTestOnUiThread {
        val actions = mutableListOf<Pair<String, Map<String, Any>>>()
        val panel = newPanel(actions)

        panel.render(
            model(
                viewEpoch = 1,
                text = "录音中",
                message = "转写中",
                actionLabel = "停止",
                editable = false,
                actionEnabled = false,
            ),
        )
        panel.measureAndLayout()
        actions.clear()

        assertFalse(panel.editText.isEnabled)
        assertFalse(panel.actionButton.isEnabled)
        assertTrue(panel.returnButton.isEnabled)

        panel.actionButton.performClick()
        assertTrue(actions.isEmpty())

        panel.returnButton.performClick()
        assertEquals(listOf("close" to mapOf("viewEpoch" to 1, "text" to "录音中")), actions)
    }

    fun testDisposeStopsAllCallbacksAndIgnoresSubsequentRenders() = runTestOnUiThread {
        val actions = mutableListOf<Pair<String, Map<String, Any>>>()
        val panel = newPanel(actions)

        panel.render(model(viewEpoch = 1, text = "待销毁"))
        panel.measureAndLayout()
        actions.clear()

        panel.dispose()
        panel.returnButton.performClick()
        panel.actionButton.performClick()
        panel.render(model(viewEpoch = 2, text = "不应生效"))
        panel.measureAndLayout()
        assertTrue(actions.isEmpty())
    }

    fun testLongTextAndMessageRespect320x360BoundsAndRemainScrollable() = runTestOnUiThread {
        val actions = mutableListOf<Pair<String, Map<String, Any>>>()
        val panel = newPanel(actions)
        val density = panel.resources.displayMetrics.density
        val longText = (1..20).joinToString("\n") { "第 $it 行很长的语音转写测试内容。" }
        val longMessage = (1..18).joinToString("\n") { "状态提示 $it：请保持网络与前台状态稳定。" }

        panel.render(
            model(
                viewEpoch = 1,
                text = longText,
                message = longMessage,
                returnLabel = "返回到悬浮窗",
                actionLabel = "停止语音输入",
            ),
        )
        panel.measureAndLayout(widthDp = 480, heightDp = 800)

        assertTrue(
            "Width ${panel.measuredWidth} exceeded 320dp",
            panel.measuredWidth <= (320 * density).toInt() + 1,
        )
        assertTrue(
            "Height ${panel.measuredHeight} exceeded 360dp",
            panel.measuredHeight <= (360 * density).toInt() + 1,
        )
        assertTrue(panel.scrollView.getChildAt(0).height > panel.scrollView.height)
        assertTrue(panel.editText.canScrollVertically(1) || panel.editText.lineCount >= 4)
        assertTrue(abs(panel.measuredWidth - 320 * density) <= 1f)
    }

    fun testInvalidPayloadThrowsWithoutEmittingReady() = runTestOnUiThread {
        val actions = mutableListOf<Pair<String, Map<String, Any>>>()
        val panel = newPanel(actions)
        var threw = false
        try {
            panel.render(mapOf("viewEpoch" to 0, "title" to "无效"))
        } catch (_: IllegalArgumentException) {
            threw = true
        }
        panel.measureAndLayout()
        assertTrue(threw)
        assertTrue(actions.isEmpty())
    }
}

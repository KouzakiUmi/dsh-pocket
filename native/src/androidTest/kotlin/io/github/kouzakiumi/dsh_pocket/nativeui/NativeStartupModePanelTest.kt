package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.pm.ApplicationInfo
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.os.SystemClock
import android.test.InstrumentationTestCase
import android.view.ContextThemeWrapper
import android.view.MotionEvent
import android.view.View
import android.widget.RadioButton

@Suppress("DEPRECATION")
class NativeStartupModePanelTest : InstrumentationTestCase() {
    private val allRows = listOf(mapOf("id" to "work", "title" to "工作"))

    private fun model(
        viewEpoch: Int = 1,
        revision: Int = 0,
        loaded: Boolean = true,
        selected: String = "work",
        reselectWork: Boolean = false,
        title: String = "启动时进入",
        rows: List<Map<String, Any?>> = allRows,
    ): Map<String, Any?> = mapOf(
        "viewEpoch" to viewEpoch,
        "revision" to revision,
        "loaded" to loaded,
        "selected" to selected,
        "reselectWork" to reselectWork,
        "title" to title,
        "rows" to rows,
        "fg" to Color.BLACK,
        "muted" to Color.DKGRAY,
        "accent" to Color.BLUE,
        "divider" to Color.LTGRAY,
        "track" to 0x11000000,
        "thumb" to Color.WHITE,
    )

    private fun View.layoutAt(widthDp: Int) {
        val density = resources.displayMetrics.density
        measure(
            View.MeasureSpec.makeMeasureSpec((widthDp * density).toInt(), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        layout(0, 0, measuredWidth, measuredHeight)
    }

    private fun motion(action: Int, x: Float, y: Float): MotionEvent {
        val now = SystemClock.uptimeMillis()
        return MotionEvent.obtain(now, now, action, x, y, 0)
    }

    fun testLoadedGuardReselectWorkAndEpochIsolation() = runTestOnUiThread {
        val actions = mutableListOf<Pair<String, Map<String, Any>>>()
        val context = ContextThemeWrapper(instrumentation.targetContext, android.R.style.Theme_Material_Light)
        val panel = NativeStartupModePanel(context, { method, value -> actions.add(method to value) }, {})

        panel.render(model(loaded = false), Typeface.DEFAULT)
        panel.layoutAt(360)
        val oldWork = panel.pillView.findViewWithTag<View>("work")!!
        assertFalse(oldWork.isEnabled)
        oldWork.performClick()
        assertTrue(actions.isEmpty())

        panel.render(model(loaded = true, reselectWork = false), Typeface.DEFAULT)
        val workNode = oldWork.createAccessibilityNodeInfo()
        assertEquals(RadioButton::class.java.name, workNode.className)
        assertTrue(workNode.isCheckable)
        assertTrue(workNode.isChecked)
        assertEquals("工作", workNode.contentDescription.toString())
        oldWork.performClick()
        assertTrue(actions.isEmpty())

        panel.render(model(loaded = true, reselectWork = true), Typeface.DEFAULT)
        oldWork.performClick()
        assertEquals(
            listOf("select" to mapOf("viewEpoch" to 1, "seq" to 1, "id" to "work")),
            actions,
        )
        oldWork.performClick()
        panel.render(model(loaded = true, reselectWork = true), Typeface.DEFAULT)
        oldWork.performClick()
        assertEquals(1, actions.size)

        actions.clear()
        panel.render(model(viewEpoch = 2, loaded = true, reselectWork = true), Typeface.DEFAULT)
        val newWork = panel.pillView.findViewWithTag<View>("work")!!
        assertNotSame(oldWork, newWork)
        panel.render(model(viewEpoch = 1, revision = 99, loaded = true), Typeface.DEFAULT)
        assertEquals(1, panel.pillView.segmentViews.size)
        oldWork.performClick()
        assertTrue(actions.isEmpty())
        newWork.performClick()
        assertEquals(
            listOf("select" to mapOf("viewEpoch" to 2, "seq" to 1, "id" to "work")),
            actions,
        )
        panel.dispose()
    }

    fun testSingleSegmentDragDoesNotReselectActiveWork() = runTestOnUiThread {
        val actions = mutableListOf<Pair<String, Map<String, Any>>>()
        val context = ContextThemeWrapper(instrumentation.targetContext, android.R.style.Theme_Material_Light)
        val panel = NativeStartupModePanel(context, { method, value -> actions.add(method to value) }, {})
        panel.render(model(loaded = true, reselectWork = true), Typeface.DEFAULT)
        panel.layoutAt(320)
        val pillW = panel.pillView.measuredWidth.toFloat()
        assertTrue(pillW > 0f)

        val down = motion(MotionEvent.ACTION_DOWN, pillW * 0.16f, 20f)
        val move = motion(MotionEvent.ACTION_MOVE, pillW * 0.85f, 22f)
        val up = motion(MotionEvent.ACTION_UP, pillW * 0.85f, 22f)
        try {
            assertFalse(panel.pillView.onInterceptTouchEvent(down))
            assertTrue(panel.pillView.dispatchTouchEvent(down))
            assertTrue(panel.pillView.dispatchTouchEvent(move))
            assertTrue(panel.pillView.dispatchTouchEvent(up))
        } finally {
            down.recycle()
            move.recycle()
            up.recycle()
        }
        assertTrue(actions.isEmpty())
        panel.dispose()
    }

    fun testNarrowScreenLargeFontRtlInvalidPayloadAndDispose() = runTestOnUiThread {
        val actions = mutableListOf<Pair<String, Map<String, Any>>>()
        val base = instrumentation.targetContext
        val scaledConfig = Configuration(base.resources.configuration).apply { fontScale = 2.0f }
        val scaledContext = object : ContextThemeWrapper(
            base.createConfigurationContext(scaledConfig),
            android.R.style.Theme_Material_Light_NoActionBar,
        ) {
            override fun getApplicationInfo() = ApplicationInfo(super.getApplicationInfo()).apply {
                flags = flags or ApplicationInfo.FLAG_SUPPORTS_RTL
            }
        }
        val panel = NativeStartupModePanel(scaledContext, { method, value -> actions.add(method to value) }, {})

        val badPayloads = listOf(
            mapOf("viewEpoch" to 1),
            model(viewEpoch = 0),
            model(revision = -1),
            model(rows = emptyList()),
            model(rows = allRows + mapOf("id" to "chat", "title" to "对话")),
            model(rows = listOf(mapOf("id" to "chat", "title" to "对话"))),
            model(selected = "chat"),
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
        panel.render(model(), Typeface.DEFAULT)
        panel.layoutAt(320)
        assertEquals(View.LAYOUT_DIRECTION_RTL, panel.layoutDirection)
        assertTrue(
            "title and startup pill do not overlap",
            panel.pillView.top >= panel.titleView.bottom ||
                panel.titleView.top >= panel.pillView.bottom ||
                panel.pillView.right <= panel.titleView.left ||
                panel.titleView.right <= panel.pillView.left,
        )
        assertTrue(panel.pillView.measuredHeight >= (36 * scaledContext.resources.displayMetrics.density).toInt())

        val work = panel.pillView.findViewWithTag<View>("work")!!
        panel.dispose()
        panel.render(model(viewEpoch = 2), Typeface.DEFAULT)
        work.performClick()
        assertTrue(actions.isEmpty())
    }
}

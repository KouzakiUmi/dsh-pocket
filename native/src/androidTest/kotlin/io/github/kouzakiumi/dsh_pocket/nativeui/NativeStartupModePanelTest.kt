package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.pm.ApplicationInfo
import android.content.res.Configuration
import android.graphics.Color
import android.os.SystemClock
import android.test.InstrumentationTestCase
import android.view.ContextThemeWrapper
import android.view.MotionEvent
import android.view.View
import android.widget.RadioButton

@Suppress("DEPRECATION")
class NativeStartupModePanelTest : InstrumentationTestCase() {
    private val allRows = listOf(
        mapOf("id" to "work", "title" to "工作"),
        mapOf("id" to "companion", "title" to "伙伴"),
        mapOf("id" to "tavern", "title" to "酒馆"),
    )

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

    fun testLoadedGuardReselectWorkContinuousSelectionAndEpochIsolation() = runTestOnUiThread {
        val actions = mutableListOf<Pair<String, Map<String, Any>>>()
        val context = ContextThemeWrapper(instrumentation.targetContext, android.R.style.Theme_Material_Light)
        val panel = NativeStartupModePanel(
            context,
            action = { method, value -> actions.add(method to value) },
            onHeightChanged = {},
        )

        // While loaded=false, segments are disabled and emit nothing.
        panel.render(model(viewEpoch = 1, revision = 0, loaded = false, selected = "work"))
        panel.layoutAt(360)
        val oldWork = panel.pillView.findViewWithTag<View>("work")!!
        val oldCompanion = panel.pillView.findViewWithTag<View>("companion")!!
        assertFalse(oldWork.isEnabled)
        oldCompanion.performClick()
        assertTrue(actions.isEmpty())

        // Loaded state: RadioButton TalkBack semantics; tapping current work is a no-op when reselectWork=false.
        panel.render(model(viewEpoch = 1, revision = 0, loaded = true, selected = "work", reselectWork = false))
        val workNode = oldWork.createAccessibilityNodeInfo()
        assertEquals(RadioButton::class.java.name, workNode.className)
        assertTrue(workNode.isCheckable)
        assertTrue(workNode.isChecked)
        assertEquals("工作", workNode.contentDescription.toString())
        oldWork.performClick()
        assertTrue(actions.isEmpty())

        // When reselectWork=true, tapping placeholder work emits select.
        panel.render(model(viewEpoch = 1, revision = 0, loaded = true, selected = "work", reselectWork = true))
        oldWork.performClick()
        assertEquals(
            listOf("select" to mapOf("viewEpoch" to 1, "seq" to 1, "id" to "work")),
            actions,
        )

        // A double tap and an obsolete render cannot confirm the placeholder twice.
        oldWork.performClick()
        panel.render(model(viewEpoch = 1, revision = 0, selected = "work", reselectWork = true))
        oldWork.performClick()
        assertEquals(1, actions.size)

        // Continuous selection increments seq and stale revisions do not roll back.
        val oldTavern = panel.pillView.findViewWithTag<View>("tavern")!!
        oldCompanion.performClick()
        oldTavern.performClick()
        assertEquals(
            listOf(
                "select" to mapOf("viewEpoch" to 1, "seq" to 1, "id" to "work"),
                "select" to mapOf("viewEpoch" to 1, "seq" to 2, "id" to "companion"),
                "select" to mapOf("viewEpoch" to 1, "seq" to 3, "id" to "tavern"),
            ),
            actions,
        )
        panel.render(model(viewEpoch = 1, revision = 1, loaded = true, selected = "work"))
        assertTrue(oldTavern.createAccessibilityNodeInfo().isChecked)

        // Advancing viewEpoch rebuilds segments and invalidates old detached views.
        actions.clear()
        panel.render(
            model(
                viewEpoch = 2,
                revision = 0,
                loaded = true,
                selected = "work",
                rows = listOf(mapOf("id" to "work", "title" to "工作"), mapOf("id" to "tavern", "title" to "酒馆")),
            ),
        )
        val newTavern = panel.pillView.findViewWithTag<View>("tavern")!!
        assertNotSame(oldTavern, newTavern)
        oldTavern.performClick()
        assertTrue(actions.isEmpty())

        // Stale epoch render ignored.
        panel.render(model(viewEpoch = 1, revision = 99, loaded = true, selected = "companion"))
        assertEquals(2, panel.pillView.segmentViews.size)

        newTavern.performClick()
        assertEquals(
            listOf("select" to mapOf("viewEpoch" to 2, "seq" to 1, "id" to "tavern")),
            actions,
        )
        panel.dispose()
    }

    fun testHorizontalDragSelectsAndVerticalMoveDoesNotIntercept() = runTestOnUiThread {
        val actions = mutableListOf<Pair<String, Map<String, Any>>>()
        val context = ContextThemeWrapper(instrumentation.targetContext, android.R.style.Theme_Material_Light)
        val panel = NativeStartupModePanel(
            context,
            action = { method, value -> actions.add(method to value) },
            onHeightChanged = {},
        )
        panel.render(model(viewEpoch = 1, revision = 0, loaded = true, selected = "work", reselectWork = true))
        panel.layoutAt(320)

        val pillW = panel.pillView.measuredWidth.toFloat()
        assertTrue(pillW > 0f)

        // Vertical drag is not stolen by the pill.
        val vDown = motion(MotionEvent.ACTION_DOWN, pillW * 0.16f, 20f)
        val vMove = motion(MotionEvent.ACTION_MOVE, pillW * 0.17f, 120f)
        assertFalse(panel.pillView.onInterceptTouchEvent(vDown))
        assertFalse(panel.pillView.onInterceptTouchEvent(vMove))
        vDown.recycle()
        vMove.recycle()

        // Horizontal drag across to the last segment selects tavern on release.
        val hDown = motion(MotionEvent.ACTION_DOWN, pillW * 0.16f, 20f)
        val hMove = motion(MotionEvent.ACTION_MOVE, pillW * 0.50f, 22f)
        val hUp = motion(MotionEvent.ACTION_UP, pillW * 0.85f, 22f)
        assertTrue(panel.pillView.dispatchTouchEvent(hDown))
        assertTrue(panel.pillView.dispatchTouchEvent(hMove))
        assertTrue(panel.pillView.dispatchTouchEvent(hUp))
        hDown.recycle()
        hMove.recycle()
        hUp.recycle()
        assertEquals(
            listOf("select" to mapOf("viewEpoch" to 1, "seq" to 1, "id" to "tavern")),
            actions,
        )

        // Dragging back onto the active segment emits no action (even if reselectWork=true).
        actions.clear()
        val rDown = motion(MotionEvent.ACTION_DOWN, pillW * 0.85f, 20f)
        val rMove = motion(MotionEvent.ACTION_MOVE, pillW * 0.16f, 22f)
        val rBack = motion(MotionEvent.ACTION_MOVE, pillW * 0.85f, 22f)
        val rUp = motion(MotionEvent.ACTION_UP, pillW * 0.85f, 22f)
        assertTrue(panel.pillView.handleDragGesture(rDown))
        assertTrue(panel.pillView.handleDragGesture(rMove))
        assertTrue(panel.pillView.handleDragGesture(rBack))
        assertTrue(panel.pillView.handleDragGesture(rUp))
        rDown.recycle()
        rMove.recycle()
        rBack.recycle()
        rUp.recycle()
        assertTrue(actions.isEmpty())
        panel.dispose()
    }

    fun testStartupModeNarrowScreenLargeFontRtlInvalidPayloadAndDispose() = runTestOnUiThread {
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
        val panel = NativeStartupModePanel(
            scaledContext,
            action = { method, value -> actions.add(method to value) },
            onHeightChanged = {},
        )

        val badPayloads = listOf(
            mapOf("viewEpoch" to 1),
            model(viewEpoch = 0),
            model(revision = -1),
            model(rows = listOf(mapOf("id" to "work", "title" to "工作"))),
            model(rows = listOf(mapOf("id" to "companion", "title" to "伙伴"), mapOf("id" to "work", "title" to "工作"))),
            model(rows = listOf(allRows[0], allRows[2], allRows[1])),
            model(selected = "companion", rows = listOf(allRows[0], allRows[2])),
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
        panel.render(model(viewEpoch = 1, revision = 0, loaded = true, selected = "work"))
        panel.layoutAt(320)
        assertEquals(View.LAYOUT_DIRECTION_RTL, panel.layoutDirection)
        // Narrow + fontScale=2.0 stacks title above the full-width pill.
        assertTrue(panel.pillView.top >= panel.titleView.bottom)
        assertTrue(panel.pillView.measuredHeight >= (36 * scaledContext.resources.displayMetrics.density).toInt())

        val companion = panel.pillView.findViewWithTag<View>("companion")!!
        panel.dispose()
        panel.render(model(viewEpoch = 2, revision = 0, loaded = true, selected = "work"))
        companion.performClick()
        assertTrue(actions.isEmpty())
    }
}

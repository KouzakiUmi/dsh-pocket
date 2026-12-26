package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.pm.ApplicationInfo
import android.content.res.Configuration
import android.graphics.Color
import android.test.InstrumentationTestCase
import android.view.ContextThemeWrapper
import android.view.View
import android.widget.LinearLayout
import android.widget.RadioButton
import kotlin.math.roundToInt

@Suppress("DEPRECATION")
class NativeTableTintPanelTest : InstrumentationTestCase() {
    private val defaultRows = listOf(
        mapOf(
            "id" to "follow",
            "title" to "仅表头底色",
            "detail" to "跟随主题表头配色",
            "header" to 0x22000000,
            "stripe" to null,
        ),
        mapOf(
            "id" to "fill",
            "title" to "表头与隔行底色",
            "detail" to "表格更易区分行",
            "header" to 0x22000000,
            "stripe" to 0x0d000000,
        ),
        mapOf(
            "id" to "none",
            "title" to "无底色",
            "detail" to "只保留分割线",
            "header" to 0,
            "stripe" to null,
        ),
    )

    private fun model(
        viewEpoch: Int = 1,
        revision: Int = 0,
        selected: String = "follow",
        rows: List<Map<String, Any?>> = defaultRows,
    ): Map<String, Any?> = mapOf(
        "viewEpoch" to viewEpoch,
        "revision" to revision,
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

    fun testFirstTapOnProvisionalDefaultIsForwardedOnce() = runTestOnUiThread {
        val actions = mutableListOf<Pair<String, Map<String, Any>>>()
        val panel = NativeTableTintPanel(
            instrumentation.targetContext,
            action = { method, value -> actions.add(method to value) },
            onHeightChanged = {},
        )
        panel.render(model())
        panel.layoutAt(320)
        val follow = panel.findViewWithTag<LinearLayout>("follow")!!
        follow.performClick()
        follow.performClick()
        panel.render(model(selected = "fill")) // A pending read must not undo the tap.
        assertTrue(follow.createAccessibilityNodeInfo().isChecked)
        assertEquals(
            listOf("select" to mapOf("viewEpoch" to 1, "seq" to 1, "id" to "follow")),
            actions,
        )
        panel.dispose()
    }

    fun testContinuousSelectionStaleRevisionEpochIsolationAndSemantics() = runTestOnUiThread {
        val actions = mutableListOf<Pair<String, Map<String, Any>>>()
        val context = ContextThemeWrapper(instrumentation.targetContext, android.R.style.Theme_Material_Light)
        val panel = NativeTableTintPanel(
            context,
            action = { method, value -> actions.add(method to value) },
            onHeightChanged = {},
        )

        panel.render(model(viewEpoch = 1, revision = 0, selected = "follow"))
        panel.layoutAt(320)

        val followRow = panel.findViewWithTag<LinearLayout>("follow")!!
        val fillRow = panel.findViewWithTag<LinearLayout>("fill")!!
        val noneRow = panel.findViewWithTag<LinearLayout>("none")!!

        // RadioButton & CollectionItemInfo semantics and thumbnail tint values.
        val followNode = followRow.createAccessibilityNodeInfo()
        assertEquals(RadioButton::class.java.name, followNode.className)
        assertTrue(followNode.isCheckable)
        assertTrue(followNode.isChecked)
        assertEquals(0, followNode.collectionItemInfo.rowIndex)
        assertEquals("仅表头底色, 跟随主题表头配色", followNode.contentDescription.toString())

        val fillPreview = panel.findViewWithTag<TableTintPreview>("${NativeTableTintPanel.PREVIEW_TAG_PREFIX}fill")!!
        val nonePreview = panel.findViewWithTag<TableTintPreview>("${NativeTableTintPanel.PREVIEW_TAG_PREFIX}none")!!
        assertEquals(0x22000000, fillPreview.headerColor)
        assertEquals(0x0d000000, fillPreview.stripeColor)
        assertEquals(0, nonePreview.headerColor)
        assertNull(nonePreview.stripeColor)

        // Rapid continuous selections increment seq and preserve row identity.
        fillRow.performClick()
        noneRow.performClick()
        noneRow.performClick() // tapping already-selected row emits no duplicate action
        assertSame(fillRow, panel.findViewWithTag<LinearLayout>("fill"))
        assertTrue(noneRow.createAccessibilityNodeInfo().isChecked)
        assertTrue(nonePreview.active)
        assertFalse(fillPreview.active)
        assertEquals(
            listOf(
                "select" to mapOf("viewEpoch" to 1, "seq" to 1, "id" to "fill"),
                "select" to mapOf("viewEpoch" to 1, "seq" to 2, "id" to "none"),
            ),
            actions,
        )

        // Stale revisions (0 and 1 < localSeq 2) do not roll back selection.
        panel.render(model(viewEpoch = 1, revision = 0, selected = "follow"))
        panel.render(model(viewEpoch = 1, revision = 1, selected = "fill"))
        assertTrue(noneRow.createAccessibilityNodeInfo().isChecked)

        // Newer epoch resets seq and isolates stale previous epoch.
        actions.clear()
        panel.render(model(viewEpoch = 2, revision = 0, selected = "follow"))
        panel.render(model(viewEpoch = 1, revision = 99, selected = "none"))
        val currentFollow = panel.findViewWithTag<LinearLayout>("follow")!!
        val currentFill = panel.findViewWithTag<LinearLayout>("fill")!!
        assertNotSame(followRow, currentFollow)
        assertTrue(currentFollow.createAccessibilityNodeInfo().isChecked)
        fillRow.performClick()
        assertTrue(actions.isEmpty())
        currentFill.performClick()
        assertEquals(
            listOf("select" to mapOf("viewEpoch" to 2, "seq" to 1, "id" to "fill")),
            actions,
        )
        panel.dispose()
    }

    fun testNarrowScreenLargeFontRtlMeasurementInvalidPayloadAndDispose() = runTestOnUiThread {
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
        val panel = NativeTableTintPanel(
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
            model(rows = listOf(defaultRows[1], defaultRows[0], defaultRows[2])),
            model(rows = defaultRows.map { if (it["id"] == "fill") it + ("stripe" to "bad") else it }),
        )
        for (bad in badPayloads) {
            try {
                panel.render(bad)
                fail("Expected IllegalArgumentException for $bad")
            } catch (_: IllegalArgumentException) {
                // Expected.
            }
        }

        val density = scaledContext.resources.displayMetrics.density
        panel.layoutDirection = View.LAYOUT_DIRECTION_RTL
        panel.render(model(viewEpoch = 1, revision = 0, selected = "fill"))
        panel.layoutAt(320)
        assertEquals(View.LAYOUT_DIRECTION_RTL, panel.layoutDirection)
        val fillRow = panel.findViewWithTag<LinearLayout>("fill")!!
        val preview = panel.findViewWithTag<TableTintPreview>("${NativeTableTintPanel.PREVIEW_TAG_PREFIX}fill")!!
        assertEquals((58 * density).roundToInt(), preview.measuredWidth)
        assertEquals((38 * density).roundToInt(), preview.measuredHeight)
        assertTrue(fillRow.measuredHeight >= (56 * density).toInt())

        panel.dispose()
        panel.render(model(viewEpoch = 2, revision = 0, selected = "none"))
        fillRow.performClick()
        assertTrue(actions.isEmpty())
    }
}

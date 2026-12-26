package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.test.InstrumentationTestCase
import android.view.ContextThemeWrapper
import android.view.View
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.TextView

@Suppress("DEPRECATION")
class NativePhoneRecordsTest : InstrumentationTestCase() {
    private val darkColors = mapOf<String, Any>(
        "fg" to 0xFFF4F4F5L,
        "muted" to 0xFFA1A1AAL,
        "card" to 0xFF1F2937L,
        "accent" to 0xFF60A5FAL,
    )

    private val lightColors = mapOf<String, Any>(
        "fg" to 0xFF111827L,
        "muted" to 0xFF6B7280L,
        "card" to 0xFFFFFFFFL,
        "accent" to 0xFF2563EBL,
    )

    private fun payload(
        mode: String = "actions",
        revision: Int = 1,
        status: String = "ready",
        subtitle: String = "Recent records",
        empty: String = "No records",
        emptyHint: String = "Nothing yet",
        failed: String = "Failed to load",
        retry: String = "Retry",
        copy: String = "Copy",
        save: String = "Save",
        busy: Int = -1,
        colors: Map<String, Any> = lightColors,
        rows: List<Map<String, Any>> = emptyList(),
    ): Map<String, Any> = mapOf(
        "mode" to mode,
        "revision" to revision,
        "status" to status,
        "title" to "Ignored Top Bar Title",
        "subtitle" to subtitle,
        "empty" to empty,
        "emptyHint" to emptyHint,
        "failed" to failed,
        "retry" to retry,
        "copy" to copy,
        "save" to save,
        "busy" to busy,
        "rows" to rows,
    ) + colors

    private fun actionRows(count: Int): List<Map<String, Any>> = List(count) { i ->
        mapOf(
            "title" to "Action $i",
            "detail" to "Detail for action $i",
            "decision" to if (i % 2 == 0) "Allowed" else "Blocked",
            "tone" to if (i % 2 == 0) 0xFF16A34AL else 0xFFDC2626L,
        )
    }

    private fun traceRows(count: Int): List<Map<String, Any>> = List(count) { i ->
        mapOf(
            "title" to "Trace $i",
            "detail" to "Captured trace log #$i with details",
            "decision" to "",
            "tone" to 0xFF6B7280L,
        )
    }

    private fun View.layoutAt(widthDp: Int = 360, heightDp: Int = 420) {
        val density = resources.displayMetrics.density
        measure(
            View.MeasureSpec.makeMeasureSpec((widthDp * density).toInt(), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec((heightDp * density).toInt(), View.MeasureSpec.EXACTLY),
        )
        layout(0, 0, measuredWidth, measuredHeight)
    }

    private fun View.list(): ListView = findViewWithTag("list")

    private fun ListView.visibleRowFor(position: Int): View? {
        val offset = position - firstVisiblePosition
        return if (offset in 0 until childCount) getChildAt(offset) else null
    }

    private fun scaledContext(dark: Boolean, fontScale: Float = 1f, widthDp: Int = 360): ContextThemeWrapper {
        val base = instrumentation.targetContext
        val config = Configuration(base.resources.configuration).apply {
            this.fontScale = fontScale
            this.screenWidthDp = widthDp
        }
        val theme = if (dark) android.R.style.Theme_Black_NoTitleBar else android.R.style.Theme_Light_NoTitleBar
        return ContextThemeWrapper(base.createConfigurationContext(config), theme)
    }

    fun testActionsModeReadOnlyAndToneColors() = runTestOnUiThread {
        val calls = mutableListOf<Pair<String, Any?>>()
        val view = NativePhoneRecords(scaledContext(dark = false)) { name, args -> calls.add(name to args) }
        view.render(payload(mode = "actions", rows = actionRows(3)))
        view.layoutAt()

        val subtitle = view.findViewWithTag<TextView>("subtitle")
        assertEquals(View.VISIBLE, subtitle.visibility)
        assertEquals("Recent records", subtitle.text.toString())

        val list = view.list()
        assertEquals(View.VISIBLE, list.visibility)
        assertEquals(3, list.adapter.count)

        val row0 = list.visibleRowFor(0)!!
        val row1 = list.visibleRowFor(1)!!
        val decision0 = row0.findViewWithTag<TextView>("row-decision")
        val decision1 = row1.findViewWithTag<TextView>("row-decision")
        assertEquals(View.VISIBLE, decision0.visibility)
        assertEquals("Allowed", decision0.text.toString())
        assertEquals(0xFF16A34A.toInt(), decision0.currentTextColor)
        assertEquals("Blocked", decision1.text.toString())
        assertEquals(0xFFDC2626.toInt(), decision1.currentTextColor)

        // Read-only actions mode hides trace copy/save buttons.
        assertEquals(View.GONE, row0.findViewWithTag<View>("row-actions").visibility)
        assertFalse(row0.findViewWithTag<TextView>("copy").isEnabled)
        assertFalse(row0.findViewWithTag<TextView>("save").isEnabled)
        assertTrue(row0.findViewWithTag<View>("card").contentDescription.toString().contains("Allowed"))
        assertTrue(calls.isEmpty())
        view.dispose()
    }

    fun testTracesModeCopySaveAndBusyPreservesScroll() = runTestOnUiThread {
        val calls = mutableListOf<Pair<String, Any?>>()
        val rows = traceRows(40)
        val view = NativePhoneRecords(scaledContext(dark = true)) { name, args -> calls.add(name to args) }
        view.render(payload(mode = "traces", revision = 2, colors = darkColors, rows = rows))
        view.layoutAt(widthDp = 360, heightDp = 360)

        val list = view.list()
        // The adapter deliberately disables row selection (only the buttons
        // are actionable). Scroll as a user would, without selecting a row.
        repeat(15) { list.scrollListBy(list.getChildAt(0).height) }
        view.layoutAt(widthDp = 360, heightDp = 360)
        val beforePos = list.firstVisiblePosition
        val beforeTop = list.getChildAt(0).top
        assertTrue(beforePos >= 10)

        val targetRow = list.visibleRowFor(15)!!
        val copyBtn = targetRow.findViewWithTag<TextView>("copy")
        val saveBtn = targetRow.findViewWithTag<TextView>("save")
        val progress = targetRow.findViewWithTag<ProgressBar>("row-progress")
        assertEquals(View.VISIBLE, targetRow.findViewWithTag<View>("row-actions").visibility)
        assertEquals(View.GONE, progress.visibility)
        assertTrue(copyBtn.isEnabled)
        assertTrue(saveBtn.isEnabled)

        copyBtn.performClick()
        saveBtn.performClick()
        assertEquals(
            listOf(
                "copy" to mapOf("revision" to 2, "index" to 15),
                "save" to mapOf("revision" to 2, "index" to 15),
            ),
            calls,
        )

        // Setting busy disables all actions, shows spinner on row 15, and preserves scroll position.
        view.render(payload(mode = "traces", revision = 3, busy = 15, colors = darkColors, rows = rows))
        view.layoutAt(widthDp = 360, heightDp = 360)
        assertEquals(beforePos, list.firstVisiblePosition)
        assertEquals(beforeTop, list.getChildAt(0).top)

        val busyRow = list.visibleRowFor(15)!!
        assertEquals(View.VISIBLE, busyRow.findViewWithTag<ProgressBar>("row-progress").visibility)
        assertFalse(busyRow.findViewWithTag<TextView>("copy").isEnabled)
        assertFalse(busyRow.findViewWithTag<TextView>("save").isEnabled)
        busyRow.findViewWithTag<TextView>("copy").performClick()
        busyRow.findViewWithTag<TextView>("save").performClick()
        assertEquals(2, calls.size)

        // Clearing busy keeps scroll position and re-enables actions.
        view.render(payload(mode = "traces", revision = 4, busy = -1, colors = darkColors, rows = rows))
        view.layoutAt(widthDp = 360, heightDp = 360)
        assertEquals(beforePos, list.firstVisiblePosition)
        assertEquals(beforeTop, list.getChildAt(0).top)
        val idleRow = list.visibleRowFor(15)!!
        assertEquals(View.GONE, idleRow.findViewWithTag<ProgressBar>("row-progress").visibility)
        assertTrue(idleRow.findViewWithTag<TextView>("copy").isEnabled)
        idleRow.findViewWithTag<TextView>("copy").performClick()
        assertEquals("copy" to mapOf("revision" to 4, "index" to 15), calls.last())
        view.dispose()
    }

    fun testStaleRevisionAndRecycledCallbacksBlocked() = runTestOnUiThread {
        val calls = mutableListOf<Pair<String, Any?>>()
        val rows = traceRows(5)
        val view = NativePhoneRecords(scaledContext(dark = false)) { name, args -> calls.add(name to args) }
        view.render(payload(mode = "traces", revision = 5, rows = rows))
        view.layoutAt()

        val staleCopy = view.list().visibleRowFor(0)!!.findViewWithTag<TextView>("copy")

        // Stale lower revision must be ignored.
        view.render(payload(mode = "actions", revision = 4, rows = actionRows(2)))
        assertEquals(5, view.list().adapter.count)

        // Advancing revision invalidates buttons captured from revision 5.
        view.render(payload(mode = "traces", revision = 6, rows = rows))
        staleCopy.performClick()
        assertTrue(calls.isEmpty())

        // Out-of-bounds busy index still disables all actions.
        view.render(payload(mode = "traces", revision = 7, busy = 999, rows = rows))
        view.layoutAt()
        val row0 = view.list().visibleRowFor(0)!!
        assertFalse(row0.findViewWithTag<TextView>("copy").isEnabled)
        assertFalse(row0.findViewWithTag<TextView>("save").isEnabled)
        row0.findViewWithTag<TextView>("copy").performClick()
        assertTrue(calls.isEmpty())

        // Switching to actions blocks any trace callback.
        view.render(payload(mode = "actions", revision = 8, rows = actionRows(3)))
        view.layoutAt()
        staleCopy.performClick()
        assertTrue(calls.isEmpty())

        view.dispose()
        // Post-dispose renders and clicks are no-ops.
        view.render(payload(status = "error", revision = 9))
        staleCopy.performClick()
        assertTrue(calls.isEmpty())
    }

    fun testErrorRetryEmptyAndLoadingStates() = runTestOnUiThread {
        val calls = mutableListOf<Pair<String, Any?>>()
        val view = NativePhoneRecords(scaledContext(dark = false)) { name, args -> calls.add(name to args) }

        view.render(payload(status = "loading", revision = 1))
        view.layoutAt()
        assertEquals(View.VISIBLE, view.findViewWithTag<View>("loading").visibility)
        assertEquals(View.GONE, view.list().visibility)
        assertEquals(View.GONE, view.findViewWithTag<View>("error").visibility)

        view.render(payload(status = "empty", revision = 2))
        view.layoutAt()
        assertEquals(View.VISIBLE, view.findViewWithTag<View>("empty").visibility)
        assertEquals(View.GONE, view.list().visibility)

        view.render(payload(status = "ready", revision = 3, rows = emptyList()))
        view.layoutAt()
        assertEquals(View.VISIBLE, view.findViewWithTag<View>("empty").visibility)
        assertEquals(View.GONE, view.list().visibility)

        view.render(payload(status = "error", revision = 4, busy = 0))
        view.layoutAt()
        val retry = view.findViewWithTag<TextView>("retry")
        assertEquals(View.VISIBLE, view.findViewWithTag<View>("error").visibility)
        assertFalse(retry.isEnabled)
        retry.performClick()
        assertTrue(calls.isEmpty())

        view.render(payload(status = "error", revision = 5, busy = -1))
        view.layoutAt()
        assertTrue(retry.isEnabled)
        retry.performClick()
        assertEquals(listOf<Pair<String, Any?>>("retry" to 5), calls)
        view.dispose()
    }

    fun testRowCapAt200() = runTestOnUiThread {
        val view = NativePhoneRecords(scaledContext(dark = false)) { _, _ -> }
        view.render(payload(mode = "actions", revision = 1, rows = actionRows(250)))
        view.layoutAt()
        assertEquals(200, view.list().adapter.count)
        view.dispose()
    }

    fun testLargeFontNarrowScreenStacksTraceButtons() = runTestOnUiThread {
        val view = NativePhoneRecords(scaledContext(dark = true, fontScale = 2.0f, widthDp = 320)) { _, _ -> }
        view.render(payload(mode = "traces", revision = 1, colors = darkColors, rows = traceRows(3)))
        view.layoutAt(widthDp = 320, heightDp = 640)

        val row0 = view.list().visibleRowFor(0)!!
        val actionsRow = row0.findViewWithTag<LinearLayout>("row-actions")
        assertEquals(LinearLayout.VERTICAL, actionsRow.orientation)
        assertTrue(row0.findViewWithTag<TextView>("copy").measuredHeight > 0)
        assertTrue(row0.findViewWithTag<TextView>("save").measuredHeight > 0)
        view.dispose()
    }

    fun testLogicGuardsAndParsing() {
        val parsed = PhoneRecordsLogic.parse(
            mapOf(
                "mode" to "unknown",
                "revision" to 7L,
                "status" to "weird",
                "fg" to 0xFF111111L,
                "muted" to 0xFF222222L,
                "card" to 0xFF333333L,
                "accent" to 0xFF444444L,
                "busy" to -1,
                "rows" to listOf("bad", null) + actionRows(205),
            ),
        )
        assertEquals(PhoneRecordsLogic.MODE_ACTIONS, parsed.mode)
        assertEquals(PhoneRecordsLogic.STATUS_EMPTY, parsed.status)
        assertEquals(7, parsed.revision)
        assertEquals(200, parsed.rows.size)
        assertEquals(0xFF111111.toInt(), parsed.colors.fg)

        assertTrue(PhoneRecordsLogic.shouldStackButtons(fontScale = 2.0f, screenWidthDp = 400))
        assertTrue(PhoneRecordsLogic.shouldStackButtons(fontScale = 1.0f, screenWidthDp = 320))
        assertFalse(PhoneRecordsLogic.shouldStackButtons(fontScale = 1.0f, screenWidthDp = 390))

        val readyTraces = PhoneRecordsLogic.parse(payload(mode = "traces", revision = 10, rows = traceRows(2)))
        assertEquals(
            mapOf("revision" to 10, "index" to 1),
            PhoneRecordsLogic.rowActionTarget(false, readyTraces, "copy", 10, 1, "traces"),
        )
        assertNull(PhoneRecordsLogic.rowActionTarget(true, readyTraces, "copy", 10, 1, "traces"))
        assertNull(PhoneRecordsLogic.rowActionTarget(false, readyTraces, "delete", 10, 1, "traces"))
        assertNull(PhoneRecordsLogic.rowActionTarget(false, readyTraces, "copy", 9, 1, "traces"))
        assertNull(PhoneRecordsLogic.rowActionTarget(false, readyTraces, "copy", 10, 2, "traces"))
        assertNull(PhoneRecordsLogic.rowActionTarget(false, readyTraces, "copy", 10, 1, "actions"))
        assertNull(PhoneRecordsLogic.rowActionTarget(false, readyTraces.copy(busy = 0), "copy", 10, 1, "traces"))

        val errorState = PhoneRecordsLogic.parse(payload(status = "error", revision = 12))
        assertEquals(12, PhoneRecordsLogic.retryTarget(false, errorState, 12))
        assertNull(PhoneRecordsLogic.retryTarget(false, errorState, 11))
        assertNull(PhoneRecordsLogic.retryTarget(false, errorState.copy(busy = 0), 12))
        assertNull(PhoneRecordsLogic.retryTarget(true, errorState, 12))

        assertEquals(Color.WHITE, PhoneRecordsLogic.contrastTextColor(0xFF1E3A8A.toInt()))
        assertEquals(0xFF111827.toInt(), PhoneRecordsLogic.contrastTextColor(0xFFE0F2FE.toInt()))
    }

    fun testThemeCardStyleFontAndSemanticColorsPreserved() = runTestOnUiThread {
        val style = mapOf(
            "shape" to "bevel",
            "radius" to 6.0,
            "stroke" to 0xFF55BB88L,
            "rim" to 0x66FFFFFFL,
            "width" to 1.0,
        )
        val themedColors = darkColors + ("onAccent" to 0xFF0A1F16L)
        val view = NativePhoneRecords(scaledContext(dark = true)) { _, _ -> }

        val plainActions = payload(mode = "actions", revision = 1, colors = darkColors, rows = actionRows(2))
        view.render(plainActions)
        view.layoutAt()
        val plainRow = view.list().visibleRowFor(0)!!
        assertTrue(plainRow.findViewWithTag<View>("card").background is GradientDrawable)
        assertEquals(Typeface.DEFAULT_BOLD, plainRow.findViewWithTag<TextView>("row-title").typeface)
        assertEquals(Typeface.DEFAULT, plainRow.findViewWithTag<TextView>("row-detail").typeface)

        // Active theme pack applies NativeCardStyle and font while preserving row semantic tones.
        val themedActions = plainActions + mapOf("revision" to 2, "cardStyle" to style) + themedColors
        view.render(themedActions, Typeface.SERIF)
        view.layoutAt()
        val themedRow = view.list().visibleRowFor(0)!!
        val themedDecision0 = themedRow.findViewWithTag<TextView>("row-decision")
        val themedDecision1 = view.list().visibleRowFor(1)!!.findViewWithTag<TextView>("row-decision")
        assertFalse(themedRow.findViewWithTag<View>("card").background is GradientDrawable)
        assertEquals(Typeface.create(Typeface.SERIF, Typeface.BOLD), themedRow.findViewWithTag<TextView>("row-title").typeface)
        assertEquals(Typeface.SERIF, themedRow.findViewWithTag<TextView>("row-detail").typeface)
        assertEquals(Typeface.create(Typeface.SERIF, Typeface.BOLD), themedDecision0.typeface)
        assertEquals(Typeface.SERIF, view.findViewWithTag<TextView>("subtitle").typeface)
        assertEquals(0xFF16A34A.toInt(), themedDecision0.currentTextColor)
        assertEquals(0xFFDC2626.toInt(), themedDecision1.currentTextColor)

        // Pure font change at the same revision re-applies cleanly.
        view.render(themedActions, Typeface.MONOSPACE)
        view.layoutAt()
        val monoRow = view.list().visibleRowFor(0)!!
        assertEquals(Typeface.MONOSPACE, monoRow.findViewWithTag<TextView>("row-detail").typeface)

        // Traces mode also uses NativeCardStyle and theme font.
        val themedTraces = payload(
            mode = "traces",
            revision = 3,
            colors = themedColors,
            rows = traceRows(2),
        ) + ("cardStyle" to style)
        view.render(themedTraces, Typeface.SERIF)
        view.layoutAt()
        val traceRow = view.list().visibleRowFor(0)!!
        assertFalse(traceRow.findViewWithTag<View>("card").background is GradientDrawable)
        assertEquals(Typeface.create(Typeface.SERIF, Typeface.BOLD), traceRow.findViewWithTag<TextView>("copy").typeface)
        assertEquals(Typeface.create(Typeface.SERIF, Typeface.BOLD), traceRow.findViewWithTag<TextView>("save").typeface)

        // Error retry respects theme onAccent color.
        view.render(payload(status = "error", revision = 4, colors = themedColors) + ("cardStyle" to style), Typeface.SERIF)
        view.layoutAt()
        assertEquals(0xFF0A1F16.toInt(), view.findViewWithTag<TextView>("retry").currentTextColor)
        assertEquals(Typeface.create(Typeface.SERIF, Typeface.BOLD), view.findViewWithTag<TextView>("retry").typeface)

        // Clearing theme pack restores default GradientDrawable and Typeface.DEFAULT.
        val clearedActions = payload(mode = "actions", revision = 5, colors = darkColors, rows = actionRows(2))
        view.render(clearedActions)
        view.layoutAt()
        val restoredRow = view.list().visibleRowFor(0)!!
        assertTrue(restoredRow.findViewWithTag<View>("card").background is GradientDrawable)
        assertEquals(Typeface.DEFAULT_BOLD, restoredRow.findViewWithTag<TextView>("row-title").typeface)
        assertEquals(Typeface.DEFAULT, restoredRow.findViewWithTag<TextView>("row-detail").typeface)

        val parsed = PhoneRecordsLogic.parse(themedActions + ("onAccent" to 0x1_0000_0000L))
        assertEquals("bevel", parsed.cardStyle?.shape)
        assertNull(parsed.colors.onAccent)
        assertNull(PhoneRecordsLogic.parse(plainActions).cardStyle)
        view.dispose()
    }
}

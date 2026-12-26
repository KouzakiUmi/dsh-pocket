package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.pm.ApplicationInfo
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.test.InstrumentationTestCase
import android.text.Selection
import android.text.Spannable
import android.text.Spanned
import android.text.style.ClickableSpan
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.View

@Suppress("DEPRECATION")
class NativeMessageTableTest : InstrumentationTestCase() {

    private fun cell(
        text: String,
        spans: List<Map<String, Any?>> = emptyList(),
        links: List<Map<String, Int>> = emptyList(),
    ): Map<String, Any?> = mapOf(
        "text" to text,
        "spans" to spans,
        "links" to links,
    )

    private fun row(
        header: Boolean = false,
        fill: Long = if (header) 0xFFE5E7EBL else 0xFFFFFFFFL,
        cells: List<Map<String, Any?>>,
    ): Map<String, Any?> = mapOf(
        "header" to header,
        "fill" to fill,
        "cells" to cells,
    )

    private fun payload(
        revision: Int = 1,
        live: Boolean = false,
        tap: Boolean = false,
        grid: Long = 0xFFD1D5DBL,
        widths: List<Any> = listOf(100.0, 120.0, 80.0),
        aligns: List<Any> = listOf("left", "center", "right"),
        rows: List<Map<String, Any?>> = emptyList(),
    ): Map<String, Any?> = mapOf(
        "revision" to revision,
        "size" to 14.0,
        "lineHeight" to 1.4,
        "letterSpacing" to 0.0,
        "fg" to 0xFF111827L,
        "accent" to 0xFF2563EBL,
        "live" to live,
        "tap" to tap,
        "actions" to listOf("引用"),
        "grid" to grid,
        "widths" to widths,
        "aligns" to aligns,
        "rows" to rows,
    )

    private fun View.layoutAt(widthDp: Int = 240, heightDp: Int = 400) {
        val density = resources.displayMetrics.density
        measure(
            View.MeasureSpec.makeMeasureSpec((widthDp * density).toInt(), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec((heightDp * density).toInt(), View.MeasureSpec.EXACTLY),
        )
        layout(0, 0, measuredWidth, measuredHeight)
    }

    private fun lightContext(fontScale: Float = 1f, widthDp: Int = 240, rtl: Boolean = false): ContextThemeWrapper {
        val base = instrumentation.targetContext
        val config = Configuration(base.resources.configuration).apply {
            this.fontScale = fontScale
            this.screenWidthDp = widthDp
        }
        val wrapped = base.createConfigurationContext(config)
        return if (!rtl) {
            ContextThemeWrapper(wrapped, android.R.style.Theme_Light_NoTitleBar)
        } else {
            object : ContextThemeWrapper(wrapped, android.R.style.Theme_Light_NoTitleBar) {
                override fun getApplicationInfo() = ApplicationInfo(super.getApplicationInfo()).apply {
                    flags = flags or ApplicationInfo.FLAG_SUPPORTS_RTL
                }
            }
        }
    }

    fun testRenderGridHeaderAlignmentsScrollAndForwardedCallbacks() = runTestOnUiThread {
        val calls = mutableListOf<Pair<String, Map<String, Any>>>()
        val heights = mutableListOf<Double>()
        val table = NativeMessageTable(
            lightContext(),
            action = { method, args -> calls.add(method to args) },
            height = { heights.add(it) },
        )

        val rows = listOf(
            row(header = true, cells = listOf(cell("Name"), cell("Score"), cell("Link"))),
            row(
                header = false,
                cells = listOf(
                    cell("Alice"),
                    cell("95"),
                    cell("docs", links = listOf(mapOf("start" to 0, "end" to 4))),
                ),
            ),
        )
        table.render(payload(revision = 2, tap = true, rows = rows), Typeface.SERIF)
        table.layoutAt()

        assertEquals(Color.TRANSPARENT, (table.background as ColorDrawable).color)
        assertNotNull(table.scroll)
        assertTrue(heights.isNotEmpty())
        assertTrue(heights.last() > 0.0)

        val headerCell = table.rowHolders[0].cells[0].body.bodyText
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            assertTrue(headerCell.isAccessibilityHeading)
        }
        assertEquals(Gravity.LEFT or Gravity.CENTER_VERTICAL, headerCell.gravity)
        assertEquals(Gravity.CENTER, table.rowHolders[0].cells[1].body.bodyText.gravity)
        assertEquals(Gravity.RIGHT or Gravity.CENTER_VERTICAL, table.rowHolders[0].cells[2].body.bodyText.gravity)

        // Tap inside (1, 0) forwards row=1, column=0.
        table.rowHolders[1].cells[0].body.bodyText.performClick()
        assertEquals(
            listOf("tap" to mapOf("revision" to 2, "row" to 1, "column" to 0)),
            calls,
        )

        // Link inside (1, 2) forwards link {revision, index, row, column}.
        calls.clear()
        val linkText = table.rowHolders[1].cells[2].body.bodyText.text as Spanned
        val linkSpan = linkText.getSpans(0, linkText.length, ClickableSpan::class.java).single()
        linkSpan.onClick(table.rowHolders[1].cells[2].body.bodyText)
        assertEquals(
            listOf("link" to mapOf("revision" to 2, "index" to 0, "row" to 1, "column" to 2)),
            calls,
        )

        // Revision-only table refreshes keep cell spans and forward the new revision.
        calls.clear()
        table.render(payload(revision = 3, tap = true, rows = rows), Typeface.SERIF)
        linkSpan.onClick(table.rowHolders[1].cells[2].body.bodyText)
        assertEquals(
            listOf("link" to mapOf("revision" to 3, "index" to 0, "row" to 1, "column" to 2)),
            calls,
        )
        table.dispose()
    }

    fun testCellReusePreservesSelectionWhenAppendingRows() = runTestOnUiThread {
        val heights = mutableListOf<Double>()
        val table = NativeMessageTable(
            lightContext(),
            action = { _, _ -> },
            height = { heights.add(it) },
        )

        val baseRows = listOf(
            row(header = true, cells = listOf(cell("Col A"), cell("Col B"))),
            row(header = false, cells = listOf(cell("Hello world"), cell("Value 1"))),
        )
        table.render(
            payload(revision = 1, live = true, widths = listOf(120.0, 120.0), aligns = listOf("start", "start"), rows = baseRows),
        )
        table.layoutAt()
        val h1 = heights.last()

        val keptBody = table.rowHolders[1].cells[0].body
        Selection.setSelection(keptBody.bodyText.text as Spannable, 1, 5)

        val nextRows = baseRows + listOf(
            row(header = false, cells = listOf(cell("Row 2"), cell("Value 2"))),
        )
        table.render(
            payload(revision = 2, live = true, widths = listOf(120.0, 120.0), aligns = listOf("start", "start"), rows = nextRows),
        )
        table.layoutAt()

        assertSame(keptBody, table.rowHolders[1].cells[0].body)
        assertEquals(1, Selection.getSelectionStart(keptBody.bodyText.text))
        assertEquals(5, Selection.getSelectionEnd(keptBody.bodyText.text))
        assertTrue(heights.last() > h1)
        table.dispose()
    }

    fun testTableTransparentCellsAndSynchronizedBands() = runTestOnUiThread {
        val groups = NativeMessageTable.ScrollGroups()
        val blank = row(fill = 0L, cells = listOf(cell(""), cell(""), cell("")))
        fun band(id: Int): NativeMessageTable {
            val view = NativeMessageTable(lightContext(), { _, _ -> }, {})
            view.render(payload(rows = listOf(blank)) + ("group" to id), groups = groups)
            view.layoutAt(widthDp = 160)
            return view
        }
        val top = band(1)
        val other = band(2)
        val pixels = android.graphics.Bitmap.createBitmap(top.width, top.height, android.graphics.Bitmap.Config.ARGB_8888)
        top.draw(android.graphics.Canvas(pixels))
        val y = top.rowHolders.first().rowView.height / 2
        assertTrue(y > 0)
        assertEquals(Color.TRANSPARENT, pixels.getPixel(12, y))
        assertTrue(Color.alpha(pixels.getPixel(0, y)) > 0)
        pixels.recycle()

        top.scroll.scrollTo(40, 0)
        assertEquals(40, top.scroll.scrollX)
        val bottom = band(1)
        assertEquals(40, bottom.scroll.scrollX)
        bottom.scroll.scrollTo(18, 0)
        assertEquals(18, top.scroll.scrollX)
        assertEquals(0, other.scroll.scrollX)
        bottom.dispose()
        bottom.scroll.scrollTo(0, 0)
        assertEquals(18, top.scroll.scrollX)
        top.dispose()
        other.dispose()
    }

    fun testStaleRevisionDisposeRtlLargeFontAndInvalidModels() = runTestOnUiThread {
        val calls = mutableListOf<Pair<String, Map<String, Any>>>()
        val table = NativeMessageTable(
            lightContext(fontScale = 2.0f, widthDp = 240, rtl = true),
            action = { method, args -> calls.add(method to args) },
            height = {},
        )

        val invalid = listOf(
            payload(revision = 0),
            payload(widths = emptyList<Double>(), aligns = emptyList<String>()),
            payload(widths = listOf(0.5, 100.0), aligns = listOf("left", "left")),
            payload(widths = listOf(261.0), aligns = listOf("left")),
            payload(widths = listOf(100.0, 100.0), aligns = listOf("left")),
            payload(widths = listOf(100.0), aligns = listOf("justify")),
            payload(widths = listOf(100.0, 100.0), aligns = listOf("left", "right"), rows = listOf(row(cells = listOf(cell("only 1"))))),
        )
        for (bad in invalid) {
            try {
                table.render(bad)
                fail("Expected IllegalArgumentException for $bad")
            } catch (_: IllegalArgumentException) {
                // Expected.
            }
        }

        table.layoutDirection = View.LAYOUT_DIRECTION_RTL
        val rows = listOf(row(header = false, cells = listOf(cell("RTL cell"))))
        table.render(
            payload(revision = 3, tap = true, widths = listOf(140.0), aligns = listOf("start"), rows = rows),
        )
        table.layoutAt()

        // Lower revision render ignored.
        table.render(
            payload(revision = 2, widths = listOf(140.0), aligns = listOf("start"), rows = listOf(row(cells = listOf(cell("OLD"))))),
        )
        assertEquals("RTL cell", table.rowHolders[0].cells[0].body.bodyText.text.toString())

        val cellBody = table.rowHolders[0].cells[0].body.bodyText
        table.dispose()
        table.render(payload(revision = 4, widths = listOf(140.0), aligns = listOf("start"), rows = rows))
        cellBody.performClick()
        assertTrue(calls.isEmpty())
    }
}

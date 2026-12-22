package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.pm.ApplicationInfo
import android.content.res.Configuration
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.test.InstrumentationTestCase
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.ContextThemeWrapper
import android.view.View
import android.widget.Button
import android.widget.TextView

@Suppress("DEPRECATION")
class NativeChangeCardTest : InstrumentationTestCase() {

    private fun row(
        name: String,
        directory: String = "app/lib",
        created: Boolean = false,
        suffix: String? = if (created) " 新建" else null,
        icon: Int = if (created) 0xE201 else 0xE200,
        semantics: String = name,
        operation: String? = null,
        added: Int = 0,
        removed: Int = 0,
    ): Map<String, Any?> = mutableMapOf<String, Any?>(
        "name" to name,
        "directory" to directory,
        "created" to created,
        "icon" to icon,
        "semantics" to semantics,
        "added" to added,
        "removed" to removed,
    ).apply {
        if (suffix != null) this["suffix"] = suffix
        if (operation != null) this["operation"] = operation
    }

    private fun payload(
        revision: Int = 1,
        title: String = "改动了 3 个文件",
        icon: Int = 0xE100,
        footer: String = "查看改动",
        meta: String? = "还有 2 个文件",
        footerSemantics: String = "查看改动，还有 2 个文件",
        footerIcon: Int = 0xE101,
        added: Int? = null,
        removed: Int? = null,
        cardStyle: Map<String, Any>? = null,
        rows: List<Map<String, Any?>>,
    ): Map<String, Any?> = mutableMapOf<String, Any?>(
        "revision" to revision,
        "card" to 0xFFFFFFFFL,
        "fg" to 0xFF111827L,
        "muted" to 0xFF6B7280L,
        "accent" to 0xFF2563EBL,
        "success" to 0xFF16A34AL,
        "danger" to 0xFFDC2626L,
        "divider" to 0xFFD1D5DBL,
        "title" to title,
        "icon" to icon,
        "footer" to footer,
        "footerSemantics" to footerSemantics,
        "footerIcon" to footerIcon,
        "rows" to rows,
    ).apply {
        if (meta != null) this["meta"] = meta
        if (added != null) this["added"] = added
        if (removed != null) this["removed"] = removed
        if (cardStyle != null) this["cardStyle"] = cardStyle
    }

    private fun View.layoutAt(widthDp: Int = 360, heightDp: Int = 400) {
        val density = resources.displayMetrics.density
        measure(
            View.MeasureSpec.makeMeasureSpec((widthDp * density).toInt(), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec((heightDp * density).toInt(), View.MeasureSpec.EXACTLY),
        )
        layout(0, 0, measuredWidth, measuredHeight)
    }

    private fun lightContext(fontScale: Float = 1f, widthDp: Int = 360, rtl: Boolean = false): ContextThemeWrapper {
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

    fun testRenderStatsOperationsCardStyleFontsAndCallbacks() = runTestOnUiThread {
        val calls = mutableListOf<Pair<String, Map<String, Any>>>()
        val heights = mutableListOf<Double>()
        val card = NativeChangeCard(
            lightContext(),
            action = { method, args -> calls.add(method to args) },
            height = { heights.add(it) },
        )

        val bevel = mapOf(
            "shape" to "bevel",
            "radius" to 8.0,
            "stroke" to 0xFF55BB88L,
            "rim" to 0x66FFFFFFL,
            "width" to 1.0,
        )
        val rows = listOf(
            row("README.md", directory = "", created = true, added = 6, removed = 0),
            row("old.kt", directory = "native", added = 0, removed = 4),
            row("moved.kt", directory = "app", operation = "重命名", added = 1, removed = 1),
        )
        card.render(
            payload(revision = 2, added = 7, removed = 5, cardStyle = bevel, rows = rows),
            font = Typeface.SERIF,
            icons = Typeface.MONOSPACE,
        )
        card.layoutAt()

        assertTrue(heights.isNotEmpty())
        assertTrue(heights.last() > 0.0)
        assertFalse(card.background is GradientDrawable)
        assertEquals(Typeface.create(Typeface.SERIF, Typeface.BOLD), card.findViewWithTag<TextView>("change-title").typeface)
        assertEquals(Typeface.MONOSPACE, card.findViewWithTag<TextView>("change-header-icon").typeface)
        assertEquals("+7 \u22125", card.findViewWithTag<TextView>("change-summary").text.toString())

        assertEquals("+6", card.findViewWithTag<TextView>("change-row-stat:0").text.toString())
        assertEquals("\u22124", card.findViewWithTag<TextView>("change-row-stat:1").text.toString())
        assertEquals("重命名", card.findViewWithTag<TextView>("change-row-stat:2").text.toString())
        assertTrue(card.findViewWithTag<TextView>("change-row-name:0").text.toString().contains("新建"))

        // Row tap -> open, long press -> copy, footer tap -> open index 0.
        card.findViewWithTag<View>("change-row:1").performClick()
        assertTrue(card.findViewWithTag<View>("change-row:2").performLongClick())
        card.findViewWithTag<View>("change-footer").performClick()
        assertEquals(
            listOf(
                "open" to mapOf("revision" to 2, "index" to 1),
                "copy" to mapOf("revision" to 2, "index" to 2),
                "open" to mapOf("revision" to 2, "index" to 0),
            ),
            calls,
        )

        // Removing cardStyle restores GradientDrawable.
        card.render(payload(revision = 3, rows = rows))
        card.layoutAt()
        assertTrue(card.background is GradientDrawable)
        card.dispose()
    }

    fun testZeroDiffShowsPlusZeroAndOptionalHeaderSummaryOmitted() = runTestOnUiThread {
        val card = NativeChangeCard(lightContext(), action = { _, _ -> }, height = {})
        card.render(
            payload(
                revision = 1,
                title = "改动了 1 个文件",
                meta = null,
                rows = listOf(row("empty.txt", added = 0, removed = 0)),
            ),
        )
        card.layoutAt()

        assertNull(card.findViewWithTag<View>("change-summary"))
        assertNull(card.findViewWithTag<View>("change-footer-meta"))
        val stat = card.findViewWithTag<TextView>("change-row-stat:0")
        assertEquals("+0", stat.text.toString())
        val spans = (stat.text as Spanned).getSpans(0, stat.text.length, ForegroundColorSpan::class.java)
        assertEquals(1, spans.size)
        assertEquals(0xFF16A34A.toInt(), spans[0].foregroundColor)
        card.dispose()
    }

    fun testStaleRevisionDisposedAndInvalidModels() = runTestOnUiThread {
        val calls = mutableListOf<Pair<String, Map<String, Any>>>()
        val card = NativeChangeCard(
            lightContext(),
            action = { method, args -> calls.add(method to args) },
            height = {},
        )
        val oneRow = listOf(row("a.dart", added = 1, removed = 0))

        try {
            card.render(payload(revision = 0, rows = oneRow))
            fail("Expected IllegalArgumentException for revision=0")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }
        try {
            card.render(payload(revision = 1, rows = emptyList()))
            fail("Expected IllegalArgumentException for 0 rows")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }
        try {
            card.render(payload(revision = 1, rows = List(4) { row("f$it.dart") }))
            fail("Expected IllegalArgumentException for 4 rows")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }
        try {
            card.render(payload(revision = 1, icon = -1, rows = oneRow))
            fail("Expected IllegalArgumentException for invalid icon codePoint")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }
        try {
            card.render(payload(revision = 1, rows = listOf(row("a.dart", added = -1))))
            fail("Expected IllegalArgumentException for negative added count")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }

        card.render(payload(revision = 2, rows = oneRow))
        card.layoutAt()
        val staleRow = card.findViewWithTag<View>("change-row:0")!!
        val staleFooter = card.findViewWithTag<View>("change-footer")!!

        // Advancing revision blocks old captured row/footer callbacks.
        card.render(payload(revision = 3, rows = oneRow))
        staleRow.performClick()
        staleFooter.performClick()
        assertTrue(calls.isEmpty())

        // Stale lower revision render is ignored.
        card.render(payload(revision = 2, title = "OLD", rows = oneRow))
        assertEquals("改动了 3 个文件", card.findViewWithTag<TextView>("change-title").text.toString())

        card.layoutAt()
        val liveRow = card.findViewWithTag<View>("change-row:0")!!
        card.dispose()
        card.render(payload(revision = 4, rows = oneRow))
        liveRow.performClick()
        assertTrue(calls.isEmpty())
    }

    fun testRtlLargeFontNarrowScreenAndAccessibility() = runTestOnUiThread {
        val card = NativeChangeCard(
            lightContext(fontScale = 2.0f, widthDp = 320, rtl = true),
            action = { _, _ -> },
            height = {},
        )
        card.layoutDirection = View.LAYOUT_DIRECTION_RTL
        card.render(
            payload(
                revision = 1,
                footerSemantics = "查看全部改动，还有 2 个文件",
                rows = listOf(row("main.dart", semantics = "app/lib/main.dart，新增 3 行", added = 3)),
            ),
        )
        card.layoutAt(widthDp = 320, heightDp = 400)

        assertEquals(View.LAYOUT_DIRECTION_RTL, card.layoutDirection)
        val rowView = card.findViewWithTag<View>("change-row:0")
        val footerView = card.findViewWithTag<View>("change-footer")
        assertEquals(Button::class.java.name, rowView.createAccessibilityNodeInfo().className)
        assertEquals(Button::class.java.name, footerView.createAccessibilityNodeInfo().className)
        assertEquals("app/lib/main.dart，新增 3 行", rowView.contentDescription.toString())
        assertEquals("查看全部改动，还有 2 个文件", footerView.contentDescription.toString())
        val arrow = card.findViewWithTag<TextView>("change-footer-icon")
        assertEquals(-1f, arrow.scaleX)
        assertTrue(arrow.textSize <= arrow.width + 1f)
        card.layoutAt(widthDp = 190, heightDp = 450)
        assertTrue(card.findViewWithTag<TextView>("change-row-name:0").width > 0)
        assertTrue(card.findViewWithTag<TextView>("change-footer-label").width > 0)
        card.dispose()
    }
}

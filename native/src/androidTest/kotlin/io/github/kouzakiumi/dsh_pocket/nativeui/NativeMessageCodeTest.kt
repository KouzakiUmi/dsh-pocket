package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.pm.ApplicationInfo
import android.content.res.Configuration
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.test.InstrumentationTestCase
import android.text.Selection
import android.text.Spannable
import android.view.ContextThemeWrapper
import android.view.View
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.TextView

@Suppress("DEPRECATION")
class NativeMessageCodeTest : InstrumentationTestCase() {

    private fun payload(
        revision: Int = 1,
        text: String = "val x = 1",
        label: String = "kotlin",
        wrap: Boolean = false,
        copied: Boolean = false,
        mermaid: Boolean = false,
        header: Boolean? = null,
        previewLabel: String? = null,
        cardStyle: Map<String, Any>? = null,
        copyLabel: String = "复制",
        wrapLabel: String = "换行",
        copyIcon: Int = 0xE100,
        wrapIcon: Int = 0xE101,
        tap: Boolean = false,
    ): Map<String, Any?> = mutableMapOf<String, Any?>(
        "revision" to revision,
        "text" to text,
        "spans" to emptyList<Map<String, Any>>(),
        "fg" to 0xFF1F2937L,
        "accent" to 0xFF2563EBL,
        "size" to 13.0,
        "lineHeight" to 1.5,
        "letterSpacing" to 0.0,
        "live" to false,
        "tap" to tap,
        "actions" to listOf("引用"),
        "label" to label,
        "muted" to 0xFF6B7280L,
        "headerFill" to 0xFFE5E7EBL,
        "card" to 0xFFF3F4F6L,
        "wrap" to wrap,
        "copied" to copied,
        "copyLabel" to copyLabel,
        "wrapLabel" to wrapLabel,
        "copyIcon" to copyIcon,
        "wrapIcon" to wrapIcon,
        "mermaid" to mermaid,
    ).apply {
        if (previewLabel != null) this["previewLabel"] = previewLabel
        if (header != null) this["header"] = header
        if (cardStyle != null) this["cardStyle"] = cardStyle
    }

    private fun View.layoutAt(widthDp: Int = 320, heightDp: Int = 400) {
        val density = resources.displayMetrics.density
        measure(
            View.MeasureSpec.makeMeasureSpec((widthDp * density).toInt(), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec((heightDp * density).toInt(), View.MeasureSpec.EXACTLY),
        )
        layout(0, 0, measuredWidth, measuredHeight)
    }

    private fun lightContext(fontScale: Float = 1f, widthDp: Int = 320, rtl: Boolean = false): ContextThemeWrapper {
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

    fun testCodeCopyTouchCancellationAndRefresh() {
        val calls = mutableListOf<Pair<String, Map<String, Any>>>()
        lateinit var view: NativeMessageCode
        lateinit var copy: View
        runTestOnUiThread {
            view = NativeMessageCode(lightContext(), { name, data -> calls.add(name to data) }, {})
            view.render(payload())
            copy = view.findViewWithTag("code-copy")
        }
        try {
            checkMessageTouch(view, copy, calls, "copy") { view.render(payload(revision = it, text = "new")) }
        } finally {
            runTestOnUiThread { view.dispose() }
        }
    }

    fun testHeaderThemeCallbacksMermaidAndCopyWrapStates() = runTestOnUiThread {
        val calls = mutableListOf<Pair<String, Map<String, Any>>>()
        val heights = mutableListOf<Double>()
        val view = NativeMessageCode(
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
        view.render(
            payload(
                revision = 2,
                label = "mermaid",
                previewLabel = "预览",
                mermaid = true,
                copied = true,
                cardStyle = bevel,
            ),
            font = Typeface.MONOSPACE,
            icons = Typeface.SERIF,
        )
        view.layoutAt()

        assertTrue(heights.isNotEmpty())
        assertTrue(heights.last() > 0.0)
        assertFalse(view.background is GradientDrawable)
        assertEquals("mermaid", view.findViewWithTag<TextView>("code-label").text.toString())
        assertEquals(View.VISIBLE, view.findViewWithTag<View>("code-preview").visibility)
        assertEquals(Typeface.MONOSPACE, view.findViewWithTag<TextView>("code-label").typeface)
        assertEquals(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD), view.findViewWithTag<TextView>("code-preview").typeface)
        assertEquals(View.GONE, view.findViewWithTag<View>("code-wrap").visibility)
        assertEquals(0xFF2563EB.toInt(), view.findViewWithTag<TextView>("code-copy").currentTextColor)
        assertEquals(Typeface.SERIF, view.findViewWithTag<TextView>("code-copy").typeface)

        view.findViewWithTag<View>("code-preview").performClick()
        view.findViewWithTag<View>("code-copy").performClick()
        view.findViewWithTag<View>("code-wrap").performClick()
        assertEquals(
            listOf(
                "preview" to mapOf("revision" to 2),
                "copy" to mapOf("revision" to 2),
            ),
            calls,
        )

        // Non-mermaid without preview shows wrap button and restores GradientDrawable when cardStyle cleared.
        calls.clear()
        view.render(payload(revision = 3, label = "dart", mermaid = false, wrap = true, previewLabel = null))
        view.layoutAt()
        assertTrue(view.background is GradientDrawable)
        assertEquals(View.GONE, view.findViewWithTag<View>("code-preview").visibility)
        val wrapBtn = view.findViewWithTag<TextView>("code-wrap")
        assertEquals(View.VISIBLE, wrapBtn.visibility)
        assertTrue(wrapBtn.isSelected)
        assertEquals(0xFF2563EB.toInt(), wrapBtn.currentTextColor)
        wrapBtn.performClick()
        assertEquals(listOf("wrap" to mapOf("revision" to 3)), calls)
        view.dispose()
    }

    fun testHorizontalScrollWrapTogglePreservesSelectionAndHeaderFalse() = runTestOnUiThread {
        val heights = mutableListOf<Double>()
        val view = NativeMessageCode(
            lightContext(),
            action = { _, _ -> },
            height = { heights.add(it) },
        )
        val longLine = "val message = \"${"long_identifier_".repeat(12)}\""

        // wrap=false uses HorizontalScrollView.
        view.render(payload(revision = 1, text = longLine, wrap = false, header = true))
        view.layoutAt(widthDp = 220, heightDp = 400)
        assertTrue(view.body.parent is HorizontalScrollView)
        val unwrappedHeight = heights.last()

        // Active selection survives toggling wrap=true, and height grows as line wraps.
        Selection.setSelection(view.body.bodyText.text as Spannable, 4, 11)
        val bodyRef = view.body
        view.render(payload(revision = 2, text = longLine, wrap = true, header = true))
        view.layoutAt(widthDp = 220, heightDp = 400)
        assertSame(bodyRef, view.body)
        assertFalse(view.body.parent is HorizontalScrollView)
        assertEquals(4, Selection.getSelectionStart(view.body.bodyText.text))
        assertEquals(11, Selection.getSelectionEnd(view.body.bodyText.text))
        val wrappedHeight = heights.last()
        assertTrue(wrappedHeight > unwrappedHeight)

        // header=false hides the header bar and reduces total natural height.
        view.render(payload(revision = 3, text = longLine, wrap = true, header = false))
        view.layoutAt(widthDp = 220, heightDp = 400)
        assertEquals(View.GONE, view.findViewWithTag<View>("code-header").visibility)
        assertTrue(heights.last() < wrappedHeight)
        view.dispose()
    }

    fun testCodeStaleRevisionDisposedAndInvalidModels() = runTestOnUiThread {
        val calls = mutableListOf<Pair<String, Map<String, Any>>>()
        val view = NativeMessageCode(
            lightContext(),
            action = { method, args -> calls.add(method to args) },
            height = {},
        )

        val invalid = listOf(
            payload(revision = 0),
            payload(revision = 1, copyLabel = "   "),
            payload(revision = 1, wrapLabel = ""),
            payload(revision = 1, copyIcon = -1),
            payload(revision = 1, wrapIcon = -1),
        )
        for (bad in invalid) {
            try {
                view.render(bad)
                fail("Expected IllegalArgumentException for $bad")
            } catch (_: IllegalArgumentException) {
                // Expected.
            }
        }

        view.render(payload(revision = 5, label = "python"))
        view.render(payload(revision = 4, label = "stale"))
        assertEquals("python", view.findViewWithTag<TextView>("code-label").text.toString())

        val copyBtn = view.findViewWithTag<View>("code-copy")
        view.dispose()
        view.render(payload(revision = 6, label = "after"))
        copyBtn.performClick()
        assertTrue(calls.isEmpty())
    }

    fun testRevisionOnlyRefreshKeepsDrawableAndUsesCurrentActionRevision() = runTestOnUiThread {
        val calls = mutableListOf<Pair<String, Map<String, Any>>>()
        val heights = mutableListOf<Double>()
        val view = NativeMessageCode(
            lightContext(),
            action = { method, args -> calls.add(method to args) },
            height = { heights.add(it) },
        )
        view.render(payload(revision = 1, tap = true))
        view.layoutAt()
        val background = view.background
        val heightCount = heights.size

        view.render(payload(revision = 2, tap = true))
        assertSame(background, view.background)
        assertEquals(heightCount, heights.size)
        view.findViewWithTag<View>("code-copy").performClick()
        view.body.bodyText.performClick()
        assertEquals(
            listOf(
                "copy" to mapOf("revision" to 2),
                "tap" to mapOf("revision" to 2),
            ),
            calls,
        )
        view.dispose()
    }

    fun testRtlNarrowScreenLargeFontAndAccessibility() = runTestOnUiThread {
        val view = NativeMessageCode(
            lightContext(fontScale = 2.0f, widthDp = 280, rtl = true),
            action = { _, _ -> },
            height = {},
        )
        view.layoutDirection = View.LAYOUT_DIRECTION_RTL
        view.render(payload(revision = 1, label = "typescript", previewLabel = "预览"))
        view.layoutAt(widthDp = 280, heightDp = 400)

        assertEquals(View.LAYOUT_DIRECTION_RTL, view.layoutDirection)
        assertEquals(Button::class.java.name, view.findViewWithTag<View>("code-copy").createAccessibilityNodeInfo().className)
        assertEquals(Button::class.java.name, view.findViewWithTag<View>("code-wrap").createAccessibilityNodeInfo().className)
        assertEquals(Button::class.java.name, view.findViewWithTag<View>("code-preview").createAccessibilityNodeInfo().className)
        assertEquals("复制", view.findViewWithTag<View>("code-copy").contentDescription.toString())
        view.dispose()
    }
}

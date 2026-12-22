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
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import android.text.style.UnderlineSpan
import android.view.ActionMode
import android.view.ContextThemeWrapper
import android.view.Menu
import android.view.MenuInflater
import android.view.View
import android.widget.Button
import android.widget.PopupMenu
import android.widget.TextView

@Suppress("DEPRECATION")
class NativeMessageSelectionTest : InstrumentationTestCase() {

    private fun payload(
        revision: Int = 1,
        title: String = "选择文字",
        text: String = "Hello world\n\nSecond paragraph",
        size: Double = 15.0,
        closeIcon: Int = 0xE100,
        quoteLabel: String? = "引用",
        cardStyle: Map<String, Any>? = null,
        spans: List<Map<String, Any?>> = emptyList(),
    ): Map<String, Any?> = mutableMapOf<String, Any?>(
        "revision" to revision,
        "title" to title,
        "closeLabel" to "关闭",
        "copyAllLabel" to "复制全部",
        "text" to text,
        "closeIcon" to closeIcon,
        "size" to size,
        "fg" to 0xFF111827L,
        "muted" to 0xFF6B7280L,
        "accent" to 0xFF2563EBL,
        "card" to 0xFFFFFFFFL,
        "spans" to spans,
    ).apply {
        if (quoteLabel != null) this["quoteLabel"] = quoteLabel
        if (cardStyle != null) this["cardStyle"] = cardStyle
    }

    private fun View.layoutAt(widthDp: Int = 360, heightDp: Int = 640) {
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

    private class FakeActionMode(private val menu: Menu) : ActionMode() {
        var finished = false
        override fun setTitle(title: CharSequence?) = Unit
        override fun setTitle(resId: Int) = Unit
        override fun setSubtitle(subtitle: CharSequence?) = Unit
        override fun setSubtitle(resId: Int) = Unit
        override fun setCustomView(view: View?) = Unit
        override fun invalidate() = Unit
        override fun finish() { finished = true }
        override fun getMenu(): Menu = menu
        override fun getTitle(): CharSequence? = null
        override fun getSubtitle(): CharSequence? = null
        override fun getCustomView(): View? = null
        override fun getMenuInflater(): MenuInflater = throw UnsupportedOperationException()
    }

    fun testOverlappingSpansCopyAllCloseAndSelectionPreserved() = runTestOnUiThread {
        val calls = mutableListOf<Pair<String, Map<String, Any>>>()
        val view = NativeMessageSelection(lightContext()) { method, args -> calls.add(method to args) }
        val spans = listOf(
            mapOf(
                "start" to 0,
                "end" to 11,
                "color" to 0xFFDC2626L,
                "bold" to true,
                "underline" to true,
                "scale" to 1.2,
            ),
            mapOf(
                "start" to 6,
                "end" to 15,
                "bg" to 0x332563EBL,
                "italic" to true,
                "mono" to true,
                "strike" to true,
            ),
        )
        view.render(payload(revision = 1, spans = spans), font = Typeface.SERIF, icons = Typeface.MONOSPACE)
        view.layoutAt()

        assertEquals(Color.TRANSPARENT, (view.background as ColorDrawable).color)
        assertTrue(view.bodyText.isTextSelectable)
        assertEquals(Typeface.SERIF, view.bodyText.typeface)
        assertEquals(Typeface.MONOSPACE, view.findViewWithTag<TextView>("selection-close").typeface)

        val spanned = view.bodyText.text as Spanned
        assertEquals(1, spanned.getSpans(0, 11, ForegroundColorSpan::class.java).size)
        assertEquals(1, spanned.getSpans(0, 11, UnderlineSpan::class.java).size)
        assertEquals(1, spanned.getSpans(0, 11, RelativeSizeSpan::class.java).size)
        assertEquals(1, spanned.getSpans(6, 15, BackgroundColorSpan::class.java).size)
        assertEquals(1, spanned.getSpans(6, 15, TypefaceSpan::class.java).size)
        assertEquals(1, spanned.getSpans(6, 15, StrikethroughSpan::class.java).size)
        assertEquals(2, spanned.getSpans(6, 11, StyleSpan::class.java).size)

        view.findViewWithTag<View>("selection-copy-all").performClick()
        view.findViewWithTag<View>("selection-close").performClick()
        assertEquals(
            listOf(
                "copyAll" to mapOf("revision" to 1),
                "close" to mapOf("revision" to 1),
            ),
            calls,
        )

        // Selection is preserved across a re-render with identical content.
        Selection.setSelection(view.bodyText.text as Spannable, 2, 9)
        calls.clear()
        view.render(payload(revision = 2, spans = spans), font = Typeface.SERIF, icons = Typeface.MONOSPACE)
        assertEquals(2, Selection.getSelectionStart(view.bodyText.text))
        assertEquals(9, Selection.getSelectionEnd(view.bodyText.text))
        view.findViewWithTag<View>("selection-close").performClick()
        assertEquals(listOf("close" to mapOf("revision" to 2)), calls)
        view.dispose()
    }

    fun testQuoteMenuVisibilityNormalizationAndWithoutQuoteLabel() = runTestOnUiThread {
        val calls = mutableListOf<Pair<String, Map<String, Any>>>()
        val ctx = lightContext()
        val view = NativeMessageSelection(ctx) { method, args -> calls.add(method to args) }
        val callback = view.bodyText.customSelectionActionModeCallback!!
        val menu = PopupMenu(ctx, view).menu

        view.render(payload(revision = 3, text = "Hello   world", quoteLabel = "引用"))
        view.layoutAt()

        // Collapsed or whitespace-only selection hides Quote item.
        Selection.setSelection(view.bodyText.text as Spannable, 5, 8)
        val wsMode = FakeActionMode(menu)
        callback.onCreateActionMode(wsMode, menu)
        callback.onPrepareActionMode(wsMode, menu)
        assertNull(menu.findItem(NativeMessageSelection.QUOTE_MENU_ID))

        // Reversed selection normalizes to (start=0, end=5) and emits quote.
        Selection.setSelection(view.bodyText.text as Spannable, 5, 0)
        val validMode = FakeActionMode(menu)
        callback.onPrepareActionMode(validMode, menu)
        val quoteItem = menu.findItem(NativeMessageSelection.QUOTE_MENU_ID)!!
        assertEquals("引用", quoteItem.title.toString())
        assertTrue(callback.onActionItemClicked(validMode, quoteItem))
        assertTrue(validMode.finished)
        assertEquals(listOf("quote" to mapOf("revision" to 3, "start" to 0, "end" to 5)), calls)

        // A half-selected emoji is not a valid quote.
        view.render(payload(revision = 4, text = "🙂 abc", quoteLabel = "引用"))
        Selection.setSelection(view.bodyText.text as Spannable, 1, 3)
        callback.onPrepareActionMode(validMode, menu)
        assertNull(menu.findItem(NativeMessageSelection.QUOTE_MENU_ID))

        // Without quoteLabel, Quote menu item is removed.
        calls.clear()
        view.render(payload(revision = 5, text = "Hello   world", quoteLabel = null))
        Selection.setSelection(view.bodyText.text as Spannable, 0, 5)
        val noQuoteMode = FakeActionMode(menu)
        callback.onPrepareActionMode(noQuoteMode, menu)
        assertNull(menu.findItem(NativeMessageSelection.QUOTE_MENU_ID))
        assertTrue(calls.isEmpty())
        view.dispose()
    }

    fun testStaleRevisionDisposeAndInvalidModels() = runTestOnUiThread {
        val calls = mutableListOf<Pair<String, Map<String, Any>>>()
        val view = NativeMessageSelection(lightContext()) { method, args -> calls.add(method to args) }

        try {
            view.render(payload(revision = 0))
            fail("Expected IllegalArgumentException for revision=0")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }
        try {
            view.render(payload(revision = 1, size = 0.0))
            fail("Expected IllegalArgumentException for size=0")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }
        try {
            view.render(payload(revision = 1, text = "abc", spans = listOf(mapOf("start" to 0, "end" to 5))))
            fail("Expected IllegalArgumentException for out-of-range span")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }
        try {
            view.render(payload(revision = 1, text = "abc", spans = listOf(mapOf("start" to 0, "end" to 2, "scale" to -1.0))))
            fail("Expected IllegalArgumentException for invalid scale")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }

        view.render(payload(revision = 5, title = "Current"))
        view.render(payload(revision = 4, title = "Stale"))
        assertEquals("Current", view.findViewWithTag<TextView>("selection-title").text.toString())

        val closeBtn = view.findViewWithTag<View>("selection-close")
        view.dispose()
        view.render(payload(revision = 6, title = "AfterDispose"))
        closeBtn.performClick()
        assertTrue(calls.isEmpty())
    }

    fun testMessageSelectionRtlLargeFontNarrowScreenAndAccessibility() = runTestOnUiThread {
        val view = NativeMessageSelection(lightContext(fontScale = 2.0f, widthDp = 320, rtl = true)) { _, _ -> }
        view.layoutDirection = View.LAYOUT_DIRECTION_RTL
        view.render(payload(revision = 1, title = "选择消息文字内容"))
        view.layoutAt(widthDp = 320, heightDp = 640)

        assertEquals(View.LAYOUT_DIRECTION_RTL, view.layoutDirection)
        assertEquals(Button::class.java.name, view.findViewWithTag<View>("selection-close").createAccessibilityNodeInfo().className)
        assertEquals(Button::class.java.name, view.findViewWithTag<View>("selection-copy-all").createAccessibilityNodeInfo().className)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            assertTrue(view.findViewWithTag<View>("selection-title").createAccessibilityNodeInfo().isHeading)
        }
        view.dispose()
    }
}

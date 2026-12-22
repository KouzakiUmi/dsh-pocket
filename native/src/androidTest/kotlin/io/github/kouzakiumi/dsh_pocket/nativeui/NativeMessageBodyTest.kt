package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.pm.ApplicationInfo
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.test.InstrumentationTestCase
import android.text.Selection
import android.text.Spannable
import android.view.ActionMode
import android.view.ContextThemeWrapper
import android.view.Menu
import android.view.MenuInflater
import android.view.View
import android.widget.PopupMenu

@Suppress("DEPRECATION")
class NativeMessageBodyTest : InstrumentationTestCase() {

    private fun payload(
        revision: Int = 1,
        text: String = "Hello world",
        spans: List<Map<String, Any?>> = emptyList(),
        size: Double = 16.0,
        lineHeight: Double = 1.5,
        letterSpacing: Double = 0.0,
        live: Boolean = false,
        tap: Boolean = false,
        actions: List<Any> = listOf("引用", "翻译"),
    ): Map<String, Any?> = mapOf(
        "revision" to revision,
        "text" to text,
        "spans" to spans,
        "fg" to 0xFF111827L,
        "accent" to 0xFF2563EBL,
        "size" to size,
        "lineHeight" to lineHeight,
        "letterSpacing" to letterSpacing,
        "live" to live,
        "tap" to tap,
        "actions" to actions,
    )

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

    fun testRenderMetricsSelectionActionsAndSurrogateGuard() = runTestOnUiThread {
        val calls = mutableListOf<Pair<String, Map<String, Any>>>()
        val heights = mutableListOf<Double>()
        val ctx = lightContext()
        val view = NativeMessageBody(
            ctx,
            action = { method, args -> calls.add(method to args) },
            height = { heights.add(it) },
        )
        // "😀" occupies UTF-16 indices [3, 5).
        val text = "Hi 😀 world   "
        view.render(
            payload(revision = 1, text = text, size = 16.0, lineHeight = 1.5, letterSpacing = 0.8),
            font = Typeface.SERIF,
        )
        view.layoutAt()

        assertEquals(Color.TRANSPARENT, (view.background as ColorDrawable).color)
        assertTrue(view.bodyText.isTextSelectable)
        assertEquals(Typeface.SERIF, view.bodyText.typeface)
        assertEquals(0.05f, view.bodyText.letterSpacing, 0.001f)
        assertTrue(heights.isNotEmpty())
        assertTrue(heights.last() > 0.0)

        val callback = view.bodyText.customSelectionActionModeCallback!!
        val menu = PopupMenu(ctx, view).menu
        val mode = FakeActionMode(menu)

        // Selection active transition emits once.
        calls.clear()
        Selection.setSelection(view.bodyText.text as Spannable, 6, 11)
        Selection.setSelection(view.bodyText.text as Spannable, 0, 2)
        assertEquals(listOf("selection" to mapOf("revision" to 1, "active" to true)), calls)

        // Custom actions shown in Dart order; clicking emits {revision, index, start, end} with no text field.
        calls.clear()
        callback.onCreateActionMode(mode, menu)
        callback.onPrepareActionMode(mode, menu)
        val first = menu.findItem(NativeMessageBody.ACTION_ID_BASE)!!
        val second = menu.findItem(NativeMessageBody.ACTION_ID_BASE + 1)!!
        assertEquals("引用", first.title.toString())
        assertEquals("翻译", second.title.toString())
        assertTrue(callback.onActionItemClicked(mode, second))
        assertTrue(mode.finished)
        assertEquals(
            listOf("select" to mapOf("revision" to 1, "index" to 1, "start" to 0, "end" to 2)),
            calls,
        )

        // Whitespace-only selection hides custom items.
        calls.clear()
        Selection.setSelection(view.bodyText.text as Spannable, 11, 14)
        callback.onPrepareActionMode(mode, menu)
        assertNull(menu.findItem(NativeMessageBody.ACTION_ID_BASE))
        assertTrue(calls.isEmpty())

        // Surrogate-pair-splitting selection hides custom items.
        Selection.setSelection(view.bodyText.text as Spannable, 0, 4)
        callback.onPrepareActionMode(mode, menu)
        assertNull(menu.findItem(NativeMessageBody.ACTION_ID_BASE))

        // Collapsing selection emits active = false.
        calls.clear()
        Selection.setSelection(view.bodyText.text as Spannable, 0, 0)
        assertEquals(listOf("selection" to mapOf("revision" to 1, "active" to false)), calls)
        view.dispose()
    }

    fun testLiveAppendPreservesSelectionAndUpdatesHeight() = runTestOnUiThread {
        val calls = mutableListOf<Pair<String, Map<String, Any>>>()
        val heights = mutableListOf<Double>()
        val view = NativeMessageBody(
            lightContext(),
            action = { method, args -> calls.add(method to args) },
            height = { heights.add(it) },
        )

        view.render(payload(revision = 1, text = "Hello world", live = true))
        view.layoutAt(widthDp = 240, heightDp = 400)
        val initialHeight = heights.last()

        Selection.setSelection(view.bodyText.text as Spannable, 2, 7)
        calls.clear()

        val longer = "Hello world" + " streaming words".repeat(12)
        view.render(payload(revision = 2, text = longer, live = true))
        view.layoutAt(widthDp = 240, heightDp = 400)

        assertEquals(2, Selection.getSelectionStart(view.bodyText.text))
        assertEquals(7, Selection.getSelectionEnd(view.bodyText.text))
        assertTrue(calls.none { it.first == "selection" })
        assertTrue(heights.last() > initialHeight)
        view.dispose()
    }

    fun testWidthChangeTapGuardStaleRevisionDisposeAndInvalidModels() = runTestOnUiThread {
        val calls = mutableListOf<Pair<String, Map<String, Any>>>()
        val heights = mutableListOf<Double>()
        val view = NativeMessageBody(
            lightContext(rtl = true),
            action = { method, args -> calls.add(method to args) },
            height = { heights.add(it) },
        )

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
            view.render(payload(revision = 1, lineHeight = 0.0))
            fail("Expected IllegalArgumentException for lineHeight=0")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }
        try {
            view.render(payload(revision = 1, letterSpacing = Double.NaN))
            fail("Expected IllegalArgumentException for NaN letterSpacing")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }
        try {
            view.render(payload(revision = 1, actions = listOf("   ")))
            fail("Expected IllegalArgumentException for blank action")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }

        val longText = "One two three four five six seven eight nine ten eleven twelve"
        view.layoutDirection = View.LAYOUT_DIRECTION_RTL
        view.render(payload(revision = 2, text = longText, tap = true))
        view.layoutAt(widthDp = 360, heightDp = 400)
        val countAtWide = heights.size

        // Narrower width re-measures and reports updated height.
        view.layoutAt(widthDp = 160, heightDp = 400)
        assertTrue(heights.size > countAtWide)

        // Tap without selection emits tap {revision}; tap with active selection suppresses it.
        calls.clear()
        view.bodyText.performClick()
        assertEquals(listOf("tap" to mapOf("revision" to 2)), calls)

        calls.clear()
        Selection.setSelection(view.bodyText.text as Spannable, 0, 3)
        calls.clear()
        view.bodyText.performClick()
        assertTrue(calls.isEmpty())

        // Stale lower revision ignored.
        view.render(payload(revision = 1, text = "OLD"))
        assertEquals(longText, view.bodyText.text.toString())

        view.dispose()
        calls.clear()
        view.render(payload(revision = 3, text = "AFTER", tap = true))
        view.bodyText.performClick()
        assertTrue(calls.isEmpty())
    }
}

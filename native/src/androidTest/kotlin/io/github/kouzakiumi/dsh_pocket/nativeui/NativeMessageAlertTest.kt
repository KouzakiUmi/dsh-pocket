package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.pm.ApplicationInfo
import android.content.res.Configuration
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.test.InstrumentationTestCase
import android.text.Spanned
import android.text.style.ClickableSpan
import android.view.ContextThemeWrapper
import android.view.View
import android.widget.TextView

@Suppress("DEPRECATION")
class NativeMessageAlertTest : InstrumentationTestCase() {

    private fun payload(
        revision: Int = 1,
        text: String = "正文",
        title: String = "注意",
        icon: Int = 0xE123,
        tone: Long = 0xFF2563EBL,
        fill: Long = 0xFFEFF6FFL,
        header: Boolean = true,
        tap: Boolean = true,
        cardStyle: Map<String, Any>? = null,
    ): Map<String, Any?> = mutableMapOf<String, Any?>(
        "revision" to revision,
        "text" to text,
        "spans" to emptyList<Map<String, Any>>(),
        "fg" to 0xFF111827L,
        "accent" to 0xFF2563EBL,
        "size" to 16.0,
        "lineHeight" to 1.5,
        "letterSpacing" to 0.0,
        "live" to false,
        "tap" to tap,
        "actions" to listOf("引用"),
        "title" to title,
        "icon" to icon,
        "tone" to tone,
        "fill" to fill,
        "header" to header,
        "links" to if (text.length < 2) emptyList() else listOf(mapOf("start" to 0, "end" to 2)),
    ).apply {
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

    private fun lightContext(rtl: Boolean = false): ContextThemeWrapper {
        val base = instrumentation.targetContext
        val wrapped = base.createConfigurationContext(Configuration(base.resources.configuration))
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

    fun testHeaderBodyEventsHeightThemeAndDispose() = runTestOnUiThread {
        val calls = mutableListOf<Pair<String, Map<String, Any>>>()
        val heights = mutableListOf<Double>()
        val view = NativeMessageAlert(lightContext(), action = { method, args -> calls.add(method to args) }, height = { heights.add(it) })
        val bevel = mapOf(
            "shape" to "bevel",
            "radius" to 8.0,
            "stroke" to 0xFF55BB88L,
            "rim" to 0x66FFFFFFL,
            "width" to 1.0,
        )
        view.render(payload(revision = 2, cardStyle = bevel), font = Typeface.SERIF, icons = Typeface.MONOSPACE)
        view.layoutAt()

        assertEquals("注意", view.findViewWithTag<TextView>("alert-title").text.toString())
        assertEquals(0xFF2563EB.toInt(), view.findViewWithTag<TextView>("alert-title").currentTextColor)
        assertEquals(Typeface.create(Typeface.SERIF, Typeface.BOLD), view.findViewWithTag<TextView>("alert-title").typeface)
        assertEquals(String(Character.toChars(0xE123)), view.findViewWithTag<TextView>("alert-icon").text.toString())
        assertEquals(Typeface.MONOSPACE, view.findViewWithTag<TextView>("alert-icon").typeface)
        assertFalse(view.background is GradientDrawable)
        val bitmap = android.graphics.Bitmap.createBitmap(view.width, view.height, android.graphics.Bitmap.Config.ARGB_8888)
        view.draw(android.graphics.Canvas(bitmap))
        assertEquals(0xFFEFF6FF.toInt(), bitmap.getPixel(view.width / 2, view.height / 2))
        assertEquals(0xFF2563EB.toInt(), bitmap.getPixel(1, view.height / 2))
        bitmap.recycle()
        assertEquals(View.VISIBLE, view.findViewWithTag<View>("alert-header").visibility)
        assertEquals(View.VISIBLE, view.findViewWithTag<View>("alert-body-host").visibility)
        assertTrue(heights.isNotEmpty())

        view.body.bodyText.performClick()
        assertEquals(listOf("tap" to mapOf("revision" to 2)), calls)
        val links = (view.body.bodyText.text as Spanned).getSpans(0, 2, ClickableSpan::class.java)
        links.single().onClick(view.body.bodyText)
        assertEquals("link", calls.last().first)
        assertEquals(mapOf("revision" to 2, "index" to 0), calls.last().second)

        val before = heights.last()
        view.render(payload(revision = 3, header = false))
        view.layoutAt()
        assertEquals(View.GONE, view.findViewWithTag<View>("alert-header").visibility)
        assertTrue(heights.last() < before)

        view.render(payload(revision = 4, text = "", title = "只有标题"))
        view.layoutAt()
        assertEquals(View.GONE, view.findViewWithTag<View>("alert-body-host").visibility)
        assertEquals("只有标题", view.findViewWithTag<TextView>("alert-title").text.toString())
        assertTrue(view.findViewWithTag<View>("alert-header").visibility == View.VISIBLE)
        assertTrue(view.background is GradientDrawable)

        view.render(payload(revision = 1, title = "旧标题"))
        assertEquals("只有标题", view.findViewWithTag<TextView>("alert-title").text.toString())
        view.dispose()
        view.render(payload(revision = 5, title = "释放后"))
        assertTrue(calls.size == 2)
    }

    fun testRtlAndInvalidModels() = runTestOnUiThread {
        val view = NativeMessageAlert(lightContext(rtl = true), action = { _, _ -> }, height = {})
        view.layoutDirection = View.LAYOUT_DIRECTION_RTL
        view.render(payload(revision = 1))
        view.layoutAt()
        val icon = view.findViewWithTag<TextView>("alert-icon")
        val title = view.findViewWithTag<TextView>("alert-title")
        assertTrue(icon.left > title.left)

        val invalid = listOf(
            payload(revision = 0),
            payload(icon = -1),
        )
        for (bad in invalid) {
            try {
                view.render(bad)
                fail("Expected IllegalArgumentException for $bad")
            } catch (_: IllegalArgumentException) {
                // Expected.
            }
        }
        val missingTone = payload().toMutableMap().apply { remove("tone") }
        try {
            view.render(missingTone)
            fail("Expected IllegalArgumentException for missing tone")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }
        view.dispose()
    }
}

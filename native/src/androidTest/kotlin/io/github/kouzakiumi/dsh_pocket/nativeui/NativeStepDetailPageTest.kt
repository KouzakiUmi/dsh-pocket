package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.pm.ApplicationInfo
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.test.InstrumentationTestCase
import android.text.Selection
import android.text.Spannable
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.ContextThemeWrapper
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

@Suppress("DEPRECATION")
class NativeStepDetailPageTest : InstrumentationTestCase() {

    private val defaultAnsi16: List<Long> = List(16) { i ->
        when (i) {
            1 -> 0xFFDC2626L
            2 -> 0xFF16A34AL
            4 -> 0xFF2563EBL
            else -> 0xFF374151L
        }
    }

    private fun basePayload(
        revision: Int = 1,
        title: String = "终端",
        subtitle: String? = null,
        subtitleMono: Boolean = false,
        missing: String? = null,
        cardStyle: Map<String, Any>? = null,
        ansi16: List<Any> = defaultAnsi16,
        sections: List<Map<String, Any?>> = emptyList(),
    ): Map<String, Any?> = mutableMapOf<String, Any?>(
        "revision" to revision,
        "title" to title,
        "backLabel" to "返回",
        "backIcon" to 0xE100,
        "copyIcon" to 0xE101,
        "nextIcon" to 0xE102,
        "fg" to 0xFF111827L,
        "muted" to 0xFF6B7280L,
        "accent" to 0xFF2563EBL,
        "card" to 0xFFFFFFFFL,
        "divider" to 0xFFD1D5DBL,
        "wellBg" to 0xFFF3F4F6L,
        "wellFg" to 0xFF1F2937L,
        "wellBorder" to 0xFFD1D5DBL,
        "ansi16" to ansi16,
        "subtitleMono" to subtitleMono,
        "sections" to sections,
    ).apply {
        if (subtitle != null) this["subtitle"] = subtitle
        if (missing != null) this["missing"] = missing
        if (cardStyle != null) this["cardStyle"] = cardStyle
    }

    private fun factsSection(
        title: String? = "耗时",
        rows: List<Map<String, Any?>>,
    ): Map<String, Any?> = mutableMapOf<String, Any?>(
        "kind" to "facts",
        "rows" to rows,
    ).apply {
        if (title != null) this["title"] = title
    }

    private fun callsSection(
        title: String? = "工具调用",
        rows: List<Map<String, Any?>>,
    ): Map<String, Any?> = mutableMapOf<String, Any?>(
        "kind" to "calls",
        "rows" to rows,
    ).apply {
        if (title != null) this["title"] = title
    }

    private fun textSection(
        title: String? = "输出",
        text: String,
        prose: Boolean = false,
        ansi: Boolean = false,
        color: Long? = null,
        copyLabel: String? = null,
        openLabel: String? = null,
        spans: List<Map<String, Any?>> = emptyList(),
    ): Map<String, Any?> = mutableMapOf<String, Any?>(
        "kind" to "text",
        "text" to text,
        "prose" to prose,
        "ansi" to ansi,
        "spans" to spans,
    ).apply {
        if (title != null) this["title"] = title
        if (color != null) this["color"] = color
        if (copyLabel != null) this["copyLabel"] = copyLabel
        if (openLabel != null) this["openLabel"] = openLabel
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

    fun testFactsCallsTextAnsiSpansCardStyleAndCallbacks() = runTestOnUiThread {
        val calls = mutableListOf<Pair<String, Map<String, Any>>>()
        val page = NativeStepDetailPage(lightContext()) { method, args -> calls.add(method to args) }

        val bevel = mapOf(
            "shape" to "bevel",
            "radius" to 8.0,
            "stroke" to 0xFF55BB88L,
            "rim" to 0x66FFFFFFL,
            "width" to 1.0,
        )
        val sections = listOf(
            factsSection(
                rows = listOf(
                    mapOf("label" to "工具", "value" to "bash", "mono" to true),
                    mapOf("label" to "  命中", "value" to "ok", "color" to 0xFF16A34AL),
                ),
            ),
            callsSection(
                rows = listOf(
                    mapOf(
                        "label" to "Read",
                        "detail" to "main.dart",
                        "time" to "0.2s",
                        "mono" to true,
                        "icon" to 0xE200,
                        "iconBg" to 0xFFDBEAFEL,
                        "iconFg" to 0xFF1D4ED8L,
                    ),
                    mapOf(
                        "label" to "Bash",
                        "detail" to "ls -la",
                        "time" to "1.1s",
                        "mono" to true,
                        "icon" to 0xE201,
                        "iconBg" to 0xFFFEF3C7L,
                        "iconFg" to 0xFFB45309L,
                    ),
                ),
            ),
            textSection(
                title = "终端输出",
                text = "\u001B[31merror\u001B[0m done",
                prose = false,
                ansi = true,
                copyLabel = "复制输出",
                openLabel = "查看全文",
            ),
            textSection(
                title = "说明",
                text = "Hello Kotlin",
                prose = true,
                ansi = false,
                spans = listOf(
                    mapOf("start" to 6, "end" to 12, "color" to 0xFF2563EBL, "bg" to 0x222563EBL, "bold" to true, "italic" to true),
                ),
            ),
        )

        page.render(
            basePayload(revision = 2, subtitle = "echo hi", subtitleMono = true, cardStyle = bevel, sections = sections),
            font = Typeface.SERIF,
            icons = Typeface.MONOSPACE,
        )
        page.layoutAt()

        assertEquals(Color.TRANSPARENT, (page.background as ColorDrawable).color)
        assertEquals(Typeface.MONOSPACE, page.findViewWithTag<TextView>("step-subtitle").typeface)
        assertFalse(page.findViewWithTag<View>("facts-card:0").background is GradientDrawable)
        assertFalse(page.findViewWithTag<View>("section:3:text").background is GradientDrawable)

        // ANSI parsed in text section 2.
        val ansiBody = page.findViewWithTag<TextView>("section-body:2")
        assertTrue(ansiBody.text.toString().startsWith("error done"))
        val ansiSpans = (ansiBody.text as Spanned).getSpans(0, ansiBody.text.length, ForegroundColorSpan::class.java)
        assertTrue(ansiSpans.any { it.foregroundColor == 0xFFDC2626.toInt() })
        assertTrue(ansiBody.isTextSelectable)

        // Prose section 3 has UTF-16 spans and hides copy/open when labels omitted.
        val proseBody = page.findViewWithTag<TextView>("section-body:3")
        val proseSpanned = proseBody.text as Spanned
        assertEquals(1, proseSpanned.getSpans(6, 12, ForegroundColorSpan::class.java).size)
        assertEquals(1, proseSpanned.getSpans(6, 12, BackgroundColorSpan::class.java).size)
        assertEquals(Typeface.BOLD_ITALIC, proseSpanned.getSpans(6, 12, StyleSpan::class.java).single().style)
        assertEquals(View.GONE, page.findViewWithTag<View>("section-copy:3").visibility)
        assertEquals(View.GONE, page.findViewWithTag<View>("section-open:3").visibility)

        page.findViewWithTag<View>("step-back").performClick()
        page.findViewWithTag<View>("section-copy:2").performClick()
        page.findViewWithTag<View>("section-open:2").performClick()
        page.findViewWithTag<View>("call:1:1").performClick()
        assertEquals(
            listOf(
                "back" to mapOf("revision" to 2),
                "copy" to mapOf("revision" to 2, "section" to 2),
                "open" to mapOf("revision" to 2, "section" to 2),
                "call" to mapOf("revision" to 2, "section" to 1, "index" to 1),
            ),
            calls,
        )
        page.dispose()
    }

    fun testLiveTimerFactsUpdatePreservesSelectionScrollAndViewIdentity() = runTestOnUiThread {
        val calls = mutableListOf<Pair<String, Map<String, Any>>>()
        val page = NativeStepDetailPage(lightContext()) { method, args -> calls.add(method to args) }
        val longText = "Line 1\n".repeat(60)
        val sections1 = listOf(
            factsSection(rows = listOf(mapOf("label" to "耗时", "value" to "1s"))),
            textSection(title = "输出", text = longText, prose = false, copyLabel = "复制"),
        )
        page.render(basePayload(revision = 1, sections = sections1))
        page.layoutAt(360, 240)

        val bodyBefore = page.findViewWithTag<TextView>("section-body:1")
        Selection.setSelection(bodyBefore.text as Spannable, 2, 6)
        page.scrollView.scrollTo(0, 40)
        val scrollBefore = page.scrollView.scrollY

        val sections2 = listOf(
            factsSection(rows = listOf(mapOf("label" to "耗时", "value" to "2s"))),
            textSection(title = "输出", text = longText, prose = false, copyLabel = "复制"),
        )
        page.render(basePayload(revision = 2, sections = sections2))

        val bodyAfter = page.findViewWithTag<TextView>("section-body:1")
        assertSame(bodyBefore, bodyAfter)
        assertEquals(2, Selection.getSelectionStart(bodyAfter.text))
        assertEquals(6, Selection.getSelectionEnd(bodyAfter.text))
        assertEquals(scrollBefore, page.scrollView.scrollY)

        page.findViewWithTag<View>("section-copy:1").performClick()
        assertEquals(listOf("copy" to mapOf("revision" to 2, "section" to 1)), calls)
        page.dispose()
    }

    fun testMissingStaleRevisionDisposeAndInvalidModels() = runTestOnUiThread {
        val calls = mutableListOf<Pair<String, Map<String, Any>>>()
        val page = NativeStepDetailPage(lightContext()) { method, args -> calls.add(method to args) }

        try {
            page.render(basePayload(revision = 0))
            fail("Expected IllegalArgumentException for revision=0")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }
        try {
            page.render(basePayload(revision = 1, ansi16 = listOf(0L)))
            fail("Expected IllegalArgumentException for invalid ansi16 length")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }
        try {
            page.render(basePayload(revision = 1, sections = listOf(mapOf("kind" to "unknown"))))
            fail("Expected IllegalArgumentException for unknown section kind")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }

        val callSec = callsSection(
            rows = listOf(
                mapOf(
                    "label" to "Read",
                    "detail" to "a.kt",
                    "time" to "0.1s",
                    "mono" to true,
                    "icon" to 0xE200,
                    "iconBg" to 0xFFDBEAFEL,
                    "iconFg" to 0xFF1D4ED8L,
                ),
            ),
        )
        page.render(basePayload(revision = 2, sections = listOf(callSec)))
        page.layoutAt()
        val staleCall = page.findViewWithTag<View>("call:0:0")!!

        // Switch to missing state structurally: old call view must be blocked.
        page.render(basePayload(revision = 3, missing = "未找到此步骤", sections = emptyList()))
        page.layoutAt()
        assertEquals("未找到此步骤", page.findViewWithTag<TextView>("step-missing").text.toString())
        staleCall.performClick()
        assertTrue(calls.isEmpty())

        // Stale lower revision render ignored.
        page.render(basePayload(revision = 2, title = "OLD", sections = emptyList()))
        assertEquals("终端", page.findViewWithTag<TextView>("step-title").text.toString())

        val detachedBack = page.findViewWithTag<View>("step-back")
        page.dispose()
        page.render(basePayload(revision = 4, sections = listOf(callSec)))
        assertNull(page.findViewWithTag<View>("step-back"))
        detachedBack.performClick()
        assertTrue(calls.isEmpty())
    }

    fun testStepDetailPageRtlLargeFontNarrowScreenAndAccessibility() = runTestOnUiThread {
        val page = NativeStepDetailPage(lightContext(fontScale = 2.0f, widthDp = 320, rtl = true)) { _, _ -> }
        page.layoutDirection = View.LAYOUT_DIRECTION_RTL
        page.render(
            basePayload(
                revision = 1,
                sections = listOf(
                    factsSection(title = "信息", rows = listOf(mapOf("label" to "状态", "value" to "成功"))),
                ),
            ),
        )
        page.layoutAt(widthDp = 320, heightDp = 640)

        assertEquals(View.LAYOUT_DIRECTION_RTL, page.layoutDirection)
        assertEquals(-1f, page.findViewWithTag<View>("step-back").scaleX)
        assertEquals(Button::class.java.name, page.findViewWithTag<View>("step-back").createAccessibilityNodeInfo().className)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            assertTrue(page.findViewWithTag<View>("section-title:0").createAccessibilityNodeInfo().isHeading)
        }
        val factsCard = page.findViewWithTag<LinearLayout>("facts-card:0")
        assertEquals(LinearLayout.VERTICAL, (factsCard.getChildAt(0) as LinearLayout).orientation)
        page.dispose()
    }
}

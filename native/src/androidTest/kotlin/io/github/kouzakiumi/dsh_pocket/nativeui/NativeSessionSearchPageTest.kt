package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.pm.ApplicationInfo
import android.content.res.Configuration
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.test.InstrumentationTestCase
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.ContextThemeWrapper
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView

@Suppress("DEPRECATION")
class NativeSessionSearchPageTest : InstrumentationTestCase() {

    private fun baseModel(
        viewEpoch: Int = 1,
        revision: Int = 0,
        inputSeq: Int = 0,
        query: String = "",
        archivedOnly: Boolean = false,
        rows: List<Map<String, Any?>> = emptyList(),
        notice: String? = null,
        detail: String? = null,
        footer: String? = null,
        retryLabel: String? = null,
        loading: Boolean = false,
        cardStyle: Map<String, Any>? = null,
    ): Map<String, Any?> {
        val map = mutableMapOf<String, Any?>(
            "viewEpoch" to viewEpoch,
            "revision" to revision,
            "inputSeq" to inputSeq,
            "query" to query,
            "archivedOnly" to archivedOnly,
            "hint" to if (archivedOnly) "已归档" else "搜索对话",
            "backLabel" to "返回",
            "clearLabel" to "清除",
            "archivedLabel" to "已归档",
            "bg" to 0xFFF4F5F7L,
            "fg" to 0xFF111827L,
            "muted" to 0xFF6B7280L,
            "accent" to 0xFF2563EBL,
            "card" to 0xFFFFFFFFL,
            "divider" to 0xFFD1D5DBL,
            "selectedFill" to 0x332563EBL,
            "rows" to rows,
            "loading" to loading,
        )
        if (notice != null) map["notice"] = notice
        if (detail != null) map["detail"] = detail
        if (footer != null) map["footer"] = footer
        if (retryLabel != null) map["retryLabel"] = retryLabel
        if (cardStyle != null) map["cardStyle"] = cardStyle
        return map
    }

    private fun row(
        title: String,
        date: String = "12:00",
        semantics: String = title,
        archived: Boolean = false,
        current: Boolean = false,
        running: Boolean = false,
        folder: String? = null,
        excerpt: String? = null,
        folderRanges: List<Int>? = null,
        titleRanges: List<Int>? = null,
        excerptRanges: List<Int>? = null,
    ): Map<String, Any?> = mutableMapOf<String, Any?>(
        "title" to title,
        "date" to date,
        "semantics" to semantics,
        "archived" to archived,
        "current" to current,
        "running" to running,
    ).apply {
        if (folder != null) this["folder"] = folder
        if (excerpt != null) this["excerpt"] = excerpt
        if (folderRanges != null) this["folderRanges"] = folderRanges
        if (titleRanges != null) this["titleRanges"] = titleRanges
        if (excerptRanges != null) this["excerptRanges"] = excerptRanges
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

    fun testNormalAutofocusComposingSpansClearAndMaxLength() = runTestOnUiThread {
        val calls = mutableListOf<Pair<String, Map<String, Any>>>()
        val page = NativeSessionSearchPage(lightContext()) { method, args -> calls.add(method to args) }
        page.render(baseModel(viewEpoch = 1, archivedOnly = false), Typeface.DEFAULT)
        page.layoutAt()

        assertTrue(page.searchInput.hasFocus())
        assertEquals(Button::class.java.name, page.backButton.createAccessibilityNodeInfo().className)
        assertEquals(View.GONE, page.clearButton.visibility)

        // Plain input emits strictly incrementing inputSeq with non-composing (-1, -1).
        page.searchInput.setText("ni")
        assertEquals(View.VISIBLE, page.clearButton.visibility)
        assertEquals(
            "input" to mapOf(
                "viewEpoch" to 1,
                "inputSeq" to 1,
                "query" to "ni",
                "composingStart" to -1,
                "composingEnd" to -1,
            ),
            calls.last(),
        )

        // Pure composing span add/change/remove without text changes must emit incremented seqs.
        val ic = page.searchInput.onCreateInputConnection(EditorInfo())!!
        ic.setComposingRegion(0, 2)
        assertEquals(
            "input" to mapOf(
                "viewEpoch" to 1,
                "inputSeq" to 2,
                "query" to "ni",
                "composingStart" to 0,
                "composingEnd" to 2,
            ),
            calls.last(),
        )

        ic.beginBatchEdit()
        ic.finishComposingText()
        ic.setComposingRegion(0, 1)
        assertEquals(2, calls.size)
        ic.endBatchEdit()
        assertEquals(3, calls.size)
        assertEquals(
            "input" to mapOf(
                "viewEpoch" to 1,
                "inputSeq" to 3,
                "query" to "ni",
                "composingStart" to 0,
                "composingEnd" to 1,
            ),
            calls.last(),
        )

        ic.finishComposingText()
        assertEquals(
            "input" to mapOf(
                "viewEpoch" to 1,
                "inputSeq" to 4,
                "query" to "ni",
                "composingStart" to -1,
                "composingEnd" to -1,
            ),
            calls.last(),
        )

        // IME search commits active composing spans and emits non-composing (-1, -1).
        ic.setComposingRegion(0, 2)
        assertEquals(5, calls.last().second["inputSeq"])
        page.searchInput.onEditorAction(EditorInfo.IME_ACTION_SEARCH)
        assertEquals(
            "input" to mapOf(
                "viewEpoch" to 1,
                "inputSeq" to 6,
                "query" to "ni",
                "composingStart" to -1,
                "composingEnd" to -1,
            ),
            calls.last(),
        )

        // Clear resets text and emits strictly incremented inputSeq.
        page.clearButton.performClick()
        assertEquals("", page.searchInput.text.toString())
        assertEquals(View.GONE, page.clearButton.visibility)
        assertEquals(
            "input" to mapOf(
                "viewEpoch" to 1,
                "inputSeq" to 7,
                "query" to "",
                "composingStart" to -1,
                "composingEnd" to -1,
            ),
            calls.last(),
        )

        // 200-character input cap.
        page.searchInput.setText("x".repeat(250))
        assertEquals(200, page.searchInput.text.length)
        assertEquals(200, (calls.last().second["query"] as String).length)
        assertEquals(8, calls.last().second["inputSeq"])
        page.dispose()
    }

    fun testLateRenderPreservesLocalInputAndBlocksStaleCallbacks() = runTestOnUiThread {
        val calls = mutableListOf<Pair<String, Map<String, Any>>>()
        val page = NativeSessionSearchPage(lightContext()) { method, args -> calls.add(method to args) }
        page.render(
            baseModel(
                viewEpoch = 2,
                revision = 1,
                inputSeq = 0,
                rows = listOf(row("Initial Chat")),
            ),
            Typeface.DEFAULT,
        )
        page.layoutAt()

        val staleRowCard = page.listView.getChildAt(0).findViewWithTag<View>("row:0")!!

        // User types "a" (seq 1) then "ab" (seq 2).
        page.searchInput.setText("a")
        page.searchInput.setText("ab")
        calls.clear()

        // Old row click after inputSeq advanced must be rejected.
        staleRowCard.performClick()
        assertTrue(calls.isEmpty())

        // Late render with inputSeq=1 must NOT overwrite "ab" or replace displayed rows.
        page.render(
            baseModel(
                viewEpoch = 2,
                revision = 2,
                inputSeq = 1,
                query = "a",
                rows = listOf(row("Stale Chat")),
            ),
            Typeface.DEFAULT,
        )
        page.layoutAt()
        assertEquals("ab", page.searchInput.text.toString())
        assertEquals(
            "Initial Chat",
            page.listView.getChildAt(0).findViewWithTag<TextView>("row-title").text.toString(),
        )

        // Matching render for inputSeq=2 updates rows and enables pick.
        page.render(
            baseModel(
                viewEpoch = 2,
                revision = 3,
                inputSeq = 2,
                query = "ab",
                rows = listOf(row("Fresh Chat")),
            ),
            Typeface.DEFAULT,
        )
        // Before re-layout/recycling, the previously bound card must still be rejected.
        staleRowCard.performClick()
        assertTrue(calls.isEmpty())
        page.layoutAt()
        page.listView.getChildAt(0).findViewWithTag<View>("row:0").performClick()
        assertEquals(
            listOf("pick" to mapOf("viewEpoch" to 2, "revision" to 3, "inputSeq" to 2, "index" to 0)),
            calls,
        )

        // Stale lower epoch and lower revision renders are ignored.
        calls.clear()
        page.render(baseModel(viewEpoch = 1, revision = 99, inputSeq = 99, query = "old"))
        page.render(baseModel(viewEpoch = 2, revision = 2, inputSeq = 2, query = "old"))
        assertEquals("ab", page.searchInput.text.toString())

        // Back emits viewEpoch.
        page.backButton.performClick()
        assertEquals(listOf("back" to mapOf("viewEpoch" to 2)), calls)

        // Post-dispose renders and clicks are no-ops.
        calls.clear()
        page.dispose()
        page.render(baseModel(viewEpoch = 3, revision = 0, inputSeq = 0))
        page.backButton.performClick()
        assertTrue(calls.isEmpty())
    }

    fun testArchivedOnlyNoAutofocusGroupingHighlightAndOriginalIndex() = runTestOnUiThread {
        val calls = mutableListOf<Pair<String, Map<String, Any>>>()
        val archivedPage = NativeSessionSearchPage(lightContext()) { method, args -> calls.add(method to args) }
        archivedPage.render(
            baseModel(
                viewEpoch = 1,
                archivedOnly = true,
                rows = listOf(row("Old Note", archived = true, semantics = "Old Note, 已归档")),
            ),
            Typeface.DEFAULT,
        )
        archivedPage.layoutAt()
        assertFalse(archivedPage.searchInput.hasFocus())
        assertNull(archivedPage.listView.findViewWithTag<View>("archived-header"))
        archivedPage.dispose()

        val page = NativeSessionSearchPage(lightContext()) { method, args -> calls.add(method to args) }
        val rows = listOf(
            // Deliberately place archived at index 0 to verify original index preservation.
            row(
                title = "Archived Alpha",
                date = "昨天",
                semantics = "Archived Alpha, 已归档, 昨天",
                archived = true,
            ),
            row(
                title = "Active Alpha",
                date = "09:15",
                semantics = "Active Alpha, 运行中, 09:15",
                archived = false,
                current = true,
                running = true,
                folder = "dsh-pocket",
                folderRanges = listOf(4, 10),
                excerpt = "Found alpha inside message",
                titleRanges = listOf(7, 12, -1, 2, 10, 50),
                excerptRanges = listOf(6, 11),
            ),
        )
        page.render(baseModel(viewEpoch = 1, revision = 4, inputSeq = 2, query = "alpha", rows = rows), Typeface.DEFAULT)
        page.layoutAt()

        val list: ListView = page.listView
        // 0: Active Alpha (origIndex=1), 1: Archived header, 2: Archived Alpha (origIndex=0)
        assertEquals(3, list.adapter.count)
        assertEquals("已归档", list.getChildAt(1).findViewWithTag<TextView>("archived-header").text.toString())

        val activeCard = list.getChildAt(0).findViewWithTag<View>("row:1")!!
        val archivedCard = list.getChildAt(2).findViewWithTag<View>("row:0")!!
        assertTrue(activeCard.isSelected)
        assertEquals("Active Alpha, 运行中, 09:15", activeCard.contentDescription.toString())
        assertEquals(View.VISIBLE, activeCard.findViewWithTag<View>("row-running").visibility)
        val folderSpan = activeCard.findViewWithTag<TextView>("row-folder").text as Spanned
        assertEquals("dsh-pocket", folderSpan.toString())
        val folderMark = folderSpan.getSpans(0, folderSpan.length, ForegroundColorSpan::class.java).single()
        assertEquals(4, folderSpan.getSpanStart(folderMark))
        assertEquals(10, folderSpan.getSpanEnd(folderMark))

        val titleSpan = activeCard.findViewWithTag<TextView>("row-title").text as Spanned
        val fgSpans = titleSpan.getSpans(0, titleSpan.length, ForegroundColorSpan::class.java)
        val styleSpans = titleSpan.getSpans(0, titleSpan.length, StyleSpan::class.java)
        assertEquals(1, fgSpans.size)
        assertEquals(7, titleSpan.getSpanStart(fgSpans[0]))
        assertEquals(12, titleSpan.getSpanEnd(fgSpans[0]))
        assertEquals(0xFF2563EB.toInt(), fgSpans[0].foregroundColor)
        assertEquals(1, styleSpans.size)

        val excerptSpan = activeCard.findViewWithTag<TextView>("row-excerpt").text as Spanned
        val exSpans = excerptSpan.getSpans(0, excerptSpan.length, ForegroundColorSpan::class.java)
        assertEquals(1, exSpans.size)
        assertEquals(6, excerptSpan.getSpanStart(exSpans[0]))
        assertEquals(11, excerptSpan.getSpanEnd(exSpans[0]))

        activeCard.performClick()
        archivedCard.performClick()
        assertEquals(
            listOf(
                "pick" to mapOf("viewEpoch" to 1, "revision" to 4, "inputSeq" to 2, "index" to 1),
                "pick" to mapOf("viewEpoch" to 1, "revision" to 4, "inputSeq" to 2, "index" to 0),
            ),
            calls,
        )
        page.dispose()
    }

    fun testNoticeLoadingFooterRetryThemeAndInvalidModel() = runTestOnUiThread {
        val calls = mutableListOf<Pair<String, Map<String, Any>>>()
        val page = NativeSessionSearchPage(lightContext()) { method, args -> calls.add(method to args) }

        try {
            page.render(baseModel(viewEpoch = 0))
            fail("Expected IllegalArgumentException for viewEpoch=0")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }
        try {
            page.render(baseModel(query = "a".repeat(201)))
            fail("Expected IllegalArgumentException for query > 200")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }

        // Empty notice with retry.
        page.render(
            baseModel(
                viewEpoch = 1,
                revision = 1,
                inputSeq = 0,
                notice = "加载失败",
                detail = "请稍后重试",
                retryLabel = "重试",
            ),
            Typeface.DEFAULT,
        )
        page.layoutAt()
        val noticeRetry = page.listView.getChildAt(0).findViewWithTag<TextView>("notice-retry")!!
        assertEquals(View.VISIBLE, noticeRetry.visibility)
        noticeRetry.performClick()
        assertEquals(listOf("retry" to mapOf("viewEpoch" to 1, "revision" to 1, "inputSeq" to 0)), calls)

        // Loading hides retry and shows spinner.
        page.render(
            baseModel(
                viewEpoch = 1,
                revision = 2,
                inputSeq = 0,
                notice = "加载中",
                retryLabel = "重试",
                loading = true,
            ),
            Typeface.DEFAULT,
        )
        page.layoutAt()
        assertEquals(View.VISIBLE, page.listView.getChildAt(0).findViewWithTag<View>("notice-loading").visibility)
        assertEquals(View.GONE, page.listView.getChildAt(0).findViewWithTag<View>("notice-retry").visibility)

        // Non-empty rows with footer retry and theme cardStyle + serif font.
        calls.clear()
        val bevelStyle = mapOf(
            "shape" to "bevel",
            "radius" to 8.0,
            "stroke" to 0xFF55BB88L,
            "rim" to 0x66FFFFFFL,
            "width" to 1.0,
        )
        page.render(
            baseModel(
                viewEpoch = 1,
                revision = 3,
                inputSeq = 0,
                rows = listOf(row("Themed Chat", current = true)),
                footer = "正文搜索失败",
                retryLabel = "重试",
                cardStyle = bevelStyle,
            ),
            Typeface.SERIF,
        )
        page.layoutAt()
        val searchBox = page.findViewWithTag<View>("search-box")!!
        assertFalse(searchBox.background is GradientDrawable)
        assertEquals(Typeface.SERIF, page.searchInput.typeface)
        val footerRetry = page.listView.getChildAt(1).findViewWithTag<TextView>("footer-retry")!!
        footerRetry.performClick()
        assertEquals(listOf("retry" to mapOf("viewEpoch" to 1, "revision" to 3, "inputSeq" to 0)), calls)

        // Clearing cardStyle restores GradientDrawable.
        page.render(
            baseModel(
                viewEpoch = 1,
                revision = 4,
                inputSeq = 0,
                rows = listOf(row("Plain Chat", current = true)),
            ),
            Typeface.DEFAULT,
        )
        page.layoutAt()
        assertTrue(searchBox.background is GradientDrawable)
        page.dispose()
    }

    fun testRtlNarrowScreenAndLargeFontStacksFooter() = runTestOnUiThread {
        val page = NativeSessionSearchPage(lightContext(fontScale = 2.0f, widthDp = 320, rtl = true)) { _, _ -> }
        page.layoutDirection = View.LAYOUT_DIRECTION_RTL
        page.render(
            baseModel(
                viewEpoch = 1,
                revision = 1,
                rows = listOf(row("RTL Chat", folder = "workspace", excerpt = "Excerpt text")),
                footer = "内容搜索失败",
                retryLabel = "重试",
            ),
            Typeface.DEFAULT,
        )
        page.layoutAt(widthDp = 320, heightDp = 640)
        assertEquals(View.LAYOUT_DIRECTION_RTL, page.layoutDirection)
        val footer = page.listView.getChildAt(1) as LinearLayout
        assertEquals(LinearLayout.VERTICAL, footer.orientation)
        page.dispose()
    }
}

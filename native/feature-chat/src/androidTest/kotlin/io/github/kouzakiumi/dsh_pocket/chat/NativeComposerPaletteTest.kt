package io.github.kouzakiumi.dsh_pocket.chat

import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import android.text.TextUtils
import android.view.ContextThemeWrapper
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView

@Suppress("DEPRECATION")
class NativeComposerPaletteTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val enterIcon = 0xe901
    private val drillIcon = 0xe902
    private val fileIcon = 0xe903
    private val folderIcon = 0xe904
    private val emptyIcon = 0xe905

    private fun payload(
        revision: Int = 1,
        rows: List<Map<String, Any?>>,
        fg: Any = Color.BLACK,
        muted: Any = Color.DKGRAY,
        subtle: Any = Color.GRAY,
        accent: Any = Color.BLUE,
    ): Map<String, Any?> = mapOf(
        "revision" to revision,
        "fg" to fg,
        "muted" to muted,
        "subtle" to subtle,
        "accent" to accent,
        "enterIcon" to enterIcon,
        "drillIcon" to drillIcon,
        "rows" to rows,
    )

    private fun newPalette(
        actions: MutableList<Pair<String, Map<String, Any>>>,
        heights: MutableList<Double>,
        widthDp: Int = 360,
        fontScale: Float = 1f,
    ): NativeComposerPalette {
        val base = ContextThemeWrapper(instrumentation.targetContext, android.R.style.Theme_Material_Light)
        val config = Configuration(base.resources.configuration).apply { this.fontScale = fontScale }
        val context = if (fontScale == 1f) base else base.createConfigurationContext(config)
        val palette = NativeComposerPalette(
            context,
            action = { method, value -> actions.add(method to value) },
            height = { dp -> heights.add(dp) },
        )
        val density = context.resources.displayMetrics.density
        palette.measure(
            View.MeasureSpec.makeMeasureSpec((widthDp * density).toInt(), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec((308 * density).toInt(), View.MeasureSpec.AT_MOST),
        )
        return palette
    }

    private fun View.layoutAt(widthDp: Int = 360, heightDp: Int = 308) {
        val density = resources.displayMetrics.density
        measure(
            View.MeasureSpec.makeMeasureSpec((widthDp * density).toInt(), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec((heightDp * density).toInt(), View.MeasureSpec.AT_MOST),
        )
        layout(0, 0, measuredWidth, measuredHeight)
    }

    @Test fun testRenderItemHintHeadingEmptyLoadingAndHeightCap() = instrumentation.runOnMainSync {
        val actions = mutableListOf<Pair<String, Map<String, Any>>>()
        val heights = mutableListOf<Double>()
        val palette = newPalette(actions, heights)

        assertEquals(Color.TRANSPARENT, (palette.background as ColorDrawable).color)
        assertEquals(Color.TRANSPARENT, (palette.listView.background as ColorDrawable).color)

        palette.render(
            payload(
                revision = 1,
                fg = 0xFF112233L,
                rows = listOf(
                    mapOf("kind" to "heading", "title" to "命令"),
                    mapOf(
                        "kind" to "item",
                        "title" to "压缩 /compact",
                        "detail" to "运行 · 压缩以上对话",
                        "icon" to fileIcon,
                        "semantics" to "压缩命令",
                        "selected" to true,
                    ),
                    mapOf("kind" to "hint", "title" to "/permission", "detail" to "输入参数后发送", "icon" to fileIcon),
                    mapOf("kind" to "empty", "title" to "无匹配项", "icon" to emptyIcon),
                    mapOf("kind" to "loading", "title" to "正在搜索…"),
                ),
            ),
            icons = Typeface.DEFAULT,
            font = Typeface.DEFAULT,
        )
        palette.layoutAt()

        assertTrue(heights.isNotEmpty())
        assertTrue(heights.last() in 1.0..308.0)

        // Non-item rows must not be clickable or emit actions.
        for (i in listOf(0, 2, 3, 4)) {
            val view = palette.listView.adapter.getView(i, null, palette.listView)
            view.performClick()
            assertFalse(palette.listView.adapter.isEnabled(i))
        }
        assertTrue(actions.isEmpty())

        val base = payload(rows = listOf(mapOf("kind" to "item", "title" to "main.dart", "selected" to true)))
        val style = mapOf("shape" to "bevel", "radius" to 5.0, "stroke" to 0, "width" to 0.0, "rim" to 0)
        val themed = base + ("cardStyle" to style)
        assertEquals("bevel", NativeComposerPaletteModel.parse(themed)?.highlight?.shape)
        palette.render(themed, Typeface.DEFAULT, Typeface.DEFAULT)
        val adapter = palette.listView.adapter
        val row = adapter.getView(0, null, palette.listView) as ViewGroup
        assertFalse(row.getChildAt(0).background is GradientDrawable)
        assertFalse(row.getChildAt(0).clipToOutline)
        palette.render(base, Typeface.DEFAULT, Typeface.DEFAULT)
        val recycled = adapter.getView(0, row, palette.listView) as ViewGroup
        assertTrue(recycled.getChildAt(0).background is GradientDrawable)
    }

    @Test fun testPickAndDrillEmitRevisionAndOriginalIndexIncludingHeadings() = instrumentation.runOnMainSync {
        val actions = mutableListOf<Pair<String, Map<String, Any>>>()
        val heights = mutableListOf<Double>()
        val palette = newPalette(actions, heights)

        palette.render(
            payload(
                revision = 3,
                rows = listOf(
                    mapOf("kind" to "heading", "title" to "文件"),
                    mapOf("kind" to "item", "title" to "main.dart", "detail" to "lib", "icon" to fileIcon),
                    mapOf(
                        "kind" to "item",
                        "title" to "ui/",
                        "detail" to "lib/ui",
                        "icon" to folderIcon,
                        "drillLabel" to "打开文件夹",
                    ),
                ),
            ),
            icons = Typeface.DEFAULT,
            font = Typeface.DEFAULT,
        )
        palette.layoutAt()

        val fileRow = palette.listView.getChildAt(1) as ViewGroup
        val fileContainer = fileRow.getChildAt(0) as LinearLayout
        assertTrue(fileContainer.contentDescription.toString().contains("lib"))
        fileContainer.getChildAt(3).performClick()
        assertTrue(actions.isEmpty())
        fileContainer.performClick()

        val folderRow = palette.listView.getChildAt(2) as ViewGroup
        val folderContainer = folderRow.getChildAt(0) as LinearLayout
        val drillButton = folderContainer.getChildAt(3) as TextView
        assertEquals(View.VISIBLE, drillButton.visibility)
        assertEquals("打开文件夹", drillButton.contentDescription.toString())

        folderContainer.performClick()
        drillButton.performClick()
        folderContainer.performAccessibilityAction(NativeComposerPalette.ACTION_DRILL_ID, null)

        assertEquals(
            listOf(
                "pick" to mapOf("revision" to 3, "index" to 1),
                "pick" to mapOf("revision" to 3, "index" to 2),
                "drill" to mapOf("revision" to 3, "index" to 2),
                "drill" to mapOf("revision" to 3, "index" to 2),
            ),
            actions,
        )
    }

    @Test fun testStaleRevisionClickAndDisposeGuard() = instrumentation.runOnMainSync {
        val actions = mutableListOf<Pair<String, Map<String, Any>>>()
        val heights = mutableListOf<Double>()
        val palette = newPalette(actions, heights)

        palette.render(
            payload(
                revision = 1,
                rows = listOf(
                    mapOf("kind" to "item", "title" to "old", "drillLabel" to "进入"),
                ),
            ),
            icons = Typeface.DEFAULT,
            font = Typeface.DEFAULT,
        )
        palette.layoutAt()

        val staleOuter = palette.listView.adapter.getView(0, null, palette.listView) as ViewGroup
        val staleContainer = staleOuter.getChildAt(0) as LinearLayout
        val staleDrill = staleContainer.getChildAt(3)

        // Advance revision; old detached row must drop both pick and drill clicks.
        palette.render(
            payload(
                revision = 2,
                rows = listOf(mapOf("kind" to "item", "title" to "new")),
            ),
            icons = Typeface.DEFAULT,
            font = Typeface.DEFAULT,
        )
        palette.layoutAt()
        palette.render(
            payload(revision = 1, rows = listOf(mapOf("kind" to "item", "title" to "late"))),
            icons = Typeface.DEFAULT,
            font = Typeface.DEFAULT,
        )
        staleContainer.performClick()
        staleDrill.performClick()
        assertTrue(actions.isEmpty())

        // Dispose clears adapter and blocks all subsequent clicks and renders.
        val currentOuter = palette.listView.getChildAt(0) as ViewGroup
        val currentContainer = currentOuter.getChildAt(0) as LinearLayout
        palette.dispose()
        assertNull(palette.listView.adapter)
        currentContainer.performClick()
        palette.render(
            payload(
                revision = 3,
                rows = listOf(mapOf("kind" to "item", "title" to "after dispose")),
            ),
            icons = Typeface.DEFAULT,
            font = Typeface.DEFAULT,
        )
        assertTrue(actions.isEmpty())
    }

    @Test fun testLongListReusesViewsCapsHeightAndScrollsToSelected() = instrumentation.runOnMainSync {
        val actions = mutableListOf<Pair<String, Map<String, Any>>>()
        val heights = mutableListOf<Double>()
        val palette = newPalette(actions, heights)

        val rows = buildList {
            for (i in 0 until 120) {
                if (i % 20 == 0) add(mapOf("kind" to "heading", "title" to "分组 $i"))
                add(
                    mapOf(
                        "kind" to "item",
                        "title" to "命令 $i",
                        "detail" to "说明内容 $i",
                        "icon" to fileIcon,
                        "selected" to (i == 95),
                    ),
                )
            }
        }
        val selectedIndex = rows.indexOfFirst { it["selected"] == true }

        palette.render(payload(revision = 1, rows = rows), icons = Typeface.DEFAULT, font = Typeface.DEFAULT)
        palette.layoutAt()
        palette.layoutAt()

        assertEquals(308.0, heights.last(), 0.5)
        assertTrue(palette.listView.childCount < 20)
        val list = palette.listView
        assertTrue("Expected $selectedIndex in ${list.firstVisiblePosition}..${list.lastVisiblePosition}",
            selectedIndex in list.firstVisiblePosition..list.lastVisiblePosition)

        val moved = rows.mapIndexed { i, row -> row + ("selected" to (i == 1)) }
        palette.render(payload(revision = 2, rows = moved), icons = Typeface.DEFAULT, font = Typeface.DEFAULT)
        palette.layoutAt()
        assertTrue("Expected 1 in ${list.firstVisiblePosition}..${list.lastVisiblePosition}",
            1 in list.firstVisiblePosition..list.lastVisiblePosition)
    }

    @Test fun testNoFocusStealingAndEllipsisOnNarrowLargeFont() = instrumentation.runOnMainSync {
        val actions = mutableListOf<Pair<String, Map<String, Any>>>()
        val heights = mutableListOf<Double>()
        val palette = newPalette(actions, heights, widthDp = 260, fontScale = 1.8f)

        palette.render(
            payload(
                revision = 1,
                rows = listOf(
                    mapOf(
                        "kind" to "item",
                        "title" to "非常非常长的一段候选命令标题用于验证窄屏和大字体下的单行省略行为",
                        "detail" to "同样非常非常长的一段候选说明文本用于验证单行省略和布局稳定性",
                        "icon" to folderIcon,
                        "selected" to true,
                        "drillLabel" to "打开",
                    ),
                ),
            ),
            icons = Typeface.DEFAULT,
            font = Typeface.DEFAULT,
        )
        palette.layoutAt(widthDp = 260)

        assertFalse(palette.isFocusable)
        assertFalse(palette.isFocusableInTouchMode)
        assertFalse(palette.listView.isFocusable)
        assertFalse(palette.listView.isFocusableInTouchMode)
        val row = palette.listView.getChildAt(0) as ViewGroup
        val container = row.getChildAt(0) as LinearLayout
        val textCol = container.getChildAt(1) as LinearLayout
        val titleView = textCol.getChildAt(0) as TextView
        val detailView = textCol.getChildAt(1) as TextView
        val drillButton = container.getChildAt(3) as TextView
        assertFalse(container.isFocusable)
        assertFalse(drillButton.isFocusable)
        assertEquals(1, titleView.maxLines)
        assertEquals(TextUtils.TruncateAt.END, titleView.ellipsize)
        assertEquals(1, detailView.maxLines)
        assertEquals(TextUtils.TruncateAt.END, detailView.ellipsize)
    }

    @Test fun testInvalidPayloadThrowsWithoutEmittingHeightOrActions() = instrumentation.runOnMainSync {
        val actions = mutableListOf<Pair<String, Map<String, Any>>>()
        val heights = mutableListOf<Double>()
        val palette = newPalette(actions, heights)
        var threw = false
        try {
            palette.render(
                payload(revision = 0, rows = listOf(mapOf("kind" to "bad", "title" to "oops"))),
                icons = Typeface.DEFAULT,
                font = Typeface.DEFAULT,
            )
        } catch (_: IllegalArgumentException) {
            threw = true
        }
        assertTrue(threw)
        assertTrue(heights.isEmpty())
        assertTrue(actions.isEmpty())
    }
}

package io.github.kouzakiumi.dsh_pocket.nativeui

import android.graphics.Color
import android.test.InstrumentationTestCase
import android.view.ContextThemeWrapper
import android.view.View
import android.view.ViewGroup
import android.widget.ListView
import android.widget.TextView
import kotlin.math.roundToInt

@Suppress("DEPRECATION")
class NativeDiffViewTest : InstrumentationTestCase() {
    private fun View.tree(): Sequence<View> = sequence {
        yield(this@tree)
        if (this@tree is ViewGroup) {
            for (i in 0 until childCount) yieldAll(getChildAt(i).tree())
        }
    }

    fun testDiffActionsAndCodeWidthOnNarrowScreen() = runTestOnUiThread {
        val calls = mutableListOf<Triple<String, Int, Boolean>>()
        val context = ContextThemeWrapper(instrumentation.targetContext, android.R.style.Theme_Material_Light)
        val page = NativeDiffView(context) { method, index, wrap -> calls.add(Triple(method, index, wrap)) }
        val palette = listOf("surface", "primary", "active", "activeText", "well", "text", "number",
            "hunkBg", "hunkFg", "addBg", "addFg", "delBg", "delFg", "muted").associateWith { Color.BLACK }
        val line = "val n = " + "1".repeat(400)
        val rows = listOf(listOf("add", line, null, 20)) +
            List(80) { listOf("context", "next", it + 20, it + 21) }
        val files = listOf(
            mapOf("name" to "one", "directory" to "src", "facts" to "+1", "semantics" to "first",
                "complete" to true),
            mapOf("name" to "two", "directory" to "", "facts" to "removed", "semantics" to "second",
                "complete" to false),
        )
        val labels = listOf("title", "summary", "back", "copyPatch", "copyPath", "wrapLabel", "noWrapLabel", "empty")
        val data = labels.associateWith { it } + mapOf("index" to 1, "wrap" to true, "colors" to palette, "files" to files)
        assertTrue(page.render(data))
        val density = context.resources.displayMetrics.density
        fun arrange(heightDp: Int = 640) {
            val width = (320 * density).roundToInt()
            val height = (heightDp * density).roundToInt()
            page.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
            page.layout(0, 0, width, height)
        }
        fun button(label: String) = page.tree().first { it.contentDescription == label }
        val oldBatch = mapOf("index" to 1, "revision" to 0, "rows" to emptyList<Any>(), "last" to true)
        assertTrue(page.append(oldBatch))
        arrange()
        assertEquals(View.GONE, button("copyPatch").visibility)
        assertTrue(button("second").isSelected)
        button("copyPath").performClick()
        button("first").performClick()
        assertTrue(page.append(oldBatch))
        assertTrue(page.append(mapOf("index" to 0, "revision" to 1, "rows" to rows, "last" to true)))
        arrange()
        assertTrue(button("first").isSelected)
        assertEquals(View.VISIBLE, button("copyPatch").visibility)
        val list = page.tree().filterIsInstance<ListView>().single()
        val wrappedWidth = list.width
        assertTrue(wrappedWidth > 0)
        assertTrue(list.tree().filterIsInstance<TextView>().single { it.text.toString() == line }.width > 0)
        list.setSelectionFromTop(0, -(48 * density).roundToInt())
        arrange()
        assertTrue(list.getChildAt(0).top < 0)
        button("noWrapLabel").performClick()
        arrange()
        assertTrue(list.width > wrappedWidth)
        assertEquals(0, list.firstVisiblePosition)
        assertEquals(list.paddingTop, list.getChildAt(0).top)
        arrange(200)
        assertTrue(list.height > 0)
        button("copyPatch").performClick()
        button("back").performClick()
        assertEquals(listOf(Triple("copyPath", 1, true), Triple("state", 0, true), Triple("state", 0, false),
            Triple("copyPatch", 0, false), Triple("back", 0, false)), calls)
    }
}

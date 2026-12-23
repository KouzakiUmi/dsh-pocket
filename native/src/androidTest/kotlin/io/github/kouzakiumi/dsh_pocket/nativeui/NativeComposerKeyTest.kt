package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Typeface
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.ImageView
import java.io.ByteArrayOutputStream
import android.os.SystemClock
import android.test.InstrumentationTestCase
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo

@Suppress("DEPRECATION")
class NativeComposerKeyTest : InstrumentationTestCase() {
    private fun model(revision: Int = 1, mode: String = "send", enabled: Boolean = true) = mapOf(
        "revision" to revision,
        "mode" to mode,
        "icon" to 0xe001,
        "iconSize" to 20.0,
        "label" to if (enabled) "发送" else "正在停止",
        "enabled" to enabled,
        "busy" to false,
        "fill" to 0xff336699L,
        "fg" to -1,
        "shape" to "squircle",
        "options" to false,
        "outline" to 0,
        "outlineWidth" to 0.0,
    )

    fun testComposerKeyAccessibleTapStalePressBusyAndDispose() {
        val activity = instrumentation.startActivitySync(
            Intent(instrumentation.targetContext, MessageTouchActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        val calls = mutableListOf<Pair<String, Map<String, Any>>>()
        lateinit var key: NativeComposerKey
        try {
            runTestOnUiThread {
                key = NativeComposerKey(activity) { method, data -> calls.add(method to data) }
                key.render(model(), Typeface.MONOSPACE)
                activity.setContentView(key)
            }
            instrumentation.waitForIdleSync()
            runTestOnUiThread {
                assertEquals("android.widget.Button", key.accessibilityClassName)
                assertEquals("发送", key.contentDescription)
                assertTrue(key.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null))
                assertEquals(listOf("pick" to mapOf("revision" to 1, "mode" to "send", "event" to 1)), calls)
            }
            runTestOnUiThread {
                val down = SystemClock.uptimeMillis()
                val first = MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, key.width / 2f, key.height / 2f, 0)
                val up = MotionEvent.obtain(down, down + 10, MotionEvent.ACTION_UP, key.width / 2f, key.height / 2f, 0)
                try {
                    key.dispatchTouchEvent(first)
                    key.render(model(revision = 2, mode = "stopRun"), Typeface.MONOSPACE)
                    key.dispatchTouchEvent(up)
                } finally {
                    first.recycle()
                    up.recycle()
                }
            }
            instrumentation.waitForIdleSync()
            assertEquals(1, calls.size)
            runTestOnUiThread {
                key.render(model(revision = 3, mode = "stopRun", enabled = false), Typeface.MONOSPACE)
                key.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null)
                key.render(model(4, enabled = false) + ("busy" to true), Typeface.MONOSPACE)
                key.performClick()
                assertEquals(1, calls.size)
                key.render(model(5) + ("options" to true), Typeface.MONOSPACE)
                assertTrue(key.performLongClick())
                assertEquals("options", calls.last().first)
                key.dispose()
                key.performClick()
            }
            assertEquals(2, calls.size)
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
        }
    }

    fun testComposerTrayPreviewScrollRemovalQuoteAndLevels() {
        val calls = mutableListOf<Pair<String, Map<String, Any>>>()
        val preview = ByteArrayOutputStream().apply {
            Bitmap.createBitmap(4, 3, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, this)
        }.toByteArray()
        val model = mapOf(
            "revision" to 1, "mode" to "draft", "fg" to -1, "muted" to -1, "close" to 65,
            "size" to 14.0, "fill" to -1, "surface" to 0,
            "items" to List(4) { mapOf("label" to "photo", "remove" to "remove", "image" to true,
                "open" to true, "preview" to preview) },
        )
        runTestOnUiThread {
            val context = instrumentation.targetContext
            val tray = NativeComposerStrip(context) { method, data -> calls.add(method to data) }
            tray.prepare(model, Typeface.DEFAULT, Typeface.DEFAULT).invoke()
            val width = (120 * context.resources.displayMetrics.density).toInt()
            val exact = View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY)
            tray.measure(exact, exact)
            tray.layout(0, 0, width, width)
            val scroll = tray.getChildAt(0) as HorizontalScrollView
            scroll.scrollTo(width, 0)
            assertTrue(scroll.scrollX > 0)
            val tile = (scroll.getChildAt(0) as ViewGroup).getChildAt(2) as ViewGroup
            val image = tile.getChildAt(0) as ViewGroup
            assertTrue(image.getChildAt(0) is ImageView)
            image.performClick()
            val remove = tile.getChildAt(1)
            assertEquals("android.widget.Button", remove.accessibilityClassName)
            assertTrue(remove.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null))
            assertEquals(2, calls.last().second["index"])
            val quote = model + mapOf("revision" to 2, "mode" to "quote", "items" to listOf(
                mapOf("label" to "masked", "hint" to "reply", "remove" to "clear", "icon" to 66)))
            tray.prepare(quote, Typeface.DEFAULT, Typeface.DEFAULT).invoke()
            remove.performClick()
            val row = (tray.getChildAt(0) as ViewGroup).getChildAt(0) as ViewGroup
            assertEquals("reply", row.getChildAt(1).contentDescription)
            val clear = row.getChildAt(2)
            clear.performClick()
            val notice = model + mapOf(
                "revision" to 3,
                "mode" to "readonly",
                "items" to listOf(mapOf("label" to "只读对话", "icon" to 67)),
            )
            tray.prepare(notice, Typeface.DEFAULT, Typeface.DEFAULT).invoke()
            val noticeRow = (tray.getChildAt(0) as ViewGroup).getChildAt(0) as ViewGroup
            assertEquals(2, noticeRow.childCount)
            assertEquals("只读对话", noticeRow.contentDescription)
            tray.dispose()
            clear.performClick()
            assertEquals(listOf("pick", "remove", "remove"), calls.map { it.first })
            assertEquals(2, calls.last().second["revision"])
            val levels = NativeComposerLevels(context)
            val data = mapOf("levels" to listOf(0, .25, .5, .75, 1), "label" to "recording", "fg" to -1)
            levels.render(data)
            levels.dispose()
            levels.render(data + ("label" to "late"))
            assertEquals("recording", levels.contentDescription)
        }
    }

    fun testDrawerFiltersScrollSelectionAndRetiredClicks() = runTestOnUiThread {
        val calls = mutableListOf<Pair<String, Map<String, Any>>>()
        val context = instrumentation.targetContext
        val strip = NativeComposerStrip(context) { method, args -> calls.add(method to args) }
        val labels = listOf("全部", "运行中", "待确认 1", "未读 2")
        val model = mapOf(
            "mode" to "filters", "revision" to 1, "selected" to 0, "size" to 22.0,
            "fg" to -1, "muted" to -1, "surface" to 0xff111111L, "fill" to 0x11000000,
            "items" to labels.map { mapOf("label" to it, "hint" to "筛选：$it") },
        )
        for (selected in listOf(-1, labels.size)) {
            try {
                strip.prepare(model + ("selected" to selected), Typeface.DEFAULT, Typeface.DEFAULT)
                fail("Out-of-range filter accepted")
            } catch (_: IllegalArgumentException) {
            }
        }
        strip.prepare(model, Typeface.DEFAULT, Typeface.DEFAULT).invoke()
        val width = (120 * context.resources.displayMetrics.density).toInt()
        val exact = View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY)
        strip.measure(exact, exact)
        strip.layout(0, 0, width, width)
        val scroll = strip.getChildAt(0) as HorizontalScrollView
        val row = scroll.getChildAt(0) as ViewGroup
        assertEquals(4, row.childCount)
        assertTrue(row.getChildAt(0).isSelected)
        scroll.scrollTo(width, 0)
        assertTrue(scroll.scrollX > 0)
        val old = row.getChildAt(3)
        assertFalse(old.isSelected)
        assertEquals("筛选：未读 2", old.contentDescription)
        assertEquals("android.widget.Button", old.accessibilityClassName)
        assertTrue(old.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null))
        assertEquals("pick", calls.single().first)
        assertEquals(mapOf("index" to 3, "revision" to 1, "event" to 1), calls.single().second)
        strip.prepare(model + mapOf("revision" to 2, "selected" to 3), Typeface.DEFAULT, Typeface.DEFAULT).invoke()
        assertFalse(row.getChildAt(0).isSelected)
        assertTrue(row.getChildAt(3).isSelected)
        old.performClick()
        val current = row.getChildAt(1)
        strip.dispose()
        current.performClick()
        assertEquals(1, calls.size)
    }

    fun testEffortLevelsScrollHighlightLockAndStaleRevision() = runTestOnUiThread {
        val calls = mutableListOf<Pair<String, Map<String, Any>>>()
        val context = instrumentation.targetContext
        val strip = NativeComposerStrip(context) { method, args -> calls.add(method to args) }
        val labels = listOf("默认", "低", "超高 (xhigh)", "超高 (ultra)", "最高", "persistent")
        val model = mapOf(
            "mode" to "levels", "revision" to 1, "selected" to 2, "enabled" to true,
            "size" to 13.0, "fg" to -1, "muted" to -1, "surface" to -1, "fill" to 0x11000000,
            "selectedFill" to 0x33000000, "selectedFg" to -1, "selectedStroke" to -65536,
            "items" to labels.map { mapOf("label" to it, "hint" to it) },
        )
        for (invalid in listOf(
            model + ("revision" to 0),
            model + ("selected" to -2),
            model + ("selected" to labels.size),
            model + ("enabled" to "yes"),
            model + ("items" to emptyList<Map<String, Any>>()),
            model + ("items" to listOf(mapOf("label" to 1), mapOf("label" to "x"))),
        )) {
            try {
                strip.prepare(invalid, Typeface.DEFAULT, Typeface.DEFAULT)
                fail("Invalid levels model accepted: $invalid")
            } catch (_: IllegalArgumentException) {
            }
        }
        strip.prepare(model, Typeface.DEFAULT, Typeface.DEFAULT).invoke()
        val density = context.resources.displayMetrics.density
        val width = (140 * density).toInt()
        val height = (40 * density).toInt()
        val exactW = View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY)
        val exactH = View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY)
        strip.measure(exactW, exactH)
        strip.layout(0, 0, width, height)
        val scroll = strip.getChildAt(0) as HorizontalScrollView
        val row = scroll.getChildAt(0) as ViewGroup
        assertEquals(labels.size, row.childCount)
        val selectedTile = row.getChildAt(2)
        assertTrue(selectedTile.isSelected)
        assertFalse(row.getChildAt(0).isSelected)
        assertEquals("超高 (xhigh)", selectedTile.contentDescription)
        assertEquals("android.widget.Button", selectedTile.accessibilityClassName)
        for (i in 0 until row.childCount) {
            assertEquals(row.getChildAt(0).top, row.getChildAt(i).top)
            assertEquals(row.getChildAt(0).bottom, row.getChildAt(i).bottom)
        }
        scroll.scrollTo((600 * density).toInt(), 0)
        assertTrue(scroll.scrollX > 0)

        assertTrue(selectedTile.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null))
        assertEquals(1, calls.size)
        assertEquals("pick", calls.last().first)
        assertEquals(mapOf("index" to 2, "revision" to 1, "event" to 1), calls.last().second)

        // A newer revision retires the old pills; a stale model cannot replace them.
        val retired = selectedTile
        strip.prepare(model + mapOf("revision" to 2, "selected" to 3), Typeface.DEFAULT, Typeface.DEFAULT).invoke()
        retired.performClick()
        assertEquals(1, calls.size)
        strip.prepare(model + mapOf("revision" to 1, "selected" to 0), Typeface.DEFAULT, Typeface.DEFAULT).invoke()
        assertTrue(row.getChildAt(3).isSelected)
        assertFalse(row.getChildAt(0).isSelected)

        // Locked selector keeps the highlight visible but never emits clicks.
        strip.prepare(model + mapOf("revision" to 3, "selected" to 3, "enabled" to false),
            Typeface.DEFAULT, Typeface.DEFAULT).invoke()
        val lockedTile = row.getChildAt(3)
        assertTrue(lockedTile.isSelected)
        assertFalse(row.getChildAt(2).isSelected)
        assertFalse(lockedTile.isEnabled)
        lockedTile.performClick()
        lockedTile.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null)
        assertEquals(1, calls.size)

        val lastTile = row.getChildAt(0)
        strip.dispose()
        lastTile.performClick()
        lockedTile.performClick()
        assertEquals(1, calls.size)
    }

    fun testComposerTrayRejectsMalformedModelsAndStaleRevisions() {
        val calls = mutableListOf<Pair<String, Map<String, Any>>>()
        fun png(width: Int, height: Int) = ByteArrayOutputStream().apply {
            Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, this)
        }.toByteArray()
        fun item(preview: ByteArray = png(4, 3), label: String = "photo") = mapOf(
            "label" to label, "remove" to "remove", "image" to true, "open" to true, "preview" to preview,
        )
        fun model(revision: Int = 1, mode: String = "draft", items: List<Map<String, Any>> = listOf(item())) = mapOf(
            "revision" to revision, "mode" to mode, "fg" to -1, "muted" to -1, "close" to 65,
            "size" to 14.0, "fill" to -1, "surface" to 0, "items" to items,
        )
        runTestOnUiThread {
            val tray = NativeComposerStrip(instrumentation.targetContext) { method, data -> calls.add(method to data) }
            for (invalid in listOf(
                model(revision = 0),
                model(mode = "bogus"),
                model(mode = "quote", items = listOf(item(), item())),
                model(items = listOf(item(ByteArray(256 * 1024 + 1)))),
                model(items = listOf(item(png(161, 1)))),
            )) {
                try {
                    tray.prepare(invalid, Typeface.DEFAULT, Typeface.DEFAULT)
                    fail()
                } catch (_: IllegalArgumentException) {
                }
            }
            // The text size is validated when the prepared render runs.
            for (size in listOf(0.0, -1.0, Double.NaN)) {
                try {
                    tray.prepare(model() + ("size" to size), Typeface.DEFAULT, Typeface.DEFAULT).invoke()
                    fail()
                } catch (_: IllegalArgumentException) {
                }
            }
            assertTrue(calls.isEmpty())
            fun row() = (tray.getChildAt(0) as HorizontalScrollView).getChildAt(0) as ViewGroup
            fun content(index: Int) = (row().getChildAt(index) as ViewGroup).getChildAt(0) as ViewGroup
            tray.prepare(model(), Typeface.DEFAULT, Typeface.DEFAULT).invoke()
            content(0).performClick()
            assertEquals(mapOf("index" to 0, "revision" to 1, "event" to 1), calls.last().second)
            // A newer revision retires the old tiles; a stale model cannot replace them.
            val stale = content(0)
            tray.prepare(model(revision = 2, items = listOf(item(), item())), Typeface.DEFAULT, Typeface.DEFAULT).invoke()
            stale.performClick()
            assertEquals(1, calls.size)
            assertEquals(2, row().childCount)
            tray.prepare(model(revision = 1, items = listOf(item(label = "stale"), item(label = "stale"))),
                Typeface.DEFAULT, Typeface.DEFAULT).invoke()
            assertEquals(2, row().childCount)
            assertEquals("photo", content(0).contentDescription)
            content(1).performClick()
            assertEquals(mapOf("index" to 1, "revision" to 2, "event" to 2), calls.last().second)
            // A duplicate of the current revision replaces the row without stacking tiles.
            tray.prepare(model(revision = 2, items = listOf(item(), item())), Typeface.DEFAULT, Typeface.DEFAULT).invoke()
            assertEquals(2, row().childCount)
            content(0).performClick()
            assertEquals(mapOf("index" to 0, "revision" to 2, "event" to 3), calls.last().second)
            assertEquals(listOf("pick", "pick", "pick"), calls.map { it.first })
            val last = content(0)
            tray.dispose()
            last.performClick()
            assertEquals(3, calls.size)
        }
    }
}

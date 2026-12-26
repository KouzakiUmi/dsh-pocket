package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.os.Build
import android.os.SystemClock
import android.test.InstrumentationTestCase
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.ListView
import android.widget.TextView
import kotlin.math.abs

@Suppress("DEPRECATION")
class NativeSessionListTest : InstrumentationTestCase() {

    private class HorizontalParent(context: Context) : FrameLayout(context) {
        private val slop = ViewConfiguration.get(context).scaledTouchSlop
        private var downX = 0f
        private var downY = 0f
        var interceptedHorizontal = false

        override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
            if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
                downX = ev.x
                downY = ev.y
            }
            if (ev.actionMasked == MotionEvent.ACTION_MOVE) {
                val dx = abs(ev.x - downX)
                val dy = abs(ev.y - downY)
                if (dx > slop * 2 && dx > dy * 2) {
                    interceptedHorizontal = true
                    return true
                }
            }
            return false
        }

        override fun onTouchEvent(event: MotionEvent): Boolean = true
    }

    private fun baseModel(
        viewEpoch: Int = 1,
        revision: Int = 1,
        filter: String = "all",
        rows: List<Map<String, Any?>> = emptyList(),
    ): Map<String, Any?> = mapOf(
        "viewEpoch" to viewEpoch,
        "revision" to revision,
        "filter" to filter,
        "fg" to 0xFF111827L,
        "secondary" to 0xFF374151L,
        "muted" to 0xFF6B7280L,
        "accent" to 0xFF2563EBL,
        "warning" to 0xFFB45309L,
        "surface" to 0xFFFFFFFFL,
        "onAccent" to 0xFFFFFFFFL,
        "selectedFill" to 0x222563EBL,
        "rowRadius" to 14.0,
        "pinIcon" to 0xe046,
        "chevronIcon" to 0xe007,
        "rows" to rows,
    )

    private fun session(
        key: Int,
        title: String,
        highlighted: Boolean = false,
        bold: Boolean = false,
        selecting: Boolean = false,
        selected: Boolean = false,
        running: Boolean = false,
        unread: Boolean = false,
        pinned: Boolean = false,
        indent: Double = 0.0,
        pending: String? = null,
        canLongPress: Boolean = true,
        semantics: String = title,
    ): Map<String, Any?> = mutableMapOf<String, Any?>(
        "key" to key,
        "kind" to "session",
        "title" to title,
        "semantics" to semantics,
        "highlighted" to highlighted,
        "bold" to bold,
        "selecting" to selecting,
        "selected" to selected,
        "running" to running,
        "unread" to unread,
        "pinned" to pinned,
        "indent" to indent,
        "canLongPress" to canLongPress,
    ).apply {
        if (pending != null) this["pending"] = pending
    }

    private fun context(): Context = ContextThemeWrapper(
        instrumentation.targetContext,
        android.R.style.Theme_Light_NoTitleBar,
    )

    private fun View.layoutAt(widthDp: Int = 360, heightDp: Int = 480) {
        val density = resources.displayMetrics.density
        measure(
            View.MeasureSpec.makeMeasureSpec((widthDp * density).toInt(), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec((heightDp * density).toInt(), View.MeasureSpec.EXACTLY),
        )
        layout(0, 0, measuredWidth, measuredHeight)
    }

    private fun findRowWithTitle(list: ListView, title: String): View? {
        for (i in 0 until list.childCount) {
            val child = list.getChildAt(i) ?: continue
            val label = child.findViewWithTag<TextView>("row-title")
            if (label != null && label.text.toString() == title) return child
        }
        return null
    }

    fun testGroupsLeadingFoldersMarkersAndAccessibility() = runTestOnUiThread {
        val calls = mutableListOf<Pair<String, Map<String, Any>>>()
        val view = NativeSessionList(context()) { method, args -> calls.add(method to args) }
        val rows = listOf(
            mapOf("key" to 1, "kind" to "leading", "title" to "DS Bot", "semantics" to "DS Bot, 未读", "icon" to 0xe0c4, "running" to true, "unreadCount" to 120),
            mapOf("key" to 2, "kind" to "header", "title" to "文件夹", "semantics" to "文件夹"),
            mapOf(
                "key" to 3, "kind" to "folder", "title" to "工作", "semantics" to "工作，2 个对话",
                "count" to 2, "open" to true, "icon" to 0xe002, "markColor" to 0xFF112233L, "emoji" to "🧪", "canLongPress" to true,
            ),
            session(4, "PinnedChild", highlighted = true, bold = true, pinned = true, indent = 30.0),
            session(5, "PendingRun", running = true, unread = true, pending = "待回答", selecting = true, selected = true),
            session(6, "PlainUnread", unread = true),
            mapOf("key" to 7, "kind" to "folder", "title" to "关闭", "count" to 0, "open" to false, "icon" to 0xe003, "canLongPress" to false),
            mapOf("key" to 8, "kind" to "folderEmpty", "title" to "还没有对话"),
            mapOf("key" to 9, "kind" to "empty", "title" to "没有运行中的对话", "icon" to 0xe06b),
        )
        view.render(baseModel(rows = rows), Typeface.DEFAULT, Typeface.DEFAULT)
        view.layoutAt(360, 700)

        val list = view.listView
        assertEquals(9, list.adapter.count)
        assertTrue(list.adapter.hasStableIds())
        assertEquals(1L, list.adapter.getItemId(0))
        assertEquals(9L, list.adapter.getItemId(8))
        assertEquals(6, (list.adapter as BaseAdapter).viewTypeCount)
        assertFalse(list.adapter.isEnabled(0))

        val leading = findRowWithTitle(list, "DS Bot")!!
        val badge = leading.findViewWithTag<TextView>("row-badge")!!
        assertEquals(View.VISIBLE, badge.visibility)
        assertEquals("99+", badge.text.toString())
        assertEquals(View.VISIBLE, leading.findViewWithTag<View>("row-running").visibility)

        val openFolder = findRowWithTitle(list, "工作")!!
        assertEquals(View.VISIBLE, openFolder.findViewWithTag<View>("row-emoji").visibility)
        assertEquals(View.GONE, openFolder.findViewWithTag<View>("row-folder-icon").visibility)
        assertEquals("2", openFolder.findViewWithTag<TextView>("row-count").text.toString())
        assertEquals(0f, openFolder.findViewWithTag<View>("row-chevron").rotation, 0.001f)
        val folderInfo = openFolder.createAccessibilityNodeInfo()
        val folderActionIds = folderInfo.actionList.map { it.id }
        assertTrue(AccessibilityNodeInfo.ACTION_COLLAPSE in folderActionIds)
        assertFalse(AccessibilityNodeInfo.ACTION_EXPAND in folderActionIds)
        if (Build.VERSION.SDK_INT >= 36) {
            assertEquals(AccessibilityNodeInfo.EXPANDED_STATE_FULL, folderInfo.expandedState)
        }
        assertEquals("android.widget.Button", folderInfo.className)

        val pinnedChild = findRowWithTitle(list, "PinnedChild")!!
        assertEquals(View.VISIBLE, pinnedChild.findViewWithTag<View>("row-pin").visibility)
        assertEquals(View.GONE, pinnedChild.findViewWithTag<View>("row-check-slot").visibility)
        // ListView owns direct-child View.isSelected during setupChild(); the row's
        // highlight state is rendered into its background and a11y node instead.
        assertTrue(pinnedChild.createAccessibilityNodeInfo().isSelected)

        val pendingRun = findRowWithTitle(list, "PendingRun")!!
        assertEquals("待回答", pendingRun.findViewWithTag<TextView>("row-pending").text.toString())
        assertEquals(View.VISIBLE, pendingRun.findViewWithTag<View>("row-pending").visibility)
        assertEquals(View.GONE, pendingRun.findViewWithTag<View>("row-running").visibility)
        assertEquals(View.GONE, pendingRun.findViewWithTag<View>("row-unread").visibility)
        assertEquals(View.VISIBLE, pendingRun.findViewWithTag<View>("row-check-slot").visibility)
        assertTrue(pendingRun.findViewWithTag<View>("row-check").isSelected)
        val checkInfo = pendingRun.createAccessibilityNodeInfo()
        assertTrue(checkInfo.isCheckable)
        assertTrue(checkInfo.isChecked)
        assertTrue(pendingRun.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null))
        assertEquals("tap", calls.last().first)
        assertEquals(4, calls.last().second["index"])
        assertEquals(5, calls.last().second["key"])

        val plainUnread = findRowWithTitle(list, "PlainUnread")!!
        assertEquals(View.VISIBLE, plainUnread.findViewWithTag<View>("row-unread").visibility)
        assertEquals(View.GONE, plainUnread.findViewWithTag<View>("row-running").visibility)

        val closedFolder = findRowWithTitle(list, "关闭")!!
        assertEquals(-90f, closedFolder.findViewWithTag<View>("row-chevron").rotation, 0.001f)
        assertEquals(View.GONE, closedFolder.findViewWithTag<View>("row-count").visibility)
        assertFalse(closedFolder.isLongClickable)
        assertFalse(closedFolder.performLongClick())
        val closedFolderInfo = closedFolder.createAccessibilityNodeInfo()
        val closedFolderActionIds = closedFolderInfo.actionList.map { it.id }
        assertTrue(AccessibilityNodeInfo.ACTION_EXPAND in closedFolderActionIds)
        assertFalse(AccessibilityNodeInfo.ACTION_COLLAPSE in closedFolderActionIds)
        if (Build.VERSION.SDK_INT >= 36) {
            assertEquals(AccessibilityNodeInfo.EXPANDED_STATE_COLLAPSED, closedFolderInfo.expandedState)
        }
        val emptyRow = findRowWithTitle(list, "没有运行中的对话")!!
        assertEquals(View.VISIBLE, emptyRow.findViewWithTag<View>("row-icon").visibility)
        assertFalse(emptyRow.isClickable)

        assertTrue(pendingRun.performAccessibilityAction(AccessibilityNodeInfo.ACTION_LONG_CLICK, null))
        assertEquals("longPress", calls.last().first)
        assertEquals(4, calls.last().second["index"])
        view.dispose()
    }

    fun testRecyclingResetsFlagsAndStableIds() = runTestOnUiThread {
        val view = NativeSessionList(context()) { _, _ -> }
        val initialRows = (0 until 120).map { i ->
            session(
                key = i + 1,
                title = "Row $i",
                running = i % 2 == 0,
                pinned = i % 3 == 0,
                selecting = true,
                selected = i % 4 == 0,
                indent = if (i % 5 == 0) 30.0 else 0.0,
            )
        }
        view.render(baseModel(rows = initialRows), Typeface.SERIF)
        view.layoutAt(360, 400)
        val list = view.listView
        val initialChildCount = list.childCount
        assertTrue("Expected viewport to recycle rows, childCount=$initialChildCount", initialChildCount in 1..30)

        list.setSelectionFromTop(60, 0)
        view.layoutAt(360, 400)
        val scrolledChildren = (0 until list.childCount).map { list.getChildAt(it) }
        assertTrue(list.firstVisiblePosition >= 50)

        // A non-overlapping jump leaves the old views in mActiveViews until after the
        // new range has already been filled, so none of them can be reused in that
        // pass. Step by less than a viewport to exercise real overlapping reuse.
        list.setSelectionFromTop(list.firstVisiblePosition + 2, 0)
        view.layoutAt(360, 400)
        val newChildren = (0 until list.childCount).map { list.getChildAt(it) }
        assertTrue(newChildren.any { candidate -> scrolledChildren.any { it === candidate } })
        for (i in 0 until list.childCount) {
            val child = list.getChildAt(i)
            val position = list.firstVisiblePosition + i
            val expected = initialRows[position]
            assertEquals(expected["title"], child.findViewWithTag<TextView>("row-title").text.toString())
            val runningVisibility = child.findViewWithTag<View>("row-running").visibility
            assertEquals(if (expected["running"] == true) View.VISIBLE else View.GONE, runningVisibility)
        }

        // Rebind to non-selecting model with no pins/running dots: recycled views must reset every flag.
        val resetRows = (0 until 120).map { i -> session(i + 1, "Clean $i") }
        view.render(baseModel(revision = 2, rows = resetRows), Typeface.SERIF)
        view.layoutAt(360, 400)
        for (i in 0 until list.childCount) {
            val child = list.getChildAt(i)
            assertEquals(View.GONE, child.findViewWithTag<View>("row-check-slot").visibility)
            assertEquals(View.GONE, child.findViewWithTag<View>("row-pin").visibility)
            assertEquals(View.GONE, child.findViewWithTag<View>("row-running").visibility)
            assertEquals(View.GONE, child.findViewWithTag<View>("row-pending").visibility)
            assertEquals(View.GONE, child.findViewWithTag<View>("row-unread").visibility)
            assertEquals(Typeface.SERIF, child.findViewWithTag<TextView>("row-title").typeface)
        }
        view.dispose()
    }

    fun testClickLongPressStaleRevisionPressEpochAndDisposeGuards() = runTestOnUiThread {
        val calls = mutableListOf<Pair<String, Map<String, Any>>>()
        val view = NativeSessionList(context()) { method, args -> calls.add(method to args) }
        val rows1 = listOf(session(11, "Alpha"), session(22, "Beta"))
        view.render(baseModel(revision = 1, rows = rows1))
        view.layoutAt()

        val list = view.listView
        val firstChild = list.getChildAt(0)
        assertTrue(firstChild.performClick())
        assertEquals(
            "tap" to mapOf("viewEpoch" to 1, "revision" to 1, "event" to 1, "index" to 0, "key" to 11),
            calls.single(),
        )
        assertTrue(firstChild.performLongClick())
        assertEquals("longPress", calls.last().first)
        assertEquals(2, calls.size)

        // Re-render updates active revision immediately: old holder cannot fire before re-layout.
        view.render(baseModel(revision = 2, rows = listOf(session(22, "Beta"), session(11, "Alpha"))))
        calls.clear()
        firstChild.performClick()
        firstChild.performLongClick()
        assertTrue(calls.isEmpty())

        // Touch started on old revision and released after new revision is rejected by MessagePress.
        view.render(baseModel(revision = 3, rows = rows1))
        view.layoutAt()
        val freshChild = list.getChildAt(0)
        val downTime = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, 40f, 20f, 0)
        val up = MotionEvent.obtain(downTime, downTime + 30, MotionEvent.ACTION_UP, 40f, 20f, 0)
        try {
            freshChild.dispatchTouchEvent(down)
            view.render(baseModel(revision = 4, rows = listOf(session(22, "Beta"), session(11, "Alpha"))))
            freshChild.dispatchTouchEvent(up)
        } finally {
            down.recycle()
            up.recycle()
        }
        assertTrue(calls.isEmpty())
        view.layoutAt()
        assertTrue(list.getChildAt(0).performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null))
        assertEquals(4, calls.single().second["revision"])
        assertEquals(22, calls.single().second["key"])

        // Lower revision within the active epoch is ignored (active epoch 1 is the
        // minimum valid epoch, so a valid lower epoch is checked after epoch 2 loads).
        calls.clear()
        view.render(baseModel(viewEpoch = 1, revision = 3, rows = listOf(session(99, "Wrong"))))
        assertEquals("Beta", list.getChildAt(0).findViewWithTag<TextView>("row-title").text.toString())
        assertTrue(calls.isEmpty())

        // Higher epoch accepted and long-press disabled on readOnly row.
        view.render(baseModel(viewEpoch = 2, revision = 5, rows = listOf(session(33, "ReadOnlyRow", canLongPress = false))))
        view.layoutAt()
        val readOnlyRow = list.getChildAt(0)
        assertFalse(readOnlyRow.isLongClickable)
        assertFalse(readOnlyRow.performLongClick())
        assertTrue(calls.isEmpty())
        // canLongPress=false blocks long-press only; readOnly sessions still emit tap.
        // Use the a11y entry point (MessagePress.nonTouch): inside runTestOnUiThread the
        // View.post queue never drains, so recycled holders can still hold a touch
        // release in MessagePress that a raw View.performClick() would consume.
        assertTrue(readOnlyRow.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null))
        assertEquals("tap", calls.last().first)
        assertEquals(2, calls.last().second["viewEpoch"])

        // Lower valid epoch is ignored even when its revision is higher.
        calls.clear()
        view.render(baseModel(viewEpoch = 1, revision = 100, rows = listOf(session(99, "Wrong"))))
        assertEquals("ReadOnlyRow", list.getChildAt(0).findViewWithTag<TextView>("row-title").text.toString())
        assertTrue(calls.isEmpty())

        calls.clear()
        val retired = list.getChildAt(0)
        view.dispose()
        view.render(baseModel(viewEpoch = 3, revision = 1, rows = rows1))
        assertFalse(retired.isClickable)
        assertFalse(retired.isLongClickable)
        assertFalse(retired.performClick())
        assertFalse(retired.performLongClick())
        assertTrue(calls.isEmpty())
    }

    fun testTouchTapLongPressVerticalScrollAndHorizontalParentCoexist() {
        val intent = Intent(instrumentation.targetContext, MessageTouchActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val activity = instrumentation.startActivitySync(intent)
        val calls = mutableListOf<Pair<String, Map<String, Any>>>()
        lateinit var parent: HorizontalParent
        lateinit var list: ListView
        try {
            runTestOnUiThread {
                parent = HorizontalParent(activity)
                val view = NativeSessionList(activity) { method, args -> calls.add(method to args) }
                view.render(
                    baseModel(rows = (0 until 60).map { i -> session(i + 1, "Touch $i") }),
                    Typeface.DEFAULT,
                )
                parent.addView(view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (320 * activity.resources.displayMetrics.density).toInt(), Gravity.TOP))
                activity.setContentView(parent)
            }
            instrumentation.waitForIdleSync()
            val slop = ViewConfiguration.get(activity).scaledTouchSlop.toFloat()

            fun rowPoint(): Pair<Float, Float> {
                val row = findRowWithTitle(list, "Touch 0") ?: list.getChildAt(0)
                val rect = android.graphics.Rect()
                row.getDrawingRect(rect)
                parent.offsetDescendantRectToMyCoords(row, rect)
                return Pair(rect.exactCenterX(), rect.exactCenterY())
            }

            runTestOnUiThread {
                list = parent.findViewWithTag("drawer-session-list")!!
            }

            // 1) Plain touch tap emits exactly one tap.
            runTestOnUiThread {
                val (x, y) = rowPoint()
                val downAt = SystemClock.uptimeMillis()
                val down = MotionEvent.obtain(downAt, downAt, MotionEvent.ACTION_DOWN, x, y, 0)
                val up = MotionEvent.obtain(downAt, downAt + 20, MotionEvent.ACTION_UP, x, y, 0)
                try {
                    parent.dispatchTouchEvent(down)
                    parent.dispatchTouchEvent(up)
                } finally {
                    down.recycle()
                    up.recycle()
                }
            }
            instrumentation.waitForIdleSync()
            assertEquals(1, calls.count { it.first == "tap" })
            assertTrue(calls.none { it.first == "longPress" })

            // 2) Real long hold emits longPress once and never a tap on release.
            calls.clear()
            val downAt = SystemClock.uptimeMillis()
            runTestOnUiThread {
                val (x, y) = rowPoint()
                val down = MotionEvent.obtain(downAt, SystemClock.uptimeMillis(), MotionEvent.ACTION_DOWN, x, y, 0)
                try {
                    parent.dispatchTouchEvent(down)
                } finally {
                    down.recycle()
                }
            }
            SystemClock.sleep(ViewConfiguration.getLongPressTimeout().toLong() + 350)
            runTestOnUiThread {
                val (x, y) = rowPoint()
                val up = MotionEvent.obtain(downAt, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, x, y, 0)
                try {
                    parent.dispatchTouchEvent(up)
                } finally {
                    up.recycle()
                }
            }
            instrumentation.waitForIdleSync()
            assertEquals(1, calls.count { it.first == "longPress" })
            assertEquals(0, calls.count { it.first == "tap" })

            // 3) Vertical drag is not intercepted by horizontal parent and scrolls native ListView without tap.
            calls.clear()
            runTestOnUiThread {
                val (x, y) = rowPoint()
                val startAt = SystemClock.uptimeMillis()
                val beforePosition = list.firstVisiblePosition
                val firstTop = list.getChildAt(0).top
                val stepPx = slop * 2f
                fun send(action: Int, dy: Float) {
                    val ev = MotionEvent.obtain(startAt, SystemClock.uptimeMillis(), action, x, y - dy, 0)
                    try {
                        parent.dispatchTouchEvent(ev)
                    } finally {
                        ev.recycle()
                    }
                }
                send(MotionEvent.ACTION_DOWN, 0f)
                for (step in 1..10) send(MotionEvent.ACTION_MOVE, step * stepPx)
                send(MotionEvent.ACTION_UP, 10 * stepPx)
                assertFalse(parent.interceptedHorizontal)
                assertTrue(list.firstVisiblePosition > beforePosition || list.getChildAt(0).top < firstTop)
            }
            instrumentation.waitForIdleSync()
            assertEquals(0, calls.count { it.first == "tap" })
            assertEquals(0, calls.count { it.first == "longPress" })

            // 4) Horizontal drag on row cancels native press and goes to horizontal parent.
            runTestOnUiThread {
                // setSelection only requests layout; settle Touch 0 at position 0
                // before taking its point, so DOWN lands on a visible row target
                // (otherwise mFirstTouchTarget is null and MOVE skips onIntercept).
                list.setSelectionFromTop(0, 0)
                list.measure(
                    View.MeasureSpec.makeMeasureSpec(list.width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(list.height, View.MeasureSpec.EXACTLY),
                )
                list.layout(list.left, list.top, list.right, list.bottom)
                val (x, y) = rowPoint()
                val startAt = SystemClock.uptimeMillis()
                fun send(action: Int, dx: Float) {
                    val ev = MotionEvent.obtain(startAt, SystemClock.uptimeMillis(), action, x + dx, y, 0)
                    try {
                        parent.dispatchTouchEvent(ev)
                    } finally {
                        ev.recycle()
                    }
                }
                send(MotionEvent.ACTION_DOWN, 0f)
                for (step in 1..6) send(MotionEvent.ACTION_MOVE, step * (slop * 0.75f))
                send(MotionEvent.ACTION_UP, slop * 4.5f)
                assertTrue(parent.interceptedHorizontal)
            }
            instrumentation.waitForIdleSync()
            assertTrue(calls.isEmpty())
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
        }
    }

    fun testInvalidModelsDoNotMutateRenderedList() = runTestOnUiThread {
        val calls = mutableListOf<Pair<String, Map<String, Any>>>()
        val view = NativeSessionList(context()) { method, args -> calls.add(method to args) }
        view.render(baseModel(revision = 1, rows = listOf(session(7, "Valid"))))
        view.layoutAt()
        val list = view.listView
        val child = list.getChildAt(0)

        val badModels = listOf(
            baseModel(viewEpoch = 0, revision = 2),
            baseModel(revision = 0),
            baseModel(revision = 2, rows = listOf(session(0, "BadKey"))),
            baseModel(revision = 2, rows = listOf(mapOf("key" to 3, "kind" to "mystery", "title" to "X"))),
            baseModel(revision = 2) + ("fg" to "not-color"),
            baseModel(revision = 2, rows = listOf(session(7, "MissingBold") - "bold")),
        )
        for (bad in badModels) {
            try {
                view.render(bad)
                fail("Expected IllegalArgumentException")
            } catch (_: IllegalArgumentException) {
                // Expected.
            }
        }
        assertEquals("Valid", child.findViewWithTag<TextView>("row-title").text.toString())
        assertTrue(child.performClick())
        assertEquals(1, calls.size)
        assertEquals(7, calls.single().second["key"])
        view.dispose()
    }
}

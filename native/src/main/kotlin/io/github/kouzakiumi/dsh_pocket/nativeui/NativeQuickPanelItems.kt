package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.Context
import android.graphics.Typeface
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import io.github.kouzakiumi.dsh_pocket.nativecore.R
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

internal data class NativeQuickPanelRow(
    val id: String,
    val label: String,
    val checked: Boolean,
)

internal data class NativeQuickPanelItemsModel(
    val viewEpoch: Int,
    val revision: Int,
    val rows: List<NativeQuickPanelRow>,
    val dragLabel: String,
    val moveUp: String,
    val moveDown: String,
    val fg: Int,
    val muted: Int,
    val card: Int,
    val accent: Int,
    val divider: Int,
) {
    companion object {
        val EXPECTED_IDS = listOf("web", "remote", "plugins", "engine", "settings", "settingsSearch", "features")
        private val EXPECTED_ID_SET = EXPECTED_IDS.toSet()
        private const val MAX_TEXT_LENGTH = 256

        private fun parseColor(map: Map<*, *>, key: String): Int? = when (val value = map[key]) {
            is Int -> value
            is Long -> value.takeIf { it in 0..0xffffffffL }?.toInt()
            else -> null
        }

        private fun parseText(map: Map<*, *>, key: String): String? =
            (map[key] as? String)?.takeIf { it.isNotBlank() && it.length <= MAX_TEXT_LENGTH }

        fun parse(value: Any?): NativeQuickPanelItemsModel? {
            val map = value as? Map<*, *> ?: return null
            val viewEpoch = (map["viewEpoch"] as? Int)?.takeIf { it >= 1 } ?: return null
            val revision = (map["revision"] as? Int)?.takeIf { it >= 0 } ?: return null
            val rawRows = map["rows"] as? List<*> ?: return null
            if (rawRows.size != EXPECTED_IDS.size) return null
            val rows = ArrayList<NativeQuickPanelRow>(EXPECTED_IDS.size)
            val seen = HashSet<String>(EXPECTED_IDS.size)
            for (raw in rawRows) {
                val item = raw as? Map<*, *> ?: return null
                val id = (item["id"] as? String)?.takeIf { it in EXPECTED_ID_SET } ?: return null
                val label = parseText(item, "label") ?: return null
                val checked = item["checked"] as? Boolean ?: return null
                if (!seen.add(id)) return null
                rows.add(NativeQuickPanelRow(id = id, label = label, checked = checked))
            }
            if (seen != EXPECTED_ID_SET) return null
            val dragLabel = parseText(map, "dragLabel") ?: return null
            val moveUp = parseText(map, "moveUp") ?: return null
            val moveDown = parseText(map, "moveDown") ?: return null
            val fg = parseColor(map, "fg") ?: return null
            val muted = parseColor(map, "muted") ?: return null
            val card = parseColor(map, "card") ?: return null
            val accent = parseColor(map, "accent") ?: return null
            val divider = parseColor(map, "divider") ?: return null
            return NativeQuickPanelItemsModel(
                viewEpoch = viewEpoch,
                revision = revision,
                rows = rows,
                dragLabel = dragLabel,
                moveUp = moveUp,
                moveDown = moveDown,
                fg = fg,
                muted = muted,
                card = card,
                accent = accent,
                divider = divider,
            )
        }
    }
}

private class QuickCheckMark(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val checkPath = Path()
    var checked: Boolean = false
        set(value) {
            field = value
            invalidate()
        }
    var accentColor: Int = Color.BLUE
        set(value) {
            field = value
            invalidate()
        }
    var mutedColor: Int = Color.GRAY
        set(value) {
            field = value
            invalidate()
        }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    private fun contrastOn(bg: Int): Int {
        val luminance = 0.299 * Color.red(bg) + 0.587 * Color.green(bg) + 0.114 * Color.blue(bg)
        return if (luminance > 155) Color.BLACK else Color.WHITE
    }

    override fun onDraw(canvas: Canvas) {
        val density = resources.displayMetrics.density
        val inset = density * 2f
        val radius = density * 5f
        rect.set(inset, inset, width - inset, height - inset)
        if (checked) {
            paint.style = Paint.Style.FILL
            paint.color = accentColor
            canvas.drawRoundRect(rect, radius, radius, paint)

            paint.style = Paint.Style.STROKE
            paint.strokeWidth = density * 2.2f
            paint.strokeCap = Paint.Cap.ROUND
            paint.strokeJoin = Paint.Join.ROUND
            paint.color = contrastOn(accentColor)
            val w = width.toFloat()
            val h = height.toFloat()
            checkPath.reset()
            checkPath.moveTo(w * 0.27f, h * 0.52f)
            checkPath.lineTo(w * 0.44f, h * 0.69f)
            checkPath.lineTo(w * 0.74f, h * 0.34f)
            canvas.drawPath(checkPath, paint)
        } else {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = density * 1.6f
            paint.color = mutedColor
            canvas.drawRoundRect(rect, radius, radius, paint)
        }
    }
}

private class DragGripView(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
    }
    var tintColor: Int = Color.GRAY
        set(value) {
            field = value
            invalidate()
        }

    init {
        isFocusable = false
    }

    override fun onDraw(canvas: Canvas) {
        val density = resources.displayMetrics.density
        paint.color = tintColor
        paint.strokeWidth = density * 2f
        val barHalfW = density * 8f
        val cx = width / 2f
        val cy = height / 2f
        val gap = density * 4.5f
        canvas.drawLine(cx - barHalfW, cy - gap, cx + barHalfW, cy - gap, paint)
        canvas.drawLine(cx - barHalfW, cy, cx + barHalfW, cy, paint)
        canvas.drawLine(cx - barHalfW, cy + gap, cx + barHalfW, cy + gap, paint)
    }
}

/**
 * Android-native quick panel items manager (`dsh/native/quick_panel_items`).
 *
 * Flutter retains the sheet title bar, outer frame, swipe-to-dismiss gesture,
 * and persistence. This view renders the 7 checkable, drag-sortable entries
 * with optimistic local updates guarded by `(viewEpoch, revision/seq)`, edge
 * auto-scrolling during drags, RTL support, dynamic font scaling, and TalkBack
 * check/move-up/move-down actions.
 */
class NativeQuickPanelItems(
    context: Context,
    private val action: (String, Map<String, Any>) -> Unit,
    private val onHeightChanged: (Double) -> Unit,
) : ScrollView(context) {

    private var model: NativeQuickPanelItemsModel? = null
    private var rendered = false
    private var activeEpoch = 0
    private var localSeq = 0
    private val localRows = ArrayList<NativeQuickPanelRow>(NativeQuickPanelItemsModel.EXPECTED_IDS.size)
    private var lastReportedHeightDp = -1.0
    private var initialized = false
    private var disposed = false

    private val body: LinearLayout
    internal val cardView: LinearLayout
    private val rowViews = HashMap<String, LinearLayout>(NativeQuickPanelItemsModel.EXPECTED_IDS.size)
    private val checkMarks = HashMap<String, QuickCheckMark>(NativeQuickPanelItemsModel.EXPECTED_IDS.size)
    private val labelViews = HashMap<String, TextView>(NativeQuickPanelItemsModel.EXPECTED_IDS.size)
    private val dragHandles = HashMap<String, DragGripView>(NativeQuickPanelItemsModel.EXPECTED_IDS.size)
    private val dividers = ArrayList<View>(NativeQuickPanelItemsModel.EXPECTED_IDS.size - 1)
    private var renderedOrder: List<String> = emptyList()

    // Active drag state.
    private var dragId: String? = null
    private var dragOriginIndex = -1
    private var dragTargetIndex = -1
    private var dragStartRawY = 0f
    private var dragLastRawY = 0f
    private var dragStartScrollY = 0
    private var dragStartViewportY = 0f
    private var autoScrollStep = 0

    private val reportRunnable = Runnable { measureAndReportHeight() }
    private val autoScrollRunnable = object : Runnable {
        override fun run() {
            if (disposed || dragId == null || autoScrollStep == 0) return
            val prevY = scrollY
            smoothScrollStep(autoScrollStep)
            if (scrollY == prevY) {
                autoScrollStep = 0
                return
            }
            updateDragPosition(dragLastRawY)
            postDelayed(this, AUTO_SCROLL_INTERVAL_MS)
        }
    }

    init {
        isVerticalScrollBarEnabled = true
        clipChildren = false
        clipToPadding = false
        body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            setPaddingRelative(dp(20), 0, dp(20), dp(16))
        }
        cardView = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            accessibilityDelegate = object : AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.collectionInfo = AccessibilityNodeInfo.CollectionInfo.obtain(
                        localRows.size,
                        1,
                        false,
                        AccessibilityNodeInfo.CollectionInfo.SELECTION_MODE_MULTIPLE,
                    )
                }
            }
        }
        body.addView(cardView, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        addView(body, LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        addOnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ ->
            if ((right - left) != (oldRight - oldLeft) || lastReportedHeightDp < 0) {
                scheduleHeightReport()
            }
        }
        initialized = true
    }

    private fun dp(value: Int) = (resources.displayMetrics.density * value).roundToInt()

    private fun cardDrawable(fill: Int) = GradientDrawable().apply {
        cornerRadius = dp(22).toFloat()
        setColor(fill)
    }

    private fun ensureRowViews() {
        if (rowViews.isNotEmpty()) return
        for (id in NativeQuickPanelItemsModel.EXPECTED_IDS) {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(52)
                setPaddingRelative(dp(16), dp(8), dp(4), dp(8))
                tag = id
                isFocusable = true
                setOnClickListener { handleToggle(id) }
            }
            val checkMark = QuickCheckMark(context)
            row.addView(
                checkMark,
                LinearLayout.LayoutParams(dp(22), dp(22)).apply {
                    marginEnd = dp(12)
                },
            )
            val label = TextView(context).apply {
                textSize = 15f
                setLineSpacing(dp(1).toFloat(), 1.12f)
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
            }
            row.addView(label, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            val handle = DragGripView(context).apply {
                tag = "$HANDLE_TAG_PREFIX$id"
                setOnTouchListener { _, event -> handleDragTouch(id, event) }
            }
            row.addView(handle, LinearLayout.LayoutParams(dp(48), dp(48)))

            rowViews[id] = row
            checkMarks[id] = checkMark
            labelViews[id] = label
            dragHandles[id] = handle
        }
        repeat(NativeQuickPanelItemsModel.EXPECTED_IDS.size - 1) {
            dividers.add(
                View(context).apply {
                    tag = DIVIDER_TAG
                    alpha = 0.45f
                },
            )
        }
    }

    fun render(data: Map<*, *>, font: Typeface = Typeface.DEFAULT) {
        if (disposed) return
        val next = NativeQuickPanelItemsModel.parse(data)
            ?: throw IllegalArgumentException("Invalid quick panel items model")
        if (rendered && next.viewEpoch < activeEpoch) return

        val isNewEpoch = !rendered || next.viewEpoch > activeEpoch
        if (isNewEpoch) {
            cancelDrag()
            if (rendered) clearRows()
            rendered = true
            activeEpoch = next.viewEpoch
            localSeq = next.revision
            localRows.clear()
            localRows.addAll(next.rows)
        } else if (next.revision >= localSeq) {
            localSeq = next.revision
            localRows.clear()
            localRows.addAll(next.rows)
        }
        model = next

        ensureRowViews()
        for (label in labelViews.values) label.typeface = font
        cardView.background = NativeCardStyle.from(data)?.drawable(cardView, next.card) ?: cardDrawable(next.card)
        rebuildOrderIfNeeded(next.divider)
        bindRows(next)
        scheduleHeightReport()
    }

    private fun rebuildOrderIfNeeded(dividerColor: Int) {
        val nextOrder = localRows.map { it.id }
        if (renderedOrder == nextOrder) {
            for (divider in dividers) divider.setBackgroundColor(dividerColor)
            return
        }
        renderedOrder = nextOrder
        cardView.removeAllViews()
        val dividerHeight = max(1, (resources.displayMetrics.density * 0.5f).roundToInt())
        nextOrder.forEachIndexed { index, id ->
            if (index > 0) {
                val divider = dividers[index - 1]
                divider.setBackgroundColor(dividerColor)
                cardView.addView(
                    divider,
                    LinearLayout.LayoutParams(MATCH_PARENT, dividerHeight).apply {
                        marginStart = dp(16)
                    },
                )
            }
            val row = rowViews.getValue(id)
            row.translationY = 0f
            row.translationZ = 0f
            row.elevation = 0f
            cardView.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
    }

    private fun bindRows(current: NativeQuickPanelItemsModel) {
        localRows.forEachIndexed { index, item ->
            val row = rowViews.getValue(item.id)
            val check = checkMarks.getValue(item.id)
            val label = labelViews.getValue(item.id)
            val handle = dragHandles.getValue(item.id)

            check.checked = item.checked
            check.accentColor = current.accent
            check.mutedColor = current.muted

            label.text = item.label
            label.setTextColor(current.fg)

            handle.tintColor = current.muted
            handle.contentDescription = current.dragLabel

            row.contentDescription = item.label
            val canMoveUp = index > 0
            val canMoveDown = index < localRows.lastIndex
            row.accessibilityDelegate = object : AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.className = CheckBox::class.java.name
                    info.isCheckable = true
                    info.isChecked = item.checked
                    info.collectionItemInfo = AccessibilityNodeInfo.CollectionItemInfo.obtain(
                        index,
                        1,
                        0,
                        1,
                        false,
                        item.checked,
                    )
                    if (canMoveUp) info.addAction(AccessibilityAction(ACTION_MOVE_UP, current.moveUp))
                    if (canMoveDown) info.addAction(AccessibilityAction(ACTION_MOVE_DOWN, current.moveDown))
                }

                override fun performAccessibilityAction(host: View, action: Int, args: android.os.Bundle?): Boolean {
                    if (disposed || current.viewEpoch != activeEpoch || dragId != null) return false
                    val currentIndex = localRows.indexOfFirst { it.id == item.id }
                    if (currentIndex >= 0) {
                        if (action == ACTION_MOVE_UP && currentIndex > 0) {
                            commitMove(item.id, currentIndex - 1)
                            return true
                        }
                        if (action == ACTION_MOVE_DOWN && currentIndex < localRows.lastIndex) {
                            commitMove(item.id, currentIndex + 1)
                            return true
                        }
                    }
                    return super.performAccessibilityAction(host, action, args)
                }
            }
        }
    }

    private fun handleToggle(id: String) {
        if (disposed || !rendered || dragId != null) return
        val current = model ?: return
        val index = localRows.indexOfFirst { it.id == id }
        if (index < 0) return
        val nextChecked = !localRows[index].checked
        localRows[index] = localRows[index].copy(checked = nextChecked)
        val seq = ++localSeq
        bindRows(current)
        action(
            "toggle",
            mapOf(
                "viewEpoch" to activeEpoch,
                "seq" to seq,
                "id" to id,
                "checked" to nextChecked,
            ),
        )
    }

    private fun commitMove(id: String, to: Int) {
        if (disposed || !rendered) return
        val current = model ?: return
        val from = localRows.indexOfFirst { it.id == id }
        if (from < 0) return
        val target = to.coerceIn(0, localRows.lastIndex)
        if (target == from) return
        val item = localRows.removeAt(from)
        localRows.add(target, item)
        val seq = ++localSeq
        rebuildOrderIfNeeded(current.divider)
        bindRows(current)
        scheduleHeightReport()
        action(
            "move",
            mapOf(
                "viewEpoch" to activeEpoch,
                "seq" to seq,
                "id" to id,
                "to" to target,
            ),
        )
    }

    private fun handleDragTouch(id: String, event: MotionEvent): Boolean {
        if (disposed || !rendered) return false
        val current = model ?: return false
        return when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (dragId != null) return false
                val index = localRows.indexOfFirst { it.id == id }
                if (index < 0) return false
                val row = rowViews.getValue(id)
                dragId = id
                dragOriginIndex = index
                dragTargetIndex = index
                dragStartRawY = event.rawY
                dragLastRawY = event.rawY
                dragStartScrollY = scrollY
                val handle = dragHandles.getValue(id)
                dragStartViewportY = cardView.top + row.top + handle.top + event.y - scrollY
                row.elevation = dp(6).toFloat()
                row.translationZ = dp(6).toFloat()
                row.setBackgroundColor(current.card)
                row.alpha = 0.94f
                requestDisallowInterceptTouchEvent(true)
                action(
                    "dragStart",
                    mapOf(
                        "viewEpoch" to activeEpoch,
                        "id" to id,
                    ),
                )
                true
            }
            MotionEvent.ACTION_MOVE -> {
                if (dragId != id) return false
                dragLastRawY = event.rawY
                updateDragPosition(event.rawY)
                updateEdgeAutoScroll(event.rawY)
                true
            }
            MotionEvent.ACTION_UP -> {
                if (dragId != id) return false
                updateDragPosition(event.rawY)
                val target = dragTargetIndex
                val origin = dragOriginIndex
                finishDragVisuals()
                if (target != origin) {
                    commitMove(id, target)
                }
                true
            }
            MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> {
                if (dragId != id) return false
                cancelDrag()
                true
            }
            else -> false
        }
    }

    private fun updateDragPosition(rawY: Float) {
        val activeId = dragId ?: return
        val activeRow = rowViews[activeId] ?: return
        val deltaY = (rawY - dragStartRawY) + (scrollY - dragStartScrollY)
        activeRow.translationY = deltaY

        // Wrapped labels have different heights. Move past a neighbour when
        // the leading edge of the dragged row crosses that neighbour's centre.
        var nextTarget = dragOriginIndex
        val leadingEdge = if (deltaY > 0) activeRow.bottom + deltaY else activeRow.top + deltaY
        val direction = if (deltaY > 0) 1 else -1
        while (nextTarget + direction in localRows.indices) {
            val neighbour = rowViews.getValue(localRows[nextTarget + direction].id)
            val center = (neighbour.top + neighbour.bottom) / 2f
            if ((leadingEdge - center) * direction < 0) break
            nextTarget += direction
        }
        dragTargetIndex = nextTarget
        val slotStep = (activeRow.height + dividers.first().height).toFloat()

        localRows.forEachIndexed { index, item ->
            if (item.id == activeId) return@forEachIndexed
            val row = rowViews[item.id] ?: return@forEachIndexed
            row.translationY = when {
                dragOriginIndex < nextTarget && index in (dragOriginIndex + 1)..nextTarget -> -slotStep
                dragOriginIndex > nextTarget && index in nextTarget until dragOriginIndex -> slotStep
                else -> 0f
            }
        }
    }

    private fun updateEdgeAutoScroll(rawY: Float) {
        if (height <= 0) return
        val localY = dragStartViewportY + (rawY - dragStartRawY)
        val edgeZone = minOf(dp(48).toFloat(), height / 2f)
        val maxStep = dp(8).toFloat()
        val wasScrolling = autoScrollStep != 0
        autoScrollStep = when {
            localY < edgeZone -> {
                val ratio = ((edgeZone - localY) / edgeZone).coerceIn(0f, 1f)
                -max(1, (ratio * maxStep).roundToInt())
            }
            localY > height - edgeZone -> {
                val ratio = ((localY - (height - edgeZone)) / edgeZone).coerceIn(0f, 1f)
                max(1, (ratio * maxStep).roundToInt())
            }
            else -> 0
        }
        // Frequent MOVE events must not keep postponing the next frame.
        if (autoScrollStep == 0) {
            removeCallbacks(autoScrollRunnable)
        } else if (!wasScrolling) {
            postDelayed(autoScrollRunnable, AUTO_SCROLL_INTERVAL_MS)
        }
    }

    private fun smoothScrollStep(delta: Int) {
        val contentHeight = getChildAt(0)?.height ?: return
        val maxScroll = max(0, contentHeight - height)
        val nextScroll = (scrollY + delta).coerceIn(0, maxScroll)
        scrollTo(0, nextScroll)
    }

    private fun finishDragVisuals() {
        removeCallbacks(autoScrollRunnable)
        autoScrollStep = 0
        dragId = null
        dragOriginIndex = -1
        dragTargetIndex = -1
        for (row in rowViews.values) {
            row.translationY = 0f
            row.translationZ = 0f
            row.elevation = 0f
            row.background = null
            row.alpha = 1f
        }
        requestDisallowInterceptTouchEvent(false)
    }

    private fun cancelDrag() {
        if (dragId == null) return
        finishDragVisuals()
    }

    private fun scheduleHeightReport() {
        if (!initialized || disposed) return
        removeCallbacks(reportRunnable)
        post(reportRunnable)
    }

    private fun measureAndReportHeight() {
        if (disposed) return
        val w = width
        if (w <= 0 || model == null) return
        body.measure(
            MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED),
        )
        val nextDp = body.measuredHeight / resources.displayMetrics.density.toDouble()
        if (nextDp > 0 && abs(nextDp - lastReportedHeightDp) >= 0.5) {
            lastReportedHeightDp = nextDp
            onHeightChanged(nextDp)
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        for (label in labelViews.values) {
            label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        }
        lastReportedHeightDp = -1.0
        requestLayout()
        scheduleHeightReport()
    }

    override fun onDetachedFromWindow() {
        cancelDrag()
        removeCallbacks(reportRunnable)
        super.onDetachedFromWindow()
    }

    fun dispose() {
        disposed = true
        cancelDrag()
        removeCallbacks(reportRunnable)
        clearRows()
    }

    private fun clearRows() {
        // Invalidate queued input before the same IDs appear in another epoch.
        for (row in rowViews.values) {
            row.cancelPendingInputEvents()
            row.setOnClickListener(null)
            row.accessibilityDelegate = null
        }
        for (handle in dragHandles.values) handle.setOnTouchListener(null)
        rowViews.clear()
        checkMarks.clear()
        labelViews.clear()
        dragHandles.clear()
        dividers.clear()
        renderedOrder = emptyList()
    }

    internal companion object {
        const val DIVIDER_TAG = "divider"
        const val HANDLE_TAG_PREFIX = "drag-handle-"
        const val AUTO_SCROLL_INTERVAL_MS = 16L
        val ACTION_MOVE_UP = R.id.quick_panel_move_up
        val ACTION_MOVE_DOWN = R.id.quick_panel_move_down
    }
}

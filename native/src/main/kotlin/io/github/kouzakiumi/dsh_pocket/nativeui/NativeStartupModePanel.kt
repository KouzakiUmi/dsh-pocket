package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

internal data class NativeStartupModeRow(
    val id: String,
    val title: String,
)

internal data class NativeStartupModeModel(
    val viewEpoch: Int,
    val revision: Int,
    val loaded: Boolean,
    val selected: String,
    val reselectWork: Boolean,
    val title: String,
    val rows: List<NativeStartupModeRow>,
    val fg: Int,
    val muted: Int,
    val accent: Int,
    val divider: Int,
    val track: Int,
    val thumb: Int,
) {
    fun accepts(next: NativeStartupModeModel): Boolean =
        next.viewEpoch > viewEpoch || (next.viewEpoch == viewEpoch && next.revision >= revision)

    fun select(epoch: Int, id: String, tap: Boolean): NativeStartupModeModel? {
        if (!loaded || epoch != viewEpoch || rows.none { it.id == id }) return null
        // Only a tap can confirm the placeholder. Consume that permission
        // immediately so double taps cannot skip a sequence before Dart replies.
        if (id == selected && !(tap && id == "work" && reselectWork)) return null
        return copy(selected = id, revision = revision + 1, reselectWork = false)
    }

    companion object {
        private val ENUM_ORDER = listOf("work", "companion", "tavern")
        private const val MAX_TITLE_LENGTH = 256
        private const val MAX_LABEL_LENGTH = 128

        private fun parseColor(map: Map<*, *>, key: String): Int? = when (val value = map[key]) {
            is Int -> value
            is Long -> value.takeIf { it in 0..0xffffffffL }?.toInt()
            else -> null
        }

        private fun parseText(map: Map<*, *>, key: String, maxLen: Int): String? =
            (map[key] as? String)?.takeIf { it.isNotBlank() && it.length <= maxLen }

        fun parse(value: Any?): NativeStartupModeModel? {
            val map = value as? Map<*, *> ?: return null
            val viewEpoch = (map["viewEpoch"] as? Int)?.takeIf { it >= 1 } ?: return null
            val revision = (map["revision"] as? Int)?.takeIf { it >= 0 } ?: return null
            val loaded = map["loaded"] as? Boolean ?: return null
            val reselectWork = map["reselectWork"] as? Boolean ?: return null
            val title = parseText(map, "title", MAX_TITLE_LENGTH) ?: return null
            val rawRows = map["rows"] as? List<*> ?: return null
            if (rawRows.size !in 2..ENUM_ORDER.size) return null
            val rows = ArrayList<NativeStartupModeRow>(rawRows.size)
            var lastOrder = -1
            for (raw in rawRows) {
                val item = raw as? Map<*, *> ?: return null
                val id = item["id"] as? String ?: return null
                val order = ENUM_ORDER.indexOf(id)
                if (order < 0 || order <= lastOrder) return null
                lastOrder = order
                val label = parseText(item, "title", MAX_LABEL_LENGTH) ?: return null
                rows.add(NativeStartupModeRow(id = id, title = label))
            }
            if (rows.first().id != "work") return null
            val selected = (map["selected"] as? String)?.takeIf { id -> rows.any { it.id == id } }
                ?: return null
            val fg = parseColor(map, "fg") ?: return null
            val muted = parseColor(map, "muted") ?: return null
            val accent = parseColor(map, "accent") ?: return null
            val divider = parseColor(map, "divider") ?: return null
            val track = parseColor(map, "track") ?: return null
            val thumb = parseColor(map, "thumb") ?: return null
            return NativeStartupModeModel(
                viewEpoch = viewEpoch,
                revision = revision,
                loaded = loaded,
                selected = selected,
                reselectWork = reselectWork,
                title = title,
                rows = rows,
                fg = fg,
                muted = muted,
                accent = accent,
                divider = divider,
                track = track,
                thumb = thumb,
            )
        }
    }
}

/**
 * Capsule segmented control matching `SegmentedPill` in Flutter:
 * equal-width segments, sliding stadium thumb, single-line auto-scaling labels,
 * tap and horizontal drag-to-select without stealing vertical scrolls, RTL
 * slot mirroring, and per-segment RadioButton accessibility nodes.
 */
internal class StartupModePill(
    context: Context,
    private val onTapSegment: (Int, String) -> Unit,
    private val onDragSelect: (Int, String) -> Unit,
) : ViewGroup(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    var uiFont: Typeface = Typeface.DEFAULT
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
    }
    private val rect = RectF()
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val insetPx = dpF(3f)
    private val labelPadPx = dpF(14f)

    private var rows: List<NativeStartupModeRow> = emptyList()
    private var boundEpoch = 0
    private var selectedIndex = 0
    private var interactive = false
    private var fgColor = Color.BLACK
    private var mutedColor = Color.DKGRAY
    private var accentColor = Color.BLUE
    private var dividerColor = Color.LTGRAY
    private var trackColor = Color.LTGRAY
    private var thumbColor = Color.WHITE

    private var downX = 0f
    private var downY = 0f
    private var dragThumbLeft: Float? = null
    private var dragging = false
    internal val segmentViews = ArrayList<View>(3)

    init {
        setWillNotDraw(false)
    }

    private fun dpF(value: Float) = resources.displayMetrics.density * value
    private fun spF(value: Float) = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_SP,
        value,
        resources.displayMetrics,
    )

    private fun baseTextSizePx() = spF(13.5f)

    private fun isRtl() = layoutDirection == View.LAYOUT_DIRECTION_RTL

    private fun visualSlotFor(logicalIndex: Int): Int {
        val n = rows.size
        return if (isRtl()) (n - 1 - logicalIndex) else logicalIndex
    }

    private fun logicalIndexForVisual(visualSlot: Int): Int {
        val n = rows.size
        val clamped = visualSlot.coerceIn(0, max(0, n - 1))
        return if (isRtl()) (n - 1 - clamped) else clamped
    }

    fun bind(model: NativeStartupModeModel) {
        val epoch = model.viewEpoch
        val rebuildNodes = epoch != boundEpoch || rows.map { it.id } != model.rows.map { it.id }
        boundEpoch = epoch
        rows = model.rows
        selectedIndex = rows.indexOfFirst { it.id == model.selected }.coerceAtLeast(0)
        interactive = model.loaded
        fgColor = model.fg
        mutedColor = model.muted
        accentColor = model.accent
        dividerColor = model.divider
        trackColor = model.track
        thumbColor = model.thumb
        alpha = if (interactive) 1f else 0.5f

        if (rebuildNodes) {
            cancelDrag()
            clearNodes()
            rows.forEach { row ->
                val node = View(context).apply {
                    tag = row.id
                    isFocusable = true
                    isClickable = interactive
                    isEnabled = interactive
                    setOnClickListener { onTapSegment(epoch, row.id) }
                }
                segmentViews.add(node)
                addView(node, LayoutParams(MATCH_PARENT, MATCH_PARENT))
            }
        }
        accessibilityDelegate = object : AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.collectionInfo = AccessibilityNodeInfo.CollectionInfo.obtain(
                    1,
                    rows.size,
                    false,
                    AccessibilityNodeInfo.CollectionInfo.SELECTION_MODE_SINGLE,
                )
            }
        }
        rows.forEachIndexed { index, row ->
            val node = segmentViews[index]
            val selected = index == selectedIndex
            node.isEnabled = interactive
            node.isClickable = interactive
            node.contentDescription = row.title
            node.accessibilityDelegate = object : AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.className = RadioButton::class.java.name
                    info.contentDescription = host.contentDescription
                    info.isCheckable = true
                    info.isChecked = selected
                    info.collectionItemInfo = AccessibilityNodeInfo.CollectionItemInfo.obtain(
                        0,
                        1,
                        index,
                        1,
                        false,
                        selected,
                    )
                }
            }
        }
        requestLayout()
        invalidate()
    }

    fun clearNodes() {
        for (node in segmentViews) node.setOnClickListener(null)
        removeAllViews()
        segmentViews.clear()
    }

    fun naturalWidthPx(): Int {
        if (rows.isEmpty()) return 0
        textPaint.typeface = Typeface.create(uiFont, Typeface.BOLD)
        textPaint.textSize = baseTextSizePx()
        var widest = 0f
        for (row in rows) {
            widest = max(widest, textPaint.measureText(row.title))
        }
        return (rows.size * (widest + 2f * labelPadPx) + 2f * insetPx).roundToInt()
    }

    fun desiredHeightPx(): Int {
        textPaint.typeface = Typeface.create(uiFont, Typeface.BOLD)
        textPaint.textSize = baseTextSizePx()
        val fm = textPaint.fontMetrics
        val lineH = fm.descent - fm.ascent
        return max(dpF(36f), lineH + 2f * insetPx + dpF(14f)).roundToInt()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED) {
            naturalWidthPx()
        } else {
            MeasureSpec.getSize(widthMeasureSpec)
        }
        val h = resolveSize(desiredHeightPx(), heightMeasureSpec)
        val n = segmentViews.size
        if (n > 0) {
            val segW = max(0f, (w - 2f * insetPx) / n)
            val segH = max(0, (h - 2f * insetPx).roundToInt())
            val wSpec = MeasureSpec.makeMeasureSpec(segW.roundToInt(), MeasureSpec.EXACTLY)
            val hSpec = MeasureSpec.makeMeasureSpec(segH, MeasureSpec.EXACTLY)
            for (node in segmentViews) node.measure(wSpec, hSpec)
        }
        setMeasuredDimension(w, h)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val n = segmentViews.size
        if (n == 0) return
        val w = (r - l).toFloat()
        val h = (b - t).toFloat()
        val segW = max(0f, (w - 2f * insetPx) / n)
        val top = insetPx.roundToInt()
        val bottom = max(top, (h - insetPx).roundToInt())
        segmentViews.forEachIndexed { index, node ->
            val visual = visualSlotFor(index)
            val left = (insetPx + visual * segW).roundToInt()
            val right = (insetPx + (visual + 1) * segW).roundToInt()
            node.layout(left, top, right, bottom)
        }
    }

    private fun currentVisualIndex(segW: Float): Int {
        val n = rows.size
        if (n == 0 || segW <= 0f) return 0
        val left = dragThumbLeft ?: return visualSlotFor(selectedIndex)
        return ((left - insetPx) / segW).roundToInt().coerceIn(0, n - 1)
    }

    override fun onDraw(canvas: Canvas) {
        val n = rows.size
        if (n == 0 || width <= 0 || height <= 0) return
        val w = width.toFloat()
        val h = height.toFloat()
        val segW = max(1f, (w - 2f * insetPx) / n)

        // Track stadium
        val trackRadius = h / 2f
        paint.style = Paint.Style.FILL
        paint.color = trackColor
        rect.set(0f, 0f, w, h)
        canvas.drawRoundRect(rect, trackRadius, trackRadius, paint)

        // Sliding thumb stadium
        val restLeft = insetPx + visualSlotFor(selectedIndex) * segW
        val thumbLeft = (dragThumbLeft ?: restLeft).coerceIn(insetPx, insetPx + (n - 1) * segW)
        val thumbH = max(0f, h - 2f * insetPx)
        val thumbRadius = thumbH / 2f
        rect.set(thumbLeft, insetPx, thumbLeft + segW, h - insetPx)
        paint.color = thumbColor
        canvas.drawRoundRect(rect, thumbRadius, thumbRadius, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = max(1f, dpF(0.6f))
        paint.color = dividerColor
        canvas.drawRoundRect(rect, thumbRadius, thumbRadius, paint)

        // Single-line labels, scaled down uniformly if any label would overflow.
        val maxLabelW = max(1f, segW - dpF(12f))
        var labelSize = baseTextSizePx()
        textPaint.typeface = Typeface.create(uiFont, Typeface.BOLD)
        textPaint.textSize = labelSize
        var widest = 0f
        for (row in rows) widest = max(widest, textPaint.measureText(row.title))
        if (widest > maxLabelW) {
            // Even 9sp can overlap adjacent segments in a narrow, scaled translation.
            labelSize *= maxLabelW / widest
        }
        val activeVisual = currentVisualIndex(segW)
        rows.forEachIndexed { index, row ->
            val visual = visualSlotFor(index)
            val isActive = visual == activeVisual
            textPaint.typeface = Typeface.create(
                uiFont,
                if (isActive) Typeface.BOLD else Typeface.NORMAL,
            )
            textPaint.textSize = labelSize
            textPaint.color = if (isActive) fgColor else mutedColor
            val fm = textPaint.fontMetrics
            val baseline = h / 2f - (fm.ascent + fm.descent) / 2f
            val cx = insetPx + (visual + 0.5f) * segW
            canvas.drawText(row.title, cx, baseline, textPaint)
        }
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (!interactive || rows.isEmpty()) return false
        return when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x
                downY = ev.y
                dragging = false
                false
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = abs(ev.x - downX)
                val dy = abs(ev.y - downY)
                if (dx > touchSlop && dx > dy) {
                    startDrag(ev.x)
                    true
                } else {
                    // Let vertical ScrollView claim vertical drags.
                    false
                }
            }
            else -> false
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!interactive || rows.isEmpty()) return false
        return handleDragGesture(event)
    }

    internal fun handleDragGesture(event: MotionEvent): Boolean {
        if (!interactive || rows.isEmpty()) return false
        val n = rows.size
        val segW = max(1f, (width - 2f * insetPx) / n)
        return when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                dragging = false
                true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = abs(event.x - downX)
                val dy = abs(event.y - downY)
                if (!dragging) {
                    if (dx > touchSlop && dx > dy) {
                        startDrag(event.x)
                    } else if (dy > touchSlop && dy >= dx) {
                        return false
                    }
                }
                if (dragging) {
                    val left = (event.x - segW / 2f).coerceIn(insetPx, insetPx + (n - 1) * segW)
                    dragThumbLeft = left
                    invalidate()
                }
                true
            }
            MotionEvent.ACTION_UP -> {
                if (dragging) {
                    // A quick swipe can cross another boundary after the last MOVE.
                    val targetVisual = ((event.x - insetPx) / segW).toInt()
                    val targetLogical = logicalIndexForVisual(targetVisual)
                    val targetId = rows[targetLogical].id
                    val epoch = boundEpoch
                    finishDrag()
                    onDragSelect(epoch, targetId)
                    true
                } else {
                    false
                }
            }
            MotionEvent.ACTION_CANCEL -> {
                cancelDrag()
                true
            }
            else -> false
        }
    }

    private fun startDrag(x: Float) {
        val n = rows.size
        val segW = max(1f, (width - 2f * insetPx) / n)
        dragging = true
        dragThumbLeft = (x - segW / 2f).coerceIn(insetPx, insetPx + (n - 1) * segW)
        parent?.requestDisallowInterceptTouchEvent(true)
        invalidate()
    }

    private fun finishDrag() {
        dragging = false
        dragThumbLeft = null
        parent?.requestDisallowInterceptTouchEvent(false)
        invalidate()
    }

    fun cancelDrag() {
        if (!dragging && dragThumbLeft == null) return
        finishDrag()
    }
}

/**
 * Android-native startup mode segmented selector (`dsh/native/startup_mode`).
 *
 * Mirrors `SettingsSegmentTile` + `SegmentedPill`: inline on wide screens and
 * stacked on narrow/large-font layouts, equal-width capsule segments with tap
 * and horizontal drag-to-select (without stealing vertical scroll), RTL slot
 * mirroring, TalkBack RadioButton semantics, continuous optimistic selection,
 * `reselectWork` support on tap, and strict epoch/dispose isolation.
 */
class NativeStartupModePanel(
    context: Context,
    private val action: (String, Map<String, Any>) -> Unit,
    private val onHeightChanged: (Double) -> Unit,
) : LinearLayout(context) {

    private var model: NativeStartupModeModel? = null
    private var lastReportedHeightDp = -1.0
    private var initialized = false
    private var disposed = false
    private var inlineLayout = false

    internal val titleView: TextView
    internal val pillView: StartupModePill
    private val reportRunnable = Runnable { measureAndReportHeight() }

    init {
        orientation = VERTICAL
        setBackgroundColor(Color.TRANSPARENT)
        setPaddingRelative(dp(16), dp(8), dp(16), dp(8))

        titleView = TextView(context).apply {
            textSize = 15f
            setLineSpacing(dp(1).toFloat(), 1.12f)
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            accessibilityDelegate = object : AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        info.isHeading = true
                    }
                }
            }
        }
        pillView = StartupModePill(
            context,
            onTapSegment = { boundEpoch, id -> select(boundEpoch, id, tap = true) },
            onDragSelect = { boundEpoch, id -> select(boundEpoch, id, tap = false) },
        )
        addView(titleView, LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        addView(pillView, LayoutParams(WRAP_CONTENT, WRAP_CONTENT))

        addOnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ ->
            if ((right - left) != (oldRight - oldLeft) || lastReportedHeightDp < 0) {
                scheduleHeightReport()
            }
        }
        initialized = true
    }

    private fun dp(value: Int) = (resources.displayMetrics.density * value).roundToInt()

    fun render(data: Map<*, *>, font: Typeface = Typeface.DEFAULT) {
        if (disposed) return
        val next = NativeStartupModeModel.parse(data)
            ?: throw IllegalArgumentException("Invalid startup mode model")
        if (model?.accepts(next) == false) return
        model = next
        titleView.typeface = font
        pillView.uiFont = font
        titleView.text = next.title
        titleView.setTextColor(next.fg)
        pillView.bind(next)
        requestLayout()
        scheduleHeightReport()
    }

    private fun select(epoch: Int, id: String, tap: Boolean) {
        if (disposed) return
        val next = model?.select(epoch, id, tap) ?: return
        model = next
        pillView.bind(next)
        action("select", mapOf("viewEpoch" to epoch, "seq" to next.revision, "id" to id))
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val widthMode = MeasureSpec.getMode(widthMeasureSpec)
        val widthSize = MeasureSpec.getSize(widthMeasureSpec)
        val contentW = if (widthMode == MeasureSpec.UNSPECIFIED) {
            Int.MAX_VALUE
        } else {
            max(0, widthSize - paddingLeft - paddingRight)
        }
        val titleWidthSpec = if (widthMode == MeasureSpec.UNSPECIFIED) {
            MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        } else {
            MeasureSpec.makeMeasureSpec(contentW, MeasureSpec.AT_MOST)
        }
        val unspec = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        titleView.measure(titleWidthSpec, unspec)
        val pillNaturalW = pillView.naturalWidthPx()
        val gapPx = dp(16)
        inlineLayout = widthMode != MeasureSpec.UNSPECIFIED &&
            titleView.measuredWidth + gapPx + pillNaturalW <= contentW

        val contentH: Int
        if (inlineLayout) {
            pillView.measure(MeasureSpec.makeMeasureSpec(pillNaturalW, MeasureSpec.EXACTLY), unspec)
            contentH = max(titleView.measuredHeight, pillView.measuredHeight)
        } else {
            val pillW = if (widthMode == MeasureSpec.UNSPECIFIED) pillNaturalW else contentW
            pillView.measure(MeasureSpec.makeMeasureSpec(pillW, MeasureSpec.EXACTLY), unspec)
            contentH = titleView.measuredHeight + dp(8) + pillView.measuredHeight
        }
        val resolvedW = resolveSize(
            (if (widthMode == MeasureSpec.UNSPECIFIED) max(titleView.measuredWidth, pillNaturalW) else contentW) +
                paddingLeft + paddingRight,
            widthMeasureSpec,
        )
        val resolvedH = resolveSize(contentH + paddingTop + paddingBottom, heightMeasureSpec)
        setMeasuredDimension(resolvedW, resolvedH)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val isRtl = layoutDirection == View.LAYOUT_DIRECTION_RTL
        val start = paddingLeft
        val end = (r - l) - paddingRight
        val top = paddingTop
        val contentH = max(0, (b - t) - paddingTop - paddingBottom)

        if (inlineLayout) {
            val titleTop = top + (contentH - titleView.measuredHeight) / 2
            val pillTop = top + (contentH - pillView.measuredHeight) / 2
            if (isRtl) {
                titleView.layout(end - titleView.measuredWidth, titleTop, end, titleTop + titleView.measuredHeight)
                pillView.layout(start, pillTop, start + pillView.measuredWidth, pillTop + pillView.measuredHeight)
            } else {
                titleView.layout(start, titleTop, start + titleView.measuredWidth, titleTop + titleView.measuredHeight)
                pillView.layout(end - pillView.measuredWidth, pillTop, end, pillTop + pillView.measuredHeight)
            }
        } else {
            val titleLeft = if (isRtl) end - titleView.measuredWidth else start
            titleView.layout(titleLeft, top, titleLeft + titleView.measuredWidth, top + titleView.measuredHeight)
            val pillTop = top + titleView.measuredHeight + dp(8)
            pillView.layout(start, pillTop, start + pillView.measuredWidth, pillTop + pillView.measuredHeight)
        }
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
        measure(
            MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED),
        )
        val nextDp = measuredHeight / resources.displayMetrics.density.toDouble()
        if (nextDp > 0 && abs(nextDp - lastReportedHeightDp) >= 0.5) {
            lastReportedHeightDp = nextDp
            onHeightChanged(nextDp)
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        lastReportedHeightDp = -1.0
        requestLayout()
        scheduleHeightReport()
    }

    override fun onDetachedFromWindow() {
        pillView.cancelDrag()
        removeCallbacks(reportRunnable)
        super.onDetachedFromWindow()
    }

    fun dispose() {
        disposed = true
        pillView.cancelDrag()
        pillView.clearNodes()
        removeCallbacks(reportRunnable)
    }
}

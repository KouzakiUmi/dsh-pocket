package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** One segment inside the composition stacked bar (`parts`). */
internal data class NativeTrajectoryPart(
    val label: String,
    val ratio: Double,
    val color: Int,
)

/** One summary statistic inside the bottom stats card (`stats`). */
internal data class NativeTrajectoryStat(
    val label: String,
    val value: String,
)

/** One timeline bar segment drawn on a trajectory row (`0.0..1.0` normalized). */
internal data class NativeTrajectoryBar(
    val start: Double,
    val length: Double,
    val head: Double? = null,
    val open: Boolean,
    val color: Int,
)

/** One trajectory row (step, group header, or indented group child). */
internal data class NativeTrajectoryRow(
    val title: String,
    val detail: String,
    val time: String,
    val semantics: String,
    val icon: Int,
    val iconBg: Int,
    val iconFg: Int,
    val code: Boolean,
    val failed: Boolean,
    val waiting: Boolean,
    val group: Boolean,
    val expanded: Boolean,
    val child: Boolean,
    val enabled: Boolean,
    val bars: List<NativeTrajectoryBar>,
)

/** Parsed payload rendered by [NativeTrajectoryPanel]. */
internal data class NativeTrajectoryModel(
    val revision: Int,
    val embedded: Boolean,
    val running: Boolean,
    val fg: Int,
    val muted: Int,
    val accent: Int,
    val card: Int,
    val divider: Int,
    val danger: Int,
    val expandIcon: Int,
    val cardStyle: NativeCardStyle? = null,
    val title: String? = null,
    val time: String? = null,
    val note: String? = null,
    val noteColor: Int? = null,
    val empty: String? = null,
    val footer: String? = null,
    val parts: List<NativeTrajectoryPart>,
    val stats: List<NativeTrajectoryStat>,
    val rows: List<NativeTrajectoryRow>,
) {
    companion object {
        private fun parseColor(raw: Any?): Int? = when (raw) {
            is Int -> raw
            is Long -> raw.takeIf { it in 0L..0xFFFF_FFFFL }?.toInt()
            else -> null
        }

        private fun parseRequiredColor(map: Map<*, *>, key: String): Int? = parseColor(map[key])

        private fun parseOptionalColor(map: Map<*, *>, key: String): Pair<Boolean, Int?> = when (val raw = map[key]) {
            null -> true to null
            else -> parseColor(raw)?.let { true to it } ?: (false to null)
        }

        private fun parseOptionalText(map: Map<*, *>, key: String): Pair<Boolean, String?> = when (val raw = map[key]) {
            null -> true to null
            is String -> true to raw.ifBlank { null }
            else -> false to null
        }

        private fun parseCodePoint(raw: Any?): Int? {
            val cp = when (raw) {
                is Int -> raw
                is Long -> raw.takeIf { it in 1L..Character.MAX_CODE_POINT.toLong() }?.toInt() ?: return null
                else -> return null
            }
            return cp.takeIf { it > 0 && Character.isValidCodePoint(it) }
        }

        private fun parseUnitRatio(raw: Any?): Double? {
            if (raw !is Number) return null
            val value = raw.toDouble()
            return value.takeIf { it.isFinite() && it in 0.0..1.0 }
        }

        private fun parsePart(entry: Any?): NativeTrajectoryPart? {
            val map = entry as? Map<*, *> ?: return null
            val label = map["label"] as? String ?: return null
            val ratio = parseUnitRatio(map["ratio"]) ?: return null
            val color = parseRequiredColor(map, "color") ?: return null
            return NativeTrajectoryPart(label = label, ratio = ratio, color = color)
        }

        private fun parseStat(entry: Any?): NativeTrajectoryStat? {
            val map = entry as? Map<*, *> ?: return null
            val label = map["label"] as? String ?: return null
            val value = map["value"] as? String ?: return null
            return NativeTrajectoryStat(label = label, value = value)
        }

        private fun parseBar(entry: Any?): NativeTrajectoryBar? {
            val map = entry as? Map<*, *> ?: return null
            val start = parseUnitRatio(map["start"]) ?: return null
            val length = parseUnitRatio(map["length"]) ?: return null
            val head = when (val raw = map["head"]) {
                null -> null
                else -> parseUnitRatio(raw) ?: return null
            }
            val open = map["open"] as? Boolean ?: return null
            val color = parseRequiredColor(map, "color") ?: return null
            return NativeTrajectoryBar(start = start, length = length, head = head, open = open, color = color)
        }

        private fun parseRow(entry: Any?): NativeTrajectoryRow? {
            val map = entry as? Map<*, *> ?: return null
            val title = map["title"] as? String ?: return null
            val detail = map["detail"] as? String ?: return null
            val time = map["time"] as? String ?: return null
            val semantics = map["semantics"] as? String ?: return null
            val icon = parseCodePoint(map["icon"]) ?: return null
            val iconBg = parseRequiredColor(map, "iconBg") ?: return null
            val iconFg = parseRequiredColor(map, "iconFg") ?: return null
            val code = map["code"] as? Boolean ?: return null
            val failed = map["failed"] as? Boolean ?: return null
            val waiting = map["waiting"] as? Boolean ?: return null
            val group = map["group"] as? Boolean ?: return null
            val expanded = map["expanded"] as? Boolean ?: return null
            val child = map["child"] as? Boolean ?: return null
            val enabled = map["enabled"] as? Boolean ?: return null
            val rawBars = map["bars"] as? List<*> ?: return null
            val bars = ArrayList<NativeTrajectoryBar>(rawBars.size)
            for (barEntry in rawBars) {
                bars.add(parseBar(barEntry) ?: return null)
            }
            return NativeTrajectoryRow(
                title = title,
                detail = detail,
                time = time,
                semantics = semantics,
                icon = icon,
                iconBg = iconBg,
                iconFg = iconFg,
                code = code,
                failed = failed,
                waiting = waiting,
                group = group,
                expanded = expanded,
                child = child,
                enabled = enabled,
                bars = bars,
            )
        }

        fun parse(value: Any?): NativeTrajectoryModel? {
            val map = value as? Map<*, *> ?: return null
            val revision = (map["revision"] as? Int)?.takeIf { it >= 1 } ?: return null
            val embedded = map["embedded"] as? Boolean ?: return null
            val running = map["running"] as? Boolean ?: return null
            val fg = parseRequiredColor(map, "fg") ?: return null
            val muted = parseRequiredColor(map, "muted") ?: return null
            val accent = parseRequiredColor(map, "accent") ?: return null
            val card = parseRequiredColor(map, "card") ?: return null
            val divider = parseRequiredColor(map, "divider") ?: return null
            val danger = parseRequiredColor(map, "danger") ?: return null
            val expandIcon = parseCodePoint(map["expandIcon"]) ?: return null
            val (titleOk, title) = parseOptionalText(map, "title")
            val (timeOk, time) = parseOptionalText(map, "time")
            val (noteOk, note) = parseOptionalText(map, "note")
            val (noteColorOk, noteColor) = parseOptionalColor(map, "noteColor")
            val (emptyOk, empty) = parseOptionalText(map, "empty")
            val (footerOk, footer) = parseOptionalText(map, "footer")
            if (!titleOk || !timeOk || !noteOk || !noteColorOk || !emptyOk || !footerOk) return null

            val rawParts = map["parts"] as? List<*> ?: return null
            val parts = ArrayList<NativeTrajectoryPart>(rawParts.size)
            for (partEntry in rawParts) {
                parts.add(parsePart(partEntry) ?: return null)
            }

            val rawStats = map["stats"] as? List<*> ?: return null
            val stats = ArrayList<NativeTrajectoryStat>(rawStats.size)
            for (statEntry in rawStats) {
                stats.add(parseStat(statEntry) ?: return null)
            }

            val rawRows = map["rows"] as? List<*> ?: return null
            val rows = ArrayList<NativeTrajectoryRow>(rawRows.size)
            for (rowEntry in rawRows) {
                rows.add(parseRow(rowEntry) ?: return null)
            }

            return NativeTrajectoryModel(
                revision = revision,
                embedded = embedded,
                running = running,
                fg = fg,
                muted = muted,
                accent = accent,
                card = card,
                divider = divider,
                danger = danger,
                expandIcon = expandIcon,
                cardStyle = NativeCardStyle.from(map),
                title = title,
                time = time,
                note = note,
                noteColor = noteColor,
                empty = empty,
                footer = footer,
                parts = parts,
                stats = stats,
                rows = rows,
            )
        }
    }
}

/** Stacked 6dp rounded composition bar matching `trajectory_sheet.dart`. */
private class CompositionBarView(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val clipPath = android.graphics.Path()
    private val rect = RectF()
    private var parts: List<NativeTrajectoryPart> = emptyList()
    private var trackColor: Int = Color.TRANSPARENT

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun bind(parts: List<NativeTrajectoryPart>, trackColor: Int) {
        this.parts = parts
        this.trackColor = trackColor
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val radius = h / 2f
        val d = resources.displayMetrics.density
        val gap = d * 2f

        rect.set(0f, 0f, w, h)
        clipPath.reset()
        clipPath.addRoundRect(rect, radius, radius, android.graphics.Path.Direction.CW)
        canvas.save()
        canvas.clipPath(clipPath)

        paint.color = trackColor
        canvas.drawRect(rect, paint)

        val visible = parts.filter { it.ratio > 0.0 }
        if (visible.isNotEmpty()) {
            val totalGap = gap * (visible.size - 1)
            val usable = max(0f, w - totalGap)
            val isRtl = layoutDirection == LAYOUT_DIRECTION_RTL
            var cursor = if (isRtl) w else 0f
            visible.forEachIndexed { i, part ->
                val segW = max(d * 2f, (part.ratio.coerceIn(0.0, 1.0) * usable).toFloat())
                val left = if (isRtl) max(0f, cursor - segW) else cursor
                val right = if (isRtl) cursor else min(w, cursor + segW)
                paint.color = part.color
                if (right > left) {
                    canvas.drawRect(left, 0f, right, h, paint)
                }
                val step = (right - left) + if (i < visible.lastIndex) gap else 0f
                cursor += if (isRtl) -step else step
            }
        }
        canvas.restore()
    }
}

/** 4dp timeline bar with pale TTFT head and fading open tail (`_BarPainter` parity). */
private class TrajectoryBarView(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val clipPath = android.graphics.Path()
    private val rect = RectF()
    private var bars: List<NativeTrajectoryBar> = emptyList()
    private var trackColor: Int = Color.TRANSPARENT

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun bind(bars: List<NativeTrajectoryBar>, trackColor: Int) {
        this.bars = bars
        this.trackColor = trackColor
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val radius = h / 2f
        val minBarPx = resources.displayMetrics.density * 3f
        val isRtl = layoutDirection == LAYOUT_DIRECTION_RTL

        paint.shader = null
        paint.color = trackColor
        rect.set(0f, 0f, w, h)
        canvas.drawRoundRect(rect, radius, radius, paint)

        for (bar in bars) {
            val startFrac = bar.start.coerceIn(0.0, 1.0).toFloat()
            val lenFrac = bar.length.coerceIn(0.0, 1.0).toFloat()
            val rawLeft = (startFrac * w).coerceIn(0f, max(0f, w - minBarPx))
            val rawWidth = max(minBarPx, lenFrac * w)
            val rawRight = min(w, rawLeft + rawWidth)
            val left = if (isRtl) w - rawRight else rawLeft
            val right = if (isRtl) w - rawLeft else rawRight
            if (right <= left) continue

            rect.set(left, 0f, right, h)
            clipPath.reset()
            clipPath.addRoundRect(rect, radius, radius, android.graphics.Path.Direction.CW)
            canvas.save()
            canvas.clipPath(clipPath)

            if (bar.open) {
                val faded = (bar.color and 0x00FFFFFF) or (0x33 shl 24)
                val x0 = if (isRtl) right else left
                val x1 = if (isRtl) left else right
                paint.shader = LinearGradient(x0, 0f, x1, 0f, bar.color, faded, Shader.TileMode.CLAMP)
                canvas.drawRect(rect, paint)
                paint.shader = null
            } else {
                val headFrac = (bar.head ?: 0.0).coerceIn(0.0, 1.0).toFloat()
                val segW = right - left
                val headW = segW * headFrac
                if (headW > 0f) {
                    val pale = (bar.color and 0x00FFFFFF) or (0x52 shl 24)
                    paint.color = pale
                    if (isRtl) {
                        canvas.drawRect(right - headW, 0f, right, h, paint)
                        paint.color = bar.color
                        canvas.drawRect(left, 0f, right - headW, h, paint)
                    } else {
                        canvas.drawRect(left, 0f, left + headW, h, paint)
                        paint.color = bar.color
                        canvas.drawRect(left + headW, 0f, right, h, paint)
                    }
                } else {
                    paint.color = bar.color
                    canvas.drawRect(rect, paint)
                }
            }
            canvas.restore()
        }
    }
}

/** Flow wrap container for composition legend items. */
private class LegendWrapLayout(
    context: Context,
    private val hGapPx: Int,
    private val vGapPx: Int,
) : ViewGroup(context) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val widthMode = MeasureSpec.getMode(widthMeasureSpec)
        val widthSize = MeasureSpec.getSize(widthMeasureSpec)
        val maxContentW = if (widthMode == MeasureSpec.UNSPECIFIED) {
            Int.MAX_VALUE
        } else {
            max(0, widthSize - paddingLeft - paddingRight)
        }
        val childWSpec = if (widthMode == MeasureSpec.UNSPECIFIED) {
            MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        } else {
            MeasureSpec.makeMeasureSpec(maxContentW, MeasureSpec.AT_MOST)
        }
        val childHSpec = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)

        var lineW = 0
        var lineH = 0
        var totalH = 0
        var maxLineW = 0
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (child.visibility == View.GONE) continue
            child.measure(childWSpec, childHSpec)
            val needed = if (lineW == 0) child.measuredWidth else lineW + hGapPx + child.measuredWidth
            if (lineW > 0 && needed > maxContentW) {
                totalH += lineH + vGapPx
                maxLineW = max(maxLineW, lineW)
                lineW = child.measuredWidth
                lineH = child.measuredHeight
            } else {
                lineW = needed
                lineH = max(lineH, child.measuredHeight)
            }
        }
        if (lineH > 0) {
            totalH += lineH
            maxLineW = max(maxLineW, lineW)
        }
        setMeasuredDimension(
            resolveSize(maxLineW + paddingLeft + paddingRight, widthMeasureSpec),
            resolveSize(totalH + paddingTop + paddingBottom, heightMeasureSpec),
        )
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val isRtl = layoutDirection == View.LAYOUT_DIRECTION_RTL
        val maxW = max(0, (r - l) - paddingLeft - paddingRight)
        val startX = if (isRtl) (r - l) - paddingRight else paddingLeft
        var curX = startX
        var curY = paddingTop
        var lineH = 0
        var hasOnLine = false

        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (child.visibility == View.GONE) continue
            val cw = child.measuredWidth
            val ch = child.measuredHeight
            val used = if (isRtl) startX - curX else curX - startX
            val needed = if (!hasOnLine) cw else used + hGapPx + cw
            if (hasOnLine && needed > maxW) {
                curY += lineH + vGapPx
                curX = startX
                lineH = 0
                hasOnLine = false
            }
            if (hasOnLine) curX += if (isRtl) -hGapPx else hGapPx
            val left = if (isRtl) curX - cw else curX
            child.layout(left, curY, left + cw, curY + ch)
            curX += if (isRtl) -cw else cw
            lineH = max(lineH, ch)
            hasOnLine = true
        }
    }
}

/**
 * Android-native trajectory panel (`trajectory_sheet.dart` parity).
 *
 * When `embedded == false`, displays the full modal sheet content (transparent
 * root, header with duration & optional note, composition stacked bar & legend,
 * scrollable trajectory rows with running follow-tail pinning, and bottom stats
 * card with footer). When `embedded == true`, displays only the trajectory rows
 * (or empty placeholder) without scrolling. Emits only `pick {revision, index}`
 * and reports its full natural height in dp.
 */
class NativeTrajectoryPanel(
    context: Context,
    private val action: (String, Map<String, Any>) -> Unit,
    private val height: (Double) -> Unit,
) : LinearLayout(context) {

    private var model: NativeTrajectoryModel? = null
    private var rendered = false
    private var activeRevision = 0
    private var uiFont: Typeface = Typeface.DEFAULT
    private var uiBoldFont: Typeface = Typeface.DEFAULT_BOLD
    private var iconFont: Typeface = Typeface.DEFAULT
    private var pinnedToBottom = true
    private var lastReportedHeightDp = -1.0
    private var disposed = false

    private val headerSection = LinearLayout(context)
    private val compositionSection = LinearLayout(context)
    private val rowsScroll = ScrollView(context)
    private val scrollBody = LinearLayout(context).apply { orientation = VERTICAL }
    private val rowsContainer = LinearLayout(context)
    private val embeddedRowsContainer = LinearLayout(context)
    private val statsSection = LinearLayout(context)

    private val rowViews = mutableListOf<View>()
    private val scalableText = mutableListOf<Pair<TextView, Float>>()

    private val reportRunnable = Runnable { measureAndReportHeight() }
    private val followTailRunnable = Runnable {
        if (!disposed && model?.running == true && model?.embedded == false && pinnedToBottom) {
            val target = max(0, scrollBody.height - rowsScroll.height)
            if (rowsScroll.scrollY != target) {
                rowsScroll.scrollTo(0, target)
            }
        }
    }

    init {
        orientation = VERTICAL
        setBackgroundColor(Color.TRANSPARENT)

        headerSection.orientation = VERTICAL
        headerSection.setPaddingRelative(dp(20), 0, dp(20), dp(8))
        addView(headerSection, LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        compositionSection.orientation = VERTICAL
        compositionSection.setPaddingRelative(dp(20), dp(4), dp(20), dp(12))
        addView(compositionSection, LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        rowsContainer.orientation = VERTICAL
        rowsContainer.setPaddingRelative(0, dp(4), 0, dp(8))
        rowsScroll.apply {
            tag = "trajectory-scroll"
            isVerticalScrollBarEnabled = true
            isFillViewport = false
            overScrollMode = OVER_SCROLL_IF_CONTENT_SCROLLS
            scrollBody.addView(rowsContainer, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(scrollBody, android.widget.FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            setOnScrollChangeListener { _, _, scrollY, _, _ ->
                if (!disposed && model?.embedded == false) {
                    val maxScroll = max(0, scrollBody.height - rowsScroll.height)
                    pinnedToBottom = maxScroll - scrollY < dp(24)
                }
            }
        }
        addView(rowsScroll, LayoutParams(MATCH_PARENT, 0, 1f))

        embeddedRowsContainer.orientation = VERTICAL
        embeddedRowsContainer.visibility = View.GONE
        addView(embeddedRowsContainer, LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        statsSection.orientation = VERTICAL
        statsSection.setPaddingRelative(dp(20), dp(8), dp(20), dp(12))
        addView(statsSection, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    }

    fun render(
        data: Map<*, *>,
        font: Typeface = Typeface.DEFAULT,
        icons: Typeface = Typeface.DEFAULT,
    ) {
        if (disposed) return
        val next = NativeTrajectoryModel.parse(data)
            ?: throw IllegalArgumentException("Invalid trajectory panel model")
        if (rendered && next.revision < activeRevision) return

        val unchanged = rendered &&
            next == model &&
            font == uiFont &&
            icons == iconFont
        if (unchanged) return

        val previous = model
        val wasRunning = previous?.running == true
        val tick = previous != null && font == uiFont && icons == iconFont && previous.isClockUpdate(next)
        rendered = true
        activeRevision = next.revision
        model = next
        uiFont = font
        uiBoldFont = if (font == Typeface.DEFAULT) Typeface.DEFAULT_BOLD else Typeface.create(font, Typeface.BOLD)
        iconFont = icons
        if (!wasRunning && next.running && !next.embedded) {
            pinnedToBottom = true
        }

        if (tick) {
            updateClock(next)
            return
        }
        rebuild(next)
        scheduleHeightReport()
        if (next.running && !next.embedded && pinnedToBottom) {
            removeCallbacks(followTailRunnable)
            post(followTailRunnable)
        }
    }

    // A live clock changes elapsed labels and the scale of every bar.
    // Preserve the actual row views (and accessibility focus) on those ticks.
    private fun NativeTrajectoryModel.isClockUpdate(next: NativeTrajectoryModel): Boolean {
        if (!running || rows.size != next.rows.size || parts.size != next.parts.size ||
            time.isNullOrBlank() != next.time.isNullOrBlank() ||
            copy(revision = next.revision, time = next.time, parts = next.parts, rows = next.rows) != next
        ) return false
        for ((index, part) in parts.withIndex()) {
            val updated = next.parts[index]
            if ((part.ratio > 0) != (updated.ratio > 0) || part.copy(ratio = updated.ratio) != updated) return false
        }
        return rows.indices.all { index ->
            val updated = next.rows[index]
            rows[index].copy(time = updated.time, semantics = updated.semantics, bars = updated.bars) == updated
        }
    }

    private fun updateClock(current: NativeTrajectoryModel) {
        val track = withAlpha(current.fg, 0x10)
        headerSection.findViewWithTag<TextView>("trajectory-time")?.text = current.time
        compositionSection.findViewWithTag<CompositionBarView>("trajectory-composition")
            ?.bind(current.parts.filter { it.ratio > 0.0 }, track)
        for ((index, view) in rowViews.withIndex()) {
            val row = current.rows[index]
            if (view.contentDescription != row.semantics) view.contentDescription = row.semantics
            val time = view.findViewWithTag<TextView>("trajectory-row-time:$index")
            if (time.text != row.time) time.text = row.time
            view.findViewWithTag<TrajectoryBarView>("trajectory-row-bar:$index").bind(row.bars, track)
            if (row.enabled) view.setOnClickListener { handlePick(current.revision, index) }
        }
    }

    fun dispose() {
        if (disposed) return
        disposed = true
        removeCallbacks(reportRunnable)
        removeCallbacks(followTailRunnable)
        clearRowListeners()
        scalableText.clear()
        rowsScroll.setOnScrollChangeListener(null as View.OnScrollChangeListener?)
        model = null
        removeAllViews()
    }

    private fun clearRowListeners() {
        for (view in rowViews) {
            view.setOnClickListener(null)
        }
        rowViews.clear()
    }

    private fun rebuild(current: NativeTrajectoryModel) {
        clearRowListeners()
        scalableText.clear()
        headerSection.removeAllViews()
        compositionSection.removeAllViews()
        rowsContainer.removeAllViews()
        embeddedRowsContainer.removeAllViews()
        statsSection.removeAllViews()

        val insetDp = if (current.embedded) 16 else 20
        val trackColor = withAlpha(current.fg, 0x10)
        val largeOrNarrow = isLargeOrNarrow()

        if (current.embedded) {
            headerSection.visibility = View.GONE
            compositionSection.visibility = View.GONE
            rowsScroll.visibility = View.GONE
            statsSection.visibility = View.GONE
            embeddedRowsContainer.visibility = View.VISIBLE
            populateRows(embeddedRowsContainer, current, insetDp, trackColor, largeOrNarrow)
            return
        }

        embeddedRowsContainer.visibility = View.GONE
        rowsScroll.visibility = View.VISIBLE

        // Header section: title + elapsed time, optional note.
        val hasHeader = !current.title.isNullOrBlank() || !current.time.isNullOrBlank() || !current.note.isNullOrBlank()
        headerSection.visibility = if (hasHeader) View.VISIBLE else View.GONE
        if (hasHeader) {
            if (!current.title.isNullOrBlank() || !current.time.isNullOrBlank()) {
                val titleRow = LinearLayout(context).apply {
                    orientation = if (largeOrNarrow) VERTICAL else HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                if (!current.title.isNullOrBlank()) {
                    val titleView = TextView(context).apply {
                        tag = "trajectory-title"
                        text = current.title
                        textSize = 20f
                        typeface = uiBoldFont
                        setTextColor(current.fg)
                        gravity = Gravity.START
                        accessibilityDelegate = headingDelegate()
                    }
                    scalableText.add(titleView to 20f)
                    titleRow.addView(titleView, LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
                }
                if (!current.time.isNullOrBlank()) {
                    val timeView = TextView(context).apply {
                        tag = "trajectory-time"
                        text = current.time
                        textSize = 16f
                        typeface = uiFont
                        fontFeatureSettings = "tnum"
                        setTextColor(current.muted)
                        gravity = Gravity.START
                    }
                    scalableText.add(timeView to 16f)
                    titleRow.addView(
                        timeView,
                        LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                            if (!largeOrNarrow && !current.title.isNullOrBlank()) marginStart = dp(8)
                        },
                    )
                }
                headerSection.addView(titleRow, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            }
            if (!current.note.isNullOrBlank()) {
                val noteView = TextView(context).apply {
                    tag = "trajectory-note"
                    text = current.note
                    textSize = 12.5f
                    typeface = uiFont
                    setTextColor(current.noteColor ?: current.muted)
                    gravity = Gravity.START
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                    setPaddingRelative(0, dp(2), 0, 0)
                }
                scalableText.add(noteView to 12.5f)
                headerSection.addView(noteView, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            }
        }

        // Composition bar + wrapping legend.
        val visibleParts = current.parts.filter { it.ratio > 0.0 }
        compositionSection.visibility = if (visibleParts.isNotEmpty()) View.VISIBLE else View.GONE
        if (visibleParts.isNotEmpty()) {
            val bar = CompositionBarView(context).apply {
                tag = "trajectory-composition"
                bind(visibleParts, trackColor)
            }
            compositionSection.addView(bar, LayoutParams(MATCH_PARENT, dp(6)))

            val legend = LegendWrapLayout(context, hGapPx = dp(16), vGapPx = dp(4)).apply {
                tag = "trajectory-legend"
            }
            for (part in visibleParts) {
                val item = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                val dot = View(context).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(part.color)
                    }
                }
                item.addView(dot, LayoutParams(dp(8), dp(8)))
                val label = TextView(context).apply {
                    text = part.label
                    textSize = 12f
                    typeface = uiFont
                    fontFeatureSettings = "tnum"
                    setTextColor(current.muted)
                }
                scalableText.add(label to 12f)
                item.addView(label, LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(6) })
                legend.addView(item, ViewGroup.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
            }
            compositionSection.addView(
                legend,
                LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) },
            )
        }

        // Scrollable trajectory rows.
        populateRows(rowsContainer, current, insetDp, trackColor, largeOrNarrow)

        // Bottom stats card + optional footer.
        val hasStats = current.stats.isNotEmpty() || !current.footer.isNullOrBlank()
        statsSection.visibility = if (hasStats) View.VISIBLE else View.GONE
        if (hasStats) {
            val card = LinearLayout(context).apply {
                tag = "trajectory-stats-card"
                orientation = VERTICAL
                clipToOutline = true
                background = current.cardStyle?.drawable(this, current.card) ?: cardDrawable(current.card)
            }
            if (current.stats.isNotEmpty()) {
                val statsHost = LinearLayout(context).apply {
                    orientation = VERTICAL
                    setPaddingRelative(dp(16), dp(12), dp(16), if (!current.footer.isNullOrBlank()) dp(4) else dp(12))
                }
                val perRow = if (largeOrNarrow) 2 else current.stats.size.coerceAtLeast(1)
                current.stats.chunked(perRow).forEachIndexed { rowIdx, chunk ->
                    val statRow = LinearLayout(context).apply {
                        orientation = HORIZONTAL
                    }
                    chunk.forEach { stat ->
                        val cell = LinearLayout(context).apply {
                            orientation = VERTICAL
                        }
                        val valueView = TextView(context).apply {
                            text = stat.value
                            textSize = 16f
                            typeface = uiBoldFont
                            fontFeatureSettings = "tnum"
                            setTextColor(current.fg)
                            gravity = Gravity.START
                            maxLines = 1
                            ellipsize = TextUtils.TruncateAt.END
                        }
                        val labelView = TextView(context).apply {
                            text = stat.label
                            textSize = 12f
                            typeface = uiFont
                            setTextColor(current.muted)
                            gravity = Gravity.START
                        }
                        scalableText.add(valueView to 16f)
                        scalableText.add(labelView to 12f)
                        cell.addView(valueView, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
                        cell.addView(labelView, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
                        statRow.addView(cell, LayoutParams(0, WRAP_CONTENT, 1f))
                    }
                    // Pad incomplete last row when wrapped on narrow/large-font screens.
                    repeat(perRow - chunk.size) {
                        statRow.addView(View(context), LayoutParams(0, 0, 1f))
                    }
                    statsHost.addView(
                        statRow,
                        LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                            if (rowIdx > 0) topMargin = dp(8)
                        },
                    )
                }
                card.addView(statsHost, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            }
            if (!current.footer.isNullOrBlank()) {
                val footerView = TextView(context).apply {
                    tag = "trajectory-footer"
                    text = current.footer
                    textSize = 12f
                    typeface = uiFont
                    setTextColor(current.muted)
                    gravity = Gravity.START
                    setLineSpacing(dp(1).toFloat(), 1.15f)
                    setPaddingRelative(dp(16), dp(4), dp(16), dp(12))
                }
                scalableText.add(footerView to 12f)
                card.addView(footerView, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            }
            statsSection.addView(card, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
    }

    private fun populateRows(
        target: LinearLayout,
        current: NativeTrajectoryModel,
        insetDp: Int,
        trackColor: Int,
        largeOrNarrow: Boolean,
    ) {
        if (current.rows.isEmpty()) {
            if (!current.empty.isNullOrBlank()) {
                val emptyView = TextView(context).apply {
                    tag = "trajectory-empty"
                    text = current.empty
                    textSize = 13f
                    typeface = uiFont
                    setTextColor(current.muted)
                    gravity = Gravity.START
                    setPaddingRelative(dp(insetDp), dp(8), dp(insetDp), dp(12))
                }
                scalableText.add(emptyView to 13f)
                target.addView(emptyView, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            }
            return
        }

        current.rows.forEachIndexed { index, row ->
            target.addView(buildRow(current, index, row, insetDp, trackColor, largeOrNarrow), LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
    }

    private fun buildRow(
        current: NativeTrajectoryModel,
        index: Int,
        row: NativeTrajectoryRow,
        insetDp: Int,
        trackColor: Int,
        largeOrNarrow: Boolean,
    ): LinearLayout {
        val boundRevision = current.revision
        val indentDp = if (row.child) 16 else 0
        val edgeDp = if (row.waiting) 8 else insetDp
        val glyphSizeDp = if (row.child) 20 else 24

        val view = LinearLayout(context).apply {
            tag = "trajectory-row:$index"
            orientation = HORIZONTAL
            gravity = Gravity.TOP
            setPaddingRelative(dp(edgeDp + indentDp), dp(12), dp(edgeDp), dp(12))
            isEnabled = row.enabled
            isClickable = row.enabled
            isFocusable = row.enabled
            contentDescription = row.semantics
            accessibilityDelegate = object : AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    if (row.enabled) {
                        info.className = Button::class.java.name
                    }
                    info.isEnabled = host.isEnabled
                }
            }
            if (row.enabled) {
                setOnClickListener {
                    handlePick(boundRevision, index)
                }
            }
            if (row.waiting) {
                val tint = withAlpha(row.iconBg, 0x6B)
                background = current.cardStyle?.control(this, tint) ?: GradientDrawable().apply {
                    cornerRadius = dp(12).toFloat()
                    setColor(tint)
                }
            }
        }
        rowViews.add(view)

        val outerParams = LayoutParams(MATCH_PARENT, WRAP_CONTENT)
        if (row.waiting) {
            val margin = dp(max(0, insetDp - 8))
            outerParams.marginStart = margin
            outerParams.marginEnd = margin
            outerParams.topMargin = dp(2)
            outerParams.bottomMargin = dp(2)
        }
        view.layoutParams = outerParams

        val iconBadge = TextView(context).apply {
            tag = "trajectory-row-icon:$index"
            text = String(Character.toChars(row.icon))
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, if (row.child) 12f else 14f)
            typeface = iconFont
            setTextColor(row.iconFg)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                cornerRadius = dp(glyphSizeDp) * 0.32f
                setColor(row.iconBg)
            }
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        view.addView(iconBadge, LayoutParams(dp(glyphSizeDp), dp(glyphSizeDp)))

        val rightColumn = LinearLayout(context).apply {
            orientation = VERTICAL
        }

        val topLine = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val titleColor = if (row.waiting) row.iconFg else current.fg
        val titleView = TextView(context).apply {
            tag = "trajectory-row-title:$index"
            text = row.title
            textSize = 14f
            typeface = uiFont
            setTextColor(titleColor)
            gravity = Gravity.START
            maxLines = if (largeOrNarrow) 2 else 1
            ellipsize = TextUtils.TruncateAt.END
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        scalableText.add(titleView to 14f)

        val showInlineDetail = !largeOrNarrow && row.detail.isNotBlank()
        if (showInlineDetail) {
            topLine.addView(titleView, LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
            val detailView = createDetailView(current, row, index)
            topLine.addView(
                detailView,
                LayoutParams(0, WRAP_CONTENT, 1f).apply { marginStart = dp(6) },
            )
        } else {
            topLine.addView(titleView, LayoutParams(0, WRAP_CONTENT, 1f))
        }

        if (row.failed) {
            val failBadge = TextView(context).apply {
                tag = "trajectory-row-failed:$index"
                text = "!"
                setTextSize(TypedValue.COMPLEX_UNIT_DIP, 10f)
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(current.danger)
                }
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            topLine.addView(failBadge, LayoutParams(dp(14), dp(14)).apply { marginStart = dp(6) })
        }

        val timeView = TextView(context).apply {
            tag = "trajectory-row-time:$index"
            text = row.time
            textSize = 12f
            typeface = uiFont
            fontFeatureSettings = "tnum"
            setTextColor(if (row.waiting) row.iconFg else current.muted)
            maxLines = 1
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        scalableText.add(timeView to 12f)
        topLine.addView(timeView, LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(8) })

        if (row.group) {
            val chevron = TextView(context).apply {
                tag = "trajectory-row-chevron:$index"
                text = String(Character.toChars(current.expandIcon))
                setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16f)
                typeface = iconFont
                setTextColor(current.muted)
                gravity = Gravity.CENTER
                rotation = if (row.expanded) 180f else 0f
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            topLine.addView(chevron, LayoutParams(dp(16), WRAP_CONTENT).apply { marginStart = dp(2) })
        }

        rightColumn.addView(topLine, LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        if (largeOrNarrow && row.detail.isNotBlank()) {
            rightColumn.addView(
                createDetailView(current, row, index),
                LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(2) },
            )
        }

        val barView = TrajectoryBarView(context).apply {
            tag = "trajectory-row-bar:$index"
            bind(row.bars, trackColor)
        }
        rightColumn.addView(
            barView,
            LayoutParams(MATCH_PARENT, dp(4)).apply { topMargin = dp(8) },
        )

        view.addView(
            rightColumn,
            LayoutParams(0, WRAP_CONTENT, 1f).apply { marginStart = dp(8) },
        )
        return view
    }

    private fun createDetailView(
        current: NativeTrajectoryModel,
        row: NativeTrajectoryRow,
        index: Int,
    ): TextView = TextView(context).apply {
        tag = "trajectory-row-detail:$index"
        text = row.detail
        textSize = 12f
        typeface = if (row.code) Typeface.MONOSPACE else uiFont
        setTextColor(if (row.failed && !row.code) current.danger else current.muted)
        gravity = Gravity.START
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        scalableText.add(this to 12f)
    }

    private fun handlePick(boundRevision: Int, index: Int) {
        val current = model ?: return
        if (disposed || activeRevision != boundRevision || current.revision != boundRevision) return
        val row = current.rows.getOrNull(index) ?: return
        if (!row.enabled) return
        action("pick", mapOf("revision" to boundRevision, "index" to index))
    }

    private fun headingDelegate(): AccessibilityDelegate = object : AccessibilityDelegate() {
        override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
            super.onInitializeAccessibilityNodeInfo(host, info)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                info.isHeading = true
            }
        }
    }

    private fun isLargeOrNarrow(): Boolean =
        resources.configuration.fontScale > 1.35f || resources.configuration.screenWidthDp in 1..340

    private fun withAlpha(color: Int, alpha: Int): Int =
        (color and 0x00FFFFFF) or (alpha.coerceIn(0, 255) shl 24)

    private fun dp(value: Int): Int = (resources.displayMetrics.density * value).roundToInt()

    private fun cardDrawable(fill: Int): GradientDrawable = GradientDrawable().apply {
        cornerRadius = dp(18).toFloat()
        setColor(fill)
    }

    private fun scheduleHeightReport() {
        if (disposed) return
        removeCallbacks(reportRunnable)
        post(reportRunnable)
    }

    private fun measureNaturalHeightPx(w: Int): Int {
        val current = model ?: return 0
        val wSpec = MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY)
        val uSpec = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        if (current.embedded) {
            embeddedRowsContainer.measure(wSpec, uSpec)
            return embeddedRowsContainer.measuredHeight
        }
        rowsContainer.measure(wSpec, uSpec)
        return rowsContainer.measuredHeight + fixedHeight(wSpec)
    }

    private fun fixedHeight(widthSpec: Int): Int {
        val unconstrained = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        var total = 0
        for (section in arrayOf(headerSection, compositionSection, statsSection)) {
            if (section.visibility == View.GONE) continue
            section.measure(widthSpec, unconstrained)
            total += section.measuredHeight
        }
        return total
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        // Keep the summary pinned only when there is room to read the steps.
        val scrollAll = model?.embedded == false &&
            MeasureSpec.getMode(heightMeasureSpec) != MeasureSpec.UNSPECIFIED &&
            fixedHeight(widthMeasureSpec) + dp(96) > MeasureSpec.getSize(heightMeasureSpec)
        if (scrollAll != (headerSection.parent === scrollBody)) {
            val from = if (scrollAll) this else scrollBody
            val to = if (scrollAll) scrollBody else this
            from.removeView(headerSection)
            from.removeView(compositionSection)
            from.removeView(statsSection)
            to.addView(headerSection, 0)
            to.addView(compositionSection, 1)
            to.addView(statsSection)
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    private fun measureAndReportHeight() {
        if (disposed || model == null || width <= 0) return
        val nextDp = measureNaturalHeightPx(width) / resources.displayMetrics.density.toDouble()
        if (nextDp > 0 && abs(nextDp - lastReportedHeightDp) >= 0.5) {
            lastReportedHeightDp = nextDp
            height(nextDp)
        }
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        measureAndReportHeight()
        if (model?.running == true && pinnedToBottom && model?.embedded == false) {
            removeCallbacks(followTailRunnable)
            post(followTailRunnable)
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        for ((view, sp) in scalableText) {
            view.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        }
        lastReportedHeightDp = -1.0
        requestLayout()
        scheduleHeightReport()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(reportRunnable)
        removeCallbacks(followTailRunnable)
        super.onDetachedFromWindow()
    }
}

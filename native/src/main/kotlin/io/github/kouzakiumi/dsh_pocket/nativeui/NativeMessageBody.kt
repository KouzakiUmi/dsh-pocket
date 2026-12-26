package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Region
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.os.Build
import android.text.Editable
import android.text.Selection
import android.text.Spannable
import android.text.Spanned
import android.text.TextPaint
import android.text.style.ClickableSpan
import android.util.TypedValue
import android.view.ActionMode
import android.view.GestureDetector
import android.view.Gravity
import android.view.Menu
import android.view.MenuItem
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** One ordered, non-overlapping UTF-16 link range inside [NativeMessageBody]. No URL crosses the channel. */
internal data class NativeMessageLink(
    val start: Int,
    val end: Int,
)

/** Selectable text and its cell-relative or paragraph-relative ranges. */
internal data class NativeMessageRun(
    val text: String,
    val spans: List<MessageSelectionSpan>,
    val links: List<NativeMessageLink>,
)

/** Validated payload rendered by [NativeMessageBody]. */
internal data class NativeMessageBodyModel(
    val revision: Int,
    val text: String,
    val spans: List<MessageSelectionSpan>,
    val links: List<NativeMessageLink>,
    val fg: Int,
    val accent: Int,
    val size: Double,
    val lineHeight: Double,
    val letterSpacing: Double,
    val live: Boolean,
    val tap: Boolean,
    val actions: List<String>,
    val heading: Int?,
    val weight: Int?,
    val decoration: String,
    val rule: Int?,
) {
    fun hasSameContent(other: NativeMessageBodyModel): Boolean =
        text == other.text &&
            spans == other.spans &&
            links == other.links &&
            fg == other.fg &&
            accent == other.accent &&
            size == other.size &&
            lineHeight == other.lineHeight &&
            letterSpacing == other.letterSpacing &&
            live == other.live &&
            tap == other.tap &&
            actions == other.actions &&
            heading == other.heading &&
            weight == other.weight &&
            decoration == other.decoration &&
            rule == other.rule

    companion object {
        private fun parseColor(raw: Any?): Int? = when (raw) {
            is Int -> raw
            is Long -> raw.takeIf { it in 0L..0xFFFF_FFFFL }?.toInt()
            else -> null
        }

        private fun splitsSurrogatePair(text: String, index: Int): Boolean {
            if (index <= 0 || index >= text.length) return false
            return Character.isHighSurrogate(text[index - 1]) && Character.isLowSurrogate(text[index])
        }

        private fun parseLinks(raw: Any?, text: String): List<NativeMessageLink>? {
            if (raw == null) return emptyList()
            val list = raw as? List<*> ?: return null
            val out = ArrayList<NativeMessageLink>(list.size)
            var prevEnd = 0
            for (entry in list) {
                val map = entry as? Map<*, *> ?: return null
                val start = map["start"] as? Int ?: return null
                val end = map["end"] as? Int ?: return null
                if (start < prevEnd || start < 0 || end <= start || end > text.length) return null
                if (splitsSurrogatePair(text, start) || splitsSurrogatePair(text, end)) return null
                out.add(NativeMessageLink(start = start, end = end))
                prevEnd = end
            }
            return out
        }

        fun parseRun(map: Map<*, *>): NativeMessageRun? {
            val text = map["text"] as? String ?: return null
            val spans = when (val rawSpans = map["spans"]) {
                null -> emptyList()
                is List<*> -> {
                    val out = ArrayList<MessageSelectionSpan>(rawSpans.size)
                    for (entry in rawSpans) {
                        out.add(MessageSelectionModel.parseSpan(entry, text.length) ?: return null)
                    }
                    out
                }
                else -> return null
            }
            val links = parseLinks(map["links"], text) ?: return null
            return NativeMessageRun(text, spans, links)
        }

        fun parse(value: Any?): NativeMessageBodyModel? {
            val map = value as? Map<*, *> ?: return null
            val revision = (map["revision"] as? Int)?.takeIf { it >= 1 } ?: return null
            val (text, spans, links) = parseRun(map) ?: return null
            val fg = parseColor(map["fg"]) ?: return null
            val accent = parseColor(map["accent"]) ?: return null
            val size = (map["size"] as? Number)?.toDouble()?.takeIf { it.isFinite() && it > 0.0 } ?: return null
            val lineHeight = (map["lineHeight"] as? Number)?.toDouble()?.takeIf { it.isFinite() && it > 0.0 } ?: return null
            val letterSpacing = (map["letterSpacing"] as? Number)?.toDouble()?.takeIf { it.isFinite() } ?: return null
            val live = map["live"] as? Boolean ?: return null
            val tap = map["tap"] as? Boolean ?: return null
            val rawActions = map["actions"] as? List<*> ?: return null
            val actions = ArrayList<String>(rawActions.size)
            for (item in rawActions) {
                val label = (item as? String)?.takeIf { it.isNotBlank() } ?: return null
                actions.add(label)
            }
            val heading = (map["heading"] as? Int)?.takeIf { it in 1..6 }
            if (map["heading"] != null && heading == null) return null
            val weight = (map["weight"] as? Int)?.takeIf { it in 100..900 }
            if (map["weight"] != null && weight == null) return null
            val decoration = (map["decoration"] ?: "none") as? String ?: return null
            if (decoration !in DECORATIONS) return null
            val rule = if (decoration == "none") null else parseColor(map["rule"]) ?: return null
            return NativeMessageBodyModel(
                revision = revision,
                text = text,
                spans = spans,
                links = links,
                fg = fg,
                accent = accent,
                size = size,
                lineHeight = lineHeight,
                letterSpacing = letterSpacing,
                live = live,
                tap = tap,
                actions = actions,
                heading = heading,
                weight = weight,
                decoration = decoration,
                rule = rule,
            )
        }
        private val DECORATIONS = setOf("none", "marker", "underline", "quote")
    }
}

/**
 * Transparent, non-scrolling, freely selectable Android chat message body.
 *
 * Reuses [MessageSelectionModel.parseSpan] and [messageSpannable] for styled
 * spans, preserves system copy/share/selectAll items alongside custom `actions`
 * in the selection ActionMode menu, emits `select {revision, index, start, end}`
 * (without sending text), `tap {revision}` only on clean non-selection single
 * taps, and `selection {revision, active}` on active-selection transitions.
 * Reports natural height in dp whenever content, width, or font scale changes.
 */
class NativeMessageBody(
    context: Context,
    private val action: (String, Map<String, Any>) -> Unit,
    // A nested body is measured by its parent (e.g. a table row). Do not
    // enqueue another measurement for every cell on every streamed update.
    private val height: ((Double) -> Unit)? = null,
) : FrameLayout(context) {

    private var model: NativeMessageBodyModel? = null
    private var rendered = false
    private var activeRevision = 0
    private var uiFont: Typeface = Typeface.DEFAULT
    private var isMutatingText = false
    private var lastReportedSelectionActive = false
    private var previousStart = -1
    private var previousEnd = -1
    private var lastReportedHeightDp = -1.0
    private var lastMeasuredWidth = -1
    private var hadSelectionOnDown = false
    private var downRevision = 0
    private var downLinkIndex = -1
    private val finishTouch = Runnable { inTouchSequence = false }
    private var inTouchSequence = false
    private var disposed = false

    private val appliedSpans = mutableListOf<Any>()
    private val appliedLinkSpans = mutableListOf<LinkSpan>()
    internal val bodyText: SelectionTextView

    private val reportRunnable = Runnable { measureAndReportHeight(force = false) }

    private val gestureDetector = GestureDetector(
        context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if (disposed || downRevision != activeRevision || hadSelectionOnDown || isSelectionActive()) return false
                val current = model ?: return false
                if (activeRevision != current.revision) return false
                val hitLink = linkIndexAt(e.x, e.y)
                if (hitLink >= 0 && hitLink == downLinkIndex) {
                    dispatchLink(downRevision, hitLink)
                    return true
                }
                if (!current.tap) return false
                action("tap", mapOf("revision" to current.revision))
                return false
            }
        },
    )

    private val selectionActionCallback = object : ActionMode.Callback {
        override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
            syncCustomMenuItems(menu)
            return true
        }

        override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean {
            return syncCustomMenuItems(menu)
        }

        override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
            val id = item.itemId
            val current = model ?: return false
            if (id < ACTION_ID_BASE || id >= ACTION_ID_BASE + MAX_CUSTOM_ACTIONS) return false
            val index = id - ACTION_ID_BASE
            val range = validSelectRange(current.text)
            if (!disposed && activeRevision == current.revision && index in current.actions.indices && item.title == current.actions[index] && range != null) {
                action(
                    "select",
                    mapOf(
                        "revision" to current.revision,
                        "index" to index,
                        "start" to range.first,
                        "end" to range.second,
                    ),
                )
            }
            mode.finish()
            return true
        }

        override fun onDestroyActionMode(mode: ActionMode) = Unit
    }

    init {
        setBackgroundColor(Color.TRANSPARENT)

        bodyText = SelectionTextView(context).apply {
            tag = "message-body-text"
            gravity = Gravity.START
            textDirection = TEXT_DIRECTION_FIRST_STRONG
            setBackgroundColor(Color.TRANSPARENT)
            setTextIsSelectable(true)
            includeFontPadding = false
            customSelectionActionModeCallback = selectionActionCallback
            selectionListener = { selStart, selEnd ->
                handleSelectionChanged(selStart, selEnd)
            }
            touchObserver = { event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        removeCallbacks(finishTouch)
                        downRevision = activeRevision
                        inTouchSequence = true
                        hadSelectionOnDown = isSelectionActive()
                        downLinkIndex = if (!hadSelectionOnDown) linkIndexAt(event.x, event.y) else -1
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        downLinkIndex = -1
                    }
                }
                gestureDetector.onTouchEvent(event)
            }
            touchPostObserver = { event ->
                if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
                    // TextView can post performClick after ACTION_UP. A touch tap
                    // must go only through onSingleTapConfirmed (not twice).
                    post(finishTouch)
                }
            }
            clickHandler = {
                val current = model
                if (!disposed &&
                    !inTouchSequence &&
                    current != null &&
                    current.tap &&
                    activeRevision == current.revision &&
                    !isSelectionActive()
                ) {
                    action("tap", mapOf("revision" to current.revision))
                    true
                } else {
                    false
                }
            }
        }
        addView(bodyText, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    }

    fun render(data: Map<*, *>, font: Typeface = Typeface.DEFAULT) {
        if (disposed) return
        val next = NativeMessageBodyModel.parse(data)
            ?: throw IllegalArgumentException("Invalid message body model")
        renderParsed(next, font)
    }

    internal fun renderParsed(next: NativeMessageBodyModel, font: Typeface) {
        if (disposed || (rendered && next.revision < activeRevision)) return

        val prev = model
        val fontChanged = font != uiFont
        if (rendered && prev != null && next.hasSameContent(prev) && !fontChanged) {
            activeRevision = next.revision
            model = next
            return
        }

        val styleChanged = prev == null ||
            fontChanged ||
            next.size != prev.size ||
            next.lineHeight != prev.lineHeight ||
            next.letterSpacing != prev.letterSpacing ||
            next.heading != prev.heading ||
            next.weight != prev.weight ||
            next.decoration != prev.decoration ||
            next.rule != prev.rule

        rendered = true
        activeRevision = next.revision
        model = next
        uiFont = font

        bodyText.setTextColor(next.fg)
        bodyText.highlightColor = withAlpha(next.accent, 0x44)
        if (styleChanged) {
            bodyText.typeface = weightedTypeface(uiFont, next.weight)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                bodyText.isAccessibilityHeading = next.heading != null
            }
            applyMetrics(next)
        }

        val textOrSpansChanged = prev == null || next.text != prev.text || next.spans != prev.spans
        val linksChanged = prev == null || next.links != prev.links
        if (textOrSpansChanged || fontChanged) {
            applyStyledText(prev, next, styleChanged)
        } else if (linksChanged) {
            replaceLinkSpans(next)
        }

        if (styleChanged || textOrSpansChanged) {
            requestLayout()
            scheduleHeightReport()
        }
    }

    fun dispose() {
        if (disposed) return
        disposed = true
        removeCallbacks(reportRunnable)
        removeCallbacks(finishTouch)
        bodyText.customSelectionActionModeCallback = null
        bodyText.selectionListener = null
        bodyText.touchObserver = null
        bodyText.touchPostObserver = null
        bodyText.clickHandler = null
        (bodyText.text as? Spannable)?.let { Selection.removeSelection(it) }
        downLinkIndex = -1
        downRevision = 0
        appliedSpans.clear()
        appliedLinkSpans.clear()
        model = null
        removeAllViews()
    }

    private fun applyStyledText(
        prev: NativeMessageBodyModel?,
        next: NativeMessageBodyModel,
        styleChanged: Boolean,
    ) {
        val styled = messageSpannable(next.text, next.spans)
        val editable = bodyText.text as? Editable
        val canPatchLive = next.live &&
            prev != null &&
            !styleChanged &&
            editable != null &&
            next.text.startsWith(prev.text)

        isMutatingText = true
        try {
            if (canPatchLive) {
                val selStart = bodyText.selectionStart
                val selEnd = bodyText.selectionEnd
                val hadSelection = selStart >= 0 && selEnd >= 0 && selStart != selEnd

                // Remove only spans we previously applied so system Selection spans survive.
                for (span in appliedSpans) {
                    editable.removeSpan(span)
                }
                appliedSpans.clear()
                for (span in appliedLinkSpans) {
                    editable.removeSpan(span)
                }
                appliedLinkSpans.clear()

                if (next.text.length > prev.text.length) {
                    editable.append(next.text, prev.text.length, next.text.length)
                }
                applySpansFrom(styled, editable)
                applyLinkSpans(editable, next)

                if (hadSelection && selStart <= editable.length && selEnd <= editable.length) {
                    Selection.setSelection(editable, selStart, selEnd)
                }
            } else {
                val selStart = bodyText.selectionStart
                val selEnd = bodyText.selectionEnd
                val hadSelection = selStart >= 0 && selEnd >= 0 && selStart != selEnd

                appliedSpans.clear()
                appliedLinkSpans.clear()
                bodyText.setText(styled, TextView.BufferType.EDITABLE)
                val fresh = bodyText.text as? Editable
                if (fresh != null) {
                    // Only track our style spans. The Editable also owns
                    // Android's layout, selection and content watchers.
                    if (styled is Spanned) {
                        appliedSpans.addAll(styled.getSpans(0, styled.length, Any::class.java))
                    }
                    applyLinkSpans(fresh, next)
                    if (hadSelection && next.text.startsWith(prev?.text ?: next.text) &&
                        selStart <= fresh.length && selEnd <= fresh.length
                    ) {
                        Selection.setSelection(fresh, selStart, selEnd)
                    }
                }
            }
        } finally {
            isMutatingText = false
        }
        handleSelectionChanged(bodyText.selectionStart, bodyText.selectionEnd)
    }

    private fun applySpansFrom(source: CharSequence, target: Editable) {
        if (source !is Spanned) return
        val spans = source.getSpans(0, source.length, Any::class.java)
        for (span in spans) {
            val start = source.getSpanStart(span)
            val end = source.getSpanEnd(span)
            val flags = source.getSpanFlags(span)
            if (start >= 0 && end >= start && end <= target.length) {
                target.setSpan(span, start, end, flags)
                appliedSpans.add(span)
            }
        }
    }

    private fun applyLinkSpans(target: Editable, current: NativeMessageBodyModel) {
        current.links.forEachIndexed { index, link ->
            if (link.start >= 0 && link.end > link.start && link.end <= target.length) {
                val span = LinkSpan(index)
                target.setSpan(span, link.start, link.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                appliedLinkSpans.add(span)
            }
        }
    }

    private fun replaceLinkSpans(current: NativeMessageBodyModel) {
        val editable = bodyText.text as? Editable ?: return
        isMutatingText = true
        try {
            for (span in appliedLinkSpans) {
                editable.removeSpan(span)
            }
            appliedLinkSpans.clear()
            applyLinkSpans(editable, current)
        } finally {
            isMutatingText = false
        }
    }

    internal fun linkIndexAt(x: Float, y: Float): Int {
        val current = model ?: return -1
        if (current.links.isEmpty()) return -1
        val layout = bodyText.layout ?: return -1
        val adjX = x - bodyText.totalPaddingLeft + bodyText.scrollX
        val adjY = y - bodyText.totalPaddingTop + bodyText.scrollY
        if (adjX < 0f || adjY < 0f) return -1
        val line = layout.getLineForVertical(adjY.toInt())
        if (line < 0 || line >= layout.lineCount) return -1
        if (adjY < layout.getLineTop(line) || adjY >= layout.getLineBottom(line)) return -1
        // Reject taps in trailing whitespace outside the rendered line glyphs.
        if (adjX < layout.getLineLeft(line) || adjX > layout.getLineRight(line)) return -1
        val offset = layout.getOffsetForHorizontal(line, adjX)
        // getOffsetForHorizontal returns the nearest caret. Either side of
        // that caret may belong to a different link, or to plain text.
        for ((index, link) in current.links.withIndex()) {
            if (offset !in link.start..link.end) continue
            val start = max(layout.getLineStart(line), link.start)
            val end = min(layout.getLineVisibleEnd(line), link.end)
            if (start >= end) continue
            val path = Path()
            layout.getSelectionPath(start, end, path)
            val area = Region()
            area.setPath(path, Region(0, 0, layout.width, layout.height))
            if (area.contains(adjX.toInt(), adjY.toInt())) return index
        }
        return -1
    }

    private fun dispatchLink(boundRevision: Int, index: Int, span: LinkSpan? = null) {
        val current = model ?: return
        if (span != null && span !in appliedLinkSpans) return
        if (disposed || activeRevision != boundRevision || current.revision != boundRevision) return
        if (isSelectionActive() || index !in current.links.indices) return
        action("link", mapOf("revision" to activeRevision, "index" to index))
    }

    private inner class LinkSpan(
        private val index: Int,
    ) : ClickableSpan() {
        override fun onClick(widget: View) {
            dispatchLink(activeRevision, index, this)
        }

        override fun updateDrawState(ds: TextPaint) {
            // Link color and underline come from `spans`; keep TextPaint untouched.
        }
    }

    private fun isSelectionActive(): Boolean {
        val s = bodyText.selectionStart
        val e = bodyText.selectionEnd
        return s >= 0 && e >= 0 && s != e
    }

    private fun handleSelectionChanged(selStart: Int, selEnd: Int) {
        if (disposed || !rendered || isMutatingText) return
        val active = selStart >= 0 && selEnd >= 0 && selStart != selEnd
        val moved = when {
            !active || !lastReportedSelectionActive || isMutatingText -> -1
            selStart == previousStart && selEnd != previousEnd -> selEnd
            selEnd == previousEnd && selStart != previousStart -> selStart
            else -> -1
        }
        previousStart = selStart
        previousEnd = selEnd
        // Only selection handles move the outer list. A new selection,
        // select-all, or a streaming refresh should leave the viewport alone.
        if (moved >= 0 && isAttachedToWindow &&
            !(min(selStart, selEnd) == 0 && max(selStart, selEnd) == bodyText.length())
        ) {
            bodyText.layout?.let { layout ->
                val line = layout.getLineForOffset(moved.coerceAtMost(layout.text.length))
                val center = (layout.getLineTop(line) + layout.getLineBottom(line)) / 2.0
                val y = (bodyText.totalPaddingTop + center) / resources.displayMetrics.density
                action("edge", mapOf("revision" to activeRevision, "y" to y))
            }
        }
        if (active == lastReportedSelectionActive) return
        lastReportedSelectionActive = active
        action("selection", mapOf("revision" to activeRevision, "active" to active))
    }

    private fun splitsSurrogatePair(text: String, index: Int): Boolean {
        if (index <= 0 || index >= text.length) return false
        return Character.isHighSurrogate(text[index - 1]) && Character.isLowSurrogate(text[index])
    }

    private fun validSelectRange(text: String): Pair<Int, Int>? {
        val rawStart = bodyText.selectionStart
        val rawEnd = bodyText.selectionEnd
        if (rawStart < 0 || rawEnd < 0) return null
        val start = min(rawStart, rawEnd)
        val end = max(rawStart, rawEnd)
        if (start < 0 || end <= start || end > text.length) return null
        if (splitsSurrogatePair(text, start) || splitsSurrogatePair(text, end)) return null
        if (text.substring(start, end).isBlank()) return null
        return start to end
    }

    private fun syncCustomMenuItems(menu: Menu): Boolean {
        val current = model
        val valid = !disposed && current != null && validSelectRange(current.text) != null
        val count = if (valid) min(current.actions.size, MAX_CUSTOM_ACTIONS) else 0
        var changed = false
        for (i in 0 until MAX_CUSTOM_ACTIONS) {
            val id = ACTION_ID_BASE + i
            val existing = menu.findItem(id)
            if (i < count) {
                val label = current!!.actions[i]
                if (existing == null) {
                    menu.add(Menu.NONE, id, Menu.FIRST + 1 + i, label)
                    changed = true
                } else if (existing.title != label || !existing.isVisible || !existing.isEnabled) {
                    existing.title = label
                    existing.isVisible = true
                    existing.isEnabled = true
                    changed = true
                }
            } else if (existing != null) {
                menu.removeItem(id)
                changed = true
            }
        }
        return changed
    }

    private fun scheduleHeightReport() {
        if (height == null || disposed) return
        removeCallbacks(reportRunnable)
        post(reportRunnable)
    }

    private fun measureAndReportHeight(force: Boolean) {
        if (height == null || disposed || model == null || width <= 0) return
        bodyText.measure(
            MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED),
        )
        val nextDp = bodyText.measuredHeight / resources.displayMetrics.density.toDouble()
        if (nextDp > 0 && (force || lastReportedHeightDp < 0.0 || abs(nextDp - lastReportedHeightDp) >= 0.5)) {
            lastReportedHeightDp = nextDp
            height(nextDp)
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && w != oldw) {
            lastMeasuredWidth = w
            lastReportedHeightDp = -1.0
            measureAndReportHeight(force = true)
        }
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        val w = r - l
        val widthChanged = w > 0 && w != lastMeasuredWidth
        if (widthChanged) lastMeasuredWidth = w
        measureAndReportHeight(force = widthChanged)
    }

    private fun applyMetrics(current: NativeMessageBodyModel) {
        bodyText.setTextSize(TypedValue.COMPLEX_UNIT_SP, current.size.toFloat())
        val px = bodyText.textSize
        val metrics = bodyText.paint.fontMetricsInt
        val extra = max(0f, current.lineHeight.toFloat() * px - (metrics.descent - metrics.ascent))
        bodyText.setLineSpacing(extra, 1f)
        // TextView does not add line spacing to its final line.
        val top = (extra / 2f).roundToInt()
        val bottom = extra.roundToInt() - top
        bodyText.letterSpacing = (current.letterSpacing / current.size).toFloat()
        applyDecoration(current, top, bottom)
    }

    private fun weightedTypeface(base: Typeface, weight: Int?): Typeface {
        if (weight == null) return base
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            Typeface.create(base, weight, false)
        } else {
            Typeface.create(base, if (weight >= 600) Typeface.BOLD else Typeface.NORMAL)
        }
    }

    private fun applyDecoration(current: NativeMessageBodyModel, top: Int, bottom: Int) {
        val startInset = when (current.decoration) {
            "marker" -> dp(11)
            "quote" -> dp(15)
            else -> 0
        }
        val bottomInset = if (current.decoration == "underline") dp(4) else 0
        bodyText.setPaddingRelative(startInset, top, 0, bottom + bottomInset)
        bodyText.background = if (current.decoration == "none") {
            android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
        } else {
            MessageDecorationDrawable(current.decoration, current.rule!!)
        }
    }

    private inner class MessageDecorationDrawable(
        private val decoration: String,
        private val color: Int,
    ) : Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = this@MessageDecorationDrawable.color }

        override fun draw(canvas: Canvas) {
            val bounds = bounds
            val density = resources.displayMetrics.density
            when (decoration) {
                "marker", "quote" -> {
                    val width = density * 3f
                    val rtl = bodyText.layoutDirection == View.LAYOUT_DIRECTION_RTL
                    val left = if (rtl) bounds.right - width else bounds.left.toFloat()
                    canvas.drawRect(left, bounds.top.toFloat(), left + width, bounds.bottom.toFloat(), paint)
                }
                "underline" -> {
                    val thickness = density
                    canvas.drawRect(
                        bounds.left.toFloat(),
                        bounds.bottom - thickness,
                        bounds.right.toFloat(),
                        bounds.bottom.toFloat(),
                        paint,
                    )
                }
            }
        }

        override fun setAlpha(alpha: Int) {
            paint.alpha = alpha
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            paint.colorFilter = colorFilter
        }

        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        model?.let(::applyMetrics)
        lastReportedHeightDp = -1.0
        requestLayout()
        scheduleHeightReport()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(reportRunnable)
        super.onDetachedFromWindow()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()

    private fun withAlpha(color: Int, alpha: Int): Int =
        (color and 0x00FFFFFF) or (alpha.coerceIn(0, 255) shl 24)

    /** Selectable [TextView] forwarding selection transitions and passive touch observation. */
    internal class SelectionTextView(context: Context) : TextView(context) {
        var selectionListener: ((Int, Int) -> Unit)? = null
        var touchObserver: ((MotionEvent) -> Unit)? = null
        var touchPostObserver: ((MotionEvent) -> Unit)? = null
        var clickHandler: (() -> Boolean)? = null

        override fun onSelectionChanged(selStart: Int, selEnd: Int) {
            super.onSelectionChanged(selStart, selEnd)
            selectionListener?.invoke(selStart, selEnd)
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            touchObserver?.invoke(event)
            val result = super.onTouchEvent(event)
            touchPostObserver?.invoke(event)
            return result
        }

        override fun performClick(): Boolean {
            val handled = clickHandler?.invoke() == true
            val base = super.performClick()
            return handled || base
        }
    }

    internal companion object {
        const val ACTION_ID_BASE = Menu.FIRST + 200
        private const val MAX_CUSTOM_ACTIONS = 32
    }
}

package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

internal data class NativeComposerPaletteRow(
    val kind: String,
    val title: String,
    val detail: String?,
    val icon: Int?,
    val semantics: String?,
    val selected: Boolean,
    val drillLabel: String?,
    val emoji: String? = null,
    val iconTint: Int? = null,
)

internal data class NativeComposerPaletteModel(
    val revision: Int,
    val fg: Int,
    val muted: Int,
    val subtle: Int,
    val accent: Int,
    val enterIcon: Int,
    val drillIcon: Int,
    val rows: List<NativeComposerPaletteRow>,
    val highlight: NativeCardStyle?,
) {
    companion object {
        val VALID_KINDS = setOf("item", "hint", "heading", "empty", "loading")
        private const val MAX_TEXT_LENGTH = 4096

        // A long host-provided description must not hide the rest of the menu.
        private fun displayText(text: String): String {
            if (text.length <= MAX_TEXT_LENGTH) return text
            val end = if (text[MAX_TEXT_LENGTH - 1].isHighSurrogate()) MAX_TEXT_LENGTH - 1 else MAX_TEXT_LENGTH
            return text.take(end) + "…"
        }

        private fun parseColor(map: Map<*, *>, key: String): Int? = when (val value = map[key]) {
            is Int -> value
            is Long -> value.takeIf { it in 0..0xffffffffL }?.toInt()
            else -> null
        }

        private fun parseCodePoint(map: Map<*, *>, key: String): Int? = when (val value = map[key]) {
            is Int -> value.takeIf { it > 0 && Character.isValidCodePoint(it) }
            is Long -> value.takeIf { it in 1L..0x10ffffL }?.toInt()?.takeIf { Character.isValidCodePoint(it) }
            else -> null
        }

        private fun parseOptionalText(map: Map<*, *>, key: String): String? {
            val raw = map[key] ?: return null
            val text = raw as? String ?: return null
            return text.takeIf { it.isNotEmpty() }?.let(::displayText)
        }

        fun parse(value: Any?): NativeComposerPaletteModel? {
            val map = value as? Map<*, *> ?: return null
            val revision = (map["revision"] as? Int)?.takeIf { it >= 1 } ?: return null
            val fg = parseColor(map, "fg") ?: return null
            val muted = parseColor(map, "muted") ?: return null
            val subtle = parseColor(map, "subtle") ?: return null
            val accent = parseColor(map, "accent") ?: return null
            val enterIcon = parseCodePoint(map, "enterIcon") ?: return null
            val drillIcon = parseCodePoint(map, "drillIcon") ?: return null
            val rawRows = map["rows"] as? List<*> ?: return null
            val rows = ArrayList<NativeComposerPaletteRow>(rawRows.size)
            for (raw in rawRows) {
                val item = raw as? Map<*, *> ?: return null
                val kind = item["kind"] as? String ?: return null
                if (kind !in VALID_KINDS) return null
                val title = (item["title"] as? String)?.let(::displayText) ?: return null
                val detail = parseOptionalText(item, "detail")
                val icon = if (item.containsKey("icon") && item["icon"] != null) {
                    parseCodePoint(item, "icon") ?: return null
                } else {
                    null
                }
                val semantics = parseOptionalText(item, "semantics")
                val selected = when (val rawSelected = item["selected"]) {
                    null -> false
                    is Boolean -> rawSelected
                    else -> return null
                }
                val drillLabel = parseOptionalText(item, "drillLabel")?.takeIf { it.isNotBlank() }
                rows.add(
                    NativeComposerPaletteRow(
                        kind = kind,
                        title = title,
                        detail = detail,
                        icon = icon,
                        emoji = parseOptionalText(item, "emoji")?.takeIf { it.length <= 32 },
                        iconTint = parseColor(item, "iconTint"),
                        semantics = semantics,
                        selected = selected && kind == "item",
                        drillLabel = if (kind == "item") drillLabel else null,
                    ),
                )
            }
            return NativeComposerPaletteModel(
                revision = revision,
                fg = fg,
                muted = muted,
                subtle = subtle,
                accent = accent,
                enterIcon = enterIcon,
                drillIcon = drillIcon,
                rows = rows,
                highlight = NativeCardStyle.from(map),
            )
        }
    }
}

/**
 * Transparent, self-scrolling Android-native candidate palette shared by `/`
 * commands and `@` mentions above the chat composer.
 *
 * Flutter owns the outer glass popover shell and input focus; this view never
 * steals focus and reports its clamped content height (max 308dp).
 */
public class NativeComposerPalette(
    context: Context,
    private val action: (String, Map<String, Any>) -> Unit,
    private val height: (Double) -> Unit,
) : FrameLayout(context) {
    internal val listView: ListView

    private val adapter = PaletteAdapter()
    private val scratchByType = arrayOfNulls<View>(VIEW_TYPE_COUNT)
    private val rowInsetPx = dp(ROW_INSET_DP)
    private val iconSlotPx = dp(ICON_SLOT_DP)
    private val iconGapPx = dp(ICON_GAP_DP)
    private val headingStartPx = dp(HEADING_START_DP)
    private val maxHeightPx = dp(MAX_HEIGHT_DP.roundToInt())

    private var current: NativeComposerPaletteModel? = null
    private var iconsTypeface: Typeface = Typeface.DEFAULT
    private var bodyTypeface: Typeface = Typeface.DEFAULT
    private var lastReportedHeightDp: Double? = null
    private var disposed = false
    private var pendingScrollRevision: Int? = null
    private var pendingScrollIndex: Int? = null

    init {
        setBackgroundColor(Color.TRANSPARENT)
        isFocusable = false
        isFocusableInTouchMode = false

        listView = ListView(context).apply {
            setBackgroundColor(Color.TRANSPARENT)
            divider = null
            dividerHeight = 0
            selector = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
            cacheColorHint = Color.TRANSPARENT
            clipToPadding = false
            isVerticalScrollBarEnabled = true
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            isFocusable = false
            isFocusableInTouchMode = false
            itemsCanFocus = false
            adapter = this@NativeComposerPalette.adapter
        }
        addView(listView, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val hMode = MeasureSpec.getMode(heightMeasureSpec)
        val hSize = MeasureSpec.getSize(heightMeasureSpec)
        val cappedHeightSpec = when (hMode) {
            MeasureSpec.UNSPECIFIED -> MeasureSpec.makeMeasureSpec(maxHeightPx, MeasureSpec.AT_MOST)
            MeasureSpec.AT_MOST -> MeasureSpec.makeMeasureSpec(min(hSize, maxHeightPx), MeasureSpec.AT_MOST)
            else -> MeasureSpec.makeMeasureSpec(min(hSize, maxHeightPx), MeasureSpec.EXACTLY)
        }
        super.onMeasure(widthMeasureSpec, cappedHeightSpec)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        val pendingRev = pendingScrollRevision
        val pendingIdx = pendingScrollIndex
        if (!disposed && pendingRev != null && pendingIdx != null && listView.height > 0 && listView.width > 0) {
            pendingScrollRevision = null
            pendingScrollIndex = null
            if (current?.revision == pendingRev && pendingIdx in 0 until adapter.count) {
                ensureVisible(pendingIdx)
                if (listView.isLayoutRequested) {
                    // setSelectionFromTop requests layout. With unchanged bounds
                    // View.layout alone skips onLayout until the next measure.
                    listView.measure(
                        MeasureSpec.makeMeasureSpec(listView.width, MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(listView.height, MeasureSpec.EXACTLY),
                    )
                    listView.layout(listView.left, listView.top, listView.right, listView.bottom)
                }
            }
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (!disposed && w > 0 && w != oldw && current != null) {
            reportContentHeight(w)
        }
    }

    fun render(data: Map<*, *>, icons: Typeface, font: Typeface) {
        if (disposed) return
        val next = NativeComposerPaletteModel.parse(data)
            ?: throw IllegalArgumentException("Invalid composer palette model")
        val previous = current
        if (previous != null && next.revision < previous.revision) return
        val prevSelected = previous?.rows?.indexOfFirst { it.kind == "item" && it.selected } ?: -1
        val nextSelected = next.rows.indexOfFirst { it.kind == "item" && it.selected }

        current = next
        iconsTypeface = icons
        bodyTypeface = font

        val isSingleStatus = next.rows.size == 1 && (next.rows[0].kind == "empty" || next.rows[0].kind == "loading")
        val vPad = if (isSingleStatus) 0 else rowInsetPx
        if (listView.paddingTop != vPad || listView.paddingBottom != vPad) {
            listView.setPadding(0, vPad, 0, vPad)
        }

        adapter.notifyDataSetChanged()
        reportContentHeight(if (width > 0) width else resources.displayMetrics.widthPixels)

        if (nextSelected >= 0 && (previous == null || prevSelected != nextSelected || previous.revision != next.revision)) {
            // Wait for ListView to consume notifyDataSetChanged first. Its
            // saved scroll position would otherwise override the new selection.
            pendingScrollRevision = next.revision
            pendingScrollIndex = nextSelected
        }
    }

    fun dispose() {
        if (disposed) return
        disposed = true
        pendingScrollRevision = null
        pendingScrollIndex = null
        listView.adapter = null
        scratchByType.fill(null)
        current = null
        lastReportedHeightDp = null
    }

    private fun ensureVisible(index: Int) {
        val count = adapter.count
        if (index !in 0 until count) return
        val first = listView.firstVisiblePosition
        val last = listView.lastVisiblePosition
        val viewTopBound = listView.paddingTop
        val viewBottomBound = listView.height - listView.paddingBottom
        if (index in first..last) {
            val child = listView.getChildAt(index - first) ?: return
            if (child.top >= viewTopBound && child.bottom <= viewBottomBound) return
            if (child.top < viewTopBound) {
                listView.setSelectionFromTop(index, 0)
            } else {
                listView.setSelectionFromTop(index, (viewBottomBound - child.height - viewTopBound).coerceAtLeast(0))
            }
        } else {
            listView.setSelectionFromTop(index, 0)
        }
    }

    private fun reportContentHeight(availableWidthPx: Int) {
        val model = current ?: return
        val density = resources.displayMetrics.density
        if (density <= 0f) return
        val widthPx = availableWidthPx.coerceAtLeast(1)
        val widthSpec = MeasureSpec.makeMeasureSpec(widthPx, MeasureSpec.EXACTLY)
        val heightSpec = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        var totalPx = if (model.rows.isEmpty()) 0 else listView.paddingTop + listView.paddingBottom
        for (i in model.rows.indices) {
            val viewType = adapter.getItemViewType(i)
            val holderView = adapter.getView(i, scratchByType[viewType], listView)
            scratchByType[viewType] = holderView
            holderView.measure(widthSpec, heightSpec)
            totalPx += holderView.measuredHeight
            if (totalPx >= maxHeightPx) {
                totalPx = maxHeightPx
                break
            }
        }
        val heightDp = min(MAX_HEIGHT_DP, totalPx / density.toDouble())
        val prev = lastReportedHeightDp
        if (prev == null || abs(heightDp - prev) >= 0.5) {
            lastReportedHeightDp = heightDp
            height(heightDp)
        }
    }

    private fun emitItemAction(method: String, boundRevision: Int, boundIndex: Int) {
        if (disposed) return
        val model = current ?: return
        if (boundRevision != model.revision) return
        val row = model.rows.getOrNull(boundIndex) ?: return
        if (row.kind != "item" || (method == "drill" && row.drillLabel == null)) return
        action(method, mapOf("revision" to model.revision, "index" to boundIndex))
    }

    private fun glyph(codePoint: Int): String = String(Character.toChars(codePoint))

    private fun withAlpha(color: Int, alpha: Float): Int {
        val a = (Color.alpha(color) * alpha).roundToInt().coerceIn(0, 255)
        return Color.argb(a, Color.red(color), Color.green(color), Color.blue(color))
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).roundToInt()

    private inner class PaletteAdapter : BaseAdapter() {
        override fun getCount(): Int = current?.rows?.size ?: 0

        override fun getItem(position: Int): NativeComposerPaletteRow? = current?.rows?.getOrNull(position)

        override fun getItemId(position: Int): Long = position.toLong()

        override fun areAllItemsEnabled(): Boolean = false

        override fun isEnabled(position: Int): Boolean = getItem(position)?.kind == "item"

        override fun getViewTypeCount(): Int = VIEW_TYPE_COUNT

        override fun getItemViewType(position: Int): Int = when (getItem(position)?.kind) {
            "item" -> TYPE_ITEM
            "hint" -> TYPE_HINT
            "heading" -> TYPE_HEADING
            "empty" -> TYPE_EMPTY
            "loading" -> TYPE_LOADING
            else -> TYPE_EMPTY
        }

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val model = current ?: return View(context)
            val row = model.rows[position]
            val type = getItemViewType(position)
            return when (type) {
                TYPE_ITEM, TYPE_HINT -> {
                    val holder = (convertView?.tag as? TileHolder) ?: createTileHolder(isItem = type == TYPE_ITEM)
                    bindTileHolder(holder, model, row, position, isItem = type == TYPE_ITEM)
                    holder.outer
                }
                TYPE_HEADING -> {
                    val view = (convertView as? TextView) ?: createHeadingView()
                    bindHeadingView(view, model, row, isFirst = position == 0)
                    view
                }
                else -> {
                    val holder = (convertView?.tag as? StatusHolder) ?: createStatusHolder(loading = type == TYPE_LOADING)
                    bindStatusHolder(holder, model, row, loading = type == TYPE_LOADING)
                    holder.root
                }
            }
        }
    }

    private class TileHolder(
        val outer: FrameLayout,
        val container: LinearLayout,
        val iconView: TextView,
        val titleView: TextView,
        val detailView: TextView,
        val enterView: TextView,
        val drillButton: TextView,
        var boundRevision: Int = 0,
        var boundIndex: Int = -1,
        var boundSelected: Boolean = false,
        var boundDrillLabel: String? = null,
    )

    private class StatusHolder(
        val root: LinearLayout,
        val iconView: TextView,
        val spinner: ProgressBar,
        val textView: TextView,
    )

    private fun createTileHolder(isItem: Boolean): TileHolder {
        val outer = FrameLayout(context).apply {
            setBackgroundColor(Color.TRANSPARENT)
            setPadding(rowInsetPx, 0, rowInsetPx, 0)
            isFocusable = false
            isFocusableInTouchMode = false
        }
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(ITEM_MIN_HEIGHT_DP)
            isFocusable = false
            isFocusableInTouchMode = false
            isClickable = isItem
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        }
        val iconView = TextView(context).apply {
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            isFocusable = false
        }
        val textColumn = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }
        val titleView = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            isFocusable = false
        }
        val detailView = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            isFocusable = false
        }
        val enterView = TextView(context).apply {
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            isFocusable = false
        }
        val drillButton = TextView(context).apply {
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            minWidth = dp(48)
            minHeight = dp(48)
            isClickable = true
            isFocusable = false
            isFocusableInTouchMode = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            visibility = View.GONE
        }

        textColumn.addView(titleView, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        textColumn.addView(
            detailView,
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(1) },
        )

        container.addView(iconView, LinearLayout.LayoutParams(iconSlotPx, WRAP_CONTENT))
        container.addView(
            textColumn,
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginStart = iconGapPx },
        )
        container.addView(
            enterView,
            LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(8) },
        )
        container.addView(drillButton, LinearLayout.LayoutParams(dp(48), dp(48)))
        outer.addView(container, LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        val holder = TileHolder(outer, container, iconView, titleView, detailView, enterView, drillButton)
        outer.tag = holder

        if (isItem) {
            container.setOnClickListener {
                emitItemAction("pick", holder.boundRevision, holder.boundIndex)
            }
            drillButton.setOnClickListener {
                emitItemAction("drill", holder.boundRevision, holder.boundIndex)
            }
            drillButton.accessibilityDelegate = object : View.AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.className = Button::class.java.name
                }
            }
            container.accessibilityDelegate = object : View.AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.className = Button::class.java.name
                    info.isSelected = holder.boundSelected
                    val drillLabel = holder.boundDrillLabel
                    if (!drillLabel.isNullOrBlank()) {
                        info.addAction(
                            AccessibilityNodeInfo.AccessibilityAction(ACTION_DRILL_ID, drillLabel),
                        )
                    }
                }

                override fun performAccessibilityAction(host: View, action: Int, args: Bundle?): Boolean {
                    if (action == ACTION_DRILL_ID && !holder.boundDrillLabel.isNullOrBlank()) {
                        emitItemAction("drill", holder.boundRevision, holder.boundIndex)
                        return true
                    }
                    return super.performAccessibilityAction(host, action, args)
                }
            }
        }
        return holder
    }

    private fun bindTileHolder(
        holder: TileHolder,
        model: NativeComposerPaletteModel,
        row: NativeComposerPaletteRow,
        position: Int,
        isItem: Boolean,
    ) {
        holder.boundRevision = model.revision
        holder.boundIndex = position
        holder.boundSelected = row.selected
        holder.boundDrillLabel = row.drillLabel

        val hasDrill = isItem && !row.drillLabel.isNullOrBlank()
        holder.container.setPaddingRelative(dp(6), dp(8), if (hasDrill) 0 else dp(12), dp(8))
        val fill = if (row.selected) withAlpha(model.fg, 0.06f) else Color.TRANSPARENT
        holder.container.background = model.highlight?.control(holder.container, fill) ?: GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(HIGHLIGHT_RADIUS_DP).toFloat()
            setColor(fill)
        }
        holder.container.isSelected = row.selected
        holder.container.isClickable = isItem
        holder.container.contentDescription = listOfNotNull(row.semantics ?: row.title, row.detail).joinToString(" · ")

        if (row.icon != null) {
            holder.iconView.typeface = if (row.emoji == null) iconsTypeface else Typeface.DEFAULT
            holder.iconView.text = row.emoji ?: glyph(row.icon)
            holder.iconView.setTextColor(row.iconTint ?: model.muted)
            holder.iconView.visibility = View.VISIBLE
        } else {
            holder.iconView.text = ""
            holder.iconView.visibility = View.INVISIBLE
        }

        holder.titleView.typeface = bodyTypeface
        holder.titleView.text = row.title
        holder.titleView.setTextColor(model.fg)

        if (!row.detail.isNullOrEmpty()) {
            holder.detailView.typeface = bodyTypeface
            holder.detailView.text = row.detail
            holder.detailView.setTextColor(model.subtle)
            holder.detailView.visibility = View.VISIBLE
        } else {
            holder.detailView.text = ""
            holder.detailView.visibility = View.GONE
        }

        if (isItem) {
            holder.enterView.typeface = iconsTypeface
            holder.enterView.text = glyph(model.enterIcon)
            holder.enterView.setTextColor(model.subtle)
            holder.enterView.visibility = if (row.selected) View.VISIBLE else View.INVISIBLE
        } else {
            holder.enterView.visibility = View.GONE
        }

        if (hasDrill) {
            holder.drillButton.typeface = iconsTypeface
            holder.drillButton.text = glyph(model.drillIcon)
            holder.drillButton.setTextColor(model.subtle)
            holder.drillButton.contentDescription = row.drillLabel
            holder.drillButton.visibility = View.VISIBLE
        } else {
            holder.drillButton.text = ""
            holder.drillButton.contentDescription = null
            holder.drillButton.visibility = View.GONE
        }
    }

    private fun createHeadingView(): TextView = TextView(context).apply {
        // The height probe rebinds this TextView before ListView has ever
        // attached it. TextView.checkForRelayout needs real row parameters.
        layoutParams = android.widget.AbsListView.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        isFocusable = false
        isFocusableInTouchMode = false
        isClickable = false
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        if (Build.VERSION.SDK_INT >= 28) {
            isAccessibilityHeading = true
        }
    }

    private fun bindHeadingView(
        view: TextView,
        model: NativeComposerPaletteModel,
        row: NativeComposerPaletteRow,
        isFirst: Boolean,
    ) {
        view.setPaddingRelative(headingStartPx, dp(if (isFirst) 12 else 8), dp(16), dp(4))
        view.typeface = bodyTypeface
        view.text = row.title
        view.setTextColor(model.subtle)
        view.contentDescription = row.semantics ?: row.title
    }

    private fun createStatusHolder(loading: Boolean): StatusHolder {
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPaddingRelative(dp(12), dp(14), dp(18), dp(14))
            isFocusable = false
            isFocusableInTouchMode = false
            isClickable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        }
        val iconView = TextView(context).apply {
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            isFocusable = false
            visibility = if (loading) View.GONE else View.VISIBLE
        }
        val spinner = ProgressBar(context, null, android.R.attr.progressBarStyleSmall).apply {
            isIndeterminate = true
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            visibility = if (loading) View.VISIBLE else View.GONE
        }
        val textView = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            isFocusable = false
        }
        val slot = FrameLayout(context).apply {
            isFocusable = false
            addView(iconView, LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.CENTER))
            addView(spinner, LayoutParams(dp(16), dp(16), Gravity.CENTER))
        }
        root.addView(slot, LinearLayout.LayoutParams(iconSlotPx, WRAP_CONTENT))
        root.addView(
            textView,
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginStart = iconGapPx },
        )
        val holder = StatusHolder(root, iconView, spinner, textView)
        root.tag = holder
        return holder
    }

    private fun bindStatusHolder(
        holder: StatusHolder,
        model: NativeComposerPaletteModel,
        row: NativeComposerPaletteRow,
        loading: Boolean,
    ) {
        if (loading) {
            holder.iconView.visibility = View.GONE
            holder.spinner.visibility = View.VISIBLE
            holder.spinner.indeterminateTintList = ColorStateList.valueOf(model.subtle)
        } else {
            holder.spinner.visibility = View.GONE
            if (row.icon != null) {
                holder.iconView.typeface = iconsTypeface
                holder.iconView.text = glyph(row.icon)
                holder.iconView.setTextColor(model.subtle)
                holder.iconView.visibility = View.VISIBLE
            } else {
                holder.iconView.text = ""
                holder.iconView.visibility = View.INVISIBLE
            }
        }
        holder.textView.typeface = bodyTypeface
        holder.textView.text = row.title
        holder.textView.setTextColor(model.subtle)
        holder.root.contentDescription = row.semantics ?: row.title
    }

    companion object {
        const val MAX_HEIGHT_DP = 308.0
        private const val ROW_INSET_DP = 6
        private const val HIGHLIGHT_RADIUS_DP = 22
        private const val ITEM_MIN_HEIGHT_DP = 52
        private const val ICON_SLOT_DP = 32
        private const val ICON_GAP_DP = 10
        private const val HEADING_START_DP = ROW_INSET_DP + 6 + ICON_SLOT_DP + ICON_GAP_DP
        private const val TYPE_ITEM = 0
        private const val TYPE_HINT = 1
        private const val TYPE_HEADING = 2
        private const val TYPE_EMPTY = 3
        private const val TYPE_LOADING = 4
        private const val VIEW_TYPE_COUNT = 5
        internal const val ACTION_DRILL_ID = 0x5f12a001
    }
}

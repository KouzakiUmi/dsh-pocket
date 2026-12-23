package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.StateListDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

/** A single model entry parsed from the Dart platform-view payload. */
internal data class ModelPickerItem(
    val id: String,
    val label: String,
    val description: String?,
)

/** Theme ARGB colors supplied by Flutter so light and dark modes match the host sheet. */
internal data class ModelPickerColors(
    val surface: Int,
    val primary: Int,
    val text: Int,
    val muted: Int,
    val outline: Int,
    val cardStyle: NativeCardStyle? = null,
    val selectedFill: Int? = null,
    val selectedStroke: Int? = null,
) {
    companion object {
        val DEFAULT = ModelPickerColors(
            surface = 0xFFFFFFFF.toInt(),
            primary = 0xFF2563EB.toInt(),
            text = 0xFF111827.toInt(),
            muted = 0xFF6B7280.toInt(),
            outline = 0xFFE5E7EB.toInt(),
        )

        fun parse(raw: Any?): ModelPickerColors {
            val map = raw as? Map<*, *> ?: return DEFAULT
            return ModelPickerColors(
                surface = intColor(map["surface"], DEFAULT.surface),
                primary = intColor(map["primary"], DEFAULT.primary),
                text = intColor(map["text"], DEFAULT.text),
                muted = intColor(map["muted"], DEFAULT.muted),
                outline = intColor(map["outline"], DEFAULT.outline),
                cardStyle = NativeCardStyle.from(map),
                selectedFill = (map["selectedFill"] as? Number)?.toInt(),
                selectedStroke = (map["selectedStroke"] as? Number)?.toInt(),
            )
        }

        private fun intColor(value: Any?, fallback: Int): Int = when (value) {
            is Int -> value
            is Long -> value.toInt()
            is Number -> value.toInt()
            else -> fallback
        }
    }
}

/** Immutable view state for [NativeModelPicker]. */
internal data class ModelPickerState(
    val revision: Int = 0,
    val catalog: List<ModelPickerItem> = emptyList(),
    val models: List<ModelPickerItem> = catalog,
    val current: String? = null,
    val enabled: Boolean = true,
    val textScale: Float = 1f,
    val compact: Boolean = false,
    val agentCards: Boolean = false,
    val dshRowHeights: List<Int>? = null,
    val columns: Int = ModelPickerLogic.DEFAULT_COLUMNS,
    val colors: ModelPickerColors = ModelPickerColors.DEFAULT,
)

/** Pure-Kotlin parser and layout/guard logic for [NativeModelPicker] (unit-testable without Robolectric). */
internal object ModelPickerLogic {
    const val ROW_HEIGHT_DP = 68
    const val COMPACT_ROW_HEIGHT_DP = 52
    const val GAP_DP = 12
    const val DEFAULT_COLUMNS = 2
    const val MAX_HEIGHT_DP = 340
    const val LARGE_MAX_HEIGHT_DP = 400
    const val MIN_TEXT_SCALE = 0.8f
    const val MAX_TEXT_SCALE = 3.0f
    const val LARGE_TEXT_SCALE = 1.375f

    fun parseTextScale(raw: Any?): Float {
        val value = (raw as? Number)?.toFloat() ?: return 1f
        return if (value.isFinite()) value.coerceIn(MIN_TEXT_SCALE, MAX_TEXT_SCALE) else 1f
    }

    fun isLargeText(textScale: Float): Boolean = textScale > LARGE_TEXT_SCALE

    fun effectiveColumns(columns: Int, textScale: Float): Int =
        if (isLargeText(textScale)) 1 else columns.coerceIn(1, 2)

    fun rowCount(itemCount: Int, columns: Int): Int {
        val count = itemCount.coerceAtLeast(0)
        if (count == 0) return 0
        val cols = columns.coerceIn(1, 2)
        return 1 + (count - 1) / cols
    }

    fun parse(args: Map<*, *>, previous: ModelPickerState? = null): ModelPickerState {
        val revision = (args["revision"] as? Number)?.toInt() ?: 0
        val currentRaw = args["current"] as? String
        val current = currentRaw?.takeIf { it.isNotEmpty() }
        val enabled = args["enabled"] as? Boolean ?: true
        val textScale = parseTextScale(args["textScale"])
        val compactRaw = args["compact"]
        require("compact" !in args || compactRaw is Boolean)
        val compact = compactRaw as? Boolean ?: false
        val columnsRaw = args["columns"]
        val columns = when {
            "columns" !in args -> if (isLargeText(textScale)) 1 else DEFAULT_COLUMNS
            columnsRaw is Int && columnsRaw in 1..2 -> columnsRaw
            columnsRaw is Long && columnsRaw in 1L..2L -> columnsRaw.toInt()
            else -> throw IllegalArgumentException("columns must be 1 or 2")
        }
        val colors = ModelPickerColors.parse(args["colors"])
        val hasModels = "models" in args
        val catalog = if (hasModels) {
            parseCatalog(args["models"] as? List<*> ?: emptyList<Any?>())
        } else {
            // A failed delta must reach the channel as an error so Flutter
            // can show a failure prompt and retry instead of displaying stale rows.
            require(previous != null && args["baseRevision"] == previous.revision && revision > previous.revision)
            previous.catalog
        }
        val reuse = args["reuseVisible"]
        require("reuseVisible" !in args || reuse is Boolean)
        val visible = args["visible"]
        val items = when {
            reuse == true -> {
                // A control-only update can reuse the last acknowledged slice.
                require(!hasModels && previous != null && "visible" !in args)
                previous.models
            }
            visible == null -> catalog
            else -> {
                require(visible is IntArray)
                visible.map { catalog[it] }
            }
        }

        val agentCards = args["agentCards"] == true
        // DSH supplies heights measured from all visible titles at the host
        // text scale. Do not override the host column count for large text.
        val heights = args["dshRowHeights"]?.let {
            require(!agentCards && it is IntArray && it.size == rowCount(items.size, columns))
            require(it.all { height -> height in 1..4096 })
            it.asList()
        }
        return ModelPickerState(
            revision = revision,
            catalog = catalog,
            models = items,
            current = current,
            enabled = enabled,
            textScale = textScale,
            compact = compact,
            agentCards = agentCards,
            dshRowHeights = heights,
            columns = if (agentCards) 1 else columns,
            colors = colors,
        )
    }

    private fun parseCatalog(rawModels: List<*>): List<ModelPickerItem> {
        val seen = LinkedHashSet<String>()
        val items = ArrayList<ModelPickerItem>(rawModels.size)
        for (entry in rawModels) {
            val map = entry as? Map<*, *> ?: continue
            val id = (map["id"] as? String).orEmpty()
            if (id.isBlank() || !seen.add(id)) continue
            val rawLabel = (map["label"] as? String)?.trim().orEmpty()
            val label = if (rawLabel.isNotEmpty()) rawLabel else id
            val description = (map["description"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
            items.add(ModelPickerItem(id = id, label = label, description = description))
        }
        return items
    }

    /** Accept the first render unconditionally; ignore stale out-of-order revisions afterwards. */
    fun shouldApply(hasRendered: Boolean, current: ModelPickerState, next: ModelPickerState): Boolean {
        if (!hasRendered) return true
        if (next.revision < current.revision) return false
        return next != current
    }

    /** Compute whether a pill click should dispatch `onPick(revision, id)`. */
    fun pickTarget(
        disposed: Boolean,
        state: ModelPickerState,
        position: Int,
        boundRevision: Int,
        boundId: String,
    ): Pair<Int, String>? {
        if (disposed || !state.enabled) return null
        val item = state.models.getOrNull(position) ?: return null
        if (boundRevision != state.revision || boundId != item.id) return null
        // Only the main chat's measured grid uses re-selection to dismiss.
        if (item.id == state.current && state.dshRowHeights == null) return null
        return state.revision to item.id
    }

    fun isSelected(state: ModelPickerState, item: ModelPickerItem): Boolean =
        state.current != null && state.current == item.id

    /** Labels shared by several catalog entries; those pills must show their IDs to stay apart. */
    fun duplicateLabels(catalog: List<ModelPickerItem>): Set<String> {
        val seen = HashSet<String>()
        val duplicates = HashSet<String>()
        for (item in catalog) {
            if (!seen.add(item.label)) duplicates.add(item.label)
        }
        return duplicates
    }

    /** Secondary line: the description, plus the full ID when the label alone is ambiguous. */
    fun rowSubtitle(item: ModelPickerItem, duplicateLabel: Boolean): String? = when {
        !duplicateLabel -> item.description
        item.description.isNullOrEmpty() -> item.id
        else -> "${item.description} · ${item.id}"
    }

    /** Spoken pill text: full label, description and complete identifier, never the ellipsized form. */
    fun rowContentDescription(item: ModelPickerItem): String = buildString {
        append(item.label)
        if (!item.description.isNullOrEmpty()) append(", ").append(item.description)
        if (item.id != item.label) append(", ").append(item.id)
    }

    fun withAlpha(color: Int, alpha: Int): Int {
        val clamped = alpha.coerceIn(0, 255)
        return (color and 0x00FFFFFF) or (clamped shl 24)
    }

    fun isCompactLayout(
        compact: Boolean,
        textScale: Float,
        visibleModels: List<ModelPickerItem>,
        duplicatedLabels: Set<String>,
    ): Boolean {
        if (!compact || isLargeText(textScale)) return false
        return visibleModels.none { !rowSubtitle(it, it.label in duplicatedLabels).isNullOrEmpty() }
    }

    fun rowHeightDp(textScale: Float = 1f, compact: Boolean = false, agentCards: Boolean = false): Int {
        val scale = if (textScale.isFinite()) textScale.coerceIn(MIN_TEXT_SCALE, MAX_TEXT_SCALE) else 1f
        if (compact && !isLargeText(scale)) return COMPACT_ROW_HEIGHT_DP
        val lines = if (isLargeText(scale)) 2 else 1
        val content = 16f + 3f + (15f * lines + 12f * (if (agentCards) 2 else lines)) * 1.3f * scale
        return max(ROW_HEIGHT_DP, ceil(content.toDouble()).toInt())
    }

    fun preferredHeightDp(
        itemCount: Int,
        textScale: Float = 1f,
        compact: Boolean = false,
        columns: Int = 1,
        agentCards: Boolean = false,
    ): Int {
        val count = itemCount.coerceAtLeast(0)
        if (count == 0) return 0
        val scale = if (textScale.isFinite()) textScale.coerceIn(MIN_TEXT_SCALE, MAX_TEXT_SCALE) else 1f
        val rows = rowCount(count, if (agentCards) 1 else effectiveColumns(columns, scale))
        val cap = if (isLargeText(scale)) LARGE_MAX_HEIGHT_DP else MAX_HEIGHT_DP
        val step = rowHeightDp(scale, compact, agentCards) + GAP_DP
        val fitSheet = !agentCards && rows <= 6 && !isLargeText(scale)
        val visible = if (fitSheet) rows else minOf(rows, max(1, (cap + GAP_DP) / step))
        return visible * step - GAP_DP
    }
}

/**
 * DSH uses measured theme cards in one or two columns. Agent uses a full-width card
 * with a leading title, two lines of detail and a trailing check. Both layouts
 * share recycled rows, revision guards and TalkBack RadioButton semantics.
 */
class NativeModelPicker(
    context: Context,
    private val onPick: (Int, String) -> Unit,
) : FrameLayout(context) {

    internal val listView = ListView(context)
    private val adapter = ModelRowAdapter()
    private var state = ModelPickerState()
    private var face = Typeface.DEFAULT
    private var duplicatedLabels: Set<String> = emptySet()
    private var compactRows = false
    // Immediately fence clicks, but don't flash the entire grid at half
    // opacity during a short catalog revalidation.
    private val dimGrid = Runnable { if (!disposed && !state.enabled) listView.alpha = 0.48f }
    private var hasRendered = false
    private var disposed = false

    init {
        setBackgroundColor(Color.TRANSPARENT)
        listView.apply {
            setBackgroundColor(Color.TRANSPARENT)
            divider = ColorDrawable(Color.TRANSPARENT)
            dividerHeight = dp(ModelPickerLogic.GAP_DP)
            setHeaderDividersEnabled(false)
            setFooterDividersEnabled(false)
            isVerticalScrollBarEnabled = true
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            isFastScrollEnabled = false
            selector = StateListDrawable()
            clipToPadding = false
            isClickable = false
            itemsCanFocus = true
            adapter = this@NativeModelPicker.adapter
        }
        addView(listView, LayoutParams(MATCH_PARENT, MATCH_PARENT))
    }

    fun render(args: Map<*, *>, typeface: Typeface = Typeface.DEFAULT) {
        if (disposed) return
        val next = ModelPickerLogic.parse(args, if (hasRendered) state else null)
        if (hasRendered && next.revision < state.revision) return
        if (face == typeface && !ModelPickerLogic.shouldApply(hasRendered, state, next)) return
        if (!hasRendered || state.enabled != next.enabled) {
            listView.isEnabled = next.enabled
            listView.removeCallbacks(dimGrid)
            when {
                next.enabled -> listView.alpha = 1f
                !hasRendered -> listView.alpha = 0.48f
                else -> listView.postDelayed(dimGrid, 180L)
            }
        }
        // Keep the native ListView and unmodified cards painted during a pick.
        if (hasRendered && face == typeface &&
            next == state.copy(revision = next.revision, current = next.current, enabled = next.enabled)) {
            val previous = state.revision
            state = next
            adapter.refreshSelection(previous)
            return
        }
        // Filtering keeps the acknowledged catalog, including its duplicate labels.
        if (state.catalog !== next.catalog) duplicatedLabels = ModelPickerLogic.duplicateLabels(next.catalog)
        compactRows = ModelPickerLogic.isCompactLayout(next.compact, next.textScale, next.models, duplicatedLabels)
        val resetScroll = !hasRendered || next.agentCards != state.agentCards ||
            next.columns != state.columns || next.models != state.models
        face = typeface
        state = next
        hasRendered = true
        adapter.notifyDataSetChanged()
        if (resetScroll) {
            val index = if (next.agentCards) next.models.indexOfFirst { it.id == next.current } else 0
            listView.setSelection(index.coerceAtLeast(0))
        }
    }

    fun dispose() {
        if (disposed) return
        disposed = true
        listView.removeCallbacks(dimGrid)
        state = ModelPickerState(enabled = false)
        duplicatedLabels = emptySet()
        adapter.notifyDataSetChanged()
    }

    private fun dp(value: Int): Int = (resources.displayMetrics.density * value).roundToInt()

    private fun effectiveCols(): Int = if (state.dshRowHeights != null) state.columns
        else ModelPickerLogic.effectiveColumns(state.columns, state.textScale)

    private inner class ModelRowAdapter : BaseAdapter() {
        override fun getCount(): Int = ModelPickerLogic.rowCount(state.models.size, effectiveCols())

        override fun getItem(position: Int): Int = position

        override fun getItemId(position: Int): Long = position.toLong()

        override fun areAllItemsEnabled(): Boolean = false

        override fun isEnabled(position: Int): Boolean = false

        override fun getView(rowIndex: Int, convertView: View?, parent: ViewGroup): View {
            val holder: RowHolder
            val row: LinearLayout
            if (convertView is LinearLayout && convertView.tag is RowHolder) {
                row = convertView
                holder = convertView.tag as RowHolder
            } else {
                holder = createRowHolder()
                row = holder.root
                row.tag = holder
            }

            val cols = effectiveCols()
            val rowHeightDp = state.dshRowHeights?.get(rowIndex)
                ?: ModelPickerLogic.rowHeightDp(state.textScale, compactRows, state.agentCards)
            val rowHeightPx = dp(rowHeightDp)
            if (row.layoutParams?.height != rowHeightPx) {
                row.layoutParams = AbsListView.LayoutParams(MATCH_PARENT, rowHeightPx)
            }

            val leftIndex = rowIndex * cols
            val leftItem = state.models.getOrNull(leftIndex)
            val rightItem = if (cols == 2) state.models.getOrNull(leftIndex + 1) else null

            bindPill(holder.first, leftIndex, leftItem, compactRows, rowHeightPx)
            if (rightItem != null) {
                holder.gap.visibility = View.VISIBLE
                holder.second.root.visibility = View.VISIBLE
                bindPill(holder.second, leftIndex + 1, rightItem, compactRows, rowHeightPx)
            } else {
                holder.gap.visibility = View.GONE
                clearPill(holder.second)
                holder.second.root.visibility = View.GONE
            }
            return row
        }

        fun refreshSelection(previous: Int) {
            for (i in 0 until listView.childCount) {
                val row = listView.getChildAt(i).tag as? RowHolder ?: continue
                for (pill in listOf(row.first, row.second)) {
                    val item = state.models.getOrNull(pill.position) ?: continue
                    if (pill.revision != previous || pill.id != item.id) continue
                    pill.revision = state.revision
                    val selected = ModelPickerLogic.isSelected(state, item)
                    val availabilityChanged = pill.pillEnabled != state.enabled
                    if (availabilityChanged) {
                        pill.pillEnabled = state.enabled
                        pill.root.isEnabled = state.enabled
                        pill.root.isClickable = state.enabled
                    }
                    if (pill.selected == selected) continue
                    val height = row.root.layoutParams.height
                    if (state.dshRowHeights != null) {
                        // DSH reserves both text lines in advance. Do not call
                        // setText or change layout params for a selection.
                        pill.selected = selected
                        pill.title.paint.isFakeBoldText = selected
                        pill.title.invalidate()
                        pill.root.background = buildPillBackground(
                            pill.root, state.colors, selected, height / 2f,
                        )
                    } else {
                        bindPill(pill, pill.position, item, compactRows, height)
                    }
                }
            }
        }

        private fun createRowHolder(): RowHolder {
            val root = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundColor(Color.TRANSPARENT)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                layoutParams = AbsListView.LayoutParams(MATCH_PARENT, dp(ModelPickerLogic.COMPACT_ROW_HEIGHT_DP))
            }
            val first = createPillHolder()
            val gap = View(context).apply {
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            val second = createPillHolder()

            root.addView(first.root, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))
            root.addView(gap, LinearLayout.LayoutParams(dp(ModelPickerLogic.GAP_DP), MATCH_PARENT))
            root.addView(second.root, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))
            return RowHolder(root, first, gap, second)
        }

        private fun createPillHolder(): PillHolder {
            val root = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                isFocusable = true
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            }
            val title = TextView(context).apply {
                gravity = Gravity.CENTER
                textAlignment = View.TEXT_ALIGNMENT_CENTER
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                includeFontPadding = false
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            val description = TextView(context).apply {
                gravity = Gravity.CENTER
                textAlignment = View.TEXT_ALIGNMENT_CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                includeFontPadding = false
                setPadding(0, dp(2), 0, 0)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            val labels = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(title, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
                addView(description, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            }
            val check = TextView(context).apply {
                text = "✓"
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_PX, dp(20).toFloat())
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            root.addView(labels, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            root.addView(check, LinearLayout.LayoutParams(dp(24), WRAP_CONTENT).apply { marginStart = dp(8) })

            val holder = PillHolder(root, title, description, check)
            root.setOnClickListener {
                val target = ModelPickerLogic.pickTarget(
                    disposed = disposed,
                    state = state,
                    position = holder.position,
                    boundRevision = holder.revision,
                    boundId = holder.id,
                ) ?: return@setOnClickListener
                onPick(target.first, target.second)
            }
            root.accessibilityDelegate = object : View.AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.className = "android.widget.RadioButton"
                    info.isCheckable = true
                    info.isChecked = holder.selected
                    info.isEnabled = holder.pillEnabled
                }
            }
            return holder
        }

        private fun bindPill(
            holder: PillHolder,
            position: Int,
            item: ModelPickerItem?,
            compactRows: Boolean,
            rowHeightPx: Int,
        ) {
            if (item == null) {
                clearPill(holder)
                return
            }
            val selected = ModelPickerLogic.isSelected(state, item)
            val colors = state.colors
            val enabled = !disposed && state.enabled
            val largeText = ModelPickerLogic.isLargeText(state.textScale)
            val density = resources.displayMetrics.density

            holder.position = position
            holder.revision = state.revision
            holder.id = item.id
            holder.selected = selected
            holder.pillEnabled = enabled

            val agent = state.agentCards
            val dsh = state.dshRowHeights != null
            val card = dsh || agent
            val inset = dp(if (card) 16 else 12)
            holder.root.setPadding(inset, dp(4), inset, dp(4))
            holder.check.visibility = if (agent && selected) View.VISIBLE else View.GONE
            holder.check.setTextColor(colors.primary)
            val alignment = if (card) View.TEXT_ALIGNMENT_VIEW_START else View.TEXT_ALIGNMENT_CENTER
            holder.title.textAlignment = alignment
            holder.description.textAlignment = alignment
            val gravity = if (card) Gravity.START else Gravity.CENTER
            holder.title.gravity = gravity
            holder.description.gravity = gravity
            holder.title.typeface = face
            holder.description.typeface = face
            val titleSp = if (agent || (!dsh && !compactRows)) 15f else 14f
            holder.title.setTextSize(TypedValue.COMPLEX_UNIT_PX, density * titleSp * state.textScale)
            holder.title.maxLines = if (dsh || compactRows || largeText) 2 else 1
            holder.title.ellipsize = TextUtils.TruncateAt.END
            holder.title.text = item.label
            holder.title.setTextColor(if (selected && !dsh) colors.primary else colors.text)
            holder.title.paint.isFakeBoldText = selected

            val duplicate = item.label in duplicatedLabels
            val subtitle = if (agent && duplicate) {
                listOfNotNull(item.id, item.description).joinToString(" · ")
            } else {
                ModelPickerLogic.rowSubtitle(item, duplicate)
            }
            holder.description.setTextSize(TypedValue.COMPLEX_UNIT_PX, density * 12f * state.textScale)
            holder.description.maxLines = if (agent || (!dsh && largeText)) 2 else 1
            holder.description.ellipsize = if (duplicate && !agent && !largeText) {
                TextUtils.TruncateAt.MIDDLE
            } else {
                TextUtils.TruncateAt.END
            }
            if (subtitle.isNullOrEmpty()) {
                holder.description.visibility = View.GONE
                holder.description.text = ""
            } else {
                holder.description.visibility = View.VISIBLE
                holder.description.text = subtitle
                holder.description.setTextColor(colors.muted)
            }

            holder.root.isEnabled = enabled
            holder.root.isClickable = enabled
            holder.root.background = buildPillBackground(holder.root, colors, selected, rowHeightPx / 2f)
            holder.root.contentDescription = ModelPickerLogic.rowContentDescription(item)
        }

        private fun clearPill(holder: PillHolder) {
            holder.position = -1
            holder.revision = -1
            holder.id = ""
            holder.selected = false
            holder.pillEnabled = false
            holder.root.isEnabled = false
            holder.root.isClickable = false
            holder.root.contentDescription = null
        }

        private fun buildPillBackground(
            view: View,
            colors: ModelPickerColors,
            selected: Boolean,
            radiusPx: Float,
        ): StateListDrawable {
            val density = resources.displayMetrics.density
            val card = state.agentCards || state.dshRowHeights != null
            val style = colors.cardStyle?.let {
                if (card) it else it.copy(shape = "round", radius = radiusPx / density)
            }
            fun layer(pressed: Boolean): android.graphics.drawable.Drawable {
                val fill = when {
                    pressed -> ModelPickerLogic.withAlpha(colors.primary, if (selected) 0x2E else 0x1A)
                    selected -> colors.selectedFill ?: ModelPickerLogic.withAlpha(colors.primary, 0x1F)
                    else -> colors.surface
                }
                val stroke = colors.selectedStroke ?: colors.primary
                if (style != null) {
                    val edge = if (selected) style.copy(stroke = stroke, width = 1.5f) else style
                    return edge.drawable(view, fill)
                }
                return GradientDrawable().apply {
                    cornerRadius = if (card) dp(20).toFloat() else radiusPx
                    setColor(fill)
                    if (selected) setStroke(max(1, (density * 1.5f).roundToInt()), stroke)
                }
            }
            return StateListDrawable().apply {
                // Keep the card's original opacity while a finger is down.
                addState(intArrayOf(android.R.attr.state_enabled, android.R.attr.state_pressed),
                    LayerDrawable(arrayOf(layer(false), layer(true))))
                addState(intArrayOf(), layer(false))
            }
        }
    }

    private class RowHolder(
        val root: LinearLayout,
        val first: PillHolder,
        val gap: View,
        val second: PillHolder,
    )

    private class PillHolder(
        val root: LinearLayout,
        val title: TextView,
        val description: TextView,
        val check: TextView,
        var position: Int = -1,
        var revision: Int = -1,
        var id: String = "",
        var selected: Boolean = false,
        var pillEnabled: Boolean = false,
    )
}

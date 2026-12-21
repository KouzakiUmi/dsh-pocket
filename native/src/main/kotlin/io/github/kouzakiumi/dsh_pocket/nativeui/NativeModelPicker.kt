package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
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

/** A single model row parsed from the Dart platform-view payload. */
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
    val colors: ModelPickerColors = ModelPickerColors.DEFAULT,
)

/** Pure-Kotlin parser and state guard logic for [NativeModelPicker] (unit-testable without Robolectric). */
internal object ModelPickerLogic {
    const val ROW_HEIGHT_DP = 68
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

    fun parse(args: Map<*, *>, previous: ModelPickerState? = null): ModelPickerState {
        val revision = (args["revision"] as? Number)?.toInt() ?: 0
        val currentRaw = args["current"] as? String
        val current = currentRaw?.takeIf { it.isNotEmpty() }
        val enabled = args["enabled"] as? Boolean ?: true
        val textScale = parseTextScale(args["textScale"])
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

        return ModelPickerState(
            revision = revision,
            catalog = catalog,
            models = items,
            current = current,
            enabled = enabled,
            textScale = textScale,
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

    /** Compute whether a row click should dispatch `onPick(revision, id)`. */
    fun pickTarget(
        disposed: Boolean,
        state: ModelPickerState,
        position: Int,
        boundRevision: Int,
        boundId: String,
    ): Pair<Int, String>? {
        if (disposed || !state.enabled) return null
        val item = state.models.getOrNull(position) ?: return null
        if (boundRevision != state.revision || boundId != item.id || item.id == state.current) return null
        return state.revision to item.id
    }

    fun isSelected(state: ModelPickerState, item: ModelPickerItem): Boolean =
        state.current != null && state.current == item.id

    /** Labels shared by several catalog entries; those rows must show their IDs to stay apart. */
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

    /** Spoken row text: full label, description and complete identifier, never the ellipsized form. */
    fun rowContentDescription(item: ModelPickerItem): String = buildString {
        append(item.label)
        if (!item.description.isNullOrEmpty()) append(", ").append(item.description)
        if (item.id != item.label) append(", ").append(item.id)
    }

    fun withAlpha(color: Int, alpha: Int): Int {
        val clamped = alpha.coerceIn(0, 255)
        return (color and 0x00FFFFFF) or (clamped shl 24)
    }

    fun rowHeightDp(textScale: Float = 1f): Int {
        val scale = if (textScale.isFinite()) textScale.coerceIn(MIN_TEXT_SCALE, MAX_TEXT_SCALE) else 1f
        val lines = if (isLargeText(scale)) 2 else 1
        val content = 16f + 3f + (15f * lines + 12f * lines) * 1.3f * scale
        return max(ROW_HEIGHT_DP, ceil(content.toDouble()).toInt())
    }

    fun preferredHeightDp(itemCount: Int, textScale: Float = 1f): Int {
        val scale = if (textScale.isFinite()) textScale.coerceIn(MIN_TEXT_SCALE, MAX_TEXT_SCALE) else 1f
        val cap = if (isLargeText(scale)) LARGE_MAX_HEIGHT_DP else MAX_HEIGHT_DP
        return (itemCount.coerceAtLeast(0) * rowHeightDp(scale)).coerceAtMost(cap)
    }
}

/**
 * Android-native scrollable model picker backed by a recycling [ListView].
 *
 * The host sizes the viewport from the text scale and visible row count.
 * Each render includes either the full catalog or its acknowledged baseRevision.
 * Optional visible indices are relative to that catalog, never to a filtered list.
 */
class NativeModelPicker(
    context: Context,
    private val onPick: (Int, String) -> Unit,
) : FrameLayout(context) {

    private val listView = ListView(context)
    private val adapter = ModelAdapter()
    private var state = ModelPickerState()
    private var duplicatedLabels: Set<String> = emptySet()
    private var hasRendered = false
    private var disposed = false

    init {
        listView.apply {
            dividerHeight = max(1, (resources.displayMetrics.density * 0.5f).roundToInt())
            isVerticalScrollBarEnabled = true
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            isFastScrollEnabled = false
            selector = StateListDrawable()
            clipToPadding = false
            adapter = this@NativeModelPicker.adapter
            setOnItemClickListener { _, view, position, _ ->
                val row = view?.tag as? RowHolder ?: return@setOnItemClickListener
                val target = ModelPickerLogic.pickTarget(disposed, state, position, row.revision, row.id)
                    ?: return@setOnItemClickListener
                onPick(target.first, target.second)
            }
        }
        addView(listView, LayoutParams(MATCH_PARENT, MATCH_PARENT))
        applySurfaceColors(state.colors)
    }

    fun render(args: Map<*, *>) {
        if (disposed) return
        val next = ModelPickerLogic.parse(args, if (hasRendered) state else null)
        if (!ModelPickerLogic.shouldApply(hasRendered, state, next)) return
        val colorsChanged = !hasRendered || next.colors != state.colors
        // Filtering keeps the acknowledged catalog, including its duplicate labels.
        if (state.catalog !== next.catalog) duplicatedLabels = ModelPickerLogic.duplicateLabels(next.catalog)
        state = next
        hasRendered = true
        if (colorsChanged) {
            applySurfaceColors(next.colors)
        }
        listView.isEnabled = next.enabled
        adapter.notifyDataSetChanged()
    }

    fun dispose() {
        if (disposed) return
        disposed = true
        listView.onItemClickListener = null
        state = ModelPickerState(enabled = false)
        duplicatedLabels = emptySet()
        adapter.notifyDataSetChanged()
    }

    private fun applySurfaceColors(colors: ModelPickerColors) {
        setBackgroundColor(colors.surface)
        listView.setBackgroundColor(colors.surface)
        listView.divider = ColorDrawable(ModelPickerLogic.withAlpha(colors.outline, 140))
        listView.dividerHeight = max(1, (resources.displayMetrics.density * 0.5f).roundToInt())
    }

    private fun dp(value: Int): Int = (resources.displayMetrics.density * value).roundToInt()

    private inner class ModelAdapter : BaseAdapter() {
        override fun getCount(): Int = state.models.size

        override fun getItem(position: Int): ModelPickerItem = state.models[position]

        override fun getItemId(position: Int): Long = state.models[position].id.hashCode().toLong()

        override fun areAllItemsEnabled(): Boolean = false

        override fun isEnabled(position: Int): Boolean =
            !disposed && state.enabled && position in state.models.indices

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val holder: RowHolder
            val row: LinearLayout
            if (convertView is LinearLayout && convertView.tag is RowHolder) {
                row = convertView
                holder = convertView.tag as RowHolder
            } else {
                holder = createHolder()
                row = holder.root
                row.tag = holder
            }

            val item = getItem(position)
            val selected = ModelPickerLogic.isSelected(state, item)
            val colors = state.colors
            val enabled = !disposed && state.enabled

            holder.revision = state.revision
            holder.id = item.id
            holder.selected = selected
            holder.rowEnabled = enabled
            val largeText = ModelPickerLogic.isLargeText(state.textScale)
            val density = resources.displayMetrics.density
            holder.title.setTextSize(TypedValue.COMPLEX_UNIT_PX, density * 15f * state.textScale)
            holder.title.maxLines = if (largeText) 2 else 1
            holder.title.ellipsize = if (largeText) TextUtils.TruncateAt.END else TextUtils.TruncateAt.MIDDLE
            holder.title.text = item.label
            holder.title.setTextColor(if (selected) colors.primary else colors.text)
            holder.title.paint.isFakeBoldText = selected

            val subtitle = ModelPickerLogic.rowSubtitle(item, item.label in duplicatedLabels)
            holder.description.setTextSize(TypedValue.COMPLEX_UNIT_PX, density * 12f * state.textScale)
            holder.description.maxLines = if (largeText) 2 else 1
            holder.description.ellipsize = if (largeText) TextUtils.TruncateAt.END else TextUtils.TruncateAt.MIDDLE
            if (subtitle.isNullOrEmpty()) {
                holder.description.visibility = View.GONE
                holder.description.text = ""
            } else {
                holder.description.visibility = View.VISIBLE
                holder.description.text = subtitle
                holder.description.setTextColor(colors.muted)
            }

            holder.check.setColor(colors.primary)
            holder.check.visibility = if (selected) View.VISIBLE else View.INVISIBLE

            row.isEnabled = enabled
            row.alpha = if (enabled) 1f else 0.48f
            row.background = buildRowBackground(colors, selected, enabled)
            row.contentDescription = ModelPickerLogic.rowContentDescription(item)
            return row
        }

        private fun createHolder(): RowHolder {
            val root = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(16), dp(8), dp(16), dp(8))
                minimumHeight = dp(ModelPickerLogic.ROW_HEIGHT_DP)
                layoutParams = AbsListView.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            }

            val textColumn = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_VERTICAL
            }

            // Model names differ at the tail (version, date); keep both ends visible.
            val title = TextView(context).apply {
                textSize = 15f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.MIDDLE
                includeFontPadding = false
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }

            val description = TextView(context).apply {
                textSize = 12f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.MIDDLE
                setPadding(0, dp(3), 0, 0)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }

            textColumn.addView(title, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            textColumn.addView(description, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

            val check = CheckmarkView(context).apply {
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }

            root.addView(textColumn, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
                marginEnd = dp(12)
            })
            root.addView(check, LinearLayout.LayoutParams(dp(20), dp(20)))

            val holder = RowHolder(root, title, description, check)
            // One delegate per recycled row; it reads the holder's current binding.
            root.accessibilityDelegate = object : View.AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.className = "android.widget.RadioButton"
                    info.isCheckable = true
                    info.isChecked = holder.selected
                    info.isEnabled = holder.rowEnabled
                }
            }
            return holder
        }

        private fun buildRowBackground(colors: ModelPickerColors, selected: Boolean, enabled: Boolean): StateListDrawable {
            val baseColor = if (selected) ModelPickerLogic.withAlpha(colors.primary, 0x1A) else colors.surface
            val pressedColor = ModelPickerLogic.withAlpha(colors.primary, 0x26)
            return StateListDrawable().apply {
                if (enabled) {
                    addState(intArrayOf(android.R.attr.state_pressed), ColorDrawable(pressedColor))
                }
                addState(intArrayOf(), GradientDrawable().apply { setColor(baseColor) })
            }
        }
    }

    private class RowHolder(
        val root: LinearLayout,
        val title: TextView,
        val description: TextView,
        val check: CheckmarkView,
        var revision: Int = 0,
        var id: String = "",
        var selected: Boolean = false,
        var rowEnabled: Boolean = true,
    )

    private class CheckmarkView(context: Context) : View(context) {
        private val path = Path()
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

        fun setColor(color: Int) {
            if (paint.color != color) {
                paint.color = color
                invalidate()
            }
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            paint.strokeWidth = max(2f, minOf(w, h) * 0.12f)
            path.reset()
            path.moveTo(w * 0.18f, h * 0.52f)
            path.lineTo(w * 0.40f, h * 0.74f)
            path.lineTo(w * 0.82f, h * 0.28f)
            canvas.drawPath(path, paint)
        }
    }
}

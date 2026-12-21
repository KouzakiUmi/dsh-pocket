package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

internal data class NativeTableTintRow(
    val id: String,
    val title: String,
    val detail: String,
    val header: Int,
    val stripe: Int?,
)

internal data class NativeTableTintModel(
    val viewEpoch: Int,
    val revision: Int,
    val selected: String,
    val rows: List<NativeTableTintRow>,
    val fg: Int,
    val muted: Int,
    val accent: Int,
    val divider: Int,
) {
    companion object {
        val EXPECTED_IDS = listOf("follow", "fill", "none")
        private val EXPECTED_ID_SET = EXPECTED_IDS.toSet()
        private const val MAX_TITLE_LENGTH = 256
        private const val MAX_DETAIL_LENGTH = 512

        private fun parseColorValue(raw: Any?): Int? = when (raw) {
            is Int -> raw
            is Long -> raw.takeIf { it in 0..0xffffffffL }?.toInt()
            else -> null
        }

        private fun parseColor(map: Map<*, *>, key: String): Int? = parseColorValue(map[key])

        private fun parseRequiredText(map: Map<*, *>, key: String, maxLen: Int): String? =
            (map[key] as? String)?.takeIf { it.isNotBlank() && it.length <= maxLen }

        private fun parseOptionalText(map: Map<*, *>, key: String, maxLen: Int): String? =
            (map[key] as? String)?.takeIf { it.length <= maxLen }

        fun parse(value: Any?): NativeTableTintModel? {
            val map = value as? Map<*, *> ?: return null
            val viewEpoch = (map["viewEpoch"] as? Int)?.takeIf { it >= 1 } ?: return null
            val revision = (map["revision"] as? Int)?.takeIf { it >= 0 } ?: return null
            val selected = (map["selected"] as? String)?.takeIf { it in EXPECTED_ID_SET } ?: return null
            val rawRows = map["rows"] as? List<*> ?: return null
            if (rawRows.size != EXPECTED_IDS.size) return null
            val rows = ArrayList<NativeTableTintRow>(EXPECTED_IDS.size)
            for ((index, raw) in rawRows.withIndex()) {
                val item = raw as? Map<*, *> ?: return null
                val id = (item["id"] as? String)?.takeIf { it == EXPECTED_IDS[index] } ?: return null
                val title = parseRequiredText(item, "title", MAX_TITLE_LENGTH) ?: return null
                val detail = parseOptionalText(item, "detail", MAX_DETAIL_LENGTH) ?: return null
                val header = parseColor(item, "header") ?: return null
                val rawStripe = item["stripe"]
                val stripe = if (rawStripe == null) {
                    null
                } else {
                    parseColorValue(rawStripe) ?: return null
                }
                rows.add(
                    NativeTableTintRow(
                        id = id,
                        title = title,
                        detail = detail,
                        header = header,
                        stripe = stripe,
                    ),
                )
            }
            val fg = parseColor(map, "fg") ?: return null
            val muted = parseColor(map, "muted") ?: return null
            val accent = parseColor(map, "accent") ?: return null
            val divider = parseColor(map, "divider") ?: return null
            return NativeTableTintModel(
                viewEpoch = viewEpoch,
                revision = revision,
                selected = selected,
                rows = rows,
                fg = fg,
                muted = muted,
                accent = accent,
                divider = divider,
            )
        }
    }
}

/**
 * Miniature 2-column × 3-row table thumbnail matching `_TableTintPainter` in
 * `app/lib/ui/settings/table_tint_section.dart`.
 */
internal class TableTintPreview(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bounds = RectF()
    private val clipPath = Path()
    private val gridPath = Path()

    var headerColor: Int = 0
        set(value) {
            field = value
            invalidate()
        }
    var stripeColor: Int? = null
        set(value) {
            field = value
            invalidate()
        }
    var lineColor: Int = Color.LTGRAY
        set(value) {
            field = value
            invalidate()
        }
    var borderColor: Int = Color.LTGRAY
        set(value) {
            field = value
            invalidate()
        }
    var active: Boolean = false
        set(value) {
            field = value
            invalidate()
        }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onDraw(canvas: Canvas) {
        val density = resources.displayMetrics.density
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val row = h / 3f
        val radius = density * 5f
        bounds.set(0f, 0f, w, h)
        clipPath.reset()
        clipPath.addRoundRect(bounds, radius, radius, Path.Direction.CW)

        canvas.save()
        canvas.clipPath(clipPath)
        paint.style = Paint.Style.FILL
        if (headerColor != 0) {
            paint.color = headerColor
            canvas.drawRect(0f, 0f, w, row, paint)
        }
        val stripe = stripeColor
        if (stripe != null && stripe != 0) {
            paint.color = stripe
            canvas.drawRect(0f, row * 2f, w, h, paint)
        }
        paint.style = Paint.Style.STROKE
        paint.color = lineColor
        paint.strokeWidth = density * 0.7f
        gridPath.reset()
        gridPath.moveTo(w / 2f, 0f)
        gridPath.lineTo(w / 2f, h)
        gridPath.moveTo(0f, row)
        gridPath.lineTo(w, row)
        gridPath.moveTo(0f, row * 2f)
        gridPath.lineTo(w, row * 2f)
        canvas.drawPath(gridPath, paint)
        canvas.restore()

        paint.style = Paint.Style.STROKE
        paint.color = borderColor
        paint.strokeWidth = density * (if (active) 1.4f else 0.8f)
        val inset = paint.strokeWidth / 2f
        bounds.set(inset, inset, w - inset, h - inset)
        canvas.drawRoundRect(bounds, max(0f, radius - inset), max(0f, radius - inset), paint)
    }
}

/**
 * Android-native table tint radio list (`dsh/native/table_tint`).
 *
 * Renders transparently at natural content height inside Flutter's
 * `SettingsSection`, letting the outer page handle scrolling. Draws a
 * 2-column × 3-row thumbnail per option, reuses [SettingsIndicator], supports
 * continuous optimistic selection guarded by `(viewEpoch, revision/seq)`,
 * TalkBack single-select semantics, RTL, large font scaling, and narrow widths.
 */
class NativeTableTintPanel(
    context: Context,
    private val action: (String, Map<String, Any>) -> Unit,
    private val onHeightChanged: (Double) -> Unit,
) : LinearLayout(context) {

    private var model: NativeTableTintModel? = null
    private var localSeq = 0
    private var localSelected = ""
    private var disposed = false
    private val rows = mutableListOf<TintRow>()
    private val dividers = mutableListOf<View>()
    private var contentHeight = 0
    private var lastReportedHeightDp = -1.0

    private val reportHeight = Runnable {
        if (disposed || contentHeight == 0) return@Runnable
        val next = contentHeight / resources.displayMetrics.density.toDouble()
        if (abs(next - lastReportedHeightDp) >= 0.5) {
            lastReportedHeightDp = next
            onHeightChanged(next)
        }
    }

    init {
        orientation = VERTICAL
        setBackgroundColor(Color.TRANSPARENT)
        accessibilityDelegate = object : AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.collectionInfo = AccessibilityNodeInfo.CollectionInfo.obtain(
                    NativeTableTintModel.EXPECTED_IDS.size,
                    1,
                    false,
                    AccessibilityNodeInfo.CollectionInfo.SELECTION_MODE_SINGLE,
                )
            }
        }
    }

    private fun dp(value: Int) = (resources.displayMetrics.density * value).roundToInt()

    fun render(data: Map<*, *>) {
        if (disposed) return
        val next = NativeTableTintModel.parse(data)
            ?: throw IllegalArgumentException("Invalid table tint model")
        val epoch = model?.viewEpoch ?: 0
        if (next.viewEpoch < epoch) return
        if (next.viewEpoch != epoch) {
            rebuildRows()
        } else if (next.revision < localSeq) {
            return
        }
        model = next
        localSeq = next.revision
        localSelected = next.selected
        for (divider in dividers) divider.setBackgroundColor(next.divider)
        next.rows.forEachIndexed { index, item -> rows[index].bind(next, item) }
    }

    private fun rebuildRows() {
        // A queued click from a covered route must never acquire the next epoch.
        rows.forEach { it.retire() }
        rows.clear()
        dividers.clear()
        removeAllViews()
        val dividerHeight = max(1, (resources.displayMetrics.density * 0.5f).roundToInt())
        NativeTableTintModel.EXPECTED_IDS.forEachIndexed { index, id ->
            if (index > 0) {
                val divider = View(context).apply {
                    tag = DIVIDER_TAG
                    alpha = 0.45f
                }
                dividers.add(divider)
                addView(
                    divider,
                    LayoutParams(MATCH_PARENT, dividerHeight).apply {
                        marginStart = dp(16)
                    },
                )
            }

            val row = TintRow(context, index, id)
            rows.add(row)
            addView(row, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
    }

    private inner class TintRow(context: Context, index: Int, private val optionId: String) : LinearLayout(context) {
        private val title = TextView(context).apply { setLineSpacing(dp(1).toFloat(), 1.12f) }
        private val detail = TextView(context).apply {
            setLineSpacing(dp(1).toFloat(), 1.08f)
            setPaddingRelative(0, dp(2), 0, 0)
        }
        private val preview = TableTintPreview(context).apply { tag = "$PREVIEW_TAG_PREFIX$optionId" }
        private var indicator: SettingsIndicator? = null
        private var ink = 0

        init {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(56)
            setPaddingRelative(dp(16), dp(12), dp(16), dp(12))
            tag = optionId
            isFocusable = true
            setOnClickListener { handleSelect(optionId) }
            applySizes()
            val column = LinearLayout(context).apply { orientation = VERTICAL }
            column.addView(title, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            column.addView(detail, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(column, LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = dp(12) })
            addView(preview, LayoutParams(dp(58), dp(38)))
            accessibilityDelegate = object : AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.className = RadioButton::class.java.name
                    info.isCheckable = true
                    info.isChecked = preview.active
                    info.collectionItemInfo = AccessibilityNodeInfo.CollectionItemInfo.obtain(
                        index, 1, 0, 1, false, preview.active,
                    )
                }
            }
        }

        private fun applySizes() {
            title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            detail.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        }

        override fun onConfigurationChanged(newConfig: Configuration) {
            super.onConfigurationChanged(newConfig)
            applySizes()
        }

        fun bind(current: NativeTableTintModel, item: NativeTableTintRow) {
            title.text = item.title
            title.setTextColor(current.fg)

            detail.text = item.detail
            detail.setTextColor(current.muted)
            detail.visibility = if (item.detail.isNotEmpty()) View.VISIBLE else View.GONE

            preview.headerColor = item.header
            preview.stripeColor = item.stripe
            preview.lineColor = current.divider
            contentDescription = listOf(item.title, item.detail).filter { it.isNotBlank() }.joinToString(", ")
            updateSelection(current)
        }

        fun updateSelection(current: NativeTableTintModel) {
            val selected = optionId == localSelected
            val nextInk = if (selected) current.accent else current.muted
            preview.borderColor = if (selected) current.accent else current.divider
            if (indicator != null && preview.active == selected && ink == nextInk) return
            preview.active = selected
            ink = nextInk
            indicator?.let { removeView(it) }
            val next = SettingsIndicator(context, checked = selected, ink = ink)
            indicator = next
            addView(next)
        }

        fun retire() {
            cancelPendingInputEvents()
            setOnClickListener(null)
        }
    }

    private fun handleSelect(id: String) {
        if (disposed) return
        val current = model ?: return
        // The initial selection can still be the provisional default while Dart
        // loads preferences. Forward the first explicit tap even on that row.
        if (id == localSelected && localSeq > 0) return
        localSelected = id
        val seq = ++localSeq
        rows.forEach { it.updateSelection(current) }
        action(
            "select",
            mapOf(
                "viewEpoch" to current.viewEpoch,
                "seq" to seq,
                "id" to id,
            ),
        )
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        // Report the full content height while respecting Flutter's current constraint.
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        contentHeight = measuredHeight
        setMeasuredDimension(measuredWidth, resolveSize(contentHeight, heightMeasureSpec))
        if (!disposed && model != null) {
            removeCallbacks(reportHeight)
            post(reportHeight)
        }
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(reportHeight)
        super.onDetachedFromWindow()
    }

    fun dispose() {
        disposed = true
        removeCallbacks(reportHeight)
        rows.forEach { it.retire() }
    }

    internal companion object {
        const val DIVIDER_TAG = "divider"
        const val PREVIEW_TAG_PREFIX = "preview-"
    }
}

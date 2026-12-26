package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.Context
import android.graphics.Typeface
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View
import kotlin.math.max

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
    onHeightChanged: (Double) -> Unit,
) : NativeSettingsRadioList(context, NativeTableTintModel.EXPECTED_IDS, onHeightChanged) {
    private var model: NativeTableTintModel? = null
    private var localSeq = 0
    private var localSelected = ""
    private var previews = emptyList<TableTintPreview>()

    fun render(data: Map<*, *>, font: Typeface = Typeface.DEFAULT) {
        if (disposed) return
        val next = NativeTableTintModel.parse(data)
            ?: throw IllegalArgumentException("Invalid table tint model")
        val epoch = model?.viewEpoch ?: 0
        if (next.viewEpoch < epoch) return
        if (next.viewEpoch != epoch) {
            previews = next.rows.map { item ->
                TableTintPreview(context).apply {
                    tag = "$PREVIEW_TAG_PREFIX${item.id}"
                    layoutParams = LayoutParams(dp(58), dp(38))
                }
            }
            rebuildRows(::handleSelect) { previews[it] }
        } else if (next.revision < localSeq) {
            return
        }
        model = next
        localSeq = next.revision
        localSelected = next.selected
        setDividerColor(next.divider)
        next.rows.forEachIndexed { index, item ->
            rows[index].bind(item.title, item.detail, next.fg, next.muted, font)
            val preview = previews[index]
            preview.headerColor = item.header
            preview.stripeColor = item.stripe
            preview.lineColor = next.divider
        }
        updateSelection(next)
    }

    private fun updateSelection(current: NativeTableTintModel) {
        rows.forEachIndexed { index, row ->
            val selected = row.optionId == localSelected
            previews[index].active = selected
            previews[index].borderColor = if (selected) current.accent else current.divider
            row.updateSelection(selected, if (selected) current.accent else current.muted, enabled = true)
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
        updateSelection(current)
        action(
            "select",
            mapOf(
                "viewEpoch" to current.viewEpoch,
                "seq" to seq,
                "id" to id,
            ),
        )
    }

    internal companion object {
        const val PREVIEW_TAG_PREFIX = "preview-"
    }
}

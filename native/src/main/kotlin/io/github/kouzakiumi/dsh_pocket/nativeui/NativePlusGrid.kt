package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Space
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/** Shared with PlusPanelMetrics.columnsFor in plus_panel.dart (logical dp units). */
internal fun plusGridColumns(availableWidthDp: Float, labelSize: Float): Int {
    if (availableWidthDp <= 0f) return 4
    val byWidth = floor((availableWidthDp + 8f) / 64f).toInt()
    val textMax = when {
        labelSize >= 24f -> 2
        labelSize >= 17.5f && availableWidthDp < 340f -> 3
        else -> 4
    }
    return byWidth.coerceIn(1, textMax)
}

internal data class PlusTile(val label: String, val icon: Int, val fill: Int, val fg: Int)

internal data class PlusGridModel(
    val revision: Int,
    val builtinCount: Int,
    val labelColor: Int,
    val labelSize: Float,
    val tiles: List<PlusTile>,
    val cardStyle: NativeCardStyle?,
) {
    companion object {
        private fun color(value: Any?) = when (value) {
            is Int -> value
            is Long -> value.takeIf { it in 0..0xffffffffL }?.toInt()
            else -> null
        }

        fun parse(data: Map<*, *>): PlusGridModel? {
            val revision = (data["revision"] as? Int)?.takeIf { it > 0 } ?: return null
            val count = (data["builtinCount"] as? Int)?.takeIf { it in 1..5 } ?: return null
            val labelColor = color(data["labelColor"]) ?: return null
            val size = (data["labelSize"] as? Number)?.toFloat() ?: return null
            if (!size.isFinite() || size <= 0) return null
            val raw = data["tiles"] as? List<*> ?: return null
            // The app allows eight plugin tools in addition to the built-in row.
            if (raw.size !in count..count + 8) return null
            val tiles = raw.map {
                val tile = it as? Map<*, *> ?: return null
                val label = (tile["label"] as? String)?.takeIf(String::isNotBlank) ?: return null
                val icon = tile["icon"] as? Int ?: return null
                if (icon !in 1..Character.MAX_CODE_POINT || icon in 0xd800..0xdfff) return null
                PlusTile(label, icon, color(tile["fill"]) ?: return null, color(tile["fg"]) ?: return null)
            }
            return PlusGridModel(revision, count, labelColor, size, tiles, NativeCardStyle.from(data))
        }
    }
}

/** The enclosing Flutter sheet owns scrolling and resolves each pick against its current choices. */
class NativePlusGrid(
    context: Context,
    private val action: (String, Map<String, Any>) -> Unit,
    private val reportHeight: (Double) -> Unit,
) : LinearLayout(context) {
    private val square = NativeCardStyle("squircle", 20f, 0, 0, 0f)
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var revision = 0
    private var disposed = false
    private var lastHeight = 0
    private var currentModel: PlusGridModel? = null
    private var font: Typeface = Typeface.DEFAULT
    private var icons: Typeface = Typeface.DEFAULT
    private var builtColumns = 0
    private var lastWidthDp = 0f

    init {
        orientation = VERTICAL
    }

    fun render(data: Map<*, *>, font: Typeface, icons: Typeface) {
        if (disposed) return
        val model = requireNotNull(PlusGridModel.parse(data)) { "Invalid plus grid" }
        // A theme or text scale change keeps the same actions.
        if (model.revision < revision) return
        revision = model.revision
        currentModel = model
        this.font = font
        this.icons = icons
        val widthDp = if (width > 0) width / resources.displayMetrics.density else lastWidthDp
        if (widthDp > 0f) lastWidthDp = widthDp
        val estimate = lastWidthDp.takeIf { it > 0f }
            ?: (resources.displayMetrics.widthPixels / resources.displayMetrics.density - 32f)
        rebuild(plusGridColumns(estimate, model.labelSize), force = true)
    }

    private fun rebuild(columns: Int, force: Boolean = false) {
        val model = currentModel ?: return
        if (disposed || (!force && columns == builtColumns)) return
        builtColumns = columns
        removeAllViews()
        fun row(start: Int, end: Int, gap: Int) {
            val row = LinearLayout(context).apply {
                orientation = HORIZONTAL
                isBaselineAligned = false
            }
            repeat(columns) { column ->
                val index = start + column
                // Keep incomplete builtin rows aligned to the grid's columns
                // without pulling plugin tools ahead of their own section.
                val cell = if (index < end) tile(model, index, font, icons) else Space(context)
                row.addView(cell, LayoutParams(0, WRAP_CONTENT, 1f).apply {
                    if (column > 0) marginStart = dp(8)
                })
            }
            addView(row, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(gap) })
        }
        for (start in 0 until model.builtinCount step columns) {
            row(start, model.builtinCount, if (start == 0) 0 else 8)
        }
        for (start in model.builtinCount until model.tiles.size step columns) {
            row(start, model.tiles.size, if (start == model.builtinCount) 16 else 8)
        }
    }

    private fun tile(model: PlusGridModel, index: Int, font: Typeface, icons: Typeface): View {
        val item = model.tiles[index]
        val square = model.cardStyle ?: this.square
        val cell = object : LinearLayout(context) {
            private var downY = 0f
            private var dragging = false

            // The sheet normally wins vertical drags. Also cancel locally if
            // the entire gesture reaches this tall cell without leaving it.
            override fun onTouchEvent(event: MotionEvent): Boolean {
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downY = event.y
                        dragging = false
                    }
                    MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                        if (dragging) return true
                        if (abs(event.y - downY) > touchSlop) {
                            dragging = true
                            val cancel = MotionEvent.obtain(event)
                            try {
                                cancel.action = MotionEvent.ACTION_CANCEL
                                super.onTouchEvent(cancel)
                            } finally {
                                cancel.recycle()
                            }
                            return true
                        }
                    }
                }
                return super.onTouchEvent(event)
            }

            override fun getAccessibilityClassName(): CharSequence = Button::class.java.name
        }.apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, dp(10), 0, dp(10))
            contentDescription = item.label
            isFocusable = true
            background = RippleDrawable(ColorStateList.valueOf(0x24000000), null, square.control(this, Color.WHITE))
            setOnClickListener {
                if (!disposed && revision == model.revision) {
                    action("pick", mapOf("revision" to model.revision, "index" to index))
                }
            }
        }
        val icon = object : TextView(context) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                // Five choices on a 320dp screen leave less than 60dp per square.
                val side = resolveSize(dp(60), widthMeasureSpec)
                val exact = MeasureSpec.makeMeasureSpec(side, MeasureSpec.EXACTLY)
                super.onMeasure(exact, exact)
            }
        }.apply {
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            background = square.control(this, item.fill)
            gravity = Gravity.CENTER
            typeface = icons
            includeFontPadding = false
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 26f)
            setTextColor(item.fg)
            text = String(Character.toChars(item.icon))
        }
        cell.addView(icon, LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        cell.addView(TextView(context).apply {
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            gravity = Gravity.CENTER
            typeface = font
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, model.labelSize)
            setTextColor(model.labelColor)
            setSingleLine()
            ellipsize = TextUtils.TruncateAt.END
            text = item.label
        }, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })
        return cell
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val mode = MeasureSpec.getMode(widthMeasureSpec)
        val widthPx = MeasureSpec.getSize(widthMeasureSpec)
        if (mode != MeasureSpec.UNSPECIFIED && widthPx > 0) {
            val widthDp = widthPx / resources.displayMetrics.density
            lastWidthDp = widthDp
            currentModel?.let { rebuild(plusGridColumns(widthDp, it.labelSize)) }
        }
        // The platform view initially gets an exact estimate. Measure all rows
        // independently so the host can grow or shrink with the tool list.
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        val natural = measuredHeight
        setMeasuredDimension(measuredWidth, resolveSize(natural, heightMeasureSpec))
        if (!disposed && measuredWidth > 0 && natural > 0 && natural != lastHeight) {
            lastHeight = natural
            reportHeight(ceil(natural / resources.displayMetrics.density.toDouble()))
        }
    }

    fun dispose() {
        disposed = true
        removeAllViews()
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()
}

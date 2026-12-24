package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/** One validated row inside [NativeMessageTable]. */
internal data class NativeTableRow(
    val header: Boolean,
    val fill: Int,
    val cells: List<NativeMessageRun>,
)

/** Validated payload rendered by [NativeMessageTable]. */
internal data class NativeMessageTableModel(
    val body: NativeMessageBodyModel,
    val grid: Int,
    val widths: List<Double>,
    val aligns: List<String>,
    val rows: List<NativeTableRow>,
) {
    val revision get() = body.revision

    fun hasSameContent(other: NativeMessageTableModel): Boolean =
        body.hasSameContent(other.body) &&
            grid == other.grid &&
            widths == other.widths &&
            aligns == other.aligns &&
            rows == other.rows

    fun cellBodyModel(rowIndex: Int, colIndex: Int): NativeMessageBodyModel {
        val row = rows[rowIndex]
        val cell = row.cells[colIndex]
        return body.copy(
            text = cell.text, spans = cell.spans, links = cell.links,
            heading = if (row.header) 1 else null,
            weight = if (row.header) 600 else null,
        )
    }

    companion object {
        private val VALID_ALIGNS = setOf("left", "right", "center", "start")
        private const val MIN_WIDTH_DP = 1.0
        private const val MAX_WIDTH_DP = 260.0

        private fun parseColor(raw: Any?): Int? = when (raw) {
            is Int -> raw
            is Long -> raw.takeIf { it in 0L..0xFFFF_FFFFL }?.toInt()
            else -> null
        }

        private fun parseRow(entry: Any?, columnCount: Int): NativeTableRow? {
            val map = entry as? Map<*, *> ?: return null
            val header = map["header"] as? Boolean ?: return null
            val fill = parseColor(map["fill"]) ?: return null
            val rawCells = map["cells"] as? List<*> ?: return null
            if (rawCells.size != columnCount) return null
            val cells = ArrayList<NativeMessageRun>(columnCount)
            for (cellEntry in rawCells) {
                cells.add(NativeMessageBodyModel.parseRun(cellEntry as? Map<*, *> ?: return null) ?: return null)
            }
            return NativeTableRow(header = header, fill = fill, cells = cells)
        }

        fun parse(value: Any?): NativeMessageTableModel? {
            val map = value as? Map<*, *> ?: return null
            val body = NativeMessageBodyModel.parse(map + ("text" to "")) ?: return null
            val grid = parseColor(map["grid"]) ?: return null
            val rawWidths = map["widths"] as? List<*> ?: return null
            if (rawWidths.isEmpty()) return null
            val widths = ArrayList<Double>(rawWidths.size)
            for (item in rawWidths) {
                val w = (item as? Number)?.toDouble()?.takeIf { it.isFinite() && it in MIN_WIDTH_DP..MAX_WIDTH_DP }
                    ?: return null
                widths.add(w)
            }
            val rawAligns = map["aligns"] as? List<*> ?: return null
            if (rawAligns.size != widths.size) return null
            val aligns = ArrayList<String>(rawAligns.size)
            for (item in rawAligns) {
                val align = (item as? String)?.takeIf { it in VALID_ALIGNS } ?: return null
                aligns.add(align)
            }
            val rawRows = map["rows"] as? List<*> ?: return null
            if (rawRows.isEmpty()) return null
            val rows = ArrayList<NativeTableRow>(rawRows.size)
            for (rowEntry in rawRows) {
                rows.add(parseRow(rowEntry, widths.size) ?: return null)
            }
            return NativeMessageTableModel(
                body = body,
                grid = grid,
                widths = widths,
                aligns = aligns,
                rows = rows,
            )
        }
    }
}

/**
 * Android-native horizontally scrollable message table built from [NativeMessageBody] cells.
 *
 * Exposes [scroll] so Dart/plugin hosts can synchronize horizontal offsets across
 * chunked table segments. Reuses unchanged cell views across re-renders to preserve
 * active text selections, forwards every [NativeMessageBody] callback with 0-based
 * `row` and `column` indices (translating `edge.y` into table-relative dp), draws
 * crisp 0.5dp grid lines, supports RTL and large fonts, and reports natural height in dp.
 */
class NativeMessageTable(
    context: Context,
    private val action: (String, Map<String, Any>) -> Unit,
    private val height: (Double) -> Unit,
) : FrameLayout(context) {

    internal val scroll: HorizontalScrollView
    private val tableGrid: LinearLayout
    internal val rowHolders = mutableListOf<RowHolder>()

    private var model: NativeMessageTableModel? = null
    private var rendered = false
    private var activeRevision = 0
    private var uiFont: Typeface = Typeface.DEFAULT
    private var lastReportedHeightDp = -1.0
    private var lastGridWidthPx = 0
    private var disposed = false

    private var group: ScrollGroups? = null
    private var groupId: Int? = null

    /** One registry per engine. A table releases its offset with its last band. */
    class ScrollGroups {
        private val tables = mutableMapOf<Int, MutableSet<HorizontalScrollView>>()
        private var updating = false

        internal fun join(id: Int, view: HorizontalScrollView) {
            val peers = tables.getOrPut(id) { mutableSetOf() }
            peers.add(view)
            view.setOnScrollChangeListener { _, x, _, _, _ ->
                if (!updating && view.isLaidOut) {
                    updating = true
                    try {
                        for (other in peers) if (other !== view) other.scrollTo(x, 0)
                    } finally {
                        updating = false
                    }
                }
            }
        }

        internal fun align(id: Int, view: HorizontalScrollView) {
            val other = tables[id]?.firstOrNull { it !== view && it.isLaidOut } ?: return
            if (view.scrollX != other.scrollX) view.scrollTo(other.scrollX, 0)
        }

        internal fun leave(id: Int, view: HorizontalScrollView) {
            view.setOnScrollChangeListener(null)
            val peers = tables[id] ?: return
            peers.remove(view)
            if (peers.isEmpty()) tables.remove(id)
        }
    }

    private val reportRunnable = Runnable { measureAndReportHeight(force = false) }

    init {
        setBackgroundColor(Color.TRANSPARENT)

        scroll = HorizontalScrollView(context).apply {
            tag = "message-table-scroll"
            isHorizontalScrollBarEnabled = true
            isFillViewport = false
            overScrollMode = OVER_SCROLL_IF_CONTENT_SCROLLS
            setBackgroundColor(Color.TRANSPARENT)
        }

        tableGrid = LinearLayout(context).apply {
            tag = "message-table-grid"
            orientation = LinearLayout.VERTICAL
        }
        scroll.addView(tableGrid, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        addView(scroll, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    }

    fun render(data: Map<*, *>, font: Typeface = Typeface.DEFAULT, groups: ScrollGroups? = null) {
        if (disposed) return
        val next = NativeMessageTableModel.parse(data)
            ?: throw IllegalArgumentException("Invalid message table model")
        if (rendered && next.revision < activeRevision) return

        val id = data["group"] as? Int
        val groupChanged = groupId != id || group !== groups
        if (groupChanged) {
            groupId?.let { group?.leave(it, scroll) }
            group = groups
            groupId = id
            if (id != null) groups?.join(id, scroll)
        }
        val fontChanged = font != uiFont
        val previous = model
        if (rendered && previous != null && next.hasSameContent(previous) && !fontChanged && !groupChanged) {
            activeRevision = next.revision
            model = next
            for (r in next.rows.indices) {
                for (c in next.widths.indices) {
                    rowHolders[r].cells[c].body.renderParsed(next.cellBodyModel(r, c), uiFont)
                }
            }
            return
        }

        rendered = true
        activeRevision = next.revision
        model = next
        uiFont = font

        val gridPx = max(1, (resources.displayMetrics.density * 0.5f).roundToInt())
        val padH = dp(12)
        val padV = dp(8)
        val colCount = next.widths.size
        val colWidthsPx = IntArray(colCount) { col ->
            max(1, (next.widths[col] * resources.displayMetrics.density).roundToInt())
        }
        val totalWidthPx = colWidthsPx.sum() + gridPx * (colCount + 1)
        lastGridWidthPx = totalWidthPx

        // Draw only the lines. Painting the grid behind a transparent cell
        // would tint its entire surface, even with table fills disabled.
        fun gridLine() = GradientDrawable().apply {
            setSize(gridPx, gridPx)
            setColor(next.grid)
        }
        tableGrid.dividerDrawable = gridLine()
        tableGrid.showDividers = LinearLayout.SHOW_DIVIDER_BEGINNING or
            LinearLayout.SHOW_DIVIDER_MIDDLE or LinearLayout.SHOW_DIVIDER_END
        tableGrid.layoutParams = FrameLayout.LayoutParams(totalWidthPx, WRAP_CONTENT)

        val prevRowCount = rowHolders.size
        val nextRowCount = next.rows.size

        // Dispose and detach removed trailing rows.
        if (nextRowCount < prevRowCount) {
            for (r in prevRowCount - 1 downTo nextRowCount) {
                val removed = rowHolders.removeAt(r)
                removed.disposeCells()
                tableGrid.removeView(removed.rowView)
            }
        }

        // Reuse existing rows where possible and create only newly added rows.
        for (r in 0 until nextRowCount) {
            val rowData = next.rows[r]
            val holder = if (r < rowHolders.size) {
                rowHolders[r]
            } else {
                createRowHolder(r, colCount).also { created ->
                    rowHolders.add(created)
                    tableGrid.addView(created.rowView)
                }
            }

            holder.rowView.layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
            holder.rowView.dividerDrawable = gridLine()
            holder.rowView.showDividers = tableGrid.showDividers

            // Reconcile column count inside reused row.
            if (holder.cells.size > colCount) {
                for (c in holder.cells.size - 1 downTo colCount) {
                    val removed = holder.cells.removeAt(c)
                    removed.body.dispose()
                    holder.rowView.removeView(removed.wrapper)
                }
            }
            for (c in 0 until colCount) {
                val cellHolder = if (c < holder.cells.size) {
                    holder.cells[c]
                } else {
                    createCellHolder(r, c).also { created ->
                        holder.cells.add(created)
                        holder.rowView.addView(created.wrapper)
                    }
                }
                cellHolder.rowIndex = r
                cellHolder.colIndex = c
                cellHolder.wrapper.setBackgroundColor(rowData.fill)
                cellHolder.wrapper.layoutParams = LinearLayout.LayoutParams(colWidthsPx[c], MATCH_PARENT)
                cellHolder.wrapper.setPaddingRelative(padH, padV, padH, padV)
                val gravity = alignmentGravity(next.aligns[c])
                cellHolder.body.bodyText.gravity = gravity
                cellHolder.body.bodyText.textAlignment = View.TEXT_ALIGNMENT_GRAVITY
                cellHolder.body.renderParsed(next.cellBodyModel(r, c), uiFont)
            }
        }

        lastReportedHeightDp = -1.0
        requestLayout()
        scheduleHeightReport()
    }

    fun dispose() {
        if (disposed) return
        disposed = true
        groupId?.let { group?.leave(it, scroll) }
        group = null
        removeCallbacks(reportRunnable)
        for (row in rowHolders) {
            row.disposeCells()
        }
        rowHolders.clear()
        model = null
        removeAllViews()
    }

    private fun createRowHolder(rowIndex: Int, columnCount: Int): RowHolder {
        val rowView = LinearLayout(context).apply {
            tag = "table-row:$rowIndex"
            orientation = LinearLayout.HORIZONTAL
            isBaselineAligned = false
        }
        return RowHolder(rowView, ArrayList(columnCount))
    }

    private fun createCellHolder(rowIndex: Int, colIndex: Int): CellHolder {
        val wrapper = FrameLayout(context).apply {
            tag = "table-cell:$rowIndex:$colIndex"
        }
        lateinit var cellHolder: CellHolder
        val body = NativeMessageBody(
            context,
            action = { method, args ->
                forwardCellAction(cellHolder, method, args)
            },
        )
        wrapper.addView(body, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.CENTER_VERTICAL))
        cellHolder = CellHolder(wrapper, body, rowIndex, colIndex)
        return cellHolder
    }

    private fun forwardCellAction(cell: CellHolder, method: String, args: Map<String, Any>) {
        val current = model ?: return
        if (disposed) return
        val boundRev = (args["revision"] as? Int) ?: return
        if (boundRev != activeRevision || boundRev != current.revision) return
        val r = cell.rowIndex
        val c = cell.colIndex
        if (r !in current.rows.indices || c !in current.widths.indices) return

        val payload = LinkedHashMap<String, Any>(args.size + 2)
        payload.putAll(args)
        payload["row"] = r
        payload["column"] = c
        if (method == "edge") {
            val rawY = (args["y"] as? Number)?.toDouble()
            if (rawY != null) {
                val rowView = rowHolders.getOrNull(r)?.rowView
                val offsetPx = (rowView?.top ?: 0) + cell.wrapper.top + cell.body.top
                payload["y"] = rawY + (offsetPx / resources.displayMetrics.density.toDouble())
            }
        }
        action(method, payload)
    }

    private fun alignmentGravity(align: String): Int = when (align) {
        "left" -> Gravity.LEFT or Gravity.CENTER_VERTICAL
        "right" -> Gravity.RIGHT or Gravity.CENTER_VERTICAL
        "center" -> Gravity.CENTER
        else -> Gravity.START or Gravity.CENTER_VERTICAL
    }

    private fun scheduleHeightReport() {
        if (disposed) return
        removeCallbacks(reportRunnable)
        post(reportRunnable)
    }

    private fun measureAndReportHeight(force: Boolean) {
        if (disposed || model == null || lastGridWidthPx <= 0) return
        tableGrid.measure(
            MeasureSpec.makeMeasureSpec(lastGridWidthPx, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED),
        )
        val nextDp = tableGrid.measuredHeight / resources.displayMetrics.density.toDouble()
        if (nextDp > 0 && (force || lastReportedHeightDp < 0.0 || abs(nextDp - lastReportedHeightDp) >= 0.5)) {
            lastReportedHeightDp = nextDp
            height(nextDp)
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && w != oldw) {
            lastReportedHeightDp = -1.0
            measureAndReportHeight(force = true)
        }
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        groupId?.let { group?.align(it, scroll) }
        measureAndReportHeight(force = false)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        lastReportedHeightDp = -1.0
        requestLayout()
        scheduleHeightReport()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(reportRunnable)
        super.onDetachedFromWindow()
    }

    private fun dp(value: Int): Int = (resources.displayMetrics.density * value).roundToInt()

    internal class CellHolder(
        val wrapper: FrameLayout,
        val body: NativeMessageBody,
        var rowIndex: Int,
        var colIndex: Int,
    )

    internal class RowHolder(
        val rowView: LinearLayout,
        val cells: MutableList<CellHolder>,
    ) {
        fun disposeCells() {
            for (cell in cells) cell.body.dispose()
            cells.clear()
        }
    }
}

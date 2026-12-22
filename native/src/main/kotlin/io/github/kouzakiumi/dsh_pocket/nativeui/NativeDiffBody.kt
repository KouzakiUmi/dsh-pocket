package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.text.Layout
import android.text.TextPaint
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Scrollable unified diff code well matching `FileDiffPane` / `_DiffLineRow` in
 * `app/lib/ui/chat/diff_page.dart`.
 */
internal class NativeDiffBody(context: Context) : FrameLayout(context) {
    private val hScroll = DiffHScroll(context)
    // HorizontalScrollView measures children with an unspecified width.
    // Give the list an exact width so the weighted code column gets the rest.
    private val listView = object : ListView(context) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val width = if (wrap) max(lastWidth, gutterPx + dp(32)) else max(lastWidth, maxLineWidthPx)
            super.onMeasure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), heightMeasureSpec)
        }
    }
    private val emptyView = TextView(context)
    private val wellBg = GradientDrawable().apply { cornerRadius = dp(12).toFloat() }
    private val adapter = DiffAdapter()
    private val codePaint = monoPaint(12f)
    private val numberPaint = monoPaint(11f)
    private val hunkPaint = monoPaint(11.5f)

    private var rows: List<NativeDiffRow> = emptyList()
    private var colors: Map<String, Int> = emptyMap()
    private var wrap = true
    private var showOld = false
    private var showNew = false
    private var numberWidthPx = 0
    private var gutterPx = dp(18)
    private var maxLineWidthPx = 0
    private var lastWidth = 0
    val canSwipeFiles: Boolean get() = wrap && !hScroll.scrollEnabled

    init {
        clipToOutline = true
        listView.apply {
            divider = null
            dividerHeight = 0
            selector = ColorDrawable(Color.TRANSPARENT)
            cacheColorHint = Color.TRANSPARENT
            clipToPadding = false
            setPadding(0, dp(8), 0, dp(8))
            adapter = this@NativeDiffBody.adapter
        }
        hScroll.apply {
            isFillViewport = true
            isHorizontalScrollBarEnabled = true
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            addView(listView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        }
        emptyView.apply {
            gravity = Gravity.START or Gravity.TOP
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setPadding(dp(16), dp(16), dp(16), dp(16))
            visibility = View.GONE
        }
        addView(hScroll, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(emptyView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    fun render(rows: List<NativeDiffRow>, colors: Map<String, Int>, wrap: Boolean, empty: String, reset: Boolean) {
        val hadRows = this.rows.isNotEmpty()
        val keepPos = !reset && hadRows && listView.childCount > 0
        val firstPos = if (keepPos) listView.firstVisiblePosition else 0
        // A wrapped row can extend several screens above the viewport. Its
        // old pixel offset would hide that row entirely after unwrapping.
        val firstTop = if (keepPos && !(this.wrap && !wrap)) {
            listView.getChildAt(0).top - listView.paddingTop
        } else 0
        val switchingWrap = hadRows && this.wrap != wrap
        this.rows = rows
        this.colors = colors
        this.wrap = wrap
        wellBg.setColor(colors.getValue("well"))
        background = if (rows.isEmpty()) null else wellBg
        emptyView.text = empty
        emptyView.setTextColor(colors.getValue("muted"))
        hScroll.visibility = if (rows.isEmpty()) View.GONE else View.VISIBLE
        emptyView.visibility = if (rows.isEmpty()) View.VISIBLE else View.GONE
        if (rows.isEmpty()) {
            adapter.notifyDataSetChanged()
            return
        }
        measureColumns()
        updateScrollLayout()
        listView.requestLayout()
        // A ListView width change remembers the old first child's offset
        // during layout, overriding setSelectionFromTop. Discard that geometry
        // on reflow and restore the logical row in the new mode.
        if (switchingWrap) listView.adapter = adapter else adapter.notifyDataSetChanged()
        if (reset || !hadRows) {
            listView.setSelectionFromTop(0, 0)
            hScroll.scrollTo(0, 0)
        } else {
            listView.setSelectionFromTop(firstPos.coerceIn(0, rows.lastIndex), firstTop)
            if (!hScroll.scrollEnabled) hScroll.scrollTo(0, 0)
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        lastWidth = MeasureSpec.getSize(widthMeasureSpec)
        updateScrollLayout()
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    private fun measureColumns() {
        showOld = false
        showNew = false
        var maxNo = 0
        var widest = 0f
        for (row in rows) {
            if (row.kind == "hunk") continue
            if (row.oldNo != null) showOld = true
            if (row.newNo != null) showNew = true
            maxNo = maxOf(maxNo, row.oldNo ?: 0, row.newNo ?: 0)
        }
        val digits = if (maxNo > 0) maxNo.toString().length else 1
        numberWidthPx = ceil(numberPaint.measureText("0".repeat(digits))).toInt() + dp(10)
        gutterPx = (if (showOld) numberWidthPx else 0) + (if (showNew) numberWidthPx else 0) + dp(18)
        if (!wrap) {
            val hunkPad = max(gutterPx - dp(4), dp(12)) + dp(16)
            val codePad = gutterPx + dp(14)
            for (row in rows) {
                val w = if (row.kind == "hunk") hunkPad + hunkPaint.lineWidth(row.text)
                else codePad + codePaint.lineWidth(row.text.ifEmpty { " " })
                if (w > widest) widest = w
            }
        }
        maxLineWidthPx = ceil(widest).toInt()
    }

    private fun updateScrollLayout() {
        hScroll.scrollEnabled = rows.isNotEmpty() &&
            (if (wrap) gutterPx + dp(32) else maxLineWidthPx) > lastWidth
        if (!hScroll.scrollEnabled) hScroll.scrollTo(0, 0)
    }

    // TextView aligns tabs to tab stops. Measuring their glyphs alone cuts off
    // the last columns of an indented line when wrapping is disabled.
    private fun TextPaint.lineWidth(text: String) =
        if ('\t' in text) Layout.getDesiredWidth(text, this) else measureText(text)

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()
    private fun monoPaint(sp: Float) = TextPaint().apply {
        typeface = Typeface.MONOSPACE
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp, resources.displayMetrics)
    }
    private fun monoText(sp: Float, mult: Float = 1.25f) = TextView(context).apply {
        typeface = Typeface.MONOSPACE
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        includeFontPadding = false
        setLineSpacing(0f, mult)
    }

    private class DiffHScroll(context: Context) : HorizontalScrollView(context) {
        var scrollEnabled = false
        override fun onInterceptTouchEvent(ev: MotionEvent): Boolean = scrollEnabled && super.onInterceptTouchEvent(ev)
        override fun onTouchEvent(ev: MotionEvent): Boolean = scrollEnabled && super.onTouchEvent(ev)
    }

    private class LineHolder(val oldNo: TextView, val newNo: TextView, val mark: TextView, val code: TextView)

    private inner class DiffAdapter : BaseAdapter() {
        override fun getCount(): Int = rows.size
        override fun getItem(position: Int): Any = rows[position]
        override fun getItemId(position: Int): Long = position.toLong()
        override fun getViewTypeCount(): Int = 2
        override fun getItemViewType(position: Int): Int = if (rows[position].kind == "hunk") 0 else 1

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val row = rows[position]
            if (row.kind == "hunk") {
                return ((convertView as? TextView) ?: monoText(11.5f, 1.2f)).apply {
                    setPadding(max(gutterPx - dp(4), dp(12)), dp(4), dp(16), dp(4))
                    setBackgroundColor(colors.getValue("hunkBg"))
                    setTextColor(colors.getValue("hunkFg"))
                    setSingleLine(!wrap)
                    ellipsize = null
                    text = row.text
                }
            }
            val lineView = convertView as? LinearLayout ?: LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.TOP
                fun number() = monoText(11f).apply {
                    gravity = Gravity.END
                    setPadding(0, dp(1), dp(6), dp(1))
                }
                val mark = monoText(12f).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    setPadding(0, dp(1), 0, dp(1))
                }
                val code = monoText(12f).apply { setPadding(0, dp(1), dp(14), dp(1)) }
                val holder = LineHolder(number(), number(), mark, code)
                tag = holder
                addView(holder.oldNo, numberWidthPx, LayoutParams.WRAP_CONTENT)
                addView(holder.newNo, numberWidthPx, LayoutParams.WRAP_CONTENT)
                addView(mark, dp(18), LayoutParams.WRAP_CONTENT)
                addView(code, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            }
            val h = lineView.tag as LineHolder
            val changed = row.kind == "add" || row.kind == "del"
            val fg = if (changed) colors.getValue(row.kind + "Fg") else colors.getValue("text")
            val numFg = if (changed) fg else colors.getValue("number")
            lineView.setBackgroundColor(if (changed) colors.getValue(row.kind + "Bg") else Color.TRANSPARENT)
            bindNo(h.oldNo, showOld, row.oldNo, numFg)
            bindNo(h.newNo, showNew, row.newNo, numFg)
            h.mark.setTextColor(fg)
            h.mark.text = when (row.kind) {
                "add" -> "+"
                "del" -> "−"
                else -> " "
            }
            h.code.setTextColor(fg)
            h.code.setSingleLine(!wrap)
            h.code.ellipsize = null
            h.code.text = row.text.ifEmpty { " " }
            return lineView
        }

        private fun bindNo(tv: TextView, visible: Boolean, value: Int?, fg: Int) {
            tv.visibility = if (visible) View.VISIBLE else View.GONE
            if (!visible) return
            if (tv.layoutParams.width != numberWidthPx) {
                tv.layoutParams = tv.layoutParams.apply { width = numberWidthPx }
            }
            tv.setTextColor(fg)
            tv.text = value?.toString() ?: ""
        }
    }
}

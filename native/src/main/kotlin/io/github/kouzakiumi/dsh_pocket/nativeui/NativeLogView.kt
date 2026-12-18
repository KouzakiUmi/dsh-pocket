package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.ListView
import android.widget.TextView
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * ANSI stripping/colour roles shared with app/lib/ui/engine/log_view.dart.
 * Kept pure so JVM tests can cover it without an Android runtime.
 */
internal object NativeLogText {
    private val ansi = Regex("\u001B\\[[0-9;?]*[ -/]*[@-~]")

    fun stripAnsi(line: String): String = if ('\u001B' in line) ansi.replace(line, "") else line

    fun looksLikeError(line: String): Boolean {
        val lower = line.lowercase()
        return lower.contains("error") || lower.contains("fatal") || lower.contains("exception")
    }

    /** 0 normal, 1 `[dsh-app]` accent, 2 error/danger. */
    fun kindOf(line: String): Int = when {
        line.startsWith("[dsh-app]") -> 1
        looksLikeError(line) -> 2
        else -> 0
    }
}

internal data class NativeLogRow(val text: String, val kind: Int)

/**
 * Line store for [NativeLogView]. Updates are incremental: a log ring trim is
 * `drop` from the front plus new rows at the end, instead of rebuilding every
 * row on each channel message. Filtering and copy text are pure for tests.
 */
internal class NativeLogBuffer {
    private val rows = ArrayDeque<NativeLogRow>()
    // Hold references to the matching rows, not their shifting ring indices.
    private val matches = ArrayDeque<NativeLogRow>()
    private var filterQuery: String? = null

    val size: Int get() = rows.size
    val visibleCount: Int get() = if (filterQuery == null) rows.size else matches.size

    fun visibleBefore(drop: Int): Int {
        val count = drop.coerceIn(0, rows.size)
        if (filterQuery == null) return count
        var removed = 0
        for (i in 0 until count) {
            if (removed == matches.size) break
            if (rows[i] === matches[removed]) removed++
        }
        return removed
    }

    fun rowAtVisible(index: Int): NativeLogRow = if (filterQuery == null) rows[index] else matches[index]

    fun allRows(): List<NativeLogRow> = rows

    fun setFilter(query: String?): Boolean {
        val next = query?.trim()?.takeIf { it.isNotEmpty() }?.lowercase()
        if (next == filterQuery) return false
        filterQuery = next
        matches.clear()
        if (next != null) for (row in rows) {
            if (row.text.lowercase().contains(next)) matches.addLast(row)
        }
        return true
    }

    fun replace(rawLines: List<String>) {
        update(true, 0, rawLines)
    }

    /** Only test new lines against an unchanged filter. Hidden edits don't
     * invalidate the adapter, current selection or scroll position. */
    fun update(reset: Boolean, drop: Int, rawLines: List<String>): Boolean {
        val query = filterQuery
        var changed = reset
        if (reset) {
            rows.clear()
            matches.clear()
        } else {
            repeat(drop.coerceIn(0, rows.size)) {
                val old = rows.removeFirst()
                if (query == null) {
                    changed = true
                } else if (matches.firstOrNull() === old) {
                    matches.removeFirst()
                    changed = true
                }
            }
        }
        for (line in rawLines) {
            val row = rowOf(line)
            rows.addLast(row)
            if (query == null) {
                changed = true
            } else if (row.text.lowercase().contains(query)) {
                matches.addLast(row)
                changed = true
            }
        }
        return changed
    }

    fun copyText(): String = (if (filterQuery == null) rows else matches).joinToString("\n") { it.text }

    private fun rowOf(raw: String): NativeLogRow {
        val text = NativeLogText.stripAnsi(raw)
        return NativeLogRow(text, NativeLogText.kindOf(text))
    }
}

/**
 * Native engine log list embedded by `LogView` on Android. It receives an
 * initial snapshot in its platform-view creation params, then only deltas
 * (`reset`/`drop`/`lines`, optional `style`/`filter`) over its own method
 * channel. Scroll follows the newest line while the user is at the bottom;
 * scrolling up stops following until they return to the bottom. Rows are
 * selectable TextViews, and [copyAll] copies the displayed text.
 */
class NativeLogView(
    context: Context,
    initial: Map<*, *> = emptyMap<Any?, Any?>(),
    private val scrollableChanged: (Boolean) -> Unit = {},
) : FrameLayout(context) {
    private data class Style(
        val emptyText: String = "",
        val textColor: Int = Color.WHITE,
        val accentColor: Int = Color.WHITE,
        val dangerColor: Int = 0xFFFF5252.toInt(),
        val emptyColor: Int = 0xFF888888.toInt(),
        val background: Int = Color.TRANSPARENT,
        val borderColor: Int = Color.TRANSPARENT,
        val borderWidth: Float = 0f,
        val cornerRadius: Float = 14f,
        val terminal: Boolean = false,
        val textSizePx: Float = 0f,
    )

    private val buffer = NativeLogBuffer()
    private val listView = ListView(context)
    private val emptyView = TextView(context)
    private val adapter = LogAdapter()
    private var style = Style()
    private var follow = true
    private var userScrolling = false
    private var disposed = false
    private var scrollable = false

    fun canScroll(): Boolean = buffer.visibleCount > 0 &&
        (listView.canScrollVertically(-1) || listView.canScrollVertically(1))

    private val checkScroll = Runnable {
        if (!disposed) {
            val next = canScroll()
            if (next != scrollable) {
                scrollable = next
                scrollableChanged(next)
            }
        }
    }

    init {
        listView.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            removeCallbacks(checkScroll)
            post(checkScroll)
        }
        listView.adapter = adapter
        listView.divider = null
        listView.dividerHeight = 0
        listView.isVerticalScrollBarEnabled = false
        listView.setOnScrollListener(object : AbsListView.OnScrollListener {
            override fun onScrollStateChanged(view: AbsListView?, scrollState: Int) {
                userScrolling = scrollState != AbsListView.OnScrollListener.SCROLL_STATE_IDLE
                if (!userScrolling) follow = isAtBottom()
            }

            override fun onScroll(
                view: AbsListView?,
                firstVisibleItem: Int,
                visibleItemCount: Int,
                totalItemCount: Int,
            ) {
                if (userScrolling) {
                    follow = isAtBottom()
                }
            }
        })
        emptyView.apply {
            gravity = Gravity.CENTER
            typeface = Typeface.MONOSPACE
            setPadding(0, 0, 0, 0)
        }
        addView(listView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(emptyView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        val rawLines = (initial["lines"] as? List<*>)?.filterIsInstance<String>() ?: emptyList()
        buffer.replace(rawLines)
        (initial["style"] as? Map<*, *>)?.let { applyStyle(it) }
        (initial["filter"] as? String)?.let { buffer.setFilter(it) }
        refreshViews()
        post { if (follow) scrollToBottom() }
    }

    /** Called from the plugin with a Dart delta map. */
    fun update(args: Any?) {
        if (disposed) return
        val map = args as? Map<*, *> ?: return
        val nextStyle = map["style"] as? Map<*, *>
        if (nextStyle != null) applyStyle(nextStyle)
        val filterChanged = map.containsKey("filter") && buffer.setFilter(map["filter"] as? String)
        val reset = map["reset"] == true
        val drop = ((map["drop"] as? Number)?.toInt() ?: 0).coerceAtLeast(0)
        val rawLines = (map["lines"] as? List<*>)?.filterIsInstance<String>() ?: emptyList()
        val wasFollowing = follow
        val oldFirst = if (!wasFollowing) listView.firstVisiblePosition else 0
        val oldTop = if (!wasFollowing) (listView.getChildAt(0)?.top ?: 0) else 0
        val removed = if (wasFollowing) 0 else buffer.visibleBefore(drop)
        val changed = buffer.update(reset, drop, rawLines)
        if (!changed && !filterChanged && nextStyle == null) return
        refreshViews()
        if (wasFollowing) {
            scrollToBottom()
        } else if (filterChanged || reset) {
            listView.setSelection(0)
        } else if (drop > 0 && buffer.visibleCount > 0) {
            val target = (oldFirst - removed).coerceIn(0, buffer.visibleCount - 1)
            post {
                if (!disposed && !follow) listView.setSelectionFromTop(target, oldTop)
            }
        }
    }

    fun setFilter(query: String?) {
        if (disposed) return
        if (!buffer.setFilter(query)) return
        val wasFollowing = follow
        refreshViews()
        if (wasFollowing) scrollToBottom() else listView.setSelection(0)
    }

    /** Copies the displayed (filtered) text, without ANSI escapes. */
    fun copyAll(): Boolean {
        val text = buffer.copyText()
        if (text.isEmpty()) return false
        val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return false
        manager.setPrimaryClip(ClipData.newPlainText("engine log", text))
        return true
    }

    fun dispose() {
        if (disposed) return
        disposed = true
        removeCallbacks(checkScroll)
        listView.setOnScrollListener(null)
        listView.adapter = null
        removeAllViews()
    }

    private fun applyStyle(raw: Map<*, *>) {
        val defaults = style
        style = Style(
            emptyText = raw["emptyText"] as? String ?: defaults.emptyText,
            textColor = (raw["textColor"] as? Number)?.toInt() ?: defaults.textColor,
            accentColor = (raw["accentColor"] as? Number)?.toInt() ?: defaults.accentColor,
            dangerColor = (raw["dangerColor"] as? Number)?.toInt() ?: defaults.dangerColor,
            emptyColor = (raw["emptyColor"] as? Number)?.toInt() ?: defaults.emptyColor,
            background = (raw["background"] as? Number)?.toInt() ?: defaults.background,
            borderColor = (raw["borderColor"] as? Number)?.toInt() ?: defaults.borderColor,
            borderWidth = (raw["borderWidth"] as? Number)?.toFloat() ?: defaults.borderWidth,
            cornerRadius = (raw["cornerRadius"] as? Number)?.toFloat() ?: defaults.cornerRadius,
            terminal = raw["terminal"] as? Boolean ?: defaults.terminal,
            textSizePx = (raw["textSizePx"] as? Number)?.toFloat() ?: defaults.textSizePx,
        )
        applyBackground()
        applyPadding()
        emptyView.text = style.emptyText
        emptyView.setTextColor(style.emptyColor)
        if (style.textSizePx > 0f) {
            emptyView.setTextSize(TypedValue.COMPLEX_UNIT_PX, style.textSizePx)
        } else {
            emptyView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        }
    }

    private fun applyBackground() {
        if (style.terminal) {
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                setColor(style.background)
            }
            return
        }
        background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(style.background)
            cornerRadius = dp(style.cornerRadius).toFloat()
            if (style.borderWidth > 0f) {
                setStroke(max(1, dp(style.borderWidth)), style.borderColor)
            }
        }
    }

    private fun applyPadding() {
        if (style.terminal) {
            listView.setPadding(dp(16f), dp(4f), dp(16f), dp(14f))
        } else {
            listView.setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
        }
    }

    private fun refreshViews() {
        adapter.notifyDataSetChanged()
        removeCallbacks(checkScroll)
        post(checkScroll)
        val empty = buffer.visibleCount == 0
        emptyView.visibility = if (empty) View.VISIBLE else View.GONE
        listView.visibility = if (empty) View.GONE else View.VISIBLE
    }

    private fun isAtBottom(): Boolean {
        if (buffer.visibleCount == 0) return true
        val last = listView.lastVisiblePosition
        if (last == AbsListView.INVALID_POSITION) return true
        val child = listView.getChildAt(listView.childCount - 1) ?: return true
        return last >= buffer.visibleCount - 1 && child.bottom <= listView.height - listView.paddingBottom + 1
    }

    private fun scrollToBottom() {
        follow = true
        if (buffer.visibleCount == 0) return
        listView.post {
            if (!disposed && follow && buffer.visibleCount > 0) {
                listView.setSelection(buffer.visibleCount - 1)
            }
        }
    }

    private fun colorFor(kind: Int): Int = when (kind) {
        1 -> style.accentColor
        2 -> style.dangerColor
        else -> style.textColor
    }

    private fun dp(value: Float): Int = (value * resources.displayMetrics.density).roundToInt()

    private inner class LogAdapter : BaseAdapter() {
        override fun getCount(): Int = buffer.visibleCount

        override fun getItem(position: Int): Any? = buffer.rowAtVisible(position)

        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val row = buffer.rowAtVisible(position)
            val view = convertView as? TextView ?: TextView(context).apply {
                typeface = Typeface.MONOSPACE
                setTextIsSelectable(true)
                includeFontPadding = false
                setLineSpacing(0f, 1.5f)
                setPadding(0, 0, 0, 0)
                layoutParams = AbsListView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            }
            if (style.textSizePx > 0f) {
                view.setTextSize(TypedValue.COMPLEX_UNIT_PX, style.textSizePx)
            } else {
                view.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            }
            if (view.tag !== row) {
                view.clearFocus()
                view.text = row.text
                view.tag = row
            }
            view.setTextColor(colorFor(row.kind))
            return view
        }
    }
}

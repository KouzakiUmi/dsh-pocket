package io.github.kouzakiumi.dsh_pocket.nativeui

import android.app.Activity
import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.PersistableBundle
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import java.util.IdentityHashMap
import kotlin.math.abs
import kotlin.math.roundToInt

data class NativeChatRow(val mine: Boolean, val author: String, val text: String) {
    companion object {
        fun parse(value: Any?): NativeChatRow? {
            val data = value as? Map<*, *> ?: return null
            val mine = data["mine"] as? Boolean ?: return null
            val author = data["author"] as? String ?: return null
            val text = data["text"] as? String ?: return null
            if (author.length !in 1..96 || text.length !in 1..16000) return null
            return NativeChatRow(mine, author, text)
        }
    }
}

data class NativeChatPayload(
    val rows: List<NativeChatRow>,
    val labels: Map<String, String>,
    val colors: Map<String, Int>,
) {
    fun matching(query: String): List<NativeChatRow> = NativeChatReaderState.filterRows(rows, query)

    companion object {
        private val labelKeys = listOf(
            "title", "subtitle", "start", "end", "copy", "copied", "close", "search", "empty", "clear", "failed",
        )
        private val colorKeys = listOf("surface", "text", "muted", "mine", "mineText", "other")

        fun parse(arguments: Any?): NativeChatPayload? {
            val args = arguments as? Map<*, *> ?: return null
            val strings = args["labels"] as? Map<*, *> ?: return null
            val palette = args["colors"] as? Map<*, *> ?: return null
            val messages = args["rows"] as? List<*> ?: return null
            if (messages.size !in 1..500) return null
            val required = labelKeys.associateWith { key ->
                val s = strings[key] as? String ?: return null
                if (s.length !in 1..512) return null
                s
            }
            val quote = (strings["quote"] as? String)?.takeIf { it.length in 1..512 }
            val labels = if (quote != null) required + ("quote" to quote) else required
            val colors = colorKeys.associateWith { key -> (palette[key] as? Number)?.toInt() ?: return null }
            val rows = messages.map { NativeChatRow.parse(it) ?: return null }
            if (rows.sumOf { it.text.length } > 240000) return null
            return NativeChatPayload(rows, labels, colors)
        }
    }
}

internal enum class ReaderScrollAction {
    NONE,
    BOTTOM,
    TOP,
    KEEP_ANCHOR,
}

internal data class ReaderRenderPlan(
    val shown: List<NativeChatRow>,
    val action: ReaderScrollAction,
    val anchorPosition: Int = 0,
    val anchorOffsetTop: Int = 0,
)

internal class NativeChatReaderState(
    initialRows: List<NativeChatRow>,
    initialSubtitle: String,
) {
    var rows: List<NativeChatRow> = initialRows
        private set
    var subtitle: String = initialSubtitle
        private set
    var query: String = ""
        private set
    var follow: Boolean = true
        private set
    var shown: List<NativeChatRow> = rows
        private set

    // A stream splice retains all unaffected row objects. Re-check only the
    // changed text, and discard matches for rows outside the current window.
    private var matches = IdentityHashMap<NativeChatRow, Boolean>()

    private fun filterCurrent(): List<NativeChatRow> {
        val term = query.trim()
        if (term.isEmpty()) return rows
        val next = IdentityHashMap<NativeChatRow, Boolean>(rows.size)
        val result = rows.filter { row ->
            val hit = matches[row] ?: matchesTerm(row, term)
            next[row] = hit
            hit
        }
        matches = next
        return result
    }

    // A screen full of old search hits should not be rebound for every
    // nonmatching draft fragment. The feed guarantees an unchanged prefix.
    private fun filterUpdate(previous: List<NativeChatRow>, changedFrom: Int): List<NativeChatRow> {
        if (previous === rows) return shown
        val term = query.trim()
        if (term.isEmpty()) return rows
        if (changedFrom < 0 || changedFrom !in (previous.size - 1)..previous.size ||
            changedFrom !in (rows.size - 1)..rows.size) {
            if (changedFrom == 0) filterSlide(previous, term)?.let { return it }
            val next = filterCurrent()
            return if (next.size == shown.size && next.indices.all { next[it] === shown[it] }) shown else next
        }
        val before = previous.getOrNull(changedFrom)
        val after = rows.getOrNull(changedFrom)
        val drop = before != null && shown.lastOrNull() === before
        if (before != null) matches.remove(before)
        val add = after != null && matchesTerm(after, term)
        if (after != null) matches[after] = add
        if (!drop && !add) return shown
        val next = ArrayList<NativeChatRow>(shown.size + 1)
        next.addAll(shown)
        if (drop) next.removeAt(next.lastIndex)
        if (add) next.add(checkNotNull(after))
        return next
    }

    // Spliced rows have distinct identities even when their texts are equal.
    // Leave retained entries in the cache and only test the incoming tail.
    private fun filterSlide(previous: List<NativeChatRow>, term: String): List<NativeChatRow>? {
        val first = rows.firstOrNull() ?: return null
        val drop = previous.indexOfFirst { it === first }
        if (drop <= 0) return null
        val retained = previous.size - drop
        if (retained > rows.size || (0 until retained).any { previous[drop + it] !== rows[it] }) return null

        var removedHits = 0
        for (i in 0 until drop) if (matches.remove(previous[i]) == true) removedHits++
        val added = ArrayList<NativeChatRow>()
        for (i in retained until rows.size) {
            val row = rows[i]
            val hit = matchesTerm(row, term)
            matches[row] = hit
            if (hit) added.add(row)
        }
        if (removedHits == 0 && added.isEmpty()) return shown
        return shown.subList(removedHits, shown.size) + added
    }

    fun shouldFollow(): Boolean = follow && query.trim().isEmpty()

    fun onUserScroll(atBottom: Boolean) {
        if (query.trim().isEmpty()) {
            follow = atBottom
        }
    }

    fun jumpToStart() {
        follow = false
    }

    fun jumpToEnd() {
        follow = true
    }

    fun applyRender(
        nextRows: List<NativeChatRow>,
        nextSubtitle: String,
        firstVisible: Int,
        firstTop: Int,
        changedFrom: Int = -1,
    ): ReaderRenderPlan {
        val previous = rows
        val prevShown = shown
        rows = nextRows
        subtitle = nextSubtitle
        val nextShown = filterUpdate(previous, changedFrom)
        shown = nextShown
        if (nextShown.isEmpty()) {
            return ReaderRenderPlan(nextShown, ReaderScrollAction.NONE)
        }
        if (shouldFollow()) {
            return ReaderRenderPlan(nextShown, ReaderScrollAction.BOTTOM)
        }
        return keepAnchorPlan(prevShown, nextShown, firstVisible, firstTop)
    }

    fun applySearch(
        nextQuery: String,
        firstVisible: Int,
        firstTop: Int,
    ): ReaderRenderPlan? {
        val prevTerm = query.trim()
        val nextTerm = nextQuery.trim()
        query = nextQuery
        if (prevTerm == nextTerm) return null
        val prevShown = shown
        matches.clear()
        val nextShown = filterCurrent()
        shown = nextShown
        if (nextShown.isEmpty()) {
            return ReaderRenderPlan(nextShown, ReaderScrollAction.NONE)
        }
        if (nextTerm.isNotEmpty()) {
            return ReaderRenderPlan(nextShown, ReaderScrollAction.TOP)
        }
        if (follow) {
            return ReaderRenderPlan(nextShown, ReaderScrollAction.BOTTOM)
        }
        return keepAnchorPlan(prevShown, nextShown, firstVisible, firstTop)
    }

    private fun keepAnchorPlan(
        prevShown: List<NativeChatRow>,
        nextShown: List<NativeChatRow>,
        firstVisible: Int,
        firstTop: Int,
    ): ReaderRenderPlan {
        if (prevShown.isEmpty()) {
            return ReaderRenderPlan(nextShown, ReaderScrollAction.TOP, 0, 0)
        }
        val clampedOld = firstVisible.coerceIn(0, prevShown.lastIndex)
        val target = findAnchorIndex(prevShown, clampedOld, nextShown)
        if (target >= 0) {
            val offset = if (firstVisible in prevShown.indices) firstTop else 0
            return ReaderRenderPlan(nextShown, ReaderScrollAction.KEEP_ANCHOR, target, offset)
        }
        val fallback = clampedOld.coerceIn(0, nextShown.lastIndex)
        val offset = if (fallback == firstVisible) firstTop else 0
        return ReaderRenderPlan(nextShown, ReaderScrollAction.KEEP_ANCHOR, fallback, offset)
    }

    companion object {
        fun filterRows(source: List<NativeChatRow>, query: String): List<NativeChatRow> {
            val term = query.trim()
            if (term.isEmpty()) return source
            return source.filter { matchesTerm(it, term) }
        }

        private fun matchesTerm(row: NativeChatRow, term: String): Boolean =
            row.text.contains(term, ignoreCase = true) || row.author.contains(term, ignoreCase = true)

        internal fun findAnchorIndex(
            oldShown: List<NativeChatRow>,
            oldFirst: Int,
            newShown: List<NativeChatRow>,
        ): Int {
            if (oldFirst !in oldShown.indices || newShown.isEmpty()) return -1
            val anchor = oldShown[oldFirst]
            // Splices preserve object identity even for repeated equal messages.
            if (newShown.getOrNull(oldFirst) === anchor) return oldFirst
            val retained = newShown.indexOfFirst { it === anchor }
            if (retained >= 0) return retained
            if (newShown.getOrNull(oldFirst) == anchor) return oldFirst
            newShown.getOrNull(oldFirst)?.let { candidate ->
                if (sameMessagePrefix(anchor, candidate)) return oldFirst
            }

            var bestExact = -1
            var bestExactScore = Int.MIN_VALUE
            var bestExactDist = Int.MAX_VALUE
            for (i in newShown.indices) {
                if (newShown[i] != anchor) continue
                var score = 0
                if (oldFirst > 0 && i > 0 && newShown[i - 1] == oldShown[oldFirst - 1]) score += 2
                if (oldFirst + 1 < oldShown.size && i + 1 < newShown.size && newShown[i + 1] == oldShown[oldFirst + 1]) score += 2
                val dist = abs(i - oldFirst)
                if (score > bestExactScore || (score == bestExactScore && dist < bestExactDist)) {
                    bestExact = i
                    bestExactScore = score
                    bestExactDist = dist
                }
            }
            if (bestExact >= 0) return bestExact

            var bestPrefix = -1
            var bestPrefixDist = Int.MAX_VALUE
            for (i in newShown.indices) {
                if (!sameMessagePrefix(anchor, newShown[i])) continue
                val dist = abs(i - oldFirst)
                if (dist < bestPrefixDist) {
                    bestPrefix = i
                    bestPrefixDist = dist
                }
            }
            return bestPrefix
        }

        private fun sameMessagePrefix(a: NativeChatRow, b: NativeChatRow): Boolean =
            a.mine == b.mine &&
                a.author == b.author &&
                (b.text.startsWith(a.text) || a.text.startsWith(b.text))
    }
}

/** A live-updatable Android message reader. It never opens a transport or sends directly. */
class NativeChatReader @JvmOverloads constructor(
    private val activity: Activity,
    payload: NativeChatPayload,
    private val onQuote: ((NativeChatRow) -> Unit)? = null,
) : Dialog(activity, android.R.style.Theme_Material_Light_NoActionBar) {
    private val labels = payload.labels
    private val colors = payload.colors
    private val state = NativeChatReaderState(payload.rows, labels.getValue("subtitle"))
    private val scroll = NativeChatScrollState()
    private var pendingBottomToken = 0L
    private var viewCreated = false
    private var closed = false
    private var userScrolling = false
    private var sawUserScroll = false

    private fun dp(size: Int) = (size * context.resources.displayMetrics.density).roundToInt()
    private fun text(value: String, size: Float, color: String = "text") = TextView(context).apply {
        text = value
        textSize = size
        setTextColor(colors.getValue(color))
    }

    private fun controlButton(value: String, description: String, action: () -> Unit) = text(value, 18f).apply {
        contentDescription = description
        tooltipText = description
        gravity = Gravity.CENTER
        minimumWidth = dp(48)
        minimumHeight = dp(48)
        isFocusable = true
        setBackgroundResource(android.R.drawable.list_selector_background)
        setOnClickListener { action() }
    }

    private fun control(value: String, hint: String, action: () -> Unit) =
        controlButton(value, labels.getValue(hint), action)

    private lateinit var root: LinearLayout
    private lateinit var subtitleView: TextView
    private val search = EditText(context)
    private val list = ListView(context)
    private val empty = text(labels.getValue("empty"), 15f, "muted")
    private val adapter = object : BaseAdapter() {
        override fun getCount() = state.shown.size
        override fun getItem(position: Int) = state.shown[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View =
            (convertView as? Bubble ?: Bubble()).also { it.bind(getItem(position)) }
    }
    private val filter = Runnable {
        if (closed || !viewCreated) return@Runnable
        val plan = state.applySearch(
            search.text.toString(),
            currentFirstVisible(),
            currentFirstTop(),
        ) ?: return@Runnable
        applyPlan(plan)
    }
    private val bottomRunnable = Runnable {
        val token = pendingBottomToken
        if (!scroll.consumeBottom(
                token = token,
                closed = closed,
                empty = state.shown.isEmpty(),
                userScrolling = userScrolling,
                follow = state.shouldFollow(),
                atBottom = isAtBottom(),
            )
        ) return@Runnable
        list.setSelection(state.shown.size)
    }

    fun render(rows: List<NativeChatRow>, subtitle: String, changedFrom: Int = -1) {
        if (closed) return
        if (!viewCreated) {
            state.applyRender(rows, subtitle, 0, 0, changedFrom)
            return
        }
        search.removeCallbacks(filter)
        val typedQuery = search.text.toString()
        val queryChanged = typedQuery.trim() != state.query.trim()
        val previous = state.shown
        if (subtitle != state.subtitle) updateSubtitleView(subtitle)
        val firstVisible = currentFirstVisible()
        val firstTop = currentFirstTop()
        val renderPlan = state.applyRender(rows, subtitle, firstVisible, firstTop, changedFrom)
        val plan = if (queryChanged) {
            state.applySearch(typedQuery, firstVisible, firstTop) ?: renderPlan
        } else {
            renderPlan
        }
        // Equal text may still be a replacement row. Preserve fresh quote
        // identities, but leave the gesture and selection alone on no change.
        if (queryChanged || previous !== plan.shown) applyPlan(plan)
    }

    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(colors.getValue("surface"))
            isFocusableInTouchMode = true
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        }
        val light = Color.luminance(colors.getValue("surface")) > 0.45
        window?.apply {
            if (((activity.window?.attributes?.flags ?: 0) and WindowManager.LayoutParams.FLAG_SECURE) != 0) {
                addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
                WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
            addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
            if (Build.VERSION.SDK_INT >= 30) {
                clearFlags(WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS or
                    WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION)
                statusBarColor = Color.TRANSPARENT
                navigationBarColor = Color.TRANSPARENT
                isStatusBarContrastEnforced = false
                isNavigationBarContrastEnforced = false
                attributes = attributes.apply {
                    layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
                setDecorFitsSystemWindows(false)
                val flags = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                    WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
                insetsController?.setSystemBarsAppearance(if (light) flags else 0, flags)
                root.setOnApplyWindowInsetsListener { view, insets ->
                    val bars = insets.getInsets(WindowInsets.Type.systemBars() or
                        WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
                    view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                    insets
                }
            } else {
                val surfaceColor = colors.getValue("surface")
                statusBarColor = surfaceColor
                navigationBarColor = surfaceColor
                if (Build.VERSION.SDK_INT >= 29) {
                    isStatusBarContrastEnforced = false
                    isNavigationBarContrastEnforced = false
                }
                val vis = if (light) {
                    View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
                } else {
                    0
                }
                decorView.systemUiVisibility = vis
            }
        }
        subtitleView = text(state.subtitle, 12f, "muted")
        val header = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(control("×", "close") { dismiss() })
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(text(labels.getValue("title"), 17f))
                addView(subtitleView)
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(control("↑", "start") { jumpToStart() })
            addView(control("↓", "end") { jumpToEnd() })
        }
        updateSubtitleView(state.subtitle)
        root.addView(header, MATCH_PARENT, WRAP_CONTENT)
        search.apply {
            hint = labels.getValue("search")
            setHintTextColor(colors.getValue("muted"))
            setTextColor(colors.getValue("text"))
            setSingleLine()
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            filters = arrayOf(InputFilter.LengthFilter(128))
            isSaveEnabled = false
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable?) {
                    search.removeCallbacks(filter)
                    search.postDelayed(filter, 140)
                }
            })
        }
        root.addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), 0, 0, 0)
            addView(search, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(control("×", "clear") { search.text.clear() })
        }, MATCH_PARENT, WRAP_CONTENT)
        list.divider = null
        // Anchor the bottom on a short footer, even if the last bubble alone
        // occupies several screens. No measuring every preceding message.
        list.addFooterView(View(context).apply {
            minimumHeight = dp(8)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, null, true)
        list.adapter = adapter
        list.setOnScrollListener(object : AbsListView.OnScrollListener {
            override fun onScrollStateChanged(view: AbsListView?, scrollState: Int) {
                val active = scrollState != AbsListView.OnScrollListener.SCROLL_STATE_IDLE
                userScrolling = active
                if (active) {
                    sawUserScroll = true
                    cancelPendingBottom()
                } else if (sawUserScroll) {
                    sawUserScroll = false
                    if (list.childCount > 0) state.onUserScroll(isAtBottom())
                }
            }

            override fun onScroll(
                view: AbsListView?,
                firstVisibleItem: Int,
                visibleItemCount: Int,
                totalItemCount: Int,
            ) {
                if (userScrolling && list.childCount > 0) {
                    cancelPendingBottom()
                    state.onUserScroll(isAtBottom())
                }
            }
        })
        // Share the deferred bottom path with explicit jumps so height changes,
        // searches, jumps, drags and close all invalidate stale callbacks.
        list.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            if ((bottom - top) != (oldBottom - oldTop) &&
                !closed &&
                state.shouldFollow() &&
                !userScrolling &&
                state.shown.isNotEmpty() &&
                !isAtBottom()
            ) {
                scheduleBottom(explicit = false)
            }
        }
        root.addView(list, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        empty.gravity = Gravity.CENTER
        root.addView(empty, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        setContentView(root)
        window?.setLayout(MATCH_PARENT, MATCH_PARENT)
        if (Build.VERSION.SDK_INT >= 30) {
            root.requestApplyInsets()
        }
        root.requestFocus()
        viewCreated = true
        updateEmptyVisibility(state.shown)
        if (state.shown.isNotEmpty()) {
            if (state.shouldFollow()) scrollToBottom() else list.setSelection(0)
        }
    }

    override fun onStop() {
        search.removeCallbacks(filter)
        super.onStop()
    }

    override fun dismiss() {
        closed = true
        cancelPendingBottom()
        search.removeCallbacks(filter)
        list.setOnScrollListener(null)
        super.dismiss()
    }

    private fun updateSubtitleView(subtitle: String) {
        subtitleView.text = subtitle
        subtitleView.visibility = if (subtitle.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun updateEmptyVisibility(shown: List<NativeChatRow>) {
        list.visibility = if (shown.isEmpty()) View.GONE else View.VISIBLE
        empty.visibility = if (shown.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun applyPlan(plan: ReaderRenderPlan) {
        cancelPendingBottom()
        adapter.notifyDataSetChanged()
        updateEmptyVisibility(plan.shown)
        // Moving selection programmatically cancels a drag or kinetic scroll.
        if (userScrolling && plan.action != ReaderScrollAction.TOP) return
        when (plan.action) {
            ReaderScrollAction.NONE -> Unit
            ReaderScrollAction.BOTTOM -> scrollToBottom()
            ReaderScrollAction.TOP -> {
                if (list.hasFocus()) root.requestFocus()
                list.setSelection(0)
            }
            ReaderScrollAction.KEEP_ANCHOR -> {
                val pos = plan.anchorPosition.coerceIn(0, plan.shown.lastIndex)
                list.setSelectionFromTop(pos, plan.anchorOffsetTop)
            }
        }
    }

    private fun currentFirstVisible(): Int =
        if (list.childCount > 0) list.firstVisiblePosition else 0

    private fun currentFirstTop(): Int =
        list.getChildAt(0)?.let { it.top - list.paddingTop } ?: 0

    private fun jumpToStart() {
        state.jumpToStart()
        cancelPendingBottom()
        if (state.shown.isEmpty()) return
        if (list.hasFocus()) root.requestFocus()
        list.setSelection(0)
    }

    private fun jumpToEnd() {
        state.jumpToEnd()
        scrollToBottom(explicit = true)
    }

    private fun isAtBottom(): Boolean {
        val count = state.shown.size
        if (count == 0) return true
        if (list.childCount == 0) return false
        val last = list.lastVisiblePosition
        if (last < count) return false
        val child = list.getChildAt(list.childCount - 1) ?: return false
        return child.bottom <= list.height - list.paddingBottom + dp(4)
    }

    private fun cancelPendingBottom() {
        scroll.invalidate()
        list.removeCallbacks(bottomRunnable)
    }

    private fun scheduleBottom(explicit: Boolean) {
        cancelPendingBottom()
        if (closed || state.shown.isEmpty()) return
        pendingBottomToken = scroll.armBottom(explicit)
        list.post(bottomRunnable)
    }

    private fun scrollToBottom(explicit: Boolean = false) {
        if (closed || state.shown.isEmpty()) {
            cancelPendingBottom()
            return
        }
        if (list.hasFocus()) root.requestFocus()
        // Anchor the bottom on the short footer even when the last bubble fills
        // several screens; the deferred pass only retries after layout settles.
        list.setSelection(state.shown.size)
        scheduleBottom(explicit)
    }

    private inner class Bubble : LinearLayout(this@NativeChatReader.context) {
        private val author = text("", 13f, "muted")
        private val body = text("", 16f)
        private val shape = GradientDrawable().apply { cornerRadius = dp(14).toFloat() }
        private var boundRow: NativeChatRow? = null

        init {
            orientation = VERTICAL
            addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                author.maxLines = 1
                author.ellipsize = android.text.TextUtils.TruncateAt.END
                addView(author, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                val quoteCallback = onQuote
                if (quoteCallback != null) {
                    val quoteLabel = labels["quote"] ?: "Quote"
                    addView(controlButton(quoteLabel, quoteLabel) {
                        if (!closed) boundRow?.let(quoteCallback)
                    }.apply {
                        textSize = 13f
                        setPadding(dp(8), 0, dp(8), 0)
                    })
                }
                addView(control(labels.getValue("copy"), "copy") {
                    copyBody(boundRow?.text ?: body.text)
                }.apply {
                    textSize = 13f
                    setPadding(dp(8), 0, dp(8), 0)
                })
            }, MATCH_PARENT, WRAP_CONTENT)
            body.setTextIsSelectable(true)
            body.background = shape
            body.setPadding(dp(12), dp(9), dp(12), dp(9))
            body.setLineSpacing(0f, 1.15f)
            body.breakStrategy = android.text.Layout.BREAK_STRATEGY_SIMPLE
            addView(body, WRAP_CONTENT, WRAP_CONTENT)
        }

        fun bind(row: NativeChatRow) {
            if (boundRow === row) return
            boundRow = row
            val side = if (row.mine) Gravity.RIGHT else Gravity.LEFT
            gravity = side
            author.gravity = side
            if (author.text != row.author) author.text = row.author
            setPadding(dp(if (row.mine) 54 else 12), 0, dp(if (row.mine) 12 else 54), dp(6))
            shape.setColor(colors.getValue(if (row.mine) "mine" else "other"))
            body.setTextColor(colors.getValue(if (row.mine) "mineText" else "text"))
            val prev = body.tag as? NativeChatRow
            if (prev != row) {
                body.clearFocus()
                if (prev == null || prev.text != row.text) {
                    body.text = row.text
                }
                body.tag = row
            }
        }
    }

    private fun copyBody(body: CharSequence) {
        val copied = runCatching {
            val clip = ClipData.newPlainText(labels.getValue("title"), body.toString())
            clip.description.extras = PersistableBundle().apply {
                putBoolean("android.content.extra.IS_SENSITIVE", true)
            }
            checkNotNull(context.getSystemService(ClipboardManager::class.java)).setPrimaryClip(clip)
        }.isSuccess
        if (!copied || Build.VERSION.SDK_INT < 33) {
            Toast.makeText(context, labels.getValue(if (copied) "copied" else "failed"), Toast.LENGTH_SHORT).show()
        }
    }
}

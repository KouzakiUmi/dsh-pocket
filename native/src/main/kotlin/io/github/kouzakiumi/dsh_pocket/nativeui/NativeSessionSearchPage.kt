package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Build
import android.text.Editable
import android.text.InputFilter
import android.text.SpanWatcher
import android.text.Spannable
import android.text.SpannableString
import android.text.Spanned
import android.text.TextUtils
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.TextView
import kotlin.math.max
import kotlin.math.roundToInt

/** One session search hit parsed from `data["rows"]`. No session IDs cross the channel. */
internal data class NativeSessionSearchRow(
    val title: String,
    val date: String,
    val semantics: String,
    val archived: Boolean,
    val current: Boolean,
    val running: Boolean,
    val folder: String? = null,
    val excerpt: String? = null,
    val titleRanges: IntArray? = null,
    val folderRanges: IntArray? = null,
    val excerptRanges: IntArray? = null,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is NativeSessionSearchRow) return false
        return title == other.title &&
            date == other.date &&
            semantics == other.semantics &&
            archived == other.archived &&
            current == other.current &&
            running == other.running &&
            folder == other.folder &&
            excerpt == other.excerpt &&
            titleRanges.contentEquals(other.titleRanges) &&
            folderRanges.contentEquals(other.folderRanges) &&
            excerptRanges.contentEquals(other.excerptRanges)
    }

    override fun hashCode(): Int {
        var result = title.hashCode()
        result = 31 * result + date.hashCode()
        result = 31 * result + semantics.hashCode()
        result = 31 * result + archived.hashCode()
        result = 31 * result + current.hashCode()
        result = 31 * result + running.hashCode()
        result = 31 * result + (folder?.hashCode() ?: 0)
        result = 31 * result + (excerpt?.hashCode() ?: 0)
        result = 31 * result + (titleRanges?.contentHashCode() ?: 0)
        result = 31 * result + (folderRanges?.contentHashCode() ?: 0)
        result = 31 * result + (excerptRanges?.contentHashCode() ?: 0)
        return result
    }
}

/** Parsed payload rendered by [NativeSessionSearchPage]. */
internal data class NativeSessionSearchModel(
    val viewEpoch: Int,
    val revision: Int,
    val inputSeq: Int,
    val query: String,
    val archivedOnly: Boolean,
    val hint: String,
    val backLabel: String,
    val clearLabel: String,
    val archivedLabel: String,
    val bg: Int,
    val fg: Int,
    val muted: Int,
    val accent: Int,
    val card: Int,
    val divider: Int,
    val selectedFill: Int,
    val rows: List<NativeSessionSearchRow>,
    val cardStyle: NativeCardStyle? = null,
    val notice: String? = null,
    val detail: String? = null,
    val footer: String? = null,
    val retryLabel: String? = null,
    val loading: Boolean = false,
    private val packOnAccent: Int? = null,
) {
    val onAccent: Int
        get() {
            packOnAccent?.let { return it }
            val lum = 0.299 * Color.red(accent) + 0.587 * Color.green(accent) + 0.114 * Color.blue(accent)
            return if (lum > 155) Color.BLACK else Color.WHITE
        }

    companion object {
        const val MAX_QUERY_LENGTH = 200
        private const val MAX_LABEL_LENGTH = 512

        private fun parseColor(map: Map<*, *>, key: String): Int? = when (val value = map[key]) {
            is Int -> value
            is Long -> value.takeIf { it in 0L..0xFFFF_FFFFL }?.toInt()
            else -> null
        }

        private fun parseRequiredText(map: Map<*, *>, key: String, maxLen: Int = MAX_LABEL_LENGTH): String? =
            (map[key] as? String)?.takeIf { it.isNotBlank() && it.length <= maxLen }

        private fun parseOptionalText(map: Map<*, *>, key: String): String? = when (val raw = map[key]) {
            null -> null
            is String -> raw.ifBlank { null }
            else -> null
        }

        private fun parseRanges(raw: Any?): IntArray? = when (raw) {
            null -> null
            is IntArray -> {
                val count = raw.size - (raw.size % 2)
                if (count <= 0) IntArray(0) else raw.copyOf(count)
            }
            is List<*> -> {
                val count = raw.size - (raw.size % 2)
                if (count <= 0) {
                    IntArray(0)
                } else {
                    val out = IntArray(count)
                    for (i in 0 until count) {
                        val value = (raw[i] as? Number)?.toInt() ?: return null
                        out[i] = value
                    }
                    out
                }
            }
            else -> null
        }

        private fun parseRow(entry: Any?): NativeSessionSearchRow? {
            val map = entry as? Map<*, *> ?: return null
            val title = map["title"] as? String ?: return null
            val date = map["date"] as? String ?: return null
            val semantics = map["semantics"] as? String ?: return null
            val archived = map["archived"] as? Boolean ?: return null
            val current = map["current"] as? Boolean ?: return null
            val running = map["running"] as? Boolean ?: return null
            val folder = parseOptionalText(map, "folder")
            val excerpt = parseOptionalText(map, "excerpt")
            return NativeSessionSearchRow(
                title = title,
                date = date,
                semantics = semantics,
                archived = archived,
                current = current,
                running = running,
                folder = folder,
                excerpt = excerpt,
                titleRanges = parseRanges(map["titleRanges"]),
                folderRanges = parseRanges(map["folderRanges"]),
                excerptRanges = parseRanges(map["excerptRanges"]),
            )
        }

        fun parse(value: Any?): NativeSessionSearchModel? {
            val map = value as? Map<*, *> ?: return null
            val viewEpoch = (map["viewEpoch"] as? Int)?.takeIf { it >= 1 } ?: return null
            val revision = (map["revision"] as? Int)?.takeIf { it >= 0 } ?: return null
            val inputSeq = (map["inputSeq"] as? Int)?.takeIf { it >= 0 } ?: return null
            val query = (map["query"] as? String)?.takeIf { it.length <= MAX_QUERY_LENGTH } ?: return null
            val archivedOnly = map["archivedOnly"] as? Boolean ?: return null
            val hint = (map["hint"] as? String)?.takeIf { it.length <= MAX_LABEL_LENGTH } ?: return null
            val backLabel = parseRequiredText(map, "backLabel") ?: return null
            val clearLabel = parseRequiredText(map, "clearLabel") ?: return null
            val archivedLabel = parseRequiredText(map, "archivedLabel") ?: return null
            val bg = parseColor(map, "bg") ?: return null
            val fg = parseColor(map, "fg") ?: return null
            val muted = parseColor(map, "muted") ?: return null
            val accent = parseColor(map, "accent") ?: return null
            val card = parseColor(map, "card") ?: return null
            val divider = parseColor(map, "divider") ?: return null
            val selectedFill = parseColor(map, "selectedFill") ?: return null
            val rawRows = map["rows"] as? List<*> ?: return null
            val rows = ArrayList<NativeSessionSearchRow>(rawRows.size)
            for (entry in rawRows) {
                rows.add(parseRow(entry) ?: return null)
            }
            val loading = when (val raw = map["loading"]) {
                null -> false
                is Boolean -> raw
                else -> return null
            }
            return NativeSessionSearchModel(
                viewEpoch = viewEpoch,
                revision = revision,
                inputSeq = inputSeq,
                query = query,
                archivedOnly = archivedOnly,
                hint = hint,
                backLabel = backLabel,
                clearLabel = clearLabel,
                archivedLabel = archivedLabel,
                bg = bg,
                fg = fg,
                muted = muted,
                accent = accent,
                card = card,
                divider = divider,
                selectedFill = selectedFill,
                rows = rows,
                cardStyle = NativeCardStyle.from(map),
                notice = parseOptionalText(map, "notice"),
                detail = parseOptionalText(map, "detail"),
                footer = parseOptionalText(map, "footer"),
                retryLabel = parseOptionalText(map, "retryLabel"),
                loading = loading,
                packOnAccent = parseColor(map, "onAccent"),
            )
        }
    }
}

private sealed class SessionListItem {
    data class Row(val originalIndex: Int, val row: NativeSessionSearchRow) : SessionListItem()
    data class Header(val title: String) : SessionListItem()
    data object Notice : SessionListItem()
    data object Footer : SessionListItem()
}

private class SessionGlyphView(context: Context, private val kind: Int) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    var tintColor: Int = Color.GRAY
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onDraw(canvas: Canvas) {
        val d = resources.displayMetrics.density
        paint.color = tintColor
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = d * 1.8f
        val cx = width / 2f
        val cy = height / 2f
        when (kind) {
            BACK -> {
                val s = d * 6f
                val path = Path()
                if (layoutDirection == LAYOUT_DIRECTION_RTL) {
                    path.moveTo(cx - s * 0.45f, cy - s)
                    path.lineTo(cx + s * 0.55f, cy)
                    path.lineTo(cx - s * 0.45f, cy + s)
                } else {
                    path.moveTo(cx + s * 0.45f, cy - s)
                    path.lineTo(cx - s * 0.55f, cy)
                    path.lineTo(cx + s * 0.45f, cy + s)
                }
                canvas.drawPath(path, paint)
            }
            LENS -> {
                val r = d * 5.2f
                canvas.drawCircle(cx - d * 1.4f, cy - d * 1.4f, r, paint)
                canvas.drawLine(cx + d * 2.2f, cy + d * 2.2f, cx + d * 6f, cy + d * 6f, paint)
            }
            CLEAR -> {
                val r = d * 4.5f
                canvas.drawLine(cx - r, cy - r, cx + r, cy + r, paint)
                canvas.drawLine(cx + r, cy - r, cx - r, cy + r, paint)
            }
            FOLDER -> {
                paint.strokeWidth = d * 1.2f
                val path = Path().apply {
                    moveTo(cx - d * 4.8f, cy - d * 2.6f)
                    lineTo(cx - d * 1.2f, cy - d * 2.6f)
                    lineTo(cx - d * 0.2f, cy - d * 1.2f)
                    lineTo(cx + d * 4.8f, cy - d * 1.2f)
                    lineTo(cx + d * 4.8f, cy + d * 3.4f)
                    lineTo(cx - d * 4.8f, cy + d * 3.4f)
                    close()
                }
                canvas.drawPath(path, paint)
            }
            DOT -> {
                paint.style = Paint.Style.FILL
                canvas.drawCircle(cx, cy, d * 3.5f, paint)
            }
        }
    }

    companion object {
        const val BACK = 0
        const val LENS = 1
        const val CLEAR = 2
        const val FOLDER = 3
        const val DOT = 4
    }
}

/**
 * Android-native session search page shared by normal and archived-only entries.
 *
 * Uses a native search bar with strict `inputSeq` tracking (including pure IME
 * composing span updates and commits) and a virtualized [ListView] with theme
 * card styling, archived section grouping, UTF-16 match highlighting, empty or
 * failure notices, retry actions, and TalkBack accessibility.
 */
class NativeSessionSearchPage(
    context: Context,
    private val action: (String, Map<String, Any>) -> Unit,
) : LinearLayout(context) {

    private var model: NativeSessionSearchModel? = null
    private var rendered = false
    private var activeEpoch = 0
    private var activeRevision = -1
    private var activeInputSeq = 0
    private var localInputSeq = 0
    private var lastEmittedQuery = ""
    private var lastEmittedCompStart = -1
    private var lastEmittedCompEnd = -1
    private var suppressInputCallbacks = false
    private var editingBatch = false
    private var isEnsuringWatcher = false
    private var pendingInitialFocus = false
    private var disposed = false

    private var uiFont: Typeface = Typeface.DEFAULT
    private var uiBoldFont: Typeface = Typeface.DEFAULT_BOLD
    private var cardStyle: NativeCardStyle? = null
    private var displayItems: List<SessionListItem> = emptyList()
    private var currentRows: List<NativeSessionSearchRow> = emptyList()
    private var currentNotice: String? = null
    private var currentDetail: String? = null
    private var currentFooter: String? = null
    private var currentRetryLabel: String? = null
    private var currentLoading: Boolean = false

    internal val backButton: View
    private val searchBox: LinearLayout
    private val searchLens: SessionGlyphView
    internal val searchInput: EditText
    internal val clearButton: View
    internal val listView: ListView
    private val resultsAdapter = SessionResultsAdapter()

    private val showKeyboardRunnable = Runnable {
        if (!disposed && isAttachedToWindow) {
            searchInput.requestFocus()
            val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.showSoftInput(searchInput, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    private val composingWatcher = object : SpanWatcher {
        override fun onSpanAdded(text: Spannable, what: Any, start: Int, end: Int) {
            if (what === this || isEnsuringWatcher || suppressInputCallbacks || disposed) return
            emitInputIfChanged(text)
        }

        override fun onSpanRemoved(text: Spannable, what: Any, start: Int, end: Int) {
            if (what === this || isEnsuringWatcher || suppressInputCallbacks || disposed) return
            emitInputIfChanged(text)
        }

        override fun onSpanChanged(text: Spannable, what: Any, ostart: Int, oend: Int, nstart: Int, nend: Int) {
            if (what === this || isEnsuringWatcher || suppressInputCallbacks || disposed) return
            emitInputIfChanged(text)
        }
    }

    private val textWatcher = object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
        override fun afterTextChanged(s: Editable?) {
            if (disposed || s == null) return
            ensureSpanWatcher(s)
            updateClearVisibility()
            if (!suppressInputCallbacks) {
                emitInputIfChanged(s)
            }
        }
    }

    init {
        orientation = VERTICAL
        layoutParams = LayoutParams(MATCH_PARENT, MATCH_PARENT)

        val topBar = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPaddingRelative(dp(12), dp(6), dp(12), dp(6))
        }

        backButton = SessionGlyphView(context, SessionGlyphView.BACK).apply {
            tag = "back"
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
            isFocusable = true
            isClickable = true
            minimumWidth = dp(44)
            minimumHeight = dp(44)
            accessibilityDelegate = object : AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.className = Button::class.java.name
                }
            }
        }
        topBar.addView(backButton, LayoutParams(dp(44), dp(44)))

        searchBox = LinearLayout(context).apply {
            tag = "search-box"
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(44)
            setPaddingRelative(dp(12), 0, dp(4), 0)
        }

        searchLens = SessionGlyphView(context, SessionGlyphView.LENS)
        searchBox.addView(searchLens, LayoutParams(dp(20), dp(20)).apply { marginEnd = dp(8) })

        searchInput = object : EditText(context) {
            // IMEs replace a composition by removing the old span before
            // installing the new one. Only the final state is a user edit.
            override fun onBeginBatchEdit() {
                editingBatch = true
                super.onBeginBatchEdit()
            }

            override fun onEndBatchEdit() {
                super.onEndBatchEdit()
                editingBatch = false
                emitInputIfChanged(text)
            }
        }.apply {
            id = View.generateViewId()
            tag = "search-input"
            background = null
            isSingleLine = true
            maxLines = 1
            textSize = 15f
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            filters = arrayOf(InputFilter.LengthFilter(NativeSessionSearchModel.MAX_QUERY_LENGTH))
            setPaddingRelative(0, dp(9), dp(4), dp(9))
            addTextChangedListener(textWatcher)
            setOnFocusChangeListener { _, _ ->
                if (!disposed) model?.let { updateSearchBoxChrome(it) }
            }
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE) {
                    if (!disposed) {
                        val editable = text
                        if (editable != null) {
                            BaseInputConnection.removeComposingSpans(editable)
                            emitInputIfChanged(editable)
                        }
                        hideKeyboard()
                    }
                    true
                } else {
                    false
                }
            }
        }
        ensureSpanWatcher(searchInput.text)
        searchBox.addView(searchInput, LayoutParams(0, WRAP_CONTENT, 1f))

        clearButton = SessionGlyphView(context, SessionGlyphView.CLEAR).apply {
            tag = "clear"
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
            isFocusable = true
            isClickable = true
            visibility = View.GONE
            minimumWidth = dp(40)
            minimumHeight = dp(40)
            accessibilityDelegate = object : AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.className = Button::class.java.name
                }
            }
            setOnClickListener {
                if (disposed) return@setOnClickListener
                if (currentQuery().isNotEmpty()) {
                    searchInput.setText("")
                } else {
                    val editable = searchInput.text
                    if (editable != null) {
                        BaseInputConnection.removeComposingSpans(editable)
                        emitInputIfChanged(editable)
                    }
                }
                requestSearchFocusAndKeyboard()
            }
        }
        searchBox.addView(clearButton, LayoutParams(dp(40), dp(40)))

        topBar.addView(
            searchBox,
            LayoutParams(0, WRAP_CONTENT, 1f).apply { marginStart = dp(8) },
        )
        addView(topBar, LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        listView = ListView(context).apply {
            tag = "results-list"
            divider = ColorDrawable(Color.TRANSPARENT)
            dividerHeight = 0
            selector = StateListDrawable()
            clipToPadding = false
            setPaddingRelative(dp(12), dp(4), dp(12), dp(24))
            itemsCanFocus = true
            isVerticalScrollBarEnabled = true
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            adapter = resultsAdapter
            setOnScrollListener(object : AbsListView.OnScrollListener {
                override fun onScrollStateChanged(view: AbsListView?, scrollState: Int) {
                    if (scrollState == AbsListView.OnScrollListener.SCROLL_STATE_TOUCH_SCROLL) {
                        hideKeyboard()
                    }
                }

                override fun onScroll(
                    view: AbsListView?,
                    firstVisibleItem: Int,
                    visibleItemCount: Int,
                    totalItemCount: Int,
                ) = Unit
            })
        }
        addView(listView, LayoutParams(MATCH_PARENT, 0, 1f))
    }

    fun render(data: Map<*, *>, font: Typeface = Typeface.DEFAULT) {
        if (disposed) return
        val next = NativeSessionSearchModel.parse(data)
            ?: throw IllegalArgumentException("Invalid session search model")
        if (rendered && next.viewEpoch < activeEpoch) return

        val first = !rendered
        val isNewEpoch = first || next.viewEpoch > activeEpoch
        if (!isNewEpoch && next.revision < activeRevision) return

        val isLateInput = !isNewEpoch && next.inputSeq < localInputSeq
        val previousInputSeq = activeInputSeq

        if (isNewEpoch) {
            rendered = true
            activeEpoch = next.viewEpoch
            activeRevision = next.revision
            activeInputSeq = next.inputSeq
            localInputSeq = next.inputSeq
            setInputTextSilently(next.query)
            val boundEpoch = activeEpoch
            backButton.setOnClickListener {
                if (!disposed && boundEpoch == activeEpoch) {
                    action("back", mapOf("viewEpoch" to boundEpoch))
                }
            }
        } else if (next.inputSeq > localInputSeq) {
            activeRevision = next.revision
            activeInputSeq = next.inputSeq
            localInputSeq = next.inputSeq
            setInputTextSilently(next.query)
        } else if (!isLateInput) {
            activeRevision = next.revision
            activeInputSeq = next.inputSeq
        }

        model = next
        cardStyle = next.cardStyle
        uiFont = font
        uiBoldFont = if (font == Typeface.DEFAULT) Typeface.DEFAULT_BOLD else Typeface.create(font, Typeface.BOLD)

        val background = if (cardStyle == null) next.bg else Color.TRANSPARENT
        setBackgroundColor(background)
        (backButton as SessionGlyphView).tintColor = next.fg
        backButton.contentDescription = next.backLabel

        searchInput.typeface = uiFont
        searchInput.hint = next.hint
        searchInput.setTextColor(next.fg)
        searchInput.setHintTextColor(next.muted)
        clearButton.contentDescription = next.clearLabel
        updateSearchBoxChrome(next)
        updateClearVisibility()

        if (!isLateInput) {
            currentRows = next.rows
            currentNotice = next.notice
            currentDetail = next.detail
            currentFooter = next.footer
            currentRetryLabel = next.retryLabel
            currentLoading = next.loading
            displayItems = buildDisplayItems(
                rows = next.rows,
                archivedOnly = next.archivedOnly,
                archivedLabel = next.archivedLabel,
                notice = next.notice,
                detail = next.detail,
                footer = next.footer,
                retryLabel = next.retryLabel,
                loading = next.loading,
            )
            resultsAdapter.notifyDataSetChanged()
            if (isNewEpoch || activeInputSeq != previousInputSeq) {
                if (displayItems.isNotEmpty()) listView.setSelection(0)
            }
        } else {
            resultsAdapter.notifyDataSetChanged()
        }

        if (first && !next.archivedOnly) {
            requestSearchFocusAndKeyboard()
        }
    }

    fun dispose() {
        if (disposed) return
        disposed = true
        pendingInitialFocus = false
        removeCallbacks(showKeyboardRunnable)
        backButton.setOnClickListener(null)
        clearButton.setOnClickListener(null)
        searchInput.setOnFocusChangeListener(null)
        searchInput.setOnEditorActionListener(null)
        searchInput.removeTextChangedListener(textWatcher)
        searchInput.text?.removeSpan(composingWatcher)
        listView.setOnScrollListener(null)
        listView.adapter = null
        model = null
        displayItems = emptyList()
        currentRows = emptyList()
        removeAllViews()
    }

    private fun buildDisplayItems(
        rows: List<NativeSessionSearchRow>,
        archivedOnly: Boolean,
        archivedLabel: String,
        notice: String?,
        detail: String?,
        footer: String?,
        retryLabel: String?,
        loading: Boolean,
    ): List<SessionListItem> {
        if (rows.isEmpty()) {
            val items = ArrayList<SessionListItem>(2)
            if (loading || !notice.isNullOrBlank() || !detail.isNullOrBlank() || !retryLabel.isNullOrBlank()) {
                items.add(SessionListItem.Notice)
            }
            if (!footer.isNullOrBlank()) {
                items.add(SessionListItem.Footer)
            }
            return items
        }

        val active = ArrayList<SessionListItem.Row>()
        val archived = ArrayList<SessionListItem.Row>()
        rows.forEachIndexed { index, row ->
            val item = SessionListItem.Row(index, row)
            if (row.archived) archived.add(item) else active.add(item)
        }
        val items = ArrayList<SessionListItem>(rows.size + 2)
        items.addAll(active)
        if (archived.isNotEmpty() && !archivedOnly) {
            items.add(SessionListItem.Header(archivedLabel))
        }
        items.addAll(archived)
        if (loading || !footer.isNullOrBlank() || !retryLabel.isNullOrBlank()) {
            items.add(SessionListItem.Footer)
        }
        return items
    }

    private fun dp(value: Int) = (resources.displayMetrics.density * value).roundToInt()

    private fun withAlpha(color: Int, alpha: Int): Int =
        (color and 0x00FFFFFF) or (alpha.coerceIn(0, 255) shl 24)

    private fun currentQuery(): String = searchInput.text?.toString().orEmpty()

    private fun updateClearVisibility() {
        clearButton.visibility = if (currentQuery().isNotEmpty()) View.VISIBLE else View.GONE
    }

    private fun updateSearchBoxChrome(current: NativeSessionSearchModel) {
        val focused = searchInput.hasFocus()
        val stroke = if (focused) current.accent else withAlpha(current.divider, 0xCC)
        val strokeDp = if (focused) 1.5f else 1f
        searchBox.background = cardStyle?.control(searchBox, current.card, stroke, strokeDp)
            ?: GradientDrawable().apply {
                cornerRadius = dp(22).toFloat()
                setColor(current.card)
                setStroke(max(1, (resources.displayMetrics.density * strokeDp).roundToInt()), stroke)
            }
        searchLens.tintColor = if (focused) current.accent else current.muted
        (clearButton as SessionGlyphView).tintColor = current.muted
    }

    private fun rowBackground(view: View, fill: Int): Drawable =
        cardStyle?.control(view, fill) ?: GradientDrawable().apply {
            cornerRadius = dp(14).toFloat()
            setColor(fill)
        }

    private fun solidButtonBackground(view: View, fill: Int): Drawable =
        cardStyle?.control(view, fill) ?: GradientDrawable().apply {
            cornerRadius = dp(20).toFloat()
            setColor(fill)
        }

    private fun ensureSpanWatcher(editable: Editable?) {
        if (editable == null || isEnsuringWatcher) return
        val start = editable.getSpanStart(composingWatcher)
        val end = editable.getSpanEnd(composingWatcher)
        if (start == 0 && end == editable.length) return
        isEnsuringWatcher = true
        try {
            editable.setSpan(composingWatcher, 0, editable.length, Spanned.SPAN_INCLUSIVE_INCLUSIVE)
        } finally {
            isEnsuringWatcher = false
        }
    }

    private fun setInputTextSilently(query: String) {
        suppressInputCallbacks = true
        try {
            searchInput.setText(query)
            searchInput.setSelection(query.length)
            ensureSpanWatcher(searchInput.text)
            lastEmittedQuery = query
            lastEmittedCompStart = -1
            lastEmittedCompEnd = -1
            updateClearVisibility()
        } finally {
            suppressInputCallbacks = false
        }
    }

    private fun emitInputIfChanged(text: Spannable) {
        if (disposed || !rendered || suppressInputCallbacks || editingBatch) return
        val query = text.toString()
        val rawStart = BaseInputConnection.getComposingSpanStart(text)
        val rawEnd = BaseInputConnection.getComposingSpanEnd(text)
        val hasComposing = rawStart >= 0 && rawEnd > rawStart && rawEnd <= text.length
        val cStart = if (hasComposing) rawStart else -1
        val cEnd = if (hasComposing) rawEnd else -1
        if (query == lastEmittedQuery && cStart == lastEmittedCompStart && cEnd == lastEmittedCompEnd) return
        lastEmittedQuery = query
        lastEmittedCompStart = cStart
        lastEmittedCompEnd = cEnd
        localInputSeq++
        action(
            "input",
            mapOf(
                "viewEpoch" to activeEpoch,
                "inputSeq" to localInputSeq,
                "query" to query,
                "composingStart" to cStart,
                "composingEnd" to cEnd,
            ),
        )
    }

    private fun applyHighlightSpans(text: String, ranges: IntArray?, accent: Int): CharSequence {
        if (ranges == null || ranges.size < 2 || text.isEmpty()) return text
        var spannable: SpannableString? = null
        var prevEnd = 0
        var i = 0
        while (i + 1 < ranges.size) {
            val start = ranges[i]
            val end = ranges[i + 1]
            i += 2
            if (start < prevEnd || start < 0 || end <= start || end > text.length) continue
            val target = spannable ?: SpannableString(text).also { spannable = it }
            target.setSpan(ForegroundColorSpan(accent), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            target.setSpan(StyleSpan(Typeface.BOLD), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            prevEnd = end
        }
        return spannable ?: text
    }

    private fun dispatchRetry(boundEpoch: Int, boundRevision: Int, boundInputSeq: Int) {
        if (disposed ||
            boundEpoch != activeEpoch ||
            boundRevision != activeRevision ||
            boundInputSeq != activeInputSeq ||
            boundInputSeq != localInputSeq ||
            currentLoading ||
            currentRetryLabel.isNullOrBlank()
        ) {
            return
        }
        action(
            "retry",
            mapOf(
                "viewEpoch" to boundEpoch,
                "revision" to boundRevision,
                "inputSeq" to boundInputSeq,
            ),
        )
    }

    private fun shouldStackFooter(): Boolean =
        resources.configuration.fontScale > 1.35f || resources.configuration.screenWidthDp in 1..340

    private fun requestSearchFocusAndKeyboard() {
        searchInput.requestFocus()
        if (isAttachedToWindow) {
            pendingInitialFocus = false
            removeCallbacks(showKeyboardRunnable)
            post(showKeyboardRunnable)
        } else {
            pendingInitialFocus = true
        }
    }

    private fun hideKeyboard() {
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(searchInput.windowToken, 0)
        searchInput.clearFocus()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!disposed && pendingInitialFocus) {
            pendingInitialFocus = false
            removeCallbacks(showKeyboardRunnable)
            post(showKeyboardRunnable)
        }
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(showKeyboardRunnable)
        super.onDetachedFromWindow()
    }

    private inner class SessionResultsAdapter : BaseAdapter() {
        override fun getCount(): Int = displayItems.size

        override fun getItem(position: Int): SessionListItem = displayItems[position]

        override fun getItemId(position: Int): Long = position.toLong()

        override fun getViewTypeCount(): Int = 4

        override fun getItemViewType(position: Int): Int = when (displayItems[position]) {
            is SessionListItem.Row -> TYPE_ROW
            is SessionListItem.Header -> TYPE_HEADER
            is SessionListItem.Notice -> TYPE_NOTICE
            is SessionListItem.Footer -> TYPE_FOOTER
        }

        override fun areAllItemsEnabled(): Boolean = false

        override fun isEnabled(position: Int): Boolean = false

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val current = model ?: return View(context)
            return when (val item = displayItems[position]) {
                is SessionListItem.Row -> bindRow(convertView, item, current)
                is SessionListItem.Header -> bindHeader(convertView, item, current)
                is SessionListItem.Notice -> bindNotice(convertView, current)
                is SessionListItem.Footer -> bindFooter(convertView, current)
            }
        }

        private fun bindRow(
            convertView: View?,
            item: SessionListItem.Row,
            current: NativeSessionSearchModel,
        ): View {
            val holder: RowHolder
            val wrapper: FrameLayout
            if (convertView is FrameLayout && convertView.tag is RowHolder) {
                wrapper = convertView
                holder = convertView.tag as RowHolder
            } else {
                holder = createRowHolder()
                wrapper = holder.root
                wrapper.tag = holder
            }

            val row = item.row
            holder.boundEpoch = activeEpoch
            holder.boundRevision = activeRevision
            holder.boundInputSeq = activeInputSeq
            holder.boundIndex = item.originalIndex

            val fill = if (row.current) current.selectedFill else Color.TRANSPARENT
            holder.card.background = rowBackground(holder.card, fill)
            holder.card.isSelected = row.current
            holder.card.contentDescription = row.semantics
            holder.card.tag = "row:${item.originalIndex}"

            holder.title.typeface = if (row.current) uiBoldFont else uiFont
            holder.title.setTextColor(if (row.archived) current.muted else current.fg)
            holder.title.text = applyHighlightSpans(row.title, row.titleRanges, current.accent)

            holder.runningDot.tintColor = current.accent
            holder.runningDot.visibility = if (row.running) View.VISIBLE else View.GONE

            holder.date.typeface = uiFont
            holder.date.setTextColor(current.muted)
            holder.date.text = row.date

            if (row.folder.isNullOrBlank()) {
                holder.folderRow.visibility = View.GONE
                holder.folderText.text = ""
            } else {
                holder.folderIcon.tintColor = current.muted
                holder.folderText.typeface = uiFont
                holder.folderText.setTextColor(current.muted)
                holder.folderText.text = applyHighlightSpans(row.folder, row.folderRanges, current.accent)
                holder.folderRow.visibility = View.VISIBLE
            }

            if (row.excerpt.isNullOrBlank()) {
                holder.excerpt.visibility = View.GONE
                holder.excerpt.text = ""
            } else {
                holder.excerpt.typeface = uiFont
                holder.excerpt.setTextColor(current.muted)
                holder.excerpt.text = applyHighlightSpans(row.excerpt, row.excerptRanges, current.accent)
                holder.excerpt.visibility = View.VISIBLE
            }

            return wrapper
        }

        private fun createRowHolder(): RowHolder {
            val root = FrameLayout(context).apply {
                setPaddingRelative(0, dp(2), 0, dp(2))
                layoutParams = AbsListView.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
            }
            val card = LinearLayout(context).apply {
                orientation = VERTICAL
                setPaddingRelative(dp(12), dp(10), dp(12), dp(11))
                minimumHeight = dp(52)
                isClickable = true
                isFocusable = true
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
                accessibilityDelegate = object : AccessibilityDelegate() {
                    override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                        super.onInitializeAccessibilityNodeInfo(host, info)
                        info.className = Button::class.java.name
                        info.isSelected = host.isSelected
                    }
                }
            }

            val topRow = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val title = TextView(context).apply {
                tag = "row-title"
                textSize = 15f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                gravity = Gravity.START
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            val runningDot = SessionGlyphView(context, SessionGlyphView.DOT).apply {
                tag = "row-running"
            }
            val date = TextView(context).apply {
                tag = "row-date"
                textSize = 12f
                maxLines = 1
                fontFeatureSettings = "tnum"
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            topRow.addView(title, LayoutParams(0, WRAP_CONTENT, 1f))
            topRow.addView(runningDot, LayoutParams(dp(8), dp(8)).apply { marginStart = dp(8) })
            topRow.addView(date, LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(8) })

            val folderRow = LinearLayout(context).apply {
                tag = "row-folder-line"
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPaddingRelative(0, dp(3), 0, 0)
            }
            val folderIcon = SessionGlyphView(context, SessionGlyphView.FOLDER)
            val folderText = TextView(context).apply {
                tag = "row-folder"
                textSize = 12.5f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                gravity = Gravity.START
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            folderRow.addView(folderIcon, LayoutParams(dp(13), dp(13)).apply { marginEnd = dp(4) })
            folderRow.addView(folderText, LayoutParams(0, WRAP_CONTENT, 1f))

            val excerpt = TextView(context).apply {
                tag = "row-excerpt"
                textSize = 13f
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                gravity = Gravity.START
                setLineSpacing(dp(1).toFloat(), 1.18f)
                setPaddingRelative(0, dp(3), 0, 0)
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            }

            card.addView(topRow, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            card.addView(folderRow, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            card.addView(excerpt, LayoutParams(MATCH_PARENT, WRAP_CONTENT))

            val holder = RowHolder(root, card, title, runningDot, date, folderRow, folderIcon, folderText, excerpt)
            card.setOnClickListener {
                if (disposed ||
                    holder.boundEpoch != activeEpoch ||
                    holder.boundRevision != activeRevision ||
                    holder.boundInputSeq != activeInputSeq ||
                    holder.boundInputSeq != localInputSeq ||
                    holder.boundIndex !in currentRows.indices
                ) {
                    return@setOnClickListener
                }
                action(
                    "pick",
                    mapOf(
                        "viewEpoch" to holder.boundEpoch,
                        "revision" to holder.boundRevision,
                        "inputSeq" to holder.boundInputSeq,
                        "index" to holder.boundIndex,
                    ),
                )
            }

            root.addView(card, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            return holder
        }

        private fun bindHeader(
            convertView: View?,
            item: SessionListItem.Header,
            current: NativeSessionSearchModel,
        ): View {
            val view = (convertView as? TextView) ?: TextView(context).apply {
                tag = "archived-header"
                layoutParams = AbsListView.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
                textSize = 12f
                gravity = Gravity.START
                setPaddingRelative(dp(12), dp(16), dp(12), dp(6))
                accessibilityDelegate = object : AccessibilityDelegate() {
                    override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                        super.onInitializeAccessibilityNodeInfo(host, info)
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                            info.isHeading = true
                        }
                    }
                }
            }
            view.typeface = uiBoldFont
            view.setTextColor(current.muted)
            view.text = item.title
            return view
        }

        private fun bindNotice(convertView: View?, current: NativeSessionSearchModel): View {
            val holder: NoticeHolder
            val container: LinearLayout
            if (convertView is LinearLayout && convertView.tag is NoticeHolder) {
                container = convertView
                holder = convertView.tag as NoticeHolder
            } else {
                holder = createNoticeHolder()
                container = holder.root
                container.tag = holder
            }

            holder.boundEpoch = activeEpoch
            holder.boundRevision = activeRevision
            holder.boundInputSeq = activeInputSeq

            holder.spinner.indeterminateTintList = android.content.res.ColorStateList.valueOf(current.accent)
            holder.spinner.visibility = if (currentLoading) View.VISIBLE else View.GONE

            if (currentNotice.isNullOrBlank()) {
                holder.title.text = ""
                holder.title.visibility = View.GONE
            } else {
                holder.title.typeface = uiBoldFont
                holder.title.setTextColor(current.fg)
                holder.title.text = currentNotice
                holder.title.visibility = View.VISIBLE
            }

            if (currentDetail.isNullOrBlank()) {
                holder.detail.text = ""
                holder.detail.visibility = View.GONE
            } else {
                holder.detail.typeface = uiFont
                holder.detail.setTextColor(current.muted)
                holder.detail.text = currentDetail
                holder.detail.visibility = View.VISIBLE
            }

            val showRetry = !currentLoading && !currentRetryLabel.isNullOrBlank()
            if (showRetry) {
                holder.retry.typeface = uiBoldFont
                holder.retry.setTextColor(current.onAccent)
                holder.retry.background = solidButtonBackground(holder.retry, current.accent)
                holder.retry.text = currentRetryLabel
                holder.retry.contentDescription = currentRetryLabel
                holder.retry.visibility = View.VISIBLE
            } else {
                holder.retry.visibility = View.GONE
            }

            return container
        }

        private fun createNoticeHolder(): NoticeHolder {
            val root = LinearLayout(context).apply {
                layoutParams = AbsListView.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
                orientation = VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPaddingRelative(dp(24), dp(48), dp(24), dp(24))
                accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
            }
            val spinner = ProgressBar(context, null, android.R.attr.progressBarStyle).apply {
                tag = "notice-loading"
                isIndeterminate = true
            }
            val title = TextView(context).apply {
                tag = "notice-title"
                textSize = 16f
                gravity = Gravity.CENTER
                setLineSpacing(dp(1).toFloat(), 1.15f)
            }
            val detail = TextView(context).apply {
                tag = "notice-detail"
                textSize = 13.5f
                gravity = Gravity.CENTER
                setLineSpacing(dp(1).toFloat(), 1.2f)
                setPaddingRelative(0, dp(6), 0, 0)
            }
            val retry = TextView(context).apply {
                tag = "notice-retry"
                textSize = 14f
                gravity = Gravity.CENTER
                minimumHeight = dp(44)
                minimumWidth = dp(112)
                setPaddingRelative(dp(20), dp(10), dp(20), dp(10))
                isClickable = true
                isFocusable = true
                accessibilityDelegate = object : AccessibilityDelegate() {
                    override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                        super.onInitializeAccessibilityNodeInfo(host, info)
                        info.className = Button::class.java.name
                    }
                }
            }
            val holder = NoticeHolder(root, spinner, title, detail, retry)
            retry.setOnClickListener {
                dispatchRetry(holder.boundEpoch, holder.boundRevision, holder.boundInputSeq)
            }
            root.addView(spinner, LayoutParams(dp(28), dp(28)).apply { bottomMargin = dp(12) })
            root.addView(title, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            root.addView(detail, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            root.addView(retry, LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = dp(16) })
            return holder
        }

        private fun bindFooter(convertView: View?, current: NativeSessionSearchModel): View {
            val holder: FooterHolder
            val container: LinearLayout
            if (convertView is LinearLayout && convertView.tag is FooterHolder) {
                container = convertView
                holder = convertView.tag as FooterHolder
            } else {
                holder = createFooterHolder()
                container = holder.root
                container.tag = holder
            }

            holder.boundEpoch = activeEpoch
            holder.boundRevision = activeRevision
            holder.boundInputSeq = activeInputSeq

            val centered = currentRows.isEmpty()
            val stacked = shouldStackFooter()
            holder.applyOrientation(stacked, centered)

            val showSpinner = currentLoading && currentRows.isNotEmpty()
            holder.spinner.indeterminateTintList = android.content.res.ColorStateList.valueOf(current.muted)
            holder.spinner.visibility = if (showSpinner) View.VISIBLE else View.GONE

            if (currentFooter.isNullOrBlank()) {
                holder.text.text = ""
                holder.text.visibility = View.GONE
            } else {
                holder.text.typeface = uiFont
                holder.text.setTextColor(current.muted)
                holder.text.text = currentFooter
                holder.text.gravity = if (centered) Gravity.CENTER else Gravity.START
                holder.text.visibility = View.VISIBLE
            }

            val showRetry = currentRows.isNotEmpty() && !currentLoading && !currentRetryLabel.isNullOrBlank()
            if (showRetry) {
                holder.retry.typeface = uiBoldFont
                holder.retry.setTextColor(current.accent)
                holder.retry.text = currentRetryLabel
                holder.retry.contentDescription = currentRetryLabel
                holder.retry.visibility = View.VISIBLE
            } else {
                holder.retry.visibility = View.GONE
            }

            return container
        }

        private fun createFooterHolder(): FooterHolder {
            val root = LinearLayout(context).apply {
                layoutParams = AbsListView.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
                setPaddingRelative(dp(12), dp(14), dp(12), dp(8))
                gravity = Gravity.CENTER_VERTICAL
            }
            val spinner = ProgressBar(context, null, android.R.attr.progressBarStyleSmall).apply {
                tag = "footer-loading"
                isIndeterminate = true
            }
            val text = TextView(context).apply {
                tag = "footer-text"
                textSize = 12.5f
                setLineSpacing(dp(1).toFloat(), 1.15f)
            }
            val retry = TextView(context).apply {
                tag = "footer-retry"
                textSize = 13f
                gravity = Gravity.CENTER
                minimumHeight = dp(44)
                setPaddingRelative(dp(12), dp(8), dp(12), dp(8))
                isClickable = true
                isFocusable = true
                accessibilityDelegate = object : AccessibilityDelegate() {
                    override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                        super.onInitializeAccessibilityNodeInfo(host, info)
                        info.className = Button::class.java.name
                    }
                }
            }
            val holder = FooterHolder(root, spinner, text, retry)
            retry.setOnClickListener {
                dispatchRetry(holder.boundEpoch, holder.boundRevision, holder.boundInputSeq)
            }
            root.addView(spinner, LayoutParams(dp(14), dp(14)).apply { marginEnd = dp(8) })
            root.addView(text)
            root.addView(retry)
            return holder
        }
    }

    private class RowHolder(
        val root: FrameLayout,
        val card: LinearLayout,
        val title: TextView,
        val runningDot: SessionGlyphView,
        val date: TextView,
        val folderRow: LinearLayout,
        val folderIcon: SessionGlyphView,
        val folderText: TextView,
        val excerpt: TextView,
        var boundEpoch: Int = 0,
        var boundRevision: Int = -1,
        var boundInputSeq: Int = 0,
        var boundIndex: Int = -1,
    )

    private class NoticeHolder(
        val root: LinearLayout,
        val spinner: ProgressBar,
        val title: TextView,
        val detail: TextView,
        val retry: TextView,
        var boundEpoch: Int = 0,
        var boundRevision: Int = -1,
        var boundInputSeq: Int = 0,
    )

    private inner class FooterHolder(
        val root: LinearLayout,
        val spinner: ProgressBar,
        val text: TextView,
        val retry: TextView,
        var boundEpoch: Int = 0,
        var boundRevision: Int = -1,
        var boundInputSeq: Int = 0,
        private var lastStacked: Boolean? = null,
        private var lastCentered: Boolean? = null,
    ) {
        fun applyOrientation(stacked: Boolean, centered: Boolean) {
            if (lastStacked == stacked && lastCentered == centered) return
            lastStacked = stacked
            lastCentered = centered
            if (stacked) {
                root.orientation = VERTICAL
                root.gravity = if (centered) Gravity.CENTER_HORIZONTAL else Gravity.START
                text.layoutParams = LayoutParams(MATCH_PARENT, WRAP_CONTENT)
                retry.layoutParams = LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = dp(4) }
            } else {
                root.orientation = HORIZONTAL
                root.gravity = if (centered) Gravity.CENTER else Gravity.CENTER_VERTICAL
                text.layoutParams = if (centered) {
                    LayoutParams(WRAP_CONTENT, WRAP_CONTENT)
                } else {
                    LayoutParams(0, WRAP_CONTENT, 1f)
                }
                retry.layoutParams = LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(8) }
            }
        }
    }

    private companion object {
        const val TYPE_ROW = 0
        const val TYPE_HEADER = 1
        const val TYPE_NOTICE = 2
        const val TYPE_FOOTER = 3
    }
}

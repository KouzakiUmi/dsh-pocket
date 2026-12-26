package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.Editable
import android.text.TextWatcher
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.max
import kotlin.math.roundToInt

internal data class NativeSettingsGroupModel(
    val id: String,
    val title: String,
    val spot: String?,
    val footer: String?,
    val isPanel: Boolean,
    val rows: List<Map<*, *>>,
)

internal data class NativeSettingsPageModel(
    val viewEpoch: Int,
    val title: String,
    val backLabel: String,
    val subtitle: String?,
    val target: String?,
    val observeRow: String? = null,
    val bg: Int,
    val card: Int,
    val fg: Int,
    val muted: Int,
    val accent: Int,
    val divider: Int,
    val hub: Boolean = false,
    val groups: List<NativeSettingsGroupModel>,
) {
    companion object {
        private const val MAX_TEXT_LENGTH = 512

        private fun parseColor(map: Map<*, *>, key: String): Int? = when (val value = map[key]) {
            is Int -> value
            is Long -> value.takeIf { it in 0..0xffffffffL }?.toInt()
            else -> null
        }

        private fun parseRequiredText(map: Map<*, *>, key: String): String? =
            (map[key] as? String)?.takeIf { it.isNotBlank() && it.length <= MAX_TEXT_LENGTH }

        private fun parseOptionalText(map: Map<*, *>, key: String): String? = when (val value = map[key]) {
            null -> null
            is String -> value.takeIf { it.length <= MAX_TEXT_LENGTH }
            else -> null
        }

        fun parse(value: Any?): NativeSettingsPageModel? {
            val map = value as? Map<*, *> ?: return null
            val viewEpoch = (map["viewEpoch"] as? Int)?.takeIf { it >= 1 } ?: return null
            val title = parseRequiredText(map, "title") ?: return null
            val backLabel = parseRequiredText(map, "backLabel") ?: return null
            val targetRaw = map["target"]
            val target = when (targetRaw) {
                null -> null
                is String -> targetRaw.takeIf { it.length <= MAX_TEXT_LENGTH }?.ifBlank { null } ?: return null
                else -> return null
            }
            val observeRow = when (val raw = map["observeRow"]) {
                null -> null
                is String -> if (raw.length > MAX_TEXT_LENGTH) return null else raw.ifBlank { null }
                else -> return null
            }
            val bg = parseColor(map, "bg") ?: return null
            val card = parseColor(map, "card") ?: return null
            val fg = parseColor(map, "fg") ?: return null
            val muted = parseColor(map, "muted") ?: return null
            val accent = parseColor(map, "accent") ?: return null
            val divider = parseColor(map, "divider") ?: return null
            val rawHub = map["hub"]
            val hub = when (rawHub) {
                null -> false
                is Boolean -> rawHub
                else -> return null
            }
            val rawGroups = map["groups"] as? List<*> ?: return null
            val groups = ArrayList<NativeSettingsGroupModel>(rawGroups.size)
            val seenGroupIds = HashSet<String>(rawGroups.size)
            val seenRowIds = HashSet<String>()
            for (rawGroup in rawGroups) {
                val g = rawGroup as? Map<*, *> ?: return null
                val id = parseRequiredText(g, "id") ?: return null
                if (!seenGroupIds.add(id)) return null
                val gTitle = parseOptionalText(g, "title") ?: ""
                val spot = parseOptionalText(g, "spot")?.ifBlank { null }
                val footer = parseOptionalText(g, "footer")?.ifBlank { null }
                val hasPanel = g["panel"] is Map<*, *>
                val rawRows = g["rows"] as? List<*>
                if (hasPanel == (rawRows != null)) return null
                val rows = if (hasPanel) {
                    emptyList()
                } else {
                    val parsedRows = ArrayList<Map<*, *>>(rawRows!!.size)
                    for (rawRow in rawRows) {
                        val row = rawRow as? Map<*, *> ?: return null
                        val rowId = parseRequiredText(row, "id") ?: return null
                        if (!seenRowIds.add(rowId)) return null
                        parsedRows.add(row)
                    }
                    parsedRows
                }
                groups.add(
                    NativeSettingsGroupModel(
                        id = id,
                        title = gTitle,
                        spot = spot,
                        footer = footer,
                        isPanel = hasPanel,
                        rows = rows,
                    ),
                )
            }
            return NativeSettingsPageModel(
                viewEpoch = viewEpoch,
                title = title,
                backLabel = backLabel,
                subtitle = parseOptionalText(map, "subtitle"),
                target = target,
                observeRow = observeRow,
                bg = bg,
                card = card,
                fg = fg,
                muted = muted,
                accent = accent,
                divider = divider,
                hub = hub,
                groups = groups,
            )
        }
    }
}

private class BackChevronView(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val path = Path()
    var tintColor: Int = Color.BLACK
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    init {
        isFocusable = true
        isClickable = true
        accessibilityDelegate = object : AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = Button::class.java.name
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        val density = resources.displayMetrics.density
        paint.color = tintColor
        paint.strokeWidth = density * 2.2f
        val cx = width / 2f
        val cy = height / 2f
        val size = density * 6f
        val isRtl = layoutDirection == LAYOUT_DIRECTION_RTL
        path.reset()
        if (isRtl) {
            path.moveTo(cx - size * 0.4f, cy - size)
            path.lineTo(cx + size * 0.6f, cy)
            path.lineTo(cx - size * 0.4f, cy + size)
        } else {
            path.moveTo(cx + size * 0.4f, cy - size)
            path.lineTo(cx - size * 0.6f, cy)
            path.lineTo(cx + size * 0.4f, cy + size)
        }
        canvas.drawPath(path, paint)
    }
}

internal class SettingsTopBar(context: Context) : LinearLayout(context) {
    val backButton: View = BackChevronView(context)
    val titleView: TextView

    private fun dp(value: Int) = (resources.displayMetrics.density * value).roundToInt()

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(56)
        setPaddingRelative(dp(8), dp(4), dp(16), dp(4))
        addView(backButton, LayoutParams(dp(48), dp(48)))
        titleView = TextView(context).apply {
            includeFontPadding = false
            textSize = 20f
            setTypeface(typeface, Typeface.BOLD)
            setLineSpacing(dp(1).toFloat(), 1.12f)
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            setPaddingRelative(dp(4), dp(6), dp(8), dp(6))
            accessibilityDelegate = object : AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        info.isHeading = true
                    }
                }
            }
        }
        addView(titleView, LayoutParams(0, WRAP_CONTENT, 1f))
    }

    fun bind(title: String, backLabel: String, fg: Int, bg: Int, font: Typeface) {
        titleView.setTypeface(font, Typeface.BOLD)
        setBackgroundColor(bg)
        (backButton as BackChevronView).tintColor = fg
        backButton.contentDescription = backLabel
        titleView.text = title
        titleView.setTextColor(fg)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
    }
}

/**
 * Reusable Android-native full settings page frame (`topBar` + scrolling
 * rounded cards).
 *
 * Hosts both injected plugin views (`panels[groupId]`) and generic
 * [NativeSettingsRow] groups with row reuse (preserving inline edit drafts),
 * dynamic group/row add-remove, one-shot search-target scrolling and highlight,
 * dark/light theme colors, RTL mirroring, TalkBack headings, and strict
 * `viewEpoch` isolation against late callbacks.
 */
class NativeSettingsPage @JvmOverloads constructor(
    context: Context,
    private val onBack: (Int) -> Unit,
    private val onRow: (Int, String, Any) -> Unit,
    private val onVisible: (Int, String) -> Unit = { _, _ -> },
) : LinearLayout(context) {

    private class RowEntry(
        val rowId: String,
        var spot: String?,
        val view: NativeSettingsRow,
    )

    private class GroupEntry(
        val groupId: String,
        var spot: String?,
        val container: LinearLayout,
        val headerView: TextView,
        val cardView: LinearLayout,
        val footerView: TextView,
        var isPanel: Boolean = false,
        var panelView: View? = null,
        val rowEntries: LinkedHashMap<String, RowEntry> = LinkedHashMap(),
        val dividers: ArrayList<View> = ArrayList(),
        var renderedRowOrder: List<String> = emptyList(),
    )

    private var model: NativeSettingsPageModel? = null
    private var rendered = false
    private var activeEpoch = 0
    private var disposed = false
    private var highlightedTarget: String? = null
    private var pendingTarget: String? = null
    private var highlightedView: View? = null
    private var savedForeground: android.graphics.drawable.Drawable? = null

    private val topBar = SettingsTopBar(context)
    internal val backButton get() = topBar.backButton
    internal val titleView get() = topBar.titleView
    private val subtitleView = TextView(context)
    internal var filterField: EditText? = null
        private set
    private var filterBox: LinearLayout? = null
    private var filterLens: SearchGlyphView? = null
    private var clearFilter: SearchGlyphView? = null
    private var filterWatcher: TextWatcher? = null
    internal val scrollView: ScrollView
    internal val contentLayout: LinearLayout
    private val groupEntries = LinkedHashMap<String, GroupEntry>()
    private var renderedGroupOrder: List<String> = emptyList()

    private val locateTargetRunnable = Runnable { applyPendingTargetHighlight() }
    private val clearHighlightRunnable = Runnable { clearHighlight() }
    private val checkVisibleRunnable = Runnable { checkObservedRowVisible() }
    private val reportedVisibleRows = HashSet<Pair<Int, String>>()

    init {
        orientation = VERTICAL
        layoutParams = LayoutParams(MATCH_PARENT, MATCH_PARENT)

        addView(topBar, LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        subtitleView.apply {
            includeFontPadding = false
            setPaddingRelative(dp(16), 0, dp(16), dp(8))
            textSize = 14f
            visibility = GONE
        }
        addView(subtitleView, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        scrollView = ScrollView(context).apply {
            isVerticalScrollBarEnabled = true
            isFillViewport = false
            setOnScrollChangeListener { _, _, _, _, _ ->
                if (!disposed) checkObservedRowVisible()
            }
        }
        contentLayout = LinearLayout(context).apply {
            orientation = VERTICAL
            setPaddingRelative(dp(16), dp(8), dp(16), dp(24))
        }
        scrollView.addView(contentLayout, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        addView(scrollView, LayoutParams(MATCH_PARENT, 0, 1f))

        contentLayout.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            if (!disposed) {
                if (pendingTarget != null) {
                    removeCallbacks(locateTargetRunnable)
                    post(locateTargetRunnable)
                }
                if (model?.observeRow != null) {
                    removeCallbacks(checkVisibleRunnable)
                    post(checkVisibleRunnable)
                }
            }
        }
    }

    private fun dp(value: Int) = (resources.displayMetrics.density * value).roundToInt()

    private fun withAlpha(color: Int, alpha: Int): Int =
        (color and 0x00FFFFFF) or (alpha.coerceIn(0, 255) shl 24)

    private fun cardDrawable(fill: Int) = GradientDrawable().apply {
        cornerRadius = dp(22).toFloat()
        setColor(fill)
    }

    fun render(data: Map<*, *>, panels: Map<String, View>) {
        render(data, panels, null)
    }

    private var uiFont = Typeface.DEFAULT

    fun render(data: Map<*, *>, panels: Map<String, View>, iconTypeface: Typeface?, font: Typeface = Typeface.DEFAULT) {
        if (disposed) return
        val next = NativeSettingsPageModel.parse(data)
            ?: throw IllegalArgumentException("Invalid settings page model")
        if (rendered && next.viewEpoch < activeEpoch) return

        val isNewEpoch = !rendered || next.viewEpoch > activeEpoch
        if (isNewEpoch) {
            clearHighlight()
            reportedVisibleRows.clear()
            // A newly connected host may use exactly the same field IDs.
            // Retire its predecessor's draft editors and callback closures.
            for (group in groupEntries.values) {
                if (!group.isPanel) disposeGroupRows(group)
            }
            rendered = true
            activeEpoch = next.viewEpoch
            val boundEpoch = activeEpoch
            backButton.setOnClickListener {
                if (!disposed && boundEpoch == activeEpoch) {
                    onBack(boundEpoch)
                }
            }
        }
        model = next

        val cardStyle = NativeCardStyle.from(data)
        val background = if (cardStyle == null) next.bg else Color.TRANSPARENT
        setBackgroundColor(background)
        uiFont = font
        topBar.bind(next.title, next.backLabel, next.fg, background, font)
        subtitleView.typeface = font
        subtitleView.text = next.subtitle
        subtitleView.setTextColor(next.muted)
        subtitleView.visibility = if (next.subtitle.isNullOrBlank()) GONE else VISIBLE

        bindFilter(data["filter"] as? Map<*, *>, next, font, isNewEpoch)
        syncGroups(next, data, panels, iconTypeface, cardStyle)

        val target = next.target
        if (target == null) {
            pendingTarget = null
            clearHighlight()
        } else if (target != highlightedTarget) {
            pendingTarget = target
            removeCallbacks(locateTargetRunnable)
            post(locateTargetRunnable)
        }
        if (next.observeRow != null) {
            removeCallbacks(checkVisibleRunnable)
            post(checkVisibleRunnable)
        }
    }

    // A query is edited locally. Renders triggered by previous keystrokes must
    // never replace composing text or move the cursor.
    private fun bindFilter(filter: Map<*, *>?, page: NativeSettingsPageModel, font: Typeface, newEpoch: Boolean) {
        if (filter == null) {
            releaseFilter()
            return
        }
        if (filterBox == null) {
            val box = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(48)
                setPaddingRelative(dp(14), 0, dp(4), 0)
            }
            val lens = SearchGlyphView(context, SearchGlyphView.LENS)
            val input = EditText(context).apply {
                isSingleLine = true
                textSize = 15f
                background = null
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
                setPaddingRelative(dp(8), dp(10), dp(4), dp(10))
            }
            val clear = SearchGlyphView(context, SearchGlyphView.CLEAR).apply {
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
                isFocusable = true
                accessibilityDelegate = object : AccessibilityDelegate() {
                    override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                        super.onInitializeAccessibilityNodeInfo(host, info)
                        info.className = Button::class.java.name
                    }
                }
                setOnClickListener { input.text.clear() }
            }
            box.addView(lens, LayoutParams(dp(20), dp(20)))
            box.addView(input, LayoutParams(0, WRAP_CONTENT, 1f))
            box.addView(clear, LayoutParams(dp(44), dp(44)))
            addView(box, indexOfChild(scrollView), LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                marginStart = dp(16)
                marginEnd = dp(16)
                bottomMargin = dp(6)
            })
            filterBox = box
            filterField = input
            filterLens = lens
            clearFilter = clear
        }
        val input = checkNotNull(filterField)
        val clear = checkNotNull(clearFilter)
        filterBox?.background = cardDrawable(page.card)
        filterLens?.tintColor = page.muted
        clear.tintColor = page.muted
        clear.contentDescription = filter["clear"] as String
        input.hint = filter["hint"] as String
        input.typeface = font
        input.setTextColor(page.fg)
        input.setHintTextColor(page.muted)
        if (newEpoch || filterWatcher == null) {
            filterWatcher?.let { input.removeTextChangedListener(it) }
            val query = filter["query"] as String
            if (input.text.toString() != query) {
                input.setText(query)
                input.setSelection(query.length)
            }
            clear.visibility = if (query.isEmpty()) GONE else VISIBLE
            val epoch = activeEpoch
            val watcher = object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(text: Editable?) {
                    if (disposed || epoch != activeEpoch || filterField !== input) return
                    clear.visibility = if (text.isNullOrEmpty()) GONE else VISIBLE
                    scrollView.scrollTo(0, 0)
                    onRow(epoch, "filter-query", text?.toString().orEmpty())
                }
            }
            filterWatcher = watcher
            input.addTextChangedListener(watcher)
        }
    }

    private fun releaseFilter() {
        filterWatcher?.let { filterField?.removeTextChangedListener(it) }
        clearFilter?.setOnClickListener(null)
        filterBox?.let { removeView(it) }
        filterWatcher = null
        filterBox = null
        filterField = null
        filterLens = null
        clearFilter = null
    }

    private fun syncGroups(
        page: NativeSettingsPageModel,
        themeData: Map<*, *>,
        panels: Map<String, View>,
        iconTypeface: Typeface?,
        cardStyle: NativeCardStyle?,
    ) {
        val nextIds = page.groups.map { it.id }
        val nextIdSet = nextIds.toSet()

        // Dispose removed groups.
        val iterator = groupEntries.entries.iterator()
        while (iterator.hasNext()) {
            val (id, entry) = iterator.next()
            if (id !in nextIdSet) {
                disposeGroup(entry)
                iterator.remove()
            }
        }

        // Create missing groups and bind content.
        for (group in page.groups) {
            val entry = groupEntries.getOrPut(group.id) { createGroupEntry(group.id) }
            entry.spot = group.spot
            entry.headerView.setTypeface(uiFont, Typeface.BOLD)
            entry.footerView.typeface = uiFont
            entry.headerView.text = group.title
            entry.headerView.setTextColor(page.muted)
            entry.headerView.visibility = if (group.title.isNotEmpty()) View.VISIBLE else View.GONE

            val isSearchGroup = page.hub && !group.isPanel && group.rows.size == 1 && group.rows[0]["style"] == "search"
            if (isSearchGroup) {
                entry.cardView.clipToOutline = false
                entry.cardView.setBackgroundColor(Color.TRANSPARENT)
            } else {
                entry.cardView.clipToOutline = true
                entry.cardView.background = cardStyle?.drawable(entry.cardView, page.card) ?: cardDrawable(page.card)
            }

            val footerText = group.footer.orEmpty()
            entry.footerView.text = footerText
            entry.footerView.setTextColor(page.muted)
            entry.footerView.visibility = if (footerText.isNotEmpty()) View.VISIBLE else View.GONE

            if (group.isPanel) {
                bindPanelGroup(entry, panels[group.id])
            } else {
                bindRowsGroup(entry, group.rows, themeData, page.divider, iconTypeface)
            }
        }

        // Reorder group containers only if group list changed.
        if (renderedGroupOrder != nextIds) {
            renderedGroupOrder = nextIds
            contentLayout.removeAllViews()
            nextIds.forEachIndexed { index, id ->
                val entry = groupEntries.getValue(id)
                val lp = LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                    if (index < nextIds.lastIndex) bottomMargin = dp(16)
                }
                contentLayout.addView(entry.container, lp)
            }
        } else {
            nextIds.forEachIndexed { index, id ->
                val lp = groupEntries.getValue(id).container.layoutParams as? LayoutParams ?: return@forEachIndexed
                val wantMargin = if (index < nextIds.lastIndex) dp(16) else 0
                if (lp.bottomMargin != wantMargin) {
                    lp.bottomMargin = wantMargin
                    groupEntries.getValue(id).container.layoutParams = lp
                }
            }
        }
    }

    private fun createGroupEntry(groupId: String): GroupEntry {
        val container = LinearLayout(context).apply {
            orientation = VERTICAL
            tag = groupId
        }
        val header = TextView(context).apply {
            includeFontPadding = false
            textSize = 14f
            setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.START
            setPaddingRelative(dp(12), 0, dp(12), dp(8))
            accessibilityDelegate = object : AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        info.isHeading = true
                    }
                }
            }
        }
        val card = LinearLayout(context).apply {
            orientation = VERTICAL
            clipToOutline = true
        }
        val footer = TextView(context).apply {
            includeFontPadding = false
            textSize = 13f
            setLineSpacing(dp(1).toFloat(), 1.08f)
            gravity = Gravity.START
            setPaddingRelative(dp(12), dp(7), dp(12), 0)
        }
        container.addView(header, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        container.addView(card, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        container.addView(footer, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        return GroupEntry(
            groupId = groupId,
            spot = null,
            container = container,
            headerView = header,
            cardView = card,
            footerView = footer,
        )
    }

    private fun bindPanelGroup(entry: GroupEntry, injected: View?) {
        if (!entry.isPanel) {
            disposeGroupRows(entry)
            entry.isPanel = true
            entry.renderedRowOrder = emptyList()
        }
        if (entry.panelView === injected) return
        entry.panelView?.let { entry.cardView.removeView(it) }
        entry.panelView = injected
        if (injected != null) {
            (injected.parent as? ViewGroup)?.removeView(injected)
            entry.cardView.addView(injected, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
    }

    private fun dividerStartMargin(row: Map<*, *>, iconTypeface: Typeface?): Int {
        val hasIcon = iconTypeface != null && row["icon"] is Int
        if (!hasIcon) return dp(16)
        return when (row["style"]) {
            "overview" -> dp(82)
            "search" -> dp(16)
            else -> dp(58)
        }
    }

    private fun bindRowsGroup(
        entry: GroupEntry,
        rows: List<Map<*, *>>,
        themeData: Map<*, *>,
        dividerColor: Int,
        iconTypeface: Typeface?,
    ) {
        if (entry.isPanel) {
            entry.panelView?.let { entry.cardView.removeView(it) }
            entry.panelView = null
            entry.isPanel = false
        }

        val nextRowIds = rows.map { it["id"] as String }
        val nextRowIdSet = nextRowIds.toSet()

        // Dispose removed rows.
        val iterator = entry.rowEntries.entries.iterator()
        while (iterator.hasNext()) {
            val (rowId, rowEntry) = iterator.next()
            if (rowId !in nextRowIdSet) {
                if (highlightedView === rowEntry.view) clearHighlight()
                rowEntry.view.dispose()
                iterator.remove()
            }
        }

        // Reuse or create rows and bind with activeEpoch guard.
        for (rowMap in rows) {
            val rowId = rowMap["id"] as String
            val spot = (rowMap["spot"] as? String)?.ifBlank { null }
            val rowEntry = entry.rowEntries.getOrPut(rowId) {
                val view = NativeSettingsRow(context).apply { tag = rowId }
                RowEntry(rowId = rowId, spot = spot, view = view)
            }
            rowEntry.spot = spot
            val boundEpoch = activeEpoch
            rowEntry.view.bind(rowMap, themeData, iconTypeface, uiFont) { id, value ->
                if (!disposed && boundEpoch == activeEpoch) {
                    onRow(boundEpoch, id, value)
                }
            }
        }

        if (entry.renderedRowOrder != nextRowIds) {
            entry.renderedRowOrder = nextRowIds
            entry.cardView.removeAllViews()
            val dividerHeight = max(1, (resources.displayMetrics.density * 0.5f).roundToInt())
            while (entry.dividers.size < max(0, nextRowIds.size - 1)) {
                entry.dividers.add(
                    View(context).apply {
                        alpha = 0.45f
                    },
                )
            }
            nextRowIds.forEachIndexed { index, rowId ->
                if (index > 0) {
                    val divider = entry.dividers[index - 1]
                    divider.setBackgroundColor(dividerColor)
                    entry.cardView.addView(
                        divider,
                        LayoutParams(MATCH_PARENT, dividerHeight).apply {
                            marginStart = dividerStartMargin(rows[index], iconTypeface)
                        },
                    )
                }
                val rowView = entry.rowEntries.getValue(rowId).view
                entry.cardView.addView(rowView, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            }
        } else {
            for (index in 1 until nextRowIds.size) {
                val divider = entry.dividers[index - 1]
                divider.setBackgroundColor(dividerColor)
                val lp = divider.layoutParams as? LayoutParams ?: continue
                val wantMargin = dividerStartMargin(rows[index], iconTypeface)
                if (lp.marginStart != wantMargin) {
                    lp.marginStart = wantMargin
                    divider.layoutParams = lp
                }
            }
        }
    }

    private fun disposeGroupRows(entry: GroupEntry) {
        for (rowEntry in entry.rowEntries.values) {
            if (highlightedView === rowEntry.view) clearHighlight()
            rowEntry.view.dispose()
        }
        entry.rowEntries.clear()
        entry.renderedRowOrder = emptyList()
        entry.dividers.clear()
        entry.cardView.removeAllViews()
    }

    private fun disposeGroup(entry: GroupEntry) {
        if (highlightedView === entry.cardView) clearHighlight()
        disposeGroupRows(entry)
        entry.panelView = null
        entry.renderedRowOrder = emptyList()
    }

    private fun findTargetView(target: String): View? {
        for (group in groupEntries.values) {
            for (row in group.rowEntries.values) {
                if (row.spot == target || row.rowId == target) return row.view
            }
        }
        for (group in groupEntries.values) {
            if (group.spot == target || group.groupId == target) return group.cardView
        }
        return null
    }

    internal fun applyPendingTargetHighlight(): Boolean {
        if (disposed) return false
        val target = pendingTarget ?: return false
        val current = model ?: return false
        val targetView = findTargetView(target) ?: return false
        if (targetView.height <= 0 || scrollView.height <= 0) return false

        val rect = Rect(0, 0, targetView.width, targetView.height)
        contentLayout.offsetDescendantRectToMyCoords(targetView, rect)
        val scrollTarget = (rect.top - dp(48)).coerceAtLeast(0)
        scrollView.smoothScrollTo(0, scrollTarget)

        clearHighlight()
        highlightedTarget = target
        pendingTarget = null
        highlightedView = targetView
        savedForeground = targetView.foreground
        targetView.foreground = GradientDrawable().apply {
            val radiusDp = if (targetView is NativeSettingsRow) {
                if (targetView.rowStyle == "search") 24 else 12
            } else {
                22
            }
            cornerRadius = dp(radiusDp).toFloat()
            setColor(withAlpha(current.accent, 0x24))
            setStroke(max(1, (resources.displayMetrics.density * 1.5f).roundToInt()), withAlpha(current.accent, 0x80))
        }
        removeCallbacks(clearHighlightRunnable)
        postDelayed(clearHighlightRunnable, HIGHLIGHT_DURATION_MS)
        return true
    }

    private fun clearHighlight() {
        removeCallbacks(clearHighlightRunnable)
        val view = highlightedView ?: return
        view.foreground = savedForeground
        highlightedView = null
        savedForeground = null
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        subtitleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        for (entry in groupEntries.values) {
            entry.headerView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            entry.footerView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        }
        requestLayout()
    }

    private fun findRowView(rowId: String): NativeSettingsRow? {
        for (group in groupEntries.values) {
            group.rowEntries[rowId]?.let { return it.view }
        }
        return null
    }

    internal fun checkObservedRowVisible(): Boolean {
        if (disposed) return false
        val current = model ?: return false
        val rowId = current.observeRow ?: return false
        val epoch = activeEpoch
        val key = epoch to rowId
        if (key in reportedVisibleRows) return false
        val rowView = findRowView(rowId) ?: return false
        if (rowView.height <= 0 || scrollView.height <= 0) return false
        var ancestor: View? = rowView
        while (ancestor != null && ancestor !== contentLayout) {
            if (ancestor.visibility != View.VISIBLE) return false
            ancestor = ancestor.parent as? View
        }
        if (ancestor !== contentLayout) return false

        val rect = Rect(0, 0, rowView.width, rowView.height)
        contentLayout.offsetDescendantRectToMyCoords(rowView, rect)
        val centerY = (rect.top + rect.bottom) * 0.5f
        val visibleTop = (scrollView.scrollY + scrollView.paddingTop).toFloat()
        val visibleBottom = (scrollView.scrollY + scrollView.height - scrollView.paddingBottom).toFloat()
        if (centerY < visibleTop || centerY > visibleBottom) return false

        reportedVisibleRows.add(key)
        onVisible(epoch, rowId)
        return true
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!disposed && model?.observeRow != null) {
            removeCallbacks(checkVisibleRunnable)
            post(checkVisibleRunnable)
        }
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(locateTargetRunnable)
        removeCallbacks(checkVisibleRunnable)
        clearHighlight()
        super.onDetachedFromWindow()
    }

    fun dispose() {
        disposed = true
        releaseFilter()
        pendingTarget = null
        removeCallbacks(locateTargetRunnable)
        removeCallbacks(checkVisibleRunnable)
        removeCallbacks(clearHighlightRunnable)
        scrollView.setOnScrollChangeListener(null)
        reportedVisibleRows.clear()
        clearHighlight()
        backButton.setOnClickListener(null)
        for (entry in groupEntries.values) {
            disposeGroup(entry)
        }
        groupEntries.clear()
        renderedGroupOrder = emptyList()
    }

    private companion object {
        const val HIGHLIGHT_DURATION_MS = 1400L
    }
}

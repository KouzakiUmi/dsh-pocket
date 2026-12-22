package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.max
import kotlin.math.roundToInt

internal data class NativeSettingsSearchModel(
    val viewEpoch: Int,
    val title: String,
    val hint: String,
    val backLabel: String,
    val clearLabel: String,
    val commonLabel: String,
    val recentLabel: String,
    val settingsLabel: String,
    val featuresLabel: String,
    val noResults: String,
    val askTemplate: String?,
    val suggestions: List<String>,
    val recent: List<String>,
    val bg: Int,
    val card: Int,
    val fg: Int,
    val muted: Int,
    val accent: Int,
    val divider: Int,
    private val packOnAccent: Int? = null,
) {
    val onAccent: Int
        get() {
            packOnAccent?.let { return it }
            val lum = 0.299 * Color.red(accent) + 0.587 * Color.green(accent) + 0.114 * Color.blue(accent)
            return if (lum > 155) Color.BLACK else Color.WHITE
        }

    companion object {
        private const val MAX_TEXT_LENGTH = 512

        private fun parseColor(map: Map<*, *>, key: String): Int? = when (val value = map[key]) {
            is Int -> value
            is Long -> value.takeIf { it in 0..0xffffffffL }?.toInt()
            else -> null
        }

        private fun parseRequiredText(map: Map<*, *>, key: String): String? =
            (map[key] as? String)?.takeIf { it.isNotBlank() && it.length <= MAX_TEXT_LENGTH }

        private fun parseStringList(map: Map<*, *>, key: String): List<String>? {
            val raw = map[key] as? List<*> ?: return null
            val out = ArrayList<String>(raw.size)
            for (item in raw) {
                val s = item as? String ?: return null
                if (s.isNotBlank() && s.length <= MAX_TEXT_LENGTH) out.add(s)
            }
            return out
        }

        fun parse(value: Any?): NativeSettingsSearchModel? {
            val map = value as? Map<*, *> ?: return null
            val viewEpoch = (map["viewEpoch"] as? Int)?.takeIf { it >= 1 } ?: return null
            val title = parseRequiredText(map, "title") ?: return null
            val hint = (map["hint"] as? String)?.takeIf { it.length <= MAX_TEXT_LENGTH } ?: return null
            val backLabel = parseRequiredText(map, "backLabel") ?: return null
            val clearLabel = parseRequiredText(map, "clearLabel") ?: return null
            val commonLabel = parseRequiredText(map, "commonLabel") ?: return null
            val recentLabel = parseRequiredText(map, "recentLabel") ?: return null
            val settingsLabel = parseRequiredText(map, "settingsLabel") ?: return null
            val featuresLabel = parseRequiredText(map, "featuresLabel") ?: return null
            val noResults = parseRequiredText(map, "noResults") ?: return null
            val askTemplate = when (val raw = map["askTemplate"]) {
                null -> null
                is String -> raw.takeIf { it.length <= MAX_TEXT_LENGTH }?.ifBlank { null }
                else -> return null
            }
            val suggestions = parseStringList(map, "suggestions") ?: return null
            val recent = parseStringList(map, "recent") ?: return null
            val bg = parseColor(map, "bg") ?: return null
            val card = parseColor(map, "card") ?: return null
            val fg = parseColor(map, "fg") ?: return null
            val muted = parseColor(map, "muted") ?: return null
            val accent = parseColor(map, "accent") ?: return null
            val divider = parseColor(map, "divider") ?: return null
            return NativeSettingsSearchModel(
                viewEpoch = viewEpoch,
                title = title,
                hint = hint,
                backLabel = backLabel,
                clearLabel = clearLabel,
                commonLabel = commonLabel,
                recentLabel = recentLabel,
                settingsLabel = settingsLabel,
                featuresLabel = featuresLabel,
                noResults = noResults,
                askTemplate = askTemplate,
                suggestions = suggestions,
                recent = recent,
                bg = bg,
                card = card,
                fg = fg,
                muted = muted,
                accent = accent,
                divider = divider,
                packOnAccent = parseColor(map, "onAccent"),
            )
        }
    }
}

internal class SearchGlyphView(context: Context, private val kind: Int) : View(context) {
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
        paint.strokeWidth = d * 1.8f
        val cx = width / 2f
        val cy = height / 2f
        when (kind) {
            LENS -> {
                val r = d * 5.2f
                canvas.drawCircle(cx - d * 1.5f, cy - d * 1.5f, r, paint)
                canvas.drawLine(cx + d * 2.2f, cy + d * 2.2f, cx + d * 6f, cy + d * 6f, paint)
            }
            CLEAR -> {
                val r = d * 4.5f
                canvas.drawLine(cx - r, cy - r, cx + r, cy + r, paint)
                canvas.drawLine(cx + r, cy - r, cx - r, cy + r, paint)
            }
            CLOCK -> {
                val r = d * 6f
                canvas.drawCircle(cx, cy, r, paint)
                canvas.drawLine(cx, cy - d * 3.2f, cx, cy, paint)
                canvas.drawLine(cx, cy, cx + d * 2.4f, cy + d * 1.6f, paint)
            }
            CHEVRON -> {
                val s = d * 4.2f
                val path = Path()
                if (layoutDirection == LAYOUT_DIRECTION_RTL) {
                    path.moveTo(cx + s * 0.45f, cy - s)
                    path.lineTo(cx - s * 0.55f, cy)
                    path.lineTo(cx + s * 0.45f, cy + s)
                } else {
                    path.moveTo(cx - s * 0.45f, cy - s)
                    path.lineTo(cx + s * 0.55f, cy)
                    path.lineTo(cx - s * 0.45f, cy + s)
                }
                canvas.drawPath(path, paint)
            }
        }
    }

    companion object {
        const val LENS = 0
        const val CLEAR = 1
        const val CLOCK = 2
        const val CHEVRON = 3
    }
}

private class CapsuleChipWrapLayout(
    context: Context,
    private val hGapPx: Int,
    private val vGapPx: Int,
) : ViewGroup(context) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val widthMode = MeasureSpec.getMode(widthMeasureSpec)
        val widthSize = MeasureSpec.getSize(widthMeasureSpec)
        val maxContentW = if (widthMode == MeasureSpec.UNSPECIFIED) {
            Int.MAX_VALUE
        } else {
            max(0, widthSize - paddingLeft - paddingRight)
        }
        val childWSpec = if (widthMode == MeasureSpec.UNSPECIFIED) {
            MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        } else {
            MeasureSpec.makeMeasureSpec(maxContentW, MeasureSpec.AT_MOST)
        }
        val childHSpec = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)

        var lineW = 0
        var lineH = 0
        var totalH = 0
        var maxLineW = 0
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (child.visibility == View.GONE) continue
            child.measure(childWSpec, childHSpec)
            val needed = if (lineW == 0) child.measuredWidth else lineW + hGapPx + child.measuredWidth
            if (lineW > 0 && needed > maxContentW) {
                totalH += lineH + vGapPx
                maxLineW = max(maxLineW, lineW)
                lineW = child.measuredWidth
                lineH = child.measuredHeight
            } else {
                lineW = needed
                lineH = max(lineH, child.measuredHeight)
            }
        }
        if (lineH > 0) {
            totalH += lineH
            maxLineW = max(maxLineW, lineW)
        }
        val resolvedW = resolveSize(maxLineW + paddingLeft + paddingRight, widthMeasureSpec)
        val resolvedH = resolveSize(totalH + paddingTop + paddingBottom, heightMeasureSpec)
        setMeasuredDimension(resolvedW, resolvedH)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val isRtl = layoutDirection == View.LAYOUT_DIRECTION_RTL
        val maxW = max(0, (r - l) - paddingLeft - paddingRight)
        val startX = if (isRtl) (r - l) - paddingRight else paddingLeft
        var curX = startX
        var curY = paddingTop
        var lineH = 0
        var hasOnLine = false

        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (child.visibility == View.GONE) continue
            val cw = child.measuredWidth
            val ch = child.measuredHeight
            val used = if (isRtl) startX - curX else curX - startX
            val needed = if (!hasOnLine) cw else used + hGapPx + cw
            if (hasOnLine && needed > maxW) {
                curY += lineH + vGapPx
                curX = startX
                lineH = 0
                hasOnLine = false
            }
            if (hasOnLine) {
                curX += if (isRtl) -hGapPx else hGapPx
            }
            val left = if (isRtl) curX - cw else curX
            child.layout(left, curY, left + cw, curY + ch)
            curX += if (isRtl) -cw else cw
            lineH = max(lineH, ch)
            hasOnLine = true
        }
    }
}

/**
 * Android-native settings search page.
 *
 * Performs local querying via [NativeSettingsSearchIndex], renders a rounded
 * search capsule, suggestion pill chips, recent history, grouped settings and
 * features results, empty/no-results state, and optional Ask AI action.
 * Preserves typed query, cursor, and scroll position across same-epoch
 * re-renders and isolates stale epochs and disposed views.
 */
class NativeSettingsSearchPage(
    context: Context,
    private val action: (String, Map<String, Any>) -> Unit,
) : LinearLayout(context) {

    private var model: NativeSettingsSearchModel? = null
    private var index: NativeSettingsSearchIndex? = null
    private var rendered = false
    private var activeEpoch = 0
    private var pendingInitialFocus = false
    private var disposed = false

    private val topBar = SettingsTopBar(context)
    internal val backButton get() = topBar.backButton
    internal val titleView get() = topBar.titleView
    private val searchBox: LinearLayout
    private val searchLens: SearchGlyphView
    internal val searchInput: EditText
    internal val clearButton: View
    internal val scrollView: ScrollView
    internal val contentLayout: LinearLayout

    private val showKeyboardRunnable = Runnable {
        if (!disposed && isAttachedToWindow) {
            searchInput.requestFocus()
            val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.showSoftInput(searchInput, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    private val textWatcher = object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
        override fun afterTextChanged(s: Editable?) {
            if (disposed) return
            updateClearVisibility()
            scrollView.scrollTo(0, 0)
            renderBody()
        }
    }

    init {
        orientation = VERTICAL
        layoutParams = LayoutParams(MATCH_PARENT, MATCH_PARENT)

        addView(topBar, LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        searchBox = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(48)
            setPaddingRelative(dp(14), 0, dp(4), 0)
        }
        searchLens = SearchGlyphView(context, SearchGlyphView.LENS)
        searchBox.addView(
            searchLens,
            LayoutParams(dp(20), dp(20)).apply { marginEnd = dp(8) },
        )
        searchInput = EditText(context).apply {
            id = View.generateViewId()
            background = null
            isSingleLine = true
            maxLines = 1
            textSize = 15f
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            setPaddingRelative(0, dp(10), dp(4), dp(10))
            addTextChangedListener(textWatcher)
            setOnFocusChangeListener { _, _ ->
                if (!disposed) model?.let { updateSearchBoxChrome(it) }
            }
        }
        titleView.labelFor = searchInput.id
        searchBox.addView(searchInput, LayoutParams(0, WRAP_CONTENT, 1f))

        clearButton = SearchGlyphView(context, SearchGlyphView.CLEAR).apply {
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
            isFocusable = true
            isClickable = true
            visibility = View.GONE
            accessibilityDelegate = object : AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.className = Button::class.java.name
                }
            }
            setOnClickListener {
                if (disposed) return@setOnClickListener
                searchInput.setText("")
                requestSearchFocusAndKeyboard()
            }
        }
        searchBox.addView(clearButton, LayoutParams(dp(40), dp(40)))
        addView(
            searchBox,
            LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                marginStart = dp(16)
                marginEnd = dp(16)
                topMargin = dp(4)
                bottomMargin = dp(14)
            },
        )

        scrollView = ScrollView(context).apply {
            isVerticalScrollBarEnabled = true
            isFillViewport = false
        }
        contentLayout = LinearLayout(context).apply {
            orientation = VERTICAL
            setPaddingRelative(dp(16), 0, dp(16), dp(24))
        }
        scrollView.addView(contentLayout, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        addView(scrollView, LayoutParams(MATCH_PARENT, 0, 1f))
    }

    private fun dp(value: Int) = (resources.displayMetrics.density * value).roundToInt()

    private fun withAlpha(color: Int, alpha: Int): Int =
        (color and 0x00FFFFFF) or (alpha.coerceIn(0, 255) shl 24)

    private var uiFont = Typeface.DEFAULT
    private var cardStyle: NativeCardStyle? = null

    private fun cardDrawable(fill: Int) = GradientDrawable().apply {
        cornerRadius = dp(22).toFloat()
        setColor(fill)
    }

    private fun capsuleDrawable(view: View, fill: Int, stroke: Int? = null, strokeDp: Float = 1f): Drawable {
        cardStyle?.let { return it.control(view, fill, stroke ?: Color.TRANSPARENT, strokeDp) }
        return GradientDrawable().apply {
            cornerRadius = dp(24).toFloat()
            setColor(fill)
            if (stroke != null) {
                setStroke(max(1, (resources.displayMetrics.density * strokeDp).roundToInt()), stroke)
            }
        }
    }

    private fun currentQuery(): String = searchInput.text?.toString().orEmpty()

    private fun updateClearVisibility() {
        clearButton.visibility = if (currentQuery().isNotEmpty()) View.VISIBLE else View.GONE
    }

    private fun updateSearchBoxChrome(current: NativeSettingsSearchModel) {
        val focused = searchInput.hasFocus()
        val stroke = if (focused) current.accent else withAlpha(current.divider, 0xCC)
        searchBox.background = capsuleDrawable(searchBox, current.card, stroke, if (focused) 1.5f else 1f)
        searchLens.tintColor = if (focused) current.accent else current.muted
        (clearButton as SearchGlyphView).tintColor = current.muted
    }

    fun render(data: Map<*, *>, index: NativeSettingsSearchIndex, font: Typeface = Typeface.DEFAULT) {
        if (disposed) return
        val next = NativeSettingsSearchModel.parse(data)
            ?: throw IllegalArgumentException("Invalid settings search model")
        if (rendered && next.viewEpoch < activeEpoch) return

        val first = !rendered
        val isNewEpoch = first || next.viewEpoch > activeEpoch
        if (isNewEpoch) {
            rendered = true
            activeEpoch = next.viewEpoch
            val boundEpoch = activeEpoch
            backButton.setOnClickListener {
                if (!disposed && boundEpoch == activeEpoch) {
                    action("back", mapOf("viewEpoch" to boundEpoch, "query" to currentQuery()))
                }
            }
        }
        model = next
        this.index = index

        cardStyle = NativeCardStyle.from(data)
        val background = if (cardStyle == null) next.bg else Color.TRANSPARENT
        setBackgroundColor(background)
        uiFont = font
        topBar.bind(next.title, next.backLabel, next.fg, background, font)
        searchInput.typeface = font

        searchInput.hint = next.hint
        searchInput.setTextColor(next.fg)
        searchInput.setHintTextColor(next.muted)
        clearButton.contentDescription = next.clearLabel
        updateSearchBoxChrome(next)
        updateClearVisibility()

        renderBody()

        if (first) {
            requestSearchFocusAndKeyboard()
        }
    }

    private fun fillQuery(word: String) {
        if (disposed) return
        searchInput.setText(word)
        searchInput.setSelection(word.length)
        requestSearchFocusAndKeyboard()
    }

    private fun renderBody() {
        val current = model ?: return
        val searchIndex = index ?: return
        val query = currentQuery()
        val trimmed = query.trim()

        contentLayout.removeAllViews()
        if (trimmed.isEmpty()) {
            renderIdle(current)
            return
        }

        val hits = searchIndex.search(query)
        if (hits.isEmpty()) {
            renderNoResults(current, trimmed)
            return
        }

        val settingsHits = hits.filter { !it.feature }
        val featureHits = hits.filter { it.feature }
        if (settingsHits.isNotEmpty()) {
            addHitGroup(current, current.settingsLabel, settingsHits, query, addBottomSpace = featureHits.isNotEmpty())
        }
        if (featureHits.isNotEmpty()) {
            addHitGroup(current, current.featuresLabel, featureHits, query, addBottomSpace = false)
        }
    }

    private fun sectionHeader(text: String, muted: Int): TextView = TextView(context).apply {
        typeface = uiFont
        this.text = text
        textSize = 14f
        setTypeface(typeface, Typeface.BOLD)
        setTextColor(muted)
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

    private fun renderIdle(current: NativeSettingsSearchModel) {
        if (current.suggestions.isNotEmpty()) {
            contentLayout.addView(sectionHeader(current.commonLabel, current.muted), LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            val chips = CapsuleChipWrapLayout(context, hGapPx = dp(8), vGapPx = dp(8))
            for (word in current.suggestions) {
                val chip = TextView(context).apply {
                    typeface = uiFont
                    text = word
                    textSize = 14f
                    setTextColor(current.fg)
                    gravity = Gravity.CENTER
                    minimumHeight = dp(38)
                    setPaddingRelative(dp(16), dp(8), dp(16), dp(8))
                    background = capsuleDrawable(this, current.card, withAlpha(current.divider, 0xAA), 0.8f)
                    isFocusable = true
                    isClickable = true
                    tag = "suggestion:$word"
                    accessibilityDelegate = object : AccessibilityDelegate() {
                        override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                            super.onInitializeAccessibilityNodeInfo(host, info)
                            info.className = Button::class.java.name
                        }
                    }
                    setOnClickListener { fillQuery(word) }
                }
                chips.addView(chip, ViewGroup.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
            }
            contentLayout.addView(
                chips,
                LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(20) },
            )
        }

        if (current.recent.isNotEmpty()) {
            contentLayout.addView(sectionHeader(current.recentLabel, current.muted), LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            val card = LinearLayout(context).apply {
                orientation = VERTICAL
                background = cardStyle?.drawable(this, current.card) ?: cardDrawable(current.card)
                clipToOutline = true
            }
            val dividerH = max(1, (resources.displayMetrics.density * 0.5f).roundToInt())
            current.recent.forEachIndexed { i, word ->
                if (i > 0) {
                    card.addView(
                        View(context).apply {
                            setBackgroundColor(current.divider)
                            alpha = 0.45f
                        },
                        LayoutParams(MATCH_PARENT, dividerH).apply { marginStart = dp(44) },
                    )
                }
                val row = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    minimumHeight = dp(52)
                    setPaddingRelative(dp(16), dp(12), dp(16), dp(12))
                    isFocusable = true
                    isClickable = true
                    tag = "recent:$word"
                    contentDescription = word
                    accessibilityDelegate = object : AccessibilityDelegate() {
                        override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                            super.onInitializeAccessibilityNodeInfo(host, info)
                            info.className = Button::class.java.name
                        }
                    }
                    setOnClickListener { fillQuery(word) }
                }
                val icon = SearchGlyphView(context, SearchGlyphView.CLOCK).apply {
                    tintColor = current.muted
                }
                row.addView(icon, LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(10) })
                val label = TextView(context).apply {
                    typeface = uiFont
                    text = word
                    textSize = 15f
                    setTextColor(current.fg)
                    gravity = Gravity.START
                }
                row.addView(label, LayoutParams(0, WRAP_CONTENT, 1f))
                card.addView(row, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            }
            contentLayout.addView(card, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
    }

    private fun renderNoResults(current: NativeSettingsSearchModel, trimmedQuery: String) {
        val card = LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = cardStyle?.drawable(this, current.card) ?: cardDrawable(current.card)
            setPaddingRelative(dp(20), dp(24), dp(20), dp(24))
        }
        val msg = TextView(context).apply {
            typeface = uiFont
            text = current.noResults
            textSize = 15f
            setTextColor(current.muted)
            gravity = Gravity.CENTER
            tag = "no-results"
        }
        card.addView(msg, LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        val template = current.askTemplate
        if (!template.isNullOrBlank()) {
            val boundEpoch = activeEpoch
            val askButton = TextView(context).apply {
                typeface = uiFont
                text = template.replace("{query}", trimmedQuery)
                textSize = 14f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(current.onAccent)
                background = capsuleDrawable(this, current.accent)
                gravity = Gravity.CENTER
                minimumHeight = dp(44)
                setPaddingRelative(dp(20), dp(10), dp(20), dp(10))
                isFocusable = true
                isClickable = true
                tag = "ask-ai"
                accessibilityDelegate = object : AccessibilityDelegate() {
                    override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                        super.onInitializeAccessibilityNodeInfo(host, info)
                        info.className = Button::class.java.name
                    }
                }
                setOnClickListener {
                    if (!disposed && boundEpoch == activeEpoch && trimmedQuery == currentQuery().trim() && model?.askTemplate != null) {
                        action("ask", mapOf("viewEpoch" to boundEpoch, "query" to trimmedQuery))
                    }
                }
            }
            card.addView(
                askButton,
                LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = dp(16) },
            )
        }
        contentLayout.addView(card, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    }

    private fun addHitGroup(
        current: NativeSettingsSearchModel,
        groupTitle: String,
        hits: List<NativeSettingsHit>,
        query: String,
        addBottomSpace: Boolean,
    ) {
        contentLayout.addView(sectionHeader(groupTitle, current.muted), LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        val card = LinearLayout(context).apply {
            orientation = VERTICAL
            background = cardStyle?.drawable(this, current.card) ?: cardDrawable(current.card)
            clipToOutline = true
        }
        val dividerH = max(1, (resources.displayMetrics.density * 0.5f).roundToInt())
        val boundEpoch = activeEpoch
        hits.forEachIndexed { i, hit ->
            if (i > 0) {
                card.addView(
                    View(context).apply {
                        setBackgroundColor(current.divider)
                        alpha = 0.45f
                    },
                    LayoutParams(MATCH_PARENT, dividerH).apply { marginStart = dp(16) },
                )
            }
            val row = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(56)
                setPaddingRelative(dp(16), dp(12), dp(16), dp(12))
                tag = "hit:${hit.id}"
                isFocusable = hit.enabled
                isEnabled = hit.enabled
                isClickable = hit.enabled
                alpha = if (hit.enabled) 1f else 0.5f
                contentDescription = listOfNotNull(hit.title, hit.synonym, hit.detail.ifBlank { null })
                    .joinToString(", ")
                accessibilityDelegate = object : AccessibilityDelegate() {
                    override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                        super.onInitializeAccessibilityNodeInfo(host, info)
                        info.className = Button::class.java.name
                    }
                }
                if (hit.enabled) {
                    setOnClickListener {
                        if (!disposed && boundEpoch == activeEpoch && currentQuery() == query) {
                            action(
                                "open",
                                mapOf("viewEpoch" to boundEpoch, "query" to query, "id" to hit.id),
                            )
                        }
                    }
                }
            }
            val col = LinearLayout(context).apply { orientation = VERTICAL }
            val titleText = if (hit.synonym.isNullOrBlank()) hit.title else "${hit.title} · ${hit.synonym}"
            col.addView(
                TextView(context).apply {
                    typeface = uiFont
                    text = titleText
                    textSize = 15f
                    setLineSpacing(dp(1).toFloat(), 1.12f)
                    setTextColor(current.fg)
                    gravity = Gravity.START
                },
                LayoutParams(MATCH_PARENT, WRAP_CONTENT),
            )
            if (hit.detail.isNotBlank()) {
                col.addView(
                    TextView(context).apply {
                        typeface = uiFont
                        text = hit.detail
                        textSize = 13f
                        setLineSpacing(dp(1).toFloat(), 1.08f)
                        setTextColor(current.muted)
                        gravity = Gravity.START
                        setPaddingRelative(0, dp(2), 0, 0)
                    },
                    LayoutParams(MATCH_PARENT, WRAP_CONTENT),
                )
            }
            row.addView(col, LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = dp(8) })
            if (hit.enabled) {
                val chevron = SearchGlyphView(context, SearchGlyphView.CHEVRON).apply {
                    tintColor = current.muted
                }
                row.addView(chevron, LayoutParams(dp(18), dp(18)))
            }
            card.addView(row, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        contentLayout.addView(
            card,
            LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                if (addBottomSpace) bottomMargin = dp(20)
            },
        )
    }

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

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        searchInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        renderBody()
    }

    fun dispose() {
        disposed = true
        pendingInitialFocus = false
        removeCallbacks(showKeyboardRunnable)
        searchInput.removeTextChangedListener(textWatcher)
        searchInput.onFocusChangeListener = null
        backButton.setOnClickListener(null)
        clearButton.setOnClickListener(null)
    }
}

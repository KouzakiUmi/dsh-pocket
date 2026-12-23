package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/** One selectable row inside a group of [NativeActionPanel]. */
internal data class NativeActionRow(
    val label: String,
    val hint: String? = null,
    val icon: Int? = null,
    val enabled: Boolean,
    val danger: Boolean,
    val longPress: Boolean = false,
    val selected: Boolean = false,
    val info: Boolean = false,
    val fraction: Double? = null,
    val meterColor: Int? = null,
)

/** One rounded card group of rows inside [NativeActionPanel]. */
internal data class NativeActionGroup(
    val title: String? = null,
    val rows: List<NativeActionRow>,
)

/** Parsed snapshot rendered by [NativeActionPanel]. Contains no session IDs or business actions. */
internal data class NativeActionPanelModel(
    val revision: Int,
    val fg: Int,
    val muted: Int,
    val accent: Int,
    val danger: Int,
    val card: Int,
    val divider: Int,
    val cardStyle: NativeCardStyle? = null,
    val title: String? = null,
    val detail: String? = null,
    val preview: String? = null,
    val busy: Boolean,
    val groups: List<NativeActionGroup>,
) {
    companion object {
        private fun parseColor(map: Map<*, *>, key: String): Int? = when (val value = map[key]) {
            is Int -> value
            is Long -> value.takeIf { it in 0L..0xFFFF_FFFFL }?.toInt()
            else -> null
        }

        private fun parseOptionalCodePoint(raw: Any?): Pair<Boolean, Int?> = when (raw) {
            null -> true to null
            is Int -> if (raw > 0 && Character.isValidCodePoint(raw)) true to raw else false to null
            is Long -> {
                if (raw in 1L..Character.MAX_CODE_POINT.toLong() && Character.isValidCodePoint(raw.toInt())) {
                    true to raw.toInt()
                } else {
                    false to null
                }
            }
            else -> false to null
        }

        private fun parseRow(entry: Any?): NativeActionRow? {
            val map = entry as? Map<*, *> ?: return null
            val label = (map["label"] as? String)?.takeIf { it.isNotBlank() } ?: return null
            val hint = when (val raw = map["hint"]) {
                null -> null
                is String -> raw.ifBlank { null }
                else -> return null
            }
            val (iconValid, icon) = parseOptionalCodePoint(map["icon"])
            if (!iconValid) return null
            val enabled = map["enabled"] as? Boolean ?: return null
            val danger = map["danger"] as? Boolean ?: return null
            val info = map["info"] == true
            if (info && enabled) return null
            val fraction = map["fraction"]?.let {
                if (!info) return null
                (it as? Number)?.toDouble()?.takeIf { value -> value in 0.0..1.0 } ?: return null
            }
            return NativeActionRow(
                label = label,
                hint = hint,
                icon = icon,
                enabled = enabled,
                longPress = map["longPress"] == true,
                selected = map["selected"] == true,
                info = info,
                fraction = fraction,
                meterColor = parseColor(map, "meterColor"),
                danger = danger,
            )
        }

        private fun parseGroup(entry: Any?): NativeActionGroup? {
            val map = entry as? Map<*, *> ?: return null
            val title = when (val raw = map["title"]) {
                null -> null
                is String -> raw.ifBlank { null }
                else -> return null
            }
            val rawRows = map["rows"] as? List<*> ?: return null
            val rows = ArrayList<NativeActionRow>(rawRows.size)
            for (rowEntry in rawRows) {
                rows.add(parseRow(rowEntry) ?: return null)
            }
            return NativeActionGroup(title = title, rows = rows)
        }

        fun parse(value: Any?): NativeActionPanelModel? {
            val map = value as? Map<*, *> ?: return null
            val revision = (map["revision"] as? Int)?.takeIf { it >= 1 } ?: return null
            val fg = parseColor(map, "fg") ?: return null
            val muted = parseColor(map, "muted") ?: return null
            val accent = parseColor(map, "accent") ?: return null
            val danger = parseColor(map, "danger") ?: return null
            val card = parseColor(map, "card") ?: return null
            val divider = parseColor(map, "divider") ?: return null
            val busy = map["busy"] as? Boolean ?: return null
            val title = when (val raw = map["title"]) {
                null -> null
                is String -> raw.ifBlank { null }
                else -> return null
            }
            val detail = when (val raw = map["detail"]) {
                null -> null
                is String -> raw.ifBlank { null }
                else -> return null
            }
            val preview = when (val raw = map["preview"]) {
                null -> null
                is String -> raw.ifBlank { null }
                else -> return null
            }
            val rawGroups = map["groups"] as? List<*> ?: return null
            val groups = ArrayList<NativeActionGroup>(rawGroups.size)
            for (groupEntry in rawGroups) {
                groups.add(parseGroup(groupEntry) ?: return null)
            }
            return NativeActionPanelModel(
                revision = revision,
                fg = fg,
                muted = muted,
                accent = accent,
                danger = danger,
                card = card,
                divider = divider,
                cardStyle = NativeCardStyle.from(map),
                title = title,
                detail = detail,
                preview = preview,
                busy = busy,
                groups = groups,
            )
        }
    }
}

/**
 * Android-native auto-sizing action sheet panel (`dsh/native/action_panel`).
 *
 * Displays an optional full-text title and warning/detail, an optional 3-line
 * preview block, and grouped action cards reusing [NativeCardStyle], theme
 * fonts, and `DshIcons`. When `busy` is true, only progress and explanation
 * copy are displayed and all row clicks are blocked. Emits `pick` or an opted-in `longPress` with
 * `{revision, group, index}` and automatically reports its natural height in dp.
 */
class NativeActionPanel(
    context: Context,
    private val action: (String, Map<String, Any>) -> Unit,
    private val height: (Double) -> Unit,
) : ScrollView(context) {

    private var model: NativeActionPanelModel? = null
    private var rendered = false
    private var activeRevision = 0
    private var uiFont: Typeface = Typeface.DEFAULT
    private var uiBoldFont: Typeface = Typeface.DEFAULT_BOLD
    private var iconFont: Typeface = Typeface.DEFAULT
    private var lastReportedHeightDp = -1.0
    private var disposed = false

    private val body = LinearLayout(context)
    private val rowViews = mutableListOf<View>()
    private val scalableText = mutableListOf<Pair<TextView, Float>>()

    private val reportRunnable = Runnable { measureAndReportHeight() }

    init {
        setBackgroundColor(Color.TRANSPARENT)
        isVerticalScrollBarEnabled = false
        isFillViewport = false
        overScrollMode = OVER_SCROLL_IF_CONTENT_SCROLLS

        body.orientation = LinearLayout.VERTICAL
        body.setPaddingRelative(dp(16), dp(4), dp(16), dp(16))
        addView(body, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    }

    fun render(
        data: Map<*, *>,
        font: Typeface = Typeface.DEFAULT,
        icons: Typeface = Typeface.DEFAULT,
    ) {
        if (disposed) return
        val next = NativeActionPanelModel.parse(data)
            ?: throw IllegalArgumentException("Invalid action panel model")
        if (rendered && next.revision < activeRevision) return

        val unchanged = rendered &&
            next == model &&
            font == uiFont &&
            icons == iconFont
        if (unchanged) return

        rendered = true
        activeRevision = next.revision
        model = next
        uiFont = font
        uiBoldFont = if (font == Typeface.DEFAULT) Typeface.DEFAULT_BOLD else Typeface.create(font, Typeface.BOLD)
        iconFont = icons

        rebuildContent(next)
        scheduleHeightReport()
    }

    fun dispose() {
        if (disposed) return
        disposed = true
        removeCallbacks(reportRunnable)
        clearRows()
        scalableText.clear()
        model = null
        removeAllViews()
    }

    private fun clearRows() {
        for (view in rowViews) {
            view.setOnClickListener(null)
            view.setOnLongClickListener(null)
        }
        rowViews.clear()
    }

    private fun rebuildContent(current: NativeActionPanelModel) {
        clearRows()
        scalableText.clear()
        body.removeAllViews()

        if (!current.title.isNullOrBlank()) {
            val titleView = TextView(context).apply {
                tag = "panel-title"
                text = current.title
                textSize = 17f
                typeface = uiBoldFont
                setTextColor(current.fg)
                gravity = Gravity.START
                setLineSpacing(dp(1).toFloat(), 1.15f)
                setPaddingRelative(dp(4), dp(4), dp(4), 0)
                accessibilityDelegate = headingDelegate()
            }
            scalableText.add(titleView to 17f)
            body.addView(
                titleView,
                LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                    bottomMargin = if (current.busy || !current.detail.isNullOrBlank() || !current.preview.isNullOrBlank()) dp(6) else dp(12)
                },
            )
        }

        if (current.busy) {
            val busyRow = LinearLayout(context).apply {
                tag = "panel-busy"
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPaddingRelative(dp(4), dp(10), dp(4), dp(12))
                accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
            }
            val spinner = ProgressBar(context, null, android.R.attr.progressBarStyleSmall).apply {
                tag = "panel-progress"
                isIndeterminate = true
                indeterminateTintList = ColorStateList.valueOf(current.accent)
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
            }
            busyRow.addView(spinner, LinearLayout.LayoutParams(dp(20), dp(20)))
            if (!current.detail.isNullOrBlank()) {
                val explanation = TextView(context).apply {
                    tag = "panel-detail"
                    text = current.detail
                    textSize = 14f
                    typeface = uiFont
                    setTextColor(current.muted)
                    gravity = Gravity.START
                    setLineSpacing(dp(1).toFloat(), 1.2f)
                }
                scalableText.add(explanation to 14f)
                busyRow.addView(
                    explanation,
                    LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginStart = dp(12) },
                )
            }
            body.addView(busyRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            return
        }

        if (!current.detail.isNullOrBlank()) {
            val detailView = TextView(context).apply {
                tag = "panel-detail"
                text = current.detail
                textSize = 13.5f
                typeface = uiFont
                setTextColor(current.muted)
                gravity = Gravity.START
                setLineSpacing(dp(1).toFloat(), 1.22f)
                setPaddingRelative(dp(4), 0, dp(4), 0)
            }
            scalableText.add(detailView to 13.5f)
            body.addView(
                detailView,
                LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                    bottomMargin = if (!current.preview.isNullOrBlank() || current.groups.isNotEmpty()) dp(12) else 0
                },
            )
        }

        if (!current.preview.isNullOrBlank()) {
            val previewBox = LinearLayout(context).apply {
                tag = "panel-preview-box"
                orientation = LinearLayout.VERTICAL
                setPaddingRelative(dp(14), dp(10), dp(14), dp(10))
                background = previewBackground(this, current)
            }
            val previewView = TextView(context).apply {
                tag = "panel-preview"
                text = current.preview
                textSize = 13f
                typeface = uiFont
                setTextColor(current.muted)
                gravity = Gravity.START
                maxLines = 3
                ellipsize = TextUtils.TruncateAt.END
                setLineSpacing(dp(1).toFloat(), 1.2f)
            }
            scalableText.add(previewView to 13f)
            previewBox.addView(previewView, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            body.addView(
                previewBox,
                LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                    bottomMargin = if (current.groups.isNotEmpty()) dp(12) else 0
                },
            )
        }

        val dividerH = max(1, (resources.displayMetrics.density * 0.5f).roundToInt())
        current.groups.forEachIndexed { groupIndex, group ->
            if (group.rows.isEmpty()) return@forEachIndexed

            if (!group.title.isNullOrBlank()) {
                val header = TextView(context).apply {
                    tag = "group-title:$groupIndex"
                    text = group.title
                    textSize = 12.5f
                    typeface = uiBoldFont
                    setTextColor(current.muted)
                    gravity = Gravity.START
                    setPaddingRelative(dp(12), if (groupIndex == 0) dp(2) else dp(4), dp(12), dp(6))
                    accessibilityDelegate = headingDelegate()
                }
                scalableText.add(header to 12.5f)
                body.addView(header, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            }

            val card = LinearLayout(context).apply {
                tag = "group-card:$groupIndex"
                orientation = LinearLayout.VERTICAL
                clipToOutline = true
                background = current.cardStyle?.drawable(this, current.card) ?: cardDrawable(current.card)
            }

            val hasLeadingIcon = group.rows.any { it.icon != null }
            val dividerStartDp = if (hasLeadingIcon) 50 else 16

            group.rows.forEachIndexed { rowIndex, row ->
                if (rowIndex > 0) {
                    val divider = View(context).apply {
                        setBackgroundColor(current.divider)
                        alpha = 0.45f
                    }
                    card.addView(
                        divider,
                        LinearLayout.LayoutParams(MATCH_PARENT, dividerH).apply {
                            marginStart = dp(dividerStartDp)
                        },
                    )
                }
                card.addView(
                    buildRow(current, groupIndex, rowIndex, row),
                    LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT),
                )
            }

            body.addView(
                card,
                LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                    if (groupIndex < current.groups.lastIndex) bottomMargin = dp(12)
                },
            )
        }
    }

    private fun buildRow(
        current: NativeActionPanelModel,
        groupIndex: Int,
        rowIndex: Int,
        row: NativeActionRow,
    ): LinearLayout {
        val boundRevision = current.revision
        val rowTint = if (row.danger) current.danger else current.fg
        val view = LinearLayout(context).apply {
            tag = "row:$groupIndex:$rowIndex"
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(52)
            setPaddingRelative(dp(16), dp(12), dp(16), dp(12))
            isEnabled = row.enabled || row.info
            isSelected = row.selected
            isClickable = row.enabled
            isFocusable = row.enabled
            alpha = if (row.enabled || row.info) 1f else 0.45f
            contentDescription = listOfNotNull(row.label, row.hint).joinToString(", ")
            accessibilityDelegate = object : AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.className = if (row.info) TextView::class.java.name else Button::class.java.name
                    info.isEnabled = host.isEnabled
                }
            }
            if (row.enabled) {
                setOnClickListener {
                    handlePick(boundRevision, groupIndex, rowIndex)
                }
                if (row.longPress) setOnLongClickListener {
                    handlePick(boundRevision, groupIndex, rowIndex, longPress = true)
                    true
                }
            }
        }
        rowViews.add(view)

        if (row.icon != null) {
            val iconView = TextView(context).apply {
                tag = "row-icon:$groupIndex:$rowIndex"
                text = String(Character.toChars(row.icon))
                textSize = 20f
                typeface = iconFont
                setTextColor(rowTint)
                gravity = Gravity.CENTER
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            scalableText.add(iconView to 20f)
            view.addView(
                iconView,
                LinearLayout.LayoutParams(dp(22), WRAP_CONTENT).apply { marginEnd = dp(12) },
            )
        }

        val textColumn = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        val labelView = TextView(context).apply {
            includeFontPadding = false
            tag = "row-label:$groupIndex:$rowIndex"
            text = row.label
            textSize = 15f
            typeface = uiFont
            setTextColor(rowTint)
            gravity = Gravity.START
            setLineSpacing(dp(1).toFloat(), 1.15f)
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        scalableText.add(labelView to 15f)
        textColumn.addView(labelView, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        if (!row.hint.isNullOrBlank()) {
            val hintView = TextView(context).apply {
                includeFontPadding = false
                tag = "row-hint:$groupIndex:$rowIndex"
                text = row.hint
                textSize = 12.5f
                typeface = uiFont
                setTextColor(current.muted)
                gravity = Gravity.START
                setLineSpacing(dp(1).toFloat(), 1.15f)
                setPaddingRelative(0, dp(2), 0, 0)
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            scalableText.add(hintView to 12.5f)
            textColumn.addView(hintView, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }

        row.fraction?.let { fraction ->
            val meter = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
                tag = "row-meter:$groupIndex:$rowIndex"
                isIndeterminate = false
                max = 10000
                progress = (fraction * max).roundToInt()
                progressTintList = ColorStateList.valueOf(row.meterColor ?: current.accent)
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            textColumn.addView(meter, LinearLayout.LayoutParams(MATCH_PARENT, dp(8)).apply { topMargin = dp(6) })
        }
        view.addView(textColumn, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        return view
    }

    private fun handlePick(boundRevision: Int, groupIndex: Int, rowIndex: Int, longPress: Boolean = false) {
        val current = model ?: return
        if (disposed || current.busy || activeRevision != boundRevision || current.revision != boundRevision) return
        val group = current.groups.getOrNull(groupIndex) ?: return
        val row = group.rows.getOrNull(rowIndex) ?: return
        if (!row.enabled || (longPress && !row.longPress)) return
        action(if (longPress) "longPress" else "pick", mapOf("revision" to boundRevision, "group" to groupIndex, "index" to rowIndex))
    }

    private fun headingDelegate(): AccessibilityDelegate = object : AccessibilityDelegate() {
        override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
            super.onInitializeAccessibilityNodeInfo(host, info)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                info.isHeading = true
            }
        }
    }

    private fun dp(value: Int): Int = (resources.displayMetrics.density * value).roundToInt()

    private fun cardDrawable(fill: Int): GradientDrawable = GradientDrawable().apply {
        cornerRadius = dp(18).toFloat()
        setColor(fill)
    }

    private fun previewBackground(view: View, current: NativeActionPanelModel) =
        current.cardStyle?.control(view, current.card) ?: GradientDrawable().apply {
            cornerRadius = dp(12).toFloat()
            setColor(current.card)
        }

    private fun scheduleHeightReport() {
        if (disposed) return
        removeCallbacks(reportRunnable)
        post(reportRunnable)
    }

    private fun measureAndReportHeight() {
        if (disposed || model == null || width <= 0) return
        body.measure(
            MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED),
        )
        val nextDp = body.measuredHeight / resources.displayMetrics.density.toDouble()
        if (nextDp > 0 && abs(nextDp - lastReportedHeightDp) >= 0.5) {
            lastReportedHeightDp = nextDp
            height(nextDp)
        }
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        measureAndReportHeight()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        for ((view, sp) in scalableText) {
            view.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        }
        lastReportedHeightDp = -1.0
        requestLayout()
        scheduleHeightReport()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(reportRunnable)
        super.onDetachedFromWindow()
    }
}

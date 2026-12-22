package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.Context
import android.content.res.Configuration
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.roundToInt

/** One file row displayed by [NativeChangeCard] (1–3 rows per card). */
internal data class NativeChangeRow(
    val name: String,
    val directory: String,
    val created: Boolean,
    val suffix: String? = null,
    val icon: Int,
    val semantics: String,
    val operation: String? = null,
    val added: Int,
    val removed: Int,
)

/** Parsed snapshot rendered by [NativeChangeCard]. */
internal data class NativeChangeCardModel(
    val revision: Int,
    val card: Int,
    val fg: Int,
    val muted: Int,
    val accent: Int,
    val success: Int,
    val danger: Int,
    val divider: Int,
    val cardStyle: NativeCardStyle? = null,
    val title: String,
    val icon: Int,
    val footer: String,
    val meta: String? = null,
    val footerSemantics: String,
    val footerIcon: Int,
    val added: Int? = null,
    val removed: Int? = null,
    val rows: List<NativeChangeRow>,
) {
    companion object {
        const val MIN_ROWS = 1
        const val MAX_ROWS = 3

        private fun parseColor(map: Map<*, *>, key: String): Int? = when (val value = map[key]) {
            is Int -> value
            is Long -> value.takeIf { it in 0L..0xFFFF_FFFFL }?.toInt()
            else -> null
        }

        private fun parseRequiredText(map: Map<*, *>, key: String): String? =
            (map[key] as? String)?.takeIf { it.isNotBlank() }

        private fun parseOptionalText(map: Map<*, *>, key: String): Pair<Boolean, String?> = when (val raw = map[key]) {
            null -> true to null
            is String -> true to raw.ifBlank { null }
            else -> false to null
        }

        private fun parseCodePoint(raw: Any?): Int? {
            val cp = when (raw) {
                is Int -> raw
                is Long -> raw.takeIf { it in 1L..Character.MAX_CODE_POINT.toLong() }?.toInt() ?: return null
                else -> return null
            }
            return cp.takeIf { it > 0 && Character.isValidCodePoint(it) }
        }

        private fun parseNonNegativeInt(raw: Any?): Int? = when (raw) {
            is Int -> raw.takeIf { it >= 0 }
            is Long -> raw.takeIf { it in 0L..Int.MAX_VALUE.toLong() }?.toInt()
            else -> null
        }

        private fun parseOptionalCount(map: Map<*, *>, key: String): Pair<Boolean, Int?> = when (val raw = map[key]) {
            null -> true to null
            else -> {
                val parsed = parseNonNegativeInt(raw)
                if (parsed != null) true to parsed else false to null
            }
        }

        private fun parseRow(entry: Any?): NativeChangeRow? {
            val map = entry as? Map<*, *> ?: return null
            val name = parseRequiredText(map, "name") ?: return null
            val directory = map["directory"] as? String ?: return null
            val created = map["created"] as? Boolean ?: return null
            val (suffixOk, suffix) = parseOptionalText(map, "suffix")
            if (!suffixOk) return null
            val icon = parseCodePoint(map["icon"]) ?: return null
            val semantics = parseRequiredText(map, "semantics") ?: return null
            val (opOk, operation) = parseOptionalText(map, "operation")
            if (!opOk) return null
            val added = parseNonNegativeInt(map["added"]) ?: return null
            val removed = parseNonNegativeInt(map["removed"]) ?: return null
            return NativeChangeRow(
                name = name,
                directory = directory,
                created = created,
                suffix = suffix,
                icon = icon,
                semantics = semantics,
                operation = operation,
                added = added,
                removed = removed,
            )
        }

        fun parse(value: Any?): NativeChangeCardModel? {
            val map = value as? Map<*, *> ?: return null
            val revision = (map["revision"] as? Int)?.takeIf { it >= 1 } ?: return null
            val card = parseColor(map, "card") ?: return null
            val fg = parseColor(map, "fg") ?: return null
            val muted = parseColor(map, "muted") ?: return null
            val accent = parseColor(map, "accent") ?: return null
            val success = parseColor(map, "success") ?: return null
            val danger = parseColor(map, "danger") ?: return null
            val divider = parseColor(map, "divider") ?: return null
            val title = parseRequiredText(map, "title") ?: return null
            val icon = parseCodePoint(map["icon"]) ?: return null
            val footer = parseRequiredText(map, "footer") ?: return null
            val (metaOk, meta) = parseOptionalText(map, "meta")
            if (!metaOk) return null
            val footerSemantics = parseRequiredText(map, "footerSemantics") ?: return null
            val footerIcon = parseCodePoint(map["footerIcon"]) ?: return null
            val (addedOk, added) = parseOptionalCount(map, "added")
            val (removedOk, removed) = parseOptionalCount(map, "removed")
            if (!addedOk || !removedOk) return null
            val rawRows = map["rows"] as? List<*> ?: return null
            if (rawRows.size !in MIN_ROWS..MAX_ROWS) return null
            val rows = ArrayList<NativeChangeRow>(rawRows.size)
            for (entry in rawRows) {
                rows.add(parseRow(entry) ?: return null)
            }
            return NativeChangeCardModel(
                revision = revision,
                card = card,
                fg = fg,
                muted = muted,
                accent = accent,
                success = success,
                danger = danger,
                divider = divider,
                cardStyle = NativeCardStyle.from(map),
                title = title,
                icon = icon,
                footer = footer,
                meta = meta,
                footerSemantics = footerSemantics,
                footerIcon = footerIcon,
                added = added,
                removed = removed,
                rows = rows,
            )
        }
    }
}

/**
 * Android-native turn-summary change card (`change_card.dart` parity).
 *
 * Non-scrolling vertical [LinearLayout] reusing [NativeCardStyle], theme fonts,
 * and `DshIcons`. Renders the header (16dp top), 1–3 file rows (40dp min height,
 * no rules between rows), and the 44dp footer action. Emits `open {revision, index}`
 * on row tap, `copy {revision, index}` on row long press, and `open {revision, index: 0}`
 * on footer tap. Reports its natural height in dp whenever layout or content changes.
 */
class NativeChangeCard(
    context: Context,
    private val action: (String, Map<String, Any>) -> Unit,
    private val height: (Double) -> Unit,
) : LinearLayout(context) {

    private var model: NativeChangeCardModel? = null
    private var rendered = false
    private var activeRevision = 0
    private var uiFont: Typeface = Typeface.DEFAULT
    private var uiBoldFont: Typeface = Typeface.DEFAULT_BOLD
    private var iconFont: Typeface = Typeface.DEFAULT
    private var lastReportedHeightDp = -1.0
    private var disposed = false

    private val content = LinearLayout(context)
    private val interactiveViews = mutableListOf<View>()
    private val trailingLabels = mutableListOf<TextView>()
    private val reportRunnable = Runnable { measureAndReportHeight() }

    init {
        orientation = VERTICAL
        clipToOutline = true
        content.orientation = VERTICAL
        addView(content, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    }

    fun render(
        data: Map<*, *>,
        font: Typeface = Typeface.DEFAULT,
        icons: Typeface = Typeface.DEFAULT,
    ) {
        if (disposed) return
        val next = NativeChangeCardModel.parse(data)
            ?: throw IllegalArgumentException("Invalid change card model")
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

        background = next.cardStyle?.drawable(this, next.card) ?: cardDrawable(next.card)
        rebuildContent(next)
        scheduleHeightReport()
    }

    fun dispose() {
        if (disposed) return
        disposed = true
        removeCallbacks(reportRunnable)
        clearInteractiveViews()
        trailingLabels.clear()
        model = null
        removeAllViews()
    }

    private fun clearInteractiveViews() {
        for (view in interactiveViews) {
            view.setOnClickListener(null)
            view.setOnLongClickListener(null)
        }
        interactiveViews.clear()
    }

    private fun rebuildContent(current: NativeChangeCardModel) {
        clearInteractiveViews()
        trailingLabels.clear()
        content.removeAllViews()

        val largeOrNarrow = isLargeOrNarrow()

        // Header row: 16dp top/sides, 8dp bottom, matching ChatCard.
        val header = LinearLayout(context).apply {
            tag = "change-header"
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPaddingRelative(dp(INSET_DP), dp(INSET_DP), dp(INSET_DP), dp(8))
        }
        val headerIcon = glyphText(current.icon, 20f, current.muted, "change-header-icon")
        header.addView(headerIcon, LayoutParams(dp(20), WRAP_CONTENT))

        val titleView = TextView(context).apply {
            tag = "change-title"
            text = current.title
            textSize = 14f
            typeface = uiBoldFont
            setTextColor(current.fg)
            gravity = Gravity.START
            maxLines = if (largeOrNarrow) 2 else 1
            ellipsize = TextUtils.TruncateAt.END
            setLineSpacing(dp(1).toFloat(), 1.15f)
        }
        header.addView(
            titleView,
            LayoutParams(0, WRAP_CONTENT, 1f).apply { marginStart = dp(8) },
        )

        if (current.added != null && current.removed != null) {
            val summary = TextView(context).apply {
                tag = "change-summary"
                ellipsize = TextUtils.TruncateAt.END
                text = formatDiffCounts(current.added, current.removed, current.success, current.danger)
                textSize = 12f
                typeface = Typeface.MONOSPACE
                fontFeatureSettings = "tnum"
                maxLines = 1
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            trailingLabels.add(summary)
            header.addView(
                summary,
                LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(8) },
            )
        }
        content.addView(header, LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        // 1–3 file rows, 40dp min height, no rules between rows.
        current.rows.forEachIndexed { index, row ->
            content.addView(buildRow(current, index, row, largeOrNarrow), LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }

        // Footer row: 44dp min height, matching ChatCardFooter.
        content.addView(buildFooter(current, largeOrNarrow), LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    }

    private fun buildRow(
        current: NativeChangeCardModel,
        index: Int,
        row: NativeChangeRow,
        largeOrNarrow: Boolean,
    ): LinearLayout {
        val boundRevision = current.revision
        val view = LinearLayout(context).apply {
            tag = "change-row:$index"
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(40)
            setPaddingRelative(dp(INSET_DP), dp(6), dp(INSET_DP), dp(6))
            isClickable = true
            isLongClickable = true
            isFocusable = true
            contentDescription = row.semantics
            accessibilityDelegate = buttonDelegate()
            setOnClickListener {
                dispatch("open", boundRevision, index)
            }
            setOnLongClickListener {
                dispatch("copy", boundRevision, index)
            }
        }
        interactiveViews.add(view)

        val rowIconTint = if (row.created) current.success else current.muted
        val iconView = glyphText(row.icon, 20f, rowIconTint, "change-row-icon:$index")
        view.addView(iconView, LayoutParams(dp(20), WRAP_CONTENT))

        val pathView = TextView(context).apply {
            tag = "change-row-name:$index"
            text = formatFileLabel(row, current)
            textSize = 14f
            typeface = uiFont
            setTextColor(current.fg)
            gravity = Gravity.START
            maxLines = if (largeOrNarrow) 2 else 1
            ellipsize = TextUtils.TruncateAt.END
            setLineSpacing(dp(1).toFloat(), 1.15f)
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        view.addView(
            pathView,
            LayoutParams(0, WRAP_CONTENT, 1f).apply { marginStart = dp(8) },
        )

        val trailing = TextView(context).apply {
            tag = "change-row-stat:$index"
            ellipsize = TextUtils.TruncateAt.END
            maxLines = 1
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            if (!row.operation.isNullOrBlank()) {
                text = row.operation
                textSize = 11.5f
                typeface = uiFont
                setTextColor(current.muted)
            } else {
                text = formatDiffCounts(row.added, row.removed, current.success, current.danger)
                textSize = 12f
                typeface = Typeface.MONOSPACE
                fontFeatureSettings = "tnum"
            }
        }
        trailingLabels.add(trailing)
        view.addView(
            trailing,
            LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(8) },
        )

        return view
    }

    private fun buildFooter(
        current: NativeChangeCardModel,
        largeOrNarrow: Boolean,
    ): LinearLayout {
        val boundRevision = current.revision
        val footer = LinearLayout(context).apply {
            tag = "change-footer"
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(44)
            setPaddingRelative(dp(INSET_DP), dp(4), dp(INSET_DP - 4), dp(4))
            isClickable = true
            isFocusable = true
            contentDescription = current.footerSemantics
            accessibilityDelegate = buttonDelegate()
            setOnClickListener {
                dispatch("open", boundRevision, 0)
            }
        }
        interactiveViews.add(footer)

        val label = TextView(context).apply {
            tag = "change-footer-label"
            text = current.footer
            textSize = 14f
            typeface = uiBoldFont
            setTextColor(current.accent)
            gravity = Gravity.START
            maxLines = if (largeOrNarrow) 2 else 1
            ellipsize = TextUtils.TruncateAt.END
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        footer.addView(label, LayoutParams(0, WRAP_CONTENT, 1f))

        if (!current.meta.isNullOrBlank()) {
            val meta = TextView(context).apply {
                tag = "change-footer-meta"
                text = current.meta
                textSize = 12f
                typeface = uiFont
                setTextColor(current.muted)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            trailingLabels.add(meta)
            footer.addView(
                meta,
                LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                    marginStart = dp(8)
                    marginEnd = dp(4)
                },
            )
        }

        val arrow = glyphText(current.footerIcon, 20f, current.muted, "change-footer-icon").apply {
            scaleX = if (this@NativeChangeCard.layoutDirection == LAYOUT_DIRECTION_RTL) -1f else 1f
        }
        footer.addView(arrow, LayoutParams(dp(20), WRAP_CONTENT))
        return footer
    }

    private fun glyphText(codePoint: Int, sizeDp: Float, color: Int, viewTag: String): TextView = TextView(context).apply {
        tag = viewTag
        text = String(Character.toChars(codePoint))
        setTextSize(TypedValue.COMPLEX_UNIT_DIP, sizeDp)
        includeFontPadding = false
        typeface = iconFont
        setTextColor(color)
        gravity = Gravity.CENTER
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    private fun formatFileLabel(row: NativeChangeRow, current: NativeChangeCardModel): CharSequence {
        val showSuffix = row.created && !row.suffix.isNullOrBlank()
        if (!showSuffix && row.directory.isEmpty()) return row.name

        val builder = SpannableStringBuilder(row.name)
        if (showSuffix) {
            val start = builder.length
            builder.append(row.suffix)
            val end = builder.length
            builder.setSpan(ForegroundColorSpan(current.success), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            builder.setSpan(RelativeSizeSpan(0.82f), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        if (row.directory.isNotEmpty()) {
            val start = builder.length
            builder.append("  ").append(row.directory)
            val end = builder.length
            builder.setSpan(TypefaceSpan("monospace"), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            builder.setSpan(RelativeSizeSpan(0.82f), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            builder.setSpan(ForegroundColorSpan(current.muted), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return builder
    }

    private fun formatDiffCounts(added: Int, removed: Int, success: Int, danger: Int): CharSequence {
        val builder = SpannableStringBuilder()
        if (added > 0 || removed == 0) {
            val start = builder.length
            builder.append("+$added")
            val end = builder.length
            builder.setSpan(ForegroundColorSpan(success), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            builder.setSpan(StyleSpan(Typeface.BOLD), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        if (removed > 0) {
            if (added > 0) builder.append(' ')
            val start = builder.length
            builder.append("\u2212$removed")
            val end = builder.length
            builder.setSpan(ForegroundColorSpan(danger), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            builder.setSpan(StyleSpan(Typeface.BOLD), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return builder
    }

    private fun dispatch(method: String, boundRevision: Int, index: Int): Boolean {
        val current = model ?: return false
        if (disposed || activeRevision != boundRevision || current.revision != boundRevision) return false
        if (index !in current.rows.indices) return false
        action(method, mapOf("revision" to boundRevision, "index" to index))
        return true
    }

    private fun buttonDelegate(): AccessibilityDelegate = object : AccessibilityDelegate() {
        override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
            super.onInitializeAccessibilityNodeInfo(host, info)
            info.className = Button::class.java.name
        }
    }

    private fun isLargeOrNarrow(): Boolean =
        resources.configuration.fontScale > 1.35f || resources.configuration.screenWidthDp in 1..340

    private fun dp(value: Int): Int = (resources.displayMetrics.density * value).roundToInt()

    private fun cardDrawable(fill: Int): GradientDrawable = GradientDrawable().apply {
        cornerRadius = dp(20).toFloat()
        setColor(fill)
    }

    private fun scheduleHeightReport() {
        if (disposed) return
        removeCallbacks(reportRunnable)
        post(reportRunnable)
    }

    private fun measureAndReportHeight() {
        if (disposed || model == null || width <= 0) return
        content.measure(
            MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED),
        )
        val nextDp = content.measuredHeight / resources.displayMetrics.density.toDouble()
        if (nextDp > 0 && abs(nextDp - lastReportedHeightDp) >= 0.5) {
            lastReportedHeightDp = nextDp
            height(nextDp)
        }
    }

    // A chat pane can be much narrower than the screen. Protect the name
    // column even with a large system font and long change counts.
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        if (width > 0) {
            val limit = ((width - dp(68)).coerceAtLeast(0) * 0.48f).roundToInt()
            for (label in trailingLabels) {
                if (label.maxWidth != limit) label.maxWidth = limit
            }
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        measureAndReportHeight()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        model?.let(::rebuildContent)
        lastReportedHeightDp = -1.0
        requestLayout()
        scheduleHeightReport()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(reportRunnable)
        super.onDetachedFromWindow()
    }

    private companion object {
        const val INSET_DP = 16
    }
}

package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.text.Selection
import android.text.Spannable
import android.text.SpannableString
import android.text.Spanned
import android.text.TextUtils
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import android.text.style.UnderlineSpan
import android.util.TypedValue
import android.view.ActionMode
import android.view.Gravity
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** One UTF-16 styled span rendered inside [NativeMessageSelection]. Spans may overlap. */
internal data class MessageSelectionSpan(
    val start: Int,
    val end: Int,
    val color: Int? = null,
    val bg: Int? = null,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val mono: Boolean = false,
    val strike: Boolean = false,
    val underline: Boolean = false,
    val scale: Double? = null,
)

/** Validated payload rendered by [NativeMessageSelection]. */
internal data class MessageSelectionModel(
    val revision: Int,
    val title: String,
    val closeLabel: String,
    val copyAllLabel: String,
    val text: String,
    val closeIcon: Int,
    val size: Double,
    val fg: Int,
    val muted: Int,
    val accent: Int,
    val card: Int,
    val cardStyle: NativeCardStyle? = null,
    val quoteLabel: String? = null,
    val spans: List<MessageSelectionSpan> = emptyList(),
) {
    companion object {
        private fun parseColor(raw: Any?): Int? = when (raw) {
            is Int -> raw
            is Long -> raw.takeIf { it in 0L..0xFFFF_FFFFL }?.toInt()
            else -> null
        }

        private fun parseOptionalColor(map: Map<*, *>, key: String): Pair<Boolean, Int?> = when (val raw = map[key]) {
            null -> true to null
            else -> parseColor(raw)?.let { true to it } ?: (false to null)
        }

        private fun parseRequiredText(map: Map<*, *>, key: String): String? =
            (map[key] as? String)?.takeIf { it.isNotBlank() }

        private fun parseOptionalText(map: Map<*, *>, key: String): Pair<Boolean, String?> = when (val raw = map[key]) {
            null -> true to null
            is String -> true to raw.ifBlank { null }
            else -> false to null
        }

        private fun parseOptionalBool(map: Map<*, *>, key: String): Pair<Boolean, Boolean> = when (val raw = map[key]) {
            null -> true to false
            is Boolean -> true to raw
            else -> false to false
        }

        private fun parseCodePoint(raw: Any?): Int? {
            val cp = when (raw) {
                is Int -> raw
                is Long -> raw.takeIf { it in 1L..Character.MAX_CODE_POINT.toLong() }?.toInt() ?: return null
                else -> return null
            }
            return cp.takeIf { it > 0 && Character.isValidCodePoint(it) }
        }

        private fun parseSpan(entry: Any?, textLength: Int): MessageSelectionSpan? {
            val map = entry as? Map<*, *> ?: return null
            val start = map["start"] as? Int ?: return null
            val end = map["end"] as? Int ?: return null
            if (start < 0 || end <= start || end > textLength) return null
            val (colorOk, color) = parseOptionalColor(map, "color")
            val (bgOk, bg) = parseOptionalColor(map, "bg")
            val (boldOk, bold) = parseOptionalBool(map, "bold")
            val (italicOk, italic) = parseOptionalBool(map, "italic")
            val (monoOk, mono) = parseOptionalBool(map, "mono")
            val (strikeOk, strike) = parseOptionalBool(map, "strike")
            val (underlineOk, underline) = parseOptionalBool(map, "underline")
            if (!colorOk || !bgOk || !boldOk || !italicOk || !monoOk || !strikeOk || !underlineOk) return null
            val scale = when (val raw = map["scale"]) {
                null -> null
                is Number -> raw.toDouble().takeIf { it.isFinite() && it > 0.0 } ?: return null
                else -> return null
            }
            return MessageSelectionSpan(
                start = start,
                end = end,
                color = color,
                bg = bg,
                bold = bold,
                italic = italic,
                mono = mono,
                strike = strike,
                underline = underline,
                scale = scale,
            )
        }

        fun parse(value: Any?): MessageSelectionModel? {
            val map = value as? Map<*, *> ?: return null
            val revision = (map["revision"] as? Int)?.takeIf { it >= 1 } ?: return null
            val title = parseRequiredText(map, "title") ?: return null
            val closeLabel = parseRequiredText(map, "closeLabel") ?: return null
            val copyAllLabel = parseRequiredText(map, "copyAllLabel") ?: return null
            val text = map["text"] as? String ?: return null
            val closeIcon = parseCodePoint(map["closeIcon"]) ?: return null
            val size = (map["size"] as? Number)?.toDouble()?.takeIf { it.isFinite() && it > 0.0 } ?: return null
            val fg = parseColor(map["fg"]) ?: return null
            val muted = parseColor(map["muted"]) ?: return null
            val accent = parseColor(map["accent"]) ?: return null
            val card = parseColor(map["card"]) ?: return null
            val (quoteOk, quoteLabel) = parseOptionalText(map, "quoteLabel")
            if (!quoteOk) return null
            val spans = when (val rawSpans = map["spans"]) {
                null -> emptyList()
                is List<*> -> {
                    val out = ArrayList<MessageSelectionSpan>(rawSpans.size)
                    for (s in rawSpans) out.add(parseSpan(s, text.length) ?: return null)
                    out
                }
                else -> return null
            }
            return MessageSelectionModel(
                revision = revision,
                title = title,
                closeLabel = closeLabel,
                copyAllLabel = copyAllLabel,
                text = text,
                closeIcon = closeIcon,
                size = size,
                fg = fg,
                muted = muted,
                accent = accent,
                card = card,
                cardStyle = NativeCardStyle.from(map),
                quoteLabel = quoteLabel,
                spans = spans,
            )
        }
    }
}

/**
 * Android-native full-height message text selection sheet (`message_menu.dart` parity).
 *
 * Keeps a transparent root with a fixed top header (title, Copy All, Close) and a
 * scrolling body containing a single freely-selectable [TextView] spanning all
 * formatted paragraphs. Supports overlapping UTF-16 spans, system Copy / Select All,
 * and an optional Quote action in the selection toolbar when non-whitespace text is
 * selected. Emits only `close {revision}`, `copyAll {revision}`, and
 * `quote {revision, start, end}`.
 */
class NativeMessageSelection(
    context: Context,
    private val action: (String, Map<String, Any>) -> Unit,
) : LinearLayout(context) {

    private var model: MessageSelectionModel? = null
    private var rendered = false
    private var activeRevision = 0
    private var headerBoundRevision = 0
    private var uiFont: Typeface = Typeface.DEFAULT
    private var uiBoldFont: Typeface = Typeface.DEFAULT_BOLD
    private var iconFont: Typeface = Typeface.DEFAULT
    private var lastContentKey: ContentKey? = null
    private var disposed = false

    private val titleView: TextView
    private val copyAllButton: TextView
    private val closeButton: TextView
    internal val scrollView: ScrollView
    internal val bodyText: TextView

    private val selectionActionCallback = object : ActionMode.Callback {
        override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
            syncQuoteMenuItem(menu)
            return true
        }

        override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean {
            return syncQuoteMenuItem(menu)
        }

        override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
            if (item.itemId != QUOTE_MENU_ID) return false
            val current = model ?: return true
            val range = validQuoteSelectionRange(current.text) ?: return true
            if (!disposed && activeRevision == current.revision && !current.quoteLabel.isNullOrBlank()) {
                action(
                    "quote",
                    mapOf(
                        "revision" to current.revision,
                        "start" to range.first,
                        "end" to range.second,
                    ),
                )
            }
            mode.finish()
            return true
        }

        override fun onDestroyActionMode(mode: ActionMode) = Unit
    }

    init {
        orientation = VERTICAL
        setBackgroundColor(Color.TRANSPARENT)
        layoutParams = LayoutParams(MATCH_PARENT, MATCH_PARENT)

        val header = LinearLayout(context).apply {
            tag = "selection-header"
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(52)
            setPaddingRelative(dp(20), dp(6), dp(12), dp(8))
        }

        titleView = TextView(context).apply {
            tag = "selection-title"
            textSize = 18f
            gravity = Gravity.START
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            accessibilityDelegate = headingDelegate()
        }
        header.addView(
            titleView,
            LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = dp(8) },
        )

        copyAllButton = TextView(context).apply {
            tag = "selection-copy-all"
            textSize = 14f
            gravity = Gravity.CENTER
            minimumHeight = dp(44)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setPaddingRelative(dp(12), dp(8), dp(12), dp(8))
            isClickable = true
            isFocusable = true
            accessibilityDelegate = buttonDelegate()
            setOnClickListener {
                dispatchHeader("copyAll", headerBoundRevision)
            }
        }
        header.addView(copyAllButton, LayoutParams(WRAP_CONTENT, WRAP_CONTENT))

        closeButton = TextView(context).apply {
            tag = "selection-close"
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 20f)
            gravity = Gravity.CENTER
            minimumWidth = dp(44)
            minimumHeight = dp(44)
            isClickable = true
            isFocusable = true
            accessibilityDelegate = buttonDelegate()
            setOnClickListener {
                dispatchHeader("close", headerBoundRevision)
            }
        }
        header.addView(
            closeButton,
            LayoutParams(dp(44), dp(44)).apply { marginStart = dp(4) },
        )

        addView(header, LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        scrollView = ScrollView(context).apply {
            tag = "selection-scroll"
            isVerticalScrollBarEnabled = true
            isFillViewport = false
            overScrollMode = OVER_SCROLL_IF_CONTENT_SCROLLS
        }

        bodyText = TextView(context).apply {
            tag = "selection-body"
            gravity = Gravity.START
            setTextIsSelectable(true)
            setPaddingRelative(dp(24), dp(4), dp(24), dp(32))
            setLineSpacing(dp(2).toFloat(), 1.35f)
            customSelectionActionModeCallback = selectionActionCallback
        }
        scrollView.addView(bodyText, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        addView(scrollView, LayoutParams(MATCH_PARENT, 0, 1f))
    }

    fun render(
        data: Map<*, *>,
        font: Typeface = Typeface.DEFAULT,
        icons: Typeface = Typeface.DEFAULT,
    ) {
        if (disposed) return
        val next = MessageSelectionModel.parse(data)
            ?: throw IllegalArgumentException("Invalid message selection model")
        if (rendered && next.revision < activeRevision) return

        val unchanged = rendered &&
            next == model &&
            font == uiFont &&
            icons == iconFont
        if (unchanged) return

        rendered = true
        activeRevision = next.revision
        headerBoundRevision = next.revision
        model = next
        uiFont = font
        uiBoldFont = if (font == Typeface.DEFAULT) Typeface.DEFAULT_BOLD else Typeface.create(font, Typeface.BOLD)
        iconFont = icons

        titleView.text = next.title
        titleView.typeface = uiBoldFont
        titleView.setTextColor(next.fg)

        copyAllButton.text = next.copyAllLabel
        copyAllButton.contentDescription = next.copyAllLabel
        copyAllButton.typeface = uiBoldFont
        copyAllButton.setTextColor(next.accent)
        copyAllButton.background = next.cardStyle?.control(copyAllButton, Color.TRANSPARENT)

        closeButton.text = String(Character.toChars(next.closeIcon))
        closeButton.contentDescription = next.closeLabel
        closeButton.typeface = iconFont
        closeButton.setTextColor(next.muted)

        bodyText.highlightColor = withAlpha(next.accent, 0x44)
        bodyText.setTextColor(next.fg)

        val contentKey = ContentKey(
            text = next.text,
            size = next.size,
            spans = next.spans,
            fontIdentity = System.identityHashCode(uiFont),
        )
        // Preserve active selection handles and scroll position when content is unchanged.
        if (lastContentKey != contentKey) {
            lastContentKey = contentKey
            val styled = buildSpannable(next.text, next.spans)
            bodyText.typeface = uiFont
            bodyText.setTextSize(TypedValue.COMPLEX_UNIT_SP, next.size.toFloat())
            bodyText.setText(styled, TextView.BufferType.SPANNABLE)
        }
    }

    fun dispose() {
        if (disposed) return
        disposed = true
        copyAllButton.setOnClickListener(null)
        closeButton.setOnClickListener(null)
        bodyText.customSelectionActionModeCallback = null
        (bodyText.text as? Spannable)?.let { Selection.removeSelection(it) }
        model = null
        lastContentKey = null
        removeAllViews()
    }

    private fun buildSpannable(text: String, spans: List<MessageSelectionSpan>): CharSequence {
        if (spans.isEmpty() || text.isEmpty()) return text
        val out = SpannableString(text)
        for (span in spans) {
            if (span.start < 0 || span.end <= span.start || span.end > text.length) continue
            if (span.color != null) {
                out.setSpan(ForegroundColorSpan(span.color), span.start, span.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            if (span.bg != null) {
                out.setSpan(BackgroundColorSpan(span.bg), span.start, span.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            val style = when {
                span.bold && span.italic -> Typeface.BOLD_ITALIC
                span.bold -> Typeface.BOLD
                span.italic -> Typeface.ITALIC
                else -> Typeface.NORMAL
            }
            if (style != Typeface.NORMAL) {
                out.setSpan(StyleSpan(style), span.start, span.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            if (span.mono) {
                out.setSpan(TypefaceSpan("monospace"), span.start, span.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            if (span.strike) {
                out.setSpan(StrikethroughSpan(), span.start, span.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            if (span.underline) {
                out.setSpan(UnderlineSpan(), span.start, span.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            if (span.scale != null) {
                out.setSpan(RelativeSizeSpan(span.scale.toFloat()), span.start, span.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        return out
    }

    private fun validQuoteSelectionRange(text: String): Pair<Int, Int>? {
        val rawStart = bodyText.selectionStart
        val rawEnd = bodyText.selectionEnd
        if (rawStart < 0 || rawEnd < 0) return null
        val start = min(rawStart, rawEnd)
        val end = max(rawStart, rawEnd)
        if (start < 0 || end <= start || end > text.length) return null
        if (text[start].isLowSurrogate() || (end < text.length && text[end].isLowSurrogate())) return null
        if (text.substring(start, end).isBlank()) return null
        return start to end
    }

    private fun syncQuoteMenuItem(menu: Menu): Boolean {
        val current = model
        val label = current?.quoteLabel
        val valid = !disposed && current != null && !label.isNullOrBlank() && validQuoteSelectionRange(current.text) != null
        val existing = menu.findItem(QUOTE_MENU_ID)
        if (valid) {
            if (existing == null) {
                menu.add(Menu.NONE, QUOTE_MENU_ID, QUOTE_MENU_ORDER, label)
            } else {
                existing.title = label
                existing.isVisible = true
                existing.isEnabled = true
            }
            return true
        }
        if (existing != null) {
            menu.removeItem(QUOTE_MENU_ID)
            return true
        }
        return false
    }

    private fun dispatchHeader(method: String, boundRevision: Int) {
        val current = model ?: return
        if (disposed || activeRevision != boundRevision || current.revision != boundRevision) return
        action(method, mapOf("revision" to boundRevision))
    }

    private fun buttonDelegate(): AccessibilityDelegate = object : AccessibilityDelegate() {
        override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
            super.onInitializeAccessibilityNodeInfo(host, info)
            info.className = Button::class.java.name
        }
    }

    private fun headingDelegate(): AccessibilityDelegate = object : AccessibilityDelegate() {
        override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
            super.onInitializeAccessibilityNodeInfo(host, info)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                info.isHeading = true
            }
        }
    }

    private fun withAlpha(color: Int, alpha: Int): Int =
        (color and 0x00FFFFFF) or (alpha.coerceIn(0, 255) shl 24)

    private fun dp(value: Int): Int = (resources.displayMetrics.density * value).roundToInt()

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        model?.let { current ->
            bodyText.setTextSize(TypedValue.COMPLEX_UNIT_SP, current.size.toFloat())
        }
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
        copyAllButton.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        requestLayout()
    }

    private data class ContentKey(
        val text: String,
        val size: Double,
        val spans: List<MessageSelectionSpan>,
        val fontIdentity: Int,
    )

    internal companion object {
        const val QUOTE_MENU_ID = Menu.FIRST + 100
        private const val QUOTE_MENU_ORDER = Menu.FIRST + 1
    }
}

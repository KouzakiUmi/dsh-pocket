package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.max
import kotlin.math.roundToInt

/** One key-value row in a `facts` section of [NativeStepDetailPage]. */
internal data class StepFactRow(
    val label: String,
    val value: String,
    val color: Int? = null,
    val mono: Boolean = false,
)

/** One tappable tool-call row in a `calls` section of [NativeStepDetailPage]. */
internal data class StepCallRow(
    val label: String,
    val detail: String,
    val time: String,
    val mono: Boolean,
    val icon: Int,
    val iconBg: Int,
    val iconFg: Int,
)

/** One UTF-16 highlight span applied to a `text` section (syntax highlighting or diff). */
internal data class StepTextSpan(
    val start: Int,
    val end: Int,
    val color: Int,
    val bg: Int? = null,
    val bold: Boolean = false,
    val italic: Boolean = false,
)

/** Sealed section model matching `facts`, `calls`, and `text` in [NativeStepDetailPage]. */
internal sealed class StepDetailSection {
    abstract val title: String?

    data class Facts(
        override val title: String?,
        val rows: List<StepFactRow>,
    ) : StepDetailSection()

    data class Calls(
        override val title: String?,
        val rows: List<StepCallRow>,
    ) : StepDetailSection()

    data class Text(
        override val title: String?,
        val text: String,
        val prose: Boolean,
        val ansi: Boolean,
        val color: Int? = null,
        val copyLabel: String? = null,
        val openLabel: String? = null,
        val spans: List<StepTextSpan> = emptyList(),
    ) : StepDetailSection()
}

/** Validated payload rendered by [NativeStepDetailPage]. */
internal data class StepDetailModel(
    val revision: Int,
    val title: String,
    val backLabel: String,
    val backIcon: Int,
    val copyIcon: Int,
    val nextIcon: Int,
    val fg: Int,
    val muted: Int,
    val accent: Int,
    val card: Int,
    val divider: Int,
    val wellBg: Int,
    val wellFg: Int,
    val wellBorder: Int,
    val ansi16: IntArray,
    val cardStyle: NativeCardStyle? = null,
    val subtitle: String? = null,
    val subtitleMono: Boolean = false,
    val missing: String? = null,
    val sections: List<StepDetailSection>,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is StepDetailModel) return false
        return revision == other.revision &&
            title == other.title &&
            backLabel == other.backLabel &&
            backIcon == other.backIcon &&
            copyIcon == other.copyIcon &&
            nextIcon == other.nextIcon &&
            fg == other.fg &&
            muted == other.muted &&
            accent == other.accent &&
            card == other.card &&
            divider == other.divider &&
            wellBg == other.wellBg &&
            wellFg == other.wellFg &&
            wellBorder == other.wellBorder &&
            ansi16.contentEquals(other.ansi16) &&
            cardStyle == other.cardStyle &&
            subtitle == other.subtitle &&
            subtitleMono == other.subtitleMono &&
            missing == other.missing &&
            sections == other.sections
    }

    override fun hashCode(): Int {
        var result = revision
        result = 31 * result + title.hashCode()
        result = 31 * result + ansi16.contentHashCode()
        result = 31 * result + (cardStyle?.hashCode() ?: 0)
        result = 31 * result + sections.hashCode()
        return result
    }

    companion object {
        private fun parseColor(raw: Any?): Int? = when (raw) {
            is Int -> raw
            is Long -> raw.takeIf { it in 0L..0xFFFF_FFFFL }?.toInt()
            else -> null
        }

        private fun parseRequiredColor(map: Map<*, *>, key: String): Int? = parseColor(map[key])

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

        private fun parseCodePoint(raw: Any?): Int? {
            val cp = when (raw) {
                is Int -> raw
                is Long -> raw.takeIf { it in 1L..Character.MAX_CODE_POINT.toLong() }?.toInt() ?: return null
                else -> return null
            }
            return cp.takeIf { it > 0 && Character.isValidCodePoint(it) }
        }

        private fun parseAnsi16(raw: Any?): IntArray? {
            val list = raw as? List<*> ?: return null
            if (list.size != 16) return null
            val out = IntArray(16)
            for (i in 0 until 16) {
                out[i] = parseColor(list[i]) ?: return null
            }
            return out
        }

        private fun parseFactRow(entry: Any?): StepFactRow? {
            val map = entry as? Map<*, *> ?: return null
            val label = map["label"] as? String ?: return null
            val value = map["value"] as? String ?: return null
            val (colorOk, color) = parseOptionalColor(map, "color")
            if (!colorOk) return null
            val mono = when (val raw = map["mono"]) {
                null -> false
                is Boolean -> raw
                else -> return null
            }
            return StepFactRow(label = label, value = value, color = color, mono = mono)
        }

        private fun parseCallRow(entry: Any?): StepCallRow? {
            val map = entry as? Map<*, *> ?: return null
            val label = map["label"] as? String ?: return null
            val detail = map["detail"] as? String ?: return null
            val time = map["time"] as? String ?: return null
            val mono = map["mono"] as? Boolean ?: return null
            val icon = parseCodePoint(map["icon"]) ?: return null
            val iconBg = parseRequiredColor(map, "iconBg") ?: return null
            val iconFg = parseRequiredColor(map, "iconFg") ?: return null
            return StepCallRow(
                label = label,
                detail = detail,
                time = time,
                mono = mono,
                icon = icon,
                iconBg = iconBg,
                iconFg = iconFg,
            )
        }

        private fun parseTextSpan(entry: Any?, textLength: Int): StepTextSpan? {
            val map = entry as? Map<*, *> ?: return null
            val start = (map["start"] as? Int) ?: return null
            val end = (map["end"] as? Int) ?: return null
            if (start < 0 || end <= start || end > textLength) return null
            val color = parseRequiredColor(map, "color") ?: return null
            val (bgOk, bg) = parseOptionalColor(map, "bg")
            if (!bgOk) return null
            val bold = when (val raw = map["bold"]) {
                null -> false
                is Boolean -> raw
                else -> return null
            }
            val italic = when (val raw = map["italic"]) {
                null -> false
                is Boolean -> raw
                else -> return null
            }
            return StepTextSpan(start = start, end = end, color = color, bg = bg, bold = bold, italic = italic)
        }

        private fun parseSection(entry: Any?): StepDetailSection? {
            val map = entry as? Map<*, *> ?: return null
            val kind = map["kind"] as? String ?: return null
            val (titleOk, title) = parseOptionalText(map, "title")
            if (!titleOk) return null
            return when (kind) {
                "facts" -> {
                    val rawRows = map["rows"] as? List<*> ?: return null
                    val rows = ArrayList<StepFactRow>(rawRows.size)
                    for (r in rawRows) rows.add(parseFactRow(r) ?: return null)
                    StepDetailSection.Facts(title = title, rows = rows)
                }
                "calls" -> {
                    val rawRows = map["rows"] as? List<*> ?: return null
                    val rows = ArrayList<StepCallRow>(rawRows.size)
                    for (r in rawRows) rows.add(parseCallRow(r) ?: return null)
                    StepDetailSection.Calls(title = title, rows = rows)
                }
                "text" -> {
                    val text = map["text"] as? String ?: return null
                    val prose = map["prose"] as? Boolean ?: return null
                    val ansi = map["ansi"] as? Boolean ?: return null
                    val (colorOk, color) = parseOptionalColor(map, "color")
                    val (copyOk, copyLabel) = parseOptionalText(map, "copyLabel")
                    val (openOk, openLabel) = parseOptionalText(map, "openLabel")
                    if (!colorOk || !copyOk || !openOk) return null
                    val spans = when (val rawSpans = map["spans"]) {
                        null -> emptyList()
                        is List<*> -> {
                            val out = ArrayList<StepTextSpan>(rawSpans.size)
                            for (s in rawSpans) out.add(parseTextSpan(s, text.length) ?: return null)
                            out
                        }
                        else -> return null
                    }
                    StepDetailSection.Text(
                        title = title,
                        text = text,
                        prose = prose,
                        ansi = ansi,
                        color = color,
                        copyLabel = copyLabel,
                        openLabel = openLabel,
                        spans = spans,
                    )
                }
                else -> null
            }
        }

        fun parse(value: Any?): StepDetailModel? {
            val map = value as? Map<*, *> ?: return null
            val revision = (map["revision"] as? Int)?.takeIf { it >= 1 } ?: return null
            val title = parseRequiredText(map, "title") ?: return null
            val backLabel = parseRequiredText(map, "backLabel") ?: return null
            val backIcon = parseCodePoint(map["backIcon"]) ?: return null
            val copyIcon = parseCodePoint(map["copyIcon"]) ?: return null
            val nextIcon = parseCodePoint(map["nextIcon"]) ?: return null
            val fg = parseRequiredColor(map, "fg") ?: return null
            val muted = parseRequiredColor(map, "muted") ?: return null
            val accent = parseRequiredColor(map, "accent") ?: return null
            val card = parseRequiredColor(map, "card") ?: return null
            val divider = parseRequiredColor(map, "divider") ?: return null
            val wellBg = parseRequiredColor(map, "wellBg") ?: return null
            val wellFg = parseRequiredColor(map, "wellFg") ?: return null
            val wellBorder = parseRequiredColor(map, "wellBorder") ?: return null
            val ansi16 = parseAnsi16(map["ansi16"]) ?: return null
            val (subtitleOk, subtitle) = parseOptionalText(map, "subtitle")
            val subtitleMono = when (val raw = map["subtitleMono"]) {
                null -> false
                is Boolean -> raw
                else -> return null
            }
            val (missingOk, missing) = parseOptionalText(map, "missing")
            if (!subtitleOk || !missingOk) return null
            val rawSections = map["sections"] as? List<*> ?: return null
            val sections = ArrayList<StepDetailSection>(rawSections.size)
            for (s in rawSections) sections.add(parseSection(s) ?: return null)
            return StepDetailModel(
                revision = revision,
                title = title,
                backLabel = backLabel,
                backIcon = backIcon,
                copyIcon = copyIcon,
                nextIcon = nextIcon,
                fg = fg,
                muted = muted,
                accent = accent,
                card = card,
                divider = divider,
                wellBg = wellBg,
                wellFg = wellFg,
                wellBorder = wellBorder,
                ansi16 = ansi16,
                cardStyle = NativeCardStyle.from(map),
                subtitle = subtitle,
                subtitleMono = subtitleMono,
                missing = missing,
                sections = sections,
            )
        }
    }
}

/**
 * Android-native full step detail page (`step_detail_page.dart` parity).
 *
 * Keeps a transparent root with a fixed top bar (back button + title) and a
 * scrolling body containing the optional subtitle and `facts`, `calls`, and
 * `text` sections. Preserves scroll position and active text selection across
 * re-renders (especially live-timer ticks that only update `facts`). Reuses
 * [NativeCardStyle] and [NativeOutputText.parseAnsi]. Emits only
 * `back {revision}`, `copy {revision, section}`, `open {revision, section}`,
 * and `call {revision, section, index}`.
 */
class NativeStepDetailPage(
    context: Context,
    private val action: (String, Map<String, Any>) -> Unit,
) : LinearLayout(context) {

    private var model: StepDetailModel? = null
    private var rendered = false
    private var activeRevision = 0
    private var uiFont: Typeface = Typeface.DEFAULT
    private var uiBoldFont: Typeface = Typeface.DEFAULT_BOLD
    private var iconFont: Typeface = Typeface.DEFAULT
    private var disposed = false

    private val backButton: TextView
    private val titleView: TextView
    internal val scrollView: ScrollView
    private val scrollContent: LinearLayout
    private val subtitleView: TextView
    private val missingView: TextView
    private val sectionsContainer: LinearLayout

    private val sectionHolders = mutableListOf<SectionHolder>()
    private var backBoundRevision = 0

    init {
        orientation = VERTICAL
        setBackgroundColor(Color.TRANSPARENT)
        layoutParams = LayoutParams(MATCH_PARENT, MATCH_PARENT)

        val topBar = LinearLayout(context).apply {
            tag = "step-top-bar"
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(56)
            setPaddingRelative(dp(8), dp(4), dp(16), dp(4))
        }
        backButton = TextView(context).apply {
            tag = "step-back"
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 22f)
            gravity = Gravity.CENTER
            minimumWidth = dp(44)
            minimumHeight = dp(44)
            isClickable = true
            isFocusable = true
            accessibilityDelegate = buttonDelegate()
            setOnClickListener {
                dispatchSimple("back", backBoundRevision)
            }
        }
        topBar.addView(backButton, LayoutParams(dp(44), dp(44)))

        titleView = label(18f).apply {
            tag = "step-title"
            gravity = Gravity.START
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            accessibilityDelegate = headingDelegate()
        }
        topBar.addView(
            titleView,
            LayoutParams(0, WRAP_CONTENT, 1f).apply { marginStart = dp(4) },
        )
        addView(topBar, LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        scrollView = ScrollView(context).apply {
            tag = "step-scroll"
            isVerticalScrollBarEnabled = true
            isFillViewport = false
            overScrollMode = OVER_SCROLL_IF_CONTENT_SCROLLS
        }
        scrollContent = LinearLayout(context).apply {
            orientation = VERTICAL
            setPaddingRelative(dp(16), dp(4), dp(16), dp(24))
        }
        subtitleView = label(13.5f).apply {
            tag = "step-subtitle"
            gravity = Gravity.START
            maxLines = 3
            ellipsize = TextUtils.TruncateAt.END
            setLineSpacing(dp(1).toFloat(), 1.35f)
            setPaddingRelative(dp(4), 0, dp(4), dp(12))
            visibility = View.GONE
        }
        missingView = label(14f).apply {
            tag = "step-missing"
            gravity = Gravity.START
            setPaddingRelative(dp(8), dp(20), dp(8), dp(20))
            visibility = View.GONE
        }
        sectionsContainer = LinearLayout(context).apply {
            tag = "step-sections"
            orientation = VERTICAL
        }
        scrollContent.addView(subtitleView, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        scrollContent.addView(missingView, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        scrollContent.addView(sectionsContainer, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        scrollView.addView(scrollContent, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        addView(scrollView, LayoutParams(MATCH_PARENT, 0, 1f))
    }

    fun render(
        data: Map<*, *>,
        font: Typeface = Typeface.DEFAULT,
        icons: Typeface = Typeface.DEFAULT,
    ) {
        if (disposed) return
        val next = StepDetailModel.parse(data)
            ?: throw IllegalArgumentException("Invalid step detail model")
        if (rendered && next.revision < activeRevision) return

        val prev = model
        val unchanged = rendered &&
            next == prev &&
            font == uiFont &&
            icons == iconFont
        if (unchanged) return

        rendered = true
        activeRevision = next.revision
        backBoundRevision = next.revision
        model = next
        uiFont = font
        uiBoldFont = if (font == Typeface.DEFAULT) Typeface.DEFAULT_BOLD else Typeface.create(font, Typeface.BOLD)
        iconFont = icons

        applyHeader(next)

        val largeOrNarrow = isLargeOrNarrow()
        val hasMissing = !next.missing.isNullOrBlank()
        if (hasMissing) {
            clearSectionHolders()
            sectionsContainer.removeAllViews()
            sectionsContainer.visibility = View.GONE
            missingView.text = next.missing
            missingView.typeface = uiFont
            missingView.setTextColor(next.muted)
            missingView.visibility = View.VISIBLE
            return
        }

        missingView.visibility = View.GONE
        sectionsContainer.visibility = View.VISIBLE

        val canUpdateInPlace = prev != null &&
            prev.missing.isNullOrBlank() &&
            sectionHolders.size == next.sections.size &&
            sectionHolders.indices.all { i ->
                val oldSec = prev.sections[i]
                val newSec = next.sections[i]
                oldSec::class == newSec::class && oldSec.title == newSec.title
            }

        if (canUpdateInPlace) {
            next.sections.forEachIndexed { index, section ->
                updateSectionInPlace(sectionHolders[index], index, section, next, largeOrNarrow)
            }
        } else {
            val savedScrollY = scrollView.scrollY
            clearSectionHolders()
            sectionsContainer.removeAllViews()
            next.sections.forEachIndexed { index, section ->
                val holder = createSectionHolder(index, section, next, largeOrNarrow)
                sectionHolders.add(holder)
                sectionsContainer.addView(
                    holder.root,
                    LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                        if (index > 0) topMargin = dp(12)
                    },
                )
            }
            if (savedScrollY > 0) {
                scrollView.post {
                    if (!disposed) scrollView.scrollTo(0, savedScrollY)
                }
            }
        }
    }

    fun dispose() {
        if (disposed) return
        disposed = true
        backButton.setOnClickListener(null)
        clearSectionHolders()
        model = null
        removeAllViews()
    }

    private fun applyHeader(current: StepDetailModel) {
        backButton.text = String(Character.toChars(current.backIcon))
        backButton.typeface = iconFont
        backButton.setTextColor(current.fg)
        backButton.contentDescription = current.backLabel
        backButton.scaleX = if (layoutDirection == LAYOUT_DIRECTION_RTL) -1f else 1f

        titleView.text = current.title
        titleView.typeface = uiBoldFont
        titleView.setTextColor(current.fg)
        titleView.maxLines = if (isLargeOrNarrow()) 2 else 1

        if (current.subtitle.isNullOrBlank()) {
            subtitleView.visibility = View.GONE
            subtitleView.text = ""
        } else {
            subtitleView.text = current.subtitle
            subtitleView.typeface = if (current.subtitleMono) Typeface.MONOSPACE else uiFont
            subtitleView.setTextColor(current.muted)
            subtitleView.visibility = View.VISIBLE
        }
    }

    private fun clearSectionHolders() {
        for (holder in sectionHolders) {
            holder.clearListeners()
        }
        sectionHolders.clear()
    }

    private fun createSectionHolder(
        sectionIndex: Int,
        section: StepDetailSection,
        current: StepDetailModel,
        largeOrNarrow: Boolean,
    ): SectionHolder = when (section) {
        is StepDetailSection.Facts -> createFactsHolder(sectionIndex, section, current, largeOrNarrow)
        is StepDetailSection.Calls -> createCallsHolder(sectionIndex, section, current, largeOrNarrow)
        is StepDetailSection.Text -> createTextHolder(sectionIndex, section, current)
    }

    private fun updateSectionInPlace(
        holder: SectionHolder,
        sectionIndex: Int,
        section: StepDetailSection,
        current: StepDetailModel,
        largeOrNarrow: Boolean,
    ) {
        when {
            holder is FactsSectionHolder && section is StepDetailSection.Facts ->
                bindFactsHolder(holder, section, current, largeOrNarrow)
            holder is CallsSectionHolder && section is StepDetailSection.Calls ->
                bindCallsHolder(holder, sectionIndex, section, current, largeOrNarrow)
            holder is TextSectionHolder && section is StepDetailSection.Text ->
                bindTextHolder(holder, sectionIndex, section, current)
        }
    }

    private fun createFactsHolder(
        sectionIndex: Int,
        section: StepDetailSection.Facts,
        current: StepDetailModel,
        largeOrNarrow: Boolean,
    ): FactsSectionHolder {
        val root = LinearLayout(context).apply {
            tag = "section:$sectionIndex:facts"
            orientation = VERTICAL
        }
        val titleView = section.title?.let { sectionTitle ->
            sectionHeaderView(sectionTitle, current.muted, "section-title:$sectionIndex").also {
                root.addView(it, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            }
        }
        val card = LinearLayout(context).apply {
            tag = "facts-card:$sectionIndex"
            orientation = VERTICAL
            clipToOutline = true
        }
        root.addView(card, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        val holder = FactsSectionHolder(root, titleView, card)
        bindFactsHolder(holder, section, current, largeOrNarrow)
        return holder
    }

    private fun bindFactsHolder(
        holder: FactsSectionHolder,
        section: StepDetailSection.Facts,
        current: StepDetailModel,
        largeOrNarrow: Boolean,
    ) {
        holder.titleView?.apply {
            typeface = uiBoldFont
            setTextColor(current.muted)
        }
        holder.card.background = current.cardStyle?.drawable(holder.card, current.card) ?: cardDrawable(current.card)

        val rows = section.rows
        val dividerH = max(1, (resources.displayMetrics.density * 0.5f).roundToInt())
        if (holder.rows.size != rows.size) {
            holder.card.removeAllViews()
            holder.rows.clear()
            rows.forEachIndexed { rowIndex, _ ->
                if (rowIndex > 0) {
                    holder.card.addView(
                        View(context).apply {
                            alpha = 0.45f
                        },
                        LayoutParams(MATCH_PARENT, dividerH).apply { marginStart = dp(16) },
                    )
                }
                val rowView = LinearLayout(context).apply {
                    setPaddingRelative(dp(16), dp(10), dp(16), dp(10))
                }
                val labelView = label(13.5f).apply {
                    gravity = Gravity.START
                    setLineSpacing(dp(1).toFloat(), 1.25f)
                }
                val valueView = label(13.5f).apply {
                    gravity = Gravity.START
                    setLineSpacing(dp(1).toFloat(), 1.25f)
                }
                rowView.addView(labelView)
                rowView.addView(valueView)
                holder.card.addView(rowView, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
                holder.rows.add(FactRowView(rowView, labelView, valueView))
            }
        }

        rows.forEachIndexed { rowIndex, row ->
            if (rowIndex > 0) holder.card.getChildAt(2 * rowIndex - 1).setBackgroundColor(current.divider)
            val rv = holder.rows[rowIndex]
            val indented = row.label.startsWith(" ")
            val displayLabel = row.label.trimStart()
            rv.root.orientation = if (largeOrNarrow) VERTICAL else HORIZONTAL
            rv.root.gravity = if (largeOrNarrow) Gravity.START else Gravity.TOP
            rv.label.text = displayLabel
            rv.label.typeface = uiFont
            rv.label.setTextColor(current.muted)
            rv.label.layoutParams = if (largeOrNarrow) {
                LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                    marginStart = if (indented) dp(16) else 0
                }
            } else {
                LayoutParams(dp(if (indented) 64 else 80), WRAP_CONTENT).apply {
                    marginStart = if (indented) dp(16) else 0
                    marginEnd = dp(8)
                }
            }
            // Only replace value text when it changed so selection stays stable.
            if (rv.value.text.toString() != row.value) {
                rv.value.setText(row.value, TextView.BufferType.SPANNABLE)
            }
            rv.value.typeface = if (row.mono) Typeface.MONOSPACE else uiFont
            rv.value.fontFeatureSettings = "tnum"
            rv.value.setTextColor(row.color ?: current.fg)
            if (rv.value.isTextSelectable != row.mono) {
                rv.value.setTextIsSelectable(row.mono)
            }
            rv.value.layoutParams = if (largeOrNarrow) {
                LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                    marginStart = if (indented) dp(16) else 0
                    topMargin = dp(2)
                }
            } else {
                LayoutParams(0, WRAP_CONTENT, 1f)
            }
        }
    }

    private fun createCallsHolder(
        sectionIndex: Int,
        section: StepDetailSection.Calls,
        current: StepDetailModel,
        largeOrNarrow: Boolean,
    ): CallsSectionHolder {
        val root = LinearLayout(context).apply {
            tag = "section:$sectionIndex:calls"
            orientation = VERTICAL
        }
        val titleView = section.title?.let { sectionTitle ->
            sectionHeaderView(sectionTitle, current.muted, "section-title:$sectionIndex").also {
                root.addView(it, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            }
        }
        val card = LinearLayout(context).apply {
            tag = "calls-card:$sectionIndex"
            orientation = VERTICAL
            clipToOutline = true
        }
        root.addView(card, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        val holder = CallsSectionHolder(root, titleView, card)
        bindCallsHolder(holder, sectionIndex, section, current, largeOrNarrow)
        return holder
    }

    private fun bindCallsHolder(
        holder: CallsSectionHolder,
        sectionIndex: Int,
        section: StepDetailSection.Calls,
        current: StepDetailModel,
        largeOrNarrow: Boolean,
    ) {
        holder.titleView?.apply {
            typeface = uiBoldFont
            setTextColor(current.muted)
        }
        holder.card.background = current.cardStyle?.drawable(holder.card, current.card) ?: cardDrawable(current.card)
        holder.boundRevision = current.revision

        val rows = section.rows
        val dividerH = max(1, (resources.displayMetrics.density * 0.5f).roundToInt())
        if (holder.rows.size != rows.size) {
            holder.clearListeners()
            holder.card.removeAllViews()
            holder.rows.clear()
            rows.forEachIndexed { rowIndex, _ ->
                if (rowIndex > 0) {
                    holder.card.addView(
                        View(context).apply {
                            alpha = 0.45f
                        },
                        LayoutParams(MATCH_PARENT, dividerH).apply { marginStart = dp(48) },
                    )
                }
                val rowView = LinearLayout(context).apply {
                    tag = "call:$sectionIndex:$rowIndex"
                    orientation = HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    minimumHeight = dp(48)
                    setPaddingRelative(dp(16), dp(12), dp(12), dp(12))
                    isClickable = true
                    isFocusable = true
                    accessibilityDelegate = buttonDelegate()
                }
                val iconView = TextView(context).apply {
                    setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
                    gravity = Gravity.CENTER
                    importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
                }
                val textCol = LinearLayout(context).apply {
                    orientation = VERTICAL
                }
                val labelView = label(14f).apply {
                    gravity = Gravity.START
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
                }
                val detailView = label(12f).apply {
                    gravity = Gravity.START
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
                }
                val timeView = label(12f).apply {
                    fontFeatureSettings = "tnum"
                    maxLines = 1
                    importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
                }
                val chevronView = TextView(context).apply {
                    setTextSize(TypedValue.COMPLEX_UNIT_DIP, 18f)
                    gravity = Gravity.CENTER
                    importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
                }
                textCol.addView(labelView, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
                textCol.addView(detailView, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
                rowView.addView(iconView, LayoutParams(dp(24), dp(24)))
                rowView.addView(textCol, LayoutParams(0, WRAP_CONTENT, 1f).apply { marginStart = dp(8) })
                rowView.addView(timeView, LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(8) })
                rowView.addView(chevronView, LayoutParams(dp(18), WRAP_CONTENT).apply { marginStart = dp(4) })
                val rv = CallRowView(rowView, iconView, labelView, detailView, timeView, chevronView)
                rowView.setOnClickListener {
                    dispatchCall(holder.boundRevision, sectionIndex, rowIndex)
                }
                holder.card.addView(rowView, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
                holder.rows.add(rv)
            }
        }

        rows.forEachIndexed { rowIndex, row ->
            if (rowIndex > 0) holder.card.getChildAt(2 * rowIndex - 1).setBackgroundColor(current.divider)
            val rv = holder.rows[rowIndex]
            rv.root.contentDescription = listOf(row.label, row.detail, row.time).filter { it.isNotBlank() }.joinToString(", ")
            rv.icon.text = String(Character.toChars(row.icon))
            rv.icon.typeface = iconFont
            rv.icon.setTextColor(row.iconFg)
            rv.icon.background = GradientDrawable().apply {
                cornerRadius = dp(24) * 0.32f
                setColor(row.iconBg)
            }
            rv.label.text = row.label
            rv.label.typeface = uiFont
            rv.label.setTextColor(current.fg)
            rv.label.maxLines = if (largeOrNarrow) 2 else 1
            rv.detail.text = row.detail
            rv.detail.typeface = if (row.mono) Typeface.MONOSPACE else uiFont
            rv.detail.setTextColor(current.muted)
            rv.detail.visibility = if (row.detail.isBlank()) View.GONE else View.VISIBLE
            rv.time.text = row.time
            rv.time.typeface = uiFont
            rv.time.setTextColor(current.muted)
            rv.time.visibility = if (row.time.isBlank()) View.GONE else View.VISIBLE
            rv.chevron.text = String(Character.toChars(current.nextIcon))
            rv.chevron.typeface = iconFont
            rv.chevron.setTextColor(current.muted)
            rv.chevron.scaleX = if (layoutDirection == LAYOUT_DIRECTION_RTL) -1f else 1f
        }
    }

    private fun createTextHolder(
        sectionIndex: Int,
        section: StepDetailSection.Text,
        current: StepDetailModel,
    ): TextSectionHolder {
        val root = LinearLayout(context).apply {
            tag = "section:$sectionIndex:text"
            orientation = VERTICAL
            clipToOutline = true
        }
        val header = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPaddingRelative(dp(16), dp(4), dp(4), 0)
            minimumHeight = dp(40)
        }
        val titleView = label(11.5f).apply {
            tag = "section-title:$sectionIndex"
            gravity = Gravity.START
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            accessibilityDelegate = headingDelegate()
        }
        header.addView(titleView, LayoutParams(0, WRAP_CONTENT, 1f))

        val openButton = label(12.5f).apply {
            tag = "section-open:$sectionIndex"
            gravity = Gravity.CENTER
            minimumHeight = dp(40)
            setPaddingRelative(dp(10), dp(6), dp(10), dp(6))
            isClickable = true
            isFocusable = true
            accessibilityDelegate = buttonDelegate()
        }
        val copyButton = TextView(context).apply {
            tag = "section-copy:$sectionIndex"
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 18f)
            gravity = Gravity.CENTER
            minimumWidth = dp(40)
            minimumHeight = dp(40)
            isClickable = true
            isFocusable = true
            accessibilityDelegate = buttonDelegate()
        }
        header.addView(openButton, LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        header.addView(copyButton, LayoutParams(dp(40), dp(40)))

        val bodyText = TextView(context).apply {
            tag = "section-body:$sectionIndex"
            gravity = Gravity.START
            setTextIsSelectable(true)
            setPaddingRelative(dp(16), dp(4), dp(16), dp(16))
        }

        root.addView(header, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        root.addView(bodyText, LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        val holder = TextSectionHolder(root, titleView, openButton, copyButton, bodyText)
        openButton.setOnClickListener { dispatchSection("open", holder.boundRevision, sectionIndex) }
        copyButton.setOnClickListener { dispatchSection("copy", holder.boundRevision, sectionIndex) }
        bindTextHolder(holder, sectionIndex, section, current)
        return holder
    }

    private fun bindTextHolder(
        holder: TextSectionHolder,
        sectionIndex: Int,
        section: StepDetailSection.Text,
        current: StepDetailModel,
    ) {
        holder.boundRevision = current.revision
        holder.root.background = if (section.prose) {
            current.cardStyle?.drawable(holder.root, current.card) ?: cardDrawable(current.card)
        } else {
            current.cardStyle?.control(holder.root, current.wellBg, current.wellBorder, 0.5f)
                ?: wellDrawable(current.wellBg, current.wellBorder)
        }

        if (section.title.isNullOrBlank()) {
            holder.titleView.text = ""
        } else {
            holder.titleView.text = section.title
            holder.titleView.typeface = uiBoldFont
            holder.titleView.setTextColor(current.muted)
        }

        if (section.openLabel.isNullOrBlank()) {
            holder.openButton.visibility = View.GONE
            holder.openButton.text = ""
        } else {
            holder.openButton.text = section.openLabel
            holder.openButton.contentDescription = section.openLabel
            holder.openButton.typeface = uiBoldFont
            holder.openButton.setTextColor(current.accent)
            holder.openButton.visibility = View.VISIBLE
        }

        if (section.copyLabel.isNullOrBlank()) {
            holder.copyButton.visibility = View.GONE
        } else {
            holder.copyButton.text = String(Character.toChars(current.copyIcon))
            holder.copyButton.contentDescription = section.copyLabel
            holder.copyButton.typeface = iconFont
            holder.copyButton.setTextColor(current.muted)
            holder.copyButton.visibility = View.VISIBLE
        }

        holder.bodyText.highlightColor = (current.accent and 0x00FFFFFF) or 0x44000000
        val baseColor = section.color ?: if (section.prose) current.fg else current.wellFg
        val contentKey = TextContentKey(
            text = section.text,
            prose = section.prose,
            ansi = section.ansi,
            baseColor = baseColor,
            spans = section.spans,
            ansi16Hash = current.ansi16.contentHashCode(),
            fontIdentity = System.identityHashCode(uiFont),
        )
        // Skip re-setting text when unchanged so active selection stays intact across live ticks.
        if (holder.lastContentKey != contentKey) {
            holder.lastContentKey = contentKey
            val styled = buildTextContent(section, baseColor, current.ansi16)
            holder.bodyText.setText(styled, TextView.BufferType.SPANNABLE)
            holder.bodyText.textSize = if (section.prose) 14f else 12.5f
            holder.bodyText.typeface = if (section.prose) uiFont else Typeface.MONOSPACE
            holder.bodyText.setTextColor(baseColor)
            holder.bodyText.setLineSpacing(dp(1).toFloat(), if (section.prose) 1.55f else 1.45f)
        }
    }

    private fun buildTextContent(
        section: StepDetailSection.Text,
        baseColor: Int,
        ansi16: IntArray,
    ): CharSequence {
        val base: CharSequence = if (section.ansi) {
            NativeOutputText.parseAnsi(section.text, baseColor, ansi16)
        } else {
            section.text
        }
        if (section.spans.isEmpty()) return base
        val builder = if (base is SpannableStringBuilder) base else SpannableStringBuilder(base)
        for (span in section.spans) {
            if (span.start < 0 || span.end <= span.start || span.end > builder.length) continue
            builder.setSpan(ForegroundColorSpan(span.color), span.start, span.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (span.bg != null) {
                builder.setSpan(BackgroundColorSpan(span.bg), span.start, span.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            val style = when {
                span.bold && span.italic -> Typeface.BOLD_ITALIC
                span.bold -> Typeface.BOLD
                span.italic -> Typeface.ITALIC
                else -> Typeface.NORMAL
            }
            if (style != Typeface.NORMAL) {
                builder.setSpan(StyleSpan(style), span.start, span.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        return builder
    }

    private fun sectionHeaderView(title: String, muted: Int, viewTag: String): TextView = label(12f).apply {
        tag = viewTag
        text = title
        typeface = uiBoldFont
        setTextColor(muted)
        gravity = Gravity.START
        setPaddingRelative(dp(12), 0, dp(12), dp(6))
        accessibilityDelegate = headingDelegate()
    }

    private fun dispatchSimple(method: String, boundRevision: Int) {
        val current = model ?: return
        if (disposed || activeRevision != boundRevision || current.revision != boundRevision) return
        action(method, mapOf("revision" to boundRevision))
    }

    private fun dispatchSection(method: String, boundRevision: Int, sectionIndex: Int) {
        val current = model ?: return
        if (disposed || activeRevision != boundRevision || current.revision != boundRevision) return
        val section = current.sections.getOrNull(sectionIndex) as? StepDetailSection.Text ?: return
        if (method == "copy" && section.copyLabel.isNullOrBlank()) return
        if (method == "open" && section.openLabel.isNullOrBlank()) return
        action(method, mapOf("revision" to boundRevision, "section" to sectionIndex))
    }

    private fun dispatchCall(boundRevision: Int, sectionIndex: Int, index: Int) {
        val current = model ?: return
        if (disposed || activeRevision != boundRevision || current.revision != boundRevision) return
        val calls = current.sections.getOrNull(sectionIndex) as? StepDetailSection.Calls ?: return
        if (index !in calls.rows.indices) return
        action("call", mapOf("revision" to boundRevision, "section" to sectionIndex, "index" to index))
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

    private fun label(sp: Float) = object : TextView(context) {
        init { textSize = sp }
        override fun onConfigurationChanged(newConfig: Configuration) {
            super.onConfigurationChanged(newConfig)
            textSize = sp
        }
    }

    private fun isLargeOrNarrow(): Boolean =
        resources.configuration.fontScale > 1.35f || resources.configuration.screenWidthDp in 1..340

    private fun dp(value: Int): Int = (resources.displayMetrics.density * value).roundToInt()

    private fun cardDrawable(fill: Int): GradientDrawable = GradientDrawable().apply {
        cornerRadius = dp(20).toFloat()
        setColor(fill)
    }

    private fun wellDrawable(fill: Int, border: Int): GradientDrawable = GradientDrawable().apply {
        cornerRadius = dp(20).toFloat()
        setColor(fill)
        setStroke(max(1, (resources.displayMetrics.density * 0.5f).roundToInt()), border)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val current = model ?: return
        applyHeader(current)
        sectionHolders.forEachIndexed { index, holder ->
            val section = current.sections[index]
            if (holder is TextSectionHolder && section is StepDetailSection.Text) {
                holder.bodyText.textSize = if (section.prose) 14f else 12.5f
            }
            updateSectionInPlace(holder, index, section, current, isLargeOrNarrow())
        }
        requestLayout()
    }

    private data class TextContentKey(
        val text: String,
        val prose: Boolean,
        val ansi: Boolean,
        val baseColor: Int,
        val spans: List<StepTextSpan>,
        val ansi16Hash: Int,
        val fontIdentity: Int,
    )

    private sealed class SectionHolder {
        abstract val root: LinearLayout
        open fun clearListeners() = Unit
    }

    private class FactRowView(val root: LinearLayout, val label: TextView, val value: TextView)

    private class FactsSectionHolder(
        override val root: LinearLayout,
        val titleView: TextView?,
        val card: LinearLayout,
        val rows: MutableList<FactRowView> = mutableListOf(),
    ) : SectionHolder()

    private class CallRowView(
        val root: LinearLayout,
        val icon: TextView,
        val label: TextView,
        val detail: TextView,
        val time: TextView,
        val chevron: TextView,
    )

    private class CallsSectionHolder(
        override val root: LinearLayout,
        val titleView: TextView?,
        val card: LinearLayout,
        var boundRevision: Int = 0,
        val rows: MutableList<CallRowView> = mutableListOf(),
    ) : SectionHolder() {
        override fun clearListeners() {
            for (row in rows) row.root.setOnClickListener(null)
        }
    }

    private class TextSectionHolder(
        override val root: LinearLayout,
        val titleView: TextView,
        val openButton: TextView,
        val copyButton: TextView,
        val bodyText: TextView,
        var boundRevision: Int = 0,
        var lastContentKey: TextContentKey? = null,
    ) : SectionHolder() {
        override fun clearListeners() {
            openButton.setOnClickListener(null)
            copyButton.setOnClickListener(null)
        }
    }
}

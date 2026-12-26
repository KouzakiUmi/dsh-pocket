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
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.TextView
import kotlin.math.max
import kotlin.math.roundToInt

internal data class NativeSettingsRowTheme(
    val bg: Int,
    val card: Int,
    val fg: Int,
    val muted: Int,
    val accent: Int,
    val divider: Int,
    private val packOnAccent: Int? = null,
    val switchStyle: Map<*, *>? = null,
    val danger: Int = 0xFFDC2626.toInt(),
    val cardStyle: NativeCardStyle? = null,
) {
    val onAccent: Int
        get() {
            packOnAccent?.let { return it }
            val lum = 0.299 * Color.red(accent) + 0.587 * Color.green(accent) + 0.114 * Color.blue(accent)
            return if (lum > 155) Color.BLACK else Color.WHITE
        }

    companion object {
        private fun parseColor(map: Map<*, *>, key: String, fallback: Int): Int = when (val v = map[key]) {
            is Int -> v
            is Long -> if (v in 0..0xffffffffL) v.toInt() else fallback
            else -> fallback
        }

        fun parse(map: Map<*, *>): NativeSettingsRowTheme = NativeSettingsRowTheme(
            bg = parseColor(map, "bg", Color.WHITE),
            card = parseColor(map, "card", Color.WHITE),
            fg = parseColor(map, "fg", Color.BLACK),
            muted = parseColor(map, "muted", Color.DKGRAY),
            accent = parseColor(map, "accent", 0xFF2563EB.toInt()),
            divider = parseColor(map, "divider", Color.LTGRAY),
            switchStyle = map["switchStyle"] as? Map<*, *>,
            packOnAccent = (map["onAccent"] as? Number)?.toInt(),
            danger = parseColor(map, "danger", 0xFFDC2626.toInt()),
            cardStyle = NativeCardStyle.from(map),
        )
    }
}

internal data class NativeSettingsRowModel(
    val id: String,
    val title: String,
    val kind: String,
    val spot: String?,
    val detail: String,
    val enabled: Boolean,
    val toggleValue: Boolean = false,
    val awaitConfirmation: Boolean = false,
    val options: List<String> = emptyList(),
    val choiceIndex: Int = -1,
    val stringValue: String = "",
    val min: Double? = null,
    val max: Double? = null,
    val integer: Boolean = false,
    val saveLabel: String = "",
    val resetLabel: String = "",
    val cancelLabel: String = "",
    val modified: Boolean = false,
    val icon: Int? = null,
    val tint: Int? = null,
    val detailColor: Int? = null,
    val semanticLabel: String? = null,
    val style: String? = null,
    val mono: Boolean = false,
    val multiline: Boolean = false,
    val selectable: Boolean = false,
    val hint: String = "",
    val maxChars: Int? = null,
    /** A draft whose value Dart derives (an ID from a name) until the user edits it here. */
    val followUntilEdited: Boolean = false,
) {
    fun isValidNumber(raw: String): Boolean {
        val text = raw.trim()
        if (text.isEmpty()) return false
        val num = if (integer) {
            if (!INTEGER_PATTERN.matches(text)) return false
            text.toLongOrNull()?.toDouble() ?: return false
        } else {
            if (!DECIMAL_PATTERN.matches(text)) return false
            text.toDoubleOrNull() ?: return false
        }
        if (!num.isFinite()) return false
        if (min != null && num < min) return false
        if (max != null && num > max) return false
        return true
    }

    companion object {
        private val VALID_KINDS = setOf("toggle", "radio", "action", "choice", "number", "text", "info", "draft")
        private val VALID_STYLES = setOf("search", "overview", "lineage")
        private val INTEGER_PATTERN = Regex("^[+-]?\\d+$")
        private val DECIMAL_PATTERN = Regex("^[+-]?(?:\\d+(?:\\.\\d+)?|\\.\\d+)(?:[eE][+-]?\\d+)?$")

        private fun parseColorValue(raw: Any?): Int? = when (raw) {
            is Int -> raw
            is Long -> raw.takeIf { it in 0..0xffffffffL }?.toInt()
            else -> null
        }

        fun parse(map: Map<*, *>): NativeSettingsRowModel? {
            val id = (map["id"] as? String)?.takeIf { it.isNotBlank() } ?: return null
            val title = (map["title"] as? String)?.takeIf { it.isNotBlank() } ?: return null
            val kind = (map["kind"] as? String)?.takeIf { it in VALID_KINDS } ?: return null
            val awaitConfirmation = when (val raw = map["awaitConfirmation"]) {
                null -> false
                is Boolean -> if (kind == "toggle") raw else return null
                else -> return null
            }
            val spot = (map["spot"] as? String)?.ifBlank { null }
            val detail = (map["detail"] as? String).orEmpty()
            val enabled = when (val rawEnabled = map["enabled"]) {
                is Boolean -> rawEnabled
                null -> if (kind == "info") true else return null
                else -> return null
            }
            val mono = when (val rawMono = map["mono"]) {
                null -> false
                is Boolean -> rawMono
                else -> return null
            }
            val multiline = when (val raw = map["multiline"]) {
                null -> false
                is Boolean -> raw && (kind == "text" || kind == "draft")
                else -> return null
            }
            val followUntilEdited = when (val raw = map["followUntilEdited"]) {
                null -> false
                is Boolean -> if (kind == "draft" || !raw) raw else return null
                else -> return null
            }
            val rawIcon = map["icon"]
            val icon = when (rawIcon) {
                null -> null
                is Int -> rawIcon.takeIf { it > 0 && Character.isValidCodePoint(it) } ?: return null
                else -> return null
            }
            val rawTint = map["tint"]
            val tint = if (rawTint == null) null else parseColorValue(rawTint) ?: return null
            val rawDetailColor = map["detailColor"]
            val detailColor = if (rawDetailColor == null) null else parseColorValue(rawDetailColor) ?: return null
            val rawSemantic = map["semanticLabel"]
            val semanticLabel = when (rawSemantic) {
                null -> null
                is String -> rawSemantic.ifBlank { null }
                else -> return null
            }
            val rawStyle = map["style"]
            val style = when (rawStyle) {
                null -> null
                is String -> rawStyle.ifBlank { null }?.also { if (it !in VALID_STYLES) return null }
                else -> return null
            }
            val base = when (kind) {
                // Unlike a settings value, a form draft has no row-level
                // Save/Reset action. Only the owning form can submit it.
                "draft" -> NativeSettingsRowModel(
                    id = id, title = title, kind = kind, spot = spot, detail = detail, enabled = enabled,
                    stringValue = map["value"] as? String ?: return null,
                    hint = (map["hint"] as? String).orEmpty(),
                    maxChars = map["maxChars"]?.let { (it as? Int)?.takeIf { n -> n > 0 } ?: return null },
                    integer = map["integer"] == true,
                    mono = mono,
                    followUntilEdited = followUntilEdited,
                )
                "toggle", "radio" -> {
                    val value = map["value"] as? Boolean ?: return null
                    NativeSettingsRowModel(
                        id = id,
                        title = title,
                        kind = kind,
                        spot = spot,
                        detail = detail,
                        enabled = enabled,
                        toggleValue = value,
                        awaitConfirmation = awaitConfirmation,
                    )
                }
                "action" -> NativeSettingsRowModel(
                    id = id,
                    title = title,
                    kind = kind,
                    spot = spot,
                    detail = detail,
                    enabled = enabled,
                )
                "info" -> NativeSettingsRowModel(
                    id = id,
                    title = title,
                    kind = kind,
                    spot = spot,
                    detail = detail,
                    enabled = enabled,
                    mono = mono,
                    selectable = map["selectable"] == true,
                )
                "choice" -> {
                    val rawOptions = map["options"] as? List<*> ?: return null
                    val options = rawOptions.map { (it as? String) ?: return null }
                    val index = (map["value"] as? Int) ?: return null
                    if (index < -1 || index >= options.size) return null
                    val saveLabel = (map["saveLabel"] as? String).orEmpty()
                    val resetLabel = (map["resetLabel"] as? String).orEmpty()
                    val cancelLabel = (map["cancelLabel"] as? String).orEmpty()
                    val modified = map["modified"] as? Boolean ?: false
                    NativeSettingsRowModel(
                        id = id,
                        title = title,
                        kind = kind,
                        spot = spot,
                        detail = detail,
                        enabled = enabled,
                        options = options,
                        choiceIndex = index,
                        saveLabel = saveLabel,
                        resetLabel = resetLabel,
                        cancelLabel = cancelLabel,
                        modified = modified,
                    )
                }
                "number" -> {
                    val value = map["value"] as? String ?: return null
                    val min = (map["min"] as? Number)?.toDouble()?.takeIf { it.isFinite() }
                    val max = (map["max"] as? Number)?.toDouble()?.takeIf { it.isFinite() }
                    val integer = map["integer"] as? Boolean ?: false
                    val saveLabel = (map["saveLabel"] as? String).orEmpty()
                    val resetLabel = (map["resetLabel"] as? String).orEmpty()
                    val cancelLabel = (map["cancelLabel"] as? String).orEmpty()
                    val modified = map["modified"] as? Boolean ?: false
                    NativeSettingsRowModel(
                        id = id,
                        title = title,
                        kind = kind,
                        spot = spot,
                        detail = detail,
                        enabled = enabled,
                        stringValue = value,
                        min = min,
                        max = max,
                        integer = integer,
                        saveLabel = saveLabel,
                        resetLabel = resetLabel,
                        cancelLabel = cancelLabel,
                        modified = modified,
                    )
                }
                else -> {
                    val value = map["value"] as? String ?: return null
                    val saveLabel = (map["saveLabel"] as? String).orEmpty()
                    val resetLabel = (map["resetLabel"] as? String).orEmpty()
                    val cancelLabel = (map["cancelLabel"] as? String).orEmpty()
                    val modified = map["modified"] as? Boolean ?: false
                    NativeSettingsRowModel(
                        id = id,
                        title = title,
                        kind = kind,
                        spot = spot,
                        detail = detail,
                        enabled = enabled,
                        stringValue = value,
                        saveLabel = saveLabel,
                        resetLabel = resetLabel,
                        cancelLabel = cancelLabel,
                        modified = modified,
                    )
                }
            }
            return base.copy(
                multiline = multiline,
                icon = icon,
                tint = tint,
                detailColor = detailColor,
                semanticLabel = semanticLabel,
                style = style,
            )
        }
    }
}

private class RowChevronView(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val path = Path()
    var tintColor: Int = Color.GRAY
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }
    var expanded: Boolean = false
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
        val density = resources.displayMetrics.density
        paint.color = tintColor
        paint.strokeWidth = density * 1.8f
        val cx = width / 2f
        val cy = height / 2f
        val s = density * 4.5f
        path.reset()
        if (expanded) {
            path.moveTo(cx - s, cy - s * 0.45f)
            path.lineTo(cx, cy + s * 0.55f)
            path.lineTo(cx + s, cy - s * 0.45f)
        } else if (layoutDirection == LAYOUT_DIRECTION_RTL) {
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

/**
 * Reusable generic Android settings row supporting `toggle`, `radio`, `info`, `action`,
 * `choice`, `number`, and `text` kinds with inline expansion and no Activity
 * dependency. Preserves in-progress drafts across re-binds of the same
 * `(id, kind)`, replaces action callbacks cleanly on re-bind, and guards
 * disabled, out-of-range, and disposed states against accidental callbacks.
 */
class NativeSettingsRow(context: Context) : LinearLayout(context) {

    private var model: NativeSettingsRowModel? = null
    private var theme: NativeSettingsRowTheme = NativeSettingsRowTheme.parse(emptyMap<String, Any>())
    private var uiFont: Typeface? = null
    private var iconTypeface: Typeface? = null
    private var currentStyle: String? = null
    internal val rowStyle: String? get() = currentStyle
    private var currentAction: ((String, Any) -> Unit)? = null
    private var expanded = false
    private var disposed = false
    private var applyingDraft = false
    private var draftText = ""

    /** The user has typed in this draft since its identity was last bound. */
    private var draftEdited = false

    internal val headerRow: LinearLayout
    internal val iconBadge: FrameLayout
    internal val iconView: TextView
    private val textColumn: LinearLayout
    internal val titleView: TextView
    private val baseTitleTypeface: Typeface
    internal val detailView: TextView
    private val baseDetailTypeface: Typeface
    internal val valueView: TextView
    private val trailingContainer: LinearLayout
    private val chevronView: RowChevronView
    internal val editorContainer: LinearLayout
    internal var activeEditText: EditText? = null
    internal var activeSaveButton: TextView? = null
    internal var activeResetButton: TextView? = null
    internal var activeCancelButton: TextView? = null
    private var toggleIndicator: SettingsIndicator? = null
    private var draftWatcher: TextWatcher? = null

    init {
        orientation = VERTICAL
        setBackgroundColor(Color.TRANSPARENT)

        headerRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(52)
            setPaddingRelative(dp(16), dp(12), dp(16), dp(12))
            isFocusable = true
        }
        iconBadge = FrameLayout(context).apply {
            visibility = View.GONE
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }
        iconView = TextView(context).apply {
            gravity = Gravity.CENTER
            includeFontPadding = false
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 18f)
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        iconBadge.addView(
            iconView,
            FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER),
        )
        headerRow.addView(iconBadge, LayoutParams(dp(30), dp(30)).apply { marginEnd = dp(12) })

        textColumn = LinearLayout(context).apply {
            orientation = VERTICAL
        }
        titleView = TextView(context).apply {
            // Stack typographic lines, not the font's full glyph bounds twice.
            includeFontPadding = false
            textSize = 15f
            setLineSpacing(dp(1).toFloat(), 1.12f)
            gravity = Gravity.START
        }
        baseTitleTypeface = titleView.typeface ?: Typeface.DEFAULT
        detailView = TextView(context).apply {
            includeFontPadding = false
            textSize = 13f
            setLineSpacing(dp(1).toFloat(), 1.08f)
            gravity = Gravity.START
            setPaddingRelative(0, dp(2), 0, 0)
        }
        baseDetailTypeface = detailView.typeface ?: Typeface.DEFAULT
        textColumn.addView(titleView, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        textColumn.addView(detailView, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        headerRow.addView(
            textColumn,
            LayoutParams(0, WRAP_CONTENT, 1f).apply {
                marginEnd = dp(12)
            },
        )

        trailingContainer = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        valueView = TextView(context).apply {
            includeFontPadding = false
            textSize = 14f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            maxWidth = dp(130)
            visibility = View.GONE
        }
        chevronView = RowChevronView(context)
        trailingContainer.addView(valueView, LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        trailingContainer.addView(
            chevronView,
            LayoutParams(dp(18), dp(18)).apply {
                marginStart = dp(6)
            },
        )
        headerRow.addView(trailingContainer, LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        addView(headerRow, LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        editorContainer = LinearLayout(context).apply {
            orientation = VERTICAL
            setPaddingRelative(dp(16), 0, dp(16), dp(12))
            visibility = View.GONE
        }
        addView(editorContainer, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    }

    private fun dp(value: Int) = (resources.displayMetrics.density * value).roundToInt()

    private fun withAlpha(color: Int, alpha: Int): Int =
        (color and 0x00FFFFFF) or (alpha.coerceIn(0, 255) shl 24)

    private fun isDark(color: Int): Boolean {
        val lum = 0.299 * Color.red(color) + 0.587 * Color.green(color) + 0.114 * Color.blue(color)
        return lum < 128.0
    }

    private fun roundedFill(fill: Int, radiusDp: Int) = GradientDrawable().apply {
        cornerRadius = dp(radiusDp).toFloat()
        setColor(fill)
    }

    private fun buttonDrawable(fill: Int, stroke: Int? = null) =
        theme.cardStyle?.control(this, fill, stroke ?: Color.TRANSPARENT, 1f) ?: GradientDrawable().apply {
            cornerRadius = dp(18).toFloat()
            setColor(fill)
            if (stroke != null) {
                setStroke(max(1, (resources.displayMetrics.density * 1f).roundToInt()), stroke)
            }
        }

    private fun inputDrawable(fill: Int, stroke: Int, strokeDp: Float = 1f) =
        theme.cardStyle?.control(this, fill, stroke, strokeDp) ?: GradientDrawable().apply {
            cornerRadius = dp(12).toFloat()
            setColor(fill)
            setStroke(max(1, (resources.displayMetrics.density * strokeDp).roundToInt()), stroke)
        }

    fun bind(row: Map<*, *>, theme: Map<*, *>, onAction: (String, Any) -> Unit) {
        bind(row, theme, null, null, onAction)
    }

    fun bind(row: Map<*, *>, theme: Map<*, *>, iconTypeface: Typeface?, onAction: (String, Any) -> Unit) {
        bind(row, theme, iconTypeface, null, onAction)
    }

    internal fun bind(
        row: Map<*, *>, theme: Map<*, *>, iconTypeface: Typeface?, font: Typeface?, onAction: (String, Any) -> Unit,
    ) {
        if (disposed) return
        val next = NativeSettingsRowModel.parse(row)
            ?: throw IllegalArgumentException("Invalid settings row model")
        val nextTheme = NativeSettingsRowTheme.parse(theme)
        val previous = model
        currentAction = onAction
        if (next == previous && nextTheme == this.theme && iconTypeface == this.iconTypeface && uiFont == font) return
        val sameIdentity = previous != null && previous.id == next.id && previous.kind == next.kind &&
            previous.multiline == next.multiline && (next.kind != "draft" ||
            (previous.integer == next.integer && previous.maxChars == next.maxChars))

        if (!sameIdentity) {
            collapseAndClearEditor()
            draftText = next.stringValue
            draftEdited = false
        } else if (!expanded && (next.kind == "number" || next.kind == "text")) {
            draftText = next.stringValue
        }

        model = next
        this.theme = nextTheme
        uiFont = font
        this.iconTypeface = iconTypeface
        valueView.typeface = font ?: baseDetailTypeface
        this.currentStyle = next.style

        titleView.text = next.title
        detailView.setTextIsSelectable(next.selectable)
        detailView.text = next.detail
        detailView.visibility = if (next.detail.isNotEmpty()) View.VISIBLE else View.GONE

        applyVisualStyle(next, nextTheme)

        bindHeaderTrailing(next, nextTheme)
        // Even a null listener can mark the View clickable. Set the final
        // state after binding so read-only rows stay inert on reuse.
        val interactive = next.kind != "info" && next.kind != "draft" && next.enabled
        headerRow.isEnabled = interactive
        headerRow.isClickable = interactive
        headerRow.alpha = if (next.kind == "info" || next.enabled) 1f else 0.5f
        if (next.kind == "draft") {
            editorContainer.visibility = View.VISIBLE
            // A derived value follows silently until the first local edit.
            // After that no render, however late, replaces what was typed.
            // `followUntilEdited` is not part of the identity, so Dart
            // turning it off keeps the same input.
            val follow = sameIdentity && next.followUntilEdited && !draftEdited && next.stringValue != draftText
            updateTextOrNumberEditorState(next, nextTheme, preserveInput = sameIdentity && !follow)
        } else if (expanded && (next.kind == "choice" || next.kind == "number" || next.kind == "text")) {
            if (next.kind == "choice") {
                renderChoiceEditor(next, nextTheme)
            } else {
                updateTextOrNumberEditorState(next, nextTheme, preserveInput = sameIdentity)
            }
        }
    }

    private fun applyVisualStyle(current: NativeSettingsRowModel, t: NativeSettingsRowTheme) {
        headerRow.clipToOutline = false
        val hasIcon = current.icon != null && iconTypeface != null
        val isInfo = current.kind == "info"
        val textLp = textColumn.layoutParams as LayoutParams
        val badgeLp = iconBadge.layoutParams as LayoutParams
        detailView.typeface = if (isInfo && current.mono) Typeface.MONOSPACE else uiFont ?: baseDetailTypeface
        // Keep the state at the start and the model at the end. Let TextView
        // reflow from the original strings on resize, not a pre-truncated copy.
        val lineage = current.style == "lineage"
        detailView.maxLines = if (lineage) 1 else Int.MAX_VALUE
        detailView.ellipsize = if (lineage) TextUtils.TruncateAt.MIDDLE else null

        when (current.style) {
            "search" -> {
                val dark = isDark(t.bg)
                headerRow.background = t.cardStyle?.drawable(headerRow, t.card) ?: roundedFill(
                    withAlpha(if (dark) Color.WHITE else t.fg, if (dark) 0x12 else 0x0D),
                    24,
                )
                headerRow.minimumHeight = dp(44)
                headerRow.setPaddingRelative(dp(if (hasIcon) 6 else 16), dp(8), dp(16), dp(8))
                if (hasIcon) {
                    badgeLp.width = dp(36)
                    badgeLp.height = dp(36)
                    badgeLp.marginEnd = dp(4)
                    iconBadge.layoutParams = badgeLp
                    iconBadge.background = null
                    iconBadge.visibility = View.VISIBLE
                    iconView.typeface = iconTypeface
                    iconView.text = String(Character.toChars(current.icon!!))
                    iconView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 20f)
                    iconView.setTextColor(current.tint ?: t.muted)
                } else {
                    iconBadge.visibility = View.GONE
                }
                titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                titleView.typeface = uiFont ?: baseTitleTypeface
                titleView.setTextColor(t.muted)
                titleView.maxLines = 1
                titleView.ellipsize = TextUtils.TruncateAt.END
                detailView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                detailView.setTextColor(current.detailColor ?: t.muted)
                textLp.marginEnd = 0
                textColumn.layoutParams = textLp
                trailingContainer.visibility = View.GONE
            }
            "overview" -> {
                headerRow.background = null
                headerRow.minimumHeight = dp(84)
                headerRow.setPaddingRelative(dp(16), dp(16), dp(16), dp(16))
                if (hasIcon) {
                    val accent = current.tint ?: t.accent
                    badgeLp.width = dp(52)
                    badgeLp.height = dp(52)
                    badgeLp.marginEnd = dp(14)
                    iconBadge.layoutParams = badgeLp
                    iconBadge.background = roundedFill(withAlpha(accent, 0x24), 26)
                    iconBadge.visibility = View.VISIBLE
                    iconView.typeface = iconTypeface
                    iconView.text = String(Character.toChars(current.icon!!))
                    iconView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 24f)
                    iconView.setTextColor(accent)
                } else {
                    iconBadge.visibility = View.GONE
                }
                titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
                titleView.typeface = Typeface.create(uiFont ?: baseTitleTypeface, Typeface.BOLD)
                titleView.setTextColor(t.fg)
                titleView.maxLines = Int.MAX_VALUE
                titleView.ellipsize = null
                detailView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                detailView.setTextColor(current.detailColor ?: t.muted)
                textLp.marginEnd = dp(12)
                textColumn.layoutParams = textLp
                trailingContainer.visibility = View.VISIBLE
            }
            else -> {
                headerRow.background = null
                headerRow.minimumHeight = dp(if (current.detail.isEmpty()) 52 else 64)
                headerRow.setPaddingRelative(dp(16), dp(6), dp(16), dp(6))
                if (hasIcon) {
                    val accent = current.tint ?: t.accent
                    badgeLp.width = dp(30)
                    badgeLp.height = dp(30)
                    badgeLp.marginEnd = dp(12)
                    iconBadge.layoutParams = badgeLp
                    iconBadge.background = roundedFill(withAlpha(accent, 0x22), 8)
                    iconBadge.visibility = View.VISIBLE
                    iconView.typeface = iconTypeface
                    iconView.text = String(Character.toChars(current.icon!!))
                    iconView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 18f)
                    iconView.setTextColor(accent)
                } else {
                    iconBadge.visibility = View.GONE
                }
                titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                titleView.typeface = uiFont ?: baseTitleTypeface
                titleView.setTextColor(t.fg)
                titleView.maxLines = if (lineage) 1 else Int.MAX_VALUE
                titleView.ellipsize = if (lineage) TextUtils.TruncateAt.END else null
                detailView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                detailView.setTextColor(current.detailColor ?: t.muted)
                textLp.marginEnd = if (isInfo) 0 else dp(12)
                textColumn.layoutParams = textLp
                trailingContainer.visibility = if (isInfo) View.GONE else View.VISIBLE
            }
        }
    }

    private fun bindHeaderTrailing(current: NativeSettingsRowModel, t: NativeSettingsRowTheme) {
        toggleIndicator?.let { trailingContainer.removeView(it) }
        toggleIndicator = null
        chevronView.tintColor = t.muted
        chevronView.expanded = expanded

        when (current.kind) {
            "draft" -> {
                trailingContainer.visibility = View.GONE
                headerRow.contentDescription = null
                headerRow.accessibilityDelegate = null
                headerRow.setOnClickListener(null)
            }
            "toggle", "radio" -> {
                valueView.visibility = View.GONE
                chevronView.visibility = View.GONE
                val radio = current.kind == "radio"
                val indicator = SettingsIndicator(
                    context,
                    checked = current.toggleValue,
                    style = t.switchStyle,
                    ink = if (!current.toggleValue) t.muted else if (radio) t.accent else t.onAccent,
                    track = if (radio) null else if (current.toggleValue) t.accent else withAlpha(t.muted, 0x44),
                ).apply {
                    isClickable = false
                    isFocusable = false
                    isEnabled = current.enabled
                }
                toggleIndicator = indicator
                trailingContainer.addView(indicator)
                indicator.describeRow(
                    headerRow,
                    current.semanticLabel ?: current.title,
                    if (current.semanticLabel != null) "" else current.detail,
                )
                headerRow.setOnClickListener(
                    if (current.enabled) {
                        OnClickListener {
                            if (disposed) return@OnClickListener
                            val latest = model ?: return@OnClickListener
                            if (!latest.enabled) return@OnClickListener
                            // A permission preset may need consent or fail at the host.
                            // Only the next authoritative render selects a radio.
                            if (latest.kind == "radio") {
                                if (!latest.toggleValue) currentAction?.invoke(latest.id, true)
                                return@OnClickListener
                            }
                            // Host-owned choices must not show success before a response.
                            if (latest.awaitConfirmation) {
                                currentAction?.invoke(latest.id, !latest.toggleValue)
                                return@OnClickListener
                            }
                            val changed = latest.copy(toggleValue = !latest.toggleValue)
                            model = changed
                            bindHeaderTrailing(changed, theme)
                            currentAction?.invoke(changed.id, changed.toggleValue)
                        }
                    } else {
                        null
                    },
                )
            }
            "info" -> {
                valueView.visibility = View.GONE
                chevronView.visibility = View.GONE
                trailingContainer.visibility = View.GONE
                headerRow.contentDescription = current.semanticLabel ?: listOf(current.title, current.detail)
                    .filter { it.isNotBlank() }.joinToString(", ")
                headerRow.accessibilityDelegate = null
                headerRow.setOnClickListener(null)
            }
            "action" -> {
                valueView.visibility = View.GONE
                chevronView.visibility = if (current.enabled && current.style != "search") View.VISIBLE else View.GONE
                chevronView.expanded = false
                headerRow.contentDescription = current.semanticLabel ?: listOf(current.title, current.detail)
                    .filter { it.isNotBlank() }.joinToString(", ")
                headerRow.accessibilityDelegate = object : AccessibilityDelegate() {
                    override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                        super.onInitializeAccessibilityNodeInfo(host, info)
                        info.className = Button::class.java.name
                    }
                }
                headerRow.setOnClickListener(
                    if (current.enabled) {
                        OnClickListener {
                            if (disposed) return@OnClickListener
                            val latest = model ?: return@OnClickListener
                            if (!latest.enabled) return@OnClickListener
                            currentAction?.invoke(latest.id, true)
                        }
                    } else {
                        null
                    },
                )
            }
            "choice" -> {
                val summary = current.options.getOrNull(current.choiceIndex).orEmpty()
                valueView.text = summary
                valueView.setTextColor(t.muted)
                valueView.visibility = if (summary.isNotEmpty()) View.VISIBLE else View.GONE
                chevronView.visibility = View.VISIBLE
                headerRow.contentDescription = current.semanticLabel ?: listOf(current.title, summary, current.detail)
                    .filter { it.isNotBlank() }.joinToString(", ")
                headerRow.accessibilityDelegate = null
                headerRow.setOnClickListener(
                    if (current.enabled) OnClickListener { toggleExpanded() } else null,
                )
            }
            else -> {
                valueView.text = current.stringValue
                valueView.setTextColor(t.muted)
                valueView.visibility = if (current.stringValue.isNotEmpty()) View.VISIBLE else View.GONE
                chevronView.visibility = View.VISIBLE
                headerRow.contentDescription = current.semanticLabel ?: listOf(current.title, current.stringValue, current.detail)
                    .filter { it.isNotBlank() }.joinToString(", ")
                headerRow.accessibilityDelegate = null
                headerRow.setOnClickListener(
                    if (current.enabled) OnClickListener { toggleExpanded() } else null,
                )
            }
        }
    }

    internal fun toggleExpanded() {
        if (disposed) return
        val current = model ?: return
        if (!current.enabled) return
        if (current.kind != "choice" && current.kind != "number" && current.kind != "text") return
        if (expanded) {
            collapseAndClearEditor()
            chevronView.expanded = false
            return
        }
        expanded = true
        chevronView.expanded = true
        editorContainer.visibility = View.VISIBLE
        if (current.kind == "choice") {
            renderChoiceEditor(current, theme)
        } else {
            draftText = current.stringValue
            buildTextOrNumberEditor(current, theme)
        }
    }

    private fun renderChoiceEditor(current: NativeSettingsRowModel, t: NativeSettingsRowTheme) {
        editorContainer.removeAllViews()
        activeEditText = null
        activeSaveButton = null
        activeResetButton = null
        activeCancelButton = null

        val list = LinearLayout(context).apply {
            orientation = VERTICAL
        }
        current.options.forEachIndexed { index, option ->
            val selected = index == current.choiceIndex
            val optionRow = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(44)
                setPaddingRelative(dp(12), dp(8), dp(12), dp(8))
                isFocusable = true
                isEnabled = current.enabled
                isClickable = current.enabled
                tag = "option-$index"
                setOnClickListener {
                    if (disposed || !expanded || list.parent !== editorContainer) return@setOnClickListener
                    val latest = model ?: return@setOnClickListener
                    if (!latest.enabled || index !in latest.options.indices) return@setOnClickListener
                    val action = currentAction
                    collapseAndClearEditor()
                    chevronView.expanded = false
                    action?.invoke(latest.id, index)
                }
            }
            val label = TextView(context).apply {
                text = option
                textSize = 14f
                setTextColor(if (selected) t.accent else t.fg)
                setTypeface(uiFont, if (selected) Typeface.BOLD else Typeface.NORMAL)
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
            }
            optionRow.addView(label, LayoutParams(0, WRAP_CONTENT, 1f))
            val radio = SettingsIndicator(
                context,
                checked = selected,
                ink = if (selected) t.accent else t.muted,
                track = null,
            ).apply {
                isClickable = false
                isFocusable = false
                isEnabled = current.enabled
            }
            optionRow.addView(radio)
            optionRow.contentDescription = option
            optionRow.accessibilityDelegate = object : AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.className = RadioButton::class.java.name
                    info.isCheckable = true
                    info.isChecked = selected
                }
            }
            list.addView(optionRow, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        editorContainer.addView(list, LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        val buttons = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.END
            setPaddingRelative(0, dp(8), 0, 0)
        }
        if (current.modified && current.resetLabel.isNotEmpty()) {
            val resetBtn = makeActionButton(current.resetLabel, t.accent, buttonDrawable(Color.TRANSPARENT, withAlpha(t.muted, 0x66)), current.enabled) {
                emitReset()
            }
            activeResetButton = resetBtn
            buttons.addView(resetBtn, LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = dp(8) })
        }
        if (current.cancelLabel.isNotEmpty()) {
            val cancelBtn = makeActionButton(current.cancelLabel, t.fg, buttonDrawable(Color.TRANSPARENT, withAlpha(t.muted, 0x66)), true) {
                collapseAndClearEditor()
                chevronView.expanded = false
            }
            activeCancelButton = cancelBtn
            buttons.addView(cancelBtn, LayoutParams(0, WRAP_CONTENT, 1f))
        }
        if (buttons.childCount > 0) {
            editorContainer.addView(buttons, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
    }

    private fun buildTextOrNumberEditor(current: NativeSettingsRowModel, t: NativeSettingsRowTheme) {
        editorContainer.removeAllViews()
        val watcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (disposed || applyingDraft) return
                draftText = s?.toString().orEmpty()
                val latest = model ?: return
                if (latest.kind == "draft") {
                    draftEdited = true
                    if (latest.enabled) currentAction?.invoke(latest.id, draftText)
                    return
                }
                refreshEditorValidation(latest, theme)
            }
        }
        draftWatcher = watcher

        val edit = EditText(context).apply {
            isSingleLine = !current.multiline
            maxLines = if (current.multiline) 8 else 1
            textSize = 15f
            minimumHeight = dp(44)
            setPaddingRelative(dp(12), dp(8), dp(12), dp(8))
            inputType = if (current.kind == "draft" && current.integer) {
                InputType.TYPE_CLASS_NUMBER
            } else if (current.kind == "number") {
                val base = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_SIGNED
                if (current.integer) base else base or InputType.TYPE_NUMBER_FLAG_DECIMAL
            } else if (current.multiline) {
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            } else {
                InputType.TYPE_CLASS_TEXT
            }
            val action = if (current.multiline) EditorInfo.IME_ACTION_NONE else EditorInfo.IME_ACTION_DONE
            typeface = uiFont
            imeOptions = action or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            current.maxChars?.let { filters = arrayOf(GraphemeLengthFilter(it, isBypassed = { applyingDraft })) }
            applyingDraft = true
            try {
                setText(draftText)
                setSelection(text?.length ?: 0)
            } finally {
                applyingDraft = false
            }
            addTextChangedListener(watcher)
            setOnEditorActionListener { _, actionId, _ ->
                if (current.kind != "draft" && !current.multiline && actionId == EditorInfo.IME_ACTION_DONE) {
                    emitSave()
                    true
                } else {
                    false
                }
            }
        }
        activeEditText = edit
        editorContainer.addView(edit, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        if (current.kind == "draft") {
            updateTextOrNumberEditorState(current, t, preserveInput = true)
            return
        }

        val buttons = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.END
            setPaddingRelative(0, dp(8), 0, 0)
        }
        val cancelBtn = makeActionButton(
            current.cancelLabel.ifEmpty { "Cancel" },
            t.fg,
            buttonDrawable(Color.TRANSPARENT, withAlpha(t.muted, 0x66)),
            true,
        ) {
            collapseAndClearEditor()
            chevronView.expanded = false
        }
        activeCancelButton = cancelBtn
        buttons.addView(cancelBtn, LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = dp(8) })

        if (current.modified && current.resetLabel.isNotEmpty()) {
            val resetBtn = makeActionButton(
                current.resetLabel,
                t.accent,
                buttonDrawable(Color.TRANSPARENT, withAlpha(t.muted, 0x66)),
                current.enabled,
            ) {
                emitReset()
            }
            activeResetButton = resetBtn
            buttons.addView(resetBtn, LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = dp(8) })
        }

        val saveBtn = makeActionButton(
            current.saveLabel.ifEmpty { "Save" },
            t.onAccent,
            buttonDrawable(t.accent),
            current.enabled,
        ) {
            emitSave()
        }
        activeSaveButton = saveBtn
        buttons.addView(saveBtn, LayoutParams(0, WRAP_CONTENT, 1f))

        editorContainer.addView(buttons, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        refreshEditorValidation(current, t)
    }

    private fun updateTextOrNumberEditorState(
        current: NativeSettingsRowModel,
        t: NativeSettingsRowTheme,
        preserveInput: Boolean,
    ) {
        val edit = activeEditText
        if (edit == null) {
            buildTextOrNumberEditor(current, t)
            return
        }
        if (!preserveInput) {
            applyingDraft = true
            try {
                draftText = current.stringValue
                edit.setText(draftText)
                edit.setSelection(edit.text?.length ?: 0)
            } finally {
                applyingDraft = false
            }
        }
        edit.isEnabled = current.enabled
        if (current.kind == "draft") {
            // Local typing can be ahead of its Dart echo. After a local edit
            // a same-epoch rebind must preserve composing text and selection.
            edit.hint = current.hint.ifEmpty { current.title }
            edit.setHintTextColor(t.muted)
            edit.setTextColor(t.fg)
            edit.typeface = if (current.mono) Typeface.MONOSPACE else uiFont
            edit.background = inputDrawable(t.bg, withAlpha(t.muted, 0x80), 1f)
            return
        }
        activeCancelButton?.apply {
            setTypeface(uiFont, Typeface.BOLD)
            background = buttonDrawable(Color.TRANSPARENT, withAlpha(t.muted, 0x66))
            setTextColor(t.fg)
        }
        activeResetButton?.setTypeface(uiFont, Typeface.BOLD)
        activeSaveButton?.setTypeface(uiFont, Typeface.BOLD)
        activeCancelButton?.text = current.cancelLabel.ifEmpty { "Cancel" }
        activeSaveButton?.text = current.saveLabel.ifEmpty { "Save" }
        activeResetButton?.apply {
            text = current.resetLabel
            background = buttonDrawable(Color.TRANSPARENT, withAlpha(t.muted, 0x66))
            setTextColor(t.accent)
            isEnabled = current.enabled
            isClickable = current.enabled
            visibility = if (current.modified && current.resetLabel.isNotEmpty()) View.VISIBLE else View.GONE
        }
        refreshEditorValidation(current, t)
    }

    private fun refreshEditorValidation(current: NativeSettingsRowModel, t: NativeSettingsRowTheme) {
        val edit = activeEditText ?: return
        val saveBtn = activeSaveButton ?: return
        val valid = current.kind != "number" || current.isValidNumber(draftText)
        val borderColor = when {
            !valid -> t.danger
            else -> withAlpha(t.muted, 0x80)
        }
        edit.typeface = uiFont
        edit.setTextColor(t.fg)
        edit.background = inputDrawable(t.bg, borderColor, if (valid) 1f else 1.5f)
        val canSave = current.enabled && valid
        saveBtn.isEnabled = canSave
        saveBtn.isClickable = canSave
        saveBtn.setTextColor(if (canSave) t.onAccent else t.muted)
        saveBtn.background = buttonDrawable(if (canSave) t.accent else withAlpha(t.muted, 0x33))
        saveBtn.alpha = if (canSave) 1f else 0.7f
    }

    private fun makeActionButton(
        label: String,
        ink: Int,
        bg: Drawable,
        enabled: Boolean,
        onClick: () -> Unit,
    ): TextView = TextView(context).apply {
        text = label
        textSize = 13f
        setTypeface(uiFont, Typeface.BOLD)
        setTextColor(ink)
        background = bg
        gravity = Gravity.CENTER
        minimumHeight = dp(36)
        setPaddingRelative(dp(6), dp(6), dp(6), dp(6))
        isFocusable = true
        isEnabled = enabled
        isClickable = enabled
        accessibilityDelegate = object : AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = Button::class.java.name
            }
        }
        setOnClickListener { if (!disposed && isEnabled && (parent as? View)?.parent === editorContainer) onClick() }
    }

    private fun emitSave() {
        if (disposed) return
        val latest = model ?: return
        if (!latest.enabled) return
        val payload = if (latest.kind == "number") {
            if (!latest.isValidNumber(draftText)) return
            draftText.trim()
        } else {
            draftText
        }
        val action = currentAction
        collapseAndClearEditor()
        chevronView.expanded = false
        action?.invoke(latest.id, payload)
    }

    private fun emitReset() {
        if (disposed) return
        val latest = model ?: return
        if (!latest.enabled || !latest.modified) return
        val action = currentAction
        collapseAndClearEditor()
        chevronView.expanded = false
        action?.invoke(latest.id, mapOf("reset" to true))
    }

    private fun collapseAndClearEditor() {
        expanded = false
        activeEditText?.let { edit ->
            draftWatcher?.let { edit.removeTextChangedListener(it) }
            edit.setOnEditorActionListener(null)
        }
        draftWatcher = null
        activeEditText = null
        activeSaveButton = null
        activeResetButton = null
        activeCancelButton = null
        editorContainer.removeAllViews()
        editorContainer.visibility = View.GONE
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        when (currentStyle) {
            "overview" -> {
                titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
                detailView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                iconView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 24f)
            }
            "search" -> {
                titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                detailView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                iconView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 20f)
            }
            else -> {
                titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                detailView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                iconView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 18f)
            }
        }
        valueView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        requestLayout()
    }

    fun dispose() {
        disposed = true
        currentAction = null
        headerRow.setOnClickListener(null)
        collapseAndClearEditor()
    }
}

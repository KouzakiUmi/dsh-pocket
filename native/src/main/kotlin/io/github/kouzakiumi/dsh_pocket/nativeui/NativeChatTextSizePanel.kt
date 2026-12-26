package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.Context
import android.content.res.Configuration
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.Editable
import android.text.InputType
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

/**
 * Validated, codec-safe payload for [NativeChatTextSizePanel].
 *
 * Persistence (`SharedPreferences`), validation on commit, draft caching,
 * sheet dismissal, and duplicate-tap suppression stay owned by Dart.
 */
internal data class NativeChatTextSizeModel(
    val viewEpoch: Int,
    val draft: String,
    val initialSize: Double,
    val base: Double,
    val min: Int,
    val max: Int,
    val systemSize: Double,
    val range: String,
    val previewTitle: String,
    val previewText: String,
    val reset: String,
    val cancel: String,
    val save: String,
    val title: String,
    val fg: Int,
    val muted: Int,
    val card: Int,
    val accent: Int,
    val onAccent: Int,
    val error: Int,
) {
    fun parseValidSize(rawDraft: String): Double? {
        val input = rawDraft.trim()
        if (!NUMBER_PATTERN.matches(input)) return null
        val size = input.toDoubleOrNull() ?: return null
        if (!size.isFinite()) return null
        val scale = size / base
        return size.takeIf {
            scale.isFinite() && scale >= min.toDouble() / base && scale <= max.toDouble() / base
        }
    }

    fun previewDp(rawDraft: String): Double {
        val size = parseValidSize(rawDraft) ?: initialSize
        return systemSize * (size / base)
    }

    companion object {
        private const val MAX_LABEL_LENGTH = 2048
        private val NUMBER_PATTERN = Regex("^\\d+(?:\\.\\d+)?$")

        fun formatSize(value: Double): String {
            val raw = value.toString()
            return if (raw.endsWith(".0")) raw.dropLast(2) else raw
        }

        private fun parseColor(map: Map<*, *>, key: String): Int? = when (val value = map[key]) {
            is Int -> value
            is Long -> value.takeIf { it in 0..0xffffffffL }?.toInt()
            else -> null
        }

        private fun parsePositiveDouble(map: Map<*, *>, key: String): Double? {
            val value = when (val raw = map[key]) {
                is Double -> raw
                is Float -> raw.toDouble()
                is Int -> raw.toDouble()
                is Long -> raw.toDouble()
                else -> return null
            }
            return value.takeIf { it.isFinite() && it > 0.0 }
        }

        private fun parseRequiredText(map: Map<*, *>, key: String): String? =
            (map[key] as? String)?.takeIf { it.isNotBlank() && it.length <= MAX_LABEL_LENGTH }

        fun parse(value: Any?): NativeChatTextSizeModel? {
            val map = value as? Map<*, *> ?: return null
            val viewEpoch = (map["viewEpoch"] as? Int)?.takeIf { it >= 1 } ?: return null
            val draft = map["draft"] as? String ?: return null
            val initialSize = parsePositiveDouble(map, "initialSize") ?: return null
            val base = parsePositiveDouble(map, "base") ?: return null
            val min = (map["min"] as? Int)?.takeIf { it > 0 } ?: return null
            val max = (map["max"] as? Int)?.takeIf { it >= min } ?: return null
            val systemSize = parsePositiveDouble(map, "systemSize") ?: return null
            val range = parseRequiredText(map, "range") ?: return null
            val previewTitle = parseRequiredText(map, "previewTitle") ?: return null
            val previewText = parseRequiredText(map, "previewText") ?: return null
            val reset = parseRequiredText(map, "reset") ?: return null
            val cancel = parseRequiredText(map, "cancel") ?: return null
            val save = parseRequiredText(map, "save") ?: return null
            val title = parseRequiredText(map, "title") ?: return null
            val fg = parseColor(map, "fg") ?: return null
            val muted = parseColor(map, "muted") ?: return null
            val card = parseColor(map, "card") ?: return null
            val accent = parseColor(map, "accent") ?: return null
            val onAccent = parseColor(map, "onAccent") ?: return null
            val error = parseColor(map, "error") ?: return null
            return NativeChatTextSizeModel(
                viewEpoch = viewEpoch,
                draft = draft,
                initialSize = initialSize,
                base = base,
                min = min,
                max = max,
                systemSize = systemSize,
                range = range,
                previewTitle = previewTitle,
                previewText = previewText,
                reset = reset,
                cancel = cancel,
                save = save,
                title = title,
                fg = fg,
                muted = muted,
                card = card,
                accent = accent,
                onAccent = onAccent,
                error = error,
            )
        }
    }
}

/**
 * Simple two-child wrapping row that aligns start/end when both children fit
 * and stacks vertically on narrow screens or large font scales, honoring RTL.
 */
private class SpaceBetweenWrapRow(
    context: Context,
    private val first: View,
    private val second: View,
    private val horizontalGapPx: Int,
    private val verticalGapPx: Int,
) : ViewGroup(context) {
    private var stacked = false

    init {
        addView(first)
        addView(second)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val widthMode = MeasureSpec.getMode(widthMeasureSpec)
        val widthSize = MeasureSpec.getSize(widthMeasureSpec)
        val maxContentWidth = if (widthMode == MeasureSpec.UNSPECIFIED) {
            Int.MAX_VALUE
        } else {
            max(0, widthSize - paddingStart - paddingEnd)
        }
        val childWidthSpec = if (widthMode == MeasureSpec.UNSPECIFIED) {
            MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        } else {
            MeasureSpec.makeMeasureSpec(maxContentWidth, MeasureSpec.AT_MOST)
        }
        val childHeightSpec = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)

        first.measure(childWidthSpec, childHeightSpec)
        second.measure(childWidthSpec, childHeightSpec)

        val singleRowWidth = first.measuredWidth + horizontalGapPx + second.measuredWidth
        stacked = widthMode != MeasureSpec.UNSPECIFIED && singleRowWidth > maxContentWidth

        val contentWidth: Int
        val contentHeight: Int
        if (stacked) {
            contentWidth = max(first.measuredWidth, second.measuredWidth)
            contentHeight = first.measuredHeight + verticalGapPx + second.measuredHeight
        } else {
            contentWidth = if (widthMode == MeasureSpec.EXACTLY) maxContentWidth else singleRowWidth
            contentHeight = max(first.measuredHeight, second.measuredHeight)
        }

        val resolvedWidth = resolveSize(contentWidth + paddingStart + paddingEnd, widthMeasureSpec)
        val resolvedHeight = resolveSize(contentHeight + paddingTop + paddingBottom, heightMeasureSpec)
        setMeasuredDimension(resolvedWidth, resolvedHeight)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val isRtl = layoutDirection == View.LAYOUT_DIRECTION_RTL
        val startEdge = paddingLeft
        val endEdge = (r - l) - paddingRight
        val topEdge = paddingTop
        val contentHeight = max(0, (b - t) - paddingTop - paddingBottom)

        if (stacked) {
            val firstLeft = if (isRtl) endEdge - first.measuredWidth else startEdge
            first.layout(firstLeft, topEdge, firstLeft + first.measuredWidth, topEdge + first.measuredHeight)
            val secondTop = topEdge + first.measuredHeight + verticalGapPx
            val secondLeft = if (isRtl) endEdge - second.measuredWidth else startEdge
            second.layout(secondLeft, secondTop, secondLeft + second.measuredWidth, secondTop + second.measuredHeight)
        } else {
            val firstTop = topEdge + (contentHeight - first.measuredHeight) / 2
            val secondTop = topEdge + (contentHeight - second.measuredHeight) / 2
            if (isRtl) {
                val firstLeft = endEdge - first.measuredWidth
                first.layout(firstLeft, firstTop, endEdge, firstTop + first.measuredHeight)
                second.layout(startEdge, secondTop, startEdge + second.measuredWidth, secondTop + second.measuredHeight)
            } else {
                first.layout(startEdge, firstTop, startEdge + first.measuredWidth, firstTop + first.measuredHeight)
                val secondLeft = endEdge - second.measuredWidth
                second.layout(secondLeft, secondTop, endEdge, secondTop + second.measuredHeight)
            }
        }
    }
}

/**
 * Android-native chat text size editor (`dsh/native/chat_text_size`).
 *
 * Flutter supplies height constraints and keyboard avoidance; this view owns
 * native scrolling, decimal numeric editing with initial select-all and soft
 * keyboard request, live validation, dp-based preview scaling, reset/cancel/save
 * actions, RTL mirroring, dynamic font scaling, and TalkBack semantics.
 *
 * Buttons are never permanently locked after taps; Dart caches drafts on
 * `changed`, deduplicates actions, validates `save`, and dismisses the sheet.
 */
class NativeChatTextSizePanel(
    context: Context,
    private val action: (String, Map<String, Any>) -> Unit,
) : LinearLayout(context) {

    private var model: NativeChatTextSizeModel? = null
    private var applyingText: Boolean = false
    private var pendingInitialFocus: Boolean = false
    private var disposed: Boolean = false

    internal val scrollView: ScrollView
    private val scrollingBody = LinearLayout(context).apply { orientation = VERTICAL }
    internal val titleView: TextView
    private val inputCard: LinearLayout
    internal val editText: EditText
    internal val rangeView: TextView
    internal val previewTitleView: TextView
    internal val resetButton: TextView
    private val previewCard: LinearLayout
    internal val previewTextView: TextView
    internal val bottomBar: LinearLayout
    internal val cancelButton: TextView
    internal val saveButton: TextView

    private val showKeyboardRunnable = Runnable {
        if (!disposed && isAttachedToWindow) {
            editText.requestFocus()
            val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.showSoftInput(editText, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    private val textWatcher = object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
        override fun afterTextChanged(s: Editable?) {
            if (disposed || applyingText) return
            val current = model ?: return
            val nextDraft = s?.toString() ?: ""
            updateValidationUi(current, nextDraft)
            action("changed", mapOf("viewEpoch" to current.viewEpoch, "draft" to nextDraft))
        }
    }

    init {
        orientation = VERTICAL
        layoutParams = LayoutParams(MATCH_PARENT, MATCH_PARENT)

        scrollView = ScrollView(context).apply {
            isFillViewport = false
            isVerticalScrollBarEnabled = true
        }
        val content = LinearLayout(context).apply {
            orientation = VERTICAL
            setPaddingRelative(dp(20), dp(4), dp(20), dp(8))
        }

        titleView = TextView(context).apply {
            textSize = 20f
            setTypeface(typeface, Typeface.BOLD)
            setLineSpacing(dp(1).toFloat(), 1.12f)
            gravity = Gravity.START
            accessibilityDelegate = object : AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        info.isHeading = true
                    }
                }
            }
        }
        content.addView(
            titleView,
            LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                bottomMargin = dp(12)
            },
        )

        inputCard = LinearLayout(context).apply {
            orientation = VERTICAL
            clipToOutline = true
        }
        editText = EditText(context).apply {
            id = View.generateViewId()
            background = null
            isSingleLine = true
            maxLines = 1
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            // Request a decimal keyboard without a DigitsKeyListener: filtering
            // a paste like "1e1" into "11" would silently change its meaning.
            setRawInputType(InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL)
            imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            textSize = 16f
            minimumHeight = dp(48)
            setPaddingRelative(dp(14), dp(12), dp(14), dp(12))
            setSelectAllOnFocus(true)
            addTextChangedListener(textWatcher)
            setOnFocusChangeListener { _, _ ->
                if (!disposed) {
                    val current = model ?: return@setOnFocusChangeListener
                    val draft = text?.toString() ?: ""
                    updateInputBorder(current, current.parseValidSize(draft) != null)
                }
            }
        }
        titleView.labelFor = editText.id
        inputCard.addView(editText, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        content.addView(inputCard, LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        rangeView = TextView(context).apply {
            textSize = 12f
            setLineSpacing(dp(1).toFloat(), 1.1f)
            gravity = Gravity.START
            setPaddingRelative(dp(4), dp(6), dp(4), 0)
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        content.addView(rangeView, LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        previewTitleView = TextView(context).apply {
            textSize = 14f
            setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            setPaddingRelative(dp(4), dp(4), dp(4), dp(4))
            accessibilityDelegate = object : AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        info.isHeading = true
                    }
                }
            }
        }
        resetButton = actionButton(::handleResetTap, compact = true)
        val previewHeader = SpaceBetweenWrapRow(
            context,
            first = previewTitleView,
            second = resetButton,
            horizontalGapPx = dp(8),
            verticalGapPx = dp(4),
        )
        content.addView(
            previewHeader,
            LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                topMargin = dp(8)
                bottomMargin = dp(4)
            },
        )

        previewCard = LinearLayout(context).apply {
            orientation = VERTICAL
            clipToOutline = true
            setPaddingRelative(dp(14), dp(12), dp(14), dp(12))
        }
        previewTextView = TextView(context).apply {
            gravity = Gravity.START
            setLineSpacing(0f, 1.3f)
        }
        previewCard.addView(previewTextView, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        content.addView(previewCard, LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        scrollingBody.addView(content, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        scrollView.addView(scrollingBody, MATCH_PARENT, WRAP_CONTENT)
        addView(scrollView, LayoutParams(MATCH_PARENT, 0, 1f))

        bottomBar = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPaddingRelative(dp(20), dp(12), dp(20), dp(12))
        }
        cancelButton = actionButton(::handleCancelTap)
        saveButton = actionButton(::handleSaveTap)
        bottomBar.addView(
            cancelButton,
            LayoutParams(0, WRAP_CONTENT, 1f).apply {
                marginEnd = dp(6)
            },
        )
        bottomBar.addView(
            saveButton,
            LayoutParams(0, WRAP_CONTENT, 1f).apply {
                marginStart = dp(6)
            },
        )
        addView(bottomBar, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        // Only pin the actions if at least one touch target remains for editing.
        // Measure the actual labels so large fonts and translations count too.
        bottomBar.measure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        val short = MeasureSpec.getMode(heightMeasureSpec) != MeasureSpec.UNSPECIFIED &&
            MeasureSpec.getSize(heightMeasureSpec) < bottomBar.measuredHeight + dp(48)
        val parent = if (short) scrollingBody else this
        if (bottomBar.parent !== parent) {
            (bottomBar.parent as ViewGroup).removeView(bottomBar)
            parent.addView(bottomBar, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    private fun actionButton(onTap: () -> Unit, compact: Boolean = false) = TextView(context).apply {
        textSize = if (compact) 14f else 15f
        setTypeface(typeface, Typeface.BOLD)
        gravity = Gravity.CENTER
        minimumHeight = dp(48)
        val vertical = dp(if (compact) 8 else 10)
        setPaddingRelative(dp(12), vertical, dp(12), vertical)
        isFocusable = true
        accessibilityDelegate = object : AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = Button::class.java.name
            }
        }
        setOnClickListener { onTap() }
    }

    private fun dp(value: Int) = (resources.displayMetrics.density * value).roundToInt()

    private fun withAlpha(color: Int, alpha: Int): Int =
        (color and 0x00FFFFFF) or (alpha.coerceIn(0, 255) shl 24)

    private var cardStyle: NativeCardStyle? = null

    private fun inputCardDrawable(fill: Int, stroke: Int, strokeDp: Float) = cardStyle?.control(this, fill, stroke, strokeDp) ?: GradientDrawable().apply {
        cornerRadius = dp(14).toFloat()
        setColor(fill)
        setStroke(max(1, (resources.displayMetrics.density * strokeDp).roundToInt()), stroke)
    }

    private fun previewCardDrawable(fill: Int) = GradientDrawable().apply {
        cornerRadius = dp(22).toFloat()
        setColor(fill)
    }

    private fun outlineButtonDrawable(stroke: Int) = cardStyle?.control(this, 0, stroke, 1f) ?: GradientDrawable().apply {
        cornerRadius = dp(24).toFloat()
        setColor(0x00000000)
        setStroke(max(1, (resources.displayMetrics.density * 1f).roundToInt()), stroke)
    }

    private fun filledButtonDrawable(fill: Int) = cardStyle?.control(this, fill) ?: GradientDrawable().apply {
        cornerRadius = dp(24).toFloat()
        setColor(fill)
    }

    fun render(data: Map<*, *>, previewFace: Typeface = Typeface.DEFAULT, font: Typeface = Typeface.DEFAULT) {
        if (disposed) return
        val next = NativeChatTextSizeModel.parse(data)
            ?: throw IllegalArgumentException("Invalid chat text size model")
        val activeEpoch = model?.viewEpoch ?: 0
        if (next.viewEpoch < activeEpoch) return
        val isNewEpoch = next.viewEpoch > activeEpoch
        model = next
        cardStyle = NativeCardStyle.from(data)

        titleView.setTypeface(font, Typeface.BOLD)
        rangeView.typeface = font
        previewTitleView.setTypeface(font, Typeface.BOLD)
        resetButton.setTypeface(font, Typeface.BOLD)
        cancelButton.setTypeface(font, Typeface.BOLD)
        saveButton.setTypeface(font, Typeface.BOLD)
        titleView.text = next.title
        titleView.setTextColor(next.fg)

        editText.setTextColor(next.fg)
        editText.setHintTextColor(next.muted)

        rangeView.text = next.range

        previewTitleView.text = next.previewTitle
        previewTitleView.setTextColor(next.fg)

        resetButton.text = next.reset
        resetButton.setTextColor(next.accent)

        previewCard.background = cardStyle?.drawable(previewCard, next.card) ?: previewCardDrawable(next.card)
        previewTextView.typeface = previewFace
        previewTextView.text = next.previewText
        previewTextView.setTextColor(next.fg)

        cancelButton.text = next.cancel
        cancelButton.setTextColor(next.fg)
        cancelButton.background = outlineButtonDrawable(withAlpha(next.muted, 128))
        cancelButton.isEnabled = true
        cancelButton.isClickable = true

        saveButton.text = next.save

        // A theme or keyboard update may be in flight while the user types.
        // Only a fresh view or route restoration owns the initial draft.
        if (isNewEpoch) selectDraft(next.draft)
        val currentDraft = editText.text?.toString() ?: next.draft
        updateValidationUi(next, currentDraft)

        if (isNewEpoch) {
            requestInitialFocusAndKeyboard()
        }
    }

    private fun selectDraft(text: String) {
        applyingText = true
        try {
            if (editText.text.toString() != text) editText.setText(text)
            editText.selectAll()
        } finally {
            applyingText = false
        }
    }

    private fun updateInputBorder(current: NativeChatTextSizeModel, isValid: Boolean) {
        val strokeColor = when {
            !isValid -> current.error
            editText.hasFocus() -> current.accent
            else -> withAlpha(current.muted, 96)
        }
        val strokeDp = if (!isValid || editText.hasFocus()) 1.5f else 1f
        inputCard.background = inputCardDrawable(current.card, strokeColor, strokeDp)
    }

    private fun updateValidationUi(current: NativeChatTextSizeModel, draft: String) {
        val valid = current.parseValidSize(draft) != null
        updateInputBorder(current, valid)
        rangeView.setTextColor(if (valid) current.muted else current.error)

        // systemSize already carries the nonlinear system curve for base size.
        val previewDp = current.previewDp(draft)
        previewTextView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, previewDp.toFloat())

        saveButton.isEnabled = valid
        saveButton.isClickable = valid
        saveButton.setTextColor(if (valid) current.onAccent else current.muted)
        saveButton.background = filledButtonDrawable(
            if (valid) current.accent else withAlpha(current.muted, 44),
        )
        saveButton.alpha = if (valid) 1f else 0.75f
    }

    private fun requestInitialFocusAndKeyboard() {
        editText.requestFocus()
        if (isAttachedToWindow) {
            pendingInitialFocus = false
            removeCallbacks(showKeyboardRunnable)
            post(showKeyboardRunnable)
        } else {
            pendingInitialFocus = true
        }
    }

    private fun handleResetTap() {
        if (disposed) return
        val current = model ?: return
        val resetText = NativeChatTextSizeModel.formatSize(current.base)
        val previous = editText.text?.toString() ?: ""
        selectDraft(resetText)
        updateValidationUi(current, resetText)
        if (previous != resetText) {
            action("changed", mapOf("viewEpoch" to current.viewEpoch, "draft" to resetText))
        }
    }

    private fun handleCancelTap() {
        if (disposed) return
        val current = model ?: return
        action("cancel", mapOf("viewEpoch" to current.viewEpoch))
    }

    private fun handleSaveTap() {
        if (disposed) return
        val current = model ?: return
        val draft = editText.text?.toString() ?: ""
        if (current.parseValidSize(draft) == null) return
        action("save", mapOf("viewEpoch" to current.viewEpoch, "draft" to draft))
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
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
        editText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        rangeView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        previewTitleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        resetButton.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        cancelButton.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        saveButton.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        model?.let { current ->
            val draft = editText.text?.toString() ?: current.draft
            previewTextView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, current.previewDp(draft).toFloat())
        }
        requestLayout()
    }

    fun dispose() {
        disposed = true
        pendingInitialFocus = false
        removeCallbacks(showKeyboardRunnable)
        editText.removeTextChangedListener(textWatcher)
        editText.onFocusChangeListener = null
        resetButton.setOnClickListener(null)
        cancelButton.setOnClickListener(null)
        saveButton.setOnClickListener(null)
    }
}

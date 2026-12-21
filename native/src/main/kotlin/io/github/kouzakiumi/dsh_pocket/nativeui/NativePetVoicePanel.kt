package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Validated payload for [NativePetVoicePanel].
 *
 * Recording, speech recognition, microphone permissions, and dismissal live
 * on the Dart / service side; this panel renders only the compact editor UI.
 */
internal data class NativePetVoiceModel(
    val viewEpoch: Int,
    val text: String,
    val title: String,
    val message: String,
    val returnLabel: String,
    val actionLabel: String,
    val editable: Boolean,
    val actionEnabled: Boolean,
    val bg: Int,
    val fg: Int,
    val muted: Int,
    val accent: Int,
    val onAccent: Int,
) {
    companion object {
        private const val MAX_LABEL_LENGTH = 2048

        private fun parseColor(map: Map<*, *>, key: String): Int? = when (val value = map[key]) {
            is Int -> value
            is Long -> value.takeIf { it in 0..0xffffffffL }?.toInt()
            else -> null
        }

        private fun parseRequiredText(map: Map<*, *>, key: String): String? =
            (map[key] as? String)?.takeIf { it.isNotBlank() && it.length <= MAX_LABEL_LENGTH }

        fun parse(value: Any?): NativePetVoiceModel? {
            val map = value as? Map<*, *> ?: return null
            val viewEpoch = (map["viewEpoch"] as? Int)?.takeIf { it >= 1 } ?: return null
            val text = map["text"] as? String ?: return null
            val title = parseRequiredText(map, "title") ?: return null
            val message = map["message"] as? String ?: return null
            val returnLabel = parseRequiredText(map, "returnLabel") ?: return null
            val actionLabel = parseRequiredText(map, "actionLabel") ?: return null
            val editable = map["editable"] as? Boolean ?: return null
            val actionEnabled = map["actionEnabled"] as? Boolean ?: return null
            val bg = parseColor(map, "bg") ?: return null
            val fg = parseColor(map, "fg") ?: return null
            val muted = parseColor(map, "muted") ?: return null
            val accent = parseColor(map, "accent") ?: return null
            val onAccent = parseColor(map, "onAccent") ?: return null
            return NativePetVoiceModel(
                viewEpoch = viewEpoch,
                text = text,
                title = title,
                message = message,
                returnLabel = returnLabel,
                actionLabel = actionLabel,
                editable = editable,
                actionEnabled = actionEnabled,
                bg = bg,
                fg = fg,
                muted = muted,
                accent = accent,
                onAccent = onAccent,
            )
        }
    }
}

private class PetVoiceActionRow(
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
        val maxWidth = when (MeasureSpec.getMode(widthMeasureSpec)) {
            MeasureSpec.UNSPECIFIED -> Int.MAX_VALUE
            else -> MeasureSpec.getSize(widthMeasureSpec)
        }
        val childSpec = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        first.measure(childSpec, childSpec)
        second.measure(childSpec, childSpec)
        val combinedWidth = first.measuredWidth + horizontalGapPx + second.measuredWidth
        stacked = maxWidth != Int.MAX_VALUE && combinedWidth > maxWidth
        if (stacked) {
            val wSpec = MeasureSpec.makeMeasureSpec(maxWidth, MeasureSpec.AT_MOST)
            first.measure(wSpec, childSpec)
            second.measure(wSpec, childSpec)
            val width = max(first.measuredWidth, second.measuredWidth)
            val height = first.measuredHeight + verticalGapPx + second.measuredHeight
            setMeasuredDimension(resolveSize(width, widthMeasureSpec), resolveSize(height, heightMeasureSpec))
        } else {
            val width = if (maxWidth == Int.MAX_VALUE) combinedWidth else maxWidth
            val height = max(first.measuredHeight, second.measuredHeight)
            setMeasuredDimension(resolveSize(width, widthMeasureSpec), resolveSize(height, heightMeasureSpec))
        }
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        val width = right - left
        val rtl = layoutDirection == View.LAYOUT_DIRECTION_RTL
        if (stacked) {
            val firstLeft = if (rtl) width - first.measuredWidth else 0
            val secondLeft = if (rtl) width - second.measuredWidth else 0
            first.layout(firstLeft, 0, firstLeft + first.measuredWidth, first.measuredHeight)
            val secondTop = first.measuredHeight + verticalGapPx
            second.layout(secondLeft, secondTop, secondLeft + second.measuredWidth, secondTop + second.measuredHeight)
        } else {
            val height = bottom - top
            val firstTop = (height - first.measuredHeight) / 2
            val secondTop = (height - second.measuredHeight) / 2
            if (rtl) {
                first.layout(width - first.measuredWidth, firstTop, width, firstTop + first.measuredHeight)
                second.layout(0, secondTop, second.measuredWidth, secondTop + second.measuredHeight)
            } else {
                first.layout(0, firstTop, first.measuredWidth, firstTop + first.measuredHeight)
                val secondLeft = width - second.measuredWidth
                second.layout(secondLeft, secondTop, width, secondTop + second.measuredHeight)
            }
        }
    }
}

/**
 * Compact Android-native overlay voice dialog panel (`dsh/native/pet_voice`).
 *
 * Geometry is capped at 320dp × 360dp with vertical scrolling for long messages
 * or large font scales. This view never accesses the microphone.
 */
class NativePetVoicePanel(
    context: Context,
    private val action: (String, Map<String, Any>) -> Unit,
) : FrameLayout(context) {
    internal val scrollView: ScrollView
    internal val titleView: TextView
    internal val editText: EditText
    internal val messageView: TextView
    internal val returnButton: Button
    internal val actionButton: Button

    private var current: NativePetVoiceModel? = null
    private var readySentForEpoch: Int? = null
    private var disposed = false

    init {
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val pad = dp(20)
            setPadding(pad, pad, pad, dp(16))
        }

        titleView = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            typeface = Typeface.create(typeface, Typeface.BOLD)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        }

        editText = EditText(context).apply {
            id = View.generateViewId()
            minLines = 2
            maxLines = 4
            isSingleLine = false
            gravity = Gravity.TOP or Gravity.START
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            inputType = InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            isVerticalScrollBarEnabled = true
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            val hPad = dp(12)
            val vPad = dp(10)
            setPadding(hPad, vPad, hPad, vPad)
            setOnTouchListener { view, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                        if (view.canScrollVertically(1) || view.canScrollVertically(-1)) {
                            view.parent?.requestDisallowInterceptTouchEvent(true)
                        }
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        view.parent?.requestDisallowInterceptTouchEvent(false)
                    }
                }
                false
            }
        }
        titleView.labelFor = editText.id

        messageView = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            visibility = View.GONE
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }

        returnButton = Button(context).apply {
            isAllCaps = false
            minWidth = dp(48)
            minHeight = dp(48)
            minimumWidth = dp(48)
            minimumHeight = dp(48)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            background = null
            setOnClickListener { emitTextAction("close") }
        }

        actionButton = Button(context).apply {
            isAllCaps = false
            minWidth = dp(48)
            minHeight = dp(48)
            minimumWidth = dp(48)
            minimumHeight = dp(48)
            setPadding(dp(18), dp(8), dp(18), dp(8))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setOnClickListener {
                if (current?.actionEnabled == true) emitTextAction("toggle")
            }
        }

        val actionsRow = PetVoiceActionRow(
            context = context,
            first = returnButton,
            second = actionButton,
            horizontalGapPx = dp(12),
            verticalGapPx = dp(8),
        )

        content.addView(
            titleView,
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(12) },
        )
        content.addView(
            editText,
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT),
        )
        content.addView(
            messageView,
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(12) },
        )
        content.addView(
            actionsRow,
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(16) },
        )

        scrollView = ScrollView(context).apply {
            isFillViewport = false
            isVerticalScrollBarEnabled = true
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            addView(content, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        addView(scrollView, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val maxWidth = dp(MAX_WIDTH_DP)
        val maxHeight = dp(MAX_HEIGHT_DP)
        val widthMode = MeasureSpec.getMode(widthMeasureSpec)
        val widthSize = MeasureSpec.getSize(widthMeasureSpec)
        val cappedWidthSpec = when (widthMode) {
            MeasureSpec.UNSPECIFIED -> MeasureSpec.makeMeasureSpec(maxWidth, MeasureSpec.AT_MOST)
            MeasureSpec.AT_MOST -> MeasureSpec.makeMeasureSpec(min(widthSize, maxWidth), MeasureSpec.AT_MOST)
            else -> MeasureSpec.makeMeasureSpec(min(widthSize, maxWidth), MeasureSpec.EXACTLY)
        }
        val heightMode = MeasureSpec.getMode(heightMeasureSpec)
        val heightSize = MeasureSpec.getSize(heightMeasureSpec)
        val cappedHeightSpec = when (heightMode) {
            MeasureSpec.UNSPECIFIED -> MeasureSpec.makeMeasureSpec(maxHeight, MeasureSpec.AT_MOST)
            MeasureSpec.AT_MOST -> MeasureSpec.makeMeasureSpec(min(heightSize, maxHeight), MeasureSpec.AT_MOST)
            else -> MeasureSpec.makeMeasureSpec(min(heightSize, maxHeight), MeasureSpec.EXACTLY)
        }
        super.onMeasure(cappedWidthSpec, cappedHeightSpec)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        emitReadyIfNeeded()
    }

    fun render(data: Map<*, *>, font: Typeface = Typeface.DEFAULT) {
        if (disposed) return
        val next = NativePetVoiceModel.parse(data)
            ?: throw IllegalArgumentException("Invalid pet voice panel model")
        val previous = current
        val epochChanged = previous == null || previous.viewEpoch != next.viewEpoch
        current = next
        val style = NativeCardStyle.from(data)
        titleView.setTypeface(font, Typeface.BOLD)
        editText.typeface = font
        messageView.typeface = font
        returnButton.typeface = font
        actionButton.typeface = font

        clipToOutline = style != null
        background = style?.drawable(this, next.bg) ?: GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(20).toFloat()
            setColor(next.bg)
        }

        titleView.text = next.title
        titleView.setTextColor(next.fg)

        // Never overwrite active user input during same-epoch re-renders.
        // Only sync on initial render, epoch change, when editing is disabled,
        // or when transitioning back from non-editable to editable.
        val shouldSyncText = epochChanged || !next.editable || previous?.editable == false
        if (shouldSyncText && editText.text?.toString() != next.text) {
            editText.setText(next.text)
            editText.setSelection(next.text.length)
        }
        editText.isEnabled = next.editable
        editText.isFocusable = next.editable
        editText.isFocusableInTouchMode = next.editable
        editText.setTextColor(if (next.editable) next.fg else next.muted)
        val fieldFill = withAlpha(next.fg, if (next.editable) 0.04f else 0.02f)
        val fieldStroke = if (next.editable) withAlpha(next.accent, 0.55f) else withAlpha(next.muted, 0.3f)
        editText.background = style?.control(editText, fieldFill, fieldStroke, 1f) ?: GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(12).toFloat()
            setColor(fieldFill)
            setStroke(max(1, dp(1)), fieldStroke)
        }

        if (next.message.isEmpty()) {
            messageView.text = ""
            messageView.visibility = View.GONE
        } else {
            messageView.text = next.message
            messageView.setTextColor(next.muted)
            messageView.visibility = View.VISIBLE
        }

        // Return stays enabled even when the voice action is active or busy.
        returnButton.isEnabled = true
        returnButton.text = next.returnLabel
        returnButton.setTextColor(next.accent)

        actionButton.text = next.actionLabel
        actionButton.isEnabled = next.actionEnabled
        actionButton.alpha = if (next.actionEnabled) 1f else 0.45f
        actionButton.setTextColor(next.onAccent)
        actionButton.background = style?.control(actionButton, next.accent) ?: GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(999).toFloat()
            setColor(next.accent)
        }

        if (epochChanged) {
            readySentForEpoch = null
            if (isLaidOut && width > 0 && height > 0) {
                requestLayout()
            }
        } else {
            emitReadyIfNeeded()
        }
    }

    fun dispose() {
        if (disposed) return
        disposed = true
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(editText.windowToken, 0)
        returnButton.setOnClickListener(null)
        actionButton.setOnClickListener(null)
        editText.setOnTouchListener(null)
        current = null
    }

    private fun emitReadyIfNeeded() {
        if (disposed) return
        val model = current ?: return
        if (width <= 0 || height <= 0) return
        if (readySentForEpoch == model.viewEpoch) return
        readySentForEpoch = model.viewEpoch
        action("ready", mapOf("viewEpoch" to model.viewEpoch))
    }

    private fun emitTextAction(method: String) {
        if (disposed) return
        val model = current ?: return
        action(
            method,
            mapOf(
                "viewEpoch" to model.viewEpoch,
                "text" to (editText.text?.toString() ?: ""),
            ),
        )
    }

    private fun withAlpha(color: Int, alpha: Float): Int {
        val a = (Color.alpha(color) * alpha).roundToInt().coerceIn(0, 255)
        return Color.argb(a, Color.red(color), Color.green(color), Color.blue(color))
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).roundToInt()

    companion object {
        const val VIEW_TYPE = "dsh/native/pet_voice"
        internal const val MAX_WIDTH_DP = 320
        internal const val MAX_HEIGHT_DP = 360
    }
}

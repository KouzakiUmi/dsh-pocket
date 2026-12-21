package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.Context
import android.content.res.Configuration
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.icu.text.BreakIterator
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.Spanned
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
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Counts Unicode extended grapheme clusters using Android ICU (`minSdk >= 24`),
 * matching Flutter's `characters.length` behavior for emoji, ZWJ sequences and
 * combining marks.
 */
internal fun countAndroidGraphemes(text: CharSequence): Int {
    if (text.isEmpty()) return 0
    val it = BreakIterator.getCharacterInstance(Locale.ROOT)
    it.setText(text.toString())
    var count = 0
    var pos = it.first()
    while (pos != BreakIterator.DONE) {
        val next = it.next()
        if (next != BreakIterator.DONE) count++
        pos = next
    }
    return count
}

/**
 * Enforces [maxGraphemes] extended grapheme clusters for user input while:
 * - bypassing programmatic loads so pre-existing long files are never truncated,
 * - always allowing deletions and combining marks that merge into an existing cluster,
 * - cutting additions only on grapheme boundaries so surrogate pairs and ZWJ
 *   sequences are never split.
 */
internal class GraphemeLengthFilter(
    private val maxGraphemes: Int,
    private val isBypassed: () -> Boolean,
    private val countGraphemes: (CharSequence) -> Int = ::countAndroidGraphemes,
) : InputFilter {
    override fun filter(
        source: CharSequence,
        start: Int,
        end: Int,
        dest: Spanned,
        dstart: Int,
        dend: Int,
    ): CharSequence? {
        if (isBypassed() || start >= end) return null
        val added = source.subSequence(start, end)
        val prefix = dest.subSequence(0, dstart)
        val suffix = dest.subSequence(dend, dest.length)
        if (prefix.length + added.length + suffix.length <= maxGraphemes) return null
        val candidate = StringBuilder(prefix.length + added.length + suffix.length)
            .append(prefix).append(added).append(suffix)
        if (countGraphemes(candidate) <= maxGraphemes) return null

        val base = StringBuilder(prefix.length + suffix.length).append(prefix).append(suffix)
        if (countGraphemes(base) >= maxGraphemes) return dest.subSequence(dstart, dend)

        // Keep the longest prefix that is a grapheme boundary in the full
        // replacement context. Isolated paste boundaries differ for regional
        // indicators and other sequences joined to the surrounding text.
        // Binary search bounds full-text scans to O(log n) for a large paste.
        val boundaries = codePointEndBoundaries(added)
        var lo = 0
        var hi = boundaries.lastIndex
        var best = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val endIdx = boundaries[mid]
            val trial = StringBuilder(prefix.length + endIdx + suffix.length)
                .append(prefix).append(added, 0, endIdx).append(suffix)
            if (countGraphemes(trial) <= maxGraphemes) {
                val boundary = BreakIterator.getCharacterInstance(Locale.ROOT)
                boundary.setText(trial.toString())
                if (boundary.isBoundary(prefix.length + endIdx)) {
                    best = endIdx
                    lo = mid + 1
                    continue
                }
            }
            hi = mid - 1
        }
        // Rejecting a replacement must not delete the selected original text.
        return if (best >= 0) added.subSequence(0, best) else dest.subSequence(dstart, dend)
    }

    private fun codePointEndBoundaries(text: CharSequence): IntArray {
        val ends = ArrayList<Int>()
        var index = 0
        while (index < text.length) {
            index += Character.charCount(Character.codePointAt(text, index))
            ends.add(index)
        }
        return ends.toIntArray()
    }
}

/**
 * Android-native personal preferences editor (`dsh/native/reply_prefs`).
 *
 * File reading/writing remains owned by Dart's `GuestFs`; this view handles
 * native multiline editing, keyboard scrolling, dynamic font scaling, RTL,
 * TalkBack labeling, load-failure retry, and single-flight save submission.
 */
class NativeReplyPrefsPanel(
    context: Context,
    private val action: (String, Any?) -> Unit,
) : LinearLayout(context) {

    private val sync = NativeReplyPrefsSyncState(::countAndroidGraphemes)
    private var model: NativeReplyPrefsModel? = null
    private var applyingText = false
    private var appliedMaxChars = -1
    private var disposed = false

    private val scrollView: ScrollView
    private val descriptionView: TextView
    private val cardView: LinearLayout
    internal val editText: EditText
    private val errorView: TextView
    internal val retryButton: TextView
    private val bottomBar: LinearLayout
    internal val saveButton: TextView

    private val textWatcher = object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
        override fun afterTextChanged(s: Editable?) {
            if (disposed || applyingText) return
            val current = model ?: return
            val next = s?.toString() ?: ""
            val seq = sync.onTextChanged(next, current.loaded, current.saving) ?: return
            updateSaveButton(current)
            action(
                "draftChanged",
                mapOf(
                    "viewEpoch" to current.viewEpoch,
                    "text" to next,
                    "editSeq" to seq,
                ),
            )
        }
    }

    init {
        orientation = VERTICAL
        layoutParams = LayoutParams(MATCH_PARENT, MATCH_PARENT)

        scrollView = ScrollView(context).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = true
        }
        val content = LinearLayout(context).apply {
            orientation = VERTICAL
            setPaddingRelative(dp(16), dp(8), dp(16), dp(12))
        }

        descriptionView = TextView(context).apply {
            textSize = 14f
            setLineSpacing(dp(1).toFloat(), 1.12f)
            setPaddingRelative(dp(8), 0, dp(8), dp(12))
        }
        content.addView(descriptionView, LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        cardView = LinearLayout(context).apply {
            orientation = VERTICAL
            clipToOutline = true
        }
        editText = EditText(context).apply {
            id = View.generateViewId()
            background = null
            gravity = Gravity.TOP or Gravity.START
            inputType = InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI
            minLines = 8
            isVerticalScrollBarEnabled = true
            textSize = 15f
            setLineSpacing(dp(2).toFloat(), 1.16f)
            setPaddingRelative(dp(16), dp(14), dp(16), dp(14))
            addTextChangedListener(textWatcher)
        }
        descriptionView.labelFor = editText.id
        cardView.addView(editText, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        content.addView(cardView, LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        errorView = TextView(context).apply {
            textSize = 13f
            setLineSpacing(dp(1).toFloat(), 1.08f)
            setPaddingRelative(dp(8), dp(8), dp(8), 0)
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            visibility = View.GONE
        }
        content.addView(errorView, LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        retryButton = TextView(context).apply {
            textSize = 14f
            setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER
            minimumHeight = dp(48)
            setPaddingRelative(dp(20), dp(10), dp(20), dp(10))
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
                val current = model ?: return@setOnClickListener
                action("retryLoad", mapOf("viewEpoch" to current.viewEpoch))
            }
        }
        content.addView(
            retryButton,
            LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                topMargin = dp(8)
                marginStart = dp(4)
            },
        )

        scrollView.addView(content, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        addView(scrollView, LayoutParams(MATCH_PARENT, 0, 1f))

        bottomBar = LinearLayout(context).apply {
            orientation = VERTICAL
            setPaddingRelative(dp(16), dp(12), dp(16), dp(12))
        }
        saveButton = TextView(context).apply {
            textSize = 15f
            setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER
            minimumHeight = dp(48)
            maxLines = 2
            setPaddingRelative(dp(16), dp(12), dp(16), dp(12))
            isFocusable = true
            isClickable = false
            accessibilityDelegate = object : AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.className = Button::class.java.name
                }
            }
            setOnClickListener { handleSaveTap() }
        }
        bottomBar.addView(saveButton, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        addView(bottomBar, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    }

    private fun dp(value: Int) = (resources.displayMetrics.density * value).roundToInt()

    private var cardStyle: NativeCardStyle? = null

    private fun cardDrawable(fill: Int, stroke: Int) = GradientDrawable().apply {
        cornerRadius = dp(22).toFloat()
        setColor(fill)
        setStroke(max(1, (resources.displayMetrics.density * 0.75f).roundToInt()), stroke)
    }

    private fun buttonDrawable(fill: Int) = cardStyle?.control(this, fill) ?: GradientDrawable().apply {
        cornerRadius = dp(24).toFloat()
        setColor(fill)
    }

    fun render(data: Map<*, *>, font: Typeface = Typeface.DEFAULT) {
        if (disposed) return
        val next = NativeReplyPrefsModel.parse(data)
            ?: throw IllegalArgumentException("Invalid reply prefs model")
        if (!sync.onRender(next)) return
        model = next
        cardStyle = NativeCardStyle.from(data)

        descriptionView.typeface = font
        editText.typeface = font
        errorView.typeface = font
        retryButton.setTypeface(font, Typeface.BOLD)
        saveButton.setTypeface(font, Typeface.BOLD)
        descriptionView.text = next.description
        descriptionView.setTextColor(next.muted)

        cardView.background = cardStyle?.drawable(cardView, next.card) ?: cardDrawable(next.card, next.border)

        if (appliedMaxChars != next.maxChars) {
            appliedMaxChars = next.maxChars
            editText.filters = arrayOf(
                GraphemeLengthFilter(next.maxChars, isBypassed = { applyingText }),
            )
        }
        editText.hint = next.hint
        editText.setHintTextColor(next.muted)
        editText.setTextColor(next.fg)

        val editable = next.loaded && !next.saving && !sync.submitting
        editText.isEnabled = editable
        editText.isFocusable = editable
        editText.isFocusableInTouchMode = editable
        editText.alpha = if (editable) 1f else 0.6f

        val targetText = sync.displayedText
        // Skip setText when text already matches so active CJK/IME composition
        // and cursor position are never disturbed. Bypass the grapheme filter
        // during programmatic loads so pre-existing long files stay intact.
        if (editText.text?.toString() != targetText) {
            applyingText = true
            try {
                editText.setText(targetText)
                editText.setSelection(editText.text?.length ?: 0)
            } finally {
                applyingText = false
            }
        }

        if (next.error.isNotEmpty()) {
            errorView.text = next.error
            errorView.setTextColor(next.danger)
            errorView.visibility = View.VISIBLE
        } else {
            errorView.text = ""
            errorView.visibility = View.GONE
        }

        if (next.retryLabel.isNotEmpty()) {
            retryButton.text = next.retryLabel
            retryButton.setTextColor(next.accent)
            retryButton.background = buttonDrawable(next.disabledBg)
            retryButton.visibility = View.VISIBLE
        } else {
            retryButton.text = ""
            retryButton.visibility = View.GONE
        }

        updateSaveButton(next)
    }

    private fun updateSaveButton(current: NativeReplyPrefsModel) {
        val enabled = sync.canSave(current)
        val busy = current.saving || sync.submitting
        saveButton.text = if (busy) current.savingLabel else current.saveLabel
        saveButton.isEnabled = enabled
        saveButton.isClickable = enabled
        saveButton.setTextColor(if (enabled) current.onAccent else current.disabledFg)
        saveButton.background = buttonDrawable(if (enabled) current.accent else current.disabledBg)
    }

    private fun handleSaveTap() {
        if (disposed) return
        val current = model ?: return
        val payload = sync.onSaveTap(current) ?: return
        // Immediately lock input and Save button to prevent duplicate submissions.
        editText.isEnabled = false
        editText.isFocusable = false
        editText.isFocusableInTouchMode = false
        editText.alpha = 0.6f
        updateSaveButton(current)
        action("save", payload)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        descriptionView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        editText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        errorView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        retryButton.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        saveButton.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        requestLayout()
    }

    fun dispose() {
        disposed = true
        editText.removeTextChangedListener(textWatcher)
        retryButton.setOnClickListener(null)
        saveButton.setOnClickListener(null)
    }
}

package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.Context
import android.graphics.Typeface
import android.text.SpannableString
import android.text.Spanned
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.roundToInt

/** The quiet, tappable footnote below one turn. The parent supplies its width. */
class NativeTurnFootnote(
    context: Context,
    private val action: (String, Map<String, Any>) -> Unit,
) : FrameLayout(context) {

    internal data class Note(val start: Int, val end: Int, val color: Int)

    internal data class Model(
        val revision: Int,
        val options: List<String>,
        val semantics: String,
        val enabled: Boolean,
        val end: Boolean,
        val fg: Int,
        val icon: Int,
        val notes: List<Note>,
    ) {
        companion object {
            private fun color(map: Map<*, *>, key: String): Int? = when (val value = map[key]) {
                is Int -> value
                is Long -> value.takeIf { it in 0L..0xFFFF_FFFFL }?.toInt()
                else -> null
            }

            private fun codePoint(raw: Any?): Int? = when (raw) {
                is Int -> raw.takeIf { it > 0 && Character.isValidCodePoint(it) }
                is Long -> raw.takeIf {
                    it in 1L..Character.MAX_CODE_POINT.toLong() && Character.isValidCodePoint(it.toInt())
                }?.toInt()
                else -> null
            }

            private fun notes(raw: Any?, full: String): List<Note>? {
                if (raw == null) return emptyList()
                val list = raw as? List<*> ?: return null
                val result = ArrayList<Note>(list.size)
                var previousEnd = 0
                for (entry in list) {
                    val map = entry as? Map<*, *> ?: return null
                    val start = map["start"] as? Int ?: return null
                    val end = map["end"] as? Int ?: return null
                    val color = color(map, "color") ?: return null
                    if (start < previousEnd || end < start || end > full.length) return null
                    result.add(Note(start, end, color))
                    previousEnd = end
                }
                return result
            }

            fun parse(value: Any?): Model? {
                val map = value as? Map<*, *> ?: return null
                val revision = (map["revision"] as? Int)?.takeIf { it > 0 } ?: return null
                val rawOptions = map["options"] as? List<*> ?: return null
                if (rawOptions.isEmpty()) return null
                val options = ArrayList<String>(rawOptions.size)
                for (raw in rawOptions) {
                    val option = (raw as? String)?.takeIf { it.isNotBlank() } ?: return null
                    options.add(option)
                }
                val semantics = (map["semantics"] as? String)?.takeIf { it.isNotBlank() } ?: return null
                val enabled = map["enabled"] as? Boolean ?: return null
                val end = map["end"] as? Boolean ?: return null
                val fg = color(map, "fg") ?: return null
                val icon = codePoint(map["icon"]) ?: return null
                return Model(
                    revision = revision,
                    options = options,
                    semantics = semantics,
                    enabled = enabled,
                    end = end,
                    fg = fg,
                    icon = icon,
                    notes = notes(map["notes"], options[0]) ?: return null,
                )
            }
        }
    }

    private var model: Model? = null
    private var disposed = false
    private var selectedOption = -1
    private var lastWidth = -1
    private var font: Typeface = Typeface.DEFAULT
    private var icons: Typeface = Typeface.DEFAULT
    private val row = LinearLayout(context)
    private val textView = TextView(context)
    private val arrowView = TextView(context)

    init {
        tag = "turn-footnote"
        minimumHeight = dp(36)
        clipChildren = false
        setPaddingRelative(dp(8), 0, dp(4), 0)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        accessibilityDelegate = object : AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                if (host.isClickable) info.className = Button::class.java.name
            }
        }

        row.tag = "turn-footnote-row"
        row.orientation = LinearLayout.HORIZONTAL
        row.clipChildren = false
        row.addView(textView, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.MATCH_PARENT))
        row.addView(arrowView, LinearLayout.LayoutParams(dp(16), LinearLayout.LayoutParams.MATCH_PARENT))
        addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        textView.apply {
            tag = "turn-footnote-text"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setSingleLine(true)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER_VERTICAL
            fontFeatureSettings = "tnum"
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        arrowView.apply {
            tag = "turn-footnote-arrow"
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16f)
            setSingleLine(true)
            gravity = Gravity.CENTER
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }
    }

    fun render(data: Map<*, *>, font: Typeface, icons: Typeface) {
        if (disposed) return
        val next = Model.parse(data) ?: throw IllegalArgumentException("Invalid turn footnote model")
        val previous = model
        if (previous != null && next.revision < previous.revision) return
        if (next == previous && this.font == font && this.icons == icons) return

        model = next
        this.font = font
        this.icons = icons
        textView.typeface = font
        arrowView.typeface = icons
        arrowView.text = String(Character.toChars(next.icon))
        arrowView.setTextColor(next.fg)
        textView.setTextColor(next.fg)
        contentDescription = next.semantics
        isEnabled = next.enabled
        isClickable = next.enabled
        isFocusable = next.enabled
        row.gravity = (if (next.end) Gravity.END else Gravity.START) or Gravity.CENTER_VERTICAL
        arrowView.visibility = if (next.enabled) VISIBLE else GONE
        if (next.enabled) {
            setOnClickListener { emitTurn(next.revision) }
        } else {
            setOnClickListener(null)
        }
        selectedOption = -1
        lastWidth = -1
        selectForWidth(width)
    }

    fun dispose() {
        if (disposed) return
        disposed = true
        setOnClickListener(null)
        model = null
        row.removeAllViews()
        removeAllViews()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        selectForWidth(MeasureSpec.getSize(widthMeasureSpec))
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        selectForWidth(w)
    }

    private fun selectForWidth(widthPx: Int) {
        val current = model ?: return
        if (widthPx == lastWidth && selectedOption >= 0) return
        val available = (widthPx - paddingStart - paddingEnd - if (current.enabled) dp(16) else 0).coerceAtLeast(0)
        val fitting = current.options.indexOfFirst { textView.paint.measureText(it) <= available }
        selectedOption = if (fitting >= 0) fitting else current.options.lastIndex
        lastWidth = widthPx
        textView.maxWidth = available
        val text = current.options[selectedOption]
        if (selectedOption == 0 && current.notes.isNotEmpty()) {
            val styled = SpannableString(text)
            for (note in current.notes) {
                styled.setSpan(ForegroundColorSpan(note.color), note.start, note.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            textView.text = styled
        } else {
            textView.text = text
        }
    }

    private fun emitTurn(boundRevision: Int) {
        val current = model ?: return
        if (disposed || !current.enabled || boundRevision != current.revision) return
        action("turn", mapOf("revision" to current.revision))
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()
}

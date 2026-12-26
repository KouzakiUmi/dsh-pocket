package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.text.style.TypefaceSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.roundToInt

/** Summary and optional selectable result. The surrounding chat owns vertical scrolling. */
class NativeProcessRow(
    context: Context,
    private val action: (String, Map<String, Any>) -> Unit,
    private val heightChanged: (Double) -> Unit,
) : LinearLayout(context) {
    private fun dp(n: Int) = (n * resources.displayMetrics.density).roundToInt()
    private fun line() = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        isBaselineAligned = false
    }
    private fun text(size: Float) = TextView(context).apply {
        includeFontPadding = false
        setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
        ellipsize = TextUtils.TruncateAt.END
        maxLines = 1
    }

    private val header = line()
    private val main = line()
    private val icon = text(15f)
    private val title = text(14f)
    private val status = text(12f)
    private val mark = text(16f)
    private val arrow = text(16f)
    private val progress = ProgressBar(context, null, android.R.attr.progressBarStyleSmall).apply {
        // Android can draw the view before the first model arrives.
        visibility = GONE
    }
    private val button = text(13f)
    private val result = text(13f)
    private var revision = 0
    private var clickLabel: String? = null
    private var disposed = false
    private var lastHeight = -1.0

    init {
        orientation = VERTICAL
        setPaddingRelative(dp(8), dp(4), dp(8), dp(4))
        minimumHeight = dp(32)
        addView(header, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        header.addView(main, LayoutParams(0, WRAP_CONTENT, 1f))
        main.addView(icon, LayoutParams(dp(24), dp(24)))
        main.addView(title, LayoutParams(0, WRAP_CONTENT, 1f).apply { marginStart = dp(8) })
        for (v in listOf(icon, title, mark, status, arrow, progress)) {
            v.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        for (v in listOf(mark, status, progress, arrow)) {
            val size = if (v === progress) dp(16) else WRAP_CONTENT
            main.addView(v, LayoutParams(size, size).apply { marginStart = dp(5) })
        }
        icon.gravity = Gravity.CENTER
        button.setPaddingRelative(dp(10), dp(6), dp(10), dp(6))
        button.gravity = Gravity.CENTER
        button.maxLines = Int.MAX_VALUE
        button.minHeight = dp(32)
        header.addView(button, LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(6) })
        addView(result, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            marginStart = dp(32)
            topMargin = dp(3)
        })
        result.maxLines = Int.MAX_VALUE
        result.ellipsize = null
        result.setTextIsSelectable(true)
        result.setLineSpacing(0f, 1.15f)
        main.bind("tap")
        button.bind("action")
    }

    private fun View.bind(method: String) {
        var press: Int? = null
        setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> press = revision
                MotionEvent.ACTION_CANCEL -> press = null
            }
            false
        }
        setOnClickListener {
            val captured = press
            press = null
            if (!disposed && isEnabled && isClickable && visibility == VISIBLE &&
                (captured == null || captured == revision)) {
                action(method, mapOf("revision" to revision))
            }
        }
        accessibilityDelegate = object : AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                if (host === main && host.isClickable && clickLabel != null) {
                    info.addAction(AccessibilityNodeInfo.AccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, clickLabel))
                }
                info.className = if (host.isClickable) Button::class.java.name else TextView::class.java.name
            }
        }
    }

    fun render(data: Map<*, *>, font: Typeface = Typeface.DEFAULT, icons: Typeface = Typeface.DEFAULT, mono: Typeface = Typeface.MONOSPACE) {
        if (disposed) return
        val next = requireNotNull(data["revision"] as? Int).also { require(it > 0) }
        if (next < revision) return
        fun color(key: String): Int = when (val n = data[key]) {
            is Int -> n
            is Long -> n.also { require(it in 0..0xffffffffL) }.toInt()
            else -> throw IllegalArgumentException(key)
        }
        fun glyph(key: String): String {
            val cp = requireNotNull(data[key] as? Int)
            require(cp in 1..0x10ffff && cp !in 0xd800..0xdfff)
            return String(Character.toChars(cp))
        }
        val kind = data["kind"] as? String
        require(kind in setOf("turn", "tool", "group", "notice", "command"))
        val label = requireNotNull(data["label"] as? String)
        val semantics = requireNotNull(data["semantics"] as? String)
        val tappable = requireNotNull(data["tappable"] as? Boolean)
        val leading = glyph("icon")
        val end = data["chevron"]?.let { glyph("chevron") }
        val statusIcon = data["statusIcon"]?.let { glyph("statusIcon") }
        val fill = color("iconFill")
        val tint = color("iconColor")
        val fg = color("fg")
        val muted = color("muted")
        val accent = color("accent")
        val statusTint = if ("statusColor" in data) color("statusColor") else muted
        val shape = NativeCardStyle.from(data) ?: NativeCardStyle("squircle", 7.5f, 0, 0, 0.5f)
        val summary = data["summary"] as? String
        val caption = SpannableStringBuilder(label)
        if (!summary.isNullOrEmpty()) {
            val start = caption.length
            caption.append(" · ").append(summary)
            caption.setSpan(ForegroundColorSpan(muted), start, caption.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (data["mono"] == true) {
                val type = if (Build.VERSION.SDK_INT >= 28) TypefaceSpan(mono) else TypefaceSpan("monospace")
                caption.setSpan(type, start + 3, caption.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                val highlights = data["highlights"] as? List<*> ?: emptyList<Any>()
                require(highlights.size % 3 == 0)
                for (i in highlights.indices step 3) {
                    val lo = highlights[i] as Int
                    val hi = highlights[i + 1] as Int
                    require(lo >= 0 && hi > lo && hi <= summary.length)
                    val color = (highlights[i + 2] as Number).toInt()
                    caption.setSpan(ForegroundColorSpan(color), start + 3 + lo, start + 3 + hi, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
            }
        }
        val trail = SpannableStringBuilder((data["status"] as? String).orEmpty())
        fun count(key: String, sign: String, tone: String) {
            val value = data[key] as? Int ?: return
            require(value >= 0)
            if (value == 0 && (key != "added" || data["removed"] != 0)) return
            if (trail.isNotEmpty()) trail.append(' ')
            val start = trail.length
            trail.append(sign).append(value.toString())
            trail.setSpan(ForegroundColorSpan(color(tone)), start, trail.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        count("added", "+", "success")
        count("removed", "−", "danger")
        val expanded = data["expanded"] as? Boolean
        val actionLabel = data["actionLabel"] as? String
        val body = data["result"] as? String
        val multiline = kind == "notice"
        revision = next
        icon.text = leading
        icon.typeface = icons
        icon.setTextColor(tint)
        icon.background = shape.control(icon, fill)
        icon.visibility = if (data["externalIcon"] == true) GONE else VISIBLE
        main.gravity = if (multiline) Gravity.TOP else Gravity.CENTER_VERTICAL
        title.typeface = if (kind == "command") mono else font
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, if (multiline || kind == "command") 13f else 14f)
        title.maxLines = if (multiline) Int.MAX_VALUE else 1
        title.minHeight = dp(24)
        title.gravity = Gravity.CENTER_VERTICAL
        title.setTextColor(fg)
        title.text = caption
        status.text = trail
        status.typeface = font
        status.setTextColor(statusTint)
        status.visibility = if (trail.isEmpty()) GONE else VISIBLE
        mark.visibility = if (statusIcon == null) GONE else VISIBLE
        mark.text = statusIcon
        mark.typeface = icons
        mark.setTextColor(statusTint)
        arrow.visibility = if (end == null) GONE else VISIBLE
        arrow.text = end
        arrow.typeface = icons
        arrow.setTextColor(muted)
        arrow.rotation = if (expanded == true || (expanded == null && layoutDirection == LAYOUT_DIRECTION_RTL)) 180f else 0f
        progress.visibility = if (data["busy"] == true) VISIBLE else GONE
        progress.indeterminateTintList = ColorStateList.valueOf(accent)
        main.contentDescription = semantics
        main.isClickable = tappable
        main.isFocusable = tappable
        clickLabel = data["state"] as? String
        val ripple = ColorStateList.valueOf((accent and 0xffffff) or 0x33000000)
        main.background = if (tappable) RippleDrawable(ripple, null, shape.control(main, Color.WHITE)) else null
        button.visibility = if (actionLabel.isNullOrEmpty()) GONE else VISIBLE
        button.text = actionLabel
        button.typeface = Typeface.create(font, Typeface.BOLD)
        button.setTextColor(accent)
        button.background = RippleDrawable(ripple, shape.control(button, (accent and 0xffffff) or 0x18000000), null)
        result.visibility = if (body.isNullOrEmpty()) GONE else VISIBLE
        result.setTextColor(muted)
        result.typeface = font
        if (result.text.toString() != body.orEmpty()) result.text = body.orEmpty()
        requestLayout()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val narrow = w < dp(260) || resources.configuration.fontScale >= 1.4f
        val stack = narrow && button.visibility == VISIBLE
        val params = main.layoutParams as LayoutParams
        params.weight = if (stack) 0f else 1f
        params.width = if (stack) MATCH_PARENT else 0
        header.orientation = if (stack) VERTICAL else HORIZONTAL
        if (status.maxWidth != w / 3) status.maxWidth = w / 3
        val limit = if (stack) (w - dp(24)).coerceAtLeast(1) else w / 3
        if (button.maxWidth != limit) button.maxWidth = limit
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        val natural = measuredHeight
        setMeasuredDimension(measuredWidth, resolveSize(natural, heightMeasureSpec))
        val dp = natural.toDouble() / resources.displayMetrics.density
        if (!disposed && revision > 0 && abs(lastHeight - dp) >= 0.5) {
            lastHeight = dp
            heightChanged(dp)
        }
    }

    private var scratch: Bitmap? = null

    /** A dedicated, detached instance draws compact headers only. Flutter owns the hit target. */
    fun snapshot(data: Map<*, *>, font: Typeface, icons: Typeface, mono: Typeface): ByteArray {
        check(!disposed && !isAttachedToWindow)
        require((data["kind"] as? String) in listOf("tool", "turn", "group", "command"))
        require(data["busy"] == false && data["result"] == null && data["actionLabel"] == null)
        require(data["revision"] == 1 && revision <= 1)
        val width = data["widthPx"] as Int
        require(width in 1..8192)
        layoutDirection = if (data["rtl"] == true) LAYOUT_DIRECTION_RTL else LAYOUT_DIRECTION_LTR
        render(data, font, icons, mono)
        measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        val height = measuredHeight
        require(height > 0 && width.toLong() * height <= 1024 * 1024)
        layout(0, 0, width, height)
        val bitmap = scratch?.takeIf { it.width == width && it.height == height } ?: run {
            scratch?.recycle()
            scratch = null
            Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { scratch = it }
        }
        // Reusing the canvas storage must never leave the previous command under a shorter one.
        bitmap.eraseColor(Color.TRANSPARENT)
        draw(Canvas(bitmap))
        check(bitmap.rowBytes == width * 4)
        return ByteArray(bitmap.byteCount).also { bitmap.copyPixelsToBuffer(ByteBuffer.wrap(it)) }
    }

    fun dispose() {
        disposed = true
        scratch?.recycle()
        scratch = null
        progress.visibility = GONE
        for (target in listOf(main, button)) {
            target.setOnClickListener(null)
            target.setOnTouchListener(null)
            target.isClickable = false
            target.isFocusable = false
        }
    }
}

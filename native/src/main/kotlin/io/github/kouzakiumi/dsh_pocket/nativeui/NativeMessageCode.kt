package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.roundToInt

/** Extra header/container fields layered on top of [NativeMessageBodyModel]. */
internal data class NativeMessageCodeModel(
    val revision: Int,
    val label: String,
    val muted: Int,
    val headerFill: Int,
    val card: Int,
    val accent: Int,
    val cardStyle: NativeCardStyle? = null,
    val wrap: Boolean,
    val copied: Boolean,
    val copyLabel: String,
    val wrapLabel: String,
    val copyIcon: Int,
    val wrapIcon: Int,
    val previewLabel: String? = null,
    val mermaid: Boolean = false,
    val showHeader: Boolean = true,
) {
    fun hasSameContent(other: NativeMessageCodeModel): Boolean =
        label == other.label &&
            muted == other.muted &&
            headerFill == other.headerFill &&
            card == other.card &&
            accent == other.accent &&
            cardStyle == other.cardStyle &&
            wrap == other.wrap &&
            copied == other.copied &&
            copyLabel == other.copyLabel &&
            wrapLabel == other.wrapLabel &&
            copyIcon == other.copyIcon &&
            wrapIcon == other.wrapIcon &&
            previewLabel == other.previewLabel &&
            mermaid == other.mermaid &&
            showHeader == other.showHeader

    companion object {
        private fun parseColor(map: Map<*, *>, key: String): Int? = when (val value = map[key]) {
            is Int -> value
            is Long -> value.takeIf { it in 0L..0xFFFF_FFFFL }?.toInt()
            else -> null
        }

        private fun parseCodePoint(raw: Any?): Int? {
            val cp = when (raw) {
                is Int -> raw
                is Long -> raw.takeIf { it in 1L..Character.MAX_CODE_POINT.toLong() }?.toInt() ?: return null
                else -> return null
            }
            return cp.takeIf { it > 0 && Character.isValidCodePoint(it) }
        }

        private fun parseRequiredText(map: Map<*, *>, key: String): String? =
            (map[key] as? String)?.takeIf { it.isNotBlank() }

        private fun parseOptionalText(map: Map<*, *>, key: String): Pair<Boolean, String?> = when (val raw = map[key]) {
            null -> true to null
            is String -> true to raw.ifBlank { null }
            else -> false to null
        }

        private fun parseOptionalBool(map: Map<*, *>, key: String, default: Boolean): Pair<Boolean, Boolean> =
            when (val raw = map[key]) {
                null -> true to default
                is Boolean -> true to raw
                else -> false to default
            }

        fun parse(value: Any?): NativeMessageCodeModel? {
            val map = value as? Map<*, *> ?: return null
            val revision = (map["revision"] as? Int)?.takeIf { it >= 1 } ?: return null
            val label = map["label"] as? String ?: return null
            val muted = parseColor(map, "muted") ?: return null
            val headerFill = parseColor(map, "headerFill") ?: return null
            val card = parseColor(map, "card") ?: return null
            val accent = parseColor(map, "accent") ?: return null
            val wrap = map["wrap"] as? Boolean ?: return null
            val copied = map["copied"] as? Boolean ?: return null
            val copyLabel = parseRequiredText(map, "copyLabel") ?: return null
            val wrapLabel = parseRequiredText(map, "wrapLabel") ?: return null
            val copyIcon = parseCodePoint(map["copyIcon"]) ?: return null
            val wrapIcon = parseCodePoint(map["wrapIcon"]) ?: return null
            val (previewOk, previewLabel) = parseOptionalText(map, "previewLabel")
            val (mermaidOk, mermaid) = parseOptionalBool(map, "mermaid", default = false)
            val (headerOk, showHeader) = parseOptionalBool(map, "header", default = true)
            if (!previewOk || !mermaidOk || !headerOk) return null
            return NativeMessageCodeModel(
                revision = revision,
                label = label,
                muted = muted,
                headerFill = headerFill,
                card = card,
                accent = accent,
                cardStyle = NativeCardStyle.from(map),
                wrap = wrap,
                copied = copied,
                copyLabel = copyLabel,
                wrapLabel = wrapLabel,
                copyIcon = copyIcon,
                wrapIcon = wrapIcon,
                previewLabel = previewLabel,
                mermaid = mermaid,
                showHeader = showHeader,
            )
        }
    }
}

/**
 * Android-native code block reusing [NativeMessageBody] for selection, links,
 * custom selection actions, and accessibility.
 *
 * Renders an optional header bar (`header = true` by default) with language
 * label on the start and Preview (when `previewLabel` is present), Wrap (when
 * not Mermaid), and Copy actions on the end. Emits `copy`, `wrap`, and `preview`
 * with `{revision}` while delegating body callbacks straight through
 * [NativeMessageBody]. Supports horizontal scrolling when `wrap = false` (leaving
 * vertical scrolling to the outer container) and natural width wrapping when
 * `wrap = true`, preserving active selection across wrap toggles.
 */
class NativeMessageCode(
    context: Context,
    private val action: (String, Map<String, Any>) -> Unit,
    private val height: (Double) -> Unit,
) : LinearLayout(context) {

    private var model: NativeMessageCodeModel? = null
    private var renderedContent: NativeMessageBodyModel? = null
    private var rendered = false
    private var activeRevision = 0
    private var uiFont: Typeface = Typeface.DEFAULT
    private var uiIcons: Typeface = Typeface.DEFAULT
    private var lastReportedHeightDp = -1.0
    private var lastMeasuredWidth = -1
    private var isWrapped: Boolean? = null
    private var disposed = false

    private val headerBar: LinearLayout
    private val labelView: TextView
    private val previewButton: TextView
    private val wrapButton: TextView
    private val copyButton: TextView
    private val bodyHost: FrameLayout
    private val horizontalScroll: HorizontalScrollView
    internal val body: NativeMessageBody

    private val reportRunnable = Runnable { measureAndReportHeight(force = false) }

    init {
        orientation = VERTICAL
        clipToOutline = true

        headerBar = LinearLayout(context).apply {
            tag = "code-header"
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(38)
            setPaddingRelative(dp(16), dp(2), dp(6), dp(2))
        }

        labelView = TextView(context).apply {
            tag = "code-label"
            textSize = 12f
            typeface = Typeface.MONOSPACE
            gravity = Gravity.START
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        headerBar.addView(
            labelView,
            LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = dp(8) },
        )

        previewButton = headerButton("preview").apply {
            tag = "code-preview"
            textSize = 12.5f
            gravity = Gravity.CENTER
            minimumHeight = dp(36)
            setPaddingRelative(dp(10), dp(4), dp(10), dp(4))
            isClickable = true
            isFocusable = true
            visibility = View.GONE
            accessibilityDelegate = buttonDelegate(selectable = false)
        }
        headerBar.addView(previewButton, LayoutParams(WRAP_CONTENT, WRAP_CONTENT))

        wrapButton = headerButton("wrap").apply {
            tag = "code-wrap"
            textSize = 18f
            gravity = Gravity.CENTER
            minimumWidth = dp(38)
            minimumHeight = dp(36)
            isClickable = true
            isFocusable = true
            accessibilityDelegate = buttonDelegate(selectable = true)
        }
        headerBar.addView(wrapButton, LayoutParams(dp(38), dp(36)))

        copyButton = headerButton("copy").apply {
            tag = "code-copy"
            textSize = 18f
            gravity = Gravity.CENTER
            minimumWidth = dp(38)
            minimumHeight = dp(36)
            isClickable = true
            isFocusable = true
            accessibilityDelegate = buttonDelegate(selectable = false)
        }
        headerBar.addView(copyButton, LayoutParams(dp(38), dp(36)))

        addView(headerBar, LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        horizontalScroll = HorizontalScrollView(context).apply {
            tag = "code-hscroll"
            isFillViewport = true
            isHorizontalScrollBarEnabled = true
            overScrollMode = OVER_SCROLL_IF_CONTENT_SCROLLS
            setBackgroundColor(Color.TRANSPARENT)
        }

        bodyHost = FrameLayout(context).apply {
            tag = "code-body-host"
            setBackgroundColor(Color.TRANSPARENT)
        }
        addView(bodyHost, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        body = NativeMessageBody(context, { method, args ->
            // Selection edges are measured inside the code, while Flutter
            // scrolls relative to the entire view, including the toolbar.
            val y = args["y"] as? Double
            if (method == "edge" && y != null) {
                val offset = (bodyHost.top + bodyHost.paddingTop) / resources.displayMetrics.density
                action(method, args + ("y" to y + offset))
            } else {
                action(method, args)
            }
        })
    }

    fun render(
        data: Map<*, *>,
        font: Typeface = Typeface.DEFAULT,
        icons: Typeface = Typeface.DEFAULT,
    ) {
        if (disposed) return
        val next = NativeMessageCodeModel.parse(data)
            ?: throw IllegalArgumentException("Invalid message code model")
        if (rendered && next.revision < activeRevision) return
        // Decode syntax spans once, before applying either half of the block.
        val content = NativeMessageBodyModel.parse(data)
            ?: throw IllegalArgumentException("Invalid message body model")

        val previous = model
        val previousContent = renderedContent
        val fontChanged = font != uiFont
        val iconsChanged = icons != uiIcons
        if (rendered && previous != null && previousContent != null &&
            next.hasSameContent(previous) && content.hasSameContent(previousContent) &&
            !fontChanged && !iconsChanged
        ) {
            activeRevision = next.revision
            model = next
            renderedContent = content
            body.renderParsed(content, font)
            return
        }

        rendered = true
        activeRevision = next.revision
        model = next
        renderedContent = content
        uiFont = font
        uiIcons = icons

        background = next.cardStyle?.drawable(this, next.card) ?: cardDrawable(next.card)

        if (next.showHeader) {
            headerBar.visibility = View.VISIBLE
            headerBar.setBackgroundColor(next.headerFill)
            labelView.typeface = font
            labelView.text = next.label
            labelView.setTextColor(next.muted)

            if (next.previewLabel.isNullOrBlank()) {
                previewButton.visibility = View.GONE
                previewButton.text = ""
                previewButton.contentDescription = null
            } else {
                previewButton.visibility = View.VISIBLE
                previewButton.text = next.previewLabel
                previewButton.contentDescription = next.previewLabel
                previewButton.setTextColor(next.accent)
                previewButton.typeface = Typeface.create(font, Typeface.BOLD)
            }

            if (next.mermaid) {
                wrapButton.visibility = View.GONE
                wrapButton.contentDescription = null
            } else {
                wrapButton.visibility = View.VISIBLE
                wrapButton.text = String(Character.toChars(next.wrapIcon))
                wrapButton.typeface = icons
                wrapButton.contentDescription = next.wrapLabel
                wrapButton.isSelected = next.wrap
                wrapButton.setTextColor(if (next.wrap) next.accent else next.muted)
            }

            copyButton.text = String(Character.toChars(next.copyIcon))
            copyButton.typeface = icons
            copyButton.contentDescription = next.copyLabel
            copyButton.setTextColor(if (next.copied) next.accent else next.muted)
        } else {
            headerBar.visibility = View.GONE
        }

        val topPad = dp(if (next.showHeader) 10 else 4)
        bodyHost.setPaddingRelative(dp(16), topPad, dp(16), dp(12))
        attachBodyForWrapMode(next.wrap)
        body.renderParsed(content, font)

        requestLayout()
        scheduleHeightReport()
    }

    fun dispose() {
        if (disposed) return
        disposed = true
        removeCallbacks(reportRunnable)
        previewButton.setOnClickListener(null)
        wrapButton.setOnClickListener(null)
        copyButton.setOnClickListener(null)
        body.dispose()
        model = null
        removeAllViews()
    }

    private fun attachBodyForWrapMode(wrap: Boolean) {
        if (isWrapped == wrap) return
        isWrapped = wrap
        (body.parent as? ViewGroup)?.removeView(body)
        bodyHost.removeAllViews()
        if (wrap) {
            bodyHost.addView(body, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        } else {
            horizontalScroll.addView(body, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
            bodyHost.addView(horizontalScroll, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
    }

    private fun headerButton(method: String): TextView = object : TextView(context) {
        private val press = MessagePress { post(it) }

        init {
            setOnClickListener { dispatchHeader(method, press.consume(activeRevision)) }
        }

        override fun performAccessibilityAction(action: Int, arguments: Bundle?): Boolean =
            press.nonTouch { super.performAccessibilityAction(action, arguments) }

        override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean =
            press.nonTouch { super.onKeyUp(keyCode, event) }

        override fun onTouchEvent(event: MotionEvent): Boolean =
            press.handle(event.actionMasked, activeRevision) { super.onTouchEvent(event) }
    }

    private fun dispatchHeader(method: String, boundRevision: Int) {
        val current = model ?: return
        if (disposed || activeRevision != boundRevision || current.revision != boundRevision) return
        if (!current.showHeader) return
        if (method == "preview" && current.previewLabel.isNullOrBlank()) return
        if (method == "wrap" && current.mermaid) return
        action(method, mapOf("revision" to boundRevision))
    }

    private fun buttonDelegate(selectable: Boolean): AccessibilityDelegate = object : AccessibilityDelegate() {
        override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
            super.onInitializeAccessibilityNodeInfo(host, info)
            info.className = Button::class.java.name
            if (selectable) {
                info.isSelected = host.isSelected
            }
        }
    }

    private fun scheduleHeightReport() {
        if (disposed) return
        removeCallbacks(reportRunnable)
        post(reportRunnable)
    }

    private fun measureAndReportHeight(force: Boolean) {
        if (disposed || model == null || width <= 0) return
        val wSpec = MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY)
        val uSpec = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        var totalPx = 0
        if (headerBar.visibility != View.GONE) {
            headerBar.measure(wSpec, uSpec)
            totalPx += headerBar.measuredHeight
        }
        bodyHost.measure(wSpec, uSpec)
        totalPx += bodyHost.measuredHeight
        val nextDp = totalPx / resources.displayMetrics.density.toDouble()
        if (nextDp > 0 && (force || lastReportedHeightDp < 0.0 || abs(nextDp - lastReportedHeightDp) >= 0.5)) {
            lastReportedHeightDp = nextDp
            height(nextDp)
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && w != oldw) {
            lastMeasuredWidth = w
            lastReportedHeightDp = -1.0
            measureAndReportHeight(force = true)
        }
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        val w = r - l
        val widthChanged = w > 0 && w != lastMeasuredWidth
        if (widthChanged) lastMeasuredWidth = w
        measureAndReportHeight(force = widthChanged)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        labelView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        previewButton.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
        lastReportedHeightDp = -1.0
        requestLayout()
        scheduleHeightReport()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(reportRunnable)
        super.onDetachedFromWindow()
    }

    private fun dp(value: Int): Int = (resources.displayMetrics.density * value).roundToInt()

    private fun cardDrawable(fill: Int): GradientDrawable = GradientDrawable().apply {
        cornerRadius = dp(14).toFloat()
        setColor(fill)
    }
}

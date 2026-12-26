package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Path
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.roundToInt

/** Header and container fields around a regular [NativeMessageBodyModel]. */
internal data class NativeMessageAlertModel(
    val body: NativeMessageBodyModel,
    val title: String,
    val icon: Int,
    val tone: Int,
    val fill: Int,
    val header: Boolean,
    val cardStyle: NativeCardStyle?,
) {
    companion object {
        private fun color(raw: Any?): Int? = when (raw) {
            is Int -> raw
            is Long -> raw.takeIf { it in 0L..0xFFFF_FFFFL }?.toInt()
            else -> null
        }

        private fun codePoint(raw: Any?): Int? = when (raw) {
            is Int -> raw.takeIf { it > 0 && Character.isValidCodePoint(it) }
            is Long -> raw.takeIf {
                it in 1L..Character.MAX_CODE_POINT.toLong() && Character.isValidCodePoint(it.toInt())
            }?.toInt()
            else -> null
        }

        fun parse(value: Any?): NativeMessageAlertModel? {
            val map = value as? Map<*, *> ?: return null
            val body = NativeMessageBodyModel.parse(map) ?: return null
            val title = map["title"] as? String ?: return null
            val icon = codePoint(map["icon"]) ?: return null
            val tone = color(map["tone"]) ?: return null
            val fill = color(map["fill"]) ?: return null
            val header = map["header"] as? Boolean ?: return null
            return NativeMessageAlertModel(
                body = body,
                title = title,
                icon = icon,
                tone = tone,
                fill = fill,
                header = header,
                cardStyle = NativeCardStyle.from(map),
            )
        }
    }
}

/** GitHub-style alert with a status strip, tinted header and selectable body. */
class NativeMessageAlert(
    context: Context,
    private val action: (String, Map<String, Any>) -> Unit,
    private val height: (Double) -> Unit,
) : LinearLayout(context) {

    private var model: NativeMessageAlertModel? = null
    private var rendered = false
    private var activeRevision = 0
    private var uiFont: Typeface = Typeface.DEFAULT
    private var iconFont: Typeface = Typeface.DEFAULT
    private var lastHeightDp = -1.0
    private var lastWidth = -1
    private var disposed = false

    private val headerBar: LinearLayout
    private val iconView: TextView
    private val titleView: TextView
    private val bodyHost: FrameLayout
    internal val body: NativeMessageBody
    private val reportRunnable = Runnable { measureAndReportHeight(force = false) }

    init {
        orientation = VERTICAL
        clipToOutline = true
        setWillNotDraw(false)
        setPaddingRelative(dp(12), dp(10), dp(14), dp(10))

        headerBar = LinearLayout(context).apply {
            tag = "alert-header"
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(4))
        }
        iconView = TextView(context).apply {
            tag = "alert-icon"
            gravity = Gravity.CENTER
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        titleView = TextView(context).apply {
            tag = "alert-title"
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            if (android.os.Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true
        }
        headerBar.addView(iconView, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
            marginEnd = dp(6)
        })
        headerBar.addView(titleView, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        addView(headerBar, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        bodyHost = FrameLayout(context).apply { tag = "alert-body-host" }
        addView(bodyHost, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        body = NativeMessageBody(context, { method, args ->
            val y = args["y"] as? Double
            if (method == "edge" && y != null) {
                val offset = (bodyHost.top + bodyHost.paddingTop) / resources.displayMetrics.density
                action(method, args + ("y" to y + offset))
            } else {
                action(method, args)
            }
        })
        bodyHost.addView(body, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
    }

    fun render(
        data: Map<*, *>,
        font: Typeface = Typeface.DEFAULT,
        icons: Typeface = Typeface.DEFAULT,
    ) {
        if (disposed) return
        val next = NativeMessageAlertModel.parse(data)
            ?: throw IllegalArgumentException("Invalid message alert model")
        if (rendered && next.body.revision < activeRevision) return
        if (rendered && next == model && font == uiFont && icons == iconFont) return

        rendered = true
        activeRevision = next.body.revision
        model = next
        uiFont = font
        iconFont = icons

        titleView.text = next.title
        titleView.setTextColor(next.tone)
        titleView.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, next.body.size.toFloat())
        titleView.typeface = if (font == Typeface.DEFAULT) Typeface.DEFAULT_BOLD else Typeface.create(font, Typeface.BOLD)
        iconView.text = String(Character.toChars(next.icon))
        iconView.setTextColor(next.tone)
        iconView.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, next.body.size.toFloat())
        iconView.typeface = icons
        headerBar.visibility = if (next.header) VISIBLE else GONE
        bodyHost.visibility = if (next.body.text.isEmpty()) GONE else VISIBLE
        background = next.cardStyle?.drawable(this, next.fill) ?: GradientDrawable().apply {
            cornerRadius = dp(10).toFloat()
            setColor(next.fill)
        }
        strip.color = next.tone

        body.renderParsed(next.body, font)
        lastHeightDp = -1.0
        requestLayout()
        scheduleHeightReport()
    }

    fun dispose() {
        if (disposed) return
        disposed = true
        removeCallbacks(reportRunnable)
        body.dispose()
        model = null
        removeAllViews()
    }

    private fun scheduleHeightReport() {
        if (disposed) return
        removeCallbacks(reportRunnable)
        post(reportRunnable)
    }

    private fun measureAndReportHeight(force: Boolean) {
        if (disposed || model == null || width <= 0) return
        measure(
            MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED),
        )
        val next = measuredHeight / resources.displayMetrics.density.toDouble()
        if (next > 0 && (force || lastHeightDp < 0 || abs(next - lastHeightDp) >= 0.5)) {
            lastHeightDp = next
            height(next)
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && w != oldw) {
            lastWidth = w
            lastHeightDp = -1.0
            measureAndReportHeight(force = true)
        }
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        val width = r - l
        val changedWidth = width > 0 && width != lastWidth
        if (changedWidth) lastWidth = width
        measureAndReportHeight(force = changedWidth)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        model?.let { current ->
            titleView.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, current.body.size.toFloat())
            iconView.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, current.body.size.toFloat())
        }
        lastHeightDp = -1.0
        requestLayout()
        scheduleHeightReport()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(reportRunnable)
        super.onDetachedFromWindow()
    }

    private val strip = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shape = Path()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val style = model?.cardStyle
        val radius = style?.let { it.radius * resources.displayMetrics.density } ?: dp(10).toFloat()
        // clipToOutline cannot clip arbitrary bevels on older Android versions.
        NativeCardStyle.buildPath(shape, 0f, 0f, width.toFloat(), getHeight().toFloat(), style?.shape ?: "round", radius)
        val edge = dp(3).toFloat()
        val left = if (layoutDirection == View.LAYOUT_DIRECTION_RTL) width - edge else 0f
        val save = canvas.save()
        canvas.clipRect(left, 0f, left + edge, getHeight().toFloat())
        canvas.drawPath(shape, strip)
        canvas.restoreToCount(save)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()
}

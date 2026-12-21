package io.github.kouzakiumi.dsh_pocket.nativeui

import android.app.Activity
import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.TextView
import kotlin.concurrent.thread
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Fullscreen Android Views dialog matching `app/lib/ui/chat/output_page.dart`:
 * edge-to-edge backdrop, header with title/summary, jump to end/start, copy all
 * (with ANSI stripped), and a virtualized selectable [ListView] code well.
 */
class NativeOutputDialog(
    private val hostActivity: Activity,
    private val payload: Payload,
) : Dialog(hostActivity, android.R.style.Theme_Translucent_NoTitleBar) {

    data class Payload(
        val title: String,
        val text: String,
        val ansi: Boolean,
        val formatSummary: (Int, Int, (String) -> Unit) -> Unit,
        val backTooltip: String,
        val toEndTooltip: String,
        val toStartTooltip: String,
        val copyAllTooltip: String,
        val copiedNotice: String,
        val dark: Boolean,
        val bgTop: Int,
        val bgBottom: Int,
        val titleColor: Int,
        val summaryColor: Int,
        val buttonBg: Int,
        val buttonBorder: Int,
        val buttonFg: Int,
        val wellBg: Int,
        val wellBorder: Int,
        val textColor: Int,
        val ansiPalette: IntArray,
        val codeShape: String? = null,
        val cornerRadius: Float = 12f,
        val borderWidth: Float = 0.5f,
        val noticeBg: Int? = null,
        val noticeFg: Int? = null,
    )

    internal enum class IconKind { BACK, TO_END, TO_START, COPY, WRAP }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val hideNoticeRunnable = Runnable { noticeView?.visibility = View.GONE }

    private lateinit var rootContainer: FrameLayout
    private lateinit var columnLayout: LinearLayout
    private lateinit var wellContainer: FrameLayout
    private lateinit var listView: ListView
    private lateinit var summaryView: TextView
    private lateinit var loadingView: ProgressBar
    private lateinit var jumpButton: ImageButton
    private var noticeView: TextView? = null

    private var document: NativeOutputText.Document? = null
    private var fromEnd = false
    private var dismissed = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureWindow()
        setCancelable(true)
        setCanceledOnTouchOutside(false)
        setContentView(buildContentView())
        bindDocument()
    }

    override fun dismiss() {
        dismissed = true
        mainHandler.removeCallbacksAndMessages(null)
        super.dismiss()
    }

    private fun configureWindow() {
        val w = window ?: return
        w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        @Suppress("DEPRECATION")
        w.clearFlags(
            WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS or
                WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION,
        )
        w.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
        w.statusBarColor = Color.TRANSPARENT
        w.navigationBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            w.isStatusBarContrastEnforced = false
            w.isNavigationBarContrastEnforced = false
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            w.attributes = w.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            w.setDecorFitsSystemWindows(false)
            val mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            w.insetsController?.setSystemBarsAppearance(if (payload.dark) 0 else mask, mask)
        } else {
            @Suppress("DEPRECATION")
            var flags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            if (!payload.dark) {
                @Suppress("DEPRECATION")
                flags = flags or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
            }
            @Suppress("DEPRECATION")
            w.decorView.systemUiVisibility = flags
        }
    }

    private fun buildContentView(): View {
        rootContainer = FrameLayout(hostActivity).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(payload.bgTop, payload.bgBottom),
            )
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }

        columnLayout = LinearLayout(hostActivity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }

        val header = LinearLayout(hostActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), 0, dp(12), 0)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(56),
            )
        }

        val backButton = createIconButton(IconKind.BACK, payload.backTooltip) { dismiss() }
        header.addView(backButton)
        header.addView(spaceWidth(dp(12)))

        val titleColumn = LinearLayout(hostActivity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val titleView = TextView(hostActivity).apply {
            text = payload.title
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(payload.titleColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        }
        summaryView = TextView(hostActivity).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(payload.summaryColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        }
        titleColumn.addView(titleView)
        titleColumn.addView(summaryView)
        header.addView(titleColumn)
        header.addView(spaceWidth(dp(8)))

        jumpButton = createIconButton(IconKind.TO_END, payload.toEndTooltip) { toggleEnd() }
        header.addView(jumpButton)
        header.addView(spaceWidth(dp(8)))

        val copyButton = createIconButton(IconKind.COPY, payload.copyAllTooltip) { copyAll(it) }
        header.addView(copyButton)

        columnLayout.addView(header)
        columnLayout.addView(View(hostActivity).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(4))
        })

        wellContainer = FrameLayout(hostActivity).apply {
            val codeStyle = payload.codeShape?.takeIf { it in NativeCardStyle.VALID_SHAPES }?.let {
                NativeCardStyle(it, payload.cornerRadius, payload.wellBorder, Color.TRANSPARENT, payload.borderWidth)
            }
            background = codeStyle?.drawable(this, payload.wellBg) ?: GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpF(12f)
                setColor(payload.wellBg)
                setStroke(max(1, dpF(0.5f).roundToInt()), payload.wellBorder)
            }
            outlineProvider = ViewOutlineProvider.BACKGROUND
            clipToOutline = true
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f,
            ).apply {
                setMargins(dp(16), 0, dp(16), dp(16))
            }
        }

        listView = ListView(hostActivity).apply {
            divider = null
            dividerHeight = 0
            cacheColorHint = Color.TRANSPARENT
            selector = ColorDrawable(Color.TRANSPARENT)
            setPadding(dp(14), dp(12), dp(14), dp(16))
            clipToPadding = false
            isVerticalScrollBarEnabled = true
            descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }

        loadingView = ProgressBar(hostActivity).apply {
            isIndeterminate = true
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER,
            )
        }

        wellContainer.addView(listView)
        wellContainer.addView(loadingView)
        columnLayout.addView(wellContainer)
        rootContainer.addView(columnLayout)

        val pill = TextView(hostActivity).apply {
            text = payload.copiedNotice
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(payload.noticeFg ?: if (payload.dark) 0xFF14171E.toInt() else 0xFFF6F9FE.toInt())
            setPadding(dp(16), dp(10), dp(16), dp(10))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpF(20f)
                setColor(payload.noticeBg ?: if (payload.dark) 0xFFE6E9F0.toInt() else 0xFF1E232E.toInt())
            }
            elevation = dpF(4f)
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL,
            ).apply {
                bottomMargin = dp(28)
            }
        }
        noticeView = pill
        rootContainer.addView(pill)

        applyInsetsListener()
        return rootContainer
    }

    private fun applyInsetsListener() {
        rootContainer.setOnApplyWindowInsetsListener { _, insets ->
            val left: Int
            val top: Int
            val right: Int
            val bottom: Int
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                left = bars.left
                top = bars.top
                right = bars.right
                bottom = bars.bottom
            } else {
                @Suppress("DEPRECATION")
                var l = insets.systemWindowInsetLeft
                @Suppress("DEPRECATION")
                var t = insets.systemWindowInsetTop
                @Suppress("DEPRECATION")
                var r = insets.systemWindowInsetRight
                @Suppress("DEPRECATION")
                var b = insets.systemWindowInsetBottom
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    insets.displayCutout?.let { cutout ->
                        l = max(l, cutout.safeInsetLeft)
                        t = max(t, cutout.safeInsetTop)
                        r = max(r, cutout.safeInsetRight)
                        b = max(b, cutout.safeInsetBottom)
                    }
                }
                left = l
                top = t
                right = r
                bottom = b
            }
            columnLayout.setPadding(left, top, right, 0)
            (wellContainer.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
                val targetBottom = max(bottom, dp(16))
                if (lp.bottomMargin != targetBottom) {
                    lp.bottomMargin = targetBottom
                    wellContainer.layoutParams = lp
                }
            }
            (noticeView?.layoutParams as? FrameLayout.LayoutParams)?.let { lp ->
                val targetBottom = max(bottom + dp(12), dp(28))
                if (lp.bottomMargin != targetBottom) {
                    lp.bottomMargin = targetBottom
                    noticeView?.layoutParams = lp
                }
            }
            insets
        }
        rootContainer.requestApplyInsets()
    }

    private fun bindDocument() {
        if (payload.text.length <= ASYNC_PREP_THRESHOLD) {
            attachDocument(NativeOutputText.prepare(payload.text, payload.ansi))
            return
        }
        loadingView.visibility = View.VISIBLE
        thread(name = "native-output-prep") {
            val prepared = NativeOutputText.prepare(payload.text, payload.ansi)
            mainHandler.post {
                if (dismissed || !isShowing) return@post
                loadingView.visibility = View.GONE
                attachDocument(prepared)
            }
        }
    }

    private fun attachDocument(doc: NativeOutputText.Document) {
        document = doc
        payload.formatSummary(doc.lines, doc.chars) { summary ->
            if (!dismissed && document === doc) summaryView.text = summary
        }
        listView.isFastScrollEnabled = doc.rowCount <= NativeOutputText.DRAG_ROWS
        listView.adapter = RowAdapter(hostActivity, doc, payload.textColor, payload.ansiPalette)
    }

    private fun toggleEnd() {
        val doc = document ?: return
        if (doc.rowCount <= 0) return
        if (!fromEnd && !canScroll()) return
        fromEnd = !fromEnd
        jumpButton.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        jumpButton.setImageDrawable(VectorIconDrawable(if (fromEnd) IconKind.TO_START else IconKind.TO_END, payload.buttonFg, dpF(20f)))
        jumpButton.contentDescription = if (fromEnd) payload.toStartTooltip else payload.toEndTooltip
        if (fromEnd) {
            listView.isStackFromBottom = true
            listView.setSelection(doc.rowCount - 1)
        } else {
            listView.isStackFromBottom = false
            listView.setSelection(0)
        }
    }

    private fun canScroll(): Boolean {
        if (listView.childCount == 0) return false
        return listView.canScrollVertically(1) || listView.canScrollVertically(-1)
    }

    private fun copyAll(anchor: View) {
        anchor.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        if (!payload.ansi || !NativeOutputText.hasAnsi(payload.text)) {
            writeClipboardAndNotify(payload.text)
            return
        }
        if (payload.text.length <= ASYNC_PREP_THRESHOLD) {
            writeClipboardAndNotify(NativeOutputText.stripAnsi(payload.text))
            return
        }
        thread(name = "native-output-copy") {
            val plain = NativeOutputText.stripAnsi(payload.text)
            mainHandler.post {
                if (!dismissed && isShowing) writeClipboardAndNotify(plain)
            }
        }
    }

    private fun writeClipboardAndNotify(plainText: String) {
        val manager = hostActivity.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        try {
            manager.setPrimaryClip(ClipData.newPlainText(payload.title, plainText))
        } catch (_: RuntimeException) {
            return
        }
        val pill = noticeView ?: return
        mainHandler.removeCallbacks(hideNoticeRunnable)
        pill.visibility = View.VISIBLE
        mainHandler.postDelayed(hideNoticeRunnable, 1800L)
    }

    private fun createIconButton(kind: IconKind, tooltip: String, onClick: (View) -> Unit): ImageButton {
        val bg = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(payload.buttonBg)
            setStroke(max(1, dpF(0.5f).roundToInt()), payload.buttonBorder)
        }
        val rippleColor = ColorStateList.valueOf((payload.buttonFg and 0x00FFFFFF) or 0x26000000)
        val ripple = RippleDrawable(rippleColor, bg, GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.WHITE) })
        return ImageButton(hostActivity).apply {
            background = ripple
            setImageDrawable(VectorIconDrawable(kind, payload.buttonFg, dpF(20f)))
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = tooltip
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) tooltipText = tooltip
            layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
            setOnClickListener(onClick)
        }
    }

    private fun spaceWidth(widthPx: Int): View = View(hostActivity).apply {
        layoutParams = LinearLayout.LayoutParams(widthPx, ViewGroup.LayoutParams.MATCH_PARENT)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()

    private fun dpF(value: Float): Float = value * resources.displayMetrics.density

    private val resources get() = hostActivity.resources

    private class RowAdapter(
        private val context: Context,
        private val doc: NativeOutputText.Document,
        private val textColor: Int,
        private val ansiPalette: IntArray,
    ) : BaseAdapter() {
        private val highlightColor = (textColor and 0x00FFFFFF) or 0x33000000

        // Per-dialog palette and document. Cache immutable spans, never selectable TextViews.
        private val rows = object : LinkedHashMap<Int, CharSequence>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, CharSequence>?): Boolean = size > 64
        }

        override fun getCount(): Int = doc.rowCount

        override fun getItem(position: Int): String = doc.rawRow(position)

        override fun getItemId(position: Int): Long = position.toLong()

        override fun hasStableIds(): Boolean = true

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val tv = (convertView as? TextView) ?: TextView(context).apply {
                typeface = Typeface.MONOSPACE
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTextColor(textColor)
                setHighlightColor(highlightColor)
                setLineSpacing(0f, 1.30f)
                setTextIsSelectable(true)
                layoutParams = AbsListView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                )
            }
            if (convertView != null) tv.clearFocus()
            tv.text = if (!doc.coloured) doc.rawRow(position) else rows.getOrPut(position) {
                val rendered = doc.renderRow(position, textColor, ansiPalette)
                if (rendered is android.text.Spanned) android.text.SpannedString.valueOf(rendered) else rendered
            }
            return tv
        }
    }

    internal class VectorIconDrawable(
        private val kind: IconKind,
        private val color: Int,
        private val sizePx: Float,
    ) : Drawable() {
        private val path = Path()
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = this@VectorIconDrawable.color
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

        override fun getIntrinsicWidth(): Int = sizePx.roundToInt()

        override fun getIntrinsicHeight(): Int = sizePx.roundToInt()

        override fun draw(canvas: Canvas) {
            val b = bounds
            val w = b.width().toFloat()
            val h = b.height().toFloat()
            if (w <= 0f || h <= 0f) return
            val s = minOf(w, h)
            val ox = b.left + (w - s) * 0.5f
            val oy = b.top + (h - s) * 0.5f
            paint.strokeWidth = s * 0.085f
            path.reset()
            when (kind) {
                IconKind.BACK -> {
                    path.moveTo(ox + s * 0.62f, oy + s * 0.22f)
                    path.lineTo(ox + s * 0.34f, oy + s * 0.50f)
                    path.lineTo(ox + s * 0.62f, oy + s * 0.78f)
                }
                IconKind.TO_END -> {
                    path.moveTo(ox + s * 0.50f, oy + s * 0.20f)
                    path.lineTo(ox + s * 0.50f, oy + s * 0.68f)
                    path.moveTo(ox + s * 0.30f, oy + s * 0.48f)
                    path.lineTo(ox + s * 0.50f, oy + s * 0.68f)
                    path.lineTo(ox + s * 0.70f, oy + s * 0.48f)
                    path.moveTo(ox + s * 0.26f, oy + s * 0.80f)
                    path.lineTo(ox + s * 0.74f, oy + s * 0.80f)
                }
                IconKind.TO_START -> {
                    path.moveTo(ox + s * 0.26f, oy + s * 0.20f)
                    path.lineTo(ox + s * 0.74f, oy + s * 0.20f)
                    path.moveTo(ox + s * 0.50f, oy + s * 0.80f)
                    path.lineTo(ox + s * 0.50f, oy + s * 0.32f)
                    path.moveTo(ox + s * 0.30f, oy + s * 0.52f)
                    path.lineTo(ox + s * 0.50f, oy + s * 0.32f)
                    path.lineTo(ox + s * 0.70f, oy + s * 0.52f)
                }
                IconKind.WRAP -> {
                    path.moveTo(ox + s * 0.15f, oy + s * 0.24f)
                    path.lineTo(ox + s * 0.85f, oy + s * 0.24f)
                    path.moveTo(ox + s * 0.15f, oy + s * 0.48f)
                    path.lineTo(ox + s * 0.69f, oy + s * 0.48f)
                    path.cubicTo(ox + s * 0.91f, oy + s * 0.48f, ox + s * 0.91f, oy + s * 0.76f, ox + s * 0.69f, oy + s * 0.76f)
                    path.lineTo(ox + s * 0.45f, oy + s * 0.76f)
                    path.rLineTo(s * 0.10f, -s * 0.10f)
                    path.moveTo(ox + s * 0.45f, oy + s * 0.76f)
                    path.rLineTo(s * 0.10f, s * 0.10f)
                }
                IconKind.COPY -> {
                    val left1 = ox + s * 0.34f
                    val top1 = oy + s * 0.34f
                    val right1 = ox + s * 0.78f
                    val bottom1 = oy + s * 0.80f
                    val r = s * 0.08f
                    path.addRoundRect(left1, top1, right1, bottom1, r, r, Path.Direction.CW)
                    path.moveTo(ox + s * 0.22f, oy + s * 0.64f)
                    path.lineTo(ox + s * 0.22f, oy + s * 0.24f)
                    path.quadTo(ox + s * 0.22f, oy + s * 0.18f, ox + s * 0.28f, oy + s * 0.18f)
                    path.lineTo(ox + s * 0.64f, oy + s * 0.18f)
                }
            }
            canvas.drawPath(path, paint)
        }

        override fun setAlpha(alpha: Int) {
            paint.alpha = alpha
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            paint.colorFilter = colorFilter
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    companion object {
        private const val ASYNC_PREP_THRESHOLD = 65_536
    }
}

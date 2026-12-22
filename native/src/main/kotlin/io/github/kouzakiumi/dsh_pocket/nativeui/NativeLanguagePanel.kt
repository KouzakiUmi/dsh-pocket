package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.Context
import android.content.res.Configuration
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Android-native language picker list (`dsh/native/language`).
 *
 * Mirrors [PerformancePanel] and [NativeSettingsPage] aesthetics using
 * theme-independent [SettingsIndicator] radio circles, dynamic `sp` text
 * scaling, RTL padding/mirroring, TalkBack single-selection collection
 * semantics, and single-shot tap dispatch.
 */
class NativeLanguagePanel(
    context: Context,
    private val action: (String, Any?) -> Unit,
    private val onHeightChanged: ((Double) -> Unit)? = null,
) : ScrollView(context) {

    private val sync = NativeLanguageSyncState()
    private var model: NativeLanguageModel? = null
    private var lastReportedHeightDp = -1.0
    private var initialized = false
    private var disposed = false

    private val body: LinearLayout
    private val cardView: LinearLayout
    private val rowViews = LinkedHashMap<String, LinearLayout>()
    private val labelViews = LinkedHashMap<String, TextView>()
    private val indicators = LinkedHashMap<String, SettingsIndicator>()

    private val reportRunnable = Runnable { measureAndReportHeight() }

    init {
        isVerticalScrollBarEnabled = true
        body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPaddingRelative(dp(20), 0, dp(20), dp(16))
        }
        cardView = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            clipToOutline = true
            accessibilityDelegate = object : AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.collectionInfo = AccessibilityNodeInfo.CollectionInfo.obtain(
                        NativeLanguageModel.EXPECTED_IDS.size,
                        1,
                        false,
                        AccessibilityNodeInfo.CollectionInfo.SELECTION_MODE_SINGLE,
                    )
                }
            }
        }
        body.addView(cardView, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        addView(body, LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        addOnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ ->
            if ((right - left) != (oldRight - oldLeft) || lastReportedHeightDp < 0) {
                scheduleHeightReport()
            }
        }
        initialized = true
    }

    private fun dp(value: Int) = (resources.displayMetrics.density * value).roundToInt()

    private fun cardDrawable(fill: Int) = GradientDrawable().apply {
        cornerRadius = dp(22).toFloat()
        setColor(fill)
    }

    private fun ensureRows(options: List<NativeLanguageOption>, dividerColor: Int) {
        val currentIds = rowViews.keys.toList()
        val nextIds = options.map { it.id }
        if (currentIds == nextIds) {
            // Update divider colors in place without rebuilding rows.
            for (i in 0 until cardView.childCount) {
                val child = cardView.getChildAt(i)
                if (child.tag == DIVIDER_TAG) child.setBackgroundColor(dividerColor)
            }
            return
        }
        cardView.removeAllViews()
        rowViews.clear()
        labelViews.clear()
        indicators.clear()

        options.forEachIndexed { index, option ->
            if (index > 0) {
                val divider = View(context).apply {
                    tag = DIVIDER_TAG
                    setBackgroundColor(dividerColor)
                    alpha = 0.45f
                }
                val lp = LinearLayout.LayoutParams(
                    MATCH_PARENT,
                    max(1, (resources.displayMetrics.density * 0.5f).roundToInt()),
                ).apply {
                    marginStart = dp(16)
                }
                cardView.addView(divider, lp)
            }

            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(52)
                setPaddingRelative(dp(16), dp(12), dp(14), dp(12))
                tag = option.id
                isFocusable = true
            }
            val label = TextView(context).apply {
                textSize = 16f
                setLineSpacing(dp(1).toFloat(), 1.12f)
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
            }
            row.addView(label, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            cardView.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

            rowViews[option.id] = row
            labelViews[option.id] = label
        }
    }

    private var uiFont = Typeface.DEFAULT

    fun render(data: Map<*, *>, font: Typeface = Typeface.DEFAULT) {
        if (disposed) return
        val next = NativeLanguageModel.parse(data)
            ?: throw IllegalArgumentException("Invalid language picker model")
        if (!sync.onRender(next)) return
        model = next
        uiFont = font

        cardView.background = NativeCardStyle.from(data)?.drawable(cardView, next.card) ?: cardDrawable(next.card)
        ensureRows(next.options, next.divider)
        updateRows(next)
        scheduleHeightReport()
    }

    private fun updateRows(current: NativeLanguageModel) {
        val activeId = sync.selectedId
        val locked = sync.submitted
        current.options.forEachIndexed { index, option ->
            val row = rowViews[option.id] ?: return@forEachIndexed
            val label = labelViews[option.id] ?: return@forEachIndexed
            val selected = option.id == activeId

            label.text = option.label
            label.setTextColor(if (selected) current.accent else current.fg)
            label.setTypeface(uiFont, if (selected) Typeface.BOLD else Typeface.NORMAL)

            indicators.remove(option.id)?.let { row.removeView(it) }
            val indicator = SettingsIndicator(
                context,
                selected,
                if (selected) current.accent else current.muted,
                track = null,
            ).apply {
                isClickable = false
                isFocusable = false
                isEnabled = !locked
            }
            indicators[option.id] = indicator
            row.addView(indicator)

            row.isEnabled = !locked
            row.isClickable = !locked
            row.alpha = if (locked && !selected) 0.5f else 1f
            row.contentDescription = option.label
            row.accessibilityDelegate = object : AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.className = RadioButton::class.java.name
                    info.contentDescription = host.contentDescription
                    info.isCheckable = true
                    info.isChecked = selected
                    info.collectionItemInfo = AccessibilityNodeInfo.CollectionItemInfo.obtain(
                        index,
                        1,
                        0,
                        1,
                        false,
                        selected,
                    )
                }
            }
            if (!locked) {
                row.setOnClickListener { handleTap(option.id) }
            } else {
                row.setOnClickListener(null)
            }
        }
    }

    private fun handleTap(optionId: String) {
        if (disposed) return
        val current = model ?: return
        val payload = sync.onSelectTap(optionId) ?: return
        // Immediately lock all rows and update the radio indicator in place.
        updateRows(current)
        action("select", payload)
    }

    private fun scheduleHeightReport() {
        if (!initialized || disposed) return
        removeCallbacks(reportRunnable)
        post(reportRunnable)
    }

    private fun measureAndReportHeight() {
        if (disposed) return
        val w = width
        if (w <= 0 || model == null) return
        body.measure(
            MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED),
        )
        val nextDp = body.measuredHeight / resources.displayMetrics.density.toDouble()
        if (nextDp > 0 && abs(nextDp - lastReportedHeightDp) >= 0.5) {
            lastReportedHeightDp = nextDp
            onHeightChanged?.invoke(nextDp)
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        for (label in labelViews.values) {
            label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        }
        lastReportedHeightDp = -1.0
        requestLayout()
        scheduleHeightReport()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(reportRunnable)
        super.onDetachedFromWindow()
    }

    fun dispose() {
        disposed = true
        removeCallbacks(reportRunnable)
        for (row in rowViews.values) {
            row.setOnClickListener(null)
        }
    }

    private companion object {
        const val DIVIDER_TAG = "divider"
    }
}

package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.Context
import android.content.res.Configuration
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Android-native settings section for anonymous usage statistics
 * (`dsh/native/usage_stats`).
 *
 * Mirrors [NativeEnginePanel] and [PerformancePanel] aesthetics while preserving
 * row identity across updates so TalkBack focus stays put during rapid toggles.
 * Persistence and `usageStatsProvider` remain owned by Dart; `visible` is sent
 * only after valid content has rendered and the view is actually visible.
 */
class NativeUsageStatsPanel(
    context: Context,
    private val action: (String, Any?) -> Unit,
    private val onHeightChanged: ((Double) -> Unit)? = null,
    private val visibilityCheck: (() -> Boolean)? = null,
) : LinearLayout(context) {

    private val sync = NativeUsageStatsSyncState()
    private var model: NativeUsageStatsModel? = null
    private var lastReportedHeightDp = -1.0
    private var initialized = false
    private var disposed = false
    private var highlightActive = false

    private val headerView: TextView
    private val cardView: LinearLayout
    private val switchRow: LinearLayout
    private val titleView: TextView
    private val footerView: TextView
    private var indicatorView: SettingsIndicator? = null

    private val reportRunnable = Runnable { measureAndReportHeight() }
    private val visibleCheckRunnable = Runnable { checkVisibleAndHighlight() }
    private val clearHighlightRunnable = Runnable {
        if (!disposed) {
            highlightActive = false
            switchRow.background = null
        }
    }

    init {
        orientation = VERTICAL
        setPaddingRelative(dp(16), 0, dp(16), dp(24))

        headerView = TextView(context).apply {
            textSize = 14f
            setTypeface(typeface, Typeface.BOLD)
            setPaddingRelative(dp(12), 0, dp(12), dp(8))
            accessibilityDelegate = object : AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        info.isHeading = true
                    }
                }
            }
        }
        addView(headerView, LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        cardView = LinearLayout(context).apply {
            orientation = VERTICAL
            clipToOutline = true
        }
        addView(cardView, LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        switchRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPaddingRelative(dp(16), dp(12), dp(14), dp(12))
            minimumHeight = dp(52)
            tag = NativeUsageStatsModel.TARGET_ID
        }
        titleView = TextView(context).apply {
            textSize = 15f
            setLineSpacing(dp(1).toFloat(), 1.12f)
        }
        switchRow.addView(titleView, LayoutParams(0, WRAP_CONTENT, 1f))
        cardView.addView(switchRow, LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        footerView = TextView(context).apply {
            textSize = 13f
            setLineSpacing(dp(1).toFloat(), 1.08f)
            setPaddingRelative(dp(12), dp(7), dp(12), 0)
        }
        addView(footerView, LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        addOnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ ->
            if ((right - left) != (oldRight - oldLeft) || lastReportedHeightDp < 0) {
                scheduleHeightReport()
            }
            scheduleVisibleCheck()
        }
        initialized = true
    }

    private fun dp(value: Int) = (resources.displayMetrics.density * value).roundToInt()

    private fun pill(fill: Int) = GradientDrawable().apply {
        cornerRadius = dp(22).toFloat()
        setColor(fill)
    }

    private fun isVisibleNow(): Boolean {
        visibilityCheck?.let { return it() }
        if (!isAttachedToWindow) return false
        if (windowVisibility != View.VISIBLE || visibility != View.VISIBLE || !isShown) return false
        if (width <= 0 || height <= 0) return false
        val rect = Rect()
        return switchRow.getGlobalVisibleRect(rect) && !rect.isEmpty
    }

    private var switchStyle: Map<*, *>? = null

    fun render(data: Map<*, *>) {
        if (disposed) return
        val next = NativeUsageStatsModel.parse(data)
            ?: throw IllegalArgumentException("Invalid usage stats model")
        switchStyle = data["switchStyle"] as? Map<*, *>
        model = next
        val checked = sync.onRender(next)

        headerView.text = next.sectionTitle
        headerView.setTextColor(next.muted)

        cardView.background = NativeCardStyle.from(data)?.drawable(cardView, next.card) ?: pill(next.card)

        titleView.text = next.switchTitle
        titleView.setTextColor(next.fg)

        footerView.text = next.footer
        footerView.setTextColor(next.muted)

        updateSwitchRow(next, checked)
        scheduleHeightReport()
        scheduleVisibleCheck()
    }

    private fun updateSwitchRow(current: NativeUsageStatsModel, checked: Boolean) {
        indicatorView?.let { switchRow.removeView(it) }
        val control = SettingsIndicator(
            context,
            checked,
            if (checked) current.accent else current.muted,
            if (checked) current.selection else current.track,
            style = switchStyle,
        ).apply {
            isEnabled = current.interactive
            isClickable = false
            isFocusable = false
        }
        indicatorView = control
        switchRow.addView(control)

        control.describeRow(switchRow, current.switchTitle, current.footer)
        switchRow.isEnabled = current.interactive
        switchRow.isClickable = current.interactive
        switchRow.alpha = if (current.interactive) 1f else 0.46f
        switchRow.background = if (highlightActive) pill(current.selection) else null

        if (current.interactive) {
            switchRow.setOnClickListener { handleTap() }
        } else {
            switchRow.setOnClickListener(null)
        }
    }

    private fun handleTap() {
        if (disposed) return
        val current = model ?: return
        val (seq, nextEnabled) = sync.onTap(current.interactive) ?: return
        // Refresh indicator & TalkBack checked state in place before notifying Dart.
        updateSwitchRow(current, nextEnabled)
        action("setEnabled", mapOf("enabled" to nextEnabled, "seq" to seq))
    }

    internal fun checkVisibleAndHighlight() {
        if (disposed) return
        val current = model ?: return
        val visible = switchRow.height > 0 && isVisibleNow()
        if (sync.shouldEmitVisible(current.viewEpoch, visible)) {
            // A texture can be fully visible to Android while Flutter clips it.
            // Send the switch position so showing only the header is insufficient.
            val center = (cardView.top + switchRow.top + switchRow.height / 2.0) / resources.displayMetrics.density
            action("visible", mapOf("viewEpoch" to current.viewEpoch, "center" to center))
        }
        if (sync.shouldHighlightTarget(current.target, visible)) {
            highlightActive = true
            switchRow.background = pill(current.selection)
            removeCallbacks(clearHighlightRunnable)
            postDelayed(clearHighlightRunnable, if (current.reducedMotion) 1000L else 1600L)
        }
    }

    private fun scheduleVisibleCheck() {
        if (!initialized || disposed) return
        removeCallbacks(visibleCheckRunnable)
        post(visibleCheckRunnable)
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
        measure(
            MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED),
        )
        val nextDp = measuredHeight / resources.displayMetrics.density.toDouble()
        if (nextDp > 0 && abs(nextDp - lastReportedHeightDp) >= 0.5) {
            lastReportedHeightDp = nextDp
            onHeightChanged?.invoke(nextDp)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        scheduleVisibleCheck()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(reportRunnable)
        removeCallbacks(visibleCheckRunnable)
        removeCallbacks(clearHighlightRunnable)
        if (highlightActive) {
            highlightActive = false
            switchRow.background = null
        }
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility == View.VISIBLE) scheduleVisibleCheck()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == View.VISIBLE) scheduleVisibleCheck()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        headerView.textSize = 14f
        titleView.textSize = 15f
        footerView.textSize = 13f
        lastReportedHeightDp = -1.0
        requestLayout()
        scheduleHeightReport()
    }

    fun dispose() {
        disposed = true
        removeCallbacks(reportRunnable)
        removeCallbacks(visibleCheckRunnable)
        removeCallbacks(clearHighlightRunnable)
    }
}

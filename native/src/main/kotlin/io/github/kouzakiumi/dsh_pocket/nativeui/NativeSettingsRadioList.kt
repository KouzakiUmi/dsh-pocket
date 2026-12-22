package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.Context
import android.graphics.Typeface
import android.content.res.Configuration
import android.graphics.Color
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * A non-scrolling radio group embedded in the Flutter settings page.
 * Subclasses own the selection rules and the request/acknowledgement sequence.
 */
abstract class NativeSettingsRadioList internal constructor(
    context: Context,
    private val ids: List<String>,
    private val onHeightChanged: (Double) -> Unit,
) : LinearLayout(context) {
    protected var disposed = false
        private set
    internal val rows = mutableListOf<RadioRow>()
    private val dividers = mutableListOf<View>()
    private var contentHeight = 0
    private var lastReportedHeightDp = -1.0

    private val reportHeight = Runnable {
        if (disposed || contentHeight == 0) return@Runnable
        val next = contentHeight / resources.displayMetrics.density.toDouble()
        if (abs(next - lastReportedHeightDp) >= 0.5) {
            lastReportedHeightDp = next
            onHeightChanged(next)
        }
    }

    init {
        orientation = VERTICAL
        setBackgroundColor(Color.TRANSPARENT)
        accessibilityDelegate = object : AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.collectionInfo = AccessibilityNodeInfo.CollectionInfo.obtain(
                    ids.size,
                    1,
                    false,
                    AccessibilityNodeInfo.CollectionInfo.SELECTION_MODE_SINGLE,
                )
            }
        }
    }

    protected fun dp(value: Int) = (resources.displayMetrics.density * value).roundToInt()

    protected fun setDividerColor(color: Int) {
        for (divider in dividers) divider.setBackgroundColor(color)
    }

    protected fun rebuildRows(onSelect: (String) -> Unit, accessory: (Int) -> View? = { null }) {
        // A queued click from a covered route must never acquire the next epoch.
        rows.forEach { it.retire() }
        rows.clear()
        dividers.clear()
        removeAllViews()
        val dividerHeight = max(1, (resources.displayMetrics.density * 0.5f).roundToInt())
        ids.forEachIndexed { index, id ->
            if (index > 0) {
                val divider = View(context).apply { alpha = 0.45f }
                dividers.add(divider)
                addView(divider, LayoutParams(MATCH_PARENT, dividerHeight).apply { marginStart = dp(16) })
            }

            val row = RadioRow(context, index, id, accessory(index), onSelect)
            rows.add(row)
            addView(row, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
    }

    internal inner class RadioRow(
        context: Context,
        index: Int,
        val optionId: String,
        accessory: View?,
        onSelect: (String) -> Unit,
    ) : LinearLayout(context) {
        private val title = TextView(context).apply { setLineSpacing(dp(1).toFloat(), 1.12f) }
        private val detail = TextView(context).apply {
            setLineSpacing(dp(1).toFloat(), 1.08f)
            setPaddingRelative(0, dp(2), 0, 0)
        }
        private var checked = false
        private var indicator: SettingsIndicator? = null
        private var ink = 0

        init {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(56)
            setPaddingRelative(dp(16), dp(12), dp(16), dp(12))
            tag = optionId
            isFocusable = true
            setOnClickListener { onSelect(optionId) }
            applySizes()
            val column = LinearLayout(context).apply { orientation = VERTICAL }
            column.addView(title, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            column.addView(detail, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(column, LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = dp(12) })
            if (accessory != null) addView(accessory)
            accessibilityDelegate = object : AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.className = RadioButton::class.java.name
                    info.contentDescription = host.contentDescription
                    info.isCheckable = true
                    info.isChecked = checked
                    info.collectionItemInfo = AccessibilityNodeInfo.CollectionItemInfo.obtain(
                        index, 1, 0, 1, false, checked,
                    )
                }
            }
        }

        private fun applySizes() {
            title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            detail.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        }

        override fun onConfigurationChanged(newConfig: Configuration) {
            super.onConfigurationChanged(newConfig)
            applySizes()
        }

        fun bind(titleText: String, detailText: String, fg: Int, muted: Int, font: Typeface) {
            title.typeface = font
            detail.typeface = font
            title.text = titleText
            title.setTextColor(fg)
            detail.text = detailText
            detail.setTextColor(muted)
            detail.visibility = if (detailText.isNotEmpty()) View.VISIBLE else View.GONE
            contentDescription = listOf(titleText, detailText).filter { it.isNotBlank() }.joinToString(", ")
        }

        fun updateSelection(selected: Boolean, nextInk: Int, enabled: Boolean) {
            isEnabled = enabled
            isClickable = enabled
            indicator?.isEnabled = enabled
            if (indicator != null && checked == selected && ink == nextInk) return
            checked = selected
            ink = nextInk
            indicator?.let { removeView(it) }
            val next = SettingsIndicator(context, checked = selected, ink = ink)
            next.isEnabled = enabled
            indicator = next
            addView(next)
        }

        fun retire() {
            cancelPendingInputEvents()
            setOnClickListener(null)
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        // Report the full content height while respecting Flutter's current constraint.
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        contentHeight = measuredHeight
        setMeasuredDimension(measuredWidth, resolveSize(contentHeight, heightMeasureSpec))
        if (!disposed && rows.isNotEmpty()) {
            removeCallbacks(reportHeight)
            post(reportHeight)
        }
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(reportHeight)
        super.onDetachedFromWindow()
    }

    fun dispose() {
        disposed = true
        removeCallbacks(reportHeight)
        rows.forEach { it.retire() }
    }
}

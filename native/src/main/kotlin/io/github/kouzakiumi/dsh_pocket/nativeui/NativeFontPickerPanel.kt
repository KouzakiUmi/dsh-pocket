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

internal data class NativeFontOption(
    val id: String,
    val label: String,
)

internal data class NativeFontPickerModel(
    val viewEpoch: Int,
    val kind: String,
    val selectedId: String,
    val options: List<NativeFontOption>,
    val sample: String,
    val fg: Int,
    val muted: Int,
    val card: Int,
    val accent: Int,
    val divider: Int,
) {
    companion object {
        private val UI_IDS = listOf("followTheme", "system", "sourceHan")
        private val MONO_IDS = listOf("followTheme", "jetBrains", "maple", "system")
        private const val MAX_TEXT_LENGTH = 256

        private fun expectedIds(kind: String): List<String>? = when (kind) {
            "ui" -> UI_IDS
            "mono" -> MONO_IDS
            else -> null
        }

        private fun parseColor(map: Map<*, *>, key: String): Int? = when (val value = map[key]) {
            is Int -> value
            is Long -> value.takeIf { it in 0..0xffffffffL }?.toInt()
            else -> null
        }

        private fun parseText(map: Map<*, *>, key: String): String? =
            (map[key] as? String)?.takeIf { it.isNotBlank() && it.length <= MAX_TEXT_LENGTH }

        fun parse(value: Any?): NativeFontPickerModel? {
            val map = value as? Map<*, *> ?: return null
            val viewEpoch = (map["viewEpoch"] as? Int)?.takeIf { it >= 1 } ?: return null
            val kind = map["kind"] as? String ?: return null
            val expected = expectedIds(kind) ?: return null
            val selectedId = (map["selectedId"] as? String)?.takeIf { it in expected } ?: return null
            val rawOptions = map["options"] as? List<*> ?: return null
            if (rawOptions.size != expected.size) return null
            val options = rawOptions.mapIndexed { index, raw ->
                val item = raw as? Map<*, *> ?: return null
                val id = expected[index]
                if (item["id"] != id) return null
                NativeFontOption(id, parseText(item, "label") ?: return null)
            }
            val sample = parseText(map, "sample") ?: return null
            val fg = parseColor(map, "fg") ?: return null
            val muted = parseColor(map, "muted") ?: return null
            val card = parseColor(map, "card") ?: return null
            val accent = parseColor(map, "accent") ?: return null
            val divider = parseColor(map, "divider") ?: return null
            return NativeFontPickerModel(
                viewEpoch = viewEpoch,
                kind = kind,
                selectedId = selectedId,
                options = options,
                sample = sample,
                fg = fg,
                muted = muted,
                card = card,
                accent = accent,
                divider = divider,
            )
        }
    }
}

/**
 * Android-native font picker list (`dsh/native/font_picker`).
 *
 * Flutter owns the sheet chrome, route lifecycle, and persistence. The host
 * plugin supplies actual [Typeface] instances via [typefaceFor] so each option
 * previews both its label and sample text in that face.
 */
class NativeFontPickerPanel(
    context: Context,
    private val action: (String, Map<String, Any>) -> Unit,
    private val onHeightChanged: (Double) -> Unit,
    private val typefaceFor: (String, String) -> Typeface,
) : ScrollView(context) {

    private var model: NativeFontPickerModel? = null
    private var selectedId = ""
    private var submitted = false
    private var lastReportedHeightDp = -1.0
    private var disposed = false

    private val body: LinearLayout
    private val cardView: LinearLayout
    private val rowViews = LinkedHashMap<String, LinearLayout>()
    private val labelViews = LinkedHashMap<String, TextView>()
    private val sampleViews = LinkedHashMap<String, TextView>()
    private val indicators = LinkedHashMap<String, SettingsIndicator>()
    private var currentTypefaces: Map<String, Typeface> = emptyMap()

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
                    val rowCount = rowViews.size
                    if (rowCount > 0) {
                        info.collectionInfo = AccessibilityNodeInfo.CollectionInfo.obtain(
                            rowCount,
                            1,
                            false,
                            AccessibilityNodeInfo.CollectionInfo.SELECTION_MODE_SINGLE,
                        )
                    }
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
    }

    private fun dp(value: Int) = (resources.displayMetrics.density * value).roundToInt()

    private fun cardDrawable(fill: Int) = GradientDrawable().apply {
        cornerRadius = dp(22).toFloat()
        setColor(fill)
    }

    fun render(data: Map<*, *>) {
        if (disposed) return
        val next = NativeFontPickerModel.parse(data)
            ?: throw IllegalArgumentException("Invalid font picker model")
        val previous = model
        if (previous != null && next.viewEpoch < previous.viewEpoch) return

        // Resolve every typeface before committing state or touching views so
        // loader failures leave the panel cleanly retryable.
        val resolvedTypefaces = LinkedHashMap<String, Typeface>(next.options.size)
        for (option in next.options) {
            resolvedTypefaces[option.id] = typefaceFor(next.kind, option.id)
        }

        if (previous == null || next.viewEpoch > previous.viewEpoch) {
            submitted = false
        } else {
            require(next.kind == previous.kind) { "Changed font category within one view epoch" }
        }
        if (!submitted) {
            selectedId = next.selectedId
        }
        model = next
        currentTypefaces = resolvedTypefaces

        cardView.background = NativeCardStyle.from(data)?.drawable(cardView, next.card) ?: cardDrawable(next.card)
        ensureRows(next, previous?.kind == next.kind)
        updateRows(next)
        scheduleHeightReport()
    }

    private fun ensureRows(current: NativeFontPickerModel, reuse: Boolean) {
        // Each category has a fixed, validated row order.
        if (reuse) {
            for (i in 0 until cardView.childCount) {
                val child = cardView.getChildAt(i)
                if (child.tag == DIVIDER_TAG) child.setBackgroundColor(current.divider)
            }
            return
        }
        cardView.removeAllViews()
        rowViews.clear()
        labelViews.clear()
        sampleViews.clear()
        indicators.clear()

        current.options.forEachIndexed { index, option ->
            if (index > 0) {
                val divider = View(context).apply {
                    tag = DIVIDER_TAG
                    setBackgroundColor(current.divider)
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
                minimumHeight = dp(64)
                setPaddingRelative(dp(16), dp(8), dp(14), dp(8))
                tag = option.id
                isFocusable = true
            }
            val textColumn = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
            }
            val label = TextView(context).apply {
                includeFontPadding = false
                textSize = 16f
                setLineSpacing(dp(1).toFloat(), 1.12f)
                gravity = Gravity.START
            }
            val sample = TextView(context).apply {
                includeFontPadding = false
                textSize = 14f
                setLineSpacing(dp(1).toFloat(), 1.12f)
                gravity = Gravity.START
                setPaddingRelative(0, dp(2), 0, 0)
            }
            textColumn.addView(label, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            textColumn.addView(sample, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            row.addView(textColumn, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            cardView.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

            rowViews[option.id] = row
            labelViews[option.id] = label
            sampleViews[option.id] = sample
        }
    }

    private fun updateRows(current: NativeFontPickerModel) {
        val locked = submitted
        current.options.forEachIndexed { index, option ->
            val row = rowViews[option.id] ?: return@forEachIndexed
            val label = labelViews[option.id] ?: return@forEachIndexed
            val sample = sampleViews[option.id] ?: return@forEachIndexed
            val selected = option.id == selectedId
            val typeface = currentTypefaces[option.id]

            label.text = option.label
            label.typeface = typeface
            label.setTextColor(if (selected) current.accent else current.fg)

            sample.text = current.sample
            sample.typeface = typeface
            sample.setTextColor(current.muted)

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
            row.contentDescription = "${option.label}, ${current.sample}"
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
                row.setOnClickListener { handleTap(current, option.id) }
            } else {
                row.setOnClickListener(null)
            }
        }
    }

    private fun handleTap(current: NativeFontPickerModel, optionId: String) {
        // A detached row may still have a queued click, including "system"
        // which is a valid ID in both categories.
        if (disposed || submitted || model !== current) return
        submitted = true
        selectedId = optionId
        updateRows(current)
        action("select", mapOf("viewEpoch" to current.viewEpoch, "kind" to current.kind, "id" to optionId))
    }

    private fun scheduleHeightReport() {
        if (disposed) return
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
            onHeightChanged(nextDp)
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        for (label in labelViews.values) {
            label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        }
        for (sample in sampleViews.values) {
            sample.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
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

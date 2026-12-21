package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

internal data class NativeSlimModeRow(
    val id: String,
    val title: String,
    val detail: String,
    val icon: Int,
    val shown: Boolean,
)

internal data class NativeSlimModeModel(
    val viewEpoch: Int,
    val revision: Int,
    val loaded: Boolean,
    val rows: List<NativeSlimModeRow>,
    val fg: Int,
    val muted: Int,
    val accent: Int,
    val onAccent: Int,
    val track: Int,
    val thumb: Int,
    val divider: Int,
) {
    companion object {
        val EXPECTED_IDS = listOf("companion", "tavern", "pets", "community", "workshop")
        private const val MAX_TITLE_LENGTH = 256
        private const val MAX_DETAIL_LENGTH = 512

        private fun parseColor(map: Map<*, *>, key: String): Int? = when (val value = map[key]) {
            is Int -> value
            is Long -> value.takeIf { it in 0..0xffffffffL }?.toInt()
            else -> null
        }

        private fun parseRequiredText(map: Map<*, *>, key: String, maxLen: Int): String? =
            (map[key] as? String)?.takeIf { it.isNotBlank() && it.length <= maxLen }

        private fun parseOptionalText(map: Map<*, *>, key: String, maxLen: Int): String? =
            (map[key] as? String)?.takeIf { it.length <= maxLen }

        fun parse(value: Any?): NativeSlimModeModel? {
            val map = value as? Map<*, *> ?: return null
            val viewEpoch = (map["viewEpoch"] as? Int)?.takeIf { it >= 1 } ?: return null
            val revision = (map["revision"] as? Int)?.takeIf { it >= 0 } ?: return null
            val loaded = map["loaded"] as? Boolean ?: return null
            val rawRows = map["rows"] as? List<*> ?: return null
            if (rawRows.size != EXPECTED_IDS.size) return null
            val rows = rawRows.mapIndexed { index, raw ->
                val item = raw as? Map<*, *> ?: return null
                val id = EXPECTED_IDS[index]
                if (item["id"] != id) return null
                val title = parseRequiredText(item, "title", MAX_TITLE_LENGTH) ?: return null
                val detail = parseOptionalText(item, "detail", MAX_DETAIL_LENGTH) ?: return null
                val icon = (item["icon"] as? Int)?.takeIf { it in 0xe000..0xf8ff } ?: return null
                val shown = item["shown"] as? Boolean ?: return null
                NativeSlimModeRow(id, title, detail, icon, shown)
            }
            val fg = parseColor(map, "fg") ?: return null
            val muted = parseColor(map, "muted") ?: return null
            val accent = parseColor(map, "accent") ?: return null
            val onAccent = parseColor(map, "onAccent") ?: return null
            val track = parseColor(map, "track") ?: return null
            val thumb = parseColor(map, "thumb") ?: return null
            val divider = parseColor(map, "divider") ?: return null
            return NativeSlimModeModel(
                viewEpoch = viewEpoch,
                revision = revision,
                loaded = loaded,
                rows = rows,
                fg = fg,
                muted = muted,
                accent = accent,
                onAccent = onAccent,
                track = track,
                thumb = thumb,
                divider = divider,
            )
        }
    }
}

/**
 * Android-native slim mode switch list (`dsh/native/slim_mode`).
 *
 * Renders transparently at natural content height inside Flutter's
 * `SettingsSection`, letting the outer page handle scrolling. Reuses
 * [SettingsIndicator] for theme-independent switch geometry and TalkBack
 * semantics, guards rapid toggles against stale revisions, and isolates old
 * `viewEpoch` renders.
 */
class NativeSlimModePanel(
    context: Context,
    private val action: (String, Map<String, Any>) -> Unit,
    private val onHeightChanged: (Double) -> Unit,
) : LinearLayout(context) {

    private var activeEpoch = 0
    private var localSeq = 0
    private var disposed = false
    private val switches = mutableListOf<FeatureRow>()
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
    }

    private fun dp(value: Int) = (resources.displayMetrics.density * value).roundToInt()

    private var switchStyle: Map<*, *>? = null

    fun render(data: Map<*, *>, iconTypeface: Typeface, font: Typeface = Typeface.DEFAULT) {
        if (disposed) return
        val next = NativeSlimModeModel.parse(data)
            ?: throw IllegalArgumentException("Invalid slim mode model")
        if (next.viewEpoch < activeEpoch) return
        if (next.viewEpoch != activeEpoch) {
            activeEpoch = next.viewEpoch
            rebuildRows()
        } else if (next.revision < localSeq) {
            // A delayed render (including the disabled loading state) cannot
            // replace a more recent set of taps awaiting acknowledgement.
            return
        }
        switchStyle = data["switchStyle"] as? Map<*, *>
        localSeq = next.revision
        for (divider in dividers) divider.setBackgroundColor(next.divider)
        next.rows.forEachIndexed { index, item -> switches[index].bind(next, item, iconTypeface, font) }
    }

    private fun rebuildRows() {
        // Retire listeners and queued clicks with the old route. Keep row
        // identity stable for all preference and style updates within a route.
        switches.forEach { it.retire() }
        switches.clear()
        dividers.clear()
        removeAllViews()
        val dividerHeight = max(1, (resources.displayMetrics.density * 0.5f).roundToInt())
        for (id in NativeSlimModeModel.EXPECTED_IDS) {
            if (switches.isNotEmpty()) {
                val divider = View(context).apply { alpha = 0.45f }
                dividers.add(divider)
                addView(divider, LayoutParams(MATCH_PARENT, dividerHeight).apply { marginStart = dp(52) })
            }
            val row = FeatureRow(context).apply { tag = id }
            switches.add(row)
            addView(row, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
    }

    private inner class FeatureRow(context: Context) : LinearLayout(context) {
        private val icon = TextView(context).apply {
            gravity = Gravity.CENTER
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            includeFontPadding = false
        }
        private val title = TextView(context).apply { setLineSpacing(dp(1).toFloat(), 1.12f) }
        private val detail = TextView(context).apply {
            setLineSpacing(dp(1).toFloat(), 1.08f)
            setPaddingRelative(0, dp(2), 0, 0)
        }
        private var indicator: SettingsIndicator? = null
        private var shown = false

        init {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(64)
            setPaddingRelative(dp(16), dp(12), dp(16), dp(12))
            applySizes()
            addView(icon, LayoutParams(dp(24), WRAP_CONTENT).apply { marginEnd = dp(12) })
            val column = LinearLayout(context).apply { orientation = VERTICAL }
            column.addView(title, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            column.addView(detail, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(column, LayoutParams(0, WRAP_CONTENT, 1f))
        }

        private fun applySizes() {
            icon.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 22f)
            title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            detail.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        }

        override fun onConfigurationChanged(newConfig: Configuration) {
            super.onConfigurationChanged(newConfig)
            applySizes()
        }

        fun bind(current: NativeSlimModeModel, item: NativeSlimModeRow, iconTypeface: Typeface, font: Typeface) {
            title.typeface = font
            detail.typeface = font
            icon.typeface = iconTypeface
            icon.text = String(Character.toChars(item.icon))
            icon.setTextColor(current.muted)
            title.text = item.title
            title.setTextColor(current.fg)
            detail.text = item.detail
            detail.setTextColor(current.muted)
            detail.visibility = if (item.detail.isNotEmpty()) View.VISIBLE else View.GONE
            shown = item.shown
            updateSwitch(current, item)
            isEnabled = current.loaded
            alpha = if (isEnabled) 1f else 0.5f
            setOnClickListener {
                if (disposed || !isEnabled || current.viewEpoch != activeEpoch) return@setOnClickListener
                shown = !shown
                updateSwitch(current, item)
                action("toggle", mapOf(
                    "viewEpoch" to current.viewEpoch,
                    "seq" to ++localSeq,
                    "id" to item.id,
                    "shown" to shown,
                ))
            }
            isClickable = current.loaded
        }

        private fun updateSwitch(current: NativeSlimModeModel, item: NativeSlimModeRow) {
            indicator?.let { removeView(it) }
            val next = SettingsIndicator(
                context,
                checked = shown,
                style = switchStyle,
                ink = if (shown) current.onAccent else current.thumb,
                track = if (shown) current.accent else current.track,
            )
            next.isEnabled = current.loaded
            next.describeRow(this, item.title, item.detail)
            indicator = next
            addView(next)
        }

        fun retire() {
            cancelPendingInputEvents()
            setOnClickListener(null)
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        // Flutter sets an initial fixed height. Measure the entire column for
        // wrapping and report that height without breaking the host constraint.
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        contentHeight = measuredHeight
        setMeasuredDimension(measuredWidth, resolveSize(contentHeight, heightMeasureSpec))
        if (!disposed && activeEpoch > 0) {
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
        switches.forEach { it.retire() }
    }
}

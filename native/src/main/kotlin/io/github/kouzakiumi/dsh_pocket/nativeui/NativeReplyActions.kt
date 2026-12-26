package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import kotlin.math.roundToInt

/** A horizontal row of reply actions. The parent owns its exact width and height. */
class NativeReplyActions(
    context: Context,
    private val action: (String, Map<String, Any>) -> Unit,
) : LinearLayout(context) {

    internal data class Row(
        val label: String,
        val icon: Int,
        val active: Boolean,
        val busy: Boolean,
        val enabled: Boolean,
    )

    internal data class Model(
        val revision: Int,
        val fg: Int,
        val accent: Int,
        val rows: List<Row>,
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

            private fun row(raw: Any?): Row? {
                val map = raw as? Map<*, *> ?: return null
                val label = (map["label"] as? String)?.takeIf { it.isNotBlank() } ?: return null
                val icon = codePoint(map["icon"]) ?: return null
                val active = map["active"] as? Boolean ?: return null
                val busy = map["busy"] as? Boolean ?: return null
                val enabled = map["enabled"] as? Boolean ?: return null
                return Row(label = label, icon = icon, active = active, busy = busy, enabled = enabled)
            }

            fun parse(value: Any?): Model? {
                val map = value as? Map<*, *> ?: return null
                val revision = (map["revision"] as? Int)?.takeIf { it >= 1 } ?: return null
                val fg = color(map, "fg") ?: return null
                val accent = color(map, "accent") ?: return null
                val rawRows = map["rows"] as? List<*> ?: return null
                if (rawRows.isEmpty() || rawRows.size > 6) return null
                val rows = ArrayList<Row>(rawRows.size)
                for (entry in rawRows) rows.add(row(entry) ?: return null)
                return Model(revision = revision, fg = fg, accent = accent, rows = rows)
            }
        }
    }

    private var model: Model? = null
    private var iconTypeface: Typeface = Typeface.DEFAULT
    private var disposed = false
    private val buttons = mutableListOf<FrameLayout>()

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        isBaselineAligned = false
    }

    fun render(data: Map<*, *>, icons: Typeface) {
        if (disposed) return
        val next = Model.parse(data) ?: throw IllegalArgumentException("Invalid reply actions model")
        val previous = model
        if (previous != null && next.revision < previous.revision) return
        if (next == previous && icons == iconTypeface) return

        model = next
        iconTypeface = icons
        rebuild(next)
    }

    fun dispose() {
        if (disposed) return
        disposed = true
        clearButtons()
        model = null
        removeAllViews()
    }

    private fun clearButtons() {
        for (button in buttons) {
            button.setOnClickListener(null)
            button.setOnLongClickListener(null)
        }
        buttons.clear()
    }

    private fun rebuild(current: Model) {
        clearButtons()
        removeAllViews()
        for ((index, row) in current.rows.withIndex()) {
            val button = FrameLayout(context).apply {
                tag = "reply-action:$index"
                contentDescription = row.label
                isEnabled = row.enabled
                isClickable = row.enabled
                isFocusable = row.enabled
                isSelected = row.active
                isActivated = row.active
                alpha = if (row.enabled) 1f else 0.45f
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
                tooltipText = row.label
                background = RippleDrawable(
                    ColorStateList.valueOf((current.accent and 0x00FFFFFF) or 0x28000000),
                    null,
                    GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(Color.WHITE)
                    },
                )
                accessibilityDelegate = object : AccessibilityDelegate() {
                    override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                        super.onInitializeAccessibilityNodeInfo(host, info)
                        info.className = Button::class.java.name
                        info.isEnabled = row.enabled
                        info.isSelected = row.active
                    }
                }
            }

            val tint = if (row.active) current.accent else current.fg
            // Completed replies can occupy many rows in one viewport. Only
            // allocate a drawable and animator for a live operation.
            if (row.busy) {
                val progress = ProgressBar(context).apply {
                    tag = "reply-progress:$index"
                    isIndeterminate = true
                    importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
                    indeterminateTintList = ColorStateList.valueOf(tint)
                }
                button.addView(progress, FrameLayout.LayoutParams(dp(16), dp(16), Gravity.CENTER))
            } else {
                val icon = TextView(context).apply {
                    tag = "reply-icon:$index"
                    text = String(Character.toChars(row.icon))
                    typeface = iconTypeface
                    setTextSize(TypedValue.COMPLEX_UNIT_DIP, 20f)
                    maxLines = 1
                    includeFontPadding = false
                    gravity = Gravity.CENTER
                    setTextColor(tint)
                    importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
                }
                button.addView(icon, FrameLayout.LayoutParams(dp(20), FrameLayout.LayoutParams.MATCH_PARENT, Gravity.CENTER))
            }
            if (row.enabled) {
                button.setOnClickListener { emitPick(current.revision, index) }
            }
            addView(button, LinearLayout.LayoutParams(0, dp(36), 1f))
            buttons.add(button)
        }
    }

    private fun emitPick(boundRevision: Int, index: Int) {
        val current = model ?: return
        if (disposed || boundRevision != current.revision) return
        val row = current.rows.getOrNull(index) ?: return
        if (!row.enabled) return
        action("pick", mapOf("revision" to current.revision, "index" to index))
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()
}

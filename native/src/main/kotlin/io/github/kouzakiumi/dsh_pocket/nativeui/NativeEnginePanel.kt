package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.Switch
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Android-native developer engine control panel (`dsh/native/engine`).
 *
 * Mirrors [PerformancePanel] aesthetics and receives pre-resolved labels, availability flags,
 * current launch mode text, and theme colors from Dart so status ownership and localization
 * stay in one place.
 */
class NativeEnginePanel(
    context: Context,
    private val action: (String, Any?) -> Unit,
    private val onHeightChanged: ((Double) -> Unit)? = null,
) : LinearLayout(context) {

    private var model: Map<*, *> = emptyMap<String, Any>()
    private var lastReportedHeightDp = -1.0
    private val reportRunnable = Runnable { measureAndReportHeight() }

    init {
        orientation = VERTICAL
        setPadding(dp(16), 0, dp(16), dp(24))
        addOnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ ->
            if ((right - left) != (oldRight - oldLeft) || lastReportedHeightDp < 0) {
                scheduleHeightReport()
            }
        }
    }

    private fun dp(value: Int) = (resources.displayMetrics.density * value).roundToInt()

    private fun text(key: String): String = model[key] as? String ?: ""

    private fun flag(key: String): Boolean = model[key] == true

    private fun color(key: String, fallback: Int = 0): Int =
        (model[key] as? Number)?.toInt() ?: fallback

    private fun cardDrawable(fill: Int) = GradientDrawable().apply {
        cornerRadius = dp(22).toFloat()
        setColor(fill)
    }

    private fun label(
        value: String,
        size: Float,
        ink: String = "fg",
        bold: Boolean = false,
    ) = TextView(context).apply {
        text = value
        textSize = size
        setTextColor(color(ink))
        if (bold) setTypeface(typeface, Typeface.BOLD)
        if (size < 15) setLineSpacing(dp(1).toFloat(), 1.08f)
    }

    private fun addDivider(card: LinearLayout) {
        if (card.childCount == 0) return
        val divider = View(context).apply {
            setBackgroundColor(color("divider"))
            alpha = 0.45f
        }
        val params = LayoutParams(MATCH_PARENT, max(1, (resources.displayMetrics.density * 0.5f).roundToInt())).apply {
            marginStart = dp(16)
        }
        card.addView(divider, params)
    }

    private fun addRow(
        card: LinearLayout,
        id: String,
        title: String,
        subtitle: String = "",
        trailing: View? = null,
        enabled: Boolean = true,
        onTap: (() -> Unit)? = null,
    ) {
        addDivider(card)
        val line = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(12), dp(14), dp(12))
            minimumHeight = dp(52)
            tag = id

            addView(
                LinearLayout(context).apply {
                    orientation = VERTICAL
                    addView(label(title, 15f))
                    if (subtitle.isNotEmpty()) {
                        addView(label(subtitle, 13f, "muted").apply { setPadding(0, dp(2), 0, 0) })
                    }
                },
                LayoutParams(0, WRAP_CONTENT, 1f),
            )

            trailing?.let { control ->
                control.isEnabled = enabled
                control.isClickable = false
                control.isFocusable = false
                val lp = (control.layoutParams as? LayoutParams)
                    ?: LayoutParams(WRAP_CONTENT, WRAP_CONTENT)
                lp.marginStart = dp(12)
                cardTrailingAdjust(control)
                addView(control, lp)
            }

            if (trailing is Switch) {
                // A single focus target with the same gated action as a tap on
                // the row. Never let a child switch mutate its own state.
                trailing.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
                isFocusable = true
                contentDescription = listOf(title, subtitle).filter { it.isNotBlank() }.joinToString(", ")
                accessibilityDelegate = object : View.AccessibilityDelegate() {
                    override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                        super.onInitializeAccessibilityNodeInfo(host, info)
                        info.className = Switch::class.java.name
                        info.isCheckable = true
                        info.isChecked = trailing.isChecked
                    }
                }
            }
            isEnabled = enabled
            if (onTap != null && enabled) {
                isClickable = true
                setOnClickListener { onTap() }
            } else if (!enabled && onTap != null) {
                alpha = 0.46f
            }
        }
        card.addView(line, MATCH_PARENT, WRAP_CONTENT)
    }

    private fun cardTrailingAdjust(control: View) {
        if (control is Switch) {
            control.minWidth = 0
        }
    }

    private fun addToggle(
        card: LinearLayout,
        id: String,
        checked: Boolean,
        enabled: Boolean,
    ) {
        val title = text("${id}Title")
        val hint = text("${id}Hint")
        val control = Switch(context).apply {
            isChecked = checked
            contentDescription = title
            if (checked) {
                thumbTintList = ColorStateList.valueOf(color("accent"))
                trackTintList = ColorStateList.valueOf(color("selection"))
            } else {
                thumbTintList = ColorStateList.valueOf(color("muted"))
                trackTintList = ColorStateList.valueOf(color("track"))
            }
        }
        addRow(
            card = card,
            id = id,
            title = title,
            subtitle = hint,
            trailing = control,
            enabled = enabled,
            onTap = { action(id, !checked) },
        )
    }

    fun render(data: Map<*, *>) {
        model = data
        removeAllViews()

        val sectionTitle = text("developerTitle")
        if (sectionTitle.isNotEmpty()) {
            addView(
                label(sectionTitle, 14f, "muted", bold = true).apply {
                    setPadding(dp(12), 0, dp(12), dp(8))
                },
                LayoutParams(MATCH_PARENT, WRAP_CONTENT),
            )
        }

        val card = LinearLayout(context).apply {
            orientation = VERTICAL
            background = cardDrawable(color("card"))
            clipToOutline = true
        }
        addView(card, LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        // Trace diagnostics row
        addRow(
            card = card,
            id = "trace",
            title = text("traceTitle"),
            trailing = label("›", 18f, "muted"),
            enabled = true,
            onTap = { action("openTrace", null) },
        )

        // Current execution / launch mode display
        addRow(
            card = card,
            id = "currentMode",
            title = text("currentModeTitle"),
            subtitle = text("currentModeHint"),
            trailing = label(text("currentModeValue"), 14f, "muted"),
            enabled = true,
            onTap = null,
        )

        // Conditional return-to-compatible row after failed direct launch
        if (flag("showReturnCompatible")) {
            addRow(
                card = card,
                id = "returnCompatible",
                title = text("returnCompatibleTitle"),
                subtitle = text("returnCompatibleHint"),
                trailing = label("›", 18f, "muted"),
                enabled = flag("returnCompatibleEnabled"),
                onTap = { action("returnCompatible", null) },
            )
        }

        // Personal Root switch
        addToggle(
            card = card,
            id = "root",
            checked = flag("rootValue"),
            enabled = flag("rootEnabled"),
        )

        // KernelSU guardian module export row
        val exporting = flag("exporting")
        val exportTrailing: View = if (exporting) {
            ProgressBar(context, null, android.R.attr.progressBarStyleSmall).apply {
                isIndeterminate = true
                layoutParams = LayoutParams(dp(20), dp(20))
            }
        } else {
            label("↓", 17f, "muted")
        }
        addRow(
            card = card,
            id = "exportGuardian",
            title = text("exportTitle"),
            subtitle = text("exportHint"),
            trailing = exportTrailing,
            enabled = !exporting,
            onTap = { action("exportGuardian", null) },
        )

        // Direct launch switch (when both Root & Direct/tawcroot are off, PRoot compatible is selected)
        addToggle(
            card = card,
            id = "direct",
            checked = flag("directValue"),
            enabled = flag("directEnabled"),
        )

        // tawcroot fast launch switch
        addToggle(
            card = card,
            id = "tawc",
            checked = flag("tawcValue"),
            enabled = flag("tawcEnabled"),
        )

        scheduleHeightReport()
    }

    private fun scheduleHeightReport() {
        removeCallbacks(reportRunnable)
        post(reportRunnable)
    }

    private fun measureAndReportHeight() {
        val w = width
        if (w <= 0) return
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

    fun dispose() {
        removeCallbacks(reportRunnable)
    }
}

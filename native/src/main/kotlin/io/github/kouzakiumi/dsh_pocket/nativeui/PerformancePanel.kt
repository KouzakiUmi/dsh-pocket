package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.Context
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.roundToInt

/** Android-only controls. The same preference owner handles startup, thermal changes and resets. */
class PerformancePanel(context: Context, private val change: (String, Any?) -> Unit) : ScrollView(context) {
    private fun dp(value: Int) = (resources.displayMetrics.density * value).roundToInt()
    private val body = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(8), dp(16), dp(92))
    }
    private var uiFont = Typeface.DEFAULT
    private var expanded = false
    private var revealed = false
    private val detailIds = listOf("progressiveBlur", "textShimmer", "textScramble", "dynamicToolbar")
    private fun target() = when (val id = text("target")) {
        "refresh-rate" -> "refresh"
        "fluid-motion" -> "fluid"
        "progressive-blur" -> "progressiveBlur"
        "text-shimmer" -> "textShimmer"
        "text-scramble" -> "textScramble"
        "dynamic-toolbar" -> "dynamicToolbar"
        "animations", "blur" -> id
        else -> null
    }

    private var model: Map<*, *> = emptyMap<String, Any>()
    private fun text(key: String) = model[key] as? String ?: ""
    private fun color(key: String) = (model[key] as Number).toInt()
    private fun flag(key: String) = model[key] == true
    private fun pill(value: Int) = GradientDrawable().apply {
        cornerRadius = dp(22).toFloat()
        setColor(value)
    }

    init { addView(body, LayoutParams(MATCH_PARENT, WRAP_CONTENT)) }

    private fun label(value: String, size: Float, ink: String = "fg", bold: Boolean = false) =
        TextView(context).apply {
            text = value
            textSize = size
            setTextColor(color(ink))
            setTypeface(uiFont, if (bold) Typeface.BOLD else Typeface.NORMAL)
            if (size < 15) setLineSpacing(dp(1).toFloat(), 1.04f)
        }

    private fun group(): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        background = NativeCardStyle.from(model)?.drawable(this, color("card")) ?: pill(color("card"))
        clipToOutline = true
        body.addView(this, MATCH_PARENT, WRAP_CONTENT)
    }

    private fun note(value: String) {
        body.addView(label(value, 13f, "muted").apply { setPadding(dp(12), dp(7), dp(12), dp(22)) })
    }

    private fun row(parent: LinearLayout, id: String, control: View? = null, enabled: Boolean = true, tap: () -> Unit) {
        val line = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(12), dp(14), dp(12))
            minimumHeight = dp(54)
            tag = id
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(label(text(id + "Title"), 16f, if (id == "reset") "accent" else "fg"))
                val hint = text(id + "Hint")
                if (hint.isNotEmpty()) addView(label(hint, 13f, "muted"))
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            control?.let {
                it.isEnabled = enabled
                it.isClickable = false
                it.isFocusable = false
                if (it is SettingsIndicator) {
                    it.describeRow(this, text(id + "Title"), text(id + "Hint"))
                }
                addView(it)
            }
            isEnabled = enabled
            if (enabled) setOnClickListener { tap() } else alpha = 0.46f
        }
        parent.addView(line, MATCH_PARENT, WRAP_CONTENT)
    }

    private fun toggle(group: LinearLayout, id: String, enabled: Boolean = true) {
        val checked = flag(id)
        val control = SettingsIndicator(
            context, checked,
            color(if (checked) "accent" else "muted"),
            color(if (checked) "selection" else "track"),
            style = model["switchStyle"] as? Map<*, *>,
        )
        row(group, id, control, enabled) { change(id, !checked) }
    }

    fun render(data: Map<*, *>, font: Typeface = Typeface.DEFAULT) {
        uiFont = font
        val y = scrollY
        model = data
        if (!revealed && target() in detailIds) expanded = true
        body.removeAllViews()
        val modes = group()
        for (mode in listOf("auto", "full", "light")) {
            val selected = text("mode") == mode
            val radio = SettingsIndicator(context, selected, color(if (selected) "accent" else "muted"))
            row(modes, mode, radio) { change("mode", mode) }
        }
        note(text("hint"))
        val rates = group().apply { tag = "refresh" }
        rates.addView(label(text("refreshTitle"), 16f).apply { setPadding(dp(16), dp(14), dp(16), dp(6)) })
        val segments = LinearLayout(context).apply { setPadding(dp(8), 0, dp(8), dp(8)) }
        for (key in listOf("auto", "max", "system")) {
            val selected = text("refresh") == key
            segments.addView(label(text("rate_$key"), 14f, if (selected) "accent" else "fg", selected).apply {
                isSelected = selected
                gravity = Gravity.CENTER
                minimumHeight = dp(48)
                if (selected) background = pill(color("selection"))
                setOnClickListener { change("refresh", key) }
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        }
        rates.addView(segments, MATCH_PARENT, WRAP_CONTENT)
        note(text("refreshHint"))
        body.addView(label(text("effects"), 14f, "muted", true).apply { setPadding(dp(12), 0, dp(12), dp(8)) })
        val effects = group()
        toggle(effects, "blur")
        toggle(effects, "animations")
        if (flag("animations") && flag("motionAllowed")) {
            toggle(effects, "fluid")
            val count = detailIds.count { flag(it) }
            row(effects, "details", label("$count/4  " + if (expanded) "⌃" else "⌄", 14f, "muted")) {
                expanded = !expanded
                render(model, uiFont)
            }
            if (expanded) detailIds.forEach { toggle(effects, it, it != "progressiveBlur" || flag("blur")) }
        }
        if (flag("overrides")) row(effects, "reset") { change("reset", null) }
        // ScrollView clamps the offset against the new content during layout.
        scrollTo(0, y)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        if (revealed || height == 0) return
        val id = target() ?: return
        // If motion is disabled, show the switch that controls the hidden row.
        val row = body.findViewWithTag<View>(id) ?: body.findViewWithTag<View>("animations") ?: return
        revealed = true
        val bounds = Rect()
        row.getDrawingRect(bounds)
        offsetDescendantRectToMyCoords(row, bounds)
        scrollTo(0, bounds.top - (height - bounds.height()) / 3)
        val before = row.background
        row.background = pill(color("selection"))
        row.postDelayed({ row.background = before }, 1600L)
    }
}

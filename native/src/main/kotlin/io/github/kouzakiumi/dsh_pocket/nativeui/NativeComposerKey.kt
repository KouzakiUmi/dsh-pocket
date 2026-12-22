package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.RippleDrawable
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ProgressBar
import android.widget.TextView
import kotlin.math.roundToInt

internal data class ComposerKeyModel(
    val revision: Int,
    val mode: String,
    val icon: Int,
    val iconSize: Float,
    val label: String,
    val enabled: Boolean,
    val busy: Boolean,
    val fill: Int,
    val foreground: Int,
    val shape: String,
    val options: Boolean,
    val outline: Int,
    val outlineWidth: Float,
) {
    companion object {
        private val MODES = setOf("send", "stopRun", "mic", "stopVoice", "attach", "cancelVoice", "done", "hiveAttach")

        private fun color(raw: Any?): Int? = when (raw) {
            is Int -> raw
            is Long -> raw.takeIf { it in 0L..0xFFFF_FFFFL }?.toInt()
            else -> null
        }

        fun parse(data: Map<*, *>): ComposerKeyModel? {
            val revision = (data["revision"] as? Int)?.takeIf { it > 0 } ?: return null
            val mode = (data["mode"] as? String)?.takeIf { it in MODES } ?: return null
            val icon = (data["icon"] as? Int)?.takeIf { it > 0 && it !in 0xd800..0xdfff && Character.isValidCodePoint(it) } ?: return null
            val iconSize = (data["iconSize"] as? Number)?.toFloat()?.takeIf { it.isFinite() && it in 1f..36f } ?: return null
            val label = (data["label"] as? String)?.takeIf(String::isNotBlank) ?: return null
            val enabled = data["enabled"] as? Boolean ?: return null
            val busy = data["busy"] as? Boolean ?: return null
            val fill = color(data["fill"]) ?: return null
            val foreground = color(data["fg"]) ?: return null
            val shape = (data["shape"] as? String)?.takeIf { it in setOf("circle", "squircle", "square") } ?: return null
            val options = data["options"] as? Boolean ?: return null
            val outline = color(data["outline"]) ?: return null
            val outlineWidth = (data["outlineWidth"] as? Number)?.toFloat()?.takeIf { it.isFinite() && it in 0f..3f } ?: return null
            if (enabled && busy || options && (!enabled || mode != "send")) return null
            return ComposerKeyModel(
                revision, mode, icon, iconSize, label, enabled, busy, fill, foreground,
                shape, options, outline, outlineWidth,
            )
        }
    }
}

/** One 36dp composer action. Business state and effects stay with the draft owner. */
class NativeComposerKey(
    context: Context,
    private val action: (String, Map<String, Any>) -> Unit,
) : FrameLayout(context) {
    private val icon = TextView(context)
    private val progress = ProgressBar(context)
    private val press = MessagePress { post(it) }
    private var model: ComposerKeyModel? = null
    private var sequence = 0
    private var disposed = false

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        icon.apply {
            includeFontPadding = false
            gravity = android.view.Gravity.CENTER
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        addView(icon, LayoutParams(dp(22), dp(22), android.view.Gravity.CENTER))
        progress.apply {
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            isIndeterminate = true
            visibility = View.GONE
        }
        addView(progress, LayoutParams(dp(16), dp(16), android.view.Gravity.CENTER))
        setOnClickListener {
            val bound = press.consume(model?.revision ?: return@setOnClickListener)
            emit(bound)
        }
    }

    fun render(data: Map<*, *>, icons: Typeface) {
        if (disposed) return
        val next = ComposerKeyModel.parse(data) ?: throw IllegalArgumentException("Invalid composer key model")
        val current = model
        if (current != null && next.revision < current.revision) return
        model = next
        contentDescription = next.label
        setOnLongClickListener(if (next.options) OnLongClickListener {
            emit(press.consume(next.revision), "options")
            true
        } else null)
        isLongClickable = next.options
        isEnabled = next.enabled
        isClickable = next.enabled
        isFocusable = next.enabled
        icon.typeface = icons
        icon.text = String(Character.toChars(next.icon))
        icon.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, next.iconSize)
        icon.setTextColor(next.foreground)
        icon.visibility = if (next.busy) View.INVISIBLE else View.VISIBLE
        progress.indeterminateTintList = ColorStateList.valueOf(next.foreground)
        progress.visibility = if (next.busy) View.VISIBLE else View.GONE
        background = keyBackground(next)
    }

    private fun keyBackground(current: ComposerKeyModel): RippleDrawable {
        val (shape, radius) = when (current.shape) {
            "squircle" -> "squircle" to 12f
            "square" -> "round" to 4f
            else -> "round" to 36f
        }
        val card = NativeCardStyle(shape, radius, 0, 0, 0f)
        return RippleDrawable(
            ColorStateList.valueOf((current.foreground and 0xffffff) or 0x28000000),
            card.control(this, current.fill, current.outline, current.outlineWidth),
            card.control(this, Color.WHITE),
        )
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val revision = model?.revision ?: 0
        return press.handle(event.actionMasked, revision) { super.onTouchEvent(event) }
    }

    override fun performAccessibilityAction(action: Int, arguments: Bundle?): Boolean =
        press.nonTouch { super.performAccessibilityAction(action, arguments) }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean =
        press.nonTouch { super.onKeyUp(keyCode, event) }

    override fun getAccessibilityClassName(): CharSequence = "android.widget.Button"

    private fun emit(revision: Int, method: String = "pick") {
        val current = model ?: return
        if (disposed || revision != current.revision || !current.enabled || current.busy) return
        action(method, mapOf("revision" to revision, "mode" to current.mode, "event" to ++sequence))
    }

    fun dispose() {
        disposed = true
        model = null
        setOnLongClickListener(null)
        setOnClickListener(null)
        removeAllViews()
    }

    private fun dp(value: Int) = (resources.displayMetrics.density * value).roundToInt()
}

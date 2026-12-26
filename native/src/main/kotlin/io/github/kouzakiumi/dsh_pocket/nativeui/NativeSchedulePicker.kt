package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import java.time.LocalDate
import kotlin.math.roundToInt

/** One immutable input per visit. Keep wheel motion and grid taps local until Done. */
class NativeSchedulePicker(
    context: Context,
    private val action: (String, Map<String, Any>) -> Unit,
) : LinearLayout(context) {
    private val bar = SettingsTopBar(context)
    internal val done = Button(context)
    private val content = ScrollView(context)
    private var epoch = 0
    private var finished = false
    private var disposeBody: (() -> Unit)? = null

    private fun dp(n: Int) = (n * resources.displayMetrics.density).roundToInt()

    init {
        orientation = VERTICAL
        addView(bar, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        addView(content, LayoutParams(MATCH_PARENT, 0, 1f))
        done.minimumHeight = dp(48)
        addView(done, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { setMargins(dp(16), dp(8), dp(16), dp(16)) })
    }

    fun render(data: Map<*, *>, font: Typeface) {
        if (finished) return
        val visit = requireNotNull(data["viewEpoch"] as? Int).also { require(it > 0) }
        if (visit <= epoch) return
        fun text(key: String) = requireNotNull((data[key] as? String)?.takeIf { it.isNotBlank() })
        fun ints(key: String) = requireNotNull(data[key] as? List<*>).map { requireNotNull(it as? Int) }
        fun labels(key: String, size: Int) = requireNotNull(data[key] as? List<*>).also {
            require(it.size == size)
        }.map { requireNotNull((it as? String)?.takeIf { label -> label.isNotBlank() }) }
        fun date(v: List<Int>): LocalDate {
            require(v.size == 3 && v[0] in 1..9999)
            return LocalDate.of(v[0], v[1], v[2])
        }
        val mode = text("mode")
        val title = text("title")
        val back = text("backLabel")
        val finish = text("doneLabel")
        val theme = NativeSettingsRowTheme.parse(data)
        val initial = ints("initial")
        var ready = initial.isNotEmpty()
        fun enable(value: Boolean) {
            ready = value
            if (epoch == visit && !finished) {
                done.isEnabled = value
                done.alpha = if (value) 1f else 0.45f
            }
        }
        val body: LinearLayout
        val selection: () -> List<Int>
        val release: () -> Unit
        when (mode) {
            "clock", "date" -> {
                val first = if (mode == "date") ints("first") else null
                if (first == null) {
                    require(initial.size == 2 && initial[0] in 0..23 && initial[1] in 0..59)
                } else {
                    require(date(initial) >= date(first) && initial[0] <= first[0] + 5)
                }
                val wheel = NativeScheduleWheel(context, initial, first, labels("labels", initial.size), theme.fg, font, ::enable)
                body = wheel
                selection = wheel::selection
                release = wheel::dispose
            }
            "weekly", "monthly" -> {
                val count = if (mode == "weekly") 7 else 31
                require(initial.all { it in 1..count } && initial.distinct().size == initial.size)
                val grid = NativeScheduleDays(context, initial, labels("labels", count), labels("descriptions", count),
                    theme.fg, theme.accent, theme.onAccent, font, ::enable)
                body = grid
                selection = grid::selection
                release = grid::dispose
            }
            else -> throw IllegalArgumentException("Invalid schedule picker mode")
        }
        disposeBody?.invoke()
        disposeBody = release
        epoch = visit
        setBackgroundColor(theme.bg)
        bar.bind(title, back, theme.fg, theme.bg, font)
        bar.backButton.setOnClickListener {
            if (!finished && visit == epoch) {
                finished = true
                action("back", mapOf("viewEpoch" to visit))
            }
        }
        content.removeAllViews()
        content.addView(body, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        done.text = finish
        done.setTypeface(font, Typeface.BOLD)
        done.setTextColor(theme.onAccent)
        done.background = GradientDrawable().apply {
            cornerRadius = dp(24).toFloat()
            setColor(theme.accent)
        }
        enable(ready)
        done.setOnClickListener {
            if (!finished && visit == epoch && ready) {
                val values = selection()
                if (values.isNotEmpty() && ready) {
                    finished = true
                    action("pick", mapOf("viewEpoch" to visit, "mode" to mode, "value" to values))
                }
            }
        }
    }

    fun dispose() {
        finished = true
        bar.backButton.setOnClickListener(null)
        done.setOnClickListener(null)
        disposeBody?.invoke()
        disposeBody = null
    }
}

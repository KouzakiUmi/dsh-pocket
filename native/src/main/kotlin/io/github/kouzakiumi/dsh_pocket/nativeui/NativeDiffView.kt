package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.MotionEvent
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.AdapterView
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import io.github.kouzakiumi.dsh_pocket.nativeui.NativeOutputDialog.IconKind
import io.github.kouzakiumi.dsh_pocket.nativeui.NativeOutputDialog.VectorIconDrawable
import kotlin.math.abs
import kotlin.math.roundToInt

/** A route owns one immutable change set. Selection and wrapping stay local to the view. */
class NativeDiffView(context: Context, private val action: (String, Int, Boolean) -> Unit) : LinearLayout(context) {
    private lateinit var page: NativeDiffPayload
    private lateinit var body: NativeDiffBody
    private lateinit var wrapButton: ImageButton
    private lateinit var copyButton: ImageButton
    private lateinit var name: TextView
    private lateinit var directory: TextView
    private lateinit var facts: TextView
    private val chips = LinearLayout(context)
    private val strip = HorizontalScrollView(context)
    private var picker: Spinner? = null
    private val progress = ProgressBar(context)
    private lateinit var stream: NativeDiffRows
    val revision: Int get() = stream.revision
    private var index = 0
    private var wrap = true
    private fun dp(n: Int) = (resources.displayMetrics.density * n).roundToInt()
    private fun color(key: String) = page.colors.getValue(key)
    private fun label(key: String) = page.labels.getValue(key)
    private fun fill() = LayoutParams(0, WRAP_CONTENT, 1f)

    private fun text(size: Float, muted: Boolean = false) = TextView(context).apply {
        textSize = size
        setTextColor(color(if (muted) "muted" else "text"))
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }

    private fun button(caption: String, hint: String, click: () -> Unit) = object : TextView(context) {
        override fun getAccessibilityClassName(): CharSequence = Button::class.java.name
    }.apply {
        text = caption
        contentDescription = hint
        gravity = Gravity.CENTER
        textSize = 19f
        isFocusable = true
        minimumWidth = dp(48)
        minimumHeight = dp(48)
        setOnClickListener { click() }
        style(false)
    }

    private fun icon(kind: IconKind, hint: String, click: () -> Unit) = ImageButton(context).apply {
        layoutParams = LayoutParams(dp(48), dp(48))
        setImageDrawable(VectorIconDrawable(kind, color("primary"), dp(22).toFloat()))
        contentDescription = hint
        tooltipText = hint
        setOnClickListener { click() }
        style(false)
    }

    private fun View.style(selected: Boolean) {
        isSelected = selected
        val foreground = color(if (selected) "activeText" else "primary")
        if (this is TextView) setTextColor(foreground)
        if (this is ImageButton) imageTintList = ColorStateList.valueOf(foreground)
        val shape = GradientDrawable().apply {
            cornerRadius = dp(24).toFloat()
            setColor(color(if (selected) "active" else "surface"))
        }
        val tint = (color("primary") and 0x00ffffff) or 0x28000000
        background = RippleDrawable(ColorStateList.valueOf(tint), shape, null)
    }

    // Large catalogs use recycled rows so opening a change never constructs
    // thousands of TextViews before the first line can be shown.
    private fun filePicker() = Spinner(context, Spinner.MODE_DROPDOWN).apply {
        adapter = object : BaseAdapter() {
            override fun getCount() = page.files.size
            override fun getItem(position: Int) = page.files[position]
            override fun getItemId(position: Int) = position.toLong()
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val file = getItem(position)
                return ((convertView as? TextView) ?: text(14f)).apply {
                    text = "${position + 1}/${count}  ${file.name}  ${file.change}"
                    contentDescription = file.semantics
                    gravity = Gravity.CENTER_VERTICAL
                    minimumHeight = dp(48)
                    setPadding(dp(12), 0, dp(12), 0)
                    setBackgroundColor(color("surface"))
                }
            }
        }
        setSelection(index)
        onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>, view: View?, position: Int, id: Long) = select(position)
            override fun onNothingSelected(parent: AdapterView<*>) = Unit
        }
    }

    fun render(data: Any?): Boolean {
        if (::page.isInitialized) return false
        page = NativeDiffPayload.parse(data) ?: return false
        index = page.index
        wrap = page.wrap
        orientation = VERTICAL
        setBackgroundColor(color("surface"))
        val bar = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        bar.addView(icon(IconKind.BACK, label("back")) { action("back", index, wrap) })
        val title = LinearLayout(context).apply { orientation = VERTICAL }
        title.addView(text(17f).apply {
            text = label("title")
            setTypeface(typeface, Typeface.BOLD)
        })
        title.addView(text(12f, true).apply { text = label("summary") })
        bar.addView(title, fill())
        wrapButton = icon(IconKind.WRAP, label("wrapLabel")) {
            wrap = !wrap
            renderBody(reset = false)
            action("state", index, wrap)
        }
        bar.addView(wrapButton)
        copyButton = icon(IconKind.COPY, label("copyPatch")) { action("copyPatch", index, wrap) }
        bar.addView(copyButton)
        addView(bar, MATCH_PARENT, WRAP_CONTENT)

        // Keep the code reachable in landscape and with large accessibility fonts.
        val details = LinearLayout(context).apply { orientation = VERTICAL }
        val scroller = object : ScrollView(context) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val limit = MeasureSpec.getSize(heightMeasureSpec) / 2
                super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(limit, MeasureSpec.AT_MOST))
            }
        }
        scroller.addView(details)
        addView(scroller, MATCH_PARENT, WRAP_CONTENT)
        if (page.files.size > 64) {
            picker = filePicker().also { details.addView(it, MATCH_PARENT, WRAP_CONTENT) }
        } else if (page.files.size > 1) {
            strip.isHorizontalScrollBarEnabled = false
            chips.setPadding(dp(8), 0, dp(8), 0)
            page.files.forEachIndexed { i, file ->
                val chip = button(listOf(file.name, file.change).filter(String::isNotEmpty).joinToString("  "),
                    file.semantics) { select(i) }
                chip.textSize = 13f
                chip.maxWidth = dp(260)
                chip.maxLines = 1
                chip.ellipsize = TextUtils.TruncateAt.MIDDLE
                chip.setPadding(dp(14), 0, dp(14), 0)
                chips.addView(chip, LayoutParams(WRAP_CONTENT, dp(48)).apply { marginEnd = dp(4) })
            }
            strip.addView(chips)
            details.addView(strip, MATCH_PARENT, WRAP_CONTENT)
        }
        val header = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(6), dp(4), dp(10))
        }
        val info = LinearLayout(context).apply { orientation = VERTICAL }
        name = text(16f).apply {
            ellipsize = TextUtils.TruncateAt.MIDDLE
            setTypeface(typeface, Typeface.BOLD)
        }
        directory = text(12f, true).apply { ellipsize = TextUtils.TruncateAt.MIDDLE }
        facts = text(12f, true).apply { maxLines = 3 }
        info.addView(name)
        info.addView(directory)
        info.addView(facts)
        header.addView(info, fill())
        header.addView(button(label("copyPath"), label("copyPath")) { action("copyPath", index, wrap) }.apply {
            textSize = 13f
            maxLines = 2
            maxWidth = dp(114)
            setPadding(dp(8), 0, dp(8), 0)
        })
        details.addView(header, MATCH_PARENT, WRAP_CONTENT)
        body = NativeDiffBody(context)
        val viewport = object : FrameLayout(context) {
            private var startX = 0f
            private var startY = 0f
            private var tracking = false
            override fun dispatchTouchEvent(event: MotionEvent): Boolean {
                val handled = super.dispatchTouchEvent(event)
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        tracking = body.canSwipeFiles
                        startX = event.x
                        startY = event.y
                    }
                    MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> tracking = false
                    MotionEvent.ACTION_UP -> {
                        val dx = event.x - startX
                        if (tracking && wrap && abs(dx) > dp(64) && abs(dx) > 2 * abs(event.y - startY)) {
                            val forward = (dx < 0) != (layoutDirection == LAYOUT_DIRECTION_RTL)
                            select(index + if (forward) 1 else -1)
                        }
                        tracking = false
                    }
                }
                // Empty files have no scrollable child to claim the gesture.
                return handled || tracking
            }
        }
        viewport.addView(body, MATCH_PARENT, MATCH_PARENT)
        viewport.addView(progress, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER))
        addView(viewport, LayoutParams(MATCH_PARENT, 0, 1f).apply {
            setMargins(dp(12), 0, dp(12), dp(8))
        })
        showFile(0)
        return true
    }

    fun append(data: Any?): Boolean {
        if (!::stream.isInitialized || data !is Map<*, *>) return false
        // Acknowledge in-flight batches from a retired selection without displaying them.
        val incoming = data["revision"] as? Int ?: return false
        if (incoming < revision) return true
        if (!stream.append(data)) return false
        if (stream.complete) renderBody(reset = true)
        return true
    }

    private fun select(next: Int) {
        if (next == index || next !in page.files.indices) return
        chips.getChildAt(index)?.let { (it as TextView).style(false) }
        index = next
        showFile(revision + 1)
        action("state", index, wrap)
    }

    private fun showFile(nextRevision: Int) {
        stream = NativeDiffRows(index, nextRevision)
        val file = page.files[index]
        picker?.setSelection(index)
        val chip = chips.getChildAt(index) as? TextView
        if (chip != null) {
            chip.style(true)
            strip.post { strip.scrollTo(chip.left - (strip.width - chip.width) / 2, 0) }
        }
        copyButton.visibility = if (file.complete) VISIBLE else GONE
        name.text = file.name
        directory.text = file.directory
        directory.visibility = if (file.directory.isEmpty()) GONE else VISIBLE
        facts.text = file.facts
        facts.visibility = if (file.facts.isEmpty()) GONE else VISIBLE
        renderBody(reset = true)
    }

    private fun renderBody(reset: Boolean) {
        wrapButton.style(wrap)
        wrapButton.contentDescription = label(if (wrap) "noWrapLabel" else "wrapLabel")
        wrapButton.tooltipText = wrapButton.contentDescription
        progress.visibility = if (stream.complete) GONE else VISIBLE
        body.visibility = if (stream.complete) VISIBLE else INVISIBLE
        body.render(if (stream.complete) stream.rows else emptyList(), page.colors, wrap, label("empty"), reset)
    }
}

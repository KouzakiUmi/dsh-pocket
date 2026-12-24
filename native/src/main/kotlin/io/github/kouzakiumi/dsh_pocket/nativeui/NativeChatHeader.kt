package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Bundle
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

/** Display-only header data. Session and agent identifiers never cross the channel. */
internal data class NativeChatHeaderItem(
    val kind: String,
    val label: String,
    val enabled: Boolean,
    val text: String?,
    val detail: String?,
    val icon: Int?,
    val dot: Int?,
    val longPress: Boolean,
)

internal data class NativeChatHeaderModel(
    val revision: Int,
    val fg: Int,
    val muted: Int,
    val fill: Int,
    val stroke: Int,
    val titleSize: Float,
    val statusSize: Float,
    val labelSize: Float,
    val cardStyle: NativeCardStyle?,
    val items: List<NativeChatHeaderItem>,
) {
    val minimumBarHeightDp: Float
        get() = max(
            56f,
            max(
                ceil((titleSize * 1.3 + statusSize * 1.25 + 20).toDouble()).toFloat(),
                ceil((labelSize * 1.3 + 20).toDouble()).toFloat(),
            ),
        )

    companion object {
        val KINDS = setOf("menu", "back", "title", "schedule", "agents", "model", "hive", "call", "panel")
        private const val MAX_TEXT_LENGTH = 4096
        private val TEXT_KINDS = setOf("back", "agents", "model")

        private fun color(map: Map<*, *>, key: String): Int? = when (val raw = map[key]) {
            is Int -> raw
            is Long -> raw.takeIf { it in 0L..0xFFFF_FFFFL }?.toInt()
            else -> null
        }

        private fun optionalColor(map: Map<*, *>, key: String): Int? = when (val raw = map[key]) {
            null -> null
            is Int -> raw
            is Long -> raw.takeIf { it in 0L..0xFFFF_FFFFL }?.toInt()
            else -> null
        }

        private fun positiveDp(map: Map<*, *>, key: String): Float? {
            val raw = map[key] as? Number ?: return null
            val value = raw.toDouble()
            if (!value.isFinite() || value <= 0.0) return null
            return value.toFloat().takeIf { it.isFinite() }
        }

        private fun optionalText(map: Map<*, *>, key: String): String? = when (val raw = map[key]) {
            null -> null
            is String -> raw.takeIf { it.length <= MAX_TEXT_LENGTH }
            else -> null
        }

        private fun optionalCodePoint(map: Map<*, *>, key: String): Int? = when (val raw = map[key]) {
            null -> null
            is Int -> raw.takeIf { it in 1..0x10FFFF && it !in 0xD800..0xDFFF }
            else -> null
        }

        private fun parseItem(raw: Any?): NativeChatHeaderItem? {
            val map = raw as? Map<*, *> ?: return null
            val kind = map["kind"] as? String ?: return null
            if (kind !in KINDS) return null
            val label = (map["label"] as? String)?.takeIf { it.isNotBlank() && it.length <= MAX_TEXT_LENGTH }
                ?: return null
            val enabled = map["enabled"] as? Boolean ?: return null
            val text = if ("text" in map) optionalText(map, "text") ?: return null else null
            if (kind == "title") {
                if (text == null) return null
            } else if (text != null && kind !in TEXT_KINDS) {
                return null
            }
            val detail = if ("detail" in map) optionalText(map, "detail") ?: return null else null
            val icon = if ("icon" in map) optionalCodePoint(map, "icon") ?: return null else null
            if (kind != "title" && icon == null) return null
            val dot = if ("dot" in map) optionalColor(map, "dot") ?: return null else null
            val longPress = if ("longPress" in map) map["longPress"] as? Boolean ?: return null else false
            if (longPress && kind != "hive") return null
            return NativeChatHeaderItem(kind, label, enabled, text, detail, icon, dot, longPress)
        }

        fun parse(data: Map<*, *>): NativeChatHeaderModel? {
            val revision = (data["revision"] as? Int)?.takeIf { it > 0 } ?: return null
            val fg = color(data, "fg") ?: return null
            val muted = color(data, "muted") ?: return null
            val fill = color(data, "fill") ?: return null
            val stroke = color(data, "stroke") ?: return null
            val titleSize = positiveDp(data, "titleSize") ?: return null
            val statusSize = positiveDp(data, "statusSize") ?: return null
            val labelSize = positiveDp(data, "labelSize") ?: return null
            val cardStyle = when (val raw = data["cardStyle"]) {
                null -> null
                is Map<*, *> -> NativeCardStyle.from(raw) ?: return null
                else -> return null
            }
            val rawItems = data["items"] as? List<*> ?: return null
            if (rawItems.isEmpty() || rawItems.size > KINDS.size) return null
            val items = ArrayList<NativeChatHeaderItem>(rawItems.size)
            val seen = HashSet<String>(rawItems.size)
            for (raw in rawItems) {
                val item = parseItem(raw) ?: return null
                if (!seen.add(item.kind)) return null
                items.add(item)
            }
            if ("title" !in seen) return null
            return NativeChatHeaderModel(
                revision = revision,
                fg = fg,
                muted = muted,
                fill = fill,
                stroke = stroke,
                titleSize = titleSize,
                statusSize = statusSize,
                labelSize = labelSize,
                cardStyle = cardStyle,
                items = items,
            )
        }
    }
}

/**
 * Android-native floating chat header. Dart owns ordering and every action;
 * this view only renders display fields and reports the revision shown on DOWN.
 */
class NativeChatHeader(
    context: Context,
    private val action: (String, Map<String, Any>) -> Unit,
) : FrameLayout(context) {
    private var model: NativeChatHeaderModel? = null
    private var revision = 0
    private var sequence = 0
    private var disposed = false
    private var renderedOrder: List<String> = emptyList()
    private val keys = LinkedHashMap<String, HeaderKey>()
    private val row = HeaderRow(context)
    private val scroll = HorizontalScrollView(context)

    init {
        tag = "chat-header"
        minimumHeight = dp(56)
        row.apply {
            tag = "chat-header-row"
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isBaselineAligned = false
            setPaddingRelative(dp(12), 0, dp(12), 0)
        }
        scroll.apply {
            tag = "chat-header-scroll"
            isHorizontalScrollBarEnabled = false
            overScrollMode = OVER_SCROLL_IF_CONTENT_SCROLLS
            isFillViewport = true
            addView(row, LayoutParams(WRAP_CONTENT, MATCH_PARENT))
        }
        addView(scroll, LayoutParams(MATCH_PARENT, MATCH_PARENT))
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        row.viewportWidth = MeasureSpec.getSize(widthMeasureSpec)
        val wanted = dp(model?.minimumBarHeightDp ?: 56f)
        val childHeightSpec = if (
            MeasureSpec.getMode(heightMeasureSpec) != MeasureSpec.UNSPECIFIED &&
            MeasureSpec.getSize(heightMeasureSpec) < wanted
        ) {
            MeasureSpec.makeMeasureSpec(wanted, MeasureSpec.EXACTLY)
        } else {
            heightMeasureSpec
        }
        super.onMeasure(widthMeasureSpec, childHeightSpec)
        if (measuredHeight < wanted) setMeasuredDimension(measuredWidth, wanted)
    }

    fun render(data: Map<*, *>, font: Typeface, icons: Typeface) {
        if (disposed) return
        // Parse everything before touching the current tree: a malformed update
        // must leave the last good frame visible and clickable.
        val next = NativeChatHeaderModel.parse(data) ?: throw IllegalArgumentException("Invalid chat header model")
        if (next.revision < revision) return
        revision = next.revision
        model = next
        minimumHeight = dp(next.minimumBarHeightDp)

        val order = next.items.map { it.kind }
        if (order != renderedOrder) {
            renderedOrder = order
            row.removeAllViews()
            for (kind in order) {
                val key = keys.getOrPut(kind) { createKey(kind) }
                row.addView(
                    key,
                    LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                        if (row.childCount > 0) marginStart = dp(8)
                    },
                )
            }
        }
        for (item in next.items) keys.getValue(item.kind).bind(next, item, font, icons)
    }

    private fun createKey(kind: String): HeaderKey {
        val retired = { disposed }
        val emit: (NativeChatHeaderItem, Int, Boolean) -> Unit = { item, version, longPress ->
            if (!disposed && model?.revision == version) {
                action(
                    "pick",
                    mapOf(
                        "revision" to version,
                        "kind" to item.kind,
                        "event" to ++sequence,
                        "longPress" to longPress,
                    ),
                )
            }
        }
        return if (kind == "title") TitleKey(context, retired, emit) else PillKey(context, retired, emit)
    }

    fun dispose() {
        if (disposed) return
        disposed = true
        model = null
        renderedOrder = emptyList()
        for (key in keys.values) key.retire()
        keys.clear()
        row.removeAllViews()
        scroll.removeAllViews()
        removeAllViews()
    }

    private fun dp(value: Int) = (resources.displayMetrics.density * value).roundToInt()
    private fun dp(value: Float): Int {
        val pixels = value.toDouble() * resources.displayMetrics.density
        if (!pixels.isFinite()) return Int.MAX_VALUE / 4
        return pixels.roundToInt().coerceIn(0, Int.MAX_VALUE / 4)
    }

    private class HeaderRow(context: Context) : LinearLayout(context) {
        var viewportWidth = 0
            set(value) {
                if (field == value) return
                field = value
                for (index in 0 until childCount) {
                    val child = getChildAt(index)
                    if (child is TitleKey) child.updateViewportWidth(value)
                }
            }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            // HorizontalScrollView measures an unbounded row. Bound only the
            // title/status pair; all action keys keep their full touch target.
            if (viewportWidth > 0) {
                for (index in 0 until childCount) {
                    val child = getChildAt(index)
                    if (child is TitleKey) child.updateViewportWidth(viewportWidth)
                }
            }
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }
    }

    private abstract class HeaderKey(
        context: Context,
        private val retired: () -> Boolean,
        private val emit: (NativeChatHeaderItem, Int, Boolean) -> Unit,
    ) : LinearLayout(context) {
        private val press = MessagePress { runnable -> post(runnable) }
        private var boundRevision = -1
        private var boundEnabled = true
        private var boundLongPress = false
        private var longPressAttached = false
        private var boundItem: NativeChatHeaderItem? = null
        private var surfaceKey: SurfaceKey? = null
        private val defaultStyle = NativeCardStyle("round", 100f, Color.TRANSPARENT, Color.TRANSPARENT, 1f)
        private val titleDefaultStyle = NativeCardStyle("round", 22f, Color.TRANSPARENT, Color.TRANSPARENT, 1f)

        init {
            isBaselineAligned = false
            gravity = Gravity.CENTER_VERTICAL
            minimumWidth = dp(44)
            minimumHeight = dp(44)
            isFocusable = true
            isClickable = true
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
            accessibilityDelegate = object : AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.className = Button::class.java.name
                    info.isEnabled = boundEnabled
                    info.isLongClickable = boundLongPress
                    if (boundLongPress) {
                        info.addAction(
                            AccessibilityNodeInfo.AccessibilityAction.ACTION_LONG_CLICK,
                            contentDescription,
                        )
                    }
                }

                override fun performAccessibilityAction(host: View, action: Int, arguments: Bundle?): Boolean {
                    if (retired()) return false
                    return when (action) {
                        AccessibilityNodeInfo.ACTION_CLICK -> press.nonTouch { performClick() }
                        AccessibilityNodeInfo.ACTION_LONG_CLICK -> {
                            if (boundLongPress) press.nonTouch { performLongClick() } else false
                        }
                        else -> super.performAccessibilityAction(host, action, arguments)
                    }
                }
            }
            setOnClickListener {
                val shownRevision = press.consume(revision)
                val item = boundItem
                if (item != null && canDispatch(shownRevision, longPress = false)) {
                    emit(item, boundRevision, longPress = false)
                }
            }
        }

        override fun onTouchEvent(event: MotionEvent): Boolean =
            !retired() && press.handle(event.actionMasked, revision) { super.onTouchEvent(event) }

        override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean =
            !retired() && press.nonTouch { super.onKeyUp(keyCode, event) }

        override fun performClick(): Boolean {
            if (retired() || !boundEnabled || boundRevision != revision) return false
            return super.performClick()
        }

        override fun performLongClick(): Boolean {
            if (retired() || !boundEnabled || !boundLongPress || boundRevision != revision) return false
            return super.performLongClick()
        }

        private fun canDispatch(shownRevision: Int, longPress: Boolean): Boolean =
            !retired() &&
                boundEnabled &&
                boundItem != null &&
                boundRevision == revision &&
                shownRevision == revision &&
                (!longPress || boundLongPress)

        protected fun bindBase(
            model: NativeChatHeaderModel,
            item: NativeChatHeaderItem,
        ) {
            boundItem = item
            boundRevision = model.revision
            boundEnabled = item.enabled
            boundLongPress = item.longPress && item.kind == "hive"
            if (tag != "header-${item.kind}") tag = "header-${item.kind}"
            if (contentDescription != item.label) contentDescription = item.label
            if (tooltipText != item.label) tooltipText = item.label
            isEnabled = item.enabled
            val opacity = if (item.enabled) 1f else 0.45f
            if (alpha != opacity) alpha = opacity
            // The null-listener setter also flips longClickable on AOSP.
            if (boundLongPress != longPressAttached) {
                if (boundLongPress) {
                    setOnLongClickListener {
                        val shownRevision = press.consume(revision)
                        val bound = boundItem
                        if (bound != null && canDispatch(shownRevision, longPress = true)) {
                            emit(bound, boundRevision, longPress = true)
                        }
                        // A delivered long press is consumed even if the model
                        // changed; it must never fall through into a tap on UP.
                        true
                    }
                } else {
                    setOnLongClickListener(null)
                }
                isLongClickable = boundLongPress
                longPressAttached = boundLongPress
            }
            applySurface(model)
        }

        protected fun applySurface(model: NativeChatHeaderModel) {
            val base = model.cardStyle ?: if (boundItem?.kind == "title") titleDefaultStyle else defaultStyle
            val shape = base.copy(
                stroke = model.stroke,
                rim = base.rim,
                width = max(1f, base.width),
            )
            val key = SurfaceKey(model.fill, model.stroke, shape)
            if (surfaceKey == key) return
            val content = shape.drawable(this, model.fill)
            val maskStyle = shape.copy(stroke = Color.TRANSPARENT, rim = Color.TRANSPARENT, width = 0f)
            background = RippleDrawable(
                ColorStateList.valueOf(0x22000000),
                content,
                maskStyle.control(this, Color.WHITE),
            )
            surfaceKey = key
        }

        fun retire() {
            cancelPendingInputEvents()
            setOnClickListener(null)
            setOnLongClickListener(null)
            isClickable = false
            isLongClickable = false
            longPressAttached = false
            isFocusable = false
            accessibilityDelegate = null
            background = null
            boundItem = null
            surfaceKey = null
        }

        protected fun updateText(view: TextView, value: String) {
            if (view.text.toString() != value) view.text = value
        }

        protected fun updateTextSize(view: TextView, value: Float) {
            val current = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 1f, resources.displayMetrics)
            if (view.textSize.toDouble() != value.toDouble() * current) {
                view.setTextSize(TypedValue.COMPLEX_UNIT_DIP, value)
            }
        }

        protected fun updateTextColor(view: TextView, value: Int) {
            if (view.currentTextColor != value) view.setTextColor(value)
        }

        private data class SurfaceKey(val fill: Int, val stroke: Int, val shape: NativeCardStyle)
    }

    private class TitleKey(
        context: Context,
        retired: () -> Boolean,
        emit: (NativeChatHeaderItem, Int, Boolean) -> Unit,
    ) : HeaderKey(context, retired, emit) {
        private val icon = TextView(context)
        private val lines = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            isBaselineAligned = false
        }
        private val title = TextView(context)
        private val statusLine = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isBaselineAligned = false
        }
        private val dot = View(context)
        private val status = TextView(context)

        init {
            orientation = LinearLayout.HORIZONTAL
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            setPaddingRelative(dp(14), dp(4), dp(14), dp(4))
            icon.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            icon.visibility = View.GONE
            addView(icon, LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginEnd = dp(8) })
            title.apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                includeFontPadding = false
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            status.apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                includeFontPadding = false
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            dot.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            statusLine.addView(dot, LinearLayout.LayoutParams(dp(6), dp(6)).apply { marginEnd = dp(5) })
            statusLine.addView(status, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
            lines.addView(title, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
            lines.addView(statusLine, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
            addView(lines, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        }

        fun updateViewportWidth(viewportWidth: Int) {
            if (viewportWidth <= 0) return
            val limit = max(dp(96), viewportWidth - dp(48))
            maxWidth = limit
            val inset = dp(28) + if (icon.visibility == View.VISIBLE) dp(28) else 0
            title.maxWidth = max(1, limit - inset)
            status.maxWidth = max(1, limit - inset - dp(11))
        }

        override fun bind(model: NativeChatHeaderModel, item: NativeChatHeaderItem, font: Typeface, icons: Typeface) {
            bindBase(model, item)
            val spoken = if (item.detail.isNullOrBlank()) item.label else "${item.label}，${item.detail}"
            if (contentDescription != spoken) contentDescription = spoken
            if (title.typeface !== font) title.typeface = font
            if (status.typeface !== font) status.typeface = font
            updateTextSize(title, model.titleSize)
            updateTextSize(status, model.statusSize)
            updateTextColor(title, model.fg)
            updateTextColor(status, model.muted)
            updateText(title, item.text.orEmpty())
            val showStatus = !item.detail.isNullOrEmpty()
            statusLine.visibility = if (showStatus) View.VISIBLE else View.GONE
            if (showStatus) updateText(status, item.detail.orEmpty())
            dot.visibility = if (showStatus && item.dot != null) View.VISIBLE else View.GONE
            if (item.dot != null && dot.tag != item.dot) {
                dot.setBackgroundColor(Color.TRANSPARENT)
                dot.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(item.dot)
                }
                dot.tag = item.dot
            }
            val showIcon = item.icon != null
            icon.visibility = if (showIcon) View.VISIBLE else View.GONE
            if (showIcon) {
                if (icon.typeface !== icons) icon.typeface = icons
                updateText(icon, String(Character.toChars(item.icon!!)))
                updateTextColor(icon, model.muted)
                updateTextSize(icon, model.labelSize)
            }
            updateViewportWidth((parent as? HeaderRow)?.viewportWidth ?: 0)
        }

        private fun dp(value: Int) = (resources.displayMetrics.density * value).roundToInt()
    }

    private class PillKey(
        context: Context,
        retired: () -> Boolean,
        emit: (NativeChatHeaderItem, Int, Boolean) -> Unit,
    ) : HeaderKey(context, retired, emit) {
        private val icon = TextView(context)
        private val label = TextView(context)
        private val dot = View(context)

        init {
            orientation = LinearLayout.HORIZONTAL
            setPaddingRelative(dp(12), 0, dp(12), 0)
            icon.gravity = Gravity.CENTER
            icon.includeFontPadding = false
            icon.maxLines = 1
            icon.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            label.maxLines = 1
            label.ellipsize = TextUtils.TruncateAt.END
            label.includeFontPadding = false
            label.maxWidth = dp(160)
            label.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            dot.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            addView(icon, LinearLayout.LayoutParams(dp(22), dp(22)))
            addView(label, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(6) })
            addView(dot, LinearLayout.LayoutParams(dp(6), dp(6)).apply { marginStart = dp(6) })
        }

        override fun bind(model: NativeChatHeaderModel, item: NativeChatHeaderItem, font: Typeface, icons: Typeface) {
            bindBase(model, item)
            if (icon.typeface !== icons) icon.typeface = icons
            updateTextSize(icon, model.labelSize)
            updateText(icon, String(Character.toChars(item.icon!!)))
            updateTextColor(icon, model.fg)
            label.visibility = if (item.text.isNullOrEmpty()) View.GONE else View.VISIBLE
            if (!item.text.isNullOrEmpty()) {
                if (label.typeface !== font) label.typeface = font
                updateTextSize(label, model.labelSize)
                updateText(label, item.text)
                updateTextColor(label, model.fg)
            }
            dot.visibility = if (item.dot == null) View.GONE else View.VISIBLE
            if (item.dot != null && dot.tag != item.dot) {
                dot.setBackgroundColor(Color.TRANSPARENT)
                dot.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(item.dot)
                }
                dot.tag = item.dot
            }
        }
    }
}

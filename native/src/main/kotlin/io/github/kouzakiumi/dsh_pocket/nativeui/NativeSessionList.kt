package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import kotlin.math.min
import kotlin.math.roundToInt

/** One flattened drawer row. Display fields only: session IDs never cross the channel. */
internal data class NativeSessionListRow(
    val key: Int,
    val kind: String,
    val title: String,
    val semantics: String,
    val icon: Int? = null,
    val emoji: String? = null,
    val markColor: Int? = null,
    val count: Int = 0,
    val open: Boolean = false,
    val highlighted: Boolean = false,
    val bold: Boolean = false,
    val selecting: Boolean = false,
    val selected: Boolean = false,
    val running: Boolean = false,
    val unread: Boolean = false,
    val pinned: Boolean = false,
    val indent: Float = 0f,
    val pending: String? = null,
    val unreadCount: Int = 0,
    val canLongPress: Boolean = false,
)

internal data class NativeSessionListModel(
    val viewEpoch: Int,
    val revision: Int,
    val filter: String,
    val fg: Int,
    val secondary: Int,
    val muted: Int,
    val accent: Int,
    val warning: Int,
    val surface: Int,
    val onAccent: Int,
    val selectedFill: Int,
    val rowRadius: Float,
    val pinIcon: Int,
    val chevronIcon: Int,
    val rows: List<NativeSessionListRow>,
    val cardStyle: NativeCardStyle? = null,
) {
    companion object {
        private const val MAX_TEXT_LENGTH = 1024
        private val KINDS = setOf("header", "leading", "session", "folder", "empty", "folderEmpty")

        private fun color(map: Map<*, *>, key: String): Int? = when (val raw = map[key]) {
            is Int -> raw
            is Long -> raw.takeIf { it in 0L..0xFFFF_FFFFL }?.toInt()
            else -> null
        }

        private fun optionalColor(map: Map<*, *>, key: String): Int? = when (val raw = map[key]) {
            null -> null
            is Int -> raw
            is Long -> raw.takeIf { it in 0L..0xFFFF_FFFFL }?.toInt() ?: return null
            else -> return null
        }

        private fun text(map: Map<*, *>, key: String, allowBlank: Boolean = true): String? {
            val value = map[key] as? String ?: return null
            if (!allowBlank && value.isBlank()) return null
            return value.takeIf { it.length <= MAX_TEXT_LENGTH }
        }

        private fun optionalText(map: Map<*, *>, key: String): String? = when (val raw = map[key]) {
            null -> null
            is String -> raw.takeIf { it.length <= MAX_TEXT_LENGTH }
            else -> return null
        }

        private fun bool(map: Map<*, *>, key: String): Boolean? = map[key] as? Boolean

        private fun nonNegativeInt(map: Map<*, *>, key: String, fallback: Int = 0): Int? = when (val raw = map[key]) {
            null -> fallback
            is Int -> raw.takeIf { it >= 0 }
            else -> null
        }

        private fun codePoint(map: Map<*, *>, key: String): Int? =
            (map[key] as? Int)?.takeIf { it in 1..0x10ffff && it !in 0xd800..0xdfff }

        private fun parseRow(entry: Any?): NativeSessionListRow? {
            val map = entry as? Map<*, *> ?: return null
            val key = (map["key"] as? Int)?.takeIf { it > 0 } ?: return null
            val kind = map["kind"] as? String ?: return null
            if (kind !in KINDS) return null
            val title = text(map, "title") ?: return null
            val semantics = optionalText(map, "semantics") ?: title
            val icon = when (kind) {
                "leading", "folder", "empty" -> codePoint(map, "icon") ?: return null
                else -> null
            }
            val emoji = optionalText(map, "emoji")
            val markColor = optionalColor(map, "markColor")
            val count = nonNegativeInt(map, "count", 0) ?: return null
            val unreadCount = nonNegativeInt(map, "unreadCount", 0) ?: return null
            val indent = when (val raw = map["indent"]) {
                null -> 0f
                is Number -> raw.toDouble().let {
                    if (!it.isFinite() || it < 0.0 || it > 240.0) return null else it.toFloat()
                }
                else -> return null
            }
            return when (kind) {
                "session" -> {
                    val canLongPress = bool(map, "canLongPress") ?: return null
                    NativeSessionListRow(
                        key = key,
                        kind = kind,
                        title = title,
                        semantics = semantics,
                        highlighted = bool(map, "highlighted") ?: return null,
                        bold = bool(map, "bold") ?: return null,
                        selecting = bool(map, "selecting") ?: return null,
                        selected = bool(map, "selected") ?: return null,
                        running = bool(map, "running") ?: return null,
                        unread = bool(map, "unread") ?: return null,
                        pinned = bool(map, "pinned") ?: return null,
                        indent = indent,
                        pending = optionalText(map, "pending"),
                        canLongPress = canLongPress,
                    )
                }
                "leading" -> {
                    NativeSessionListRow(
                        key = key,
                        kind = kind,
                        title = title,
                        semantics = semantics,
                        icon = icon,
                        running = bool(map, "running") ?: return null,
                        unreadCount = unreadCount,
                    )
                }
                "folder" -> {
                    NativeSessionListRow(
                        key = key,
                        kind = kind,
                        title = title,
                        semantics = semantics,
                        icon = icon,
                        emoji = emoji?.ifBlank { null },
                        markColor = markColor,
                        count = count,
                        open = bool(map, "open") ?: return null,
                        canLongPress = bool(map, "canLongPress") ?: return null,
                    )
                }
                else -> NativeSessionListRow(
                    key = key,
                    kind = kind,
                    title = title,
                    semantics = semantics,
                    icon = icon,
                )
            }
        }

        fun parse(value: Any?): NativeSessionListModel? {
            val map = value as? Map<*, *> ?: return null
            val viewEpoch = (map["viewEpoch"] as? Int)?.takeIf { it >= 1 } ?: return null
            val revision = (map["revision"] as? Int)?.takeIf { it >= 1 } ?: return null
            val filter = text(map, "filter") ?: return null
            val rowRadius = when (val raw = map["rowRadius"]) {
                null -> 14f
                is Number -> raw.toDouble().let {
                    if (!it.isFinite() || it < 0.0 || it > 120.0) return null else it.toFloat()
                }
                else -> return null
            }
            val pinIcon = codePoint(map, "pinIcon") ?: return null
            val chevronIcon = codePoint(map, "chevronIcon") ?: return null
            val rawRows = map["rows"] as? List<*> ?: return null
            val rows = ArrayList<NativeSessionListRow>(rawRows.size)
            for (entry in rawRows) rows.add(parseRow(entry) ?: return null)
            return NativeSessionListModel(
                viewEpoch = viewEpoch,
                revision = revision,
                filter = filter,
                fg = color(map, "fg") ?: return null,
                secondary = color(map, "secondary") ?: return null,
                muted = color(map, "muted") ?: return null,
                accent = color(map, "accent") ?: return null,
                warning = color(map, "warning") ?: return null,
                surface = color(map, "surface") ?: return null,
                onAccent = color(map, "onAccent") ?: return null,
                selectedFill = color(map, "selectedFill") ?: return null,
                rowRadius = rowRadius,
                pinIcon = pinIcon,
                chevronIcon = chevronIcon,
                rows = rows,
                cardStyle = NativeCardStyle.from(map),
            )
        }
    }
}

internal class NativeListDotView(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    var dotColor: Int = Color.GRAY
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onDraw(canvas: Canvas) {
        paint.color = dotColor
        canvas.drawCircle(width / 2f, height / 2f, min(width, height) / 2f, paint)
    }
}

internal class NativeCheckView(context: Context) : View(context) {
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }

    var checked: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                isSelected = value
                invalidate()
            }
        }
    var fillColor: Int = Color.DKGRAY
    var ringColor: Int = Color.GRAY
    var tickColor: Int = Color.WHITE

    init {
        isSelected = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onDraw(canvas: Canvas) {
        val d = resources.displayMetrics.density
        val cx = width / 2f
        val cy = height / 2f
        val radius = min(width, height) / 2f - d
        if (checked) {
            fillPaint.color = fillColor
            canvas.drawCircle(cx, cy, radius, fillPaint)
            tickPaint.color = tickColor
            tickPaint.strokeWidth = d * 2f
            val path = Path().apply {
                moveTo(cx - d * 3.2f, cy + d * 0.2f)
                lineTo(cx - d * 0.8f, cy + d * 2.6f)
                lineTo(cx + d * 3.6f, cy - d * 2.4f)
            }
            canvas.drawPath(path, tickPaint)
        } else {
            ringPaint.color = ringColor
            ringPaint.strokeWidth = d * 1.5f
            canvas.drawCircle(cx, cy, radius, ringPaint)
        }
    }
}

/** Row root that binds a touch to the model revision shown on DOWN. */
private class DrawerPressRowLayout(
    context: Context,
    private val isRetired: () -> Boolean,
) : LinearLayout(context) {
    val press = MessagePress { runnable -> post(runnable) }
    var modelRevision: Int = 0

    override fun onTouchEvent(event: MotionEvent): Boolean =
        !isRetired() && press.handle(event.actionMasked, modelRevision) { super.onTouchEvent(event) }

    override fun performClick(): Boolean = !isRetired() && super.performClick()

    // View.performLongClick falls back to showContextMenu(), which NPEs once
    // removeAllViews() has cleared mParent; retired rows must never enter it.
    override fun performLongClick(): Boolean = !isRetired() && super.performLongClick()

    override fun performAccessibilityAction(action: Int, arguments: Bundle?): Boolean =
        !isRetired() && press.nonTouch { super.performAccessibilityAction(action, arguments) }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean =
        !isRetired() && press.nonTouch { super.onKeyUp(keyCode, event) }
}

/**
 * Android-native drawer conversation list: one virtualized ListView for headings,
 * folders, collapsed state and session rows. Dart owns grouping, sorting, filters,
 * selection, folders and every business action; this view only renders display
 * fields and reports revision/index/key taps and long presses.
 */
class NativeSessionList(
    context: Context,
    private val action: (String, Map<String, Any>) -> Unit,
) : LinearLayout(context) {

    internal val listView: ListView
    private val adapter = SessionListAdapter()
    private var model: NativeSessionListModel? = null
    private var currentRows: List<NativeSessionListRow> = emptyList()
    private var activeEpoch = 0
    private var activeRevision = -1
    private var sequence = 0
    private var disposed = false

    private var uiFont: Typeface = Typeface.DEFAULT
    private var uiBoldFont: Typeface = Typeface.DEFAULT_BOLD
    private var iconFont: Typeface = Typeface.DEFAULT

    init {
        orientation = VERTICAL
        layoutParams = LayoutParams(MATCH_PARENT, MATCH_PARENT)
        setBackgroundColor(Color.TRANSPARENT)
        listView = ListView(context).apply {
            tag = "drawer-session-list"
            divider = null
            dividerHeight = 0
            selector = ColorDrawable(Color.TRANSPARENT)
            clipToPadding = false
            setPaddingRelative(dp(10), dp(4), dp(10), dp(16))
            itemsCanFocus = false
            descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            adapter = this@NativeSessionList.adapter
        }
        addView(listView, LayoutParams(MATCH_PARENT, 0, 1f))
    }

    fun render(data: Map<*, *>, font: Typeface = Typeface.DEFAULT, icons: Typeface = Typeface.DEFAULT) {
        if (disposed) return
        val next = NativeSessionListModel.parse(data)
            ?: throw IllegalArgumentException("Invalid session list model")
        val previous = model
        if (previous != null) {
            if (next.viewEpoch < previous.viewEpoch) return
            if (next.viewEpoch == previous.viewEpoch && next.revision < previous.revision) return
        }
        val resetScroll = previous == null || previous.viewEpoch != next.viewEpoch || previous.filter != next.filter
        model = next
        currentRows = next.rows
        activeEpoch = next.viewEpoch
        activeRevision = next.revision
        uiFont = font
        uiBoldFont = if (font == Typeface.DEFAULT) Typeface.DEFAULT_BOLD else Typeface.create(font, Typeface.BOLD)
        iconFont = icons
        adapter.notifyDataSetChanged()
        if (resetScroll) listView.setSelection(0)
    }

    fun dispose() {
        if (disposed) return
        disposed = true
        model = null
        currentRows = emptyList()
        for (i in 0 until listView.childCount) {
            val child = listView.getChildAt(i)
            child.setOnClickListener(null)
            child.setOnLongClickListener(null)
            // Both null-listener setters set clickable/longClickable to true on
            // AOSP, so restore inert flags explicitly after clearing listeners.
            child.isClickable = false
            child.isLongClickable = false
        }
        listView.adapter = null
        removeAllViews()
    }

    private fun dp(value: Int) = (resources.displayMetrics.density * value).roundToInt()

    private fun glyph(cp: Int): String = String(Character.toChars(cp))

    private fun iconTextView(context: Context, tag: String, sizeDp: Int): TextView = TextView(context).apply {
        this.tag = tag
        typeface = iconFont
        // Icon glyphs are sized in logical dp like Flutter's Icon widget.
        setTextSize(TypedValue.COMPLEX_UNIT_DIP, sizeDp.toFloat())
        gravity = Gravity.CENTER
        maxLines = 1
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        setPadding(0, 0, 0, 0)
    }

    private fun rowBackground(view: View, fill: Int, current: NativeSessionListModel): Drawable {
        val shape = current.cardStyle
        return if (shape != null) {
            shape.copy(
                radius = current.rowRadius,
                stroke = Color.TRANSPARENT,
                rim = Color.TRANSPARENT,
                width = 0f,
            ).control(view, fill)
        } else {
            GradientDrawable().apply {
                cornerRadius = current.rowRadius * resources.displayMetrics.density
                setColor(fill)
            }
        }
    }

    private fun canDispatch(holder: BaseRowHolder, revision: Int, long: Boolean): Boolean {
        val current = model
        return !disposed &&
            current != null &&
            revision == holder.boundRevision &&
            holder.boundEpoch == activeEpoch &&
            holder.boundRevision == activeRevision &&
            holder.boundIndex in currentRows.indices &&
            currentRows[holder.boundIndex].key == holder.boundKey &&
            (!long || holder.boundCanLongPress)
    }

    private fun emit(method: String, holder: BaseRowHolder) {
        action(
            method,
            mapOf(
                "viewEpoch" to holder.boundEpoch,
                "revision" to holder.boundRevision,
                "event" to ++sequence,
                "index" to holder.boundIndex,
                "key" to holder.boundKey,
            ),
        )
    }

    private open inner class BaseRowHolder(val root: DrawerPressRowLayout) {
        var boundEpoch: Int = 0
        var boundRevision: Int = -1
        var boundIndex: Int = -1
        var boundKey: Int = -1
        var boundCanLongPress: Boolean = false
        var boundHighlighted: Boolean = false
        var boundSelecting: Boolean = false
        var boundSelected: Boolean = false
        var boundKind: String = ""
        var boundOpen: Boolean = false
        private val onLongClick = View.OnLongClickListener {
            val rev = root.press.consume(activeRevision)
            if (canDispatch(this, rev, long = true)) emit("longPress", this)
            // Always consume a delivered long click so it never falls through
            // to a tap on UP.
            true
        }

        init {
            root.tag = this
            root.isClickable = true
            root.isFocusable = true
            root.isEnabled = true
            root.setOnClickListener {
                val rev = root.press.consume(activeRevision)
                if (canDispatch(this, rev, long = false)) emit("tap", this)
            }
            root.accessibilityDelegate = object : AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(view: View, info: AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(view, info)
                    info.className = Button::class.java.name
                    info.isSelected = boundHighlighted
                    if (boundSelecting) {
                        info.isCheckable = true
                        info.isChecked = boundSelected
                    }
                    if (boundKind == "folder") {
                        info.addAction(
                            if (boundOpen) AccessibilityNodeInfo.ACTION_COLLAPSE
                            else AccessibilityNodeInfo.ACTION_EXPAND,
                        )
                        if (Build.VERSION.SDK_INT >= 36) {
                            info.setExpandedState(
                                if (boundOpen) AccessibilityNodeInfo.EXPANDED_STATE_FULL
                                else AccessibilityNodeInfo.EXPANDED_STATE_COLLAPSED,
                            )
                        }
                    }
                }

                override fun performAccessibilityAction(view: View, action: Int, arguments: Bundle?): Boolean {
                    if (boundKind == "folder" &&
                        (action == AccessibilityNodeInfo.ACTION_EXPAND && !boundOpen ||
                            action == AccessibilityNodeInfo.ACTION_COLLAPSE && boundOpen)
                    ) {
                        return view.performClick()
                    }
                    return super.performAccessibilityAction(view, action, arguments)
                }
            }
        }

        fun bindBase(row: NativeSessionListRow, position: Int, current: NativeSessionListModel) {
            boundEpoch = activeEpoch
            boundRevision = activeRevision
            boundIndex = position
            boundKey = row.key
            boundCanLongPress = row.canLongPress
            boundHighlighted = row.highlighted
            boundSelecting = row.selecting
            boundSelected = row.selected
            boundKind = row.kind
            boundOpen = row.open

            root.modelRevision = activeRevision
            // View.setOnLongClickListener also flips isLongClickable, so set it
            // after the listener (or null when long press is not allowed).
            root.setOnLongClickListener(if (row.canLongPress) onLongClick else null)
            root.isLongClickable = row.canLongPress
            root.isSelected = row.highlighted
            root.contentDescription = row.semantics
            val fill = if (row.highlighted) current.selectedFill else Color.TRANSPARENT
            root.background = rowBackground(root, fill, current)
        }
    }

    private inner class SessionHolder(
        root: DrawerPressRowLayout,
        val checkSlot: FrameLayout,
        val check: NativeCheckView,
        val title: TextView,
        val pin: TextView,
        val pendingText: TextView,
        val runningDot: NativeListDotView,
        val unreadDot: NativeListDotView,
    ) : BaseRowHolder(root)

    private inner class LeadingHolder(
        root: DrawerPressRowLayout,
        val icon: TextView,
        val title: TextView,
        val runningDot: NativeListDotView,
        val badge: TextView,
    ) : BaseRowHolder(root)

    private inner class FolderHolder(
        root: DrawerPressRowLayout,
        val markBox: FrameLayout,
        val folderIcon: TextView,
        val emoji: TextView,
        val title: TextView,
        val count: TextView,
        val chevron: TextView,
    ) : BaseRowHolder(root)

    private fun createSessionRoot(): DrawerPressRowLayout = DrawerPressRowLayout(context, { disposed }).apply {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutParams = AbsListView.LayoutParams(MATCH_PARENT, dp(44))
    }

    private fun textView(tag: String, sizeSp: Float): TextView = TextView(context).apply {
        this.tag = tag
        textSize = sizeSp
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        gravity = Gravity.START or Gravity.CENTER_VERTICAL
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    private inner class SessionListAdapter : BaseAdapter() {
        override fun getCount(): Int = currentRows.size
        override fun getItem(position: Int): NativeSessionListRow = currentRows[position]
        override fun getItemId(position: Int): Long = currentRows[position].key.toLong()
        override fun hasStableIds(): Boolean = true
        override fun getViewTypeCount(): Int = 6

        override fun getItemViewType(position: Int): Int = when (currentRows[position].kind) {
            "session" -> TYPE_SESSION
            "leading" -> TYPE_LEADING
            "folder" -> TYPE_FOLDER
            "header" -> TYPE_HEADER
            "empty" -> TYPE_EMPTY
            else -> TYPE_FOLDER_EMPTY
        }

        override fun areAllItemsEnabled(): Boolean = false
        override fun isEnabled(position: Int): Boolean = false

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val current = model ?: return View(context)
            return when (currentRows[position].kind) {
                "session" -> bindSession(position, currentRows[position], current, convertView)
                "leading" -> bindLeading(position, currentRows[position], current, convertView)
                "folder" -> bindFolder(position, currentRows[position], current, convertView)
                "header" -> bindHeader(currentRows[position], current, convertView)
                "empty" -> bindEmpty(currentRows[position], current, convertView)
                else -> bindFolderEmpty(currentRows[position], current, convertView)
            }
        }

        private fun bindSession(
            position: Int,
            row: NativeSessionListRow,
            current: NativeSessionListModel,
            convertView: View?,
        ): View {
            val holder = if (convertView?.tag is SessionHolder) {
                convertView.tag as SessionHolder
            } else {
                createSessionHolder()
            }
            holder.bindBase(row, position, current)
            holder.root.setPaddingRelative(dp(10 + row.indent.roundToInt()), 0, dp(10), 0)

            holder.checkSlot.visibility = if (row.selecting) View.VISIBLE else View.GONE
            holder.checkSlot.layoutParams = LinearLayout.LayoutParams(dp(30), dp(30)).apply { marginEnd = 0 }
            holder.check.checked = row.selected
            holder.check.fillColor = current.fg
            holder.check.tickColor = current.surface
            holder.check.ringColor = current.secondary
            holder.check.isSelected = row.selected
            holder.check.invalidate()

            holder.title.text = row.title
            holder.title.typeface = if (row.bold) uiBoldFont else uiFont
            holder.title.setTextColor(current.fg)

            holder.pin.visibility = if (row.pinned) View.VISIBLE else View.GONE
            holder.pin.text = glyph(current.pinIcon)
            holder.pin.typeface = iconFont
            holder.pin.setTextColor(current.muted)

            holder.pendingText.text = row.pending.orEmpty()
            holder.pendingText.typeface = uiFont
            holder.pendingText.setTextColor(current.warning)
            holder.runningDot.dotColor = current.accent
            holder.unreadDot.dotColor = current.secondary
            val showPending = !row.pending.isNullOrEmpty()
            holder.pendingText.visibility = if (showPending) View.VISIBLE else View.GONE
            holder.runningDot.visibility = if (!showPending && row.running) View.VISIBLE else View.GONE
            holder.unreadDot.visibility = if (!showPending && !row.running && row.unread) View.VISIBLE else View.GONE
            return holder.root
        }

        private fun createSessionHolder(): SessionHolder {
            val root = createSessionRoot()
            val check = NativeCheckView(context).apply {
                tag = "row-check"
                layoutParams = FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER_VERTICAL)
            }
            val checkSlot = FrameLayout(context).apply {
                tag = "row-check-slot"
                addView(check)
            }
            val title = textView("row-title", 15f)
            val pin = iconTextView(context, "row-pin", 14)
            val pendingText = textView("row-pending", 12f)
            val runningDot = NativeListDotView(context).apply { tag = "row-running" }
            val unreadDot = NativeListDotView(context).apply { tag = "row-unread" }

            root.addView(checkSlot, LinearLayout.LayoutParams(dp(30), dp(30)))
            root.addView(title, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            root.addView(
                pin,
                LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginStart = dp(8) },
            )
            root.addView(
                pendingText,
                LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(10) },
            )
            root.addView(
                runningDot,
                LinearLayout.LayoutParams(dp(7), dp(7)).apply { marginStart = dp(10) },
            )
            root.addView(
                unreadDot,
                LinearLayout.LayoutParams(dp(7), dp(7)).apply { marginStart = dp(10) },
            )
            return SessionHolder(root, checkSlot, check, title, pin, pendingText, runningDot, unreadDot)
        }

        private fun bindLeading(
            position: Int,
            row: NativeSessionListRow,
            current: NativeSessionListModel,
            convertView: View?,
        ): View {
            val holder = if (convertView?.tag is LeadingHolder) {
                convertView.tag as LeadingHolder
            } else {
                createLeadingHolder()
            }
            holder.bindBase(row, position, current)
            holder.root.setPaddingRelative(dp(10), 0, dp(10), 0)
            holder.icon.text = glyph(row.icon ?: 0)
            holder.icon.typeface = iconFont
            holder.icon.setTextColor(current.secondary)
            holder.title.text = row.title
            holder.title.typeface = uiFont
            holder.title.setTextColor(current.fg)
            holder.runningDot.dotColor = current.accent
            holder.runningDot.visibility = if (row.running) View.VISIBLE else View.GONE
            holder.badge.visibility = if (row.unreadCount > 0) View.VISIBLE else View.GONE
            if (row.unreadCount > 0) {
                holder.badge.text = if (row.unreadCount > 99) "99+" else row.unreadCount.toString()
                holder.badge.setTextColor(current.onAccent)
                holder.badge.typeface = uiBoldFont
                holder.badge.background = GradientDrawable().apply {
                    cornerRadius = dp(10).toFloat()
                    setColor(current.accent)
                }
            }
            return holder.root
        }

        private fun createLeadingHolder(): LeadingHolder {
            val root = createSessionRoot()
            val icon = iconTextView(context, "row-icon", 20)
            val title = textView("row-title", 15f)
            val runningDot = NativeListDotView(context).apply { tag = "row-running" }
            val badge = textView("row-badge", 11f).apply {
                gravity = Gravity.CENTER
                setPaddingRelative(dp(6), 0, dp(6), 0)
            }
            root.addView(icon, LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginEnd = dp(10) })
            root.addView(title, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            root.addView(
                runningDot,
                LinearLayout.LayoutParams(dp(7), dp(7)).apply { marginStart = dp(10) },
            )
            root.addView(
                badge,
                LinearLayout.LayoutParams(WRAP_CONTENT, dp(20)).apply { marginStart = dp(10) },
            )
            return LeadingHolder(root, icon, title, runningDot, badge)
        }

        private fun bindFolder(
            position: Int,
            row: NativeSessionListRow,
            current: NativeSessionListModel,
            convertView: View?,
        ): View {
            val holder = if (convertView?.tag is FolderHolder) {
                convertView.tag as FolderHolder
            } else {
                createFolderHolder()
            }
            holder.bindBase(row, position, current)
            holder.root.setPaddingRelative(dp(10), 0, dp(10), 0)
            val showEmoji = !row.emoji.isNullOrEmpty()
            holder.emoji.visibility = if (showEmoji) View.VISIBLE else View.GONE
            holder.folderIcon.visibility = if (showEmoji) View.GONE else View.VISIBLE
            if (showEmoji) {
                holder.emoji.text = row.emoji
            } else {
                holder.folderIcon.text = glyph(row.icon ?: 0)
                holder.folderIcon.typeface = iconFont
                holder.folderIcon.setTextColor(row.markColor ?: current.secondary)
            }
            holder.title.text = row.title
            holder.title.typeface = uiFont
            holder.title.setTextColor(current.fg)
            holder.count.visibility = if (row.count > 0) View.VISIBLE else View.GONE
            holder.count.text = row.count.toString()
            holder.count.typeface = uiFont
            holder.count.setTextColor(current.muted)
            holder.chevron.text = glyph(current.chevronIcon)
            holder.chevron.typeface = iconFont
            holder.chevron.setTextColor(current.muted)
            holder.chevron.rotation = if (row.open) 0f else -90f
            return holder.root
        }

        private fun createFolderHolder(): FolderHolder {
            val root = createSessionRoot()
            val folderIcon = iconTextView(context, "row-folder-icon", 20)
            val emoji = TextView(context).apply {
                tag = "row-emoji"
                textSize = 16f
                gravity = Gravity.CENTER
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            val markBox = FrameLayout(context).apply {
                tag = "row-mark-box"
                addView(folderIcon, FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER))
                addView(emoji, FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER))
            }
            val title = textView("row-title", 15f)
            val count = textView("row-count", 12f).apply { fontFeatureSettings = "tnum" }
            val chevron = iconTextView(context, "row-chevron", 18)
            root.addView(markBox, LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginEnd = dp(10) })
            root.addView(title, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            root.addView(count, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(8) })
            root.addView(chevron, LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginStart = dp(4) })
            return FolderHolder(root, markBox, folderIcon, emoji, title, count, chevron)
        }

        private fun bindHeader(
            row: NativeSessionListRow,
            current: NativeSessionListModel,
            convertView: View?,
        ): View {
            val view = (convertView as? TextView)?.takeIf { it.tag == "row-title" } ?: TextView(context).apply {
                tag = "row-title"
                layoutParams = AbsListView.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
                textSize = 12f
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                letterSpacing = 0.067f
                setPaddingRelative(dp(10), dp(16), dp(10), dp(6))
                isClickable = false
                isLongClickable = false
                isFocusable = false
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
                accessibilityDelegate = object : AccessibilityDelegate() {
                    override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                        super.onInitializeAccessibilityNodeInfo(host, info)
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.isHeading = true
                    }
                }
            }
            view.typeface = uiBoldFont
            view.setTextColor(current.muted)
            view.text = row.title
            return view
        }

        private fun bindEmpty(
            row: NativeSessionListRow,
            current: NativeSessionListModel,
            convertView: View?,
        ): View {
            val root = (convertView as? LinearLayout)?.takeIf { it.tag == "filter-empty" }
                ?: LinearLayout(context).apply {
                    tag = "filter-empty"
                    orientation = VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    layoutParams = AbsListView.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
                    setPaddingRelative(dp(20), dp(56), dp(20), dp(24))
                    isClickable = false
                    isLongClickable = false
                    isFocusable = false
                    importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
                    val icon = iconTextView(context, "row-icon", 24).apply {
                        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
                    }
                    val title = textView("row-title", 14f).apply {
                        gravity = Gravity.CENTER
                        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
                    }
                    addView(icon, LinearLayout.LayoutParams(dp(28), dp(28)))
                    addView(title, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = dp(8) })
                }
            val icon = root.getChildAt(0) as TextView
            val title = root.getChildAt(1) as TextView
            icon.text = glyph(row.icon ?: 0)
            icon.typeface = iconFont
            icon.setTextColor(current.muted)
            title.text = row.title
            title.typeface = uiFont
            title.setTextColor(current.muted)
            return root
        }

        private fun bindFolderEmpty(
            row: NativeSessionListRow,
            current: NativeSessionListModel,
            convertView: View?,
        ): View {
            val view = (convertView as? TextView)?.takeIf { it.tag == "folder-empty" } ?: TextView(context).apply {
                tag = "folder-empty"
                layoutParams = AbsListView.LayoutParams(MATCH_PARENT, dp(36))
                textSize = 12f
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPaddingRelative(dp(40), 0, dp(10), 0)
                isClickable = false
                isLongClickable = false
                isFocusable = false
            }
            view.typeface = uiFont
            view.setTextColor(current.muted)
            view.text = row.title
            return view
        }
    }

    companion object {
        private const val TYPE_SESSION = 0
        private const val TYPE_LEADING = 1
        private const val TYPE_FOLDER = 2
        private const val TYPE_HEADER = 3
        private const val TYPE_EMPTY = 4
        private const val TYPE_FOLDER_EMPTY = 5
    }
}

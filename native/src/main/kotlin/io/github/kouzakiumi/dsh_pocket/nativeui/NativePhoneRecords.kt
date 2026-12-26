package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Build
import android.view.Gravity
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
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.max
import kotlin.math.roundToInt

/** Palette ARGB colors supplied by Flutter so light and dark themes stay consistent. */
internal data class PhoneRecordsColors(
    val fg: Int,
    val muted: Int,
    val card: Int,
    val accent: Int,
    val onAccent: Int? = null,
) {
    companion object {
        val DEFAULT = PhoneRecordsColors(
            fg = 0xFF111827.toInt(),
            muted = 0xFF6B7280.toInt(),
            card = 0xFFFFFFFF.toInt(),
            accent = 0xFF2563EB.toInt(),
            onAccent = null,
        )

        fun parse(data: Map<*, *>): PhoneRecordsColors = PhoneRecordsColors(
            fg = intColor(data["fg"], DEFAULT.fg),
            muted = intColor(data["muted"], DEFAULT.muted),
            card = intColor(data["card"], DEFAULT.card),
            accent = intColor(data["accent"], DEFAULT.accent),
            onAccent = optionalIntColor(data["onAccent"]),
        )

        fun intColor(value: Any?, fallback: Int): Int = when (value) {
            is Int -> value
            is Long -> value.toInt()
            is Number -> value.toInt()
            else -> fallback
        }

        fun optionalIntColor(value: Any?): Int? = when (value) {
            is Int -> value
            is Long -> value.takeIf { it in 0L..0xFFFF_FFFFL }?.toInt()
            else -> null
        }
    }
}

/** A single row parsed from the `rows` list in the `NativePhoneRecords` payload. */
internal data class PhoneRecordRow(
    val title: String,
    val detail: String,
    val decision: String,
    val tone: Int,
)

/** Immutable state snapshot rendered by [NativePhoneRecords]. */
internal data class PhoneRecordsState(
    val mode: String = PhoneRecordsLogic.MODE_ACTIONS,
    val revision: Int = 0,
    val status: String = PhoneRecordsLogic.STATUS_LOADING,
    val subtitle: String = "",
    val empty: String = "",
    val emptyHint: String = "",
    val failed: String = "",
    val retry: String = "",
    val copy: String = "",
    val save: String = "",
    val busy: Int = PhoneRecordsLogic.IDLE_BUSY,
    val colors: PhoneRecordsColors = PhoneRecordsColors.DEFAULT,
    val cardStyle: NativeCardStyle? = null,
    val rows: List<PhoneRecordRow> = emptyList(),
)

/** Pure-Kotlin protocol parser and callback guards for [NativePhoneRecords]. */
internal object PhoneRecordsLogic {
    const val MODE_ACTIONS = "actions"
    const val MODE_TRACES = "traces"
    const val STATUS_LOADING = "loading"
    const val STATUS_EMPTY = "empty"
    const val STATUS_ERROR = "error"
    const val STATUS_READY = "ready"
    const val IDLE_BUSY = -1
    const val MAX_ROWS = 200

    fun parse(data: Map<*, *>): PhoneRecordsState {
        val colors = PhoneRecordsColors.parse(data)
        val rawMode = data["mode"] as? String
        val mode = if (rawMode == MODE_TRACES) MODE_TRACES else MODE_ACTIONS
        val revision = (data["revision"] as? Number)?.toInt() ?: 0
        val status = when (data["status"] as? String) {
            STATUS_LOADING -> STATUS_LOADING
            STATUS_EMPTY -> STATUS_EMPTY
            STATUS_ERROR -> STATUS_ERROR
            STATUS_READY -> STATUS_READY
            else -> STATUS_EMPTY
        }
        val busy = (data["busy"] as? Number)?.toInt() ?: IDLE_BUSY
        val rawRows = data["rows"] as? List<*>
        val rows = if (rawRows == null) {
            emptyList()
        } else {
            val result = ArrayList<PhoneRecordRow>(minOf(rawRows.size, MAX_ROWS))
            for (entry in rawRows) {
                if (result.size >= MAX_ROWS) break
                val map = entry as? Map<*, *> ?: continue
                result.add(
                    PhoneRecordRow(
                        title = map["title"] as? String ?: "",
                        detail = map["detail"] as? String ?: "",
                        decision = map["decision"] as? String ?: "",
                        tone = PhoneRecordsColors.intColor(map["tone"], colors.muted),
                    ),
                )
            }
            result
        }
        return PhoneRecordsState(
            mode = mode,
            revision = revision,
            status = status,
            subtitle = data["subtitle"] as? String ?: "",
            empty = data["empty"] as? String ?: "",
            emptyHint = data["emptyHint"] as? String ?: "",
            failed = data["failed"] as? String ?: "",
            retry = data["retry"] as? String ?: "",
            copy = data["copy"] as? String ?: "",
            save = data["save"] as? String ?: "",
            busy = busy,
            colors = colors,
            cardStyle = NativeCardStyle.from(data),
            rows = rows,
        )
    }

    /** Accept the first render unconditionally; drop stale lower revisions and identical no-ops. */
    fun shouldApply(hasRendered: Boolean, current: PhoneRecordsState, next: PhoneRecordsState): Boolean {
        if (!hasRendered) return true
        if (next.revision < current.revision) return false
        return next != current
    }

    /** Return payload map for a trace row `copy`/`save` click, or null if stale/disabled/invalid. */
    fun rowActionTarget(
        disposed: Boolean,
        state: PhoneRecordsState,
        name: String,
        boundRevision: Int,
        boundIndex: Int,
        boundMode: String,
    ): Map<String, Int>? {
        if (disposed) return null
        if (name != "copy" && name != "save") return null
        if (state.mode != MODE_TRACES || boundMode != MODE_TRACES) return null
        if (state.status != STATUS_READY) return null
        if (state.busy != IDLE_BUSY) return null
        if (boundRevision != state.revision) return null
        if (boundIndex !in state.rows.indices) return null
        return mapOf("revision" to state.revision, "index" to boundIndex)
    }

    /** Return revision argument for an error-state `retry` click, or null if stale/disabled/invalid. */
    fun retryTarget(
        disposed: Boolean,
        state: PhoneRecordsState,
        boundRevision: Int,
    ): Int? {
        if (disposed) return null
        if (state.status != STATUS_ERROR) return null
        if (state.busy != IDLE_BUSY) return null
        if (boundRevision != state.revision) return null
        return state.revision
    }

    fun isActionsEnabled(disposed: Boolean, state: PhoneRecordsState): Boolean =
        !disposed && state.status == STATUS_READY && state.busy == IDLE_BUSY

    fun isRetryEnabled(disposed: Boolean, state: PhoneRecordsState): Boolean =
        !disposed && state.status == STATUS_ERROR && state.busy == IDLE_BUSY

    fun withAlpha(color: Int, alpha: Int): Int {
        val clamped = alpha.coerceIn(0, 255)
        return (color and 0x00FFFFFF) or (clamped shl 24)
    }

    /** Pick readable foreground text color on top of a solid button fill. */
    fun contrastTextColor(background: Int): Int {
        val r = (background ushr 16) and 0xFF
        val g = (background ushr 8) and 0xFF
        val b = background and 0xFF
        val luminance = (0.299 * r + 0.587 * g + 0.114 * b)
        return if (luminance >= 150.0) 0xFF111827.toInt() else Color.WHITE
    }

    fun joinSpoken(vararg parts: String): String =
        parts.filter { it.isNotBlank() }.joinToString(", ")

    fun shouldStackButtons(fontScale: Float, screenWidthDp: Int): Boolean =
        fontScale > 1.35f || (screenWidthDp in 1..340)
}

/**
 * Android-native virtualized phone records view backed by SDK [ListView].
 *
 * The Flutter app bar owns `title` and the refresh button; this view renders the
 * optional `subtitle`, state placeholders (`loading`, `empty`, `error` with retry),
 * and up to 200 virtualized rows for `actions` (read-only decision + tone) or
 * `traces` (per-row copy/save actions with row-level busy indicator).
 *
 * Views are created once and toggled by visibility, and the same [RecordsAdapter]
 * stays attached so scroll position is preserved across `busy` and row updates.
 */
class NativePhoneRecords(
    context: Context,
    private val action: (String, Any?) -> Unit,
) : FrameLayout(context) {

    private var state = PhoneRecordsState()
    private var currentTypeface: Typeface = Typeface.DEFAULT
    private var currentBoldTypeface: Typeface = Typeface.DEFAULT_BOLD
    private var hasRendered = false
    private var disposed = false
    private var retryBoundRevision = -1

    private val rootColumn = LinearLayout(context)
    private val subtitleView = TextView(context)
    private val contentFrame = FrameLayout(context)

    private val listView = ListView(context)
    private val adapter = RecordsAdapter()

    private val loadingContainer = FrameLayout(context)
    private val loadingSpinner = ProgressBar(context, null, android.R.attr.progressBarStyle)

    private val emptyScroll = ScrollView(context)
    private val emptyContainer = LinearLayout(context)
    private val emptyTitleView = TextView(context)
    private val emptyHintView = TextView(context)

    private val errorScroll = ScrollView(context)
    private val errorContainer = LinearLayout(context)
    private val errorTitleView = TextView(context)
    private val retryButton = TextView(context)

    init {
        setBackgroundColor(Color.TRANSPARENT)

        rootColumn.orientation = LinearLayout.VERTICAL

        subtitleView.apply {
            tag = "subtitle"
            textSize = 13f
            setLineSpacing(dp(1).toFloat(), 1.15f)
            setPaddingRelative(dp(16), dp(8), dp(16), dp(8))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            visibility = View.GONE
            accessibilityDelegate = object : View.AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        info.isHeading = true
                    }
                }
            }
        }
        rootColumn.addView(subtitleView, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        listView.apply {
            tag = "list"
            divider = ColorDrawable(Color.TRANSPARENT)
            dividerHeight = 0
            selector = StateListDrawable()
            clipToPadding = false
            setPaddingRelative(0, dp(4), 0, dp(16))
            itemsCanFocus = true
            isVerticalScrollBarEnabled = true
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            adapter = this@NativePhoneRecords.adapter
            visibility = View.GONE
        }
        contentFrame.addView(listView, LayoutParams(MATCH_PARENT, MATCH_PARENT))

        loadingSpinner.apply {
            isIndeterminate = true
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        }
        loadingContainer.apply {
            tag = "loading"
            visibility = View.GONE
            addView(loadingSpinner, LayoutParams(dp(36), dp(36), Gravity.CENTER))
        }
        contentFrame.addView(loadingContainer, LayoutParams(MATCH_PARENT, MATCH_PARENT))

        emptyTitleView.apply {
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setLineSpacing(dp(1).toFloat(), 1.15f)
        }
        emptyHintView.apply {
            textSize = 13f
            gravity = Gravity.CENTER
            setLineSpacing(dp(1).toFloat(), 1.18f)
            setPaddingRelative(0, dp(6), 0, 0)
        }
        emptyContainer.apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPaddingRelative(dp(24), dp(24), dp(24), dp(24))
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            addView(emptyTitleView, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(emptyHintView, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        emptyScroll.apply {
            tag = "empty"
            isFillViewport = true
            visibility = View.GONE
            addView(emptyContainer, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        contentFrame.addView(emptyScroll, LayoutParams(MATCH_PARENT, MATCH_PARENT))

        errorTitleView.apply {
            textSize = 15f
            gravity = Gravity.CENTER
            setLineSpacing(dp(1).toFloat(), 1.18f)
        }
        retryButton.apply {
            tag = "retry"
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            minimumHeight = dp(48)
            minimumWidth = dp(120)
            setPaddingRelative(dp(20), dp(10), dp(20), dp(10))
            isClickable = true
            isFocusable = true
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            accessibilityDelegate = object : View.AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.className = Button::class.java.name
                    info.isEnabled = host.isEnabled
                }
            }
            setOnClickListener {
                val revision = PhoneRecordsLogic.retryTarget(disposed, state, retryBoundRevision)
                    ?: return@setOnClickListener
                action("retry", revision)
            }
        }
        errorContainer.apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPaddingRelative(dp(24), dp(24), dp(24), dp(24))
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            addView(errorTitleView, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(
                retryButton,
                LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                    topMargin = dp(14)
                    gravity = Gravity.CENTER_HORIZONTAL
                },
            )
        }
        errorScroll.apply {
            tag = "error"
            isFillViewport = true
            visibility = View.GONE
            addView(errorContainer, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        contentFrame.addView(errorScroll, LayoutParams(MATCH_PARENT, MATCH_PARENT))

        rootColumn.addView(contentFrame, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        addView(rootColumn, LayoutParams(MATCH_PARENT, MATCH_PARENT))
    }

    fun render(data: Map<*, *>, typeface: Typeface = Typeface.DEFAULT) {
        if (disposed) return
        val next = PhoneRecordsLogic.parse(data)
        if (hasRendered && next.revision < state.revision) return
        val fontChanged = typeface != currentTypeface
        if (!fontChanged && !PhoneRecordsLogic.shouldApply(hasRendered, state, next)) return
        state = next
        currentTypeface = typeface
        currentBoldTypeface = if (typeface == Typeface.DEFAULT) {
            Typeface.DEFAULT_BOLD
        } else {
            Typeface.create(typeface, Typeface.BOLD)
        }
        hasRendered = true
        applyChrome(next)
        adapter.notifyDataSetChanged()
    }

    fun dispose() {
        if (disposed) return
        disposed = true
        retryBoundRevision = -1
        retryButton.setOnClickListener(null)
        currentTypeface = Typeface.DEFAULT
        currentBoldTypeface = Typeface.DEFAULT_BOLD
        state = PhoneRecordsState(busy = PhoneRecordsLogic.IDLE_BUSY, rows = emptyList())
        listView.adapter = null
        removeAllViews()
    }

    private fun applyChrome(next: PhoneRecordsState) {
        val colors = next.colors

        subtitleView.typeface = currentTypeface
        if (next.subtitle.isBlank()) {
            subtitleView.text = ""
            subtitleView.visibility = View.GONE
        } else {
            subtitleView.text = next.subtitle
            subtitleView.setTextColor(colors.muted)
            subtitleView.visibility = View.VISIBLE
        }

        loadingSpinner.indeterminateTintList = ColorStateList.valueOf(colors.accent)

        emptyTitleView.typeface = currentBoldTypeface
        emptyTitleView.text = next.empty
        emptyTitleView.setTextColor(colors.fg)
        emptyHintView.typeface = currentTypeface
        if (next.emptyHint.isBlank()) {
            emptyHintView.text = ""
            emptyHintView.visibility = View.GONE
        } else {
            emptyHintView.text = next.emptyHint
            emptyHintView.setTextColor(colors.muted)
            emptyHintView.visibility = View.VISIBLE
        }

        retryBoundRevision = next.revision
        val retryEnabled = PhoneRecordsLogic.isRetryEnabled(disposed, next)
        errorTitleView.typeface = currentTypeface
        errorTitleView.text = next.failed
        errorTitleView.setTextColor(colors.muted)
        retryButton.typeface = currentBoldTypeface
        retryButton.text = next.retry
        retryButton.isEnabled = retryEnabled
        retryButton.alpha = if (retryEnabled) 1f else 0.46f
        retryButton.setTextColor(colors.onAccent ?: PhoneRecordsLogic.contrastTextColor(colors.accent))
        retryButton.background = buildSolidButtonBackground(colors.accent, retryEnabled)
        retryButton.contentDescription = next.retry

        val showList = next.status == PhoneRecordsLogic.STATUS_READY && next.rows.isNotEmpty()
        val showEmpty = next.status == PhoneRecordsLogic.STATUS_EMPTY ||
            (next.status == PhoneRecordsLogic.STATUS_READY && next.rows.isEmpty())
        val showLoading = next.status == PhoneRecordsLogic.STATUS_LOADING
        val showError = next.status == PhoneRecordsLogic.STATUS_ERROR

        listView.visibility = if (showList) View.VISIBLE else View.GONE
        emptyScroll.visibility = if (showEmpty) View.VISIBLE else View.GONE
        loadingContainer.visibility = if (showLoading) View.VISIBLE else View.GONE
        errorScroll.visibility = if (showError) View.VISIBLE else View.GONE
    }

    private fun dp(value: Int): Int = (resources.displayMetrics.density * value).roundToInt()

    private fun buildCardBackground(fill: Int): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = dp(18).toFloat()
        setColor(fill)
    }

    private fun buildBadgeBackground(tone: Int): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = dp(10).toFloat()
        setColor(PhoneRecordsLogic.withAlpha(tone, 0x1E))
        setStroke(max(1, dp(1)), PhoneRecordsLogic.withAlpha(tone, 0x48))
    }

    private fun buildSolidButtonBackground(accent: Int, enabled: Boolean): StateListDrawable {
        val radius = dp(14).toFloat()
        return StateListDrawable().apply {
            if (enabled) {
                addState(
                    intArrayOf(android.R.attr.state_pressed),
                    GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = radius
                        setColor(PhoneRecordsLogic.withAlpha(accent, 0xCC))
                    },
                )
            }
            addState(
                intArrayOf(),
                GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = radius
                    setColor(accent)
                },
            )
        }
    }

    private fun buildOutlineButtonBackground(accent: Int, enabled: Boolean): StateListDrawable {
        val radius = dp(12).toFloat()
        val stroke = max(1, dp(1))
        return StateListDrawable().apply {
            if (enabled) {
                addState(
                    intArrayOf(android.R.attr.state_pressed),
                    GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = radius
                        setColor(PhoneRecordsLogic.withAlpha(accent, 0x33))
                        setStroke(stroke, PhoneRecordsLogic.withAlpha(accent, 0x80))
                    },
                )
            }
            addState(
                intArrayOf(),
                GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = radius
                    setColor(PhoneRecordsLogic.withAlpha(accent, 0x14))
                    setStroke(stroke, PhoneRecordsLogic.withAlpha(accent, 0x48))
                },
            )
        }
    }

    private inner class RecordsAdapter : BaseAdapter() {
        override fun getCount(): Int =
            if (state.status == PhoneRecordsLogic.STATUS_READY) state.rows.size else 0

        override fun getItem(position: Int): PhoneRecordRow = state.rows[position]

        override fun getItemId(position: Int): Long = position.toLong()

        override fun areAllItemsEnabled(): Boolean = false

        override fun isEnabled(position: Int): Boolean = false

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val holder: RowHolder
            val wrapper: FrameLayout
            if (convertView is FrameLayout && convertView.tag is RowHolder) {
                wrapper = convertView
                holder = convertView.tag as RowHolder
            } else {
                holder = createHolder()
                wrapper = holder.root
                wrapper.tag = holder
            }

            val row = getItem(position)
            val current = state
            val colors = current.colors
            val isTrace = current.mode == PhoneRecordsLogic.MODE_TRACES
            val isRowBusy = current.busy == position
            val actionsEnabled = PhoneRecordsLogic.isActionsEnabled(disposed, current)

            holder.boundRevision = current.revision
            holder.boundIndex = position
            holder.boundMode = current.mode

            holder.card.background = current.cardStyle?.drawable(holder.card, colors.card)
                ?: buildCardBackground(colors.card)

            holder.title.typeface = currentBoldTypeface
            holder.title.text = row.title
            holder.title.setTextColor(colors.fg)

            holder.detail.typeface = currentTypeface
            if (row.detail.isBlank()) {
                holder.detail.text = ""
                holder.detail.visibility = View.GONE
            } else {
                holder.detail.text = row.detail
                holder.detail.setTextColor(colors.muted)
                holder.detail.visibility = View.VISIBLE
            }

            holder.decision.typeface = currentBoldTypeface
            if (!isTrace && row.decision.isNotBlank()) {
                holder.decision.text = row.decision
                holder.decision.setTextColor(row.tone)
                holder.decision.background = buildBadgeBackground(row.tone)
                holder.decision.visibility = View.VISIBLE
            } else {
                holder.decision.text = ""
                holder.decision.background = null
                holder.decision.visibility = View.GONE
            }

            holder.copyButton.typeface = currentBoldTypeface
            holder.saveButton.typeface = currentBoldTypeface

            if (isTrace) {
                holder.textBlock.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
                holder.textBlock.contentDescription = PhoneRecordsLogic.joinSpoken(row.title, row.detail)
                holder.card.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                holder.card.contentDescription = null

                holder.actionsRow.visibility = View.VISIBLE
                val stacked = PhoneRecordsLogic.shouldStackButtons(
                    resources.configuration.fontScale,
                    resources.configuration.screenWidthDp,
                )
                holder.applyButtonOrientation(stacked)

                holder.copyButton.text = current.copy
                holder.copyButton.setTextColor(colors.accent)
                holder.copyButton.background = buildOutlineButtonBackground(colors.accent, actionsEnabled)
                holder.copyButton.isEnabled = actionsEnabled
                holder.copyButton.alpha = if (actionsEnabled) 1f else 0.45f
                holder.copyButton.contentDescription = PhoneRecordsLogic.joinSpoken(current.copy, row.title)

                holder.saveButton.text = current.save
                holder.saveButton.setTextColor(colors.accent)
                holder.saveButton.background = buildOutlineButtonBackground(colors.accent, actionsEnabled)
                holder.saveButton.isEnabled = actionsEnabled
                holder.saveButton.alpha = if (actionsEnabled) 1f else 0.45f
                holder.saveButton.contentDescription = PhoneRecordsLogic.joinSpoken(current.save, row.title)

                holder.progress.indeterminateTintList = ColorStateList.valueOf(colors.accent)
                holder.progress.visibility = if (isRowBusy) View.VISIBLE else View.GONE
            } else {
                holder.textBlock.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                holder.textBlock.contentDescription = null
                holder.card.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
                holder.card.contentDescription = PhoneRecordsLogic.joinSpoken(row.title, row.detail, row.decision)

                holder.actionsRow.visibility = View.GONE
                holder.copyButton.isEnabled = false
                holder.saveButton.isEnabled = false
                holder.copyButton.contentDescription = null
                holder.saveButton.contentDescription = null
                holder.progress.visibility = if (isRowBusy) View.VISIBLE else View.GONE
                if (isRowBusy) {
                    holder.progress.indeterminateTintList = ColorStateList.valueOf(colors.accent)
                }
            }

            return wrapper
        }

        private fun createHolder(): RowHolder {
            val root = FrameLayout(context).apply {
                setPaddingRelative(dp(16), dp(5), dp(16), dp(5))
                layoutParams = AbsListView.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
            }

            val card = LinearLayout(context).apply {
                tag = "card"
                orientation = LinearLayout.VERTICAL
                setPaddingRelative(dp(16), dp(14), dp(16), dp(14))
                minimumHeight = dp(56)
                clipToOutline = true
            }

            val textBlock = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
            }

            val title = TextView(context).apply {
                tag = "row-title"
                textSize = 15f
                typeface = Typeface.DEFAULT_BOLD
                setLineSpacing(dp(1).toFloat(), 1.15f)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }

            val detail = TextView(context).apply {
                tag = "row-detail"
                textSize = 13f
                setLineSpacing(dp(1).toFloat(), 1.16f)
                setPaddingRelative(0, dp(4), 0, 0)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }

            textBlock.addView(title, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            textBlock.addView(detail, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

            val decision = TextView(context).apply {
                tag = "row-decision"
                textSize = 12f
                typeface = Typeface.DEFAULT_BOLD
                setPaddingRelative(dp(10), dp(4), dp(10), dp(4))
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }

            val actionsRow = LinearLayout(context).apply {
                tag = "row-actions"
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }

            val progress = ProgressBar(context, null, android.R.attr.progressBarStyleSmall).apply {
                tag = "row-progress"
                isIndeterminate = true
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
                visibility = View.GONE
            }

            val copyButton = createActionButton("copy")
            val saveButton = createActionButton("save")

            val holder = RowHolder(
                root = root,
                card = card,
                textBlock = textBlock,
                title = title,
                detail = detail,
                decision = decision,
                actionsRow = actionsRow,
                copyButton = copyButton,
                saveButton = saveButton,
                progress = progress,
            )

            copyButton.setOnClickListener {
                val payload = PhoneRecordsLogic.rowActionTarget(
                    disposed = disposed,
                    state = state,
                    name = "copy",
                    boundRevision = holder.boundRevision,
                    boundIndex = holder.boundIndex,
                    boundMode = holder.boundMode,
                ) ?: return@setOnClickListener
                action("copy", payload)
            }

            saveButton.setOnClickListener {
                val payload = PhoneRecordsLogic.rowActionTarget(
                    disposed = disposed,
                    state = state,
                    name = "save",
                    boundRevision = holder.boundRevision,
                    boundIndex = holder.boundIndex,
                    boundMode = holder.boundMode,
                ) ?: return@setOnClickListener
                action("save", payload)
            }

            actionsRow.addView(copyButton)
            actionsRow.addView(saveButton)
            holder.applyButtonOrientation(stacked = false)

            card.addView(textBlock, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            card.addView(
                decision,
                LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                    topMargin = dp(8)
                    gravity = Gravity.START
                },
            )
            card.addView(
                actionsRow,
                LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                    topMargin = dp(10)
                },
            )
            card.addView(
                progress,
                LinearLayout.LayoutParams(dp(20), dp(20)).apply {
                    topMargin = dp(8)
                    gravity = Gravity.START
                },
            )

            root.addView(card, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            return holder
        }

        private fun createActionButton(buttonTag: String): TextView = TextView(context).apply {
            tag = buttonTag
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            minimumHeight = dp(48)
            setPaddingRelative(dp(12), dp(8), dp(12), dp(8))
            isClickable = true
            isFocusable = true
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            accessibilityDelegate = object : View.AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.className = Button::class.java.name
                    info.isEnabled = host.isEnabled
                }
            }
        }
    }

    private inner class RowHolder(
        val root: FrameLayout,
        val card: LinearLayout,
        val textBlock: LinearLayout,
        val title: TextView,
        val detail: TextView,
        val decision: TextView,
        val actionsRow: LinearLayout,
        val copyButton: TextView,
        val saveButton: TextView,
        val progress: ProgressBar,
        var boundRevision: Int = -1,
        var boundIndex: Int = -1,
        var boundMode: String = "",
        var stacked: Boolean? = null,
    ) {
        fun applyButtonOrientation(stacked: Boolean) {
            if (this.stacked == stacked) return
            this.stacked = stacked
            if (stacked) {
                actionsRow.orientation = LinearLayout.VERTICAL
                copyButton.layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
                saveButton.layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                    topMargin = dp(8)
                }
            } else {
                actionsRow.orientation = LinearLayout.HORIZONTAL
                copyButton.layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(8)
                }
                saveButton.layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
            }
        }
    }
}

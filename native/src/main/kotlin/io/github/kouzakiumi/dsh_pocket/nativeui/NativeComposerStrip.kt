package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.roundToInt

/** One scrolling surface per tray, send menu or drawer filter bar; quotes use a fixed surface. */
class NativeComposerStrip(
    context: Context,
    private val action: (String, Map<String, Any>) -> Unit,
) : FrameLayout(context) {
    private var revision = 0
    private var sequence = 0
    private var disposed = false
    private val scroll = HorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = false
        overScrollMode = OVER_SCROLL_IF_CONTENT_SCROLLS
    }
    private val row = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        isBaselineAligned = false
    }
    private val pill = NativeCardStyle("round", 100f, 0, 0, 0f)
    private val card = NativeCardStyle("squircle", 16f, 0, 0, 0f)

    init {
        scroll.addView(row, LayoutParams(WRAP_CONTENT, MATCH_PARENT))
    }

    /** Called on the channel worker. No original photo, file contents or draft identifier is needed. */
    fun prepare(data: Map<*, *>, font: Typeface, icons: Typeface): () -> Unit {
        val version = data["revision"] as Int
        val mode = data["mode"] as String
        require(version > 0 && mode in setOf("quote", "draft", "hive", "modes", "filters", "readonly", "levels", "grant"))
        val items = data["items"] as List<*>
        require(mode != "quote" || items.size == 1)
        require(mode != "readonly" || items.size == 1)
        if (mode == "grant") {
            val item = items.singleOrNull() as? Map<*, *>
            require(data["checked"] is Boolean && item != null)
            require(!(item["label"] as? String).isNullOrBlank() && "preview" !in item)
            val icon = item["icon"]
            require(icon is Int && Character.isValidCodePoint(icon))
        }
        if (mode == "filters") {
            val selected = data["selected"]
            require(items.size == 4 && selected is Int && selected in items.indices)
            require(items.all { it is Map<*, *> && it["label"] is String && it["hint"] is String && "preview" !in it })
        }
        if (mode == "levels") {
            val selected = data["selected"]
            require(items.isNotEmpty() && selected is Int && selected >= -1 && selected < items.size)
            require(data["enabled"] is Boolean)
            require(data["selectedFill"] is Number && data["selectedFg"] is Number && data["selectedStroke"] is Number)
            require(items.all { it is Map<*, *> && it["label"] is String && "preview" !in it })
        }
        val tiles = items.map {
            val item = it as Map<*, *>
            val preview = (item["preview"] as? ByteArray)?.let { bytes ->
                require(bytes.size <= 256 * 1024)
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                require(bounds.outWidth in 1..160 && bounds.outHeight in 1..160)
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            }
            item to preview
        }
        return render@{
            if (disposed || version < revision) return@render
            revision = version
            val fixed = mode == "quote" || mode == "readonly" || mode == "grant"
            val host = if (fixed) row else scroll
            if (host.parent !== this) {
                removeAllViews()
                if (fixed) scroll.removeView(row)
                else if (row.parent == null) scroll.addView(row, LayoutParams(WRAP_CONTENT, MATCH_PARENT))
                addView(host, LayoutParams(MATCH_PARENT, MATCH_PARENT))
            }
            row.removeAllViews()
            row.background = if (mode == "quote") pill.control(row, data.color("fill")) else null
            val style = Style(data, font, icons)
            tiles.forEachIndexed { index, (item, bitmap) ->
                val tile = when (mode) {
                    "quote" -> style.quote(item, version)
                    "modes" -> style.option(item, index, version)
                    "filters" -> style.filter(item, index, version)
                    "levels" -> style.level(item, index, version)
                    "readonly" -> style.readonly(item)
                    "grant" -> style.grant(item, version)
                    else -> style.attachment(item, bitmap, index, version)
                }
                row.addView(tile, LinearLayout.LayoutParams(if (fixed) MATCH_PARENT else WRAP_CONTENT, MATCH_PARENT).apply {
                    if (index != 0) marginStart = dp(if (mode == "modes") 4 else 8)
                })
            }
        }
    }

    private inner class Style(
        val data: Map<*, *>, val font: Typeface, val icons: Typeface,
    ) {
        val size = (data["size"] as Number).toFloat().also { require(it.isFinite() && it > 0) }
        val fg = data.color("fg")
        val muted = data.color("muted")

        fun text(value: String, color: Int, sp: Float = size) = TextView(context).apply {
            typeface = font
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, sp)
            setTextColor(color)
            setSingleLine()
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER_VERTICAL
            text = value
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }

        fun glyph(code: Any?, color: Int, scale: Float = 16f) =
            text(String(Character.toChars(code as Int)), color, scale).apply {
                typeface = icons
                gravity = Gravity.CENTER
                includeFontPadding = false
            }

        fun remove(item: Map<*, *>, version: Int, index: Int, quote: Boolean = false) =
            object : FrameLayout(context) {
                override fun getAccessibilityClassName(): CharSequence = Button::class.java.name
            }.apply {
                val ink = if (quote) muted else data.color("surface")
                val icon = glyph(data["close"], ink, if (quote) 16f else 13f)
                if (!quote) icon.background = pill.control(icon, (fg and 0xffffff) or 0xb8000000.toInt(), ink, 1.5f)
                val side = dp(if (quote) 28 else 20)
                addView(icon, LayoutParams(side, side, Gravity.CENTER))
                contentDescription = item["remove"] as String
                isFocusable = true
                setOnClickListener { emit("remove", version, index) }
            }

        fun quote(item: Map<*, *>, version: Int) = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            isBaselineAligned = false
            addView(glyph(item["icon"], muted), LinearLayout.LayoutParams(dp(32), MATCH_PARENT))
            val label = text(item["label"] as String, muted).apply {
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
                contentDescription = item["hint"] as String
            }
            addView(label, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))
            addView(remove(item, version, 0, true), LinearLayout.LayoutParams(dp(36), MATCH_PARENT))
        }

        fun readonly(item: Map<*, *>) = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            isBaselineAligned = false
            contentDescription = item["label"] as String
            setPadding(dp(18), 0, dp(18), 0)
            addView(glyph(item["icon"], muted, 16f), LinearLayout.LayoutParams(dp(16), dp(16)).apply {
                marginEnd = dp(8)
            })
            addView(text(item["label"] as String, muted).apply {
                maxLines = 2
                setSingleLine(false)
                gravity = Gravity.CENTER
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        }

        // The whole pill is one switch. Only Dart can grant access; neither a
        // touch nor a keyboard/accessibility action changes the indicator locally.
        fun grant(item: Map<*, *>, version: Int) = LinearLayout(context).apply {
            val checked = data["checked"] as Boolean
            val label = item["label"] as String
            val surface = data.color("surface")
            val ink = if (checked) fg else muted
            gravity = Gravity.CENTER_VERTICAL
            isBaselineAligned = false
            setPaddingRelative(dp(8), 0, dp(8), 0)
            background = RippleDrawable(ColorStateList.valueOf(0x22000000),
                pill.control(this, data.color("fill"), (ink and 0xffffff) or 0x55000000, 1f),
                pill.control(this, Color.WHITE))
            addView(glyph(item["icon"], ink, 14f), LinearLayout.LayoutParams(dp(14), MATCH_PARENT))
            addView(text(label, fg).apply { includeFontPadding = false },
                LinearLayout.LayoutParams(0, MATCH_PARENT, 1f).apply { marginStart = dp(4) })
            val indicator = SettingsIndicator(context, checked, surface, ink)
            addView(indicator, LinearLayout.LayoutParams(dp(30), dp(18)).apply { marginStart = dp(5) })
            indicator.describeRow(this, label, "")
            tooltipText = label
            setOnClickListener { emit("pick", version, 0) }
        }

        fun filter(item: Map<*, *>, index: Int, version: Int): View {
            val selected = index == data["selected"]
            val shape = NativeCardStyle.from(data) ?: pill
            val fill = if (selected) fg else data.color("fill")
            val ink = if (selected) data.color("surface") else muted
            return object : FrameLayout(context) {
                override fun getAccessibilityClassName(): CharSequence = Button::class.java.name
            }.apply {
                isSelected = selected
                contentDescription = item["hint"] as String
                isFocusable = true
                setPaddingRelative(dp(12), 0, dp(12), 0)
                background = RippleDrawable(ColorStateList.valueOf(0x22000000),
                    shape.control(this, fill), shape.control(this, Color.WHITE))
                addView(text(item["label"] as String, ink), LayoutParams(WRAP_CONTENT, MATCH_PARENT))
                setOnClickListener { emit("pick", version, index) }
            }
        }

        fun level(item: Map<*, *>, index: Int, version: Int): View {
            val selected = index == data["selected"]
            val enabled = data["enabled"] == true
            val shape = NativeCardStyle.from(data) ?: pill
            val fill = if (selected) data.color("selectedFill") else data.color("fill")
            val ink = if (selected) data.color("selectedFg") else fg
            return object : FrameLayout(context) {
                override fun getAccessibilityClassName(): CharSequence = Button::class.java.name
            }.apply {
                isSelected = selected
                isEnabled = enabled
                alpha = if (enabled) 1f else 0.5f
                contentDescription = item["label"] as String
                tooltipText = item["hint"] as? String
                isFocusable = true
                setPaddingRelative(dp(14), 0, dp(14), 0)
                background = RippleDrawable(ColorStateList.valueOf(0x22000000),
                    shape.control(this, fill, if (selected) data.color("selectedStroke") else Color.TRANSPARENT, 1.5f),
                    shape.control(this, Color.WHITE))
                addView(text(item["label"] as String, ink).apply {
                    typeface = Typeface.create(font, if (selected) Typeface.BOLD else Typeface.NORMAL)
                    gravity = Gravity.CENTER
                }, LayoutParams(WRAP_CONTENT, MATCH_PARENT))
                if (enabled) setOnClickListener { emit("pick", version, index) }
            }
        }

        fun option(item: Map<*, *>, index: Int, version: Int): View {
            val button = object : LinearLayout(context) {
                override fun getAccessibilityClassName(): CharSequence = Button::class.java.name
            }
            return button.apply {
                gravity = Gravity.CENTER_VERTICAL
                isBaselineAligned = false
                setPaddingRelative(dp(12), 0, dp(12), 0)
                contentDescription = item["label"] as String
                tooltipText = item["hint"] as? String
                isFocusable = true
                background = RippleDrawable(ColorStateList.valueOf(0x22000000),
                    pill.control(this, item.color("fill")), pill.control(this, Color.WHITE))
                addView(glyph(item["icon"], item.color("tint")), LinearLayout.LayoutParams(dp(18), MATCH_PARENT))
                addView(text(item["label"] as String, fg), LinearLayout.LayoutParams(WRAP_CONTENT, MATCH_PARENT).apply {
                    marginStart = dp(6)
                })
                setOnClickListener { emit("pick", version, index) }
            }
        }

        fun attachment(item: Map<*, *>, photo: Bitmap?, index: Int, version: Int) = FrameLayout(context).apply {
            val image = item["image"] == true
            val content = FrameLayout(context)
            content.background = card.drawable(content, data.color("fill"))
            content.contentDescription = item["label"] as String
            content.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
            if (image) {
                val preview = if (photo == null) glyph(data["broken"], muted, 22f) else ImageView(context).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    setImageBitmap(photo)
                    importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
                }
                content.addView(preview, LayoutParams(MATCH_PARENT, MATCH_PARENT))
                if (item["open"] == true) {
                    content.isFocusable = true
                    content.setOnClickListener { emit("pick", version, index) }
                }
            } else {
                val file = LinearLayout(context).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    isBaselineAligned = false
                    setPaddingRelative(dp(8), 0, dp(16), 0)
                    val mark = glyph(item["icon"], item.color("tint"), 20f)
                    mark.background = card.copy(radius = 8f).control(mark, item.color("fill"))
                    addView(mark, LinearLayout.LayoutParams(dp(40), dp(40)))
                    val labels = LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        gravity = Gravity.CENTER_VERTICAL
                        addView(text(item["label"] as String, fg))
                        (item["hint"] as? String)?.let { addView(text(it, muted, size * .82f)) }
                    }
                    addView(labels, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f).apply { marginStart = dp(10) })
                }
                content.addView(file, LayoutParams(MATCH_PARENT, MATCH_PARENT))
            }
            (item["badge"] as? String)?.let { badge ->
                val caption = text(badge, Color.WHITE, 10.5f).apply {
                    setPadding(dp(5), 0, dp(5), 0)
                    background = pill.control(this, 0x99000000.toInt())
                    alpha = if (item["dimmed"] == true) .45f else 1f
                }
                content.addView(caption, LayoutParams(WRAP_CONTENT, dp(18), Gravity.BOTTOM or Gravity.START).apply {
                    marginStart = dp(6)
                    bottomMargin = dp(6)
                })
            }
            addView(content, LayoutParams(dp(if (image) 56 else 196), dp(56)).apply {
                topMargin = dp(8)
                marginEnd = dp(8)
            })
            addView(remove(item, version, index), LayoutParams(dp(30), dp(30), Gravity.TOP or Gravity.END))
        }
    }

    private fun emit(method: String, version: Int, index: Int) {
        if (!disposed && revision == version) {
            action(method, mapOf("index" to index, "revision" to version, "event" to ++sequence))
        }
    }

    fun dispose() {
        disposed = true
        row.removeAllViews()
        removeAllViews()
    }

    private fun Map<*, *>.color(key: String) = (this[key] as Number).toInt()
    private fun dp(value: Int) = (resources.displayMetrics.density * value).roundToInt()
}

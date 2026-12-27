package io.github.kouzakiumi.dsh_pocket.settings.share

import android.graphics.*
import android.text.Layout
import android.text.SpannableStringBuilder
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import io.github.kouzakiumi.dsh_pocket.chat.ChatMarkdownParser
import io.github.kouzakiumi.dsh_pocket.chat.MarkdownBlock
import io.github.kouzakiumi.dsh_pocket.chat.MarkdownInline
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.settings.shareQrMatrix
import kotlin.math.ceil
import kotlin.math.sqrt

internal enum class ShareTemplate {
    Light, Dark, Paper, Glass, Card;
    fun label(s: L10n) = when (this) {
        Light -> s.commonLight
        Dark -> s.commonDark
        Paper -> s.viewTemplatePaper
        Glass -> s.viewTemplateGlass
        Card -> s.viewTemplateCard
    }
    val field get() = this == Glass || this == Card
}

internal data class CardStyle(val template: ShareTemplate, val questions: Boolean = true, val meta: Boolean = true)
internal fun decodeBound(cells: Int) = if (cells <= 8) 1200 else maxOf(1, sqrt(8.0 * 1200 * 1200 / cells).toInt())
internal fun pixelRatio(height: Int) = if (height <= 2000) 3 else 2

private fun richText(items: List<MarkdownInline>): CharSequence {
    val out = SpannableStringBuilder()
    fun add(parts: List<MarkdownInline>) {
        for (part in parts) {
            val start = out.length
            val span = when (part) {
                is MarkdownInline.Text -> { out.append(part.text); null }
                is MarkdownInline.Strong -> { add(part.children); StyleSpan(Typeface.BOLD) }
                is MarkdownInline.Emphasis -> { add(part.children); StyleSpan(Typeface.ITALIC) }
                is MarkdownInline.Strikethrough -> { add(part.children); android.text.style.StrikethroughSpan() }
                is MarkdownInline.Link -> { add(part.label); null }
                is MarkdownInline.Code -> { out.append(part.code); TypefaceSpan("monospace") }
                is MarkdownInline.InlineMath -> { out.append(part.tex); TypefaceSpan("monospace") }
                is MarkdownInline.InlineImage -> { out.append(part.alt); null }
                MarkdownInline.LineBreak -> { out.append('\n'); null }
            }
            if (span != null && start < out.length) out.setSpan(span, start, out.length, 33)
        }
    }
    add(items)
    return out
}

private class CardPiece(val top: Int, val bottom: Int, val paint: (Canvas) -> Unit)

/** One immutable 390dp layout for both the preview and the PNG. Only the visible raster
 * strip and the current picture are decoded at once. No untrusted URLs or file reads. */
internal class ShareCard(
    private val replay: Replay, private val style: CardStyle, private val s: L10n, private val accent: Int,
) {
    private val dark = style.template == ShareTemplate.Dark
    private val paper = style.template == ShareTemplate.Paper
    private val field = style.template.field
    private val inset = if (field) 40 else 24
    private val width = 390 - 2 * inset
    private val ink = if (dark) 0xffeff1fa.toInt() else if (paper) 0xff28241f.toInt() else 0xff161923.toInt()
    private val muted = mix(ink, if (dark) Color.BLACK else Color.WHITE, .32f)
    private val bubble = if (paper) 0xffeae6db.toInt() else
        mix(if (dark) 0xff22242b.toInt() else Color.WHITE, accent, if (dark) .36f else .16f)
    private val pieces = mutableListOf<CardPiece>()
    private val imageLimit = decodeBound(replay.entries.sumOf { minOf(it.pictures.size, 4) })
    private var y = if (field) 40 else 32
    private var panelEnd = 0
    val height: Int get() = y

    init {
        if (paper) {
            piece(3) { it.drawRoundRect(24f, 0f, 48f, 3f, 1.5f, 1.5f, fill(accent)) }
            y += 12
        }
        text(replay.title, 24, face = Typeface.DEFAULT_BOLD, max = 3)
        if (style.meta) {
            val facts = replay.cardFacts(s)
            if (facts.isNotEmpty()) {
                y += 14
                text(facts, 13, color = muted, max = 3)
            }
            val actions = replay.entries.filter { it.type == "tool" }.groupingBy { it.name.orEmpty() }.eachCount()
                .entries.sortedByDescending { it.value }.joinToString("    ") { "${it.key} ${it.value}" }
            if (actions.isNotBlank()) {
                y += 12
                text(actions, 12, color = muted, max = 3)
            }
        }
        var previous = ""
        for (row in replay.entries) {
            val question = row.type == "user"
            if (question && !style.questions || !question && row.type != "reply") continue
            if (row.text.isBlank() && row.pictures.isEmpty() && row.files.isEmpty()) continue
            y += when {
                previous.isEmpty() -> 28
                question && previous == "reply" -> 36
                !question && previous == "user" -> 14
                else -> 20
            }
            if (question) {
                if (row.pictures.isNotEmpty()) gallery(row.pictures)
                val prompt = listOf(row.text, row.files.joinToString(s.viewAttachmentSeparator)).filter(String::isNotBlank)
                    .joinToString("\n")
                if (prompt.isNotEmpty()) {
                    if (row.pictures.isNotEmpty()) y += 8
                    this.question(prompt)
                }
            } else {
                val parsed = ChatMarkdownParser.parse(row.plain ?: row.text)
                if (parsed.truncated) text(row.plain ?: row.text, 16) else blocks(parsed.blocks)
            }
            previous = row.type
        }
        require(previous.isNotEmpty())
        y += if (field) 22 else 28
        panelEnd = y
        if (!field) piece(1) { it.drawRect(24f, 0f, 366f, 1f, fill(mix(ink, Color.TRANSPARENT, .84f))) }
        y += if (field) 18 else 20
        footer()
        y += if (field) 18 else 24
    }

    private fun fill(color: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
    private fun mix(a: Int, b: Int, t: Float) = androidx.core.graphics.ColorUtils.blendARGB(a, b, t)

    private fun piece(size: Int, paint: (Canvas) -> Unit) {
        if (size < 0 || size > 120_000 - y) throw TooLarge()
        pieces += CardPiece(y, y + size, paint)
        y += size
    }

    private fun lines(value: CharSequence, size: Int, available: Int, face: Typeface, color: Int, max: Int): StaticLayout {
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = size.toFloat()
            typeface = face
            this.color = color
        }
        return StaticLayout.Builder.obtain(value, 0, value.length, paint, available).setIncludePad(false)
            .setLineSpacing(0f, if (size == 16) if (paper) 1.6f else 1.4f else 1.12f)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL).setMaxLines(max)
            .apply { if (max < Int.MAX_VALUE) setEllipsize(TextUtils.TruncateAt.END) }.build()
    }

    private fun text(value: CharSequence, size: Int, face: Typeface = Typeface.DEFAULT, color: Int = ink,
        max: Int = Int.MAX_VALUE, well: Boolean = false, offset: Int = 0) {
        val pad = if (well) 12 else 0
        val lines = lines(value, size, width - 2 * pad - offset, face, color, max)
        val height = lines.height + 2 * pad
        piece(height) { canvas ->
            if (well) canvas.drawRoundRect((inset + offset).toFloat(), 0f, (390 - inset).toFloat(), height.toFloat(),
                14f, 14f, fill(bubble))
            canvas.translate((inset + pad + offset).toFloat(), pad.toFloat())
            lines.draw(canvas)
        }
    }

    private fun question(value: String) {
        val max = (width * .82f).toInt() - 32
        val face = if (paper) Typeface.SERIF else Typeface.DEFAULT
        val measured = lines(value, 16, max, face, ink, Int.MAX_VALUE)
        val longest = ceil((0 until measured.lineCount).maxOf { measured.getLineWidth(it) }).toInt().coerceIn(1, max)
        val layout = lines(value, 16, longest, face, ink, Int.MAX_VALUE)
        val x = (390 - inset - longest - 32).toFloat()
        piece(layout.height + 20) { canvas ->
            canvas.drawRoundRect(x, 0f, (390 - inset).toFloat(), layout.height + 20f, 18f, 18f, fill(bubble))
            canvas.translate(x + 16f, 10f)
            layout.draw(canvas)
        }
    }

    private fun blocks(input: List<MarkdownBlock>, indent: Int = 0) {
        val shift = indent.coerceAtMost(80)
        for ((index, block) in input.withIndex()) {
            if (index > 0) y += 10
            when (block) {
                is MarkdownBlock.Heading -> text(richText(block.inlines), maxOf(16, 22 - block.level),
                    face = Typeface.DEFAULT_BOLD, offset = shift)
                is MarkdownBlock.Paragraph -> text(richText(block.inlines), 16,
                    face = if (paper) Typeface.SERIF else Typeface.DEFAULT, offset = shift)
                is MarkdownBlock.CodeBlock -> text(block.code, 13, Typeface.MONOSPACE, well = true, offset = shift)
                is MarkdownBlock.DisplayMath -> text(block.tex, 14, Typeface.MONOSPACE, offset = shift)
                is MarkdownBlock.PlainChunk -> text(block.text, 16, offset = shift)
                is MarkdownBlock.Image -> text(block.alt, 14, color = muted, offset = shift)
                is MarkdownBlock.Alert -> blocks(block.blocks, shift + 12)
                is MarkdownBlock.BlockQuote -> blocks(block.blocks, shift + 12)
                is MarkdownBlock.ListBlock -> for (item in block.items) {
                    val mark = lines(item.marker, 14, 24, Typeface.DEFAULT_BOLD, muted, 1)
                    val x = inset + shift
                    pieces += CardPiece(y, y + mark.height) { canvas -> canvas.translate(x.toFloat(), 0f); mark.draw(canvas) }
                    blocks(item.blocks, shift + 24)
                    y += 4
                }
                is MarkdownBlock.Table -> text((listOf(block.header) + block.rows).joinToString("\n") { row ->
                    row.joinToString("  │  ") { richText(it) }
                }, 13, Typeface.MONOSPACE, well = true, offset = shift)
                MarkdownBlock.ThematicBreak -> piece(1) {
                    it.drawRect(inset.toFloat(), 0f, 390f - inset, 1f, fill(muted))
                }
            }
        }
    }

    private fun gallery(images: List<ByteArray>) {
        val w = 240f
        val side = (w - 4) / 2
        val single = images.size == 1
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        if (single) BitmapFactory.decodeByteArray(images[0], 0, images[0].size, bounds)
        val aspect = if (bounds.outHeight > 0) bounds.outWidth.toFloat() / bounds.outHeight else 1f
        val height = when (images.size) {
            1 -> minOf(240f, w / aspect)
            2 -> side
            else -> w
        }
        piece(ceil(height).toInt()) { canvas ->
            canvas.translate(390f - inset - w, 0f)
            for ((index, bytes) in images.take(4).withIndex()) {
                val rect = when {
                    single -> RectF(w - height * aspect, 0f, w, height)
                    images.size == 3 -> when (index) {
                        0 -> RectF(0f, 0f, side, w)
                        1 -> RectF(side + 4, 0f, w, side)
                        else -> RectF(side + 4, side + 4, w, w)
                    }
                    else -> RectF(0f, 0f, side, side).apply { offset(index % 2 * (side + 4), index / 2 * (side + 4)) }
                }
                val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true; inSampleSize = 1 }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
                while (maxOf(opts.outWidth, opts.outHeight) / opts.inSampleSize > imageLimit) opts.inSampleSize *= 2
                opts.inJustDecodeBounds = false
                val image = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: continue
                try {
                    canvas.save()
                    canvas.clipPath(Path().apply { addRoundRect(rect, 8f, 8f, Path.Direction.CW) })
                    val scale = maxOf(rect.width() / image.width, rect.height() / image.height)
                    val dx = (image.width * scale - rect.width()) / 2
                    val dy = (image.height * scale - rect.height()) / 2
                    canvas.drawBitmap(image, null, RectF(rect).apply { inset(-dx, -dy) }, Paint(Paint.FILTER_BITMAP_FLAG))
                    if (index == 3 && images.size > 4) {
                        canvas.drawColor(0x66000000)
                        canvas.drawText("+${images.size - 4}", rect.centerX(), rect.centerY() + 7,
                            fill(Color.WHITE).apply { textAlign = Paint.Align.CENTER; textSize = 20f })
                    }
                    canvas.restore()
                } finally { image.recycle() }
            }
        }
    }

    private fun footer() {
        val matrix = shareQrMatrix("https://github.com/KouzakiUmi/dsh-pocket")
        val left = if (field) 18f else 24f
        val brand = lines("DSH Pocket", 17, 230, Typeface.DEFAULT_BOLD, if (field) Color.WHITE else ink, 1)
        val tip = lines(s.viewShareBrandLine, 12, 230, Typeface.DEFAULT, if (field) Color.WHITE else muted, 2)
        piece(72) { canvas ->
            canvas.save()
            canvas.translate(left, 10f)
            brand.draw(canvas)
            canvas.translate(0f, 25f)
            tip.draw(canvas)
            canvas.restore()
            val x0 = 390f - left - 72f
            canvas.drawRoundRect(x0, 0f, x0 + 72, 72f, 5f, 5f, fill(Color.WHITE))
            val cell = 72f / (matrix.width + 4)
            val paint = Paint().apply { color = Color.BLACK }
            for (i in 0 until matrix.width) for (j in 0 until matrix.height) if (matrix[i,j]) {
                val x = x0 + (i + 2) * cell
                val y = (j + 2) * cell
                canvas.drawRect(x, y, x + cell, y + cell, paint)
            }
        }
    }

    fun strip(top: Int, rows: Int, scale: Int): Bitmap {
        require(rows in 1..4096 && scale in 1..3 && top >= 0 && top + rows <= height * scale)
        val image = Bitmap.createBitmap(390 * scale, rows, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(image)
            canvas.translate(0f, -top.toFloat())
            canvas.scale(scale.toFloat(), scale.toFloat())
            val colors = when (style.template) {
                ShareTemplate.Paper -> 0xfffdf9ef.toInt() to 0xfff6f2e7.toInt()
                ShareTemplate.Dark -> 0xff16171d.toInt() to mix(0xff111218.toInt(), accent, .15f)
                ShareTemplate.Light -> Color.WHITE to mix(Color.WHITE, accent, .06f)
                else -> mix(accent, Color.WHITE, .52f) to mix(accent, Color.BLACK, .46f)
            }
            canvas.drawRect(0f, 0f, 390f, height.toFloat(), Paint().apply {
                shader = LinearGradient(0f, 0f, 390f, height.toFloat(), colors.first, colors.second, Shader.TileMode.CLAMP)
            })
            if (field) canvas.drawRoundRect(18f, 18f, 372f, panelEnd.toFloat(), 24f, 24f,
                fill(if (style.template == ShareTemplate.Glass) 0xc8ffffff.toInt() else Color.WHITE))
            for (piece in pieces) {
                if (piece.bottom * scale < top || piece.top * scale > top + rows) continue
                canvas.save()
                canvas.translate(0f, piece.top.toFloat())
                piece.paint(canvas)
                canvas.restore()
            }
            return image
        } catch (failure: Throwable) {
            image.recycle()
            throw failure
        }
    }
}

internal fun Replay.cardFacts(s: L10n): String {
    val replies = entries.filter { it.type == "reply" }
    val model = replies.mapNotNull { it.model }.distinct().singleOrNull()
    val steps = if (replies.any { (it.step ?: 0) <= 0 }) 0 else replies.map { it.turn to it.step }.distinct().size
    return listOfNotNull(model, steps.takeIf { it > 0 }?.let { s.viewShareSteps(it.toLong()) }).joinToString("  ·  ")
}

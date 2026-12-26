package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.text.TextPaint
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import kotlin.math.roundToInt

internal sealed interface NativeMathOp {
    data class PathOp(
        val color: Int,
        val points: FloatArray,
        val fill: Boolean,
        val stroke: Double,
    ) : NativeMathOp

    data class TextOp(
        val color: Int,
        val text: String,
        val x: Double,
        val y: Double,
        val size: Double,
        val width: Double,
        val bold: Boolean,
        val italic: Boolean,
        val mono: Boolean,
        val rtl: Boolean,
        val reflected: Boolean,
    ) : NativeMathOp
}

internal data class NativeMessageMathModel(
    val revision: Int,
    val width: Double,
    val height: Double,
    val label: String,
    val tap: Boolean,
    val ops: List<NativeMathOp>,
) {
    companion object {
        private fun color(raw: Any?): Int? = when (raw) {
            is Int -> raw
            is Long -> raw.takeIf { it in 0L..0xFFFF_FFFFL }?.toInt()
            else -> null
        }

        private fun number(raw: Any?, positive: Boolean = false): Double? {
            val value = (raw as? Number)?.toDouble() ?: return null
            return value.takeIf { it.isFinite() && (!positive || it > 0.0) }
        }

        private fun floats(raw: Any?): FloatArray? {
            val values = when (raw) {
                is FloatArray -> return raw.takeIf { it.all { value -> value.isFinite() } }
                is DoubleArray -> return raw.map { it.toFloat() }.toFloatArray().takeIf { it.all { value -> value.isFinite() } }
                is List<*> -> {
                    val out = FloatArray(raw.size)
                    for (i in raw.indices) {
                        val value = (raw[i] as? Number)?.toFloat() ?: return null
                        if (!value.isFinite()) return null
                        out[i] = value
                    }
                    out
                }
                else -> return null
            }
            return values
        }

        private fun path(map: Map<*, *>, color: Int): NativeMathOp.PathOp? {
            val points = floats(map["points"]) ?: return null
            if (points.isEmpty()) return null
            var index = 0
            while (index < points.size) {
                val command = points[index].toInt()
                if (command !in 0..4 || points[index] != command.toFloat()) return null
                val count = when (command) {
                    0, 1 -> 2
                    2 -> 4
                    3 -> 6
                    else -> 0
                }
                if (index + 1 + count > points.size) return null
                index += 1 + count
            }
            val fill = map["fill"] as? Boolean ?: return null
            val stroke = number(map["stroke"])?.takeIf { it >= 0.0 } ?: return null
            return NativeMathOp.PathOp(color, points, fill, stroke)
        }

        private fun text(map: Map<*, *>, color: Int): NativeMathOp.TextOp? {
            val text = map["text"] as? String ?: return null
            val x = number(map["x"]) ?: return null
            val y = number(map["y"]) ?: return null
            val size = number(map["size"], positive = true) ?: return null
            val width = number(map["width"])?.takeIf { it >= 0.0 } ?: return null
            return NativeMathOp.TextOp(
                color = color,
                text = text,
                x = x,
                y = y,
                size = size,
                width = width,
                bold = map["bold"] as? Boolean ?: return null,
                italic = map["italic"] as? Boolean ?: return null,
                mono = map["mono"] as? Boolean ?: return null,
                rtl = map["rtl"] as? Boolean ?: return null,
                reflected = map["reflected"] as? Boolean ?: return null,
            )
        }

        fun parse(value: Any?): NativeMessageMathModel? {
            val map = value as? Map<*, *> ?: return null
            val revision = (map["revision"] as? Int)?.takeIf { it >= 1 } ?: return null
            val width = number(map["width"], positive = true) ?: return null
            val height = number(map["height"], positive = true) ?: return null
            val label = (map["label"] as? String)?.takeIf { it.isNotBlank() } ?: return null
            val tap = map["tap"] as? Boolean ?: return null
            val rawOps = map["ops"] as? List<*> ?: return null
            val ops = ArrayList<NativeMathOp>(rawOps.size)
            for (entry in rawOps) {
                val op = entry as? Map<*, *> ?: return null
                val color = color(op["color"]) ?: return null
                when (op["kind"]) {
                    "path" -> ops.add(path(op, color) ?: return null)
                    "text" -> ops.add(text(op, color) ?: return null)
                    else -> return null
                }
            }
            return NativeMessageMathModel(revision, width, height, label, tap, ops)
        }
    }
}

/** A dp-coordinate, horizontally scrollable formula canvas. */
class NativeMessageMath(
    context: Context,
    private val action: (String, Map<String, Any>) -> Unit,
) : HorizontalScrollView(context) {

    private var model: NativeMessageMathModel? = null
    private var rendered = false
    private var activeRevision = 0
    private var uiFont: Typeface = Typeface.DEFAULT
    private var disposed = false
    private var dragging = false
    private var downRevision = 0
    private val content = FrameLayout(context)
    private var canvasView: MathCanvas? = null

    private val detector = GestureDetector(
        context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean {
                dragging = false
                downRevision = activeRevision
                return true
            }

            override fun onScroll(e1: MotionEvent?, e2: MotionEvent, distanceX: Float, distanceY: Float): Boolean {
                dragging = true
                return false
            }

            override fun onSingleTapUp(e: MotionEvent): Boolean {
                if (!dragging && downRevision == activeRevision) performClick()
                return true
            }
        },
    )

    init {
        tag = "message-math-scroll"
        isFillViewport = true
        isHorizontalScrollBarEnabled = true
        overScrollMode = OVER_SCROLL_IF_CONTENT_SCROLLS
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        content.tag = "math-content"
        content.layoutDirection = View.LAYOUT_DIRECTION_LTR
        addView(content, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT))
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
    }

    fun render(data: Map<*, *>, font: Typeface = Typeface.DEFAULT) {
        if (disposed) return
        val next = NativeMessageMathModel.parse(data)
            ?: throw IllegalArgumentException("Invalid message math model")
        if (rendered && next.revision < activeRevision) return
        if (rendered && next == model && font == uiFont) return

        rendered = true
        activeRevision = next.revision
        model = next
        uiFont = font
        contentDescription = next.label
        isClickable = next.tap
        isFocusable = next.tap
        content.removeAllViews()
        canvasView = MathCanvas(next.ops, font).also { canvas ->
            canvas.tag = "math-canvas"
            canvas.layoutDirection = View.LAYOUT_DIRECTION_LTR
            content.addView(canvas, FrameLayout.LayoutParams(
                dp(next.width), dp(next.height), Gravity.CENTER,
            ))
        }
    }

    fun dispose() {
        if (disposed) return
        disposed = true
        content.removeAllViews()
        removeAllViews()
        canvasView = null
        model = null
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (disposed) return false
        if (event.actionMasked == MotionEvent.ACTION_CANCEL) dragging = false
        detector.onTouchEvent(event)
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean {
        val current = model ?: return false
        if (disposed || !current.tap) return false
        super.performClick()
        action("tap", mapOf("revision" to current.revision))
        return true
    }

    private fun dp(value: Double): Int = (value * resources.displayMetrics.density).roundToInt()

    internal inner class MathCanvas(
        private val ops: List<NativeMathOp>,
        private val font: Typeface,
    ) : View(this@NativeMessageMath.context) {
        private val paths = ops.filterIsInstance<NativeMathOp.PathOp>().map(::shape)
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        internal val textPaints = ops.filterIsInstance<NativeMathOp.TextOp>().map(::textPaint)

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val density = resources.displayMetrics.density
            canvas.scale(density, density)
            var pathIndex = 0
            var textIndex = 0
            for (op in ops) {
                when (op) {
                    is NativeMathOp.PathOp -> drawPathOp(canvas, op, paths[pathIndex++])
                    is NativeMathOp.TextOp -> drawTextOp(canvas, op, textPaints[textIndex++])
                }
            }
        }

        private fun shape(op: NativeMathOp.PathOp): Path {
            val path = Path()
            var index = 0
            while (index < op.points.size) {
                when (op.points[index].toInt()) {
                    0 -> path.moveTo(op.points[index + 1], op.points[index + 2])
                    1 -> path.lineTo(op.points[index + 1], op.points[index + 2])
                    2 -> path.quadTo(
                        op.points[index + 1], op.points[index + 2],
                        op.points[index + 3], op.points[index + 4],
                    )
                    3 -> path.cubicTo(
                        op.points[index + 1], op.points[index + 2],
                        op.points[index + 3], op.points[index + 4],
                        op.points[index + 5], op.points[index + 6],
                    )
                    4 -> path.close()
                }
                index += 1 + when (op.points[index].toInt()) {
                    0, 1 -> 2
                    2 -> 4
                    3 -> 6
                    else -> 0
                }
            }
            return path
        }

        private fun drawPathOp(canvas: Canvas, op: NativeMathOp.PathOp, path: Path) {
            paint.color = op.color
            if (op.fill) {
                paint.style = Paint.Style.FILL
                canvas.drawPath(path, paint)
            }
            if (op.stroke > 0) {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = op.stroke.toFloat()
                canvas.drawPath(path, paint)
            }
        }

        private fun textPaint(op: NativeMathOp.TextOp): TextPaint {
            val style = when {
                op.bold && op.italic -> Typeface.BOLD_ITALIC
                op.bold -> Typeface.BOLD
                op.italic -> Typeface.ITALIC
                else -> Typeface.NORMAL
            }
            return TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = op.color
                typeface = Typeface.create(if (op.mono) Typeface.MONOSPACE else font, style)
                // The canvas already scales logical pixels by density.
                textSize = op.size.toFloat()
            }
        }

        private fun drawTextOp(canvas: Canvas, op: NativeMathOp.TextOp, paint: TextPaint) {
            val end = op.text.length
            val natural = paint.getRunAdvance(op.text, 0, end, 0, end, op.rtl, end)
            canvas.save()
            val width = if (op.width > 0) op.width.toFloat() else natural
            canvas.translate(op.x.toFloat() + (if (op.reflected) width else 0f), op.y.toFloat())
            if (natural > 0) canvas.scale((if (op.reflected) -width else width) / natural, 1f)
            canvas.drawTextRun(op.text, 0, end, 0, end, 0f, 0f, op.rtl, paint)
            canvas.restore()
        }
    }
}

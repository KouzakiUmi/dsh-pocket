package io.github.kouzakiumi.dsh_pocket.nativeui

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.os.Build
import android.view.View
import android.view.ViewOutlineProvider
import kotlin.math.max
import kotlin.math.min

/**
 * Theme-pack card shape and edge styling decoded from the top-level
 * `data["cardStyle"]` map.
 *
 * Matches Flutter's `GlassSurface` / `DshThemeStyle` edge conventions:
 * - `shape`: `"bevel"`, `"round"`, or `"squircle"`.
 * - `radius`: final corner radius in dp (`bevel` is already halved on the Dart
 *   side and is used verbatim without halving again).
 * - `stroke` / `rim`: ARGB `Int` or unsigned 32-bit `Long` colors.
 * - `width`: inner hairline stroke width in dp.
 *
 * When [fill] is transparent (`Color.TRANSPARENT`), no interior fill is drawn
 * and the outline reports alpha `0f` while still clipping child views cleanly.
 */
internal data class NativeCardStyle(
    val shape: String,
    val radius: Float,
    val stroke: Int,
    val rim: Int,
    val width: Float,
) {
    /**
     * Configures [view] to clip to this card shape via [ViewOutlineProvider.BACKGROUND]
     * and returns a [Drawable] painting [fill], inner [stroke], and top [rim] highlight.
     */
    fun drawable(view: View, fill: Int): Drawable {
        val density = view.resources.displayMetrics.density
        view.clipToOutline = true
        view.outlineProvider = ViewOutlineProvider.BACKGROUND
        return CardStyleDrawable(this, density, fill)
    }

    /** A field or chip follows the pack outline without clipping text or a touch target. */
    fun control(view: View, fill: Int, edge: Int = Color.TRANSPARENT, edgeWidth: Float = width): Drawable =
        CardStyleDrawable(copy(stroke = edge, rim = Color.TRANSPARENT, width = edgeWidth), view.resources.displayMetrics.density, fill)

    internal companion object {
        val VALID_SHAPES = setOf("bevel", "round", "squircle")

        /**
         * Continuous-corner shoulder multiplier matching iOS/Flutter
         * `RoundedSuperellipseBorder` smoothness without exceeding half-side.
         */
        const val SQUIRCLE_REACH_FACTOR = 1.28f

        /**
         * Cubic Bezier control-point offset as a fraction of reach. Yields a
         * strictly convex curve (safe for pre-R `Outline.setConvexPath`) whose
         * diagonal corner inset (~0.227r) sits cleanly between circular (0.293r)
         * and n=4 superellipse (0.159r) corners.
         */
        const val SQUIRCLE_CONTROL_RATIO = 0.14f

        /** Exact factor `2 - sqrt(2)` for offsetting a 45-degree bevel inward. */
        const val BEVEL_INSET_FACTOR = 0.58578644f

        /** `glass.dart` floors hairline width at 0.5dp and top rim at 0.8dp. */
        const val MIN_STROKE_DP = 0.5f
        const val MIN_RIM_DP = 0.8f
        const val RIM_STOP_FRACTION = 0.45f

        private fun parseColor(raw: Any?): Int? = when (raw) {
            is Int -> raw
            is Long -> raw.takeIf { it in 0L..0xFFFF_FFFFL }?.toInt()
            else -> null
        }

        private fun parseNonNegativeDp(raw: Any?): Float? {
            if (raw !is Number) return null
            val value = raw.toDouble()
            if (!value.isFinite() || value < 0.0) return null
            return value.toFloat().takeIf { it.isFinite() }
        }

        fun from(data: Map<*, *>): NativeCardStyle? {
            val map = data["cardStyle"] as? Map<*, *> ?: return null
            val shape = (map["shape"] as? String)?.takeIf { it in VALID_SHAPES } ?: return null
            val radius = parseNonNegativeDp(map["radius"]) ?: return null
            val stroke = parseColor(map["stroke"]) ?: return null
            val rim = parseColor(map["rim"]) ?: return null
            val width = parseNonNegativeDp(map["width"]) ?: return null
            return NativeCardStyle(
                shape = shape,
                radius = radius,
                stroke = stroke,
                rim = rim,
                width = width,
            )
        }

        fun effectiveRadius(radiusPx: Float, width: Float, height: Float): Float {
            if (width <= 0f || height <= 0f || radiusPx <= 0f) return 0f
            return min(radiusPx, min(width, height) * 0.5f)
        }

        fun squircleReach(radiusPx: Float, width: Float, height: Float): Float {
            if (width <= 0f || height <= 0f || radiusPx <= 0f) return 0f
            return min(radiusPx * SQUIRCLE_REACH_FACTOR, min(width, height) * 0.5f)
        }

        fun strokeWidthPx(widthDp: Float, density: Float): Float =
            density * max(widthDp, MIN_STROKE_DP)

        fun rimWidthPx(strokePx: Float, density: Float): Float =
            max(strokePx, density * MIN_RIM_DP)

        fun innerRadiusPx(shape: String, outerRadiusPx: Float, insetPx: Float): Float {
            if (outerRadiusPx <= 0f) return 0f
            val shrink = if (shape == "bevel") insetPx * BEVEL_INSET_FACTOR else insetPx
            return (outerRadiusPx - shrink).coerceAtLeast(0f)
        }

        fun buildPath(
            path: Path,
            left: Float,
            top: Float,
            right: Float,
            bottom: Float,
            shape: String,
            radiusPx: Float,
        ) {
            path.reset()
            val w = right - left
            val h = bottom - top
            if (w <= 0f || h <= 0f) return
            val r = effectiveRadius(radiusPx, w, h)
            if (r <= 0f) {
                path.addRect(left, top, right, bottom, Path.Direction.CW)
                return
            }
            when (shape) {
                "round" -> path.addRoundRect(left, top, right, bottom, r, r, Path.Direction.CW)
                "bevel" -> {
                    // `radiusPx` is already halved by Flutter; use it directly as the chamfer cut.
                    path.moveTo(left + r, top)
                    path.lineTo(right - r, top)
                    path.lineTo(right, top + r)
                    path.lineTo(right, bottom - r)
                    path.lineTo(right - r, bottom)
                    path.lineTo(left + r, bottom)
                    path.lineTo(left, bottom - r)
                    path.lineTo(left, top + r)
                    path.close()
                }
                "squircle" -> {
                    val reach = squircleReach(radiusPx, w, h)
                    val c = reach * SQUIRCLE_CONTROL_RATIO
                    path.moveTo(left + reach, top)
                    path.lineTo(right - reach, top)
                    path.cubicTo(right - c, top, right, top + c, right, top + reach)
                    path.lineTo(right, bottom - reach)
                    path.cubicTo(right, bottom - c, right - c, bottom, right - reach, bottom)
                    path.lineTo(left + reach, bottom)
                    path.cubicTo(left + c, bottom, left, bottom - c, left, bottom - reach)
                    path.lineTo(left, top + reach)
                    path.cubicTo(left, top + c, left + c, top, left + reach, top)
                    path.close()
                }
            }
        }
    }
}

private class CardStyleDrawable(
    private val style: NativeCardStyle,
    private val density: Float,
    private val fill: Int,
) : Drawable() {
    private val outerPath = Path()
    private val innerPath = Path()
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.style = Paint.Style.STROKE }
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.style = Paint.Style.STROKE }

    private var cachedBounds = Rect()
    private var drawableAlpha = 255
    private var strokePx = 0f
    private var rimPx = 0f
    private var hasEdges = false
    private var outerRadiusPx = 0f

    private fun multiplyAlpha(color: Int, alpha: Int): Int {
        val baseAlpha = Color.alpha(color)
        if (baseAlpha == 0 || alpha <= 0) return color and 0x00FFFFFF
        val combined = ((baseAlpha * alpha + 127) / 255).coerceIn(0, 255)
        return (color and 0x00FFFFFF) or (combined shl 24)
    }

    private fun ensureGeometry() {
        val b = bounds
        if (b == cachedBounds) return
        cachedBounds.set(b)
        if (b.isEmpty) {
            outerPath.reset()
            innerPath.reset()
            rimPaint.shader = null
            hasEdges = false
            return
        }
        val left = b.left.toFloat()
        val top = b.top.toFloat()
        val right = b.right.toFloat()
        val bottom = b.bottom.toFloat()
        val w = right - left
        val h = bottom - top
        val rawRadiusPx = style.radius * density
        outerRadiusPx = NativeCardStyle.effectiveRadius(rawRadiusPx, w, h)
        NativeCardStyle.buildPath(outerPath, left, top, right, bottom, style.shape, rawRadiusPx)

        val drawStroke = Color.alpha(style.stroke) > 0
        val drawRim = Color.alpha(style.rim) > 0
        hasEdges = drawStroke || drawRim
        if (hasEdges) {
            strokePx = NativeCardStyle.strokeWidthPx(style.width, density)
            rimPx = NativeCardStyle.rimWidthPx(strokePx, density)
            val inset = strokePx * 0.5f
            val innerRadius = NativeCardStyle.innerRadiusPx(style.shape, rawRadiusPx, inset)
            NativeCardStyle.buildPath(
                innerPath,
                left + inset,
                top + inset,
                right - inset,
                bottom - inset,
                style.shape,
                innerRadius,
            )
            rimPaint.shader = if (drawRim) {
                LinearGradient(
                    0f,
                    top,
                    0f,
                    top + h * NativeCardStyle.RIM_STOP_FRACTION,
                    style.rim,
                    style.rim and 0x00FFFFFF,
                    Shader.TileMode.CLAMP,
                )
            } else {
                null
            }
        } else {
            innerPath.reset()
            rimPaint.shader = null
        }
    }

    override fun onBoundsChange(bounds: Rect) {
        super.onBoundsChange(bounds)
        cachedBounds.setEmpty()
        ensureGeometry()
    }

    override fun draw(canvas: Canvas) {
        if (bounds.isEmpty || drawableAlpha <= 0) return
        ensureGeometry()

        val resolvedFill = multiplyAlpha(fill, drawableAlpha)
        if (Color.alpha(resolvedFill) > 0) {
            fillPaint.color = resolvedFill
            if (style.shape == "round") {
                canvas.drawRoundRect(
                    bounds.left.toFloat(),
                    bounds.top.toFloat(),
                    bounds.right.toFloat(),
                    bounds.bottom.toFloat(),
                    outerRadiusPx,
                    outerRadiusPx,
                    fillPaint,
                )
            } else {
                canvas.drawPath(outerPath, fillPaint)
            }
        }

        if (!hasEdges) return
        val resolvedStroke = multiplyAlpha(style.stroke, drawableAlpha)
        if (Color.alpha(resolvedStroke) > 0) {
            strokePaint.color = resolvedStroke
            strokePaint.strokeWidth = strokePx
            canvas.drawPath(innerPath, strokePaint)
        }
        if (rimPaint.shader != null && Color.alpha(style.rim) > 0) {
            rimPaint.alpha = drawableAlpha
            rimPaint.strokeWidth = rimPx
            canvas.drawPath(innerPath, rimPaint)
        }
    }

    override fun getOutline(outline: Outline) {
        val b = bounds
        if (b.isEmpty) {
            outline.setEmpty()
            return
        }
        ensureGeometry()
        if (style.shape == "round") {
            outline.setRoundRect(b.left, b.top, b.right, b.bottom, outerRadiusPx)
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            outline.setPath(outerPath)
        } else {
            @Suppress("DEPRECATION")
            if (outerPath.isConvex) {
                @Suppress("DEPRECATION")
                outline.setConvexPath(outerPath)
            } else {
                outline.setRoundRect(b.left, b.top, b.right, b.bottom, outerRadiusPx)
            }
        }
        outline.alpha = Color.alpha(multiplyAlpha(fill, drawableAlpha)) / 255f
    }

    override fun setAlpha(alpha: Int) {
        val clamped = alpha.coerceIn(0, 255)
        if (drawableAlpha != clamped) {
            drawableAlpha = clamped
            invalidateSelf()
        }
    }

    override fun getAlpha(): Int = drawableAlpha

    override fun setColorFilter(colorFilter: ColorFilter?) {
        fillPaint.colorFilter = colorFilter
        strokePaint.colorFilter = colorFilter
        rimPaint.colorFilter = colorFilter
        invalidateSelf()
    }

    @Suppress("OVERRIDE_DEPRECATION")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

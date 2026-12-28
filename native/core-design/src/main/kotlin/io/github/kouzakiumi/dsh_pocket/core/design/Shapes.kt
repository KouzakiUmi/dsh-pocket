package io.github.kouzakiumi.dsh_pocket.core.design

import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.min

/**
 * Continuous-curvature G2 squircle shape matching Flutter's `RoundedSuperellipseBorder`
 * and `NativeCardStyle.kt` (`SQUIRCLE_REACH_FACTOR = 1.28f`, `SQUIRCLE_CONTROL_RATIO = 0.14f`).
 *
 * Uses strictly convex cubic Bezier corner transitions normalized per edge so asymmetric
 * (`tail` / `leaf`) and compact pill shapes never self-intersect.
 */
class SquircleShape(
    topStart: CornerSize,
    topEnd: CornerSize,
    bottomEnd: CornerSize,
    bottomStart: CornerSize,
) : CornerBasedShape(
    topStart = topStart,
    topEnd = topEnd,
    bottomEnd = bottomEnd,
    bottomStart = bottomStart,
) {
    constructor(size: Dp) : this(
        topStart = CornerSize(size),
        topEnd = CornerSize(size),
        bottomEnd = CornerSize(size),
        bottomStart = CornerSize(size),
    )

    constructor(
        topStart: Dp = 0.dp,
        topEnd: Dp = 0.dp,
        bottomEnd: Dp = 0.dp,
        bottomStart: Dp = 0.dp,
    ) : this(
        topStart = CornerSize(topStart),
        topEnd = CornerSize(topEnd),
        bottomEnd = CornerSize(bottomEnd),
        bottomStart = CornerSize(bottomStart),
    )

    override fun createOutline(
        size: Size,
        topStart: Float,
        topEnd: Float,
        bottomEnd: Float,
        bottomStart: Float,
        layoutDirection: LayoutDirection,
    ): Outline {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return Outline.Rectangle(Rect.Zero)

        val isRtl = layoutDirection == LayoutDirection.Rtl
        val rawTl = (if (isRtl) topEnd else topStart).coerceAtLeast(0f)
        val rawTr = (if (isRtl) topStart else topEnd).coerceAtLeast(0f)
        val rawBr = (if (isRtl) bottomStart else bottomEnd).coerceAtLeast(0f)
        val rawBl = (if (isRtl) bottomEnd else bottomStart).coerceAtLeast(0f)
        if (rawTl <= 0f && rawTr <= 0f && rawBr <= 0f && rawBl <= 0f) {
            return Outline.Rectangle(Rect(Offset.Zero, size))
        }

        val reaches = squircleReaches(w, h, rawTl, rawTr, rawBr, rawBl)
        val tl = reaches[0]
        val tr = reaches[1]
        val br = reaches[2]
        val bl = reaches[3]

        val path = Path().apply {
            // Top edge -> top-right corner
            moveTo(tl, 0f)
            lineTo(w - tr, 0f)
            if (tr > 0f) {
                val c = tr * SQUIRCLE_CONTROL_RATIO
                cubicTo(w - c, 0f, w, c, w, tr)
            }
            // Right edge -> bottom-right corner
            lineTo(w, h - br)
            if (br > 0f) {
                val c = br * SQUIRCLE_CONTROL_RATIO
                cubicTo(w, h - c, w - c, h, w - br, h)
            }
            // Bottom edge -> bottom-left corner
            lineTo(bl, h)
            if (bl > 0f) {
                val c = bl * SQUIRCLE_CONTROL_RATIO
                cubicTo(c, h, 0f, h - c, 0f, h - bl)
            }
            // Left edge -> top-left corner
            lineTo(0f, tl)
            if (tl > 0f) {
                val c = tl * SQUIRCLE_CONTROL_RATIO
                cubicTo(0f, c, c, 0f, tl, 0f)
            }
            close()
        }
        return Outline.Generic(path)
    }

    override fun copy(
        topStart: CornerSize,
        topEnd: CornerSize,
        bottomEnd: CornerSize,
        bottomStart: CornerSize,
    ): SquircleShape = SquircleShape(topStart, topEnd, bottomEnd, bottomStart)

    override fun toString(): String =
        "SquircleShape(topStart = $topStart, topEnd = $topEnd, bottomEnd = $bottomEnd, bottomStart = $bottomStart)"

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SquircleShape) return false
        return topStart == other.topStart &&
            topEnd == other.topEnd &&
            bottomEnd == other.bottomEnd &&
            bottomStart == other.bottomStart
    }

    override fun hashCode(): Int {
        var result = topStart.hashCode()
        result = 31 * result + topEnd.hashCode()
        result = 31 * result + bottomEnd.hashCode()
        result = 31 * result + bottomStart.hashCode()
        return result
    }

    companion object {
        const val SQUIRCLE_REACH_FACTOR = 1.28f
        const val SQUIRCLE_CONTROL_RATIO = 0.14f

        /** Pure normalized corner reaches `(tl, tr, br, bl)` guaranteeing zero edge overlap. */
        internal fun squircleReaches(
            w: Float,
            h: Float,
            rawTl: Float,
            rawTr: Float,
            rawBr: Float,
            rawBl: Float,
        ): FloatArray {
            val maxHalf = min(w, h) * 0.5f
            var tl = min(rawTl.coerceAtLeast(0f) * SQUIRCLE_REACH_FACTOR, maxHalf)
            var tr = min(rawTr.coerceAtLeast(0f) * SQUIRCLE_REACH_FACTOR, maxHalf)
            var br = min(rawBr.coerceAtLeast(0f) * SQUIRCLE_REACH_FACTOR, maxHalf)
            var bl = min(rawBl.coerceAtLeast(0f) * SQUIRCLE_REACH_FACTOR, maxHalf)
            var scale = 1f
            if (tl + tr > w) scale = min(scale, w / (tl + tr))
            if (bl + br > w) scale = min(scale, w / (bl + br))
            if (tl + bl > h) scale = min(scale, h / (tl + bl))
            if (tr + br > h) scale = min(scale, h / (tr + br))
            if (scale < 1f) {
                tl *= scale
                tr *= scale
                br *= scale
                bl *= scale
            }
            return floatArrayOf(tl, tr, br, bl)
        }
    }
}

/** Five-step corner radii matching `AppShape` in the Flutter reference. */
object DshShapeTokens {
    val xs = 6.dp
    val sm = 10.dp
    val md = 14.dp
    val lg = 20.dp
    val xl = 28.dp

    val radiusXs: CornerBasedShape = SquircleShape(xs)
    val radiusSm: CornerBasedShape = SquircleShape(sm)
    val radiusMd: CornerBasedShape = SquircleShape(md)
    val radiusLg: CornerBasedShape = SquircleShape(lg)
    val radiusXl: CornerBasedShape = SquircleShape(xl)
    val sheet: CornerBasedShape = SquircleShape(topStart = xl, topEnd = xl)

    /** Builds a shape respecting a theme pack's [ThemeCornerStyle]. */
    fun cornerShape(
        topStart: Float,
        topEnd: Float = topStart,
        bottomEnd: Float = topStart,
        bottomStart: Float = topStart,
        style: ThemeCornerStyle = ThemeCornerStyle.squircle,
    ): CornerBasedShape = when (style) {
        ThemeCornerStyle.squircle -> SquircleShape(
            topStart = topStart.coerceAtLeast(0f).dp,
            topEnd = topEnd.coerceAtLeast(0f).dp,
            bottomEnd = bottomEnd.coerceAtLeast(0f).dp,
            bottomStart = bottomStart.coerceAtLeast(0f).dp,
        )
        ThemeCornerStyle.round -> RoundedCornerShape(
            topStart = topStart.coerceAtLeast(0f).dp,
            topEnd = topEnd.coerceAtLeast(0f).dp,
            bottomEnd = bottomEnd.coerceAtLeast(0f).dp,
            bottomStart = bottomStart.coerceAtLeast(0f).dp,
        )
        ThemeCornerStyle.bevel -> CutCornerShape(
            topStart = cutCorner(topStart).dp,
            topEnd = cutCorner(topEnd).dp,
            bottomEnd = cutCorner(bottomEnd).dp,
            bottomStart = cutCorner(bottomStart).dp,
        )
    }

    private fun cutCorner(radius: Float): Float = (radius * 0.5f).coerceIn(0f, 10f)

    fun materialShapes(pack: ThemePack?): Shapes {
        if (pack == null) {
            return Shapes(
                extraSmall = radiusXs,
                small = radiusSm,
                medium = radiusMd,
                large = radiusLg,
                extraLarge = radiusXl,
            )
        }
        val scale = pack.shapes.cornerScale.toFloat()
        val style = pack.shapes.cornerStyle
        fun r(base: Float): Float = (base * scale).coerceIn(0f, 44f)
        return Shapes(
            extraSmall = cornerShape(r(6f), style = style),
            small = cornerShape(r(10f), style = style),
            medium = cornerShape((pack.shapes.cardRadius?.toFloat()) ?: r(14f), style = style),
            large = cornerShape((pack.shapes.bubbleRadius?.toFloat()) ?: r(20f), style = style),
            extraLarge = cornerShape((pack.shapes.composerRadius?.toFloat()) ?: r(28f), style = style),
        )
    }
}

/** Spacing ladder matching `AppSpace` in the Flutter reference. */
object DshSpace {
    val xxs = 2.dp
    val xs = 4.dp
    val sm = 8.dp
    val md = 12.dp
    val lg = 16.dp
    val xl = 20.dp
    val xxl = 24.dp
    val xxxl = 32.dp

    val gutter = 16.dp
    val inTurn = 8.dp
    val betweenTurns = 24.dp
    val readingWidth = 720.dp
    val floatInset = 12.dp
    val floatingWidth = readingWidth - floatInset * 2
}

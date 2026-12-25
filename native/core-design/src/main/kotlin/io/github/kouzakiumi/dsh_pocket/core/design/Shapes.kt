package io.github.kouzakiumi.dsh_pocket.core.design

import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.dp

/** Five-step corner radii matching `AppShape` in the Flutter reference. */
object DshShapeTokens {
    val xs = 6.dp
    val sm = 10.dp
    val md = 14.dp
    val lg = 20.dp
    val xl = 28.dp

    val radiusXs = RoundedCornerShape(xs)
    val radiusSm = RoundedCornerShape(sm)
    val radiusMd = RoundedCornerShape(md)
    val radiusLg = RoundedCornerShape(lg)
    val radiusXl = RoundedCornerShape(xl)
    val sheet = RoundedCornerShape(topStart = xl, topEnd = xl)

    /** Builds a shape respecting a theme pack's [ThemeCornerStyle] (squircle falls back to rounded in M3). */
    fun cornerShape(
        topStart: Float,
        topEnd: Float = topStart,
        bottomEnd: Float = topStart,
        bottomStart: Float = topStart,
        style: ThemeCornerStyle = ThemeCornerStyle.squircle,
    ): CornerBasedShape = when (style) {
        ThemeCornerStyle.squircle, ThemeCornerStyle.round -> RoundedCornerShape(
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

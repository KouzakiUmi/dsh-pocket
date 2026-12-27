package io.github.kouzakiumi.dsh_pocket.core.design

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp

/** Same alignment and longest-side glow radii as the page painter in ui/theme/backdrop.dart. */
@Composable
fun Modifier.dshBackdrop(): Modifier {
    val surfaces = DshThemeTokens.surfaces
    val spec = DshThemeTokens.style.surfaces
    return drawWithCache {
        val colors = listOf(surfaces.backdropTop, surfaces.backdropBottom)
        val w = size.width
        val h = size.height
        val longest = size.maxDimension.coerceAtLeast(1f)
        val base = when (spec.backdropGradient) {
            ThemeBackdropGradient.vertical -> Brush.verticalGradient(colors)
            ThemeBackdropGradient.horizontal -> Brush.horizontalGradient(colors)
            ThemeBackdropGradient.diagonal -> Brush.linearGradient(colors)
            ThemeBackdropGradient.radial -> Brush.radialGradient(colors, Offset(w * .5f, h * .325f),
                size.minDimension.coerceAtLeast(1f) * 1.15f)
        }
        val layout = spec.glowLayout
        val primary = when (layout) {
            ThemeGlowLayout.corners, ThemeGlowLayout.top -> Offset(w * .92f, 0f)
            ThemeGlowLayout.bottom -> Offset(w * .92f, h)
            ThemeGlowLayout.center -> Offset(w * .5f, h * .22f)
        }
        val secondary = when (layout) {
            ThemeGlowLayout.corners, ThemeGlowLayout.bottom -> Offset(0f, h)
            ThemeGlowLayout.top -> Offset.Zero
            ThemeGlowLayout.center -> Offset(w * .5f, h)
        }
        val first = surfaces.glowPrimary.let {
            Brush.radialGradient(listOf(it, it.copy(alpha = 0f)), primary,
                longest * if (layout == ThemeGlowLayout.center) .7f else .62f)
        }
        val second = surfaces.glowSecondary.let {
            Brush.radialGradient(listOf(it, it.copy(alpha = 0f)), secondary, longest * .55f)
        }
        onDrawBehind {
            if (!size.isEmpty()) {
                drawRect(base)
                drawRect(first)
                drawRect(second)
            }
        }
    }
}

fun Modifier.dshShadows(shape: Shape, glass: GlassStyle): Modifier = glass.shadows.fold(this) { modifier, spec ->
    modifier.dropShadow(shape, Shadow(radius = spec.blurRadiusDp.dp, color = spec.color,
        offset = DpOffset(spec.offsetXDp.dp, spec.offsetYDp.dp), spread = spec.spreadRadiusDp.dp))
}

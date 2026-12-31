package io.github.kouzakiumi.dsh_pocket.core.design

import android.os.Build
import androidx.compose.foundation.border
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.ceil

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

/** A drop shadow has a solid centre. Only paint the part outside the actual shape. */
fun Modifier.dshShadows(shape: Shape, glass: GlassStyle): Modifier {
    if (glass.shadows.isEmpty()) return this
    return drawWithCache {
        val outline = Path().apply { addOutline(shape.createOutline(size, layoutDirection, this@drawWithCache)) }
        val context = obtainShadowContext()
        val painters = glass.shadows.map { spec ->
            context.createDropShadowPainter(shape, Shadow(radius = spec.blurRadiusDp.dp, color = spec.color,
                offset = DpOffset(spec.offsetXDp.dp, spec.offsetYDp.dp), spread = spec.spreadRadiusDp.dp))
        }
        onDrawBehind {
            clipPath(outline, ClipOp.Difference) {
                painters.forEach { with(it) { draw(size) } }
            }
        }
    }
}

/** Recorded backdrop layer sampled only inside small floating glass chrome/composer rects. */
class DshGlassBackdrop(val layer: GraphicsLayer, internal val owner: android.view.View) {
    internal var coordinates: LayoutCoordinates? by mutableStateOf(null)
    var ready: Boolean by mutableStateOf(false)
}

val LocalDshGlassBackdrop = staticCompositionLocalOf<DshGlassBackdrop?> { null }

/** Creates a reusable backdrop layer on API 31+ hardware-accelerated windows; null otherwise. */
@Composable
fun rememberDshGlassBackdrop(enabled: Boolean): DshGlassBackdrop? {
    val active = enabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && LocalView.current.isHardwareAccelerated
    if (!active) return null
    val layer = rememberGraphicsLayer()
    val owner = LocalView.current
    return remember(layer, owner) { DshGlassBackdrop(layer, owner) }
}

/** Records content into [backdrop] without changing layout or input dispatch. */
fun Modifier.recordGlassBackdrop(backdrop: DshGlassBackdrop?): Modifier {
    if (backdrop == null) return this
    return this
        .onGloballyPositioned { coords ->
            backdrop.coordinates = coords
        }
        .drawWithCache {
            onDrawWithContent {
                backdrop.layer.record { this@onDrawWithContent.drawContent() }
                backdrop.ready = true
                drawLayer(backdrop.layer)
            }
        }
}

private const val GLASS_RIM_STOP_FRACTION = 0.45f
private const val MIN_GLASS_RIM_DP = 0.8f

/**
 * Renders a glass surface matching Flutter's `GlassSurface`:
 * 1. Exterior shadows (`dshShadows`),
 * 2. Live API 31+ backdrop blur clipped to this small surface rect when a [DshGlassBackdrop] is active,
 * 3. Material tint, using a fallback only if the requested blur is unavailable,
 * 4. Top specular rim highlight (fade to transparent at 45% height) and hairline border.
 */
@Composable
fun Modifier.dshGlassSurface(
    shape: Shape,
    glass: GlassStyle,
    blurEnabled: Boolean = DshThemeTokens.surfaces.blurEnabled,
): Modifier {
    val owner = LocalView.current
    val backdrop = LocalDshGlassBackdrop.current?.takeIf {
        blurEnabled && glass.blurs && glass.fill.alpha < 1f && it.owner === owner && owner.isHardwareAccelerated
    }
    val source = backdrop?.coordinates
    var offset by remember(source) { mutableStateOf(Offset.Zero) }
    val density = LocalDensity.current.density
    val positioned = if (source != null) {
        this.onGloballyPositioned { target ->
            // A thumbnail or page transition can scale both surfaces. Root-space
            // subtraction would sample an unrelated part of the image.
            if (source.isAttached) offset = target.localPositionOf(source, Offset.Zero)
        }
    } else this

    val painted = positioned
        .dshShadows(shape, glass)
        .clip(shape)
        .drawWithCache {
            val outline = shape.createOutline(size, layoutDirection, this)
            val blurredLayer = if (source == null) null else obtainGraphicsLayer().apply {
                val sigma = (glass.blurSigmaDp * density).coerceIn(1f, 64f)
                renderEffect = BlurEffect(sigma, sigma, TileMode.Clamp)
            }
            val rimWidthPx = maxOf(glass.hairlineWidthDp, MIN_GLASS_RIM_DP) * density
            val rimBrush = if (glass.rim.alpha > 0f && size.height > 0f) {
                Brush.verticalGradient(
                    colorStops = arrayOf(
                        0f to glass.rim,
                        GLASS_RIM_STOP_FRACTION to Color.Transparent,
                        1f to Color.Transparent,
                    ),
                    startY = 0f,
                    endY = size.height,
                )
            } else null
            onDrawBehind {
                if (size.isEmpty()) return@onDrawBehind
                // A blur preference alone cannot obscure text under an unrecorded surface.
                val fill = if (blurredLayer != null && backdrop != null && backdrop.ready) {
                    val targetSize = IntSize(
                        ceil(size.width).toInt().coerceAtLeast(1),
                        ceil(size.height).toInt().coerceAtLeast(1),
                    )
                    val origin = offset
                    blurredLayer.record(size = targetSize) {
                        translate(left = origin.x, top = origin.y) {
                            drawLayer(backdrop.layer)
                        }
                    }
                    drawLayer(blurredLayer)
                    glass.fill
                } else glass.effectiveFill(blurEnabled = false)
                if (fill.alpha > 0f) {
                    drawOutline(outline, color = fill)
                }
                if (rimBrush != null) {
                    drawOutline(
                        outline = outline,
                        brush = rimBrush,
                        style = Stroke(width = rimWidthPx),
                    )
                }
            }
        }

    return if (glass.hairline.alpha > 0f && glass.hairlineWidthDp > 0f) {
        painted.border(glass.hairlineWidthDp.dp, glass.hairline, shape)
    } else painted
}

package io.github.kouzakiumi.dsh_pocket.chat

import android.app.UiModeManager
import android.os.Build
import android.provider.Settings
import androidx.annotation.RequiresApi
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.CompositingStrategy
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import kotlin.math.ceil
import kotlin.math.pow

internal data class ChatEdges(val top: Float, val bottom: Float) {
    val active get() = top > .01f || bottom > .01f
    val bottomFeather get() = 20f + 24f * bottom
}

internal fun chatEdges(before: Int, after: Int, density: Float): ChatEdges {
    fun ramp(pixels: Int) = (pixels / (24f * density)).coerceIn(0f, 1f)
    return ChatEdges(ramp(before), ramp(after))
}

private fun LazyListState.edges(density: Float): ChatEdges {
    val info = layoutInfo
    val last = info.visibleItemsInfo.lastOrNull()
    val before = when {
        !canScrollBackward -> 0
        firstVisibleItemIndex > 0 -> Int.MAX_VALUE
        else -> firstVisibleItemScrollOffset
    }
    val after = when {
        !canScrollForward || last == null -> 0
        last.index < info.totalItemsCount - 1 -> Int.MAX_VALUE
        else -> last.offset + last.size + info.afterContentPadding - info.viewportEndOffset
    }
    return chatEdges(before, after, density)
}

@Composable
private fun highContrast(): Boolean {
    val context = LocalContext.current
    val focused = LocalWindowInfo.current.isWindowFocused
    return remember(context, focused) {
        (Build.VERSION.SDK_INT >= 34 && (context.getSystemService(UiModeManager::class.java)?.contrast ?: 0f) > 0f) ||
            runCatching { Settings.Secure.getInt(context.contentResolver, "high_text_contrast_enabled", 0) != 0 }
                .getOrDefault(false)
    }
}

/** Only the main and external-agent message lists sit between the chat header and composer.
 * Never filter their controls, or a transcript embedded in a separate page. */
@Composable
fun Modifier.chatScrollEdges(state: ChatTimelineState): Modifier {
    if (!currentChatMotion().progressiveBlur || !DshThemeTokens.surfaces.blurEnabled ||
        !LocalView.current.isHardwareAccelerated || highContrast()) return this
    val density = LocalDensity.current.density
    val edges by remember(state, density) { derivedStateOf { state.listState.edges(density) } }
    if (!edges.active) return this
    if (Build.VERSION.SDK_INT >= 33) {
        val shader = remember { runCatching { EdgeShader() }.getOrNull() }
        if (shader != null) return graphicsLayer {
            renderEffect = shader.effect(size.width, size.height, density, edges)
        }
    }
    return steppedEdges(edges, density)
}

@RequiresApi(33)
internal class EdgeShader {
    private val shader = android.graphics.RuntimeShader(EdgeProgram)

    fun effect(width: Float, height: Float, density: Float, edges: ChatEdges): RenderEffect? {
        if (width < 1 || height < 1) return null
        shader.setFloatUniform("bounds", width, height)
        shader.setFloatUniform("feather", minOf(height * .5f, density * 56f),
            minOf(height * .5f, density * edges.bottomFeather))
        shader.setFloatUniform("radius", 16f * density * edges.top, 16f * density * edges.bottom)
        return android.graphics.RenderEffect.createRuntimeShaderEffect(shader, "source").asComposeRenderEffect()
    }
}

// Android RuntimeShader equivalent of shaders/fx/progressive_blur.frag. The two feather
// strips use the same three rotated Gaussian rings. The center only reads the source once.
private const val EdgeProgram = """
uniform shader source;
uniform float2 bounds;
uniform float2 feather;
uniform float2 radius;

float2 rotateStep(float2 v, float c, float s) {
    return float2(c*v.x - s*v.y, s*v.x + c*v.y);
}
half4 tap(float2 point) {
    return source.eval(clamp(point, float2(0.5), bounds - float2(0.5)));
}
half4 main(float2 p) {
    float top = 1.0 - p.y / feather.x;
    float bottom = 1.0 - (bounds.y - p.y) / feather.y;
    half4 center = source.eval(p);
    if (max(top, bottom) <= 0.0) return center;
    float r = (top > bottom ? radius.x : radius.y) * pow(max(top, bottom), 2.2);
    if (r < 0.15) return center;
    float angle = 6.2831853 * fract(52.9829189 * fract(dot(p, float2(0.06711056, 0.00583715))));
    float2 dir = float2(cos(angle), sin(angle));
    float4 sum = float4(center);
    float total = 1.0;
    float mix2 = smoothstep(1.8, 2.6, r);
    float2 d = dir * r * mix(0.55, 0.32, mix2);
    for (int i = 0; i < 6; ++i) {
        sum += float4(tap(p + d)) * 0.815;
        total += 0.815;
        d = rotateStep(d, 0.5, 0.86602540);
    }
    if (r > 1.8) {
        d = rotateStep(dir, 0.92387953, 0.38268343) * r * 0.64;
        float w = 0.441 * mix2;
        for (int i = 0; i < 8; ++i) {
            sum += float4(tap(p + d)) * w;
            total += w;
            d = rotateStep(d, 0.70710678, 0.70710678);
        }
    }
    if (r > 5.5) {
        d = rotateStep(dir, 0.95105652, 0.30901699) * r * 0.96;
        float w = 0.158 * smoothstep(5.5, 7.5, r);
        for (int i = 0; i < 10; ++i) {
            sum += float4(tap(p + d)) * w;
            total += w;
            d = rotateStep(d, 0.80901699, 0.58778525);
        }
    }
    return half4(sum / total);
}
"""

private const val Bands = 7

// Each strip below samples the original, not a previously blurred strip. Use the cumulative
// target sigma directly, giving the same t^2.2 profile as the seven nested reference filters.
internal fun edgeSigma(index: Int, strength: Float) = 8f * strength * ((index + 1f) / Bands).pow(2.2f)

private fun Modifier.steppedEdges(edges: ChatEdges, density: Float) = drawWithCache {
    val top = if (edges.top <= .01f) 0f else minOf(size.height / 2f, 56.dp.toPx())
    val bottom = if (edges.bottom <= .01f) 0f else minOf(size.height / 2f, edges.bottomFeather.dp.toPx())
    val source = obtainGraphicsLayer()
    val layers = List((if (top > 0) Bands else 0) + (if (bottom > 0) Bands else 0)) { obtainGraphicsLayer() }
    onDrawWithContent {
        source.record { this@onDrawWithContent.drawContent() }
        clipRect(top = top, bottom = size.height - bottom) { drawLayer(source) }
        for (i in layers.indices) {
            val upper = top > 0 && i < Bands
            val index = i % Bands
            val step = (if (upper) top else bottom) / Bands
            val y = if (upper) top - step * (index + 1) else size.height - bottom + step * index
            val sigma = edgeSigma(index, if (upper) edges.top else edges.bottom) * density
            // Pre-Android 12 has no RenderEffect. Filter only the small band by rendering
            // it at a reduced resolution, then resample it back into the same clipped area.
            val factor = if (Build.VERSION.SDK_INT >= 31) 1f else 1f / maxOf(1f, sigma * 2f)
            val start = maxOf(0f, y - 3f * sigma)
            val height = minOf(size.height, y + step + 3f * sigma) - start
            val layer = layers[i]
            layer.compositingStrategy = CompositingStrategy.Offscreen
            layer.renderEffect = if (Build.VERSION.SDK_INT >= 31) BlurEffect(sigma, sigma, TileMode.Clamp) else null
            layer.record(size = IntSize(ceil(size.width * factor).toInt().coerceAtLeast(1),
                ceil(height * factor).toInt().coerceAtLeast(1))) {
                scale(factor, pivot = androidx.compose.ui.geometry.Offset.Zero) {
                    translate(top = -start) { drawLayer(source) }
                }
            }
            clipRect(top = y, bottom = y + step) {
                translate(top = start) {
                    scale(1f / factor, pivot = androidx.compose.ui.geometry.Offset.Zero) { drawLayer(layer) }
                }
            }
        }
    }
}

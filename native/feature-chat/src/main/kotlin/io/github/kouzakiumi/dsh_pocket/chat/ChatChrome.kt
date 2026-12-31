package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.DshSpace
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.design.LocalDshGlassBackdrop
import io.github.kouzakiumi.dsh_pocket.core.design.recordGlassBackdrop
import io.github.kouzakiumi.dsh_pocket.core.design.rememberDshGlassBackdrop

// Flutter ChatLayout constants (app/lib/ui/chat/chat_chrome.dart).
internal const val CHAT_OVERLAP_DP = 12f
internal const val CHAT_BOTTOM_REST_FEATHER_DP = 20f
internal const val CHAT_BOTTOM_FEATHER_DP = 44f

internal fun chatEaseInOutCubic(t: Float): Float {
    val x = t.coerceIn(0f, 1f)
    return if (x < 0.5f) 4f * x * x * x else 1f - (-2f * x + 2f) * (-2f * x + 2f) * (-2f * x + 2f) / 2f
}

internal fun chatBottomSolidPx(bottomColumnHeightPx: Float, overlapPx: Float): Float =
    (bottomColumnHeightPx - overlapPx).coerceAtLeast(0f)

internal fun chatBottomFeatherPx(bottomProgress: Float, restFeatherPx: Float, maxFeatherPx: Float): Float =
    restFeatherPx + (maxFeatherPx - restFeatherPx) * bottomProgress.coerceIn(0f, 1f)

/** Bottom veil (fromTop = false) mask alpha stops from top (transparent) to bottom (opaque). */
internal fun bottomVeilAlphaStops(featherFraction: Float): List<Pair<Float, Float>> {
    val fade = featherFraction.coerceIn(0f, 1f)
    if (fade <= 0f) return listOf(0f to 1f, 1f to 1f)
    val result = ArrayList<Pair<Float, Float>>(18)
    for (i in 0..16) {
        val t = i / 16f
        result.add((fade * t) to chatEaseInOutCubic(t))
    }
    result.add(1f to 1f)
    return result
}

/** Top fade mask alpha stops from top (opaque) to bottom (transparent). */
internal fun topFadeAlphaStops(featherFraction: Float): List<Pair<Float, Float>> {
    val fade = featherFraction.coerceIn(0f, 1f)
    if (fade <= 0f) return listOf(0f to 1f, 1f to 1f)
    val solid = 1f - fade
    val result = ArrayList<Pair<Float, Float>>(18)
    result.add(0f to 1f)
    result.add(solid to 1f)
    for (i in 1..16) {
        val t = i / 16f
        result.add((solid + fade * t) to (1f - chatEaseInOutCubic(t)))
    }
    return result
}

/**
 * Converts opaque-veil stops `(pos, veilAlpha)` into `BlendMode.DstIn` keep-alpha stops
 * `(pos, 1f - veilAlpha)` so scrolling messages fade into transparency over
 * wallpapers, theme-pack textures, and radial glows with zero solid-color patch bands.
 */
internal fun timelineEdgeMaskStops(veilStops: List<Pair<Float, Float>>): List<Pair<Float, Float>> =
    veilStops.map { (pos, veilAlpha) ->
        pos.coerceIn(0f, 1f) to (1f - veilAlpha.coerceIn(0f, 1f))
    }

private fun LazyListState.chatEdgeDistances(): Pair<Int, Int> {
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
    return before to after
}

private fun Modifier.chatTimelineEdgeFade(
    topSolidPx: Float,
    topFeatherPx: Float,
    bottomActive: Boolean,
    bottomSolidPx: Float,
    bottomFeatherPx: Float,
): Modifier {
    if (topSolidPx <= 0f && !bottomActive) return this
    return this
        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithContent {
            drawContent()
            if (size.width <= 0f || size.height <= 0f) return@drawWithContent
            if (topSolidPx > 0f) {
                // Mask only the timeline. Even with blur disabled, no glyph may show through
                // the measured header. Scroll distance grows the feather *below* its buttons.
                val available = size.height - topSolidPx - (if (bottomActive) bottomSolidPx else 0f)
                val feather = minOf(topFeatherPx, available.coerceAtLeast(0f) / 2f)
                val fadeH = minOf(topSolidPx + feather, size.height)
                val maskStops = timelineEdgeMaskStops(topFadeAlphaStops(feather / fadeH))
                    .map { (pos, keepAlpha) -> pos to Color.Black.copy(alpha = keepAlpha) }
                    .toTypedArray()
                drawRect(
                    brush = Brush.verticalGradient(
                        colorStops = maskStops,
                        startY = 0f,
                        endY = fadeH,
                    ),
                    topLeft = Offset.Zero,
                    size = Size(size.width, fadeH),
                    blendMode = BlendMode.DstIn,
                )
            }
            if (bottomActive) {
                // The measured dock includes the IME and any expanded tasks. Limit
                // the feather to the remaining space, never the solid part itself.
                val available = (size.height - topSolidPx - bottomSolidPx).coerceAtLeast(0f)
                val feather = minOf(bottomFeatherPx, available / 2f)
                val bandPx = minOf(bottomSolidPx + feather, size.height)
                if (bandPx > 0f) {
                    val bandTopY = (size.height - bandPx).coerceAtLeast(0f)
                    val featherFrac = (feather / bandPx).coerceIn(0f, 1f)
                    val maskStops = timelineEdgeMaskStops(bottomVeilAlphaStops(featherFrac))
                        .map { (pos, keepAlpha) -> pos to Color.Black.copy(alpha = keepAlpha) }
                        .toTypedArray()
                    drawRect(
                        brush = Brush.verticalGradient(
                            colorStops = maskStops,
                            startY = bandTopY,
                            endY = size.height,
                        ),
                        topLeft = Offset(0f, bandTopY),
                        size = Size(size.width, size.height - bandTopY),
                        blendMode = BlendMode.DstIn,
                    )
                }
            }
        }
}

/**
 * Shared floating chat chrome used by both DSH [ChatScreen] and external-agent chats:
 * - Full-bleed backdrop (`chatBackdrop()`) behind a `DstIn` edge-faded timeline (never paints
 *   opaque patch bands over wallpapers, theme-pack textures, or radial glows).
 * - Optional API 31+ backdrop capture recorded once from the background+timeline layer and
 *   sampled only inside small floating glass header/composer surfaces (`LocalDshGlassBackdrop`).
 * - Consistent `CHAT_OVERLAP_DP` overlap, scroll-driven top/bottom feathering, and IME insets.
 */
@Composable
public fun ChatChromeFrame(
    timelineState: ChatTimelineState,
    veiled: Boolean,
    hideHeader: Boolean,
    sessionKey: Any?,
    modifier: Modifier = Modifier,
    showJump: Boolean = false,
    jumpContent: (@Composable (Modifier) -> Unit)? = null,
    header: @Composable () -> Unit,
    bottom: @Composable () -> Unit,
    body: @Composable (contentPadding: PaddingValues) -> Unit,
) {
    val ld = LocalDensity.current
    val density = ld.density
    val statusBarTopPx = WindowInsets.statusBars.getTop(ld)
    var topBarHeightPx by remember(sessionKey) {
        mutableIntStateOf(statusBarTopPx + with(ld) { 68.dp.toPx() }.toInt())
    }
    var bottomHeightPx by remember(sessionKey) { mutableIntStateOf(0) }

    val edgeFractions by remember(timelineState, density) {
        derivedStateOf {
            val (before, after) = timelineState.listState.chatEdgeDistances()
            (before / (24f * density)).coerceIn(0f, 1f) to (after / (24f * density)).coerceIn(0f, 1f)
        }
    }
    val (topProgress, bottomProgress) = edgeFractions
    val topInsetDp = with(ld) {
        (if (hideHeader) statusBarTopPx else topBarHeightPx).toDp()
    }
    val topContentPadding = topInsetDp + DshSpace.sm
    val bottomColumnHeightDp = with(ld) { bottomHeightPx.toDp() }
    val gutter = DshThemeTokens.style.shapes.gutter.dp
    val surfaces = DshThemeTokens.surfaces
    // Wallpaper and theme artwork sit outside this frame. Sample their recorded
    // layer directly instead of capturing the transparent space above the timeline.
    val artwork = LocalDshGlassBackdrop.current
    val timelineBackdrop = rememberDshGlassBackdrop(
        enabled = artwork == null && !LocalChatPreferences.current.wallpaper && !surfaces.hasWallpaper &&
            surfaces.blurEnabled && surfaces.chrome.blurs,
    )

    val topSolidPx = if (!hideHeader && topProgress > 0f) topBarHeightPx.toFloat() else 0f
    val bottomActive = veiled && bottomHeightPx > 0
    val topFeatherPx = with(ld) { 24.dp.toPx() } * topProgress
    val bottomSolidPx = chatBottomSolidPx(bottomHeightPx.toFloat(), with(ld) { CHAT_OVERLAP_DP.dp.toPx() })
    val bottomFeatherPx = chatBottomFeatherPx(
        bottomProgress,
        with(ld) { CHAT_BOTTOM_REST_FEATHER_DP.dp.toPx() },
        with(ld) { CHAT_BOTTOM_FEATHER_DP.dp.toPx() },
    )

    val contentPadding = PaddingValues(
        start = gutter,
        end = gutter,
        top = topContentPadding,
        bottom = bottomColumnHeightDp + DshSpace.sm,
    )

    Box(modifier = modifier.fillMaxSize()) {
        // Layer 1: unbroken backdrop + full-bleed edge-faded timeline (recorded for glass blur).
        Box(
            Modifier
                .fillMaxSize()
                .recordGlassBackdrop(timelineBackdrop)
                .chatBackdrop(),
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .chatTimelineEdgeFade(
                        topSolidPx = topSolidPx,
                        topFeatherPx = topFeatherPx,
                        bottomActive = bottomActive,
                        bottomSolidPx = bottomSolidPx,
                        bottomFeatherPx = bottomFeatherPx,
                    ),
            ) {
                body(contentPadding)
            }
        }

        // Layers 2-4: floating glass header, jump pill, and bottom composer column.
        CompositionLocalProvider(LocalDshGlassBackdrop provides (artwork ?: timelineBackdrop)) {
            if (!hideHeader) {
                Box(
                    Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .onSizeChanged { size -> if (topBarHeightPx != size.height) topBarHeightPx = size.height },
                ) {
                    header()
                }
            }

            if (showJump && jumpContent != null) {
                jumpContent(
                    Modifier
                        .align(Alignment.BottomEnd)
                        .padding(bottom = bottomColumnHeightDp),
                )
            }

            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    // The jump button and last row must clear the entire bottom layer.
                    // Measure outside both insets. Parents may already consume either one.
                    .onSizeChanged { size -> if (bottomHeightPx != size.height) bottomHeightPx = size.height }
                    .navigationBarsPadding()
                    .imePadding(),
            ) {
                bottom()
            }
        }
    }
}

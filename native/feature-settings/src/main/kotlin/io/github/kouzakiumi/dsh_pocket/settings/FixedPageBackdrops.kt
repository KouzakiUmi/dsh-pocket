package io.github.kouzakiumi.dsh_pocket.settings

import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalView
import io.github.kouzakiumi.dsh_pocket.core.design.LocalDshBackdropOverlay
import io.github.kouzakiumi.dsh_pocket.core.design.dshBackdrop

/**
 * A page owns the opaque area below its text, while the artwork stays in window coordinates.
 * Both destinations can be on screen at once (the previous page recedes by just a quarter).
 * Recording only the art keeps outgoing text out of the incoming page and its glass samples.
 */
@Stable
internal class PageArtwork {
    private var pages by mutableIntStateOf(0)
    private val visible by derivedStateOf { pages > 0 }
    private var layer by mutableStateOf<GraphicsLayer?>(null)
    private var origin by mutableStateOf(Offset.Zero)

    @Composable
    fun Record(content: @Composable () -> Unit) {
        if (!visible) return
        val current = rememberGraphicsLayer()
        DisposableEffect(current) { onDispose { layer = null } }
        // A private wallpaper must never be visible beneath an unrelated route or dialog.
        // Record without drawing to the window. Only registered pages paint this layer.
        Box(Modifier.fillMaxSize()
            .onGloballyPositioned { origin = it.positionInRoot() }
            .drawWithContent {
                current.record { this@drawWithContent.drawContent() }
                layer = current
            }) { content() }
    }

    @Composable
    fun Paint() {
        DisposableEffect(this) {
            pages++
            onDispose { pages-- }
        }
        var position by remember { mutableStateOf(Offset.Zero) }
        // Read placement in draw, never in composition or measure. Sliding a page must
        // not recompose a conversation, move the IME or cause another image decode.
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)
            .onGloballyPositioned { position = it.positionInRoot() }
            .drawBehind {
                val frame = layer ?: return@drawBehind
                val offset = origin - position
                clipRect { translate(offset.x, offset.y) { drawLayer(frame) } }
            })
    }
}

internal class SharedWallpaper(val owner: View, val state: WallpaperBackdropState) {
    val artwork = PageArtwork()
}

internal val LocalSharedWallpaper = staticCompositionLocalOf<SharedWallpaper?> { null }

@Composable
fun pageWallpaperState(): WallpaperBackdropState {
    val shared = LocalSharedWallpaper.current
    return if (shared != null && shared.owner === LocalView.current) shared.state else rememberWallpaperBackdropState()
}

/** Above both navigators, scoped to this window. The last chat leaving stops media playback. */
@Composable
fun FixedPageBackdrops(
    reducedMotion: Boolean, lightweight: Boolean, theme: (@Composable () -> Unit)?,
    content: @Composable () -> Unit,
) {
    val owner = LocalView.current
    val wallpaper = rememberWallpaperBackdropState()
    val shared = remember(owner, wallpaper) { SharedWallpaper(owner, wallpaper) }
    val artwork = remember(owner) { PageArtwork() }
    val currentTheme by rememberUpdatedState(theme)
    val hasTheme = theme != null
    // LocalDshBackdropOverlay is staticCompositionLocalOf; keep its reference stable
    // so parent recompositions do not recompose the entire navigation subtree.
    val overlay: (@Composable () -> Unit)? = remember(owner, artwork, hasTheme) {
        if (!hasTheme) null else {
            { if (LocalView.current === owner) artwork.Paint() else currentTheme?.invoke() }
        }
    }
    Box(Modifier.fillMaxSize()) {
        if (theme != null) artwork.Record { Box(Modifier.fillMaxSize().dshBackdrop()) { theme() } }
        shared.artwork.Record {
            // Record only while a page shows the artwork. When the last page leaves,
            // restore a failed video so the next entry retries the player.
            DisposableEffect(Unit) { onDispose { wallpaper.retryFailed() } }
            wallpaper.media?.let { media ->
                wallpaper.Picture(media, reducedMotion, lightweight, playAllowed = wallpaper.canPlay)
            }
        }
        CompositionLocalProvider(LocalSharedWallpaper provides shared, LocalDshBackdropOverlay provides overlay) {
            content()
        }
    }
}

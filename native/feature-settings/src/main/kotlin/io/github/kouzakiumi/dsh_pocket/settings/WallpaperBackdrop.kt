package io.github.kouzakiumi.dsh_pocket.settings

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.media.AudioManager
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.view.TextureView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import java.lang.ref.WeakReference
import kotlin.math.roundToInt
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.FileDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import coil3.compose.AsyncImage
import coil3.gif.onAnimationEnd
import coil3.gif.repeatCount
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.size.Scale
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.design.DshSurfaces
import io.github.kouzakiumi.dsh_pocket.core.design.LocalDshColors
import io.github.kouzakiumi.dsh_pocket.core.design.LocalDshSurfaces
import io.github.kouzakiumi.dsh_pocket.core.design.LocalDshGlassBackdrop
import io.github.kouzakiumi.dsh_pocket.core.design.recordGlassBackdrop
import io.github.kouzakiumi.dsh_pocket.core.design.rememberDshGlassBackdrop
import io.github.kouzakiumi.dsh_pocket.core.design.Oklch
import io.github.kouzakiumi.dsh_pocket.core.design.relativeLuminanceArgb
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.withContext

@Stable
class WallpaperBackdropState internal constructor() {
    private var selected by mutableStateOf<WallpaperMedia?>(null)
    internal var media: WallpaperMedia?
        get() = selected
        set(value) {
            if (selected == value) return
            selected = value
            previewFrame = null
            lastFrame = null
            lastMask = null
        }
    val available get() = media != null
    val guarded get() = media?.guard == true
    fun moving(reducedMotion: Boolean, lightweight: Boolean) =
        media?.motionEnabled(reducedMotion, lightweight) == true

    // Owned by this editor visit only. A dialog cannot reuse the thumbnail's drawing
    // layer, but it can immediately draw the same decoded photo or silent poster.
    internal var previewFrame: Painter? = null
    // When the last chat closes, don't pin a full-resolution image just for a possible Back.
    internal var lastFrame: WeakReference<Painter>? = null
    internal var lastMask: Pair<Boolean, ImageBitmap>? = null

    private var activeCount by mutableIntStateOf(0)
    private var coverCount by mutableIntStateOf(0)
    private var failedSource: WallpaperMedia? = null
    internal val canPlay get() = activeCount > 0 && coverCount == 0

    internal fun resume() { activeCount++ }
    internal fun pause() { activeCount = (activeCount - 1).coerceAtLeast(0) }
    internal fun cover() { coverCount++ }
    internal fun uncover() { coverCount = (coverCount - 1).coerceAtLeast(0) }

    // Keep a failed video as a still for this visit only. Leaving the page restores
    // the original item so the next entry tries the player again.
    internal fun failure(item: WallpaperMedia) {
        if (media !== item) return
        if (item.video && item.play) {
            failedSource = item
            media = item.copy(play = false)
        } else media = null
    }

    internal fun retryFailed() {
        val original = failedSource ?: return
        failedSource = null
        if (media?.file == original.file && media?.play == false) media = original
    }
}

@Composable
fun rememberWallpaperBackdropState(): WallpaperBackdropState {
    val context = LocalContext.current
    val files = remember(context) { WallpaperFiles(context, MediaSlot.Wallpaper) }
    val state = remember(files) { WallpaperBackdropState() }
    LaunchedEffect(files) {
        suspend fun refresh() {
            val next = withContext(Dispatchers.IO) { runCatching { files.load()?.takeIf { it.on } }.getOrNull() }
            state.media = next
        }
        files.prefs.changes(setOf(files.slot.key)).onStart { refresh() }
            .catch { state.media = null }.collect { refresh() }
    }
    return state
}

@Composable
internal fun WallpaperBackdropState.Picture(
    item: WallpaperMedia, reducedMotion: Boolean, lightweight: Boolean, previewOnly: Boolean = false,
    playAllowed: Boolean = true,
) {
    WallpaperSurface(item, reducedMotion || launchVisible, lightweight, muted = reducedMotion,
        cache = this, previewOnly = previewOnly, playAllowed = playAllowed, onFailure = { failure(item) })
}

/** Share the same wallpaper precedence and rendering in the editor, DSH, Agent and Hive. */
@Composable
fun WallpaperBackdrop(
    reducedMotion: Boolean = false,
    lightweight: Boolean = false,
    wallpaper: WallpaperBackdropState? = rememberWallpaperBackdropState(),
    themeBackdrop: (@Composable () -> Unit)? = null,
    previewOnly: Boolean = false,
    covered: Boolean = false,
    content: @Composable (Boolean) -> Unit,
) {
    val item = wallpaper?.media
    val visible = item != null || themeBackdrop != null
    val pack = DshThemeTokens.style.pack
    val themeImage = themeBackdrop != null && pack?.folderPath != null &&
        pack.surfaces.backdropImage != null && pack.surfaces.backdropOpacity > 0
    val surfaces = DshThemeTokens.surfaces
    val backdrop = rememberDshGlassBackdrop(
        enabled = visible && surfaces.blurEnabled && surfaces.chrome.blurs,
    )
    Box(Modifier.fillMaxSize()) {
        if (visible) Box(Modifier.fillMaxSize().recordGlassBackdrop(backdrop)) {
            if (item != null) {
                val shared = LocalSharedWallpaper.current
                if (!previewOnly && wallpaper != null && shared != null && shared.state === wallpaper &&
                    shared.owner === LocalView.current) {
                    shared.artwork.Paint()
                    // A shared artwork is recorded above the navigator, so its player
                    // follows the page lifecycle and coverage explicitly instead of the Activity's.
                    LifecycleResumeEffect(wallpaper) {
                        wallpaper.resume()
                        onPauseOrDispose { wallpaper.pause() }
                    }
                    if (covered) DisposableEffect(wallpaper) {
                        wallpaper.cover()
                        onDispose { wallpaper.uncover() }
                    }
                } else wallpaper.Picture(item, reducedMotion, lightweight, previewOnly)
            } else themeBackdrop?.invoke()
        }
        CompositionLocalProvider(LocalDshGlassBackdrop provides backdrop) {
            WallpaperContent(item, themeImage, moving = item?.motionEnabled(reducedMotion || launchVisible, lightweight) == true) {
                content(visible)
            }
        }
    }
}

/** Keep the content in the same composition slot while the preference loads or changes. */
@Composable
internal fun WallpaperContent(
    media: WallpaperMedia?, themeImage: Boolean = false, moving: Boolean = false, content: @Composable () -> Unit,
) {
    val base = DshThemeTokens.surfaces
    val dark = DshThemeTokens.isDark
    val pack = DshThemeTokens.style.pack
    val guarded = media?.guard == true
    val artwork = media != null || themeImage
    val surfaces = remember(base, artwork, dark, guarded, moving, pack) {
        if (!artwork) base else base.forWallpaper(dark, guarded = guarded, pack = pack, moving = moving)
    }
    val scheme = MaterialTheme.colorScheme
    val colors = DshThemeTokens.colors
    val ink = remember(scheme, colors, guarded, dark) {
        if (!guarded) scheme to colors else {
            val bound = wallpaperTextBound(scheme.onSurfaceVariant.luminance().toDouble(), dark)
            fun readable(color: Color) = wallpaperInk(color, dark, bound)
            scheme.copy(
                onSurface = readable(scheme.onSurface),
                onBackground = readable(scheme.onBackground),
                onSurfaceVariant = readable(scheme.onSurfaceVariant),
            ) to colors.copy(textTertiary = readable(colors.textTertiary))
        }
    }
    CompositionLocalProvider(
        LocalDshSurfaces provides surfaces, LocalDshColors provides ink.second,
        LocalContentColor provides if (guarded) ink.first.onSurface else LocalContentColor.current,
    ) {
        MaterialTheme(colorScheme = ink.first, content = content)
    }
}

private const val MAX_WALLPAPER_VEIL = 0.8f

internal fun wallpaperVeilAlpha(dark: Boolean, tone: Float, guard: Boolean, livePlay: Boolean): Float {
    val clamped = tone.coerceIn(0f, 1f)
    if (!guard) return clamped
    if (livePlay) return minOf(clamped, MAX_WALLPAPER_VEIL)
    val floor = if (dark) 0.54f else 0.58f
    return maxOf(floor, MAX_WALLPAPER_VEIL * clamped)
}

internal fun WallpaperMedia.motionEnabled(reducedMotion: Boolean, lightweight: Boolean): Boolean =
    (video || animated) && play && !reducedMotion && !lightweight

@Composable
private fun wallpaperResumed(): Boolean {
    var resumed by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        resumed = true
        onPauseOrDispose { resumed = false }
    }
    return resumed
}

@Composable
internal fun WallpaperSurface(
    item: WallpaperMedia, reducedMotion: Boolean, lightweight: Boolean, muted: Boolean = false,
    onReady: () -> Unit = {}, onEnd: () -> Unit = {},
    cache: WallpaperBackdropState? = null, previewOnly: Boolean = false, playAllowed: Boolean = true,
    onFailure: () -> Unit,
) {
    val page = MaterialTheme.colorScheme.surface
    val base = if (!item.launch) page else when (item.backdrop) {
        "white" -> Color.White
        "black" -> Color.Black
        "edge" -> item.edge?.let { Color(it) } ?: page
        else -> page
    }
    // Static files also default to play=true. They have no playback lifecycle to observe.
    val motion = item.motionEnabled(reducedMotion, lightweight)
    val livePlay = motion && !previewOnly && playAllowed && wallpaperResumed()
    val blurRadius = if (item.launch || lightweight || Build.VERSION.SDK_INT < 31) 0.dp else (24 * item.blur).dp
    val blur = if (blurRadius > 0.dp) Modifier.blur(blurRadius) else Modifier
    Box(Modifier.fillMaxSize().clipToBounds().background(base)) {
        Box(Modifier.fillMaxSize().then(blur).graphicsLayer {
            val frame = item.frame(size.width, size.height)
            scaleX = frame.scaleX
            scaleY = frame.scaleY
            translationX = frame.x
            translationY = frame.y
        }) {
            // Keep the uncached still or video poster attached across a Home gesture.
            // A switch to still-only mode after a player failure must still retry the poster.
            key(item.file, item.poster, motion) {
                // Only stills are reusable. GIF drawables belong to one playback lifecycle.
                val still = remember(item, cache, livePlay) {
                    if (livePlay && item.animated) null else cache?.previewFrame ?: cache?.lastFrame?.get()
                }
                if (still != null) Image(still, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
                else WallpaperPicture(item, livePlay, onReady, onEnd, onFailure) { decoded ->
                    if (cache?.media === item && !(livePlay && item.animated)) {
                        if (previewOnly) cache.previewFrame = decoded else cache.lastFrame = WeakReference(decoded)
                    }
                }
                if (item.video && livePlay) {
                    val volume = when {
                        muted || !item.audio -> 0f
                        item.launch -> if (item.sound) 1f else 0f
                        else -> item.volume
                    }
                    WallpaperVideo(item, volume, onReady, onEnd, onFailure)
                }
            }
        }
        if (!item.launch) {
            val dark = DshThemeTokens.isDark
            val tone = if (dark) item.dim else item.lighten
            val alpha = wallpaperVeilAlpha(dark, tone, item.guard, livePlay || (previewOnly && motion))
            // A disabled animation or video displays a still frame. Protect that frame
            // just like a photo instead of permanently covering it with the loading tint.
            val spatial = item.guard && !motion
            if (spatial) {
                // Match WallpaperLook.forAccent. Pack fallbacks can be opaque charcoal:
                // their alpha is NOT the amount of white laid over the entire photo.
                val accent = DshThemeTokens.surfaces.accent
                val surfaces = remember(accent, dark) {
                    if (dark) DshSurfaces.dark(accent) else DshSurfaces.light(accent)
                }
                val density = LocalDensity.current
                // In the scaled editor use the final window's sampling grid. Insets are
                // already in physical pixels. This keeps the crop and guard identical.
                val scale = if (previewOnly) density.density / LocalView.current.resources.displayMetrics.density else 1f
                val viewport = if (previewOnly) LocalWindowInfo.current.containerSize else {
                    var measured by remember { mutableStateOf(IntSize.Zero) }
                    Box(Modifier.fillMaxSize().onSizeChanged { measured = it })
                    measured
                }
                val insets = WindowInsets.systemBars.union(WindowInsets.displayCutout)
                val topPx = insets.getTop(density)
                val bottomPx = insets.getBottom(density)
                val cellPx = with(density) { (8.dp.toPx() / scale).roundToInt() }.coerceAtLeast(4)
                val secondaryLum = MaterialTheme.colorScheme.onSurfaceVariant.luminance().toDouble()
                val topArgb = surfaces.backdropTop.toArgbInt()
                val bottomArgb = surfaces.backdropBottom.toArgbInt()
                val lift = if (dark) maxOf(
                    surfaces.card.fill.alpha, surfaces.card.fallbackFill.alpha,
                    surfaces.pill.fill.alpha, surfaces.pill.fallbackFill.alpha,
                ) else 0f
                val samples by key(viewport, item.file, item.poster, item.zoom, item.alignX, item.alignY, cellPx, page) {
                    produceState<WallpaperSamples?>(null) {
                        if (viewport.width == 0 || viewport.height == 0) return@produceState
                        value = withContext(Dispatchers.Default) {
                            sampleWallpaper(viewport, item, cellPx, page.toArgbInt())
                        }
                    }
                }
                val blurSamples = with(density) { (blurRadius.toPx() * 2 / (cellPx * scale)).toInt() }
                val grid by key(samples, dark, accent) {
                    produceState<WallpaperGrid?>(null, blurSamples, topPx, bottomPx, secondaryLum) {
                        val source = samples ?: return@produceState
                        value = withContext(Dispatchers.Default) {
                            source.veil(dark, topPx, bottomPx, topArgb, bottomArgb, secondaryLum, lift, blurSamples)
                        }
                    }
                }
                // A tone drag only changes the minimum opacity, never the source pixels.
                val mask = remember(grid, tone) { grid?.mask(tone) }
                if (mask != null && cache != null) SideEffect {
                    if (cache.media === item) cache.lastMask = dark to mask
                }
                val visibleMask = mask ?: cache?.lastMask?.takeIf { it.first == dark }?.second
                if (visibleMask != null) {
                    Image(visibleMask, contentDescription = null, modifier = Modifier.fillMaxSize().testTag("wallpaper-guard-mask"),
                        contentScale = ContentScale.FillBounds)
                } else if (alpha > 0f) {
                    Box(Modifier.fillMaxSize().background(page.copy(alpha = alpha)))
                }
            } else if (alpha > 0f) {
                Box(Modifier.fillMaxSize().background(page.copy(alpha = alpha)))
            }
        }
    }
}

private fun Color.toArgbInt(): Int {
    val a = (alpha * 255f + 0.5f).toInt().coerceIn(0, 255)
    val r = (red * 255f + 0.5f).toInt().coerceIn(0, 255)
    val g = (green * 255f + 0.5f).toInt().coerceIn(0, 255)
    val b = (blue * 255f + 0.5f).toInt().coerceIn(0, 255)
    return (a shl 24) or (r shl 16) or (g shl 8) or b
}

internal const val WALLPAPER_CONTRAST: Double = 4.6
private const val WALLPAPER_DEEPEN: Double = 0.55

internal fun wallpaperVeilBound(secondaryLum: Double, dark: Boolean, contrast: Double = WALLPAPER_CONTRAST): Double =
    (if (dark) (secondaryLum + 0.05) / contrast - 0.05 else contrast * (secondaryLum + 0.05) - 0.05).coerceIn(0.0, 1.0)

// Faint theme captions can demand an impossible backdrop. Keep detail in both
// light and dark photos and adjust only the text that needs the extra contrast.
internal fun wallpaperTextBound(secondaryLum: Double, dark: Boolean): Double {
    val bound = wallpaperVeilBound(secondaryLum, dark)
    return if (dark) maxOf(0.11, bound) else minOf(0.46, bound)
}

internal fun wallpaperInk(color: Color, dark: Boolean, bound: Double): Color {
    fun fits(argb: Int): Boolean {
        val ratio = (relativeLuminanceArgb(argb) + 0.05) / (bound + 0.05)
        return if (dark) ratio >= WALLPAPER_CONTRAST else ratio <= 1.0 / WALLPAPER_CONTRAST
    }
    val initial = color.toArgbInt()
    // Theme packs may supply translucent text. Checking RGB alone and then
    // restoring its old alpha can leave even a white caption invisible.
    if (fits(initial)) return color.copy(alpha = 1f)
    val ink = Oklch.fromArgb(initial)
    var lo = ink.l
    var hi = if (dark) 1.0 else 0.0
    repeat(14) {
        val mid = (lo + hi) / 2
        if (fits(ink.copy(l = mid).toArgb())) hi = mid else lo = mid
    }
    return Color(ink.copy(l = hi).toArgb())
}

internal fun wallpaperVeilColors(dark: Boolean, backdropTopArgb: Int, backdropBottomArgb: Int): Pair<Int, Int> {
    if (!dark) return backdropTopArgb to backdropBottomArgb
    fun deepen(argb: Int): Int {
        val r = (((argb ushr 16) and 0xff) * (1 - WALLPAPER_DEEPEN) + 0.5).toInt()
        val g = (((argb ushr 8) and 0xff) * (1 - WALLPAPER_DEEPEN) + 0.5).toInt()
        val b = ((argb and 0xff) * (1 - WALLPAPER_DEEPEN) + 0.5).toInt()
        return (0xff shl 24) or (r shl 16) or (g shl 8) or b
    }
    return deepen(backdropTopArgb) to deepen(backdropBottomArgb)
}

private fun wallpaperSrgbLinear(v: Double): Double =
    if (v <= 0.04045) v / 12.92 else Math.pow((v + 0.055) / 1.055, 2.4)

private fun wallpaperRelLuminance(r: Double, g: Double, b: Double): Double =
    0.2126 * wallpaperSrgbLinear(r) + 0.7152 * wallpaperSrgbLinear(g) + 0.0722 * wallpaperSrgbLinear(b)

private fun wallpaperLiftedLuminance(argb: Int, lift: Double): Double {
    val r = ((argb ushr 16) and 0xff) / 255.0
    val g = ((argb ushr 8) and 0xff) / 255.0
    val b = (argb and 0xff) / 255.0
    fun up(c: Double) = c + (1 - c) * lift
    return wallpaperRelLuminance(up(r), up(g), up(b))
}

/**
 * Faithful port of Flutter's `veilAlpha` (`app/lib/wallpaper/wallpaper_render.dart`):
 * per-channel worst pixel per cell, least veil alpha bringing luminance within [bound] (or [edgeBound]
 * in top/bottom bar rows), spread then smoothed with two box blurs, floored by [user].
 */
internal fun wallpaperVeilAlphaGrid(
    pixels: IntArray,
    width: Int,
    height: Int,
    cellPx: Int,
    dark: Boolean,
    bound: Double,
    edgeBound: Double,
    topPx: Int,
    bottomPx: Int,
    veilTopArgb: Int,
    veilBottomArgb: Int,
    user: Double,
    lift: Double = 0.0,
    // Keep a one-cell margin for the stretched mask, then feather over 32dp.
    // A small highlight should not dim a whole neighbouring paragraph.
    spread: Int = 4,
): FloatArray {
    val cols = (width + cellPx - 1) / cellPx
    val rows = (height + cellPx - 1) / cellPx
    val n = cols * rows
    val start = if (dark) 0 else 255
    val wr = IntArray(n) { start }
    val wg = IntArray(n) { start }
    val wb = IntArray(n) { start }
    for (y in 0 until height) {
        val base = (y / cellPx) * cols
        var i = y * width
        for (cx in 0 until cols) {
            val c = base + cx
            var mr = wr[c]
            var mg = wg[c]
            var mb = wb[c]
            val endX = minOf(width, (cx + 1) * cellPx)
            var x = cx * cellPx
            while (x < endX) {
                val p = pixels[i++]
                val pr = (p ushr 16) and 0xff
                val pg = (p ushr 8) and 0xff
                val pb = p and 0xff
                if (dark) {
                    if (pr > mr) mr = pr
                    if (pg > mg) mg = pg
                    if (pb > mb) mb = pb
                } else {
                    if (pr < mr) mr = pr
                    if (pg < mg) mg = pg
                    if (pb < mb) mb = pb
                }
                x++
            }
            wr[c] = mr
            wg[c] = mg
            wb[c] = mb
        }
    }

    val vrT = ((veilTopArgb ushr 16) and 0xff) / 255.0
    val vgT = ((veilTopArgb ushr 8) and 0xff) / 255.0
    val vbT = (veilTopArgb and 0xff) / 255.0
    val vrB = ((veilBottomArgb ushr 16) and 0xff) / 255.0
    val vgB = ((veilBottomArgb ushr 8) and 0xff) / 255.0
    val vbB = (veilBottomArgb and 0xff) / 255.0

    var need = DoubleArray(n)
    for (row in 0 until rows) {
        val y0 = row * cellPx
        val y1 = minOf(height, (row + 1) * cellPx)
        val edge = y0 < topPx || y1 > height - bottomPx
        val limit = if (edge) edgeBound else bound
        val frac0 = y0.toDouble() / height
        val frac1 = y1.toDouble() / height
        val vrA = vrT + (vrB - vrT) * frac0
        val vrEnd = vrT + (vrB - vrT) * frac1
        val vgA = vgT + (vgB - vgT) * frac0
        val vgEnd = vgT + (vgB - vgT) * frac1
        val vbA = vbT + (vbB - vbT) * frac0
        val vbEnd = vbT + (vbB - vbT) * frac1
        val vr = if (dark) maxOf(vrA, vrEnd) else minOf(vrA, vrEnd)
        val vg = if (dark) maxOf(vgA, vgEnd) else minOf(vgA, vgEnd)
        val vb = if (dark) maxOf(vbA, vbEnd) else minOf(vbA, vbEnd)
        for (cx in 0 until cols) {
            val c = row * cols + cx
            need[c] = wallpaperCellNeed(wr[c] / 255.0, wg[c] / 255.0, wb[c] / 255.0, vr, vg, vb, limit, dark, lift)
        }
    }

    need = wallpaperSpreadMax(need, cols, rows, spread + 1)
    val first = spread / 2
    need = wallpaperBoxBlur(need, cols, rows, first)
    need = wallpaperBoxBlur(need, cols, rows, spread - first)
    return FloatArray(n) { i -> maxOf(need[i], user).toFloat().coerceIn(0f, MAX_WALLPAPER_VEIL) }
}

internal fun wallpaperVeilMaskArgb(topArgb: Int, bottomArgb: Int, alphas: FloatArray, cols: Int, rows: Int): IntArray {
    val r0 = (topArgb ushr 16) and 0xff
    val g0 = (topArgb ushr 8) and 0xff
    val b0 = topArgb and 0xff
    val r1 = (bottomArgb ushr 16) and 0xff
    val g1 = (bottomArgb ushr 8) and 0xff
    val b1 = bottomArgb and 0xff
    val out = IntArray(cols * rows)
    for (y in 0 until rows) {
        val t = (y + 0.5f) / rows
        val r = (r0 + (r1 - r0) * t + 0.5f).toInt()
        val g = (g0 + (g1 - g0) * t + 0.5f).toInt()
        val b = (b0 + (b1 - b0) * t + 0.5f).toInt()
        for (x in 0 until cols) {
            val i = y * cols + x
            val a = (alphas[i].coerceIn(0f, 1f) * 255f + 0.5f).toInt().coerceIn(0, 255)
            out[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
        }
    }
    return out
}

private fun wallpaperCellNeed(
    r: Double, g: Double, b: Double, vr: Double, vg: Double, vb: Double,
    limit: Double, dark: Boolean, lift: Double,
): Double {
    fun up(c: Double) = c + (1 - c) * lift
    fun ok(a: Double): Boolean {
        val l = wallpaperRelLuminance(up(r + (vr - r) * a), up(g + (vg - g) * a), up(b + (vb - b) * a))
        return if (dark) l <= limit else l >= limit
    }
    if (ok(0.0)) return 0.0
    if (!ok(1.0)) return 1.0
    var lo = 0.0
    var hi = 1.0
    repeat(18) {
        val mid = (lo + hi) / 2.0
        if (ok(mid)) hi = mid else lo = mid
    }
    return hi
}

private fun wallpaperSpreadMax(v: DoubleArray, cols: Int, rows: Int, radius: Int): DoubleArray {
    val across = DoubleArray(v.size)
    for (y in 0 until rows) {
        for (x in 0 until cols) {
            var m = 0.0
            for (dx in maxOf(0, x - radius)..minOf(cols - 1, x + radius)) m = maxOf(m, v[y * cols + dx])
            across[y * cols + x] = m
        }
    }
    val out = DoubleArray(v.size)
    for (y in 0 until rows) {
        for (x in 0 until cols) {
            var m = 0.0
            for (dy in maxOf(0, y - radius)..minOf(rows - 1, y + radius)) m = maxOf(m, across[dy * cols + x])
            out[y * cols + x] = m
        }
    }
    return out
}

private fun wallpaperBoxBlur(v: DoubleArray, cols: Int, rows: Int, radius: Int): DoubleArray {
    if (radius <= 0) return v
    val across = DoubleArray(v.size)
    for (y in 0 until rows) {
        for (x in 0 until cols) {
            var sum = 0.0
            val lo = maxOf(0, x - radius)
            val hi = minOf(cols - 1, x + radius)
            for (dx in lo..hi) sum += v[y * cols + dx]
            across[y * cols + x] = sum / (hi - lo + 1)
        }
    }
    val out = DoubleArray(v.size)
    for (y in 0 until rows) {
        for (x in 0 until cols) {
            var sum = 0.0
            val lo = maxOf(0, y - radius)
            val hi = minOf(rows - 1, y + radius)
            for (dy in lo..hi) sum += across[dy * cols + x]
            out[y * cols + x] = sum / (hi - lo + 1)
        }
    }
    return out
}

private class WallpaperGrid(
    val top: Int, val bottom: Int, val alphas: FloatArray, val cols: Int, val rows: Int,
) {
    fun mask(tone: Float): ImageBitmap {
        val floor = tone.coerceIn(0f, 1f) * MAX_WALLPAPER_VEIL
        val levels = if (floor == 0f) alphas else FloatArray(alphas.size) { maxOf(alphas[it], floor) }
        val pixels = wallpaperVeilMaskArgb(top, bottom, levels, cols, rows)
        return Bitmap.createBitmap(pixels, cols, rows, Bitmap.Config.ARGB_8888).asImageBitmap()
    }
}

/** Approximate the displayed blur on the small, opaque crop before taking cell
 * maxima. Otherwise a few sharp white pixels can darken an already soft image.
 * Keep the original samples so dragging the blur slider never reopens the file. */
internal fun wallpaperVisiblePixels(pixels: IntArray, width: Int, height: Int, radius: Int): IntArray {
    if (radius <= 0) return pixels
    val out = IntArray(pixels.size) { 0xff000000.toInt() }
    for (shift in intArrayOf(16, 8, 0)) {
        val channel = DoubleArray(pixels.size) { ((pixels[it] ushr shift) and 0xff).toDouble() }
        val softened = wallpaperBoxBlur(channel, width, height, radius)
        for (i in out.indices) out[i] = out[i] or ((softened[i] + .5).toInt() shl shift)
    }
    return out
}

private class WallpaperSamples(
    val pixels: IntArray, val width: Int, val height: Int, val viewHeight: Int,
) {
    fun veil(
        dark: Boolean, topPx: Int, bottomPx: Int, topArgb: Int, bottomArgb: Int,
        secondaryLum: Double, lift: Float, blurSamples: Int,
    ): WallpaperGrid {
        val bound = wallpaperTextBound(secondaryLum, dark)
        val topLum = wallpaperLiftedLuminance(topArgb, lift.toDouble())
        val bottomLum = wallpaperLiftedLuminance(bottomArgb, lift.toDouble())
        val pageLum = if (dark) maxOf(topLum, bottomLum) else minOf(topLum, bottomLum)
        val edgeBound = (bound + pageLum) / 2.0
        val veilColors = wallpaperVeilColors(dark, topArgb, bottomArgb)
        val alphas = wallpaperVeilAlphaGrid(
            wallpaperVisiblePixels(pixels, width, height, blurSamples), width, height, 2, dark, bound, edgeBound,
            (topPx.toFloat() * height / viewHeight).toInt(),
            (bottomPx.toFloat() * height / viewHeight).toInt(),
            veilColors.first, veilColors.second, 0.0, lift.toDouble(),
        )
        return WallpaperGrid(veilColors.first, veilColors.second, alphas, width / 2, height / 2)
    }
}

private fun sampleWallpaper(
    viewport: IntSize, item: WallpaperMedia, cellPx: Int, baseArgb: Int,
): WallpaperSamples? = runCatching {
    val file = item.poster ?: item.file
    val viewW = viewport.width
    val viewH = viewport.height
    val cols = (viewW + cellPx - 1) / cellPx
    val rows = (viewH + cellPx - 1) / cellPx
    val w2 = (cols * 2).coerceAtLeast(2)
    val h2 = (rows * 2).coerceAtLeast(2)
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    val orientation = if (bounds.outMimeType == "image/jpeg") runCatching {
        ExifInterface(file.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)
    }.getOrDefault(1) else 1
    val opts = BitmapFactory.Options().apply {
        inSampleSize = maxOf(1, minOf(item.width / (w2 * 2), item.height / (h2 * 2)))
    }
    val src = BitmapFactory.decodeFile(file.path, opts) ?: return null
    val scaled = Bitmap.createBitmap(w2, h2, Bitmap.Config.ARGB_8888)
    try {
        // Sample the exact crop drawn by graphicsLayer, including zoom and pan.
        val frame = item.frame(viewW.toFloat(), viewH.toFloat())
        val x = (0.5f + frame.x / viewW) * w2
        val y = (0.5f + frame.y / viewH) * h2
        val dx = frame.scaleX * w2 / 2
        val dy = frame.scaleY * h2 / 2
        // Coil applies EXIF before displaying the source. BitmapFactory does not.
        Canvas(scaled).apply {
            drawColor(baseArgb)
            translate(x, y)
            scale(dx, dy)
            when (orientation) {
                ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> scale(-1f, 1f)
                ExifInterface.ORIENTATION_ROTATE_180 -> rotate(180f)
                ExifInterface.ORIENTATION_FLIP_VERTICAL -> scale(1f, -1f)
                ExifInterface.ORIENTATION_TRANSPOSE -> { rotate(90f); scale(1f, -1f) }
                ExifInterface.ORIENTATION_ROTATE_90 -> rotate(90f)
                ExifInterface.ORIENTATION_TRANSVERSE -> { rotate(90f); scale(-1f, 1f) }
                ExifInterface.ORIENTATION_ROTATE_270 -> rotate(-90f)
            }
            drawBitmap(src, null, RectF(-1f, -1f, 1f, 1f), Paint(Paint.FILTER_BITMAP_FLAG))
        }
        val px = IntArray(w2 * h2)
        scaled.getPixels(px, 0, w2, 0, 0, w2, h2)
        WallpaperSamples(px, w2, h2, viewH)
    } finally {
        scaled.recycle()
        src.recycle()
    }
}.getOrNull()

@Composable
private fun WallpaperPicture(
    item: WallpaperMedia, play: Boolean, onReady: () -> Unit, onEnd: () -> Unit, onFailure: () -> Unit,
    onStill: (Painter) -> Unit,
) {
    if (item.animated && !play) {
        // Coil's GIF request starts animating as soon as it becomes visible. Decode one sampled frame instead.
        val still by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, item.file) {
            value = withContext(Dispatchers.IO) {
                val opts = BitmapFactory.Options().apply { inSampleSize = 1 }
                while (maxOf(item.width, item.height) / opts.inSampleSize > 1920) opts.inSampleSize *= 2
                BitmapFactory.decodeFile(item.file.path, opts)?.asImageBitmap()
            }
            value?.let { onStill(BitmapPainter(it)) }
            if (value == null) onFailure() else onReady()
        }
        still?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds) }
        return
    }
    val context = LocalContext.current
    val finish by rememberUpdatedState(onEnd)
    val request = remember(context, item.file) {
        ImageRequest.Builder(context).data(item.poster ?: item.file)
            .size(1920, 1920).scale(Scale.FIT)
            .memoryCachePolicy(CachePolicy.DISABLED).diskCachePolicy(CachePolicy.DISABLED)
            .networkCachePolicy(CachePolicy.DISABLED)
            .apply { if (item.animated && item.launch) repeatCount(0).onAnimationEnd { finish() } }
            .build()
    }
    AsyncImage(request, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds,
        onSuccess = {
            if (!item.animated) onStill(it.painter)
            if (!item.video || !play) onReady()
        },
        onError = { if (!item.video || !play) onFailure() })
}

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
private fun WallpaperVideo(
    item: WallpaperMedia, volume: Float, onReady: () -> Unit, onEnd: () -> Unit, onFailure: () -> Unit,
) {
    val context = LocalContext.current
    val texture = remember(context) { TextureView(context) }
    var rendered by remember { mutableStateOf(false) }
    AndroidView(factory = { texture }, modifier = Modifier.fillMaxSize().graphicsLayer { alpha = if (rendered) 1f else 0f })
    val ready by rememberUpdatedState(onReady)
    val finish by rememberUpdatedState(onEnd)
    val failed by rememberUpdatedState(onFailure)
    LifecycleResumeEffect(texture, item.file, volume) {
        var live = true
        rendered = false
        val audio = context.getSystemService(AudioManager::class.java)
        val player = runCatching { ExoPlayer.Builder(context).build() }.getOrNull()
        val ringer = object : BroadcastReceiver() {
            fun update() {
                player?.volume = if (audio?.ringerMode == AudioManager.RINGER_MODE_NORMAL) volume else 0f
            }
            override fun onReceive(context: Context?, intent: Intent?) { if (live) update() }
        }
        try {
            checkNotNull(player)
            ringer.update()
            if (volume > 0f) {
                val filter = IntentFilter(AudioManager.RINGER_MODE_CHANGED_ACTION)
                if (Build.VERSION.SDK_INT >= 33) context.registerReceiver(ringer, filter, Context.RECEIVER_NOT_EXPORTED)
                else context.registerReceiver(ringer, filter)
            }
            player.repeatMode = if (item.launch) Player.REPEAT_MODE_OFF else Player.REPEAT_MODE_ONE
            player.addListener(object : Player.Listener {
                override fun onRenderedFirstFrame() {
                    if (live) { rendered = true; ready() }
                }
                override fun onPlaybackStateChanged(state: Int) {
                    if (live && state == Player.STATE_ENDED) finish()
                }
                override fun onPlayerError(error: PlaybackException) { if (live) failed() }
            })
            player.setVideoTextureView(texture)
            // No network-capable data source, playlists, or remote media URI.
            val source = ProgressiveMediaSource.Factory(FileDataSource.Factory())
                .createMediaSource(MediaItem.fromUri(Uri.fromFile(item.file)))
            player.setMediaSource(source)
            player.prepare()
            player.playWhenReady = true
        } catch (_: Exception) { failed() }
        onPauseOrDispose {
            live = false
            if (volume > 0f) runCatching { context.unregisterReceiver(ringer) }
            player?.release()
        }
    }
}

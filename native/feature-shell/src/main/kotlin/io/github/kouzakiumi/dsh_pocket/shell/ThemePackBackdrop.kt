package io.github.kouzakiumi.dsh_pocket.shell

import android.animation.ValueAnimator
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Paint
import android.graphics.Path
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import coil3.compose.rememberAsyncImagePainter
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.size.Scale
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.settings.WallpaperBackdrop
import io.github.kouzakiumi.dsh_pocket.settings.WallpaperBackdropState
import io.github.kouzakiumi.dsh_pocket.settings.pageWallpaperState
import java.io.File
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun hasThemeBackdrop(): Boolean {
    val pack = DshThemeTokens.style.pack ?: return false
    val spec = pack.surfaces
    return spec.pattern != ThemeBackdropPattern.none && spec.patternOpacity > 0 ||
        pack.folderPath != null && spec.backdropOpacity > 0 &&
            isSafeThemeAssetName(spec.backdropImage, THEME_IMAGE_EXTENSIONS)
}

@Composable
internal fun ChatPageBackdrop(
    reducedMotion: Boolean,
    lightweight: Boolean,
    wallpaper: WallpaperBackdropState? = pageWallpaperState(),
    previewOnly: Boolean = false,
    covered: Boolean = false,
    content: @Composable (Boolean) -> Unit,
) {
    val shared = LocalDshBackdropOverlay.current.takeUnless { previewOnly }
    val artwork: (@Composable () -> Unit)? = if (!hasThemeBackdrop()) null else shared ?: {
        Box(Modifier.fillMaxSize().dshBackdrop()) {
            ThemePackBackdrop(reducedMotion = reducedMotion || previewOnly, lightweight = lightweight)
        }
    }
    WallpaperBackdrop(reducedMotion, lightweight, wallpaper, artwork, previewOnly, covered, content)
}

/** The wallpaper wins before this is composed. Paint between the gradient/glow and the
 * page content, using exactly the same ordering, spacing and asset revision in the editor. */
@Composable
internal fun ThemePackBackdrop(
    modifier: Modifier = Modifier, reducedMotion: Boolean = false, lightweight: Boolean = false,
) {
    val pack = DshThemeTokens.style.pack ?: return
    val spec = pack.surfaces
    val ink = MaterialTheme.colorScheme.onSurface
    val dark = DshThemeTokens.isDark
    val patternInk = (if (dark) pack.palette.dark else pack.palette.light).patternInk?.let { Color(it) } ?: ink
    val folder = pack.folderPath
    val image = spec.backdropImage
    Box(modifier.fillMaxSize().clipToBounds()) {
        if (folder != null && image != null && spec.backdropOpacity > 0 && isSafeThemeAssetName(image, THEME_IMAGE_EXTENSIONS)) {
            key(folder, image, pack.assetRevision) {
                val file = remember { File(folder, image) }
                val motion = spec.backdropAnimate && !lightweight && !reducedMotion &&
                    !image.endsWith(".png", true) && ValueAnimator.areAnimatorsEnabled()
                val animated = if (motion) backdropAnimation(file) else false
                if (animated != null) {
                    val play = animated && backdropResumed(file)
                    key(play, lightweight) { PackPicture(file, spec, play, lightweight) }
                }
            }
        }
        if (spec.pattern != ThemeBackdropPattern.none && spec.patternOpacity > 0) {
            val density = LocalDensity.current.density
            val pitch = themePatternPeriod(spec.pattern, spec.patternScale, density)
            val grain = spec.pattern == ThemeBackdropPattern.grain
            val tile = remember(spec.pattern, if (grain) 1 else pitch, density) {
                patternTile(spec.pattern, pitch, density)
            }
            val brush = remember(tile) { ShaderBrush(ImageShader(tile, TileMode.Repeated, TileMode.Repeated)) }
            val tint = patternInk.copy(alpha = patternInk.alpha * spec.patternOpacity.toFloat())
            Canvas(Modifier.fillMaxSize()) {
                val step = if (grain) pitch.toFloat() else 1f
                scale(step, step, Offset.Zero) {
                    drawRect(brush, size = size / step, colorFilter = ColorFilter.tint(tint))
                }
            }
        }
    }
}

private fun requireBackdropFile(file: File) {
    require(file.canonicalFile == file && file.isFile && file.length() in 1..8L * 1024 * 1024)
}

/** A WebP can be a still. Don't swap its decoder or remove it from the window snapshot on pause. */
@Composable
private fun backdropAnimation(file: File): Boolean? {
    if (!file.name.endsWith(".webp", true)) return file.name.endsWith(".gif", true)
    val animated by produceState<Boolean?>(null, file) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                requireBackdropFile(file)
                inspectThemeArtwork(file.inputStream(), complete = false).animated
            }.getOrDefault(false)
        }
    }
    return animated
}

@Composable
private fun backdropResumed(file: File): Boolean {
    var resumed by remember(file) { mutableStateOf(false) }
    LifecycleResumeEffect(file) {
        resumed = true
        onPauseOrDispose { resumed = false }
    }
    return resumed
}

@Composable
private fun PackPicture(file: File, spec: ThemeSurfaceSpec, play: Boolean, lightweight: Boolean) {
    val context = LocalContext.current
    val maxSide = if (lightweight) 1024 else 2048
    val input by produceState<Pair<File, Bitmap?>?>(null, file, play, maxSide) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                requireBackdropFile(file)
                val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.path, options)
                require(options.outWidth in 1..4096 && options.outHeight in 1..4096 &&
                    options.outWidth * options.outHeight <= 4 * 1024 * 1024)
                if (play) file to null else {
                    options.inJustDecodeBounds = false
                    options.inSampleSize = 1
                    while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize > maxSide) options.inSampleSize *= 2
                    file to checkNotNull(BitmapFactory.decodeFile(file.path, options))
                }
            }.getOrNull()
        }
    }
    val acquired = input ?: return
    val bitmap = acquired.second
    val painter = if (bitmap != null) remember(bitmap) { BitmapPainter(bitmap.asImageBitmap()) }
    else {
        val request = remember(context, acquired, maxSide) {
            ImageRequest.Builder(context).data(acquired.first).size(maxSide, maxSide)
                .scale(Scale.FIT).allowHardware(false).memoryCachePolicy(CachePolicy.DISABLED)
                .diskCachePolicy(CachePolicy.DISABLED).networkCachePolicy(CachePolicy.DISABLED).build()
        }
        rememberAsyncImagePainter(request)
    }
    val alpha = spec.backdropOpacity.toFloat()
    val modifier = Modifier.fillMaxSize().then(if (lightweight || spec.backdropBlur <= 0) Modifier
        else Modifier.blur(spec.backdropBlur.dp))
    if (!spec.backdropRepeat) {
        Image(painter, null, modifier, contentScale = ContentScale.Crop, alpha = alpha, alignment = when (spec.backdropAlign) {
            ThemeBackdropAlign.top -> Alignment.TopCenter
            ThemeBackdropAlign.bottom -> Alignment.BottomCenter
            ThemeBackdropAlign.center -> Alignment.Center
        })
    } else {
        // One source pixel is one dp. A repeated shader avoids an unbounded draw loop for tiny tiles.
        Box(modifier.drawWithCache {
            val source = painter.intrinsicSize
            if (!source.isSpecified || source.width < 1f || source.height < 1f) onDrawBehind {}
            else {
                val tile = bitmap?.asImageBitmap() ?: ImageBitmap(source.width.roundToInt().coerceIn(1, 2048),
                    source.height.roundToInt().coerceIn(1, 2048))
                val canvas = if (bitmap == null) androidx.compose.ui.graphics.Canvas(tile) else null
                val scope = CanvasDrawScope()
                val brush = ShaderBrush(ImageShader(tile, TileMode.Repeated, TileMode.Repeated))
                onDrawBehind {
                    if (canvas != null) scope.draw(this, layoutDirection, canvas, Size(tile.width.toFloat(), tile.height.toFloat())) {
                        drawRect(Color.Transparent, blendMode = BlendMode.Clear)
                        with(painter) { draw(size) }
                    }
                    scale(density, density, Offset.Zero) { drawRect(brush, size = size / density, alpha = alpha) }
                }
            }
        })
    }
}

internal fun themePatternPeriod(kind: ThemeBackdropPattern, scale: Double, density: Float): Int {
    val base = when (kind) {
        ThemeBackdropPattern.lines -> 28.0
        ThemeBackdropPattern.diagonal -> 16.0
        ThemeBackdropPattern.grain -> .5
        ThemeBackdropPattern.waves -> 32.0
        else -> 24.0
    }
    return (base * scale * density).roundToInt().coerceIn(1, 1024)
}

internal fun patternTile(kind: ThemeBackdropPattern, period: Int, density: Float): ImageBitmap {
    if (kind == ThemeBackdropPattern.grain) {
        var x = 0x2545F491
        val pixels = IntArray(128 * 128) {
            x = x xor (x shl 13)
            x = x xor (x ushr 17)
            x = x xor (x shl 5)
            (x shl 24) or 0x00ffffff
        }
        return Bitmap.createBitmap(pixels, 128, 128, Bitmap.Config.ARGB_8888).asImageBitmap()
    }
    val p = period.toFloat()
    val width = if (kind == ThemeBackdropPattern.lines) 8 else period
    val tile = Bitmap.createBitmap(width, period, Bitmap.Config.ARGB_8888)
    val canvas = AndroidCanvas(tile)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE }
    val hair = (.5f * density).roundToInt().coerceAtLeast(1).toFloat()
    val c = p / 2
    when (kind) {
        ThemeBackdropPattern.dots -> canvas.drawCircle(c, c, density, paint)
        ThemeBackdropPattern.grid -> {
            canvas.drawRect(0f, 0f, p, hair, paint)
            canvas.drawRect(0f, 0f, hair, p, paint)
        }
        ThemeBackdropPattern.lines -> canvas.drawRect(0f, p - hair, width.toFloat(), p, paint)
        ThemeBackdropPattern.diagonal -> {
            paint.strokeWidth = maxOf(1f, .75f * density)
            for (k in 0..2) canvas.drawLine(k * p + hair, -hair, -hair, k * p + hair, paint)
        }
        ThemeBackdropPattern.cross -> {
            val arm = minOf(p * .28f, maxOf(2f, 2.5f * density))
            canvas.drawRect(c - arm, c - hair/2, c + arm, c + hair/2, paint)
            canvas.drawRect(c - hair/2, c - arm, c + hair/2, c + arm, paint)
        }
        ThemeBackdropPattern.waves -> {
            val wave = Path().apply {
                moveTo(0f, c)
                for (i in 1..24) lineTo(i * p / 24f, c + .16f * p * sin(i * PI / 12).toFloat())
            }
            paint.style = Paint.Style.STROKE
            paint.strokeCap = Paint.Cap.ROUND
            paint.strokeWidth = maxOf(1f, .85f * density)
            canvas.drawPath(wave, paint)
        }
        ThemeBackdropPattern.grain, ThemeBackdropPattern.none -> Unit
    }
    return tile.asImageBitmap()
}

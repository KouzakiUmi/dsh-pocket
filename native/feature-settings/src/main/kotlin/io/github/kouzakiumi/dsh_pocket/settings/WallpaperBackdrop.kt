package io.github.kouzakiumi.dsh_pocket.settings

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.BitmapFactory
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.view.TextureView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.withContext

@Composable
fun WallpaperBackdrop(
    reducedMotion: Boolean = false,
    lightweight: Boolean = false,
    content: @Composable (Boolean) -> Unit,
) {
    val context = LocalContext.current
    val files = remember(context) { WallpaperFiles(context, MediaSlot.Wallpaper) }
    var media by remember(files) { mutableStateOf<WallpaperMedia?>(null) }
    LaunchedEffect(files) {
        suspend fun refresh() {
            media = withContext(Dispatchers.IO) { runCatching { files.load()?.takeIf { it.on } }.getOrNull() }
        }
        files.prefs.changes(setOf(files.slot.key)).onStart { refresh() }
            .catch { media = null }.collect { refresh() }
    }
    Box(Modifier.fillMaxSize()) {
        media?.let { item ->
            WallpaperSurface(item, reducedMotion || launchVisible, lightweight, onFailure = {
                if (media === item) media = if (item.video && item.play) item.copy(play = false) else null
            })
        }
        content(media != null)
    }
}

internal fun wallpaperVeilAlpha(dark: Boolean, tone: Float, guard: Boolean, livePlay: Boolean): Float {
    val clamped = tone.coerceIn(0f, 1f)
    if (!guard || livePlay) return clamped
    val floor = if (dark) 0.54f else 0.58f
    return floor + (1f - floor) * clamped
}

@Composable
internal fun WallpaperSurface(
    item: WallpaperMedia, reducedMotion: Boolean, lightweight: Boolean, muted: Boolean = false,
    onReady: () -> Unit = {}, onEnd: () -> Unit = {}, onFailure: () -> Unit,
) {
    val page = MaterialTheme.colorScheme.surface
    val base = if (!item.launch) page else when (item.backdrop) {
        "white" -> Color.White
        "black" -> Color.Black
        "edge" -> item.edge?.let { Color(it) } ?: page
        else -> page
    }
    var resumed by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        resumed = true
        onPauseOrDispose { resumed = false }
    }
    val play = resumed && item.play && !reducedMotion && !lightweight
    val livePlay = (item.video || item.animated) && play
    val blur = if (item.launch || lightweight || item.blur <= 0f) Modifier else Modifier.blur((24 * item.blur).dp)
    Box(Modifier.fillMaxSize().clipToBounds().background(base)) {
        Box(Modifier.fillMaxSize().then(blur).graphicsLayer {
            val frame = item.frame(size.width, size.height)
            scaleX = frame.scaleX
            scaleY = frame.scaleY
            translationX = frame.x
            translationY = frame.y
        }) {
            key(item.file, play) {
                WallpaperPicture(item, play, onReady, onEnd, onFailure)
                if (item.video && play) {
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
            val dark = page.luminance() < .5f
            val tone = if (dark) item.dim else item.lighten
            val alpha = wallpaperVeilAlpha(dark, tone, item.guard, livePlay)
            if (alpha > 0f) Box(Modifier.fillMaxSize().background(page.copy(alpha = alpha)))
        }
    }
}

@Composable
private fun WallpaperPicture(
    item: WallpaperMedia, play: Boolean, onReady: () -> Unit, onEnd: () -> Unit, onFailure: () -> Unit,
) {
    if (item.animated && !play) {
        // Coil's GIF request starts animating as soon as it becomes visible. Decode one sampled frame instead.
        val still by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, item.file) {
            value = withContext(Dispatchers.IO) {
                val opts = BitmapFactory.Options().apply { inSampleSize = 1 }
                while (maxOf(item.width, item.height) / opts.inSampleSize > 1920) opts.inSampleSize *= 2
                BitmapFactory.decodeFile(item.file.path, opts)?.asImageBitmap()
            }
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
        onSuccess = { if (!item.video || !play) onReady() },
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

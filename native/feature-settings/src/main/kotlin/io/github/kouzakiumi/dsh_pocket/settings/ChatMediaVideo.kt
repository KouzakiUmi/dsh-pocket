package io.github.kouzakiumi.dsh_pocket.settings

import android.net.Uri
import android.view.TextureView
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.media3.common.*
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.FileDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import io.github.kouzakiumi.dsh_pocket.chat.ChatGlyph
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import java.io.File
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

private val mediaSpeeds = listOf(1f, 1.25f, 1.5f, 2f, .5f, .75f)
internal fun nextMediaSpeed(speed: Float) = mediaSpeeds[(mediaSpeeds.indexOf(speed) + 1) % mediaSpeeds.size]
internal fun mediaSpeedLabel(speed: Float) = speed.toString().removeSuffix(".0") + "×"

/** The viewer opens only after a tap. No auto-resume after an interruption or external handoff. */
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
internal fun ChatMediaVideo(
    file: File, strings: L10n, current: () -> Boolean, enabled: Boolean, openExternal: () -> Unit,
) {
    val context = LocalContext.current
    val texture = remember(context) { TextureView(context) }
    var player by remember { mutableStateOf<ExoPlayer?>(null) }
    var duration by remember { mutableLongStateOf(0L) }
    var position by remember { mutableLongStateOf(0L) }
    var seek by remember { mutableStateOf<Float?>(null) }
    var speed by remember { mutableFloatStateOf(1f) }
    var canSpeed by remember { mutableStateOf(true) }
    var playing by remember { mutableStateOf(false) }
    var prepared by remember { mutableStateOf(false) }
    var ratio by remember { mutableFloatStateOf(16f / 9f) }
    var error by remember { mutableStateOf<String?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    var autoplay by remember { mutableStateOf(true) }
    val live by rememberUpdatedState(current)

    // Keep the position and preferred speed while the activity is paused. Releasing the decoder
    // also drops audio focus and prevents a late "ready" callback from restarting old playback.
    LifecycleResumeEffect(file, retry) {
        var active = true
        val media = runCatching { ExoPlayer.Builder(context).build() }.getOrNull()
        try {
            checkNotNull(media)
            media.setAudioAttributes(AudioAttributes.DEFAULT, true)
            media.setHandleAudioBecomingNoisy(true)
            media.addListener(object : Player.Listener {
                override fun onVideoSizeChanged(videoSize: VideoSize) {
                    if (active && videoSize.width > 0 && videoSize.height > 0) {
                        val next = videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height
                        if (next.isFinite() && next > 0f) ratio = next
                    }
                }
                override fun onPlaybackStateChanged(state: Int) {
                    if (!active) return
                    if (state == Player.STATE_READY || state == Player.STATE_ENDED) {
                        duration = media.duration.coerceAtLeast(0L)
                        prepared = true
                        canSpeed = media.isCommandAvailable(Player.COMMAND_SET_SPEED_AND_PITCH)
                        if (state == Player.STATE_ENDED) {
                            position = duration
                            media.pause()
                        }
                    }
                }
                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    if (active) playing = isPlaying
                }
                override fun onPlayerError(failure: PlaybackException) {
                    if (!active) return
                    error = when (failure.errorCode) {
                        PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
                        PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED -> strings.mediaVideoUnsupported
                        else -> strings.mediaVideoCannotPlay
                    }
                }
            })
            media.setVideoTextureView(texture)
            // As in WallpaperVideo, never give the decoder a host URL or URL-capable data source.
            val source = ProgressiveMediaSource.Factory(FileDataSource.Factory())
                .createMediaSource(MediaItem.fromUri(Uri.fromFile(file)))
            media.setMediaSource(source, position)
            if (speed != 1f) media.setPlaybackSpeed(speed)
            media.prepare()
            media.playWhenReady = autoplay && live()
            player = media
        } catch (_: Exception) {
            error = strings.mediaVideoCannotPlay
        }
        autoplay = false
        onPauseOrDispose {
            active = false
            if (!autoplay && prepared && media != null) position = media.currentPosition.coerceAtLeast(0L)
            player = null
            playing = false
            prepared = false
            seek = null
            media?.release()
        }
    }
    LaunchedEffect(player, playing) {
        val media = player ?: return@LaunchedEffect
        while (isActive && playing && player === media) {
            if (!live()) {
                media.pause()
                break
            }
            position = media.currentPosition.coerceAtLeast(0L)
            delay(400)
        }
    }
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            val problem = error
            if (problem == null) {
                AndroidView(factory = { texture }, modifier = Modifier.aspectRatio(ratio))
                if (!prepared) MediaLoading(strings.mediaVideoLoading)
            } else {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(problem)
                    if (problem != strings.mediaVideoUnsupported) {
                        FilledButton(onClick = {
                            error = null
                            autoplay = true
                            speed = 1f
                            position = 0
                            retry++
                        }) { Text(strings.commonRetry) }
                    }
                }
            }
        }
        val media = player
        if (media != null && prepared && error == null) {
            val progress = (seek ?: position.toFloat()).coerceIn(0f, duration.toFloat())
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(enabled = enabled, onClick = {
                    if (live() && player === media) {
                        if (playing) {
                            media.pause()
                            position = media.currentPosition
                        } else {
                            if (position >= duration && duration > 0L) media.seekTo(0L)
                            media.play()
                        }
                    }
                }) {
                    if (playing) ChatGlyph(0xe04a, strings.mediaVideoPause)
                    else ChatGlyph(0xe049, strings.mediaVideoPlay)
                }
                Text(mediaVideoTime(progress.toLong()))
                Slider(
                    modifier = Modifier.weight(1f).testTag("media-seek"),
                    enabled = enabled && duration > 0,
                    value = progress,
                    valueRange = 0f..duration.coerceAtLeast(1).toFloat(),
                    onValueChange = { seek = it },
                    onValueChangeFinished = {
                        if (live() && player === media) seek?.let { position = it.toLong(); media.seekTo(position) }
                        seek = null
                    },
                )
                Text(mediaVideoTime(duration))
                if (canSpeed) TextButton(modifier = Modifier.testTag("media-speed"), enabled = enabled, onClick = {
                    if (live() && player === media) {
                        val next = nextMediaSpeed(speed)
                        if (runCatching { media.setPlaybackSpeed(next) }.isSuccess) speed = next else canSpeed = false
                    }
                }) { Text(mediaSpeedLabel(speed)) }
            }
        }
        TextButton(enabled = enabled, onClick = {
            if (live()) {
                player?.pause()
                openExternal()
            }
        }) { Text(strings.mediaOpenElsewhere) }
    }
}

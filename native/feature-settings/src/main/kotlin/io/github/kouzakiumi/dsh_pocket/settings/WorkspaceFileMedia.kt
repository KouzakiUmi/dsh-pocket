package io.github.kouzakiumi.dsh_pocket.settings

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfRenderer
import android.media.MediaDataSource
import android.media.MediaPlayer
import android.os.ParcelFileDescriptor
import android.view.Surface
import androidx.compose.foundation.AndroidEmbeddedExternalSurface
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import coil3.compose.AsyncImage
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import java.io.File
import kotlin.math.roundToInt
import kotlinx.coroutines.*

internal fun LazyListScope.workspaceFileMedia(page: WorkspacePage.Media, path: String, strings: L10n) {
    val payload = page.payload
    val name = path.substringAfterLast('/')
    item(key = "media", contentType = "media") {
        key(payload.data) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).testTag("workspace-media")) {
                if (payload.data.isEmpty()) {
                    Text(strings.viewArtifactEmpty)
                } else when (page.kind) {
                    WorkspaceFileKind.Image -> WorkspaceImage(payload.data, name, strings)
                    WorkspaceFileKind.Pdf, WorkspaceFileKind.Office -> {
                        if (payload.missingFonts.isNotEmpty()) {
                            Text(strings.hubSettingsFonts + " · " + payload.missingFonts.joinToString())
                        }
                        WorkspacePdf(payload.data, strings)
                    }
                    WorkspaceFileKind.Video, WorkspaceFileKind.Audio ->
                        WorkspacePlayback(payload.data, page.kind == WorkspaceFileKind.Video, strings)
                    else -> Text(strings.viewArtifactNoPreview)
                }
            }
        }
    }
}

internal fun BitmapFactory.Options.safeWorkspaceImage() = outWidth in 1..16384 && outHeight in 1..16384 &&
    outWidth.toLong() * outHeight <= 40_000_000L

@Composable
private fun WorkspaceImage(bytes: ByteArray, name: String, strings: L10n) {
    val context = LocalContext.current
    val safe by produceState<Boolean?>(null, bytes) {
        value = withContext(Dispatchers.IO) {
            try {
                val info = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, info)
                info.safeWorkspaceImage()
            } catch (_: IllegalArgumentException) {
                false
            }
        }
    }
    var failed by remember(bytes) { mutableStateOf(false) }
    when {
        safe == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
        safe != true || failed -> Text(strings.viewArtifactImageFailed)
        else -> {
            val request = remember(context, bytes) {
                ImageRequest.Builder(context).data(bytes).size(1600, 1600)
                    .memoryCachePolicy(CachePolicy.DISABLED).diskCachePolicy(CachePolicy.DISABLED).build()
            }
            AsyncImage(
                model = request, contentDescription = name, contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxWidth().heightIn(min = 96.dp, max = 560.dp).testTag("workspace-image"),
                onError = { failed = true },
            )
        }
    }
}

private data class PdfPage(val bitmap: Bitmap, val count: Int)

/** PdfRenderer needs seekable storage. Open an unlinked private descriptor,
 * render a single bounded page off the main thread, then release the renderer. */
private fun renderPdf(cache: File, bytes: ByteArray, index: Int): PdfPage {
    val file = File.createTempFile("workspace-", ".pdf", cache)
    val descriptor = try {
        file.writeBytes(bytes)
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    } finally {
        file.delete()
    }
    val renderer = try {
        PdfRenderer(descriptor)
    } catch (e: Exception) {
        descriptor.close()
        throw e
    }
    renderer.use {
        require(index in 0 until renderer.pageCount)
        renderer.openPage(index).use { page ->
            require(page.width > 0 && page.height > 0)
            val scale = minOf(1600.0 / page.width, 2048.0 / page.height)
            val bitmap = Bitmap.createBitmap(
                (page.width * scale).roundToInt().coerceAtLeast(1),
                (page.height * scale).roundToInt().coerceAtLeast(1),
                Bitmap.Config.ARGB_8888,
            )
            bitmap.eraseColor(android.graphics.Color.WHITE)
            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            return PdfPage(bitmap, renderer.pageCount)
        }
    }
}

@Composable
private fun WorkspacePdf(bytes: ByteArray, strings: L10n) {
    val context = LocalContext.current
    var index by remember(bytes) { mutableIntStateOf(0) }
    var reload by remember { mutableIntStateOf(0) }
    key(bytes, index, reload) {
        val target = index
        val result by produceState<Result<PdfPage>?>(null) {
            value = withContext(Dispatchers.IO) {
                try {
                    Result.success(renderPdf(context.cacheDir, bytes, target))
                } catch (e: Exception) {
                    Result.failure(e)
                }
            }
        }
        val page = result?.getOrNull()
        if (result == null) LinearProgressIndicator(Modifier.fillMaxWidth())
        else if (page == null) {
            Text(strings.viewArtifactPdfFailed)
            TextButton(onClick = { reload++ }) { Text(strings.commonRetry) }
        } else {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(enabled = target > 0, onClick = { index = target - 1 }) { Text(strings.plugInputPrevious) }
                Text("${target + 1} / ${page.count}")
                TextButton(enabled = target + 1 < page.count, onClick = { index = target + 1 }) { Text(strings.plugInputNext) }
            }
            val aspect = page.bitmap.width.toFloat() / page.bitmap.height
            Image(
                page.bitmap.asImageBitmap(), strings.viewArtifactPage(target + 1L),
                Modifier.fillMaxWidth().heightIn(max = 1600.dp).aspectRatio(aspect),
            )
        }
    }
}

/** The player sees only the selected bytes, never a host URL or a filesystem path. */
private class MediaBytes(private val data: ByteArray) : MediaDataSource() {
    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (position < 0 || position >= data.size) return -1
        if (size == 0) return 0
        val at = position.toInt()
        val count = minOf(size, data.size - at)
        data.copyInto(buffer, offset, at, at + count)
        return count
    }
    override fun getSize() = data.size.toLong()
    override fun close() = Unit
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun WorkspacePlayback(bytes: ByteArray, video: Boolean, strings: L10n) {
    var surface by remember { mutableStateOf<Surface?>(null) }
    var player by remember { mutableStateOf<MediaPlayer?>(null) }
    var playing by remember { mutableStateOf(false) }
    var duration by remember { mutableIntStateOf(0) }
    var position by remember { mutableIntStateOf(0) }
    var ratio by remember { mutableFloatStateOf(16f / 9f) }
    var failed by remember { mutableStateOf(false) }
    var retry by remember { mutableIntStateOf(0) }

    // No autoplay. On background, navigation, or Host switch release both
    // the decoder and audio output. Returning requires another explicit play.
    LifecycleStartEffect(bytes, retry) {
        var live = true
        var allocated: MediaPlayer? = null
        try {
            val media = MediaPlayer()
            allocated = media
            media.setOnPreparedListener {
                if (live) {
                    duration = it.duration.coerceAtLeast(0)
                    position = 0
                    player = it
                }
            }
            media.setOnVideoSizeChangedListener { _, width, height ->
                if (live && width > 0 && height > 0) ratio = (width.toFloat() / height).coerceIn(0.5f, 3f)
            }
            media.setOnCompletionListener { if (live) { playing = false; position = duration } }
            media.setOnErrorListener { _, _, _ ->
                if (live) { failed = true; playing = false; player = null }
                true
            }
            media.setDataSource(MediaBytes(bytes))
            media.prepareAsync()
        } catch (_: Exception) {
            failed = true
        }
        onStopOrDispose {
            live = false
            playing = false
            player = null
            allocated?.release()
        }
    }
    LaunchedEffect(player, surface) {
        if (video) try {
            player?.setSurface(surface)
        } catch (_: IllegalStateException) {
            failed = true
        }
    }
    LaunchedEffect(playing, player) {
        while (playing && isActive) {
            try { position = player?.currentPosition ?: break }
            catch (_: IllegalStateException) { failed = true; playing = false }
            delay(400)
        }
    }
    if (failed) {
        Text(if (video) strings.viewArtifactNoPreview else strings.viewAudioUnsupported)
        TextButton(onClick = { failed = false; retry++ }) { Text(strings.commonRetry) }
        return
    }
    if (video) {
        AndroidEmbeddedExternalSurface(Modifier.fillMaxWidth().aspectRatio(ratio).background(Color.Black)) {
            onSurface { created, _, _ ->
                surface = created
                created.onDestroyed {
                    if (surface === created) {
                        try { player?.setSurface(null) } catch (_: IllegalStateException) { }
                        surface = null
                    }
                }
            }
        }
    }
    if (player == null) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (duration > 0) {
        Slider(
            value = position.toFloat().coerceIn(0f, duration.toFloat()),
            onValueChange = { value ->
                position = value.toInt()
                try { player?.seekTo(position) } catch (_: IllegalStateException) { failed = true }
            },
            valueRange = 0f..duration.toFloat(),
        )
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        TextButton(
            modifier = Modifier.testTag("workspace-play"),
            enabled = player != null && (!video || surface != null),
            onClick = {
                player?.let { media ->
                    try {
                        if (playing) media.pause() else {
                            if (position >= duration && duration > 0) media.seekTo(0)
                            media.start()
                        }
                        playing = !playing
                    } catch (_: IllegalStateException) { failed = true }
                }
            },
        ) { Text(if (playing) strings.viewReplayPause else strings.viewReplayPlay) }
        if (duration > 0) Text("${mediaVideoTime(position.toLong())} / ${mediaVideoTime(duration.toLong())}")
    }
}

internal fun mediaVideoTime(ms: Long): String {
    val seconds = ms.coerceAtLeast(0L) / 1000
    return "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"
}

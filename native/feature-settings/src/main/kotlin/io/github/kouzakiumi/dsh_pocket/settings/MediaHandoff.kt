package io.github.kouzakiumi.dsh_pocket.settings

import android.Manifest
import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import io.github.kouzakiumi.dsh_pocket.chat.VisualImageActions
import io.github.kouzakiumi.dsh_pocket.chat.ChatPicture
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.WorkspaceFileClient
import io.github.kouzakiumi.dsh_pocket.core.protocol.WorkspaceFileStat
import io.github.kouzakiumi.dsh_pocket.core.protocol.validWorkspaceFilePath
import java.io.File
import java.io.OutputStream
import java.nio.file.Files
import kotlinx.coroutines.*

internal fun newArtifactOutput(context: Context, name: String): File {
    require(validWorkspaceFilePath(name) && '/' !in name)
    val folder = File(context.cacheDir, "artifacts/session-files")
    check(folder.mkdirs() || folder.isDirectory)
    val expired = System.currentTimeMillis() - 86_400_000L
    folder.listFiles()?.forEach { old ->
        if (old.isDirectory && old.lastModified() < expired && old.canonicalFile.parentFile == folder.canonicalFile) {
            old.listFiles()?.singleOrNull()?.takeIf { it.isFile }?.delete()
            old.delete()
        }
    }
    return File(Files.createTempDirectory(folder.toPath(), "output-").toFile(), name)
}

internal fun generatedVideo(path: String) =
    path.substringAfterLast('.', "").lowercase() in setOf("mp4", "m4v", "mov", "3gp", "mkv", "webm")

private fun generatedType(path: String): String {
    val category = if (generatedVideo(path)) "video" else "image"
    val ext = path.substringAfterLast('.', "").lowercase()
    return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)?.takeIf { it.startsWith("$category/") }
        ?: "$category/$ext"
}

internal enum class MediaDestination { Gallery, Share, Open }

internal suspend fun deliverMedia(
    context: Context, source: WorkspaceFileClient, paths: List<String>, destination: MediaDestination,
    title: String, current: () -> Boolean,
    expected: Map<String, WorkspaceFileStat> = emptyMap(), progress: (Long, Long?) -> Unit,
) = deliverFiles(context, paths, destination, title, current) { path, out ->
    val job = currentCoroutineContext()
    val saved = source.copyTo(path, out, expected = expected[path]) { done, total ->
        job.ensureActive()
        if (!current()) throw CancellationException()
        progress(done, total)
    }
    check(saved.bytes != 0L)
}

private class ImageExport(val bitmap: ImageBitmap, val name: String? = null, val original: ByteArray? = null)

/** A user-initiated export from the visual reader. Never read arbitrary device paths or host URLs. */
@Composable
fun rememberVisualImageActions(strings: L10n, current: () -> Boolean): VisualImageActions {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val live by rememberUpdatedState(current)
    var busy by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<ImageExport?>(null) }
    fun notice(line: String) {
        if (live()) Toast.makeText(context, line, Toast.LENGTH_SHORT).show()
    }
    suspend fun send(image: ImageExport, save: Boolean) {
        val destination = if (save) MediaDestination.Gallery else MediaDestination.Share
        val name = image.name ?: "DSH-${System.currentTimeMillis()}.png"
        deliverFiles(context, listOf(name), destination, strings.commonShare, { live() }) { _, out ->
            if (image.original != null) out.write(image.original)
            else check(image.bitmap.asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, out))
        }
        if (save) notice(strings.chatImageSavedToPhotos)
    }
    fun work(save: Boolean, run: suspend () -> Unit) {
        if (!live() || busy) return
        busy = true
        scope.launch {
            try {
                run()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                notice(if (save) strings.chatImageSaveFailed else strings.chatShareFailed)
            } finally {
                busy = false
            }
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val image = pending
        pending = null
        if (image != null && live()) {
            if (granted) work(true) { send(image, true) }
            else notice(strings.chatImageStorageDenied)
        }
    }
    fun request(save: Boolean, capture: suspend () -> ImageExport) {
        if (pending == null) work(save) {
            val image = capture()
            if (live()) {
                val access = Manifest.permission.WRITE_EXTERNAL_STORAGE
                if (save && Build.VERSION.SDK_INT < 29 && context.checkSelfPermission(access) != PackageManager.PERMISSION_GRANTED) {
                    pending = image
                    permission.launch(access)
                } else send(image, save)
            }
        }
    }
    return remember(context, strings, scope, permission) {
        object : VisualImageActions {
            override fun deliver(save: Boolean, capture: suspend () -> ImageBitmap) = request(save) { ImageExport(capture()) }
            override fun original(save: Boolean, picture: ChatPicture) = request(save) {
                ImageExport(picture.bitmap, picture.fileName, picture.original)
            }
        }
    }
}

private suspend fun deliverFiles(
    context: Context, paths: List<String>, destination: MediaDestination, title: String, current: () -> Boolean,
    render: suspend (String, OutputStream) -> Unit,
) {
    require(paths.isNotEmpty() && paths.all(::validWorkspaceFilePath))
    val staged = mutableListOf<File>()
    var shared = false
    try {
        val uris = withContext(Dispatchers.IO) {
            paths.map { path ->
                fun checkOwner() {
                    ensureActive()
                    if (!current()) throw CancellationException()
                }
                suspend fun write(out: OutputStream) {
                    checkOwner()
                    render(path, out)
                    checkOwner()
                }
                checkOwner()
                if (destination == MediaDestination.Gallery) {
                    saveMedia(context, path, ::write)
                    Uri.EMPTY
                } else {
                    val output = newArtifactOutput(context, path.substringAfterLast('/'))
                    staged.add(output)
                    output.outputStream().use { write(it) }
                    FileProvider.getUriForFile(context, context.packageName + ".files", output)
                }
            }
        }
        if (destination == MediaDestination.Gallery || !current()) return
        currentCoroutineContext().ensureActive()
        val types = paths.map(::generatedType).distinct()
        val type = types.singleOrNull() ?: types.map { it.substringBefore('/') }.distinct().singleOrNull()
            ?.let { "$it/*" } ?: "*/*"
        val intent = when {
            destination == MediaDestination.Open -> Intent(Intent.ACTION_VIEW).setDataAndType(uris.single(), type)
            uris.size == 1 -> Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, uris.first())
            else -> Intent(Intent.ACTION_SEND_MULTIPLE).setType(type)
                .putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
        }
        intent.clipData = ClipData.newRawUri(null, uris.first()).also { clip ->
            uris.drop(1).forEach { clip.addItem(ClipData.Item(it)) }
        }
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(Intent.createChooser(intent, title))
        shared = true
    } finally {
        if (!shared && staged.isNotEmpty()) withContext(NonCancellable + Dispatchers.IO) {
            staged.forEach { it.delete(); it.parentFile?.delete() }
        }
    }
}

private suspend fun saveMedia(context: Context, path: String, write: suspend (OutputStream) -> Unit) {
    val video = generatedVideo(path)
    val type = generatedType(path)
    val folder = if (video) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES
    val name = path.substringAfterLast('/')
    if (Build.VERSION.SDK_INT < 29) {
        @Suppress("DEPRECATION")
        val parent = File(Environment.getExternalStoragePublicDirectory(folder), "DSH Pocket")
        check(parent.mkdirs() || parent.isDirectory)
        val output = File.createTempFile("DSH-", "." + name.substringAfterLast('.'), parent)
        try {
            output.outputStream().use { write(it) }
            MediaScannerConnection.scanFile(context, arrayOf(output.path), arrayOf(type), null)
        } catch (error: Throwable) {
            output.delete()
            throw error
        }
        return
    }
    val store = context.contentResolver
    val table = if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
    val uri = checkNotNull(store.insert(table, ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, name)
        put(MediaStore.MediaColumns.RELATIVE_PATH, "$folder/DSH Pocket")
        put(MediaStore.MediaColumns.MIME_TYPE, type)
        put(MediaStore.MediaColumns.IS_PENDING, 1)
    }))
    try {
        checkNotNull(store.openOutputStream(uri)).use { write(it) }
        check(store.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null) == 1)
    } catch (error: Throwable) {
        runCatching { store.delete(uri, null, null) }
        throw error
    }
}

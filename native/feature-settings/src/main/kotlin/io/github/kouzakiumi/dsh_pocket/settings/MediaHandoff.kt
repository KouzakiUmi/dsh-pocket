package io.github.kouzakiumi.dsh_pocket.settings

import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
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
                    val saved = source.copyTo(path, out, expected = expected[path], progress = { done, total ->
                        checkOwner()
                        progress(done, total)
                    })
                    check(saved.bytes != 0L)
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

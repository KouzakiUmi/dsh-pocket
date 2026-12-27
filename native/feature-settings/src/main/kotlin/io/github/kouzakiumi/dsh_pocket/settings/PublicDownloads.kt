package io.github.kouzakiumi.dsh_pocket.settings

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import java.io.File
import java.io.FileInputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Implemented by the app's exclusive-create LegacyDownloads writer. */
interface LegacyDownloadHost {
    fun saveLegacyDownload(input: InputStream, directory: File, name: String): File =
        throw UnsupportedOperationException("Legacy downloads unavailable")
}

data class PublicDownload(val name: String, val legacyFile: File? = null) {
    val relativePath get() = "DSH-Go/$name"
    val location get() = legacyFile?.absolutePath ?: "Download/DSH-Go"
}

internal fun downloadName(path: String): String =
    path.substringAfterLast('/').replace(Regex("[\\u0000-\\u001f\\\\:*?\"<>|]"), "_").trim()
        .takeUnless { it.isEmpty() || it == "." || it == ".." } ?: "file"

/** An unpublished MediaStore entry is ours until the final ownership check and successful commit. */
internal suspend fun publishPendingDownload(
    input: InputStream, current: () -> Boolean, destination: () -> OutputStream,
    commit: () -> Boolean, discard: () -> Unit,
) {
    val job = currentCoroutineContext()
    fun verify() {
        job.ensureActive()
        if (!current()) throw CancellationException()
    }
    try {
        verify()
        destination().use { out ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                verify()
                val size = input.read(buffer)
                if (size < 0) break
                check(size > 0)
                verify()
                out.write(buffer, 0, size)
            }
        }
        verify()
        if (!commit()) throw IOException("Downloads entry not published")
    } catch (failure: Throwable) {
        runCatching { discard() }
        throw failure
    }
}

@RequiresApi(29)
private suspend fun Context.mediaDownload(input: InputStream, name: String, mime: String, current: () -> Boolean): PublicDownload {
    val store = contentResolver
    val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
    val uri = store.insert(collection, ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, name)
        put(MediaStore.MediaColumns.MIME_TYPE, mime)
        put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/DSH-Go")
        put(MediaStore.MediaColumns.IS_PENDING, 1)
    }) ?: throw IOException("Downloads entry refused")
    publishPendingDownload(input, current,
        destination = { store.openOutputStream(uri, "w") ?: throw IOException("Downloads entry not writable") },
        commit = { store.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null) == 1 },
        discard = { store.delete(uri, null, null) })
    // The provider can disambiguate names. A failed lookup after committing must not cause a second save.
    val actual = runCatching {
        store.query(uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0)?.takeIf(String::isNotBlank) else null
        }
    }.getOrNull()
    return PublicDownload(actual ?: name)
}

@Suppress("DEPRECATION")
private fun Context.canWritePublicDownloads(): Boolean {
    if (Build.VERSION.SDK_INT >= 30 && Environment.isExternalStorageManager()) return true
    return checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED &&
        (Build.VERSION.SDK_INT < 29 || Environment.isExternalStorageLegacy())
}

/** Input is an owned, seekable file (the verified workspace staging descriptor or a completed export).
 * Only the public Downloads folder is touched. Never request manage-all-files access for a save. */
@Suppress("DEPRECATION")
suspend fun Context.publishPublicDownload(
    input: InputStream, path: String, mime: String, current: () -> Boolean,
    requestWrite: (suspend () -> Boolean)? = null,
): PublicDownload {
    val owner = currentCoroutineContext()
    fun verify() {
        owner.ensureActive()
        if (!current()) throw CancellationException()
    }
    val name = downloadName(path)
    verify()
    if (Build.VERSION.SDK_INT >= 29) {
        try {
            return mediaDownload(input, name, mime, current)
        } catch (denied: SecurityException) {
            if (requestWrite == null) throw denied
        } catch (failed: IOException) {
            if (requestWrite == null || !canWritePublicDownloads()) throw failed
        }
        // A refused MediaStore write may have consumed part of the file.
        verify()
        (input as? FileInputStream ?: throw IOException("Cannot restart Downloads copy")).channel.position(0)
    }
    if (!canWritePublicDownloads()) {
        if (requestWrite?.invoke() != true || !canWritePublicDownloads()) throw SecurityException("Storage denied")
    }
    verify()
    val root = phoneDownloads()
    val folder = File(root, "DSH-Go")
    check((folder.mkdirs() || folder.isDirectory) && folder.canonicalFile == File(root.canonicalFile, "DSH-Go"))
    val guarded = object : FilterInputStream(input) {
        override fun read(bytes: ByteArray, offset: Int, count: Int): Int {
            verify()
            return super.read(bytes, offset, count).also { verify() }
        }
        override fun read(): Int {
            verify()
            return super.read().also { verify() }
        }
    }
    val file = (applicationContext as LegacyDownloadHost).saveLegacyDownload(guarded, folder, name)
    runCatching { MediaScannerConnection.scanFile(this, arrayOf(file.absolutePath), arrayOf(mime), null) }
    return PublicDownload(file.name, file)
}

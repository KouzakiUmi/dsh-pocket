package io.github.kouzakiumi.dsh_pocket.settings

import android.os.Environment
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRemoteException
import io.github.kouzakiumi.dsh_pocket.core.protocol.validWorkspaceFilePath
import io.github.kouzakiumi.dsh_pocket.nativeclient.SessionTraceEvent
import java.io.File
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.LinkOption
import kotlinx.coroutines.*

private const val PHONE_ROOT = "/sdcard/Download/"
private val outputFolders = setOf("DSH-Go", "DSH")

internal data class PhoneArtifact(val path: String, val modified: Long, val bytes: Long) {
    val suffix get() = path.removePrefix(PHONE_ROOT)
    val valid get() = path.startsWith(PHONE_ROOT) && validWorkspaceFilePath(suffix) &&
        suffix.substringBefore('/') in outputFolders && suffix.count { it == '/' } in 1..3 &&
        suffix.split('/').none { it.startsWith('.') }
}

/** Same turn window as artifacts.dart. Only completed, loaded turns have a window. */
internal fun phoneArtifactWindows(events: List<SessionTraceEvent>): Map<Int, LongRange> {
    val started = mutableMapOf<Int, Long>()
    val windows = mutableMapOf<Int, LongRange>()
    for (event in events) when (event.kind) {
        SessionTraceEvent.Kind.Start -> {
            started[event.turn] = event.time
            windows.remove(event.turn)
        }
        SessionTraceEvent.Kind.End -> {
            val from = started.remove(event.turn) ?: continue
            if (from > 0 && event.time in from..(Long.MAX_VALUE - 2_000)) {
                windows[event.turn] = (from - 1_000)..(event.time + 2_000)
            }
        }
        else -> Unit
    }
    return windows
}

internal fun PermissionLocalHost.phoneFilesAllowed(): Boolean = try {
    read().let { it.phoneStorage && it.granted }
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: Exception) {
    false
}

@Suppress("DEPRECATION")
internal fun phoneDownloads(): File = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)

/** Refuse links, including a link in place of either output folder. Never scan another part of
 * shared storage or ask Android for access on behalf of a conversation. */
internal suspend fun phoneArtifacts(root: File, local: PermissionLocalHost, current: () -> Boolean): List<PhoneArtifact> {
    if (!current() || !local.phoneFilesAllowed()) return emptyList()
    val result = mutableListOf<PhoneArtifact>()
    val directory = root.canonicalFile
    if (directory != root.absoluteFile || !directory.isDirectory) return emptyList()
    val task = currentCoroutineContext()
    fun scan(folder: File, depth: Int) {
        task.ensureActive()
        if (!current() || !Files.isDirectory(folder.toPath(), LinkOption.NOFOLLOW_LINKS) ||
            folder.canonicalFile != folder.absoluteFile) return
        for (file in folder.listFiles().orEmpty().sortedBy { it.name }) {
            task.ensureActive()
            if (file.name.startsWith('.') || Files.isSymbolicLink(file.toPath())) continue
            if (file.isDirectory) {
                if (depth < 3) scan(file, depth + 1)
            } else if (file.isFile && file.canonicalFile == file.absoluteFile) {
                val name = file.relativeTo(directory).invariantSeparatorsPath
                val row = PhoneArtifact(PHONE_ROOT + name, file.lastModified(), file.length())
                if (row.valid) result.add(row)
            }
        }
    }
    for (name in outputFolders) scan(File(directory, name), 1)
    if (!current() || !local.phoneFilesAllowed()) return emptyList()
    return result.sortedByDescending { it.modified }.take(500)
}

internal suspend fun PhoneArtifact.copyPhoneFile(
    root: File, local: PermissionLocalHost, output: OutputStream, limit: Long, current: () -> Boolean,
    progress: (Long, Long?) -> Unit,
): Long {
    require(valid)
    val file = File(root, suffix)
    fun verify() {
        if (!current()) throw CancellationException()
        check(local.phoneFilesAllowed())
        if (file.absoluteFile != file.canonicalFile || !Files.isRegularFile(file.toPath(), LinkOption.NOFOLLOW_LINKS)) {
            throw DshRemoteException("workspace-file/not-found", "Output unavailable")
        }
        if (file.lastModified() != modified || file.length() != bytes) {
            throw DshRemoteException("workspace-file/changed", "Output changed")
        }
    }
    verify()
    if (bytes > limit) throw DshRemoteException("workspace-file/too-large", "Output too large")
    val context = currentCoroutineContext()
    var done = 0L
    Files.newInputStream(file.toPath(), LinkOption.NOFOLLOW_LINKS).use { source ->
        val buffer = ByteArray(64 * 1024)
        while (true) {
            context.ensureActive()
            if (!current()) throw CancellationException()
            val count = source.read(buffer)
            if (count == -1) break
            check(count > 0 && count + done <= bytes)
            output.write(buffer, 0, count)
            done += count
            progress(done, bytes)
        }
    }
    verify()
    check(done == bytes)
    return done
}

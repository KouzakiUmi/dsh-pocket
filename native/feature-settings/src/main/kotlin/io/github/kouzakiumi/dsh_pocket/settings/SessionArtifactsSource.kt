package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.LinkOption
import kotlinx.coroutines.*

/** A single typed selection. Save, preview and Android handoff must share the first image, even
 * if the host has overwritten that name since the preview was first opened. */
internal class ArtifactCopy(
    private val workspace: WorkspaceFileClient,
    private val host: String,
    private val session: String,
    private val cwd: String?,
    private val turn: Int,
    private val file: SessionArtifact,
    private val local: PermissionLocalHost?,
    private val snapshots: SessionImageSnapshots,
    private val current: () -> Boolean,
) {
    /** Phone paths are never forwarded as workspace paths. Only a turn image can need a separate copy. */
    fun canDownload(path: String): Boolean = path == file.path && current() && file.scoped(cwd) &&
        if (file.phone != null) file.kind == ArtifactKind.Image && local != null else workspace.canDownload

    fun stillReadable(): Boolean = current() && if (file.phone != null) {
        local?.phoneFilesAllowed() == true
    } else workspace.canDownload

    private fun verify() {
        if (!current()) throw CancellationException()
        require(file.scoped(cwd))
        if (file.phone != null) {
            check(local?.phoneFilesAllowed() == true)
        } else {
            check(workspace.canDownload)
        }
    }

    suspend fun copyTo(
        path: String, sink: OutputStream, progress: (Long, Long?) -> Unit = { _, _ -> },
        limit: Long = WORKSPACE_FILE_TRANSFER_LIMIT,
    ): Long {
        require(path == file.path)
        verify()
        val task = currentCoroutineContext()
        fun report(done: Long, total: Long?) {
            task.ensureActive()
            if (!current()) throw CancellationException()
            progress(done, total)
        }
        suspend fun read(output: OutputStream, bound: Long): Long {
            verify()
            return if (file.phone != null) {
                file.phone.copyPhoneFile(phoneDownloads(), checkNotNull(local), output, bound, current, ::report)
            } else checkNotNull(workspace.copyTo(path, output, limit = bound, progress = ::report).bytes)
        }
        if (file.kind != ArtifactKind.Image) return read(sink, limit)
        val frozen = snapshots.get(host, session, turn, file.absolute(cwd), current) { output ->
            read(output, minOf(limit, ARTIFACT_IMAGE_LIMIT))
        }
        verify()
        val count = Files.newInputStream(frozen.toPath(), LinkOption.NOFOLLOW_LINKS).use {
            copyWorkspaceStream(it, sink, limit)
        }
        verify()
        return count
    }

    suspend fun preview(progress: (Long, Long?) -> Unit): WorkspacePage {
        val kind = workspaceFileKind(file.path)
        val bound = if (file.kind == ArtifactKind.Image) ARTIFACT_IMAGE_LIMIT else WORKSPACE_PREVIEW_BYTES.toLong()
        val stream = ByteArrayOutputStream()
        val size = copyTo(file.path, stream, progress, bound)
        val bytes = stream.toByteArray()
        val stat = WorkspaceFileStat(file.absolute(cwd), null, size)
        return when (kind) {
            WorkspaceFileKind.Text, WorkspaceFileKind.Csv, WorkspaceFileKind.Tsv, WorkspaceFileKind.Markdown -> {
                val text = bytes.decodeToString(throwOnInvalidSequence = true)
                WorkspacePage.TextPage(text, stat, 1, null, workspaceTextChunks(text))
            }
            else -> WorkspacePage.Media(kind, WorkspaceFilePayload(bytes, stat))
        }
    }
}

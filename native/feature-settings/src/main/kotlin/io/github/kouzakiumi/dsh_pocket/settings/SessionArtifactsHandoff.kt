package io.github.kouzakiumi.dsh_pocket.settings

import android.content.ClipData
import android.content.Intent
import android.webkit.MimeTypeMap
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRemoteException
import io.github.kouzakiumi.dsh_pocket.core.protocol.WorkspaceFileClient
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.*

internal enum class ArtifactTarget { Open, OpenWith, Share }

internal class ArtifactActions(
    val workspace: WorkspaceFileActions,
    val launch: (ArtifactTarget) -> Unit,
)

/** Each consumer gets a distinct read-only URI. Never send a partial file, or reuse
 * a previous turn's path when the host overwrites an output with the same name. */
@Composable
internal fun artifactActions(
    owner: WorkspaceFileOwner,
    files: WorkspaceFileClient,
    file: SessionArtifact,
    source: ArtifactCopy?,
    strings: L10n,
    current: () -> Boolean,
): ArtifactActions {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var job by remember { mutableStateOf<Job?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    val base = workspaceFileActions(owner.carrier, owner.sessionId, files, strings,
        current = current, image = source, uploaded = {})
    val active = job
    val progress = WorkspaceFileActions(
        busy = base.busy || active != null,
        notice = note ?: base.notice,
        copy = { path -> note = null; base.copy(path) },
        save = { path, stat -> note = null; base.save(path, stat) },
        pickUpload = null,
        cancel = if (active != null) ({ active.cancel() }) else base.cancel,
        open = if (note == null) base.open else null,
        share = if (note == null) base.share else null,
    )
    return ArtifactActions(progress) { target ->
        if (!current() || (file.phone == null && !files.canDownload) || base.busy || job != null) return@ArtifactActions
        if (file.phone != null && source == null) return@ArtifactActions
        val operation = scope.launch(start = CoroutineStart.LAZY) {
            var staged: File? = null
            var handedOff = false
            try {
                note = strings.chatDownloading
                val uri = withContext(Dispatchers.IO) {
                    val folder = File(context.cacheDir, "artifacts/session-files")
                    check(folder.mkdirs() || folder.isDirectory)
                    val expired = System.currentTimeMillis() - 86_400_000L
                    folder.listFiles()?.forEach { old ->
                        if (old.isDirectory && old.lastModified() < expired && old.canonicalFile.parentFile == folder.canonicalFile) {
                            old.listFiles()?.singleOrNull()?.takeIf { it.isFile }?.delete()
                            old.delete()
                        }
                    }
                    val directory = Files.createTempDirectory(folder.toPath(), "output-").toFile()
                    val output = File(directory, file.name)
                    staged = output
                    output.outputStream().use { stream ->
                        fun progress(done: Long, total: Long?) {
                            ensureActive()
                            if (!current()) throw CancellationException()
                            if (total != null && total > 0) note = strings.chatDownloadingPercent(done * 100L / total)
                        }
                        if (source != null) source.copyTo(file.path, stream, ::progress)
                        else files.copyTo(file.path, stream, progress = ::progress)
                    }
                    FileProvider.getUriForFile(context, "${context.packageName}.files", output)
                }
                ensureActive()
                if (!current()) return@launch
                val mime = MimeTypeMap.getSingleton()
                    .getMimeTypeFromExtension(file.name.substringAfterLast('.', "").lowercase()) ?: "application/octet-stream"
                val intent = when (target) {
                    ArtifactTarget.Share -> Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri)
                    else -> Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime)
                }
                intent.clipData = ClipData.newRawUri(null, uri)
                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                context.startActivity(when (target) {
                    ArtifactTarget.Open -> intent
                    ArtifactTarget.OpenWith -> Intent.createChooser(intent, strings.commonOpenWith)
                    ArtifactTarget.Share -> Intent.createChooser(intent, strings.commonShare)
                })
                handedOff = true
                note = null
            } catch (e: CancellationException) {
                note = strings.commonCancelled
                throw e
            } catch (e: Exception) {
                note = when ((e as? DshRemoteException)?.code) {
                    "workspace-file/changed" -> strings.viewArtifactChanged
                    "workspace-file/too-large" -> strings.viewArtifactLarge
                    "workspace-file/not-found" -> strings.viewArtifactMissing
                    else -> strings.viewArtifactOpenFailed
                }
            } finally {
                if (!handedOff) staged?.let { output ->
                    withContext(NonCancellable + Dispatchers.IO) {
                        output.delete()
                        output.parentFile?.delete()
                    }
                }
            }
        }
        job = operation
        operation.invokeOnCompletion { if (job === operation) job = null }
        operation.start()
    }
}

package io.github.kouzakiumi.dsh_pocket.settings

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import io.github.kouzakiumi.dsh_pocket.core.design.DshConfirmDialog
import io.github.kouzakiumi.dsh_pocket.core.design.DshBeat
import io.github.kouzakiumi.dsh_pocket.core.design.LocalDshFeedback
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.*

internal class WorkspaceFileActions(
    val busy: Boolean,
    val notice: String?,
    val copy: (String) -> Unit,
    val save: (String, WorkspaceFileStat?) -> Unit,
    val pickUpload: (() -> Unit)?,
    val cancel: (() -> Unit)?,
    val open: (() -> Unit)?,
    val share: (() -> Unit)?,
    val download: (String, WorkspaceFileStat?) -> Unit,
    val fraction: Float? = null,
    val sendFile: ((path: String, expected: WorkspaceFileStat?, share: Boolean) -> Unit)? = null,
)

private data class Export(val path: String, val expected: WorkspaceFileStat?) {
    val mime: String get() = MimeTypeMap.getSingleton()
        .getMimeTypeFromExtension(path.substringAfterLast('.', "").lowercase()) ?: "application/octet-stream"
}
private data class SavedDocument(val uri: Uri, val mime: String)
private data class Pick(val uri: Uri, val name: String, val bytes: Long?)
private data class Batch(val upload: WorkspaceFileUpload, val files: List<Pick>)

private fun ContentResolver.describe(uri: Uri): Pick {
    require(uri.scheme == ContentResolver.SCHEME_CONTENT)
    return query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use {
        require(it.moveToFirst())
        val name = it.getString(it.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME)) ?: error("Missing name")
        if (!validWorkspaceUploadName(name)) throw DshRemoteException("UPLOAD_INVALID_NAME", "Invalid name")
        val size = it.getColumnIndex(OpenableColumns.SIZE)
        val bytes = if (size < 0 || it.isNull(size)) null else it.getLong(size).takeIf { n -> n >= 0 }
        if ((bytes ?: 0) > WORKSPACE_FILE_TRANSFER_LIMIT) tooLarge()
        Pick(uri, name, bytes)
    } ?: error("Unreadable file")
}

/** Delete the directory entry immediately. Only these two descriptors can see the
 * staging bytes, and cancellation or process death releases them automatically. */
private suspend fun <T> File.staging(block: suspend (OutputStream, InputStream) -> T): T {
    val tmp = File.createTempFile("workspace-", ".part", this)
    try {
        // Windows JVMs cannot unlink an open FileInputStream. Use one delete-on-close handle
        // there, rewinding only when the verified bytes are first requested for publication.
        if (File.separatorChar == '\\') {
            return java.nio.file.Files.newByteChannel(tmp.toPath(), java.nio.file.StandardOpenOption.READ,
                java.nio.file.StandardOpenOption.WRITE, java.nio.file.StandardOpenOption.DELETE_ON_CLOSE).use { file ->
                val input = object : InputStream() {
                    val source by lazy { java.nio.channels.Channels.newInputStream(file.position(0)) }
                    override fun read() = source.read()
                    override fun read(bytes: ByteArray, offset: Int, count: Int) = source.read(bytes, offset, count)
                }
                block(java.nio.channels.Channels.newOutputStream(file), input)
            }
        }
        return tmp.outputStream().use { sink ->
            tmp.inputStream().use { source ->
                check(tmp.delete())
                block(sink, source)
            }
        }
    } finally {
        if (tmp.exists()) tmp.delete()
    }
}

private fun tooLarge(): Nothing = throw DshRemoteException("WORKSPACE_UPLOAD_TOO_LARGE", "File too large")

internal suspend fun copyWorkspaceStream(input: InputStream, output: OutputStream, limit: Long): Long {
    val buffer = ByteArray(64 * 1024)
    var written = 0L
    while (true) {
        currentCoroutineContext().ensureActive()
        val n = input.read(buffer)
        if (n == -1) break
        check(n > 0)
        if (written + n > limit) tooLarge()
        currentCoroutineContext().ensureActive()
        output.write(buffer, 0, n)
        written += n
    }
    output.flush()
    return written
}

private suspend fun Context.export(
    file: Export,
    uri: Uri,
    files: WorkspaceFileClient,
    image: ArtifactCopy?,
    current: () -> Boolean,
    progress: (Long, Long?) -> Unit,
) {
    require(uri.scheme == ContentResolver.SCHEME_CONTENT)
    publishWorkspaceFile(cacheDir, files, file.path, file.expected, progress, image, current) {
        checkNotNull(contentResolver.openOutputStream(uri, "wt"))
    }
}

/** Open the user's destination only after all windows and the final stat agree. */
internal suspend fun publishWorkspaceFile(
    directory: File,
    files: WorkspaceFileClient,
    path: String,
    expected: WorkspaceFileStat?,
    progress: (Long, Long?) -> Unit = { _, _ -> },
    image: ArtifactCopy? = null,
    current: () -> Boolean = { true },
    destination: () -> OutputStream,
) {
    withVerifiedWorkspaceFile(directory, files, path, expected, progress, image, current) { source, size ->
        destination().use {
            check(copyWorkspaceStream(source, it, WORKSPACE_FILE_TRANSFER_LIMIT) == size)
        }
    }
}

/** A distinct private output per chooser, never a public download. copyTo rechecks the
 * version before the first byte, at every window and after the last byte. */
internal suspend fun writeWorkspaceHandoff(
    files: WorkspaceFileClient, path: String, expected: WorkspaceFileStat?, output: File,
    current: () -> Boolean, progress: (Long, Long?) -> Unit,
) {
    fun verify() {
        if (!current() || !files.canDownload) throw CancellationException()
    }
    verify()
    val pinned = expected?.takeIf { it.version != null } ?: files.stat(path)
    if (expected?.bytes != null && pinned.bytes != null && expected.bytes != pinned.bytes) {
        throw DshRemoteException("workspace-file/changed", "Listed size changed")
    }
    if (pinned.version.isNullOrBlank()) throw DshRemoteException("workspace-file/unsupported", "Missing file revision")
    verify()
    output.outputStream().use { sink ->
        files.copyTo(path, sink, pinned) { done, total ->
            verify()
            progress(done, total)
        }
    }
    verify()
}

/** Both Downloads and the system document picker consume the same bounded, verified private copy. */
internal suspend fun <T> withVerifiedWorkspaceFile(
    directory: File, files: WorkspaceFileClient, path: String, expected: WorkspaceFileStat?,
    progress: (Long, Long?) -> Unit, image: ArtifactCopy?, current: () -> Boolean,
    publish: suspend (InputStream, Long) -> T,
): T {
    val task = currentCoroutineContext()
    fun verify() {
        task.ensureActive()
        if (!current()) throw CancellationException()
        if (image == null && !files.canDownload) throw DshRemoteException("workspace-file/unsupported", "Unavailable")
    }
    fun report(done: Long, total: Long?) {
        verify()
        progress(done, total)
    }
    verify()
    return directory.staging { sink, source ->
        val size = if (image == null) checkNotNull(files.copyTo(path, sink, expected, progress = ::report).bytes)
            else image.copyTo(path, sink, ::report)
        sink.flush()
        verify()
        publish(source, size)
    }
}

internal fun L10n.downloadFailure(error: Exception): String = when (error) {
    is SecurityException -> stateStoragePermission
    is DshClosedException, is DshTransportException -> commonEngineUnreachable
    is DshRemoteException -> when (error.code) {
        "workspace-file/changed" -> viewArtifactChanged
        "workspace-file/too-large" -> stateFileConnectionLimit
        "workspace-file/not-found" -> stateFileMissing
        "workspace-file/unsupported", "workspace-file/not-allowed" -> stateFileReadUnsupported
        else -> commonSaveFailedRetry
    }
    else -> commonSaveFailedRetry
}

private suspend fun Context.sendFile(batch: Batch, pick: Pick): String {
    check(batch.upload.active)
    return checkNotNull(contentResolver.openInputStream(pick.uri)).use { input ->
        if (pick.bytes != null) batch.upload.upload(pick.name, pick.bytes, input)
        else cacheDir.staging { sink, source ->
            // Providers may not know a document's size. The wire requires a
            // byte count at open, so spool this one file without buffering it in RAM.
            val size = copyWorkspaceStream(input, sink, WORKSPACE_FILE_TRANSFER_LIMIT)
            batch.upload.upload(pick.name, size, source)
        }
    }
}

private fun L10n.transferFailure(error: Exception, upload: Boolean) = when ((error as? DshRemoteException)?.code) {
    "UPLOAD_INVALID_NAME" -> stateRemoteUploadNameInvalid
    "WORKSPACE_UPLOAD_TOO_LARGE" -> stateRemoteUploadTooLarge
    "WORKSPACE_UPLOAD_UNSUPPORTED" -> stateRemoteUploadUnsupported
    "UPLOAD_LIMIT" -> stateRemoteUploadLimit
    "UPLOAD_WORKSPACE_CHANGED" -> stateRemoteUploadWorkspaceChanged
    "UPLOAD_WORKSPACE_UNAVAILABLE" -> stateRemoteUploadWorkspaceUnavailable
    "workspace-file/changed" -> viewArtifactChanged
    "workspace-file/too-large" -> viewArtifactLarge
    "workspace-file/not-found" -> viewArtifactMissing
    else -> if (upload) fileUploadFailed else commonSaveFailedRetry
}

/**
 * Remembered inside a single request key. Never restore a pending picker
 * across a connection, location, or process change. A stale picker result
 * without that exact request is ignored, including when session IDs repeat.
 */
@Composable
internal fun workspaceFileActions(
    carrier: DshCarrier,
    sessionId: String,
    files: WorkspaceFileClient,
    strings: L10n,
    current: () -> Boolean,
    image: ArtifactCopy? = null,
    uploaded: () -> Unit,
): WorkspaceFileActions {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val feedback = LocalDshFeedback.current
    var fraction by remember { mutableStateOf<Float?>(null) }
    var confirmationNotice by remember { mutableStateOf<PublicDownload?>(null, referentialEqualityPolicy()) }
    var permission by remember { mutableStateOf<CompletableDeferred<Boolean>?>(null) }
    val askWrite = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val waiting = permission
        permission = null
        waiting?.complete(granted && current())
    }
    var pendingExport by remember { mutableStateOf<Export?>(null) }
    var pendingUpload by remember { mutableStateOf<WorkspaceFileUpload?>(null) }
    var confirmation by remember { mutableStateOf<Batch?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var saved by remember { mutableStateOf<SavedDocument?>(null) }
    fun idle() = current() && job == null && permission == null && pendingExport == null && pendingUpload == null && confirmation == null
    LaunchedEffect(confirmationNotice) {
        val recent = confirmationNotice ?: return@LaunchedEffect
        delay(5_000)
        if (confirmationNotice === recent) {
            if (notice == strings.chatSavedToDownloadsPath(recent.relativePath)) notice = null
            confirmationNotice = null
        }
    }
    fun transfer(block: suspend CoroutineScope.() -> Unit) {
        if (!idle()) return
        val operation = scope.launch(start = CoroutineStart.LAZY, block = block)
        job = operation
        operation.invokeOnCompletion { if (job === operation) job = null }
        operation.start()
    }
    val saveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val target = pendingExport
        pendingExport = null
        val uri = result.data?.data
        if (target != null && idle() && result.resultCode == Activity.RESULT_OK && uri != null) {
            transfer {
                try {
                    withContext(Dispatchers.IO) {
                        context.export(target, uri, files, image, current) { done, total ->
                            if (current() && job?.isActive == true) notice = if (total == null) "$done B" else "$done / $total B"
                        }
                    }
                    if (current()) {
                        saved = SavedDocument(uri, target.mime)
                        notice = strings.commonSaved
                    }
                } catch (e: CancellationException) {
                    notice = strings.commonCancelled
                    throw e
                } catch (e: Exception) {
                    notice = strings.transferFailure(e, upload = false)
                }
            }
        }
    }
    val pickLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        val upload = pendingUpload
        pendingUpload = null
        if (upload != null && uris.isNotEmpty() && idle()) {
            transfer {
                try {
                    check(upload.active && uris.size <= 32)
                    val picks = withContext(Dispatchers.IO) { uris.distinct().map { context.contentResolver.describe(it) } }
                    if (current() && upload.active) confirmation = Batch(upload, picks)
                    else notice = strings.fileUploadFailed
                } catch (e: CancellationException) {
                    notice = strings.commonCancelled
                    throw e
                } catch (e: Exception) {
                    notice = strings.transferFailure(e, upload = true)
                }
            }
        }
    }

    confirmation?.let { batch ->
        DshConfirmDialog(
            title = strings.fileUploadToHost,
            message = strings.fileUploadToHostHint + "\n\n" +
                batch.files.joinToString("\n", limit = 6) { it.name },
            confirmLabel = strings.commonConfirm,
            dismissLabel = strings.commonCancel,
            onDismiss = { confirmation = null },
            onConfirm = {
                if (confirmation === batch && current()) {
                    confirmation = null
                    transfer {
                        val sent = mutableListOf<String>()
                        try {
                            for ((index, pick) in batch.files.withIndex()) {
                                ensureActive()
                                check(current() && batch.upload.active)
                                notice = strings.fileUploadProgress(index + 1L, batch.files.size.toLong(), pick.name)
                                sent += withContext(Dispatchers.IO) { context.sendFile(batch, pick) }
                            }
                            if (current() && batch.upload.active) {
                                android.widget.Toast.makeText(context, strings.fileUploadDone(sent.joinToString()), android.widget.Toast.LENGTH_LONG).show()
                                uploaded()
                            }
                        } catch (e: CancellationException) {
                            notice = strings.commonCancelled
                            throw e
                        } catch (e: Exception) {
                            val done = if (sent.isEmpty()) "" else strings.fileUploadDone(sent.joinToString()) + "\n"
                            notice = done + strings.transferFailure(e, upload = true)
                        }
                    }
                }
            },
        )
    }

    fun launchChooser(document: SavedDocument, share: Boolean) {
        val intent = if (share) {
            Intent(Intent.ACTION_SEND).setType(document.mime).putExtra(Intent.EXTRA_STREAM, document.uri)
        } else Intent(Intent.ACTION_VIEW).setDataAndType(document.uri, document.mime)
        intent.clipData = ClipData.newRawUri(null, document.uri)
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(Intent.createChooser(intent, if (share) strings.commonShare else strings.commonOpenWith))
    }
    fun handOff(document: SavedDocument, share: Boolean) {
        if (!idle() || saved !== document) return
        try {
            launchChooser(document, share)
        } catch (_: Exception) {
            notice = strings.viewArtifactOpenFailed
        }
    }

    val upload = WorkspaceFileUpload.capture(carrier, sessionId)
    return WorkspaceFileActions(
        busy = !idle(),
        notice = notice,
        fraction = fraction,
        sendFile = if (image != null || !files.canDownload) null else ({ path, expected, share ->
            if (validWorkspaceFilePath(path)) transfer {
                saved = null
                confirmationNotice = null
                notice = strings.chatDownloading
                var staged: File? = null
                var launched = false
                try {
                    val document = withContext(Dispatchers.IO) {
                        val output = newArtifactOutput(context, path.substringAfterLast('/'))
                        staged = output
                        writeWorkspaceHandoff(files, path, expected, output, current) { done, total ->
                            fraction = if (total != null && total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else null
                        }
                        SavedDocument(FileProvider.getUriForFile(context, "${context.packageName}.files", output),
                            Export(path, expected).mime)
                    }
                    ensureActive()
                    if (!current() || !files.canDownload) throw CancellationException()
                    launchChooser(document, share)
                    launched = true
                    notice = null
                } catch (e: CancellationException) {
                    notice = strings.commonCancelled
                    throw e
                } catch (e: Exception) {
                    notice = if (e is DshException) strings.downloadFailure(e) else strings.viewArtifactOpenFailed
                } finally {
                    fraction = null
                    if (!launched) staged?.let { output ->
                        withContext(NonCancellable + Dispatchers.IO) {
                            output.delete()
                            output.parentFile?.delete()
                        }
                    }
                }
            }
        }),
        download = { path, expected ->
            val eligible = image?.canDownload(path) ?: (files.canDownload && validWorkspaceFilePath(path))
            if (idle() && eligible) transfer {
                saved = null
                confirmationNotice = null
                notice = strings.chatSavingToDownloads
                try {
                    val target = Export(path, expected)
                    val result = withContext(Dispatchers.IO) {
                        withVerifiedWorkspaceFile(context.cacheDir, files, path, expected, { done, total ->
                            fraction = if (total != null && total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else null
                        }, image, current) { source, _ ->
                            context.publishPublicDownload(source, path, target.mime,
                                current = { current() && (image?.stillReadable() ?: files.canDownload) },
                                requestWrite = {
                                    withContext(Dispatchers.Main.immediate) {
                                        if (!current() || permission != null) throw CancellationException()
                                        val pending = CompletableDeferred<Boolean>()
                                        permission = pending
                                        try {
                                            askWrite.launch(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
                                        } catch (_: Exception) {
                                            permission = null
                                            throw SecurityException("Storage request unavailable")
                                        }
                                        pending.await()
                                    }
                                })
                        }
                    }
                    ensureActive()
                    if (current()) {
                        confirmationNotice = result
                        notice = strings.chatSavedToDownloadsPath(result.relativePath)
                        feedback.emit(DshBeat.Success)
                    }
                } catch (e: CancellationException) {
                    notice = strings.commonCancelled
                    throw e
                } catch (e: Exception) {
                    if (current()) notice = strings.downloadFailure(e)
                } finally {
                    fraction = null
                }
            }
        },
        copy = { path ->
            if (idle()) {
                try {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(ClipData.newPlainText(strings.botsCopyPath, path))
                    notice = strings.commonCopied
                } catch (_: Exception) {
                    notice = strings.featuresLoadFailed
                }
            }
        },
        save = { path, expected ->
            if (idle() && files.canDownload && validWorkspaceFilePath(path)) {
                val target = Export(path, expected)
                pendingExport = target
                saved = null
                notice = null
                try {
                    saveLauncher.launch(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = target.mime
                        putExtra(Intent.EXTRA_TITLE, path.substringAfterLast('/'))
                    })
                } catch (_: Exception) {
                    pendingExport = null
                    notice = strings.commonSaveFailedRetry
                }
            }
        },
        pickUpload = if (upload == null) null else ({
            if (idle() && upload.active) {
                pendingUpload = upload
                notice = null
                try {
                    pickLauncher.launch(arrayOf("*/*"))
                } catch (_: Exception) {
                    pendingUpload = null
                    notice = strings.fileUploadFailed
                }
            }
        }),
        cancel = job?.let { active ->
            {
                if (job === active) {
                    active.cancel()
                    notice = strings.commonCancelled
                }
            }
        },
        open = saved?.let { doc -> { handOff(doc, false) } },
        share = saved?.let { doc -> { handOff(doc, true) } },
    )
}

@Composable
internal fun DownloadFileButton(strings: L10n, enabled: Boolean, download: () -> Unit) {
    IconButton(download, enabled = enabled, modifier = Modifier.testTag("workspace-download")) {
        io.github.kouzakiumi.dsh_pocket.core.design.DshGlyph(0xe02d, strings.chatSaveToDownloads, color = LocalContentColor.current)
    }
}

@Composable
internal fun WorkspaceFileProgress(actions: WorkspaceFileActions, strings: L10n) {
    val fraction = actions.fraction
    if (actions.busy && fraction != null) LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
    else if (actions.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    actions.notice?.let { Text(it, Modifier.padding(horizontal = 16.dp).testTag("workspace-notice")) }
    if (actions.cancel != null || actions.open != null) {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp)) {
            actions.cancel?.let { TextButton(onClick = it) { Text(strings.commonCancel) } }
            actions.open?.let { TextButton(onClick = it) { Text(strings.commonOpenWith) } }
            actions.share?.let { TextButton(onClick = it) { Text(strings.commonShare) } }
        }
    }
}

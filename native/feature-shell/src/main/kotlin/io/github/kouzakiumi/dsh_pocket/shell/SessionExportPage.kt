package io.github.kouzakiumi.dsh_pocket.shell

import android.Manifest
import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.*

internal fun sessionLogZipName(id: String) =
    "dsh-session-" + id.replace(Regex("[^A-Za-z0-9_-]"), "_").take(239) + ".zip"

private const val ZIP = "application/zip"

@Suppress("DEPRECATION")
internal suspend fun Context.publishDownload(file: File, mime: String = ZIP, current: () -> Boolean = { true }): String {
    check(current())
    val base = Environment.DIRECTORY_DOWNLOADS + "/DSH-Go"
    if (Build.VERSION.SDK_INT < 29) {
        val folder = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "DSH-Go")
        check(folder.mkdirs() || folder.isDirectory)
        val host = applicationContext as StandaloneChatHost
        val saved = file.inputStream().use { host.saveLegacyDownload(it, folder, file.name) }
        return saved.absolutePath
    }
    val uri = checkNotNull(contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, file.name)
        put(MediaStore.MediaColumns.MIME_TYPE, mime)
        put(MediaStore.MediaColumns.RELATIVE_PATH, base)
        put(MediaStore.MediaColumns.IS_PENDING, 1)
    }))
    try {
        checkNotNull(contentResolver.openOutputStream(uri, "w")).use { out ->
            file.inputStream().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val size = input.read(buffer)
                    if (size < 0) break
                    out.write(buffer, 0, size)
                }
            }
        }
        currentCoroutineContext().ensureActive()
        check(current())
        val ready = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
        check(contentResolver.update(uri, ready, null, null) == 1)
        return base
    } catch (error: Throwable) {
        runCatching { contentResolver.delete(uri, null, null) }
        throw error
    }
}

@Composable
internal fun SessionExportPage(
    carrier: DshCarrier, id: String, strings: L10n, back: () -> Unit, current: () -> Boolean,
) {
    val http = carrier as? HttpWsCarrier
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var busy by remember(carrier, id) { mutableStateOf(false) }
    var notice by remember(carrier, id) { mutableStateOf<String?>(null) }
    fun runExport(share: Boolean) {
        if (http == null || !current() || busy) return
        busy = true
        notice = null
        scope.launch {
            var handedOff = false
            var directory: File? = null
            val name = sessionLogZipName(id)
            try {
                val file = withContext(Dispatchers.IO) {
                    // FileProvider already shares the artifacts subtree. Give each export a separate
                    // immutable location so that another save cannot overwrite a pending share.
                    val parent = File(context.cacheDir, "artifacts/exports")
                    check(parent.mkdirs() || parent.isDirectory)
                    val unique = Files.createTempDirectory(parent.toPath(), "log-").toFile()
                    directory = unique
                    File(unique, name).also { archive ->
                        archive.outputStream().use { http.exportSessionLog(id, it) }
                    }
                }
                if (!current()) return@launch
                if (share) {
                    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
                    val intent = Intent(Intent.ACTION_SEND).setType(ZIP).putExtra(Intent.EXTRA_STREAM, uri)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    intent.clipData = ClipData.newRawUri(null, uri)
                    context.startActivity(Intent.createChooser(intent, strings.commonShare))
                    handedOff = true
                } else {
                    val location = withContext(Dispatchers.IO) { context.publishDownload(file) }
                    if (current()) notice = strings.featuresExportSavedTo(location)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (current()) notice = when (error) {
                    is DshHttpException -> if (error.statusCode == 404) strings.stateExportChatMissing else strings.stateExportFailed
                    is DshTransportException, is DshClosedException -> strings.commonEngineUnreachable
                    is SecurityException -> strings.stateStoragePermission
                    else -> strings.stateExportFailed
                }
            } finally {
                if (!handedOff) withContext(NonCancellable + Dispatchers.IO) {
                    directory?.let { File(it, name).delete(); it.delete() }
                }
                busy = false
            }
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (current()) {
            if (granted) runExport(false) else notice = strings.stateStoragePermission
        }
    }
    DshSettingsScaffold(title = strings.featuresExportTitle, onNavigateBack = back,
        backContentDescription = strings.commonBack) {
        item { Text(strings.featuresExportSubtitle, Modifier.padding(16.dp)) }
        item {
            DshSettingsSection(footer = strings.featuresExportContents) {
                if (http == null) {
                    DshSettingsRow(strings.featuresExportUnavailable, subtitle = strings.featuresExportRemoteHint, showChevron = false)
                } else {
                    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    DshSettingsRow(strings.commonShare, subtitle = strings.featuresExportShareHint, enabled = !busy,
                        modifier = Modifier.testTag("session-export-share"), onClick = { runExport(true) })
                    DshSettingsRow(strings.featuresExportSaveDownloads, subtitle = strings.featuresExportDownloadsHint,
                        enabled = !busy, modifier = Modifier.testTag("session-export-save"), onClick = {
                            if (Build.VERSION.SDK_INT < 29 && context.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                                != PackageManager.PERMISSION_GRANTED) permission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                            else runExport(false)
                        })
                }
                notice?.let { Text(it, Modifier.padding(16.dp).testTag("session-export-notice")) }
            }
        }
    }
}

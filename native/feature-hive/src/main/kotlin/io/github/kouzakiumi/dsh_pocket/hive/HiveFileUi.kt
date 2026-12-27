package io.github.kouzakiumi.dsh_pocket.hive

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage
import io.github.kouzakiumi.dsh_pocket.chat.ChatMarkdown
import io.github.kouzakiumi.dsh_pocket.chat.ChatMarkdownLabels
import io.github.kouzakiumi.dsh_pocket.core.design.DshBottomSheet
import io.github.kouzakiumi.dsh_pocket.core.platform.entry.NativeShareIntake
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Never rebind a platform picker result or a pending download to another room or login. */
internal class HiveFiles(
    val limits: HiveAttachmentLimits?,
    val files: List<HiveUpload>,
    val valid: () -> Boolean,
    val change: (List<HiveUpload>) -> Unit,
    val read: suspend (HiveDocument) -> HiveDownload,
)

internal val LocalHiveFiles = compositionLocalOf<HiveFiles?> { null }

private fun hiveSize(bytes: Long): String = if (bytes >= 1_048_576) "%.1f MB".format(bytes / 1_048_576.0)
    else ((bytes + 1023L) / 1024L).toString() + " KB"

@Composable
internal fun HiveFileTray(s: L10n, enabled: Boolean) {
    val binding = LocalHiveFiles.current ?: return
    if (binding.files.isEmpty()) return
    LazyRow(Modifier.fillMaxWidth().padding(horizontal = 12.dp).testTag("hive-tray"),
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        itemsIndexed(binding.files) { index, file ->
            InputChip(selected = false, enabled = enabled, modifier = Modifier.testTag("hive-remove-$index")
                .semantics { contentDescription = s.hiveFilesRemove(file.name) },
                onClick = { if (binding.valid()) binding.change(binding.files - file) },
                label = {
                    Text(file.name + " · " + hiveSize(file.size) + "  ×", Modifier.widthIn(max = 200.dp),
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                })
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HiveAttachKey(s: L10n, enabled: Boolean) {
    val binding = LocalHiveFiles.current ?: return
    val limits = binding.limits ?: return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var panel by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf<HiveFiles?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    fun selected(uris: List<android.net.Uri>) {
        val origin = picking ?: return
        if (uris.isEmpty() || !origin.valid()) { picking = null; return }
        val remaining = limits.maxFiles - origin.files.size
        scope.launch {
            try {
                val batch = origin.files.toMutableList()
                if (uris.size > remaining) error = s.hiveFilesTooMany(limits.maxFiles.toLong())
                for (uri in uris.take(remaining)) {
                    if (!origin.valid()) break
                    val budget = minOf(limits.maxFileBytes, limits.maxMessageBytes - batch.sumOf { it.size })
                    val file = NativeShareIntake.readFile(context, uri, budget.toInt())
                    if (file == null || file.bytes.isEmpty()) {
                        error = s.hiveFilesTooBig(hiveSize(limits.maxFileBytes))
                        continue
                    }
                    batch.add(withContext(Dispatchers.Default) { HiveUpload(file.name, file.mime, file.bytes) })
                }
                if (origin.valid()) origin.change(batch)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                error = s.hiveFilesFailed
            } finally {
                picking = null
            }
        }
    }

    val documents = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments(), ::selected)
    val images = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(), ::selected)
    fun pick(image: Boolean) {
        panel = false
        if (!binding.valid() || !enabled || picking != null) return
        picking = binding
        try {
            if (image) images.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            else documents.launch(arrayOf("*/*"))
        } catch (_: Exception) {
            picking = null
            error = s.hiveFilesFailed
        }
    }
    IconButton({
        if (binding.files.size >= limits.maxFiles) error = s.hiveFilesTooMany(limits.maxFiles.toLong())
        else panel = true
    }, enabled = enabled && picking == null, modifier = Modifier.testTag("hive-attach")
        .semantics { contentDescription = s.hiveFilesAdd }) {
        Text("+", style = MaterialTheme.typography.headlineSmall)
    }
    if (panel) DshBottomSheet(onDismissRequest = { panel = false }, title = s.hiveFilesAdd) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            TextButton({ pick(true) }, Modifier.fillMaxWidth().testTag("hive-pictures")) { Text(s.hiveFilesPictures) }
            TextButton({ pick(false) }, Modifier.fillMaxWidth().testTag("hive-files")) { Text(s.hiveFilesFiles) }
        }
    }
    error?.let { message ->
        AlertDialog(onDismissRequest = { error = null }, text = { Text(message) },
            confirmButton = { TextButton({ error = null }) { Text(s.commonClose) } })
    }
}

@Composable
internal fun HiveDocumentChip(document: HiveDocument, s: L10n) {
    val binding = LocalHiveFiles.current
    val available = binding != null && document.here
    val picture = document is HiveDocument.Said && document.file.mediaType.startsWith("image/")
    var preview by remember(document) { mutableStateOf(false) }
    var file by remember(document) { mutableStateOf<HiveDownload?>(null) }
    var failed by remember(document) { mutableStateOf(false) }
    var retry by remember(document) { mutableIntStateOf(0) }
    if (available && (preview || picture) && file == null) {
        LaunchedEffect(document, retry) {
            failed = false
            try {
                val live = checkNotNull(binding)
                val result = live.read(document)
                if (live.valid()) file = result
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failed = true
            }
        }
    }
    val loaded = file
    val name = document.name.substringAfterLast('/').substringAfterLast('\\')
    if (picture && loaded != null && loaded.mime.startsWith("image/")) {
        AsyncImage(loaded.bytes, name,
            Modifier.heightIn(max = 180.dp).widthIn(max = 240.dp).clickable { preview = true })
    } else {
        AssistChip(
            onClick = { preview = true }, enabled = available,
            modifier = Modifier.testTag("hive-document-$name"),
            label = { Text(name + " · " + if (available) hiveSize(document.size) else s.hiveFilesElsewhere,
                overflow = TextOverflow.Ellipsis, maxLines = 1) },
        )
    }
    if (available && preview) HiveFilePreview(document, loaded, failed, s, { retry++ }, { preview = false })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HiveFilePreview(
    document: HiveDocument, file: HiveDownload?, failed: Boolean, s: L10n, retry: () -> Unit, dismiss: () -> Unit,
) {
    if (file != null && file.mime in setOf("image/png", "image/jpeg", "image/gif", "image/webp")) {
        Dialog(dismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            var zoom by remember { mutableFloatStateOf(1f) }
            var offset by remember { mutableStateOf(Offset.Zero) }
            val gestures = rememberTransformableState { scale, pan, _ ->
                zoom = (zoom * scale).coerceIn(1f, 6f)
                offset = if (zoom == 1f) Offset.Zero else offset + pan
            }
            Box(Modifier.fillMaxSize().clickable(onClick = dismiss)) {
                AsyncImage(file.bytes, file.name, Modifier.fillMaxSize().transformable(gestures)
                    .graphicsLayer { scaleX = zoom; scaleY = zoom; translationX = offset.x; translationY = offset.y })
                TextButton(dismiss, Modifier.align(Alignment.TopEnd).statusBarsPadding()) { Text(s.commonClose) }
            }
        }
    } else {
        DshBottomSheet(onDismissRequest = dismiss, title = document.name.substringAfterLast('/')) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp).testTag("hive-file-view"),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(document.name + " · " + hiveSize(document.size), style = MaterialTheme.typography.labelMedium)
                when {
                    failed -> {
                        Text(if (document is HiveDocument.Made) s.roomMadeGone else s.hiveFilesFailed)
                        TextButton(retry) { Text(s.commonRetry) }
                    }
                    file == null -> CircularProgressIndicator()
                    file.mime.startsWith("text/") || file.mime == "application/json" -> {
                        val text = remember(file) { file.bytes.decodeToString() }
                        if (file.mime == "text/markdown") ChatMarkdown(text, labels = ChatMarkdownLabels.fromL10n(s))
                        else SelectionContainer { Text(text) }
                    }
                    else -> Text(s.roomMadeNoPreview)
                }
                TextButton(dismiss, Modifier.testTag("hive-file-close")) { Text(s.commonClose) }
            }
        }
    }
}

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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage
import io.github.kouzakiumi.dsh_pocket.chat.ChatGlyph
import io.github.kouzakiumi.dsh_pocket.chat.ChatMarkdown
import io.github.kouzakiumi.dsh_pocket.chat.ChatMarkdownLabels
import io.github.kouzakiumi.dsh_pocket.core.design.DshBottomSheet
import io.github.kouzakiumi.dsh_pocket.core.design.DshIcons
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsDivider
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsRow
import io.github.kouzakiumi.dsh_pocket.core.design.DshSheetGroup
import io.github.kouzakiumi.dsh_pocket.core.platform.entry.NativeShareIntake
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import io.github.kouzakiumi.dsh_pocket.chat.ChatComposerAddKey
import io.github.kouzakiumi.dsh_pocket.chat.preferHorizontalChild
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
    LazyRow(Modifier.preferHorizontalChild().fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp).testTag("hive-tray"),
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        itemsIndexed(binding.files) { index, file ->
            Box(Modifier.height(64.dp)) {
                Surface(Modifier.align(Alignment.BottomStart).padding(end = 7.dp).height(56.dp),
                    shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.primaryContainer) {
                    if (file.thumbnail != null) {
                        AsyncImage(file.thumbnail, file.name, Modifier.size(56.dp).testTag("hive-upload-image-$index"))
                    } else {
                        Column(Modifier.widthIn(max = 200.dp).padding(horizontal = 14.dp),
                            verticalArrangement = Arrangement.Center) {
                            Text(file.name, style = MaterialTheme.typography.labelMedium,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(hiveSize(file.size), style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
                // Tapping or scrolling a preview must not remove it. Only its close key does.
                FilledIconButton(
                    onClick = { if (binding.valid()) binding.change(binding.files - file) }, enabled = enabled,
                    modifier = Modifier.align(Alignment.TopEnd).minimumInteractiveComponentSize().size(24.dp).testTag("hive-remove-$index")
                        .semantics { contentDescription = s.hiveFilesRemove(file.name) },
                ) { Icon(DshIcons.Close, contentDescription = null, modifier = Modifier.size(14.dp)) }
            }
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
        val remaining = (limits.maxFiles - origin.files.size).coerceAtLeast(0)
        scope.launch {
            try {
                val batch = origin.files.toMutableList()
                if (uris.size > remaining) error = s.hiveFilesTooMany(limits.maxFiles.toLong())
                for (uri in uris.take(remaining)) {
                    if (!origin.valid()) break
                    val budget = minOf(limits.maxFileBytes, limits.maxMessageBytes - batch.sumOf { it.size })
                    if (budget <= 0) {
                        error = s.hiveFilesTooBig(hiveSize(limits.maxFileBytes))
                        break
                    }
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
    ChatComposerAddKey(s.hiveFilesAdd, "hive-attach", onPlus = if (enabled && picking == null) ({
        if (binding.files.size >= limits.maxFiles) error = s.hiveFilesTooMany(limits.maxFiles.toLong())
        else panel = true
    }) else null)
    if (panel) DshBottomSheet(onDismissRequest = { panel = false }, title = s.hiveFilesAdd) {
        DshSheetGroup {
            DshSettingsRow(s.hiveFilesPictures, Modifier.testTag("hive-pictures"),
                leading = { ChatGlyph(0xe01b) }, showChevron = false, onClick = { pick(true) })
            DshSettingsDivider()
            DshSettingsRow(s.hiveFilesFiles, Modifier.testTag("hive-files"),
                leading = { ChatGlyph(0xe01c) }, showChevron = false, onClick = { pick(false) })
        }
    }
    error?.let { message ->
        AlertDialog(onDismissRequest = { error = null }, text = { Text(message) },
            confirmButton = { TextButton({ error = null }) { Text(s.commonClose) } })
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun HiveMadeChips(task: HiveRoomTask, s: L10n, most: Int = task.made.size) {
    var showAll by remember(task.rev) { mutableStateOf(false) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        task.made.take(most).forEach { HiveDocumentChip(HiveDocument.Made(task.id, task.rev, it), s) }
        if (task.made.size > most) AssistChip(
            onClick = { showAll = true }, modifier = Modifier.testTag("hive-made-more-" + task.id),
            label = { Text("+" + (task.made.size - most)) },
        )
    }
    if (showAll) DshBottomSheet(onDismissRequest = { showAll = false }, title = task.title) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp)) {
            task.made.forEach { HiveDocumentChip(HiveDocument.Made(task.id, task.rev, it), s) }
        }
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
    if (picture && available) {
        // Reserve the final image bounds while the Host is reading it. The list keeps its scroll anchor.
        val ratio = document.file.let { f ->
            val w = f.width ?: 0
            val h = f.height ?: 0
            if (w > 0 && h > 0) (w.toFloat() / h).coerceIn(.5f, 3f) else 1.33f
        }
        Box(Modifier.width(minOf(240.dp, 180.dp * ratio)).aspectRatio(ratio)
            .testTag("hive-document-$name").clickable { preview = true }, contentAlignment = Alignment.Center) {
            when {
                loaded != null && loaded.mime.startsWith("image/") -> AsyncImage(loaded.bytes, name, Modifier.fillMaxSize())
                failed || loaded != null -> Text(name, maxLines = 2, overflow = TextOverflow.Ellipsis)
                else -> CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
            }
        }
    } else {
        AssistChip(
            onClick = { preview = true }, enabled = available || document is HiveDocument.Made,
            modifier = Modifier.widthIn(max = 220.dp).testTag("hive-document-$name"),
            label = { Text(when {
                !available -> name + " · " + s.hiveFilesElsewhere
                document is HiveDocument.Made -> name
                else -> name + " · " + hiveSize(document.size)
            }, overflow = TextOverflow.Ellipsis, maxLines = 1) },
        )
    }
    if (preview) HiveFilePreview(document, loaded.takeIf { available }, available, failed, s, { retry++ }, { preview = false })
}

@Suppress("DEPRECATION")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HiveFilePreview(
    document: HiveDocument, file: HiveDownload?, available: Boolean, failed: Boolean, s: L10n,
    retry: () -> Unit, dismiss: () -> Unit,
) {
    val clipboard = LocalClipboardManager.current
    val kind = remember(file, document) { file?.preview(document) }
    val copy = { clipboard.setText(AnnotatedString(document.name)) }
    if (file != null && kind == HivePreview.Image) {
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
                if (document is HiveDocument.Made) TextButton(copy,
                    Modifier.align(Alignment.TopStart).statusBarsPadding().testTag("hive-copy-made")) { Text(s.commonCopy) }
                TextButton(dismiss, Modifier.align(Alignment.TopEnd).statusBarsPadding().testTag("hive-file-close")) {
                    Text(s.commonClose)
                }
            }
        }
    } else {
        DshBottomSheet(onDismissRequest = dismiss, title = document.name.substringAfterLast('/').substringAfterLast('\\')) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp).testTag("hive-file-view"),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(document.name + " · " + hiveSize(document.size), Modifier.weight(1f),
                        style = MaterialTheme.typography.labelMedium)
                    if (document is HiveDocument.Made) TextButton(copy, Modifier.testTag("hive-copy-made")) { Text(s.commonCopy) }
                }
                when {
                    !available -> Text(s.hiveFilesElsewhere)
                    failed -> {
                        Text(if (document is HiveDocument.Made) s.roomMadeGone else s.hiveFilesFailed)
                        TextButton(retry, Modifier.testTag("hive-file-retry")) { Text(s.commonRetry) }
                    }
                    file == null -> CircularProgressIndicator()
                    kind == HivePreview.Text || kind == HivePreview.Markdown -> {
                        val text = remember(file) { file.bytes.decodeToString() }
                        if (kind == HivePreview.Markdown) ChatMarkdown(text, labels = ChatMarkdownLabels.fromL10n(s))
                        else SelectionContainer { Text(text, fontFamily = FontFamily.Monospace) }
                    }
                    else -> Text(s.roomMadeNoPreview)
                }
                TextButton(dismiss, Modifier.testTag("hive-file-close")) { Text(s.commonClose) }
            }
        }
    }
}

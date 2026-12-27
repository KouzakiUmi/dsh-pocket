package io.github.kouzakiumi.dsh_pocket.settings

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import io.github.kouzakiumi.dsh_pocket.chat.*
import io.github.kouzakiumi.dsh_pocket.core.design.DshBottomSheet
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsRow
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.ToolStatus
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.*

/** One catalog for the chat. Ordinary text histories do not fetch plugin settings. */
@Composable
fun WithGeneratedMedia(
    carrier: DshCarrier, sessionId: String, strings: L10n, input: ChatImageInput,
    current: () -> Boolean, canCompose: () -> Boolean, openFile: (String) -> Unit,
    revise: (String, MediaGeneration?) -> Unit, regenerate: (String) -> Unit,
    reuse: (MediaGeneration) -> Unit, content: @Composable () -> Unit,
) {
    val files = remember(WorkspaceFileOwner(carrier, sessionId)) { WorkspaceFileClient(carrier, sessionId) }
    val scope = rememberCoroutineScope()
    var models by remember(files) { mutableStateOf<List<GenerationModel>?>(null) }
    var loading by remember(files) { mutableStateOf(false) }
    val live by rememberUpdatedState(current)
    val editable by rememberUpdatedState(canCompose)
    fun refresh() {
        if (loading || !live() || !carrier.allowsEndpoint("settings/describe")) return
        loading = true
        scope.launch {
            try {
                val response = loadMediaPlugins(carrier) { live() }
                val choices = withContext(Dispatchers.Default) { generationModels(response) }
                if (live()) models = choices
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                models = null
            } finally {
                loading = false
            }
        }
    }
    val render: @Composable (ChatMediaResult) -> Unit = { card ->
        key(files, card) {
            GeneratedMediaCard(card, strings, carrier, sessionId, files, input, { live() }, { editable() },
                models, ::refresh, openFile, revise, regenerate, reuse)
        }
    }
    val visualImages = key(files) { rememberVisualImageActions(strings, current) }
    val mermaid = key(files) { rememberMermaidPreview(strings, current) }
    CompositionLocalProvider(LocalMediaCard provides render, LocalVisualImageActions provides visualImages,
        LocalMermaidPreview provides mermaid, content = content)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GeneratedMediaCard(
    card: ChatMediaResult, s: L10n, carrier: DshCarrier, sessionId: String, files: WorkspaceFileClient,
    input: ChatImageInput, current: () -> Boolean, canCompose: () -> Boolean, models: List<GenerationModel>?,
    refresh: () -> Unit, openFile: (String) -> Unit, revise: (String, MediaGeneration?) -> Unit,
    regenerate: (String) -> Unit, reuse: (MediaGeneration) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val revisions = remember { mutableMapOf<String, WorkspaceFileStat>() }
    var menu by remember { mutableStateOf(false) }
    var details by remember { mutableStateOf<String?>(null) }
    var viewer by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    val description = card.description(s)
    val prompt = card.prompt
    val copy = card.revised ?: prompt
    val live by rememberUpdatedState(current)
    val editable by rememberUpdatedState(canCompose)
    fun work(error: String, action: suspend () -> Unit) {
        if (busy || !live()) return
        busy = true
        note = null
        scope.launch {
            try {
                action()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                if (live()) note = when ((failure as? DshRemoteException)?.code) {
                    "workspace-file/changed" -> s.viewArtifactChanged
                    "workspace-file/not-found" -> s.mediaFileGone
                    "workspace-file/too-large" -> s.viewArtifactLarge
                    else -> error
                }
            } finally {
                busy = false
            }
        }
    }
    fun deliver(dest: MediaDestination, paths: List<String> = card.files) {
        val save = dest == MediaDestination.Gallery
        work(if (save) s.chatImageSaveFailed else s.chatShareFailed) {
            note = s.chatDownloading
            deliverMedia(context, files, paths, dest, if (dest == MediaDestination.Open) s.commonOpenWith else s.commonShare,
                { live() }, revisions.toMap()) { done, total ->
                if (total != null && total > 0) note = s.chatDownloadingPercent(done * 100L / total)
            }
            note = when {
                !save -> null
                card.firstVideo != null -> s.mediaSavedFilesCount(paths.size.toLong())
                paths.size == 1 -> s.chatImageSavedToPhotos
                else -> s.mediaSavedCount(paths.size.toLong())
            }
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted && live()) deliver(MediaDestination.Gallery) else note = s.chatImageSaveFailed
    }
    fun save() {
        val access = Manifest.permission.WRITE_EXTERNAL_STORAGE
        if (Build.VERSION.SDK_INT < 29 && context.checkSelfPermission(access) != PackageManager.PERMISSION_GRANTED)
            permission.launch(access)
        else deliver(MediaDestination.Gallery)
    }
    fun modify(path: String, video: Boolean) {
        if (!editable() || input.busy) return
        val candidates = models.orEmpty().filter { it.video == video && it.supportsInput }
        val target = candidates.firstOrNull { it.id == card.request.model && it.provider == card.request.provider }
            ?: candidates.firstOrNull() ?: return
        val selected = listOf(target).fitMedia(ChatMediaResult(video, ToolStatus.SUCCEEDED, emptyList())) ?: return
        val version = revisions[path]
        work(s.chatReadImageFailed) {
            val added = input.receiveGenerated(path.substringAfterLast('/'), load = {
                withContext(Dispatchers.IO) {
                    val out = ByteArrayOutputStream()
                    files.copyTo(path, out, expected = version, limit = 20L * 1024 * 1024) { _, _ ->
                        ensureActive()
                        if (!live()) throw CancellationException()
                    }
                    out.toByteArray()
                }
            }, current = { live() && editable() })
            if (added && editable()) reuse(selected) else note = s.chatReadImageFailed
        }
    }
    fun retry() {
        if (prompt == null || !editable()) return
        work(s.chatRegenerateFailed) {
            // Re-read before sending. A service may have been removed since this result was rendered.
            val catalog = try {
                if (carrier.allowsEndpoint("settings/describe")) loadMediaPlugins(carrier) { live() } else emptyList()
            } catch (cancel: CancellationException) { throw cancel } catch (_: Exception) { emptyList() }
            val selected = generationModels(catalog).fitMedia(card)
            if (live() && editable()) {
                if (selected == null || selected.problem(prompt, 0, s) != null) revise(prompt, selected)
                else regenerate(selected.header + "\n" + prompt)
            }
        }
    }
    val editableImage = models.orEmpty().any { !it.video && it.supportsInput }
    val animate = models.orEmpty().any { it.video && it.supportsInput }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(description, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (card.status == ToolStatus.RUNNING) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (card.files.isNotEmpty()) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(card.files, key = { it }) { path ->
                    MediaPreview(path, files, s, { live() }, { revisions[path] = it }) {
                        if (live()) { viewer = path; refresh() }
                    }
                }
            }
        }
        if (card.status != ToolStatus.RUNNING) Row(verticalAlignment = Alignment.CenterVertically) {
            if (card.files.isNotEmpty()) {
                IconButton(onClick = ::save, enabled = !busy) { ChatGlyph(0xe02d, s.chatSaveToPhotos) }
                IconButton(onClick = { deliver(MediaDestination.Share) }, enabled = !busy) { ChatGlyph(0xe020, s.commonShare) }
            }
            if (prompt != null) IconButton(onClick = ::retry, enabled = !busy && canCompose()) {
                ChatGlyph(0xe024, s.mediaRegenerate)
            }
            IconButton(onClick = { menu = true; refresh() }, enabled = !busy) { ChatGlyph(0xe004, s.commonMore) }
            if (busy) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
        }
        note?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    }
    if (menu) DshBottomSheet({ menu = false }, title = s.mediaAiGenerated, closeContentDescription = s.commonClose) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            if (prompt != null) Text(prompt, maxLines = 3, overflow = TextOverflow.Ellipsis)
            card.firstImage?.let { path ->
                if (editableImage && canCompose()) DshSettingsRow(s.mediaEdit, onClick = { menu = false; modify(path, false) })
                if (animate && canCompose()) DshSettingsRow(s.mediaMakeVideo, onClick = { menu = false; modify(path, true) })
            }
            if (copy != null) DshSettingsRow(s.mediaCopyPrompt, onClick = {
                menu = false
                clipboard.setText(AnnotatedString(copy))
                note = s.commonCopied
            })
            card.files.firstOrNull()?.let { path ->
                DshSettingsRow(s.mediaShowInFiles, onClick = { menu = false; if (live()) openFile(path) })
            }
            card.firstVideo?.let { path ->
                DshSettingsRow(s.mediaOpenElsewhere, onClick = { menu = false; deliver(MediaDestination.Open, listOf(path)) })
            }
            DshSettingsRow(s.commonDetails, onClick = { menu = false; details = card.files.firstOrNull().orEmpty() })
        }
    }
    viewer?.let { path ->
        ChatMediaViewer(carrier, sessionId, card, path, s, { live() }, onDismiss = { viewer = null },
            onEdit = if (editableImage && canCompose()) ({ image -> viewer = null; modify(image, false) }) else null,
            onDetails = { file -> details = file }, revisions = revisions)
    }
    details?.let { selected ->
        DshBottomSheet({ details = null }, title = s.commonDetails, closeContentDescription = s.commonClose) {
            SelectionContainer {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(description)
                    with(card.request) {
                        (label ?: model)?.let { Text(s.mediaDetailModel + "\n" + it) }
                        val values = listOfNotNull(ratio, detail, amount?.let {
                            if (card.video) s.mediaSeconds(it.toLong()) else s.mediaCount(it.toLong())
                        })
                        if (values.isNotEmpty()) Text(values.joinToString(" · "))
                    }
                    prompt?.let { Text(s.mediaOriginalPrompt(it)) }
                    card.revised?.takeIf { it != prompt }?.let { Text(it) }
                    if (selected.isNotBlank()) Text(s.mediaDetailFile + "\n" + selected)
                }
            }
        }
    }
}

@Composable
private fun MediaPreview(
    path: String, files: WorkspaceFileClient, s: L10n, current: () -> Boolean,
    revision: (WorkspaceFileStat) -> Unit, open: () -> Unit,
) {
    val video = generatedVideo(path)
    var attempt by remember { mutableIntStateOf(0) }
    var bytes by remember { mutableStateOf<ByteArray?>(null) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(files, path, attempt) {
        if (!video && current()) {
            failed = false
            bytes = null
            try {
                val preview = files.preview(path)
                if (current()) {
                    revision(preview.stat)
                    bytes = preview.data
                }
            } catch (cancel: CancellationException) { throw cancel } catch (_: Exception) { failed = true }
        }
    }
    Box(Modifier.width(244.dp).height(196.dp).clip(RoundedCornerShape(16.dp))
        .background(MaterialTheme.colorScheme.surfaceVariant).clickable(onClick = open),
        contentAlignment = Alignment.Center) {
        when {
            video -> Text(s.mediaVideoPlay + "\n" + path.substringAfterLast('/'), Modifier.padding(12.dp))
            failed -> TextButton(onClick = { attempt++ }) { Text(s.mediaImageReload) }
            bytes == null -> CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
            else -> AsyncImage(bytes, path.substringAfterLast('/'), Modifier.fillMaxSize(), onError = { failed = true })
        }
    }
}

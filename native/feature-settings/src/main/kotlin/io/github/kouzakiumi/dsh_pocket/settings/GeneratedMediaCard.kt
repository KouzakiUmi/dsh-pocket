package io.github.kouzakiumi.dsh_pocket.settings

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import io.github.kouzakiumi.dsh_pocket.chat.*
import io.github.kouzakiumi.dsh_pocket.core.design.DshBottomSheet
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsRow
import io.github.kouzakiumi.dsh_pocket.core.design.DshSheetGroup
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.ToolStatus
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToLong
import kotlinx.coroutines.*

/** One catalog for the chat. Ordinary text histories do not fetch plugin settings. */
@NonSkippableComposable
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
    val owner = remember(files) { AtomicBoolean(true) }
    DisposableEffect(owner) { onDispose { owner.set(false) } }
    val connected by rememberUpdatedState(current)
    val writable by rememberUpdatedState(canCompose)
    fun live() = owner.get() && connected()
    fun editable() = live() && writable()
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
            val verified = remember(card) { card.verifiedMedia() }
            GeneratedMediaCard(verified, strings, carrier, sessionId, files, input, { live() }, { editable() },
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
    val prompt = card.prompt
    val copy = card.revised ?: prompt
    val stillCurrent by rememberUpdatedState(current)
    fun live() = scope.isActive && stillCurrent()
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
    fun showFile(path: String) {
        if (!live() || busy || (!menu && details != path) || mediaViewerPaths(card, path).isEmpty()) return
        menu = false
        details = null
        viewer = null
        openFile(path)
    }
    fun copyPrompt() {
        if (!live() || copy == null) return
        menu = false
        clipboard.setText(AnnotatedString(copy))
        note = s.commonCopied
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        MediaBatchGrid(card, s) { path, frame ->
            MediaPreview(path, card.fileInfo[path], files, s, { live() }, { revisions[path] = it }, frame) {
                if (live()) { viewer = path; refresh() }
            }
        }
        MediaResultLine(card, s)
        if (card.status != ToolStatus.RUNNING) Row(verticalAlignment = Alignment.CenterVertically) {
            if (card.files.isNotEmpty()) {
                IconButton(onClick = ::save, enabled = !busy) { ChatGlyph(0xe02d, s.chatSaveToPhotos) }
                IconButton(onClick = { deliver(MediaDestination.Share) }, enabled = !busy) { ChatGlyph(0xe020, s.commonShare) }
            }
            if (prompt != null) IconButton(onClick = ::retry, enabled = !busy && canCompose()) {
                ChatGlyph(0xe024, s.mediaRegenerate)
            }
            IconButton(onClick = { if (live()) { menu = true; refresh() } }, enabled = !busy,
                modifier = Modifier.testTag("generated-media-more")) { ChatGlyph(0xe004, s.commonMore) }
            if (busy) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
        }
        note?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    }
    if ((menu || details != null || viewer != null) && !live()) {
        SideEffect { menu = false; details = null; viewer = null }
        return
    }
    if (menu) DshBottomSheet({ menu = false }, title = s.mediaAiGenerated, closeContentDescription = s.commonClose) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            if (prompt != null) Text(prompt, maxLines = 3, overflow = TextOverflow.Ellipsis)
            card.firstImage?.let { path ->
                if (editableImage && canCompose()) DshSettingsRow(s.mediaEdit, onClick = { menu = false; modify(path, false) })
                if (animate && canCompose()) DshSettingsRow(s.mediaMakeVideo, onClick = { menu = false; modify(path, true) })
            }
            if (copy != null) DshSettingsRow(s.mediaCopyPrompt, onClick = ::copyPrompt)
            card.files.firstOrNull()?.let { path ->
                DshSettingsRow(s.mediaShowInFiles, onClick = { showFile(path) })
            }
            card.firstVideo?.let { path ->
                DshSettingsRow(s.mediaOpenElsewhere, onClick = { menu = false; deliver(MediaDestination.Open, listOf(path)) })
            }
            DshSettingsRow(s.commonDetails, onClick = {
                if (live()) { menu = false; details = card.files.firstOrNull().orEmpty() }
            })
        }
    }
    viewer?.let { path ->
        ChatMediaViewer(carrier, sessionId, card, path, s, { live() }, onDismiss = { viewer = null },
            onEdit = if (editableImage && canCompose()) ({ image -> viewer = null; modify(image, false) }) else null,
            onDetails = { file -> if (live() && file in card.files) details = file }, revisions = revisions)
    }
    details?.let { selected ->
        DshBottomSheet({ details = null }, title = s.commonDetails, closeContentDescription = s.commonClose) {
            MediaResultDetails(card, selected, s, ::copyPrompt, ::showFile)
        }
    }
}

/** Files originate in ChatTimelineModel. Apply the same final gate as the full-screen viewer
 * before presenting any thumbnail, export or workspace action, even on restored cards. */
internal fun ChatMediaResult.verifiedMedia(): ChatMediaResult {
    val paths = files.distinct().filter { mediaViewerPaths(this, it).isNotEmpty() }
    return if (paths == files && fileInfo.keys.all { it in paths }) this
    else copy(files = paths, fileInfo = fileInfo.filterKeys { it in paths })
}

private fun ChatMediaResult.estimatedCost(s: L10n) = cost?.let {
    // The request receipt is a batch total, not the current catalogue's per-unit price.
    s.mediaCostEstimate(GenerationPrice(it.estimate, it.currency, perSecond = false).format())
}

internal fun ChatMediaFile.clip() = duration?.let { mediaVideoTime(it.roundToLong() * 1000L) }

internal fun ChatMediaResult.metaTail(s: L10n): List<String> = buildList {
    val done = status == ToolStatus.SUCCEEDED
    val amount = request.amount
    if (video) {
        if (!done && amount != null) add(s.mediaSeconds(amount.toLong()))
        request.detail?.let { add(it) }
    } else {
        if (!done && amount != null) add(s.mediaCount(amount.toLong())) else request.ratio?.let { add(it) }
        if (done && amount != null && files.size < amount) add(s.mediaPartial(files.size.toLong(), amount.toLong()))
    }
    if (done) estimatedCost(s)?.let { add(it) }
}

@Composable
private fun MediaResultLine(card: ChatMediaResult, s: L10n) {
    val lead = s.mediaAiGenerated.takeIf { card.status == ToolStatus.SUCCEEDED }
    val model = card.request.label ?: card.request.model
    val tail = card.metaTail(s)
    if (lead == null && model == null && tail.isEmpty()) return
    val style = MaterialTheme.typography.bodySmall
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val width = constraints.maxWidth
        val text = remember(width, lead, model, tail, style, measurer) {
            fun line(label: String?) = (listOfNotNull(lead, label) + tail).joinToString(" · ")
            fun fits(value: String) = measurer.measure(value, style, softWrap = false, maxLines = 1).size.width <= width
            var result = line(model)
            if (model != null && !fits(result)) {
                // Keep the AI label and receipt when a long model would otherwise displace them.
                result = line(null)
                var low = 1
                var high = model.codePointCount(0, model.length) - 1
                while (low <= high) {
                    val mid = (low + high) / 2
                    val short = line(model.take(model.offsetByCodePoints(0, mid)).trimEnd() + "…")
                    if (fits(short)) {
                        result = short
                        low = mid + 1
                    } else high = mid - 1
                }
            }
            result
        }
        Text(text, style = style, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
            softWrap = false, overflow = TextOverflow.Clip)
    }
}

@Composable
private fun MediaResultDetails(
    card: ChatMediaResult, selected: String, s: L10n, copy: () -> Unit, openFile: (String) -> Unit,
) {
    val path = selected.takeIf { it in card.files }
    val item = path?.let { card.fileInfo[it] }
    val shown = (card.revised ?: card.prompt)?.trim()?.takeIf { it.isNotEmpty() }
    val original = card.prompt?.trim()?.takeIf { it.isNotEmpty() && it != shown }
    val marks = with(card.provenance) {
        listOfNotNull(s.mediaProvenanceC2pa.takeIf { c2pa }, s.mediaProvenanceImplicit.takeIf { implicitLabel },
            s.mediaProvenanceVisible.takeIf { visibleMark })
    }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (shown != null) DshSheetGroup {
            var whole by remember(selected, shown) { mutableStateOf(false) }
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
                Text(shown, Modifier.fillMaxWidth().testTag("generated-media-description").clickable {
                    whole = !whole
                }, maxLines = if (whole) Int.MAX_VALUE else 6, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodyMedium)
                if (original != null) Text(s.mediaOriginalPrompt(original), Modifier.padding(top = 4.dp),
                    maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = copy, modifier = Modifier.align(Alignment.End).testTag("generated-media-copy")) {
                    Text(s.mediaCopyPrompt)
                }
            }
        }
        val model = card.request.label ?: card.request.model
        val cost = card.estimatedCost(s)
        if (card.status != ToolStatus.SUCCEEDED) {
            Text((listOf(card.description(s)) + card.metaTail(s)).joinToString(" · "), Modifier.padding(horizontal = 16.dp))
        }
        if (model != null || path != null || cost != null || marks.isNotEmpty()) DshSheetGroup {
            SelectionContainer {
                Column {
                    if (model != null) MediaDetailRow(s.mediaDetailModel, model)
                    val width = item?.width
                    val height = item?.height
                    if (width != null && height != null) MediaDetailRow(s.mediaDetailSize, "$width × $height")
                    item?.clip()?.let { MediaDetailRow(s.mediaParamDuration, it) }
                    if (cost != null) MediaDetailRow(s.mediaDetailCost, cost)
                    if (marks.isNotEmpty()) MediaDetailRow(s.mediaDetailProvenance, marks.joinToString(" · "))
                }
            }
            if (path != null) MediaDetailRow(s.mediaDetailFile, path.substringAfterLast('/'),
                Modifier.testTag("generated-media-file")) { openFile(path) }
        }
    }
}

@Composable
private fun MediaDetailRow(title: String, value: String, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null) {
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val stack = measurer.measure(value, MaterialTheme.typography.bodyMedium, softWrap = false).size.width >
            constraints.maxWidth * .55f
        DshSettingsRow(title, modifier, value = if (stack) null else value, subtitle = if (stack) value else null,
            onClick = onClick)
    }
}

/** media_format.dart uses the first known size, then the request, then the media kind. */
internal fun ChatMediaResult.batchAspect(): Float {
    for (path in files) {
        val item = fileInfo[path] ?: continue
        val w = item.width ?: continue
        val h = item.height ?: continue
        if (w > 0 && h > 0) return w.toFloat() / h
    }
    val sides = request.ratio?.split(':')
    if (sides?.size == 2) {
        val w = sides[0].trim().toFloatOrNull()
        val h = sides[1].trim().toFloatOrNull()
        if (w != null && h != null && w > 0f && h > 0f) {
            val ratio = w / h
            if (ratio.isFinite() && ratio > 0f) return ratio
        }
    }
    return if (video) 16f / 9f else 1f
}

/** Flutter media_grid.dart geometry in dp. Fit the cells under the window cap while keeping gaps fixed. */
internal fun mediaGridCells(count: Int, aspect: Float, width: Float, windowHeight: Float): List<Rect> {
    val n = count.coerceIn(1, 4)
    val a = aspect.takeIf { it.isFinite() && it > 0 } ?: 1f
    val cap = minOf(480f, windowHeight * .6f)
    val gap = minOf(4f, width / 4f, cap / 6f)
    fun cell(x: Float, y: Float, height: Float) = Rect(x, y, x + height * a, y + height)
    return when {
        n == 1 || n < 4 && a >= 1.25f -> {
            val h = minOf(width / a, (cap - gap * (n - 1)) / n)
            List(n) { cell(0f, it * (h + gap), h) }
        }
        n == 3 -> {
            // Two small right cells plus one gap share the height of the left cell.
            val h = minOf(((width - gap) / a - gap) / 3, (cap - gap) / 2)
            val right = a * (h * 2 + gap) + gap
            listOf(cell(0f, 0f, h * 2 + gap), cell(right, 0f, h), cell(right, h + gap, h))
        }
        else -> {
            val h = minOf((width - gap) / 2 / a, if (n == 2) cap else (cap - gap) / 2)
            List(n) { cell((it % 2) * (h * a + gap), (it / 2) * (h + gap), h) }
        }
    }
}

@Composable
private fun MediaBatchGrid(card: ChatMediaResult, s: L10n, preview: @Composable (String, Modifier) -> Unit) {
    val config = LocalConfiguration.current
    val height = config.screenHeightDp.toFloat().takeIf { it > 0 } ?: 800f
    val aspect = remember(card) { card.batchAspect() }
    val requested = if (card.video) 1 else card.request.amount ?: 1
    val count = maxOf(requested, card.files.size).coerceIn(1, 4)
    val colors = DshThemeTokens.colors
    val surfaces = DshThemeTokens.surfaces
    val placeholderBg = if (surfaces.hasWallpaper) colors.codeWellHeader.copy(alpha = 0.72f) else colors.codeWellHeader
    val placeholderBorder = if (surfaces.hasWallpaper) colors.codeWellBorder.copy(alpha = 0.55f) else colors.codeWellBorder
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val width = if (constraints.hasBoundedWidth) maxWidth.value else config.screenWidthDp.toFloat()
        val cells = remember(count, aspect, width, height) { mediaGridCells(count, aspect, width, height) }
        val gridWidth = cells.maxOf { it.right }
        val gridHeight = cells.maxOf { it.bottom }
        val bounds = Modifier.size(gridWidth.dp, gridHeight.dp)
        if (card.files.isEmpty()) {
            Box(bounds.clip(RoundedCornerShape(20.dp)).background(placeholderBg),
                contentAlignment = Alignment.Center) {
                Column(Modifier.padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(card.description(s), color = colors.textTertiary, style = MaterialTheme.typography.labelMedium)
                    if (card.status == ToolStatus.RUNNING) LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            }
        } else {
            val batch: @Composable (List<String>) -> Unit = { paths ->
                Box(bounds.testTag("generated-media-grid")) {
                    cells.forEachIndexed { i, rect ->
                        val left = rect.left < .5f
                        val top = rect.top < .5f
                        val right = gridWidth - rect.right < .5f
                        val bottom = gridHeight - rect.bottom < .5f
                        fun radius(outside: Boolean) = if (outside) 20.dp else 8.dp
                        val shape = RoundedCornerShape(radius(left && top), radius(right && top),
                            radius(right && bottom), radius(left && bottom))
                        val frame = Modifier.absoluteOffset(rect.left.dp, rect.top.dp).size(rect.width.dp, rect.height.dp)
                            .clip(shape).background(placeholderBg)
                        val path = paths.getOrNull(i)
                        if (path != null) key(path) { preview(path, frame) }
                        else if (card.files.size <= 4) Box(frame.border(.5.dp, placeholderBorder, shape),
                            contentAlignment = Alignment.Center) {
                            Text(s.mediaNotGenerated, color = colors.textTertiary, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
            if (card.files.size <= 4) batch(card.files)
            else {
                // Non-standard batches can exceed the four-result picker. Keep later files reachable
                // without starting all of their workspace downloads in the same frame.
                LazyRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(card.files.chunked(4), key = { it.first() }) { paths ->
                        Box(Modifier.width(width.dp)) { batch(paths) }
                    }
                }
            }
        }
    }
}

@Composable
private fun MediaPreview(
    path: String, info: ChatMediaFile?, files: WorkspaceFileClient, s: L10n, current: () -> Boolean,
    revision: (WorkspaceFileStat) -> Unit, frame: Modifier, open: () -> Unit,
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
    Box(frame.clickable(onClick = open), contentAlignment = Alignment.Center) {
        when {
            video -> Text(listOfNotNull(s.mediaVideoPlay, info?.clip()).joinToString(" · ") +
                "\n" + path.substringAfterLast('/'), Modifier.padding(12.dp))
            failed -> TextButton(onClick = { attempt++ }) { Text(s.mediaImageReload) }
            bytes == null -> CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
            else -> AsyncImage(bytes, path.substringAfterLast('/'), Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop, onError = { failed = true })
        }
    }
}

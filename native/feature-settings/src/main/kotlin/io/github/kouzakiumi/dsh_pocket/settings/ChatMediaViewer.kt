package io.github.kouzakiumi.dsh_pocket.settings

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import io.github.kouzakiumi.dsh_pocket.chat.ChatGlyph
import io.github.kouzakiumi.dsh_pocket.chat.ChatMediaResult
import io.github.kouzakiumi.dsh_pocket.chat.ZoomableMediaImage
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.ToolStatus
import java.io.File
import kotlinx.coroutines.*

/** Videos have their own playback route. A swipe in the picture gallery must never start audio. */
internal fun mediaViewerPaths(media: ChatMediaResult, initial: String): List<String> {
    if (media.status != ToolStatus.SUCCEEDED || initial !in media.files) return emptyList()
    val paths = media.files.distinct().filter {
        validWorkspaceFilePath(it) && ':' !in it.substringBefore('/') && !it.startsWith("~/") &&
            (if (generatedVideo(initial)) it == initial else workspaceFileKind(it) == WorkspaceFileKind.Image)
    }
    return if (initial in paths) paths else emptyList()
}

// Credential changes must reach WorkspaceFileOwner even for structurally equal carriers.
@NonSkippableComposable
@Composable
fun ChatMediaViewer(
    carrier: DshCarrier, sessionId: String, media: ChatMediaResult, initial: String,
    strings: L10n, current: () -> Boolean, onDismiss: () -> Unit,
    onEdit: ((String) -> Unit)? = null, onDetails: ((String) -> Unit)? = null,
    revisions: MutableMap<String, WorkspaceFileStat>? = null,
) {
    val owner = WorkspaceFileOwner(carrier, sessionId)
    val opened = remember { owner }
    val live by rememberUpdatedState(current)
    val paths = remember(media, initial) { mediaViewerPaths(media, initial) }
    if (opened != owner || sessionId.isBlank() || paths.isEmpty() || !live()) {
        // Close as soon as the old dialog leaves composition. A short-lived replacement
        // must not cancel a queued dismissal and bring the old viewer back.
        val closed = remember { java.util.concurrent.atomic.AtomicBoolean() }
        SideEffect { if (closed.compareAndSet(false, true)) onDismiss() }
        return
    }
    val files = remember(opened) { WorkspaceFileClient(opened.carrier, opened.sessionId) }
    key(paths, initial) {
        val pinned = remember { revisions?.toMutableMap() ?: mutableMapOf() }
        Dialog(onDismissRequest = onDismiss, properties = DialogProperties(
            usePlatformDefaultWidth = false, decorFitsSystemWindows = false,
        )) {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Surface(Modifier.fillMaxSize().testTag("chat-media-viewer"), color = Color.Black, contentColor = Color.White) {
                    MediaPages(paths, initial, files, strings, media.revised ?: media.prompt, { live() },
                        onDismiss, onEdit, onDetails, pinned) { path, stat -> revisions?.put(path, stat) }
                }
            }
        }
    }
}

private data class ViewerFile(val path: String, val stat: WorkspaceFileStat)

@Composable
private fun MediaPages(
    paths: List<String>, initial: String, files: WorkspaceFileClient, s: L10n, prompt: String?,
    current: () -> Boolean, dismiss: () -> Unit, edit: ((String) -> Unit)?, details: ((String) -> Unit)?,
    pinned: MutableMap<String, WorkspaceFileStat>, update: (String, WorkspaceFileStat) -> Unit,
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val pager = rememberPagerState(initialPage = paths.indexOf(initial)) { paths.size }
    val video = generatedVideo(initial)
    val path = paths[pager.currentPage]
    val title = if (paths.size == 1) path.substringAfterLast('/') else s.mediaPageOf(pager.currentPage + 1L, paths.size.toLong())
    val visible = remember { mutableStateMapOf<String, WorkspaceFileStat>() }
    val selected = visible[path]?.let { ViewerFile(path, it) }
    val live by rememberUpdatedState(current)
    val messages = remember { SnackbarHostState() }
    var chrome by remember { mutableStateOf(true) }
    var zoomed by remember(path) { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<ViewerFile?>(null) }
    val enabled = !busy && pending == null && !pager.isScrollInProgress

    fun deliver(file: ViewerFile, destination: MediaDestination) {
        fun valid() = live() && file.path == paths[pager.currentPage] && visible[file.path] == file.stat
        if (busy || !valid()) return
        busy = true
        scope.launch {
            val notice = try {
                deliverMedia(context, files, listOf(file.path), destination,
                    if (destination == MediaDestination.Open) s.commonOpenWith else s.commonShare,
                    current = ::valid, expected = mapOf(file.path to file.stat)) { _, _ -> }
                if (destination == MediaDestination.Gallery) s.chatImageSavedToPhotos else null
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                s.mediaFailure(failure, when (destination) {
                    MediaDestination.Open -> s.viewArtifactOpenFailed
                    MediaDestination.Share -> s.chatShareFailed
                    MediaDestination.Gallery -> if (video) s.mediaVideoSaveFailed else s.chatImageSaveFailed
                })
            } finally {
                busy = false
            }
            if (notice != null && valid()) messages.showSnackbar(notice)
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val saved = pending
        pending = null
        if (saved != null && saved == selected && live()) {
            if (granted) deliver(saved, MediaDestination.Gallery)
            else scope.launch {
                if (messages.showSnackbar(s.chatImageStorageDenied, s.chatGoToSettings) == SnackbarResult.ActionPerformed && live()) {
                    runCatching {
                        context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + context.packageName)))
                    }
                }
            }
        }
    }
    fun save(file: ViewerFile) {
        if (!live() || !enabled) return
        val access = Manifest.permission.WRITE_EXTERNAL_STORAGE
        if (Build.VERSION.SDK_INT < 29 && context.checkSelfPermission(access) != PackageManager.PERMISSION_GRANTED) {
            pending = file
            permission.launch(access)
        } else deliver(file, MediaDestination.Gallery)
    }
    Box(Modifier.fillMaxSize()) {
        HorizontalPager(
            pager, Modifier.fillMaxSize().testTag("media-pager"),
            userScrollEnabled = !video && !zoomed && !busy && pending == null,
            key = { paths[it] },
        ) { i ->
            val item = paths[i]
            val modifier = if (video) Modifier.safeDrawingPadding().padding(top = 56.dp, bottom = 12.dp) else Modifier
            Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                ViewerPage(item, s, files, { live() }, pinned, enabled, { chrome = !chrome },
                    { if (item == path) zoomed = it }, {
                    if (selected != null && item == selected.path) deliver(selected, MediaDestination.Open)
                }) { stat ->
                    if (stat == null) visible.remove(item)
                    else {
                        visible[item] = stat
                        update(item, stat)
                    }
                }
            }
        }
        if (chrome) {
            Row(
                Modifier.align(Alignment.TopCenter).safeDrawingPadding().fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                MediaKey(0xe000, s.commonBack, enabled = true, onClick = dismiss)
                Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (busy) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                else MediaKey(0xe02d, s.chatSaveToPhotos, enabled && selected != null) { selected?.let(::save) }
                if (!video) MediaKey(0xe020, s.commonShare, enabled && selected != null) {
                    if (selected != null) deliver(selected, MediaDestination.Share)
                }
            }
            if (!video && (edit != null || !prompt.isNullOrBlank() || details != null)) Column(
                Modifier.align(Alignment.BottomCenter).safeDrawingPadding().padding(12.dp)
                .widthIn(max = 400.dp).fillMaxWidth()) {
                Text(s.mediaAiGenerated, Modifier.background(Color.Black.copy(alpha = .55f), CircleShape)
                    .padding(horizontal = 10.dp, vertical = 4.dp), style = MaterialTheme.typography.labelSmall)
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth().height(52.dp).background(Color(0xe6242424), CircleShape)) {
                    if (edit != null) MediaAction(0xe025, s.mediaEdit, enabled && selected != null) {
                        if (selected != null && live() && selected.path == paths[pager.currentPage]) {
                            pinned[path]?.let { update(path, it) }
                            dismiss()
                            edit(path)
                        }
                    }
                    if (!prompt.isNullOrBlank()) MediaAction(0xe01e, s.mediaCopyPrompt, enabled) {
                        if (live()) {
                            clipboard.setText(AnnotatedString(prompt))
                            scope.launch { messages.showSnackbar(s.commonCopied) }
                        }
                    }
                    if (details != null) MediaAction(0xe062, s.commonDetails, enabled) { if (live()) details(path) }
                }
            }
        }
        SnackbarHost(messages, Modifier.align(Alignment.BottomCenter).safeDrawingPadding().padding(bottom = 104.dp))
    }
}

@Composable
private fun MediaKey(icon: Int, title: String, enabled: Boolean, onClick: () -> Unit) {
    IconButton(modifier = Modifier.background(Color.Black.copy(alpha = .55f), CircleShape),
        enabled = enabled, onClick = onClick) { ChatGlyph(icon, title, color = LocalContentColor.current) }
}

@Composable
private fun RowScope.MediaAction(icon: Int, title: String, enabled: Boolean, onClick: () -> Unit) {
    Column(Modifier.weight(1f).fillMaxHeight().clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        ChatGlyph(icon, size = 20)
        Spacer(Modifier.height(2.dp))
        Text(title, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

private fun L10n.mediaFailure(failure: Exception, fallback: String) = when ((failure as? DshRemoteException)?.code) {
    "workspace-file/changed" -> viewArtifactChanged
    "workspace-file/not-found" -> mediaFileGone
    "workspace-file/not-allowed" -> botsFolderRefused
    "workspace-file/too-large" -> viewArtifactLarge
    else -> fallback
}

@Composable
internal fun MediaLoading(label: String?, fraction: Float? = null) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        if (fraction == null) CircularProgressIndicator()
        else CircularProgressIndicator(progress = { fraction })
        if (label != null) Text(label, Modifier.padding(top = 16.dp))
    }
}

@Composable
private fun ViewerPage(
    path: String, s: L10n, files: WorkspaceFileClient, current: () -> Boolean,
    pinned: MutableMap<String, WorkspaceFileStat>, enabled: Boolean, tap: () -> Unit,
    onZoomChanged: (Boolean) -> Unit, open: () -> Unit,
    ready: (WorkspaceFileStat?) -> Unit,
) {
    val video = generatedVideo(path)
    val context = LocalContext.current
    var retry by remember { mutableIntStateOf(0) }
    val live by rememberUpdatedState(current)
    key(retry) {
        var error by remember { mutableStateOf<String?>(null) }
        var progress by remember { mutableStateOf<Float?>(null) }
        var changed by remember { mutableStateOf(false) }
        var local by remember { mutableStateOf<File?>(null) }
        LaunchedEffect(Unit) {
            var temp: File? = null
            try {
                val expected = pinned[path]
                val (file, revision) = withContext(Dispatchers.IO) {
                    if (!live()) throw CancellationException()
                    val target = File.createTempFile("viewer-", ".media", context.cacheDir)
                    temp = target
                    val stat = target.outputStream().use { out ->
                        files.copyTo(path, out, expected) { done, total ->
                            ensureActive()
                            if (!live()) throw CancellationException()
                            progress = total?.takeIf { it > 0 }?.let { done.toFloat() / it }
                        }
                    }
                    check(stat.bytes != 0L)
                    if (!video) {
                        val info = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        BitmapFactory.decodeFile(target.path, info)
                        check(info.safeWorkspaceImage())
                    }
                    target to stat
                }
                if (!live()) return@LaunchedEffect
                pinned[path] = revision
                local = file
                ready(revision)
                awaitCancellation()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                if (live()) {
                    changed = (failure as? DshRemoteException)?.code == "workspace-file/changed"
                    error = s.mediaFailure(failure, if (video) s.mediaVideoCannotPlay else s.viewArtifactImageFailed)
                }
            } finally {
                withContext(NonCancellable + Dispatchers.IO) { temp?.delete() }
            }
        }
        DisposableEffect(Unit) { onDispose { ready(null) } }
        val file = local
        val problem = error
        when {
            problem != null -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(problem)
                Button(enabled = enabled, onClick = {
                    if (live()) {
                        if (changed) pinned.remove(path)
                        retry++
                    }
                }) { Text(s.commonRetry) }
            }
            file == null -> MediaLoading(if (video) s.mediaVideoLoading else null, progress)
            video -> ChatMediaVideo(file, s, current, enabled, open)
            else -> ZoomableMediaImage(tap, onZoomChanged = onZoomChanged) {
                val request = remember(file) {
                    ImageRequest.Builder(context).data(file).size(3072, 3072)
                        .memoryCachePolicy(CachePolicy.DISABLED).diskCachePolicy(CachePolicy.DISABLED).build()
                }
                AsyncImage(request, path.substringAfterLast('/'), Modifier.fillMaxSize().testTag("media-image"),
                    contentScale = ContentScale.Fit, onError = {
                        ready(null)
                        error = s.viewArtifactImageFailed
                    })
            }
        }
    }
}

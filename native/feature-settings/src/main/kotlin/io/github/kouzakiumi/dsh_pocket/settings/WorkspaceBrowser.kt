package io.github.kouzakiumi.dsh_pocket.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.kouzakiumi.dsh_pocket.chat.readBoundedPicture
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import java.io.ByteArrayOutputStream
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** The host owns the only app bar when the browser is a session tab. The active
 * location lends it the same up action that handles Android Back. */
class WorkspaceBrowserNavigation {
    internal var up: (() -> Unit)? = null
    internal var canGoUp: (() -> Boolean)? = null
    val hasInnerBack: Boolean get() = canGoUp?.invoke() == true
    fun back(close: () -> Unit) = (up ?: close).invoke()
}

// The public boundaries must reach the referential owner check even when two
// carrier instances compare equal. A reconnect is never the same file reader.
@NonRestartableComposable
@Composable
fun WorkspaceBrowser(carrier: DshCarrier, sessionId: String, strings: L10n, onBack: () -> Unit) {
    WorkspaceBrowser(carrier, sessionId, strings, onBack, renderMarkdown = null)
}

/** The shell supplies the chat renderer so feature-settings needs no dependency on feature-chat. */
@NonRestartableComposable
@Composable
fun WorkspaceBrowser(
    carrier: DshCarrier,
    sessionId: String,
    strings: L10n,
    onBack: () -> Unit,
    renderMarkdown: (@Composable (String) -> Unit)?,
    sessionFiles: (() -> List<String>)? = null,
    initialFile: String? = null,
    navigation: WorkspaceBrowserNavigation? = null,
    current: () -> Boolean = { true },
) {
    val owner = WorkspaceFileOwner(carrier, sessionId)
    if (initialFile != null) {
        val original = remember(initialFile) { owner }
        if (original != owner || !validWorkspaceFilePath(initialFile) || ':' in initialFile.substringBefore('/') ||
            initialFile.startsWith("~/") || workspaceFileKind(initialFile) !in setOf(WorkspaceFileKind.Image, WorkspaceFileKind.Video)
        ) {
            LaunchedEffect(owner, initialFile) { onBack() }
            return
        }
    }
    BrowserForLogin(owner, strings, onBack, renderMarkdown, sessionFiles, initialFile, current,
        navigation = navigation)
}

/** A typed selection from a loaded, finished turn. Ordinary inline chat links still go
 * through WorkspaceBrowser's image/video gate, including after a reconnect. */
@Composable
internal fun WorkspaceArtifactPreview(
    owner: WorkspaceFileOwner,
    cwd: String?,
    group: ArtifactTurn,
    file: SessionArtifact,
    strings: L10n,
    current: () -> Boolean,
    onBack: () -> Unit,
    renderMarkdown: (@Composable (String) -> Unit)?,
) {
    val original = remember(group.endSeq, file.path) { owner }
    if (original != owner || !current() || group.files.none { it === file } ||
        sessionArtifactPath(file.path, cwd) != file.path
    ) {
        LaunchedEffect(owner, file) { onBack() }
        return
    }
    BrowserForLogin(owner, strings, onBack, renderMarkdown, null, file.path, current,
        alreadyDownloaded = file.alreadyDownloaded(cwd))
}

@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun BrowserForLogin(
    owner: WorkspaceFileOwner,
    strings: L10n,
    onBack: () -> Unit,
    renderMarkdown: (@Composable (String) -> Unit)?,
    sessionFiles: (() -> List<String>)?,
    initialFile: String?,
    ownerCurrent: () -> Boolean = { true },
    alreadyDownloaded: Boolean = false,
    navigation: WorkspaceBrowserNavigation? = null,
) {
    key(owner, initialFile) {
        val carrier = owner.carrier
        val sessionId = owner.sessionId
        val reader = remember { WorkspaceReader(carrier, sessionId) }
        val state = remember {
            WorkspaceFileState().apply {
                if (initialFile != null) open(request, WorkspaceFileEntry(initialFile, directory = false, bytes = null))
            }
        }
        val request = state.request
        val target = request.location
        val focus = LocalFocusManager.current
        var present by remember { mutableStateOf(true) }
        DisposableEffect(Unit) { onDispose { present = false } }
        val stillCurrent by rememberUpdatedState(ownerCurrent)
        fun current() = present && request === state.request && stillCurrent()
        fun up() {
            if (current()) {
                focus.clearFocus()
                if (target.path == initialFile) onBack() else state.up(request, onBack)
            }
        }
        fun openEntry(entry: WorkspaceFileEntry) {
            if (current()) {
                focus.clearFocus()
                state.open(request, entry)
            }
        }
        // An adjacent pager preview must neither consume Back nor keep a folder watch alive.
        val active = navigation == null || stillCurrent()
        BackHandler(enabled = active) { up() }
        DisposableEffect(navigation, request, active) {
            val handler = if (active) ::up else null
            val inner = if (active) ({ state.canGoUp(request, initialFile) }) else null
            navigation?.up = handler
            navigation?.canGoUp = inner
            onDispose {
                if (navigation?.up === handler) navigation?.up = null
                if (navigation?.canGoUp === inner) navigation?.canGoUp = null
            }
        }

        val reloads = remember(request) { Channel<Unit>(Channel.CONFLATED) }
        var refreshing by remember(request) { mutableStateOf(false) }
        var listing by remember(request) { mutableIntStateOf(0) }
        val rowReads = remember { Semaphore(2) }
        val page: WorkspacePage? = key(request) {
            val result by produceState<WorkspacePage?>(null, active) {
                if (!active) return@produceState
                if (target.query.isNotBlank()) delay(180)
                if (target.folder && target.query.isBlank() && current()) {
                    val ready = CompletableDeferred<Unit>()
                    launch(Dispatchers.IO) {
                        reader.watchFolder(target, ready) { reloads.trySend(Unit) }
                    }
                    // Don't miss edits between listing and subscribing, but don't block on an old Host.
                    withTimeoutOrNull(600) { ready.await() }
                    ready.complete(Unit)
                }
                while (current()) {
                    val loaded = try {
                        readWorkspacePage(::current) {
                            withContext(Dispatchers.IO) { reader.read(target) }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        WorkspacePage.Failed()
                    }
                    if (!current()) return@produceState
                    value = loaded
                    if (!target.folder) return@produceState
                    listing++ // Refresh metadata even if all names and sizes stayed the same.
                    refreshing = false
                    reloads.receive() // Coalesce invalidations during a read; don't retire active transfers.
                }
            }
            result
        }
        val actions = key(request) {
            workspaceFileActions(carrier, sessionId, reader.files, strings, ::current) {
                if (current()) state.refresh(request)
            }
        }
        var showSessionFiles by remember(request) { mutableStateOf(false) }
        var menu by remember(request) { mutableStateOf<WorkspaceEntryMenu?>(null) }
        fun refresh() {
            if (!current() || actions.busy || refreshing) return
            if (target.folder) {
                refreshing = true
                reloads.trySend(Unit)
            } else state.refresh(request, restart = true)
        }
        var source by remember(target.path) { mutableStateOf(false) }
        var filter by remember(request) { mutableStateOf("") }
        val archive = (page as? WorkspacePage.Archive)?.listing
        val filtered = if (archive == null || filter.isBlank()) archive?.entries else key(request, filter) {
            val query = filter
            val hits by produceState<List<WorkspaceArchiveEntry>?>(null) {
                delay(120)
                value = withContext(Dispatchers.Default) {
                    archive.entries.filter { entry ->
                        ensureActive()
                        entry.path.contains(query, ignoreCase = true)
                    }
                }
            }
            hits
        }
        val scroll = key(request) { rememberScrollState() }
        val stat = when (page) {
            is WorkspacePage.TextPage -> page.stat
            is WorkspacePage.Media -> page.payload.stat
            is WorkspacePage.Archive -> page.listing.stat
            else -> target.expected
        }
        val canDownload = reader.files.canDownload
        val rendered = page is WorkspacePage.TextPage &&
            (page.table != null || (page.markdown != null && renderMarkdown != null))

        // Keep the text field mounted while the search request changes. Navigating
        // to a different directory or text window starts the lazy list at the top.
        WorkspaceRefreshFrame(target, refreshing, ::refresh) {
            WorkspacePageSurface(
                title = target.path.substringAfterLast('/').ifEmpty {
                    if (navigation == null) strings.catalogFiles else strings.botsWorkspace
                },
                strings = strings, embedded = navigation != null, up = ::up,
                search = if (!target.folder || !reader.files.canSearch) null else ({ modifier ->
                    WorkspaceSearch(target.query, strings.botsSearchFiles, strings.commonClear, !actions.busy,
                        modifier.testTag("workspace-search")) { state.search(request, it) }
                }),
                actions = {
                    if (!target.folder && canDownload) {
                        if (!alreadyDownloaded && stat?.absolutePath?.startsWith("/sdcard/Download/") != true) {
                            DownloadFileButton(strings, !actions.busy && page != null && page != WorkspacePage.Changed) {
                                actions.download(target.path, stat)
                            }
                        }
                        IconButton(
                            modifier = Modifier.testTag("workspace-save"),
                            enabled = !actions.busy && page != null && page != WorkspacePage.Changed,
                            onClick = { actions.save(target.path, stat) },
                        ) { DshGlyph(0xe041, strings.commonSave, color = LocalContentColor.current) }
                    }
                    IconButton(
                        modifier = Modifier.testTag("workspace-refresh"),
                        enabled = !actions.busy && !refreshing,
                        onClick = ::refresh,
                    ) { DshGlyph(0xe024, strings.webRefresh, color = LocalContentColor.current) }
                },
                bottomBar = {
                    Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
                        WorkspaceFileProgress(actions, strings)
                        if (page is WorkspacePage.TextPage) {
                            WorkspaceFilePaging(target, page, strings, !actions.busy) { next ->
                                if (current()) state.page(request, page, next)
                            }
                        }
                    }
                },
            ) {
                if (target.path.isNotEmpty()) {
                    item(key = "path", contentType = "path") {
                        WorkspaceFileBreadcrumbs(target, strings, !actions.busy, onFolder = { path ->
                            focus.clearFocus()
                            state.folder(request, path)
                        }, copy = { actions.copy(stat?.absolutePath ?: target.path) })
                    }
                }
                if (target.path.isEmpty() && target.query.isBlank() && sessionFiles != null) {
                    item(key = "session-files", contentType = "action") {
                        DshSettingsRow(strings.viewShareChatFile, enabled = !actions.busy,
                            leading = { DshGlyph(0xe0b3, color = MaterialTheme.colorScheme.primary) },
                            onClick = { if (current()) showSessionFiles = true })
                    }
                }
                if (target.path.isEmpty() && target.query.isBlank() && actions.pickUpload != null) {
                    item(key = "upload", contentType = "action") {
                        DshSettingsRow(
                            strings.fileUploadToHost,
                            modifier = Modifier.testTag("workspace-upload"),
                            leading = { DshGlyph(0xe044, color = MaterialTheme.colorScheme.primary) },
                            subtitle = strings.fileUploadToHostHint,
                            enabled = !actions.busy,
                            onClick = actions.pickUpload,
                        )
                    }
                }
                when (page) {
                    null -> item(key = "loading") {
                        if (!target.folder && workspaceFileKind(target.path) == WorkspaceFileKind.Office) {
                            Text(strings.viewArtifactConverting, Modifier.padding(16.dp))
                        }
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    WorkspacePage.Changed, is WorkspacePage.Failed -> item(key = "failure") {
                        DshSettingsSection {
                            DshSettingsRow(
                                strings.commonRetry,
                                modifier = Modifier.testTag("workspace-retry"),
                                subtitle = strings.workspaceError(page, target),
                                enabled = !actions.busy,
                                onClick = { if (current()) state.refresh(request, restart = page == WorkspacePage.Changed) },
                            )
                        }
                    }
                    is WorkspacePage.Folder -> {
                        if (page.children.isEmpty()) item(key = "empty") {
                            if (target.query.isNotBlank()) Text(strings.botsNoResults, Modifier.padding(16.dp))
                            else FeatureEmptyView(FeatureKind.files, strings.botsEmptyFolder,
                                Modifier.padding(top = 36.dp, bottom = 24.dp))
                        }
                        items(page.children, key = { "entry/${it.path}" }, contentType = { "entry" }) { entry ->
                            key(request) {
                                WorkspaceEntryRow(entry, strings, reader.files, rowReads, listing, target.query.isNotBlank(),
                                    current = ::current, enabled = !actions.busy, open = { openEntry(entry) },
                                    showMenu = { if (current()) menu = WorkspaceEntryMenu(entry, it) })
                            }
                        }
                        if (target.query.isBlank() && page.children.isNotEmpty()) item(key = "counts") {
                            val counts = remember(page, strings) {
                                val folders = page.children.count { it.directory }.toLong()
                                val files = page.children.size - folders
                                listOfNotNull(
                                    if (folders > 0) strings.botsFolderCount(folders) else null,
                                    if (files > 0) strings.botsFileCount(files) else null,
                                ).joinToString(strings.botsListSeparator)
                            }
                            Text(counts, Modifier.padding(horizontal = 16.dp, vertical = 8.dp).testTag("workspace-counts"),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (page.truncated) item(key = "truncated") {
                            Text(strings.viewUiFirstItems(page.children.size.toLong()), Modifier.padding(16.dp))
                        }
                    }
                    is WorkspacePage.TextPage -> {
                        if (rendered) item(key = "source") {
                            TextButton(modifier = Modifier.testTag("workspace-source"), onClick = { source = !source }) {
                                Text(if (source) strings.viewShowRendered else strings.viewShowSource)
                            }
                        }
                        when {
                            page.text.isEmpty() -> item { Text(strings.viewArtifactEmpty, Modifier.padding(16.dp)) }
                            !source && page.table != null -> workspaceFileTableRows(page.table, target.offset == 1, strings, scroll)
                            !source && page.markdown != null && renderMarkdown != null -> item(key = "markdown") {
                                Box(Modifier.padding(horizontal = 16.dp).testTag("workspace-markdown")) {
                                    renderMarkdown(page.markdown)
                                }
                            }
                            else -> itemsIndexed(
                                page.chunks, key = { index, _ -> "source-$index" }, contentType = { _, _ -> "text" },
                            ) { _, part ->
                                SelectionContainer {
                                    Text(part, Modifier.padding(horizontal = 16.dp),
                                        style = DshThemeTokens.style.codeTextStyle(MaterialTheme.typography.bodyMedium))
                                }
                            }
                        }
                    }
                    is WorkspacePage.Archive -> {
                        val entries = page.listing.entries
                        item(key = "archive-filter") {
                            WorkspaceSearch(filter, strings.viewZipFilter, strings.commonClear, true,
                                Modifier.fillMaxWidth().padding(horizontal = 16.dp).testTag("workspace-archive-filter")) {
                                if (it.length <= 128) filter = it
                            }
                        }
                        val visible = filtered.orEmpty()
                        if (filtered == null) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                        else if (visible.isEmpty()) item {
                            Text(if (entries.isEmpty()) strings.viewZipEmpty else strings.viewZipNoMatch, Modifier.padding(16.dp))
                        }
                        itemsIndexed(visible, key = { index, _ -> "zip-$index" }, contentType = { _, _ -> "archive-entry" }) { _, entry ->
                            DshSettingsRow(entry.path, subtitle = if (entry.encrypted) strings.viewZipEncrypted else "${entry.bytes} B")
                        }
                    }
                    is WorkspacePage.Media -> workspaceFileMedia(page, target.path, strings)
                }
            }
        }

        if (showSessionFiles && sessionFiles != null) {
            val paths by produceState<List<String>?>(null) {
                val files = withContext(Dispatchers.Default) { sessionFiles() }
                if (current()) value = files
            }
            DshBottomSheet(onDismissRequest = { showSessionFiles = false }, title = strings.viewShareChatFile) {
                val files = paths
                when {
                    files == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    files.isEmpty() -> Text(strings.featuresArtifactsEmpty, Modifier.padding(16.dp))
                    else -> LazyColumn {
                        items(files) { path ->
                            DshSettingsRow(path.substringAfterLast('/'), subtitle = path.substringBeforeLast('/', ""),
                                leading = { DshGlyph(0xe08f) },
                                onClick = {
                                    if (showSessionFiles && current() && !actions.busy) {
                                        showSessionFiles = false
                                        openEntry(WorkspaceFileEntry(path, directory = false, bytes = null))
                                    }
                                })
                        }
                    }
                }
            }
        }
        menu?.let { selected ->
            val entry = selected.entry
            WorkspaceEntrySheet(onDismiss = { menu = null }) {
                SelectionContainer { Text(entry.path, Modifier.padding(horizontal = 16.dp)) }
                DshSettingsRow(if (entry.directory) strings.commonOpen else strings.viewSharePreview,
                    leading = { DshGlyph(if (entry.directory) 0xe01c else 0xe02e) }, onClick = {
                    menu = null
                    openEntry(entry)
                })
                DshSettingsRow(strings.botsCopyPath, leading = { DshGlyph(0xe01e) }, onClick = {
                    menu = null
                    actions.copy(entry.path)
                })
                if (!entry.directory && canDownload) {
                    actions.sendFile?.let { send ->
                        fun sendSelected(share: Boolean) {
                            if (!current() || menu !== selected) return
                            menu = null
                            send(entry.path, selected.stat, share)
                        }
                        DshSettingsRow(strings.commonOpenWith, modifier = Modifier.testTag("workspace-open-with"),
                            leading = { DshGlyph(0xe00a) }, onClick = { sendSelected(false) })
                        DshSettingsRow(strings.commonShare, modifier = Modifier.testTag("workspace-share"),
                            leading = { DshGlyph(0xe020) }, onClick = { sendSelected(true) })
                    }
                    DshSettingsRow(strings.chatSaveToDownloads, modifier = Modifier.testTag("workspace-download"),
                        subtitle = strings.chatDownloadsFolderHint, leading = { DshGlyph(0xe02d) }, onClick = {
                            menu = null
                            actions.download(entry.path, null)
                        })
                    DshSettingsRow(strings.pluginsSaveAsFile, leading = { DshGlyph(0xe041) }, onClick = {
                        menu = null
                        actions.save(entry.path, null)
                    })
                }
                Spacer(Modifier.navigationBarsPadding())
            }
        }
    }
}

@Composable
private fun WorkspaceSearch(
    value: String, hint: String, clear: String, enabled: Boolean, modifier: Modifier, change: (String) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    TextField(value, change, modifier = modifier, singleLine = true, enabled = enabled,
        placeholder = { Text(hint, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        textStyle = MaterialTheme.typography.bodyMedium, shape = DshThemeTokens.style.cardShape(),
        leadingIcon = { DshGlyph(0xe03a, size = 20, color = scheme.onSurfaceVariant) },
        trailingIcon = if (value.isEmpty()) null else ({
            IconButton({ change("") }, enabled = enabled) { DshGlyph(0xe002, clear, 18, LocalContentColor.current) }
        }),
        colors = TextFieldDefaults.colors(
            focusedContainerColor = scheme.surfaceContainerHigh, unfocusedContainerColor = scheme.surfaceContainer,
            focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
            disabledIndicatorColor = Color.Transparent,
        ))
}

@Composable
private fun WorkspacePageSurface(
    title: String, strings: L10n, embedded: Boolean, up: () -> Unit,
    search: (@Composable (Modifier) -> Unit)?, actions: @Composable RowScope.() -> Unit,
    bottomBar: @Composable () -> Unit, content: LazyListScope.() -> Unit,
) {
    if (embedded) {
        Column(Modifier.fillMaxSize().testTag("workspace-embedded")) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                if (search != null) search(Modifier.weight(1f))
                else Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                actions()
            }
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(bottom = 16.dp),
                content = content)
            bottomBar()
        }
    } else {
        DshSettingsScaffold(title, onNavigateBack = up, backContentDescription = strings.commonBack,
            itemSpacing = 0.dp, actions = actions, bottomBar = bottomBar) {
            if (search != null) item(key = "search", contentType = "field") {
                search(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp))
            }
            content()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WorkspaceEntrySheet(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.verticalScroll(rememberScrollState()), content = content)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WorkspaceRefreshFrame(
    target: WorkspaceLocation, refreshing: Boolean, refresh: () -> Unit, content: @Composable () -> Unit,
) {
    key(target.path, target.offset) {
        if (target.folder) {
            PullToRefreshBox(isRefreshing = refreshing, onRefresh = refresh,
                modifier = Modifier.fillMaxSize().testTag("workspace-pull")) { content() }
        } else content()
    }
}

private class WorkspaceEntryMenu(val entry: WorkspaceFileEntry, val stat: WorkspaceFileStat?)

private fun workspaceTime(version: String?, strings: L10n): String? {
    val now = ZonedDateTime.now()
    val at = workspaceModified(version, now.toInstant())?.atZone(now.zone) ?: return null
    val clock = at.format(DateTimeFormatter.ofPattern("HH:mm"))
    return when {
        at.toLocalDate() >= now.toLocalDate() -> clock
        at.toLocalDate() == now.toLocalDate().minusDays(1) -> strings.botsYesterdayTime(clock)
        at.year == now.year -> strings.commonMonthDay(at.monthValue.toString(), at.dayOfMonth.toLong())
        else -> "${at.year}/${at.monthValue}/${at.dayOfMonth}"
    }
}

// WorkspaceReader maps remote errors to display codes. Preserve the code on exhaustion.
internal suspend fun readWorkspacePage(
    current: () -> Boolean, read: suspend () -> WorkspacePage,
): WorkspacePage = try {
    readWhenReady(current) {
        val page = read()
        (page as? WorkspacePage.Failed)?.code?.let { throw DshRemoteException(it, it) }
        page
    }
} catch (failure: DshRemoteException) {
    WorkspacePage.Failed(failure.code)
}

private const val THUMBNAIL_LIMIT = 2 * 1024 * 1024

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun WorkspaceEntryRow(
    entry: WorkspaceFileEntry, strings: L10n, files: WorkspaceFileClient, reads: Semaphore, listing: Int, search: Boolean,
    current: () -> Boolean, enabled: Boolean, open: () -> Unit, showMenu: (WorkspaceFileStat?) -> Unit,
) {
    val kind = workspaceFileKind(entry.name)
    var stat by remember(entry) { mutableStateOf<WorkspaceFileStat?>(null) }
    var picture by remember(entry) { mutableStateOf<ImageBitmap?>(null) }
    // Only composed rows may fetch metadata. Never open a listed host path as a device file or URL.
    if (!entry.directory && !search) LaunchedEffect(entry, listing) {
        reads.withPermit {
            try {
                val revision = readWhenReady(current) {
                    withContext(Dispatchers.IO) { files.stat(entry.path) }
                }
                // Changes elsewhere in the same directory must not re-download the visible images.
                if (picture != null && revision == stat) return@withPermit
                picture = null
                if (entry.bytes != null && revision.bytes != null && entry.bytes != revision.bytes) {
                    stat = null
                    return@withPermit
                }
                stat = revision
                if (kind == WorkspaceFileKind.Image && files.canDownload && revision.version != null &&
                    (revision.bytes ?: entry.bytes ?: Long.MAX_VALUE) in 1L..THUMBNAIL_LIMIT.toLong()) {
                    picture = readWhenReady(current) {
                        withContext(Dispatchers.IO) {
                            val sink = ByteArrayOutputStream()
                            files.copyTo(entry.path, sink, revision, limit = THUMBNAIL_LIMIT.toLong())
                            readBoundedPicture(sink.toByteArray().inputStream(), THUMBNAIL_LIMIT, 128)?.asImageBitmap()
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // An unsupported stat or unreadable image still has a usable name and type glyph.
                if (isActive && current()) picture = null
            }
        }
    }
    val modified = remember(stat, strings) { workspaceTime(stat?.version, strings) }
    val subtitle = when {
        search -> entry.path.substringBeforeLast('/', strings.botsWorkspace)
        entry.directory -> null
        else -> listOfNotNull((entry.bytes ?: stat?.bytes)?.let { "$it B" }, modified).joinToString(" · ")
    }
    val more = { showMenu(stat ?: entry.bytes?.let { WorkspaceFileStat(null, null, it) }) }
    DshSettingsRow(entry.name,
        modifier = Modifier.testTag("file-${entry.path}").combinedClickable(enabled = enabled,
            onLongClickLabel = strings.botsMoreActions, onLongClick = more, onClick = open),
        enabled = enabled, subtitle = subtitle, showChevron = false,
        leading = { WorkspaceEntryGlyph(entry, kind, picture) },
        trailing = {
            IconButton(modifier = Modifier.testTag("workspace-menu-${entry.path}"), enabled = enabled, onClick = more) {
                DshGlyph(0xe004, "${strings.botsMoreActions} · ${entry.name}", color = LocalContentColor.current)
            }
        })
}

@Composable
private fun WorkspaceEntryGlyph(entry: WorkspaceFileEntry, kind: WorkspaceFileKind, picture: ImageBitmap?) {
    val shape = MaterialTheme.shapes.small
    val scheme = MaterialTheme.colorScheme
    Surface(shape = shape, color = scheme.surfaceContainerHigh, modifier = Modifier.size(32.dp)) {
        Box(contentAlignment = Alignment.Center) {
            val extension = entry.name.substringAfterLast('.', "").take(4).uppercase()
            when {
                entry.directory -> DshGlyph(0xe08a, color = DshThemeTokens.colors.warning)
                picture != null -> Image(picture, null, Modifier.fillMaxSize().clip(shape)
                    .testTag("workspace-thumbnail-${entry.path}"), contentScale = ContentScale.Crop)
                kind == WorkspaceFileKind.Image -> DshGlyph(0xe01d, color = scheme.primary)
                kind == WorkspaceFileKind.Video -> DshGlyph(0xe093, color = scheme.primary)
                kind == WorkspaceFileKind.Audio -> DshGlyph(0xe095, color = scheme.primary)
                kind == WorkspaceFileKind.Pdf -> DshGlyph(0xe092, color = scheme.error)
                kind == WorkspaceFileKind.Zip -> DshGlyph(0xe097, color = scheme.secondary)
                kind == WorkspaceFileKind.Office -> DshGlyph(0xe04c, color = scheme.primary)
                extension.isNotBlank() && entry.name.lastIndexOf('.') > 0 -> Text(extension, maxLines = 1,
                    style = DshThemeTokens.style.codeTextStyle(MaterialTheme.typography.labelSmall, applyScale = false),
                    fontSize = if (extension.length > 3) 9.sp else 11.sp)
                else -> DshGlyph(0xe08f, color = scheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun WorkspaceFileBreadcrumbs(
    target: WorkspaceLocation,
    strings: L10n,
    enabled: Boolean,
    onFolder: (String) -> Unit,
    copy: () -> Unit,
) {
    val folder = if (target.folder) target.path else target.path.substringBeforeLast('/', "")
    val crumbs = remember(folder) { if (folder.isEmpty()) emptyList() else folder.split('/') }
    LazyRow(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        item {
            IconButton(onClick = copy, enabled = enabled, modifier = Modifier.testTag("workspace-copy")) {
                DshGlyph(0xe01e, strings.botsCopyPath, 19, color = LocalContentColor.current)
            }
        }
        item {
            TextButton(onClick = { onFolder("") }, enabled = enabled, modifier = Modifier.testTag("workspace-root")) {
                Text(strings.botsWorkspace)
            }
        }
        itemsIndexed(crumbs) { index, crumb ->
            Text("/")
            TextButton(onClick = { onFolder(crumbs.take(index + 1).joinToString("/")) }, enabled = enabled) {
                Text(crumb, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 200.dp))
            }
        }
    }
}

@Composable
private fun WorkspaceFilePaging(
    target: WorkspaceLocation,
    page: WorkspacePage.TextPage,
    strings: L10n,
    enabled: Boolean,
    navigate: (Boolean) -> Unit,
) {
    Surface(tonalElevation = 3.dp) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            TextButton(
                enabled = enabled && target.offset > 1, onClick = { navigate(false) },
                modifier = Modifier.testTag("workspace-previous"),
            ) { Text(strings.plugInputPrevious) }
            if (page.lines > 0) {
                Text("${target.offset}–${target.offset + page.lines - 1}", Modifier.padding(horizontal = 8.dp))
            }
            TextButton(
                enabled = enabled && page.next != null, onClick = { navigate(true) },
                modifier = Modifier.testTag("workspace-next"),
            ) { Text(strings.plugInputNext) }
        }
    }
}

private fun L10n.workspaceError(page: WorkspacePage, target: WorkspaceLocation): String {
    if (page == WorkspacePage.Changed) return viewArtifactChanged
    return when ((page as? WorkspacePage.Failed)?.code) {
        "workspace-file/not-found" -> if (target.folder) botsFolderGone else viewArtifactMissing
        "workspace-file/invalid-zip" -> viewZipUnreadable
        "workspace-file/not-text" -> viewArtifactNotText
        "workspace-file/not-allowed" -> botsFolderRefused
        "workspace-file/not-file" -> viewArtifactNotFile
        "workspace-file/too-large" -> viewArtifactLarge
        "workspace-file/unsupported" -> viewArtifactNoPreview
        else -> when {
            target.query.isNotBlank() -> botsSearchFailed
            target.folder -> botsFolderReadFailed
            workspaceFileKind(target.path) == WorkspaceFileKind.Office -> viewArtifactConvertFailed
            else -> featuresLoadFailed
        }
    }
}

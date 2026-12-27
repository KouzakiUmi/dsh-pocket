package io.github.kouzakiumi.dsh_pocket.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import kotlinx.coroutines.*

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
    BrowserForLogin(owner, strings, onBack, renderMarkdown, sessionFiles, initialFile)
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
        BackHandler { up() }

        val page: WorkspacePage? = key(request) {
            val result by produceState<WorkspacePage?>(null) {
                if (target.query.isNotBlank()) delay(180)
                if (!current()) return@produceState
                val loaded = try {
                    withContext(Dispatchers.IO) { reader.read(target) }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    WorkspacePage.Failed()
                }
                if (current()) value = loaded
            }
            result
        }
        val actions = key(request) {
            workspaceFileActions(carrier, sessionId, reader.files, strings, ::current) {
                if (current()) state.refresh(request)
            }
        }
        var showSessionFiles by remember(request) { mutableStateOf(false) }
        var menu by remember(request) { mutableStateOf<WorkspaceFileEntry?>(null) }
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
        key(target.path, target.offset) {
            DshSettingsScaffold(
                title = target.path.substringAfterLast('/').ifEmpty { strings.catalogFiles },
                onNavigateBack = ::up,
                backContentDescription = strings.commonBack,
                actions = {
                    if (!target.folder && canDownload) {
                        if (!alreadyDownloaded && stat?.absolutePath?.startsWith("/sdcard/Download/") != true) {
                            DownloadFileButton(strings, !actions.busy && page != null && page != WorkspacePage.Changed) {
                                actions.download(target.path, stat)
                            }
                        }
                        TextButton(
                            modifier = Modifier.testTag("workspace-save"),
                            enabled = !actions.busy && page != null && page != WorkspacePage.Changed,
                            onClick = { actions.save(target.path, stat) },
                        ) { Text(strings.commonSave) }
                    }
                    TextButton(
                        modifier = Modifier.testTag("workspace-refresh"),
                        enabled = !actions.busy,
                        onClick = { if (current()) state.refresh(request, restart = !target.folder) },
                    ) { Text(strings.webRefresh) }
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
                if (target.folder && reader.files.canSearch) {
                    item(key = "search", contentType = "field") {
                        OutlinedTextField(
                            value = target.query,
                            onValueChange = { state.search(request, it) },
                            singleLine = true,
                            enabled = !actions.busy,
                            label = { Text(strings.botsSearchFiles) },
                            trailingIcon = if (target.query.isEmpty()) null else ({
                                IconButton(onClick = { state.search(request, "") }) {
                                    Icon(DshIcons.Close, strings.commonClear)
                                }
                            }),
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).testTag("workspace-search"),
                        )
                    }
                }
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
                            onClick = { if (current()) showSessionFiles = true })
                    }
                }
                if (target.path.isEmpty() && target.query.isBlank() && actions.pickUpload != null) {
                    item(key = "upload", contentType = "action") {
                        DshSettingsRow(
                            strings.fileUploadToHost,
                            modifier = Modifier.testTag("workspace-upload"),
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
                            val subtitle = if (target.query.isNotBlank()) entry.path.substringBeforeLast('/', strings.botsWorkspace)
                            else entry.bytes?.let { "$it B" }
                            DshSettingsRow(
                                entry.name,
                                modifier = Modifier.testTag("file-${entry.path}").combinedClickable(
                                    enabled = !actions.busy,
                                    onLongClickLabel = strings.botsMoreActions,
                                    onLongClick = { menu = entry },
                                    onClick = { openEntry(entry) },
                                ),
                                enabled = !actions.busy,
                                subtitle = subtitle,
                                showChevron = entry.directory,
                                trailing = {
                                    TextButton(
                                        modifier = Modifier.testTag("workspace-menu-${entry.path}"),
                                        enabled = !actions.busy, onClick = { menu = entry },
                                    ) { Text(strings.commonMore) }
                                },
                            )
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
                                    Text(part, Modifier.padding(horizontal = 16.dp), fontFamily = FontFamily.Monospace)
                                }
                            }
                        }
                    }
                    is WorkspacePage.Archive -> {
                        val entries = page.listing.entries
                        item(key = "archive-filter") {
                            OutlinedTextField(
                                value = filter, onValueChange = { if (it.length <= 128) filter = it },
                                label = { Text(strings.viewZipFilter) }, singleLine = true,
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).testTag("workspace-archive-filter"),
                            )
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
        menu?.let { entry ->
            ModalBottomSheet(onDismissRequest = { menu = null }) {
                SelectionContainer { Text(entry.path, Modifier.padding(horizontal = 16.dp)) }
                DshSettingsRow(if (entry.directory) strings.commonOpen else strings.viewSharePreview, onClick = {
                    menu = null
                    openEntry(entry)
                })
                DshSettingsRow(strings.botsCopyPath, onClick = {
                    menu = null
                    actions.copy(entry.path)
                })
                if (!entry.directory && canDownload) {
                    DshSettingsRow(strings.chatSaveToDownloads, modifier = Modifier.testTag("workspace-download"),
                        subtitle = strings.chatDownloadsFolderHint, leading = { DshGlyph(0xe02d) }, onClick = {
                            menu = null
                            actions.download(entry.path, null)
                        })
                    DshSettingsRow(strings.pluginsSaveAsFile, onClick = {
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
            TextButton(onClick = copy, enabled = enabled, modifier = Modifier.testTag("workspace-copy")) {
                Text(strings.botsCopyPath)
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

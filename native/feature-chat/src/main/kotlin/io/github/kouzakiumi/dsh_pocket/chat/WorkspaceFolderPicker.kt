package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.kouzakiumi.dsh_pocket.core.design.DshIcons
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.WorkspacePrefs
import io.github.kouzakiumi.dsh_pocket.core.protocol.DirectoryLevel
import io.github.kouzakiumi.dsh_pocket.core.protocol.DirectoryPicker
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshHttpException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRemoteException
import io.github.kouzakiumi.dsh_pocket.core.protocol.isAbsoluteHostDirectory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

// A retry for the same path is a new request. No listing or failed request survives a new login.
private class FolderRequest(val path: String?, val history: List<String> = emptyList())

/** Browse Host directories without a session. Only an explicit pick can register a workspace. */
@Composable
fun WorkspaceFolderPicker(
    carrier: DshCarrier,
    strings: L10n,
    onDismiss: () -> Unit,
    onPick: suspend (String) -> String?,
    onAuthRequired: () -> Unit,
    recent: List<String> = emptyList(),
    managedLocal: Boolean = false,
    phoneStorage: Boolean = false,
    workingDir: String? = null,
    locationsFirst: Boolean = false,
) {
    key(carrier) {
        val picker = remember { DirectoryPicker(carrier) }
        var start by remember { mutableStateOf(if (locationsFirst) null else FolderRequest(null)) }
        val first = start
        if (first == null) {
            WorkspaceFolderLocations(
                strings, picker, carrier, managedLocal, phoneStorage, workingDir, recent, onDismiss,
                { if (start == null) start = FolderRequest(it) }, onPick, onAuthRequired,
            )
        } else key(first) {
            FolderBrowser(
                picker, strings, first, managedLocal, locationsFirst,
                if (locationsFirst) emptyList() else recent, onDismiss,
                { if (locationsFirst) start = null else onDismiss() },
                onPick, onAuthRequired,
            )
        }
    }
}

@Composable
private fun FolderBrowser(
    picker: DirectoryPicker, strings: L10n, first: FolderRequest, local: Boolean,
    fullPage: Boolean, recent: List<String>, onDismiss: () -> Unit, onBack: () -> Unit,
    onPick: suspend (String) -> String?, onAuthRequired: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val dismiss by rememberUpdatedState(onDismiss)
    val pick by rememberUpdatedState(onPick)
    val requireAuth by rememberUpdatedState(onAuthRequired)
    var request by remember { mutableStateOf(first) }
    val page = request
    var level by remember(page) { mutableStateOf<DirectoryLevel?>(null) }
    var error by remember(page) { mutableStateOf<String?>(null) }
    var expired by remember(page) { mutableStateOf(false) }
    var creating by remember(page) { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var closed by remember { mutableStateOf(false) }
    fun ready() = scope.isActive && request === page && !saving && !closed && !creating
    fun close() {
        if (!ready()) return
        closed = true
        dismiss()
    }
    fun browse(path: String?) {
        if (!ready() || expired) return
        val here = level?.path
        request = FolderRequest(path, if (here != null && here != path) page.history + here else page.history)
    }
    fun back() {
        if (!ready()) return
        if (page.history.isEmpty() || expired) {
            closed = true
            onBack()
        } else request = FolderRequest(page.history.last(), page.history.dropLast(1))
    }
    fun report(failure: Exception, fallback: String) {
        if (failure is DshHttpException && failure.requiresSignIn) {
            expired = true
            level = null
            error = strings.stateEngineAuthFailed
            requireAuth()
        } else {
            error = when ((failure as? DshRemoteException)?.code) {
                "directory-picker/unavailable" -> strings.remoteDirectoryErrUnavailable
                "directory-picker/unreadable" -> strings.remoteDirectoryErrUnreadable
                "directory-picker/exists", "ALREADY_EXISTS" -> strings.remoteDirectoryErrExists
                "directory-picker/create-failed", "DIRECTORY_CREATE_FAILED" -> strings.remoteDirectoryErrCreate
                "gateway/method-not-found" -> strings.remoteWorkspaceErrUnsupported
                "workspace/invalid-path" -> strings.remoteWorkspaceErrInvalidPath
                else -> if (failure is DshHttpException && failure.statusCode == 404)
                    strings.remoteWorkspaceErrUnsupported else fallback
            }
        }
    }

    LaunchedEffect(page) {
        try {
            val result = picker.list(page.path)
            ensureActive()
            if (ready()) level = result
        } catch (e: CancellationException) {
            throw e
        } catch (failure: Exception) {
            ensureActive()
            if (ready()) report(failure, strings.remoteDirectoryErrUnreadable)
        }
    }

    val visible = level
    fun confirm() {
        if (visible == null || !ready() || visible !== level) return
        saving = true
        error = null
        scope.launch {
            try {
                val message = pick(visible.path)
                ensureActive()
                if (message == null) {
                    closed = true
                    dismiss()
                } else error = message
            } catch (e: CancellationException) {
                throw e
            } catch (failure: Exception) {
                ensureActive()
                report(failure, strings.remoteWorkspaceErrAdd)
            } finally {
                saving = false
            }
        }
    }

    val title = visible?.folderTitle(strings, local) ?: strings.remoteDirectoryPickerTitle
    if (creating && visible != null) FolderPrompt(strings, title, { creating = false }) { name ->
        if (creating && request === page && scope.isActive && visible === level &&
            picker.canCreate(visible) && !saving && !closed) {
            creating = false
            saving = true
            error = null
            scope.launch {
                try {
                    ensureActive()
                    val created = picker.create(visible, name)
                    ensureActive()
                    if (!closed && request === page && visible === level) {
                        request = FolderRequest(created, page.history + visible.path)
                    }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (failure: Exception) {
                    ensureActive()
                    if (!closed && request === page) report(failure, strings.remoteDirectoryErrCreate)
                } finally { saving = false }
            }
        }
    }
    Dialog(onDismissRequest = ::back, properties = DialogProperties(usePlatformDefaultWidth = !fullPage)) {
        Surface(
            (if (fullPage) Modifier.fillMaxSize() else Modifier.fillMaxWidth().heightIn(max = 540.dp))
                .testTag("folder-picker"),
            shape = if (fullPage) androidx.compose.ui.graphics.RectangleShape else MaterialTheme.shapes.extraLarge,
        ) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    if (fullPage || page.history.isNotEmpty()) IconButton(onClick = ::back, enabled = !saving,
                        modifier = Modifier.testTag("folder-back")) {
                        Icon(DshIcons.ArrowBack, contentDescription = strings.commonBack)
                    }
                    Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (visible != null && picker.canCreate(visible)) TextButton(
                        onClick = { if (ready() && visible === level && picker.canCreate(visible)) creating = true },
                        enabled = !saving, modifier = Modifier.testTag("folder-create"),
                    ) { Text(strings.remoteDirectoryNewFolder) }
                }
                error?.let {
                    Text(it, Modifier.testTag("folder-error"), color = MaterialTheme.colorScheme.error)
                }
                if (visible != null) {
                    key(page) {
                        FolderList(
                            visible, strings, !saving,
                            if (page.path == null) recent else emptyList(),
                            ::browse, Modifier.weight(1f), local, fullPage,
                        )
                    }
                } else if (error == null) {
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                } else if (!expired) {
                    Row {
                        TextButton(onClick = { browse(page.path) }, modifier = Modifier.testTag("folder-retry")) {
                            Text(strings.commonRetry)
                        }
                        if (page.path != null) {
                            TextButton(onClick = { browse(null) }) { Text(strings.remoteDirectoryHome) }
                        }
                    }
                }
                if (saving) LinearProgressIndicator(Modifier.fillMaxWidth())
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = ::close, modifier = Modifier.testTag("folder-cancel"),
                        enabled = !saving) { Text(strings.commonCancel) }
                    Button(onClick = ::confirm, enabled = visible != null && !saving,
                        modifier = Modifier.testTag("folder-pick")) {
                        Text(if (visible != null) strings.remoteDirectoryConfirmFolder(strings.remoteDirectoryChoose, title)
                            else strings.remoteDirectoryChoose, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

@Composable
private fun FolderList(
    level: DirectoryLevel,
    strings: L10n,
    enabled: Boolean,
    recent: List<String>,
    browse: (String?) -> Unit,
    modifier: Modifier,
    local: Boolean,
    fullPage: Boolean,
) {
    var showHidden by remember { mutableStateOf(false) }
    val hidden = remember(level) { level.entries.count { it.hidden } }
    val rows = remember(level, showHidden) {
        if (showHidden) level.entries else level.entries.filterNot { it.hidden }
    }
    val shortcuts = remember(level, recent) {
        recent.asSequence().filter { it != level.path && isAbsoluteHostDirectory(it) }
            .distinct().take(WorkspacePrefs.MAX_RECENT).toList()
    }
    val currentShortcuts by rememberUpdatedState(shortcuts)
    LazyColumn(modifier.fillMaxWidth()) {
        item {
            Text(level.path, Modifier.padding(vertical = 8.dp).testTag("folder-path"),
                style = MaterialTheme.typography.bodyMedium)
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                val phone = if (local) level.crumbs.indexOfFirst { it.path == "/sdcard" } else -1
                val home = level.crumbs.indexOfFirst { it.path == level.home }
                val start = if (phone >= 0) phone else home
                if (!fullPage || start < 0) TextButton(onClick = { browse(null) }, enabled = enabled && level.path != level.home,
                    modifier = Modifier.testTag("folder-home")) { Text(strings.remoteDirectoryHome) }
                for ((index, crumb) in level.crumbs.withIndex()) {
                    if (fullPage && index < start || !fullPage && (crumb.path == level.path || crumb.path == level.home)) continue
                    val label = when {
                        fullPage && index == phone -> strings.remoteDirectoryPhoneStorage
                        fullPage && index == home -> strings.remoteDirectoryHome
                        fullPage && index == 0 -> strings.remoteDirectoryRoot
                        else -> crumb.name
                    }
                    TextButton(onClick = { browse(crumb.path) }, enabled = enabled && crumb.path != level.path,
                        modifier = Modifier.testTag("folder-ancestor-" + crumb.name)) { Text(label) }
                }
            }
        }
        if (shortcuts.isNotEmpty()) item {
            Text(strings.remoteDirectoryRecent, style = MaterialTheme.typography.labelMedium)
            for ((index, path) in shortcuts.withIndex()) key(path) {
                TextButton(
                    onClick = { if (currentShortcuts.getOrNull(index) == path) browse(path) },
                    enabled = enabled,
                    modifier = Modifier.fillMaxWidth().testTag("folder-recent-$index"),
                ) { Text(path, Modifier.fillMaxWidth(), maxLines = 2, overflow = TextOverflow.Ellipsis) }
            }
            HorizontalDivider()
        }
        item {
            if (hidden > 0) {
                TextButton(onClick = { showHidden = !showHidden }, enabled = enabled,
                    modifier = Modifier.testTag("folder-hidden")) {
                    Text(if (showHidden) strings.remoteDirectoryHideHidden
                        else strings.remoteDirectoryShowHidden(hidden.toLong()))
                }
            }
            if (level.truncated) Text(strings.remoteDirectoryTruncated, style = MaterialTheme.typography.bodySmall)
            if (rows.isEmpty()) Text(strings.remoteDirectoryNoSubfolders)
        }
        items(rows, key = { it.path }) { row ->
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("folder-child-" + row.name)
                    .clickable(enabled = enabled, role = Role.Button) { browse(row.path) }
                    .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(row.name, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                Icon(DshIcons.ChevronRight, contentDescription = null)
            }
        }
    }
}

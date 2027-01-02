package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.DshBottomSheet
import io.github.kouzakiumi.dsh_pocket.core.design.DshIcons
import io.github.kouzakiumi.dsh_pocket.core.design.DshSheetGutter
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.WorkspacePrefs
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import kotlinx.coroutines.*

internal data class FolderShortcut(val id: String, val label: String, val path: String?, val detail: String? = null)

internal fun folderShortcuts(s: L10n, local: Boolean, storage: Boolean, workingDir: String?) = buildList {
    if (local) {
        add(FolderShortcut("default", s.remoteDirectoryDefault, "/root/workspace", "~/workspace"))
        add(FolderShortcut("home", s.remoteDirectoryHome, "/root", "~"))
        if (storage) {
            add(FolderShortcut("phone", s.remoteDirectoryPhoneStorage, "/sdcard"))
            add(FolderShortcut("downloads", s.remoteDirectoryDownloads, "/sdcard/Download", s.remoteDirectoryDownloadsPath))
            add(FolderShortcut("documents", s.remoteDirectoryDocuments, "/sdcard/Documents", s.remoteDirectoryDocumentsPath))
        }
    } else {
        add(FolderShortcut("home", s.remoteDirectoryHome, null, "~"))
        if (workingDir != null && isAbsoluteHostDirectory(workingDir)) {
            add(FolderShortcut("default", s.remoteDirectoryDefault, workingDir, workingDir))
        }
    }
}

internal fun folderNavigationPath(input: String): String? {
    val path = input.trim()
    if (!isAbsoluteHostDirectory(path)) return null
    if (path.length == 1 || path.length == 3 && path[1] == ':') return path
    return path.removeSuffix("/")
}

internal fun DirectoryLevel.folderTitle(s: L10n, local: Boolean) = when {
    local && path == "/sdcard" -> s.remoteDirectoryPhoneStorage
    path == home || local && path == "/root" -> s.remoteDirectoryHome
    path == "/" -> s.remoteDirectoryRoot
    else -> crumbs.lastOrNull()?.name?.takeUnless { it == path }
        ?: path.trimEnd('/', '\\').substringAfterLast('/').substringAfterLast('\\').ifEmpty { path }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WorkspaceFolderLocations(
    s: L10n, picker: DirectoryPicker, carrier: DshCarrier, local: Boolean, storage: Boolean, workingDir: String?, recent: List<String>,
    dismiss: () -> Unit, browse: (String?) -> Unit, onPick: suspend (String) -> String?, onAuthRequired: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val choices = folderShortcuts(s, local, storage, workingDir)
    val currentChoices by rememberUpdatedState(choices)
    val places = recent.asSequence().filter(::isAbsoluteHostDirectory)
        .filterNot { path -> choices.any { it.path == path } }
        .filterNot { path -> local && !storage && (path == "/sdcard" || path.startsWith("/sdcard/")) }
        .distinct().take(WorkspacePrefs.MAX_RECENT).toList()
    val currentPlaces by rememberUpdatedState(places)
    var typing by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var execBusy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    fun ready() = scope.isActive && !saving && !typing && !execBusy
    fun close() { if (ready()) dismiss() }
    val canDismiss by rememberUpdatedState(ready())
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true, confirmValueChange = { canDismiss || it != SheetValue.Hidden },
    )
    DshBottomSheet(onDismissRequest = ::close, title = s.remoteDirectoryPickerTitle,
        sheetState = sheetState, modifier = Modifier.testTag("folder-locations")) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = DshSheetGutter)) {
            if (saving) LinearProgressIndicator(Modifier.fillMaxWidth())
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            if (picker.canBrowse) {
                Text(s.remoteDirectoryLocations, style = MaterialTheme.typography.labelMedium)
                choices.forEach { choice ->
                    LocationRow(choice.label, choice.detail, "folder-location-" + choice.id, !saving) {
                        if (ready() && choice in currentChoices) browse(choice.path)
                    }
                }
                if (places.isNotEmpty()) {
                    Text(s.remoteDirectoryRecent, style = MaterialTheme.typography.labelMedium)
                    places.forEachIndexed { index, path ->
                        val name = path.trimEnd('/', '\\').substringAfterLast('/').substringAfterLast('\\').ifEmpty { path }
                        LocationRow(name, path, "folder-recent-$index", !saving) {
                            if (ready() && currentPlaces.getOrNull(index) == path) browse(path)
                        }
                    }
                }
            }
            if (!local && listOf("execHostOption/watchHosts", "execHostOption/connect", "execHostOption/listDirectories", "execHostOption/createWorkspace").all(carrier::allowsEndpoint)) {
                WorkspaceExecHosts(carrier, s, { path -> onPick(path).also { if (it == null) dismiss() } },
                    onBusyChange = { execBusy = it })
            }
            LocationRow(s.remoteDirectoryEnterPath, null, "folder-type", !saving) { if (ready()) typing = true }
        }
    }
    if (typing) FolderPrompt(s, null, { typing = false }) { path ->
        if (scope.isActive && typing && !saving) {
            typing = false
            if (picker.canBrowse) browse(path) else {
                // Hosts without directory browsing validate an explicit absolute path on registration.
                saving = true
                scope.launch {
                    try {
                        val message = onPick(path)
                        ensureActive()
                        if (message == null) dismiss() else error = message
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (failure: Exception) {
                        ensureActive()
                        if (failure is DshHttpException && failure.requiresSignIn) onAuthRequired()
                        else error = s.remoteWorkspaceErrAdd
                    } finally { saving = false }
                }
            }
        }
    }
}

@Composable
private fun LocationRow(label: String, detail: String?, tag: String, enabled: Boolean, click: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag(tag)
        .clickable(enabled = enabled, role = Role.Button, onClick = click).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            detail?.let { Text(it, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis) }
        }
        Icon(DshIcons.ChevronRight, contentDescription = null)
    }
}

@Composable
internal fun FolderPrompt(s: L10n, parent: String?, close: () -> Unit, submit: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    var input by remember { mutableStateOf("") }
    val value = if (parent == null) folderNavigationPath(input) else input.trim().takeIf(::isHostFolderName)
    val invalid = input.isNotEmpty() && value == null
    AlertDialog(
        onDismissRequest = close,
        title = { Text(if (parent == null) s.remoteDirectoryEnterPath else s.remoteDirectoryNewFolder) },
        text = {
            Column {
                if (parent != null) Text(s.remoteDirectoryParentCaption(parent))
                OutlinedTextField(
                    input, { if (parent == null || fitsLimit(it, 120)) input = it }, singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("folder-input"),
                    placeholder = { Text(if (parent == null) "/root/workspace" else s.remoteDirectoryFolderName) },
                    isError = invalid,
                    supportingText = {
                        if (invalid) Text(when {
                            parent == null -> s.remoteDirectoryAbsolutePath
                            input.isBlank() -> s.remoteWorkspaceNameRequired
                            else -> s.remoteDirectoryInvalidName
                        })
                    },
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val now = if (parent == null) folderNavigationPath(input) else input.trim()
                if (scope.isActive && value != null && value == now) submit(value)
            }, enabled = value != null, modifier = Modifier.testTag("folder-input-confirm")) {
                Text(if (parent == null) s.remoteDirectoryGo else s.commonCreate)
            }
        },
        dismissButton = { TextButton(onClick = close) { Text(s.commonCancel) } },
    )
}

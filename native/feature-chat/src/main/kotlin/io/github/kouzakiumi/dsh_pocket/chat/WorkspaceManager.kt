package io.github.kouzakiumi.dsh_pocket.chat

import android.icu.text.BreakIterator
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.DshBottomSheet
import io.github.kouzakiumi.dsh_pocket.core.design.DshSheetGroup
import io.github.kouzakiumi.dsh_pocket.core.design.DshSheetGutter
import io.github.kouzakiumi.dsh_pocket.core.design.DshSpace
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.WorkspacePrefs
import io.github.kouzakiumi.dsh_pocket.core.protocol.Workspace
import io.github.kouzakiumi.dsh_pocket.core.protocol.WorkspaceEnvironment
import io.github.kouzakiumi.dsh_pocket.core.protocol.isAbsoluteHostDirectory
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Keep the row the user saw so the host can recheck it immediately before writing. */
sealed interface WorkspaceEdit {
    val workspace: Workspace? get() = null

    data class Add(val path: String) : WorkspaceEdit
    data class Directories(
        override val workspace: Workspace,
        val environment: WorkspaceEnvironment,
        val paths: List<String> = environment.directories,
    ) : WorkspaceEdit
    data class Rename(override val workspace: Workspace, val title: String) : WorkspaceEdit
    data class Remove(override val workspace: Workspace) : WorkspaceEdit
    data class Move(override val workspace: Workspace, val up: Boolean) : WorkspaceEdit
}

private const val NAME_LIMIT = 80
private const val GROUP_LIMIT = 24
private class WorkspaceMenu(val row: Workspace)
private class GroupChoice(val row: Workspace, val previous: String?)

/** Like Flutter TextField.maxLength, count user-perceived characters, including combined emoji. */
fun workspaceNameFits(title: String): Boolean = fitsLimit(title, NAME_LIMIT)

internal fun fitsLimit(title: String, limit: Int): Boolean {
    if (title.length <= limit) return true
    val characters = BreakIterator.getCharacterInstance(Locale.ROOT)
    characters.setText(title)
    return characters.next(limit + 1) == BreakIterator.DONE
}

internal fun Workspace.managerLabel(strings: L10n): String = when (val name = title.trim()) {
    "default-workspace" -> strings.stateDefaultWorkspace
    "" -> path.trimEnd('/', '\\').substringAfterLast('/').substringAfterLast('\\').ifBlank { path }
    else -> name
}

internal fun L10n.workspaceChatCount(count: Int): String =
    if (count > 0) remoteWorkspaceChatCount(count.toLong()) else remoteWorkspaceNoChats

private fun WorkspaceEdit.currentIn(rows: List<Workspace>): Boolean {
    val target = workspace ?: return true
    val index = rows.indexOfFirst { it.workspaceId == target.workspaceId }
    if (index < 0 || rows[index] != target) return false
    return this !is WorkspaceEdit.Move || (if (up) index > 0 else index < rows.lastIndex)
}

/**
 * A null initialWorkspace opens the full management page. A drawer long press opens
 * just its action sheet. Keep listState above temporary picker or import routes.
 * The caller owns the login and discards this composition when it retires.
 * A null edit result is success, otherwise it is
 * a localized error. Never reorder or remove rows based on a late write response.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WorkspaceManager(
    workspaces: List<Workspace>,
    strings: L10n,
    enabled: Boolean,
    onDismiss: () -> Unit,
    onBrowse: () -> Unit,
    onEdit: suspend (WorkspaceEdit) -> String?,
    prefs: WorkspacePrefs = WorkspacePrefs(),
    onPinWorkspace: ((Workspace, Boolean) -> Unit)? = null,
    onGroupWorkspace: ((Workspace, String?) -> Unit)? = null,
    onImport: ((Workspace) -> Unit)? = null,
    initialWorkspace: Workspace? = null,
    initialChatCount: Int = 0,
    local: Boolean = false,
    chatCounts: Map<String, Int> = emptyMap(),
    onNewConversation: ((Workspace) -> Unit)? = null,
    listState: LazyListState = rememberLazyListState(),
    environments: Map<String, WorkspaceEnvironment> = emptyMap(),
    onRetry: (() -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()
    val currentRows by rememberUpdatedState(workspaces)
    val currentPrefs by rememberUpdatedState(prefs)
    val pin by rememberUpdatedState(onPinWorkspace)
    val assign by rememberUpdatedState(onGroupWorkspace)
    val importChats by rememberUpdatedState(onImport)
    val newChat by rememberUpdatedState(onNewConversation)
    val browse by rememberUpdatedState(onBrowse)
    val labels = remember(strings) { ChatHomeLabels.from(strings) }
    var selectedMenu by remember(initialWorkspace) { mutableStateOf(initialWorkspace?.let(::WorkspaceMenu)) }
    val available by rememberUpdatedState(enabled)
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var editor by remember { mutableStateOf<WorkspaceEdit?>(null) }
    var grouping by remember { mutableStateOf<GroupChoice?>(null) }

    fun active(row: Workspace): Boolean = scope.isActive && available && !busy && editor == null && row in currentRows

    fun submit(edit: WorkspaceEdit, from: WorkspaceEdit?) {
        if (!scope.isActive || !available || busy || grouping != null || editor !== from || !edit.currentIn(currentRows)) return
        if (edit is WorkspaceEdit.Move && currentRows != workspaces) return
        busy = true
        error = null
        scope.launch {
            try {
                val failure = onEdit(edit)
                ensureActive()
                if (failure == null) editor = null else error = failure
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                ensureActive()
                error = strings.commonFailedTryAgain
            } finally {
                busy = false
            }
        }
    }

    fun begin(edit: WorkspaceEdit) {
        if (edit is WorkspaceEdit.Move) {
            submit(edit, null)
        } else if (scope.isActive && available && !busy && grouping == null && editor == null && edit.currentIn(currentRows)) {
            error = null
            editor = edit
        }
    }

    val pending = editor
    val choice = grouping
    val canEdit = enabled && !busy && pending == null && choice == null
    val menu = selectedMenu
    fun closeMenu(target: WorkspaceMenu) {
        if (!scope.isActive || selectedMenu !== target) return
        selectedMenu = null
        if (initialWorkspace != null) onDismiss()
    }
    fun back() {
        if (!scope.isActive || busy && editor != null) return
        when {
            editor != null -> { editor = null; error = null }
            grouping != null -> grouping = null
            menu != null -> closeMenu(menu)
            else -> onDismiss()
        }
    }
    if (initialWorkspace == null) {
        BackHandler(onBack = ::back)
        fun pageAvailable() = scope.isActive && available && !busy && editor == null && grouping == null && selectedMenu == null
        WorkspaceManagerPage(
            workspaces, strings, labels, prefs, chatCounts, local, listState,
            enabled = canEdit && menu == null,
            onBack = ::back,
            onBrowse = { if (pageAvailable()) browse() },
            onAdd = { if (pageAvailable()) begin(WorkspaceEdit.Add("")) },
            onOpen = { row ->
                if (pageAvailable() && row in currentRows) {
                    error = null
                    selectedMenu = WorkspaceMenu(row)
                }
            },
            onMove = { if (pageAvailable()) begin(it) },
            status = {
                if (pending == null) Column {
                    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    error?.let { WorkspaceError(it, Modifier.navigationBarsPadding().padding(DshSpace.lg)) }
                    if (onRetry != null && !busy) Surface(
                        Modifier.fillMaxWidth().navigationBarsPadding()
                            .padding(horizontal = DshSpace.lg, vertical = DshSpace.sm),
                        shape = DshThemeTokens.style.cardShape(),
                        color = MaterialTheme.colorScheme.errorContainer,
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(start = 12.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            ChatGlyph(0xe060, size = 18, color = MaterialTheme.colorScheme.error)
                            Text(
                                if (enabled) strings.shellChatsLoadFailed else strings.remoteWorkspaceErrLoad,
                                Modifier.weight(1f).testTag("workspaces-failed"),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                            )
                            TextButton(onClick = onRetry, modifier = Modifier.testTag("workspaces-retry")) {
                                Text(strings.commonRetry)
                            }
                        }
                    }
                }
            },
        )
    }
    // Never let a retained action or confirmation follow a reused id into a new path.
    if (menu != null && menu.row !in workspaces && !busy) {
        LaunchedEffect(menu) { closeMenu(menu) }
    } else if (menu != null) key(menu) {
        val row = menu.row
        val id = row.workspaceId
        val pinned = id in prefs.pinned
        val group = prefs.groups[id]
        val count = chatCounts[id] ?: if (initialWorkspace == null) 0 else initialChatCount
        val lifetime = rememberCoroutineScope()
        fun current() = lifetime.isActive && selectedMenu === menu && active(row) && grouping == null
        fun edit(action: WorkspaceEdit) {
            if (!current()) return
            if (initialWorkspace == null) selectedMenu = null
            begin(action)
        }
        DshBottomSheet(
            onDismissRequest = { if (!busy && editor == null && grouping == null) closeMenu(menu) },
            modifier = Modifier.testTag("workspace-actions"), title = row.managerLabel(strings),
            closeContentDescription = strings.commonClose, showDragHandle = false,
        ) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                Text(drawerPath(row.path, local, labels.phoneStorage, labels.phonePath),
                    Modifier.padding(horizontal = DshSheetGutter), style = MaterialTheme.typography.bodySmall,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(strings.workspaceChatCount(count), Modifier.padding(horizontal = DshSheetGutter).padding(bottom = 16.dp),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (pending == null) error?.let { WorkspaceError(it, Modifier.padding(horizontal = DshSheetGutter)) }
                DshSheetGroup {
                    if (onNewConversation != null) DrawerAction(strings.remoteWorkspaceNewChatHere, 0xe03f,
                        "workspace-new-$id", canEdit) {
                        if (current()) newChat?.let { start ->
                            selectedMenu = null
                            start(row)
                        }
                    }
                    val environment = row.defaultEnvironmentId?.let(environments::get)
                    if (environment != null) DrawerAction(strings.workspaceDirectories, 0xe089, "workspace-dirs-$id", canEdit) {
                        edit(WorkspaceEdit.Directories(row, environment))
                    }
                    if (onImport != null) DrawerAction(strings.dsImportTitle, 0xe02d, "workspace-import-$id", canEdit) {
                        if (current()) importChats?.let { start ->
                            if (initialWorkspace == null) selectedMenu = null
                            start(row)
                        }
                    }
                    DrawerAction(strings.commonRename, 0xe034, "workspace-rename-$id", canEdit) {
                        edit(WorkspaceEdit.Rename(row, row.managerLabel(strings)))
                    }
                    if (onPinWorkspace != null) key(pinned) {
                        val pinLifetime = rememberCoroutineScope()
                        DrawerAction(if (pinned) strings.remoteWorkspaceUnpin else strings.commonPin,
                            if (pinned) 0xe046 else 0xe045, if (pinned) "workspace-unpin-$id" else "workspace-pin-$id", canEdit) {
                            if (pinLifetime.isActive && current() && (id in currentPrefs.pinned) == pinned)
                                pin?.invoke(row, !pinned)
                        }
                    }
                    if (onGroupWorkspace != null) DrawerAction(strings.remoteWorkspaceGroup, 0xe08b,
                        "workspace-group-$id", canEdit, group ?: strings.remoteWorkspaceUngrouped) {
                        if (current() && currentPrefs.groups[id] == group) grouping = GroupChoice(row, group)
                    }
                }
                DshSheetGroup(Modifier.padding(top = 12.dp)) {
                    DrawerAction(strings.remoteWorkspaceRemoveAction, 0xe033, "workspace-remove-$id", canEdit, danger = true) {
                        edit(WorkspaceEdit.Remove(row))
                    }
                }
            }
        }
    }

    if (choice != null) {
        val row = choice.row
        if (onGroupWorkspace == null || !enabled || row !in workspaces || prefs.groups[row.workspaceId] != choice.previous) {
            LaunchedEffect(choice) { if (grouping === choice) grouping = null }
        } else key(choice) {
            val names = remember(workspaces, prefs.groups) {
                workspaces.mapNotNull { prefs.groups[it.workspaceId] }.distinct()
            }
            WorkspaceGroupDialog(
                strings, choice.previous, names,
                onCancel = { if (grouping === choice) grouping = null },
                onPick = { group ->
                    if (active(row) && grouping === choice && currentPrefs.groups[row.workspaceId] == choice.previous) {
                        grouping = null
                        assign?.invoke(row, group)
                    }
                },
            )
        }
    }

    if (pending != null) {
        // A successful write may reach the feed before its RPC completes. Keep the
        // in-flight operation, but never reuse a confirmation after a row changed.
        if (!busy && !pending.currentIn(workspaces)) {
            LaunchedEffect(pending) {
                if (editor === pending) editor = null
            }
        } else key(pending) {
            val stale = pending is WorkspaceEdit.Directories &&
                environments[pending.environment.environmentId] != pending.environment
            WorkspaceEditDialog(
                pending, strings, enabled && !busy && !stale, busy,
                if (stale && !busy) strings.workspaceDirectoriesChanged
                else error ?: strings.remoteWorkspaceErrLoad.takeIf { !enabled && !busy },
                onChange = { error = null },
                onCancel = {
                    if (!busy && editor === pending) {
                        editor = null
                        error = null
                    }
                },
                onConfirm = { submit(it, pending) },
            )
        }
    }
}

@Composable
private fun WorkspaceGroupDialog(
    strings: L10n,
    current: String?,
    names: List<String>,
    onCancel: () -> Unit,
    onPick: (String?) -> Unit,
) {
    var text by remember { mutableStateOf("") }
    val name = text.trim()
    val fits = fitsLimit(name, GROUP_LIMIT)
    val canCreate = name.isNotEmpty() && fits && name !in names
    val currentNames by rememberUpdatedState(names)
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(strings.remoteWorkspaceGroup) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(
                    value = text, onValueChange = { text = it },
                    modifier = Modifier.fillMaxWidth().testTag("workspace-group-name"),
                    label = { Text(strings.remoteWorkspaceGroupName) },
                    singleLine = true, isError = !fits,
                )
                if (!fits) Text(strings.engineFieldMaxCharacters(GROUP_LIMIT.toLong()), color = MaterialTheme.colorScheme.error)
                TextButton(
                    onClick = { onPick(null) },
                    modifier = Modifier.testTag("workspace-ungroup").semantics { selected = current == null },
                ) { Text(strings.remoteWorkspaceUngrouped) }
                for ((index, group) in names.withIndex()) {
                    TextButton(
                        onClick = { if (currentNames.getOrNull(index) == group) onPick(group) },
                        modifier = Modifier.testTag("workspace-group-choice-$index").semantics { selected = group == current },
                    ) { Text(group) }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { if (canCreate && name == text.trim() && name !in currentNames) onPick(name) },
                enabled = canCreate,
                modifier = Modifier.testTag("workspace-confirm-group"),
            ) { Text(strings.remoteWorkspaceNewGroup) }
        },
        dismissButton = {
            TextButton(onClick = onCancel, modifier = Modifier.testTag("workspace-cancel-group")) {
                Text(strings.commonCancel)
            }
        },
    )
}

@Composable
private fun WorkspaceError(message: String, modifier: Modifier = Modifier) {
    Text(
        message, modifier.testTag("workspace-error").semantics { liveRegion = LiveRegionMode.Polite },
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error,
    )
}

@Composable
private fun WorkspaceEditDialog(
    edit: WorkspaceEdit,
    strings: L10n,
    enabled: Boolean,
    busy: Boolean,
    error: String?,
    onChange: () -> Unit,
    onCancel: () -> Unit,
    onConfirm: (WorkspaceEdit) -> Unit,
) {
    val adding = edit is WorkspaceEdit.Add
    val removing = edit is WorkspaceEdit.Remove
    val initial = (edit as? WorkspaceEdit.Rename)?.title.orEmpty()
    var text by remember { mutableStateOf(initial) }
    val value = text.trim()
    val validation = when {
        removing -> null
        adding -> if (isAbsoluteHostDirectory(value)) null else strings.remoteDirectoryAbsolutePath
        value.isEmpty() -> strings.remoteWorkspaceNameRequired
        !workspaceNameFits(value) -> strings.engineFieldMaxCharacters(NAME_LIMIT.toLong())
        else -> null
    }
    val canConfirm = enabled && validation == null && (removing || value != initial)
    val (title, confirm, tag) = when (edit) {
        is WorkspaceEdit.Add -> Triple(strings.remoteWorkspaceAdd, strings.commonAdd, "workspace-confirm-add")
        is WorkspaceEdit.Rename -> Triple(strings.remoteWorkspaceRename, strings.commonRename, "workspace-confirm-rename")
        is WorkspaceEdit.Remove -> Triple(
            strings.remoteWorkspaceRemoveTitle(edit.workspace.managerLabel(strings)), strings.remoteWorkspaceRemove,
            "workspace-confirm-remove",
        )
        is WorkspaceEdit.Directories -> {
            WorkspaceDirectoriesDialog(edit, strings, enabled, error, onChange, onCancel, onConfirm)
            return
        }
        is WorkspaceEdit.Move -> return
    }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(DshSpace.sm)) {
                if (edit is WorkspaceEdit.Remove) {
                    Text(strings.remoteWorkspaceRemoveBody)
                    Text(edit.workspace.path, style = MaterialTheme.typography.bodySmall)
                } else {
                    OutlinedTextField(
                        value = text, onValueChange = { text = it; onChange() },
                        modifier = Modifier.fillMaxWidth().testTag(if (adding) "workspace-path" else "workspace-name"),
                        enabled = !busy, singleLine = true,
                        label = { Text(if (adding) strings.engineFieldPath else strings.remoteWorkspaceName) },
                        isError = validation != null && text.isNotEmpty(),
                    )
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (error != null) WorkspaceError(error)
                else if (validation != null) Text(validation, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (canConfirm) onConfirm(when (edit) {
                        is WorkspaceEdit.Add -> edit.copy(path = value)
                        is WorkspaceEdit.Rename -> edit.copy(title = value)
                        else -> edit
                    })
                },
                enabled = canConfirm,
                modifier = Modifier.testTag(tag),
            ) { Text(confirm) }
        },
        dismissButton = {
            TextButton(onClick = onCancel, enabled = !busy, modifier = Modifier.testTag("workspace-cancel")) {
                Text(strings.commonCancel)
            }
        },
    )
}

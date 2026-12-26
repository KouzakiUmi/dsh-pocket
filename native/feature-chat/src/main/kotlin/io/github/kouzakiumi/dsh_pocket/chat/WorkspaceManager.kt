package io.github.kouzakiumi.dsh_pocket.chat

import android.icu.text.BreakIterator
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.DshBottomSheet
import io.github.kouzakiumi.dsh_pocket.core.design.DshIcons
import io.github.kouzakiumi.dsh_pocket.core.design.DshSheetGutter
import io.github.kouzakiumi.dsh_pocket.core.design.DshSpace
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.Workspace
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
    data class Rename(override val workspace: Workspace, val title: String) : WorkspaceEdit
    data class Remove(override val workspace: Workspace) : WorkspaceEdit
    data class Move(override val workspace: Workspace, val up: Boolean) : WorkspaceEdit
}

private const val NAME_LIMIT = 80

/** Like Flutter TextField.maxLength, count user-perceived characters, including combined emoji. */
fun workspaceNameFits(title: String): Boolean {
    if (title.length <= NAME_LIMIT) return true
    val characters = BreakIterator.getCharacterInstance(Locale.ROOT)
    characters.setText(title)
    return characters.next(NAME_LIMIT + 1) == BreakIterator.DONE
}

private fun Workspace.label(strings: L10n): String = when (val name = title.trim()) {
    "default-workspace" -> strings.stateDefaultWorkspace
    "" -> path.trimEnd('/', '\\').substringAfterLast('/').substringAfterLast('\\').ifBlank { path }
    else -> name
}

private fun WorkspaceEdit.currentIn(rows: List<Workspace>): Boolean {
    val target = workspace ?: return true
    val index = rows.indexOfFirst { it.workspaceId == target.workspaceId }
    if (index < 0 || rows[index] != target) return false
    return this !is WorkspaceEdit.Move || (if (up) index > 0 else index < rows.lastIndex)
}

/**
 * Render the host's existing workspace feed. The caller owns the login and discards
 * this composition when it retires. A null edit result is success, otherwise it is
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
) {
    val scope = rememberCoroutineScope()
    val currentRows by rememberUpdatedState(workspaces)
    val available by rememberUpdatedState(enabled)
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var editor by remember { mutableStateOf<WorkspaceEdit?>(null) }

    fun submit(edit: WorkspaceEdit, from: WorkspaceEdit?) {
        if (!scope.isActive || !available || busy || editor !== from || !edit.currentIn(currentRows)) return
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
        } else if (scope.isActive && available && !busy && editor == null && edit.currentIn(currentRows)) {
            error = null
            editor = edit
        }
    }

    val pending = editor
    val canEdit = enabled && !busy && pending == null
    DshBottomSheet(onDismissRequest = onDismiss, modifier = Modifier.testTag("workspace-manager")) {
        Row(
            Modifier.fillMaxWidth().padding(start = DshSheetGutter, end = DshSpace.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                strings.remoteWorkspaceManage, Modifier.weight(1f).semantics { heading() },
                style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            IconButton(onClick = onDismiss, modifier = Modifier.testTag("workspace-close")) {
                Icon(DshIcons.Close, contentDescription = strings.commonClose)
            }
        }
        if (pending == null) {
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            error?.let { WorkspaceError(it, Modifier.padding(horizontal = DshSheetGutter)) }
        }
        LazyColumn(
            modifier = Modifier.fillMaxWidth().heightIn(max = 540.dp).testTag("workspace-list"),
            contentPadding = PaddingValues(horizontal = DshSheetGutter),
        ) {
            item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(DshSpace.sm)) {
                    FilledTonalButton(
                        onClick = onBrowse, enabled = canEdit,
                        modifier = Modifier.weight(1f).testTag("workspace-browse"),
                    ) { Text(strings.remoteDirectoryPickerTitle) }
                    TextButton(
                        onClick = { begin(WorkspaceEdit.Add("")) }, enabled = canEdit,
                        modifier = Modifier.weight(1f).testTag("workspace-add"),
                    ) { Text(strings.remoteDirectoryEnterPath) }
                }
            }
            if (workspaces.isEmpty()) item {
                Text(strings.remoteWorkspaceEmpty, Modifier.padding(top = DshSpace.lg), style = MaterialTheme.typography.titleMedium)
                Text(strings.remoteWorkspaceEmptyHint, style = MaterialTheme.typography.bodyMedium)
            }
            itemsIndexed(workspaces, key = { _, row -> row.workspaceId }) { index, row ->
                WorkspaceRow(row, strings, canEdit, index > 0, index < workspaces.lastIndex, ::begin)
            }
        }
    }

    if (pending != null) {
        // A successful write may reach the feed before its RPC completes. Keep the
        // in-flight operation, but never reuse a confirmation after a row changed.
        if (!busy && (!enabled || !pending.currentIn(workspaces))) {
            LaunchedEffect(pending) {
                if (editor === pending) editor = null
            }
        } else key(pending) {
            WorkspaceEditDialog(
                pending, strings, enabled && !busy, error,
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
private fun WorkspaceRow(
    row: Workspace,
    strings: L10n,
    enabled: Boolean,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onEdit: (WorkspaceEdit) -> Unit,
) {
    val id = row.workspaceId
    val title = row.label(strings)
    HorizontalDivider(Modifier.padding(vertical = DshSpace.sm))
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(row.path, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        IconButton(
            onClick = { onEdit(WorkspaceEdit.Move(row, up = true)) }, enabled = enabled && canMoveUp,
            modifier = Modifier.testTag("workspace-up-$id"),
        ) { Icon(DshIcons.ChevronRight, strings.moveUp, Modifier.rotate(-90f)) }
        IconButton(
            onClick = { onEdit(WorkspaceEdit.Move(row, up = false)) }, enabled = enabled && canMoveDown,
            modifier = Modifier.testTag("workspace-down-$id"),
        ) { Icon(DshIcons.ChevronRight, strings.moveDown, Modifier.rotate(90f)) }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        TextButton(
            onClick = { onEdit(WorkspaceEdit.Rename(row, title)) }, enabled = enabled,
            modifier = Modifier.weight(1f, fill = false).testTag("workspace-rename-$id"),
        ) { Text(strings.commonRename) }
        TextButton(
            onClick = { onEdit(WorkspaceEdit.Remove(row)) }, enabled = enabled,
            modifier = Modifier.weight(1f, fill = false).testTag("workspace-remove-$id"),
        ) { Text(strings.remoteWorkspaceRemove) }
    }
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
            strings.remoteWorkspaceRemoveTitle(edit.workspace.label(strings)), strings.remoteWorkspaceRemove,
            "workspace-confirm-remove",
        )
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
                        enabled = enabled, singleLine = true,
                        label = { Text(if (adding) strings.engineFieldPath else strings.remoteWorkspaceName) },
                        isError = validation != null && text.isNotEmpty(),
                    )
                }
                if (!enabled) LinearProgressIndicator(Modifier.fillMaxWidth())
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
            TextButton(onClick = onCancel, enabled = enabled, modifier = Modifier.testTag("workspace-cancel")) {
                Text(strings.commonCancel)
            }
        },
    )
}

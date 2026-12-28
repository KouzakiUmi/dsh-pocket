package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import io.github.kouzakiumi.dsh_pocket.core.design.DshSpace
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.isAbsoluteHostDirectory

@Composable
internal fun WorkspaceDirectoriesDialog(
    edit: WorkspaceEdit.Directories,
    strings: L10n,
    enabled: Boolean,
    error: String?,
    onChange: () -> Unit,
    onCancel: () -> Unit,
    onConfirm: (WorkspaceEdit) -> Unit,
) {
    var paths by remember(edit) { mutableStateOf(edit.paths) }
    var draft by remember(edit) { mutableStateOf("") }
    val candidate = draft.trim()
    val canAdd = isAbsoluteHostDirectory(candidate) && candidate !in paths
    fun replace(next: List<String>) {
        paths = next
        onChange()
    }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(strings.workspaceDirectories) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(DshSpace.sm)) {
                Text(strings.workspaceDirectoriesHint, style = MaterialTheme.typography.bodySmall)
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                paths.forEachIndexed { index, path ->
                    Text(path, style = MaterialTheme.typography.bodyMedium)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        TextButton(
                            { replace(listOf(path) + paths.filterNot { it == path }) },
                            Modifier.weight(1f).testTag("workspace-main-$index"),
                            enabled = enabled && index > 0,
                        ) { Text(if (index == 0) strings.workspaceMainDirectory else strings.workspaceMakeMain) }
                        if (paths.size > 1) TextButton(
                            { replace(paths.filterNot { it == path }) },
                            Modifier.testTag("workspace-remove-dir-$index"), enabled = enabled,
                        ) { Text(strings.remoteWorkspaceRemove) }
                    }
                }
                OutlinedTextField(
                    draft, { draft = it; onChange() }, Modifier.fillMaxWidth().testTag("workspace-add-dir-path"),
                    singleLine = true, enabled = enabled, label = { Text(strings.workspaceAddDirectory) },
                    isError = candidate.isNotEmpty() && !canAdd,
                )
                if (candidate.isNotEmpty() && !canAdd) Text(strings.workspaceDirectoriesInvalid, color = MaterialTheme.colorScheme.error)
                TextButton({
                    replace(paths + candidate)
                    draft = ""
                }, Modifier.testTag("workspace-add-dir"), enabled = enabled && canAdd) {
                    Text(strings.workspaceAddDirectory)
                }
            }
        },
        confirmButton = {
            Button(
                { onConfirm(edit.copy(paths = paths)) }, Modifier.testTag("workspace-save-dirs"),
                enabled = enabled && candidate.isEmpty() && paths != edit.paths,
            ) { Text(strings.commonSave) }
        },
        dismissButton = { TextButton(onCancel) { Text(strings.commonCancel) } },
    )
}

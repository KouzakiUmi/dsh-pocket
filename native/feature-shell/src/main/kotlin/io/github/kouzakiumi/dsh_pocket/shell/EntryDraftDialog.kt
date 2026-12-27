package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.chat.ChatHomeStatus
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*

@Composable
internal fun EntryProblem(message: String, strings: L10n, close: () -> Unit) {
    AlertDialog(
        onDismissRequest = close,
        text = { Text(message, Modifier.testTag("entry-problem")) },
        confirmButton = { TextButton(onClick = close, modifier = Modifier.testTag("entry-close")) {
            Text(strings.commonClose)
        } },
    )
}

/** The sender may be an arbitrary application. The user chooses whether to start a draft. */
@Composable
internal fun EntryDraftDialog(
    model: ChatHostModel,
    delivery: ShellDelivery,
    entry: ShellEntry.Compose,
    strings: L10n,
    status: ChatHomeStatus,
    actions: WorkspaceActions?,
    webDraft: (() -> Unit)? = null,
) {
    val share = entry.share
    val total = (share?.let { it.images.size + it.files.size } ?: 0) + if (entry.replay != null) 1 else 0
    if (share != null && share.text.isBlank() && total == 0) {
        EntryProblem(strings.stateShareFileUnreadable, strings) { model.finishEntry(delivery) }
        return
    }
    val busy = delivery.creating || status == ChatHomeStatus.Loading
    val workspace = if (webDraft != null) null else
        model.workspace?.workspaces?.firstOrNull { it.workspaceId == model.drawer?.workspaceId }
    fun dismiss() {
        if (!delivery.creating) model.finishEntry(delivery)
    }
    AlertDialog(
        onDismissRequest = ::dismiss,
        modifier = Modifier.testTag("entry-preview"),
        title = { Text(if (entry.voice) strings.chatVoiceInput else strings.commonNewChat) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (share != null) {
                    if (share.text.isNotBlank()) Text(share.text.take(1200), Modifier.testTag("entry-preview-text"))
                    if (total > 0) Text(strings.chatFile + " × " + total)
                    entry.replay?.let { Text(it.name, Modifier.testTag("entry-replay-file")) }
                    if (share.skipped > 0) {
                        Text(strings.stateShareFileUnreadable, color = MaterialTheme.colorScheme.error)
                    }
                }
                if (workspace != null) Text(workspace.title.ifBlank { workspace.path })
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                else if (status == ChatHomeStatus.Failed || delivery.failure) {
                    Text(if (model.workspaceFailed) strings.remoteWorkspaceErrLoad else strings.commonFailedTryAgain,
                        color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (status == ChatHomeStatus.Failed && (delivery.createdId == null || actions == null)) {
                    if (model.status == ChatHomeStatus.Failed) model.refresh()
                    if (model.workspaceFailed) model.followWorkspace()
                } else if (webDraft != null) webDraft()
                else if (actions != null) model.composeEntry(delivery, actions)
            }, enabled = !busy, modifier = Modifier.testTag("entry-confirm")) {
                Text(if (status == ChatHomeStatus.Failed || delivery.failure) strings.commonRetry else strings.commonNewChat)
            }
        },
        dismissButton = {
            TextButton(onClick = ::dismiss, enabled = !delivery.creating, modifier = Modifier.testTag("entry-cancel")) {
                Text(strings.commonCancel)
            }
        },
    )
}

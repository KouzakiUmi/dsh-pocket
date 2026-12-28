package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import io.github.kouzakiumi.dsh_pocket.chat.ChatHomeStatus
import io.github.kouzakiumi.dsh_pocket.chat.WorkspaceImportHost
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsRow
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsScaffold
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsSection
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionSummary
import io.github.kouzakiumi.dsh_pocket.core.protocol.WorkspaceSnapshot

internal fun workspaceChatCounts(snapshot: WorkspaceSnapshot, sessions: List<SessionSummary>): Map<String, Int> {
    val listed = sessions.asSequence()
        .filterNot { it.blank || it.isSubagent || it.sessionId in snapshot.archivedIds }
        .map { it.sessionId }.toHashSet()
    return snapshot.workspaces.associate { row ->
        row.workspaceId to row.sessionIds.toSet().count { it in listed }
    }
}

/** One destination for the drawer, settings, feature list and external links, including Web home. */
@Composable
internal fun WorkspaceManagement(
    model: ChatHostModel, carrier: DshCarrier, strings: L10n,
    current: () -> Boolean, back: () -> Unit, chat: () -> Unit,
) {
    // The list belongs to the visit. A replacement baseline must retire the editor and all
    // confirmations, while returning from the folder picker should keep the visible section.
    val scroll = rememberLazyListState()
    val actions = model.workspaceActions
    val registry = model.workspace.takeIf { actions != null }
    val status = model.status
    val failed = model.workspaceFailed || status == ChatHomeStatus.Failed
    val ready = actions != null && registry != null && status == ChatHomeStatus.Ready && !failed
    val importer = WorkspaceImportHost(carrier, strings, ready, registry?.workspaces,
        current = { current() && status != ChatHomeStatus.SignInRequired && !model.agentOnly },
        onAuthRequired = { if (current()) model.workspaceActions?.authenticationFailed() },
        onImported = { if (current()) model.refresh() },
        canOpen = { id -> current() && model.sessions.any { it.sessionId == id } },
        onOpen = { row, id ->
            val live = model.workspaceActions
            if (current() && live != null && row in model.workspace?.workspaces.orEmpty()) {
                model.filterWorkspace(live, row.workspaceId)
                model.open(id)
                chat()
            }
        })
    if (ready && actions != null && registry != null) {
        key(actions) {
            WorkspaceDialogs(model, actions, registry, strings, false, importer, null,
                listState = scroll, onNewConversation = { row ->
                    if (current() && model.startWorkspaceChat(actions, row)) chat()
                }, dismiss = back)
        }
        return
    }
    DshSettingsScaffold(strings.remoteWorkspace, onNavigateBack = back, backContentDescription = strings.commonBack) {
        item("workspace-status") {
            DshSettingsSection {
                when {
                    model.agentOnly -> DshSettingsRow(strings.remoteUnavailable)
                    status == ChatHomeStatus.SignInRequired -> DshSettingsRow(strings.remoteSignInAgain,
                        Modifier.testTag("workspaces-sign-in"), onClick = {
                            if (current()) model.signInToDirectoryAgain(carrier)
                        })
                    failed -> {
                        DshSettingsRow(strings.remoteWorkspaceErrLoad, Modifier.testTag("workspaces-failed"))
                        DshSettingsRow(strings.commonRetry, Modifier.testTag("workspaces-retry"), onClick = {
                            if (current()) {
                                if (model.status == ChatHomeStatus.Failed) model.refresh()
                                if (model.workspaceFailed) model.followWorkspace()
                            }
                        })
                    }
                    else -> DshSettingsRow(strings.stateLoading, Modifier.testTag("workspaces-loading"))
                }
            }
        }
    }
}

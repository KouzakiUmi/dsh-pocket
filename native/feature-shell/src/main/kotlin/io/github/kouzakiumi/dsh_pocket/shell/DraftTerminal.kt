package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.runtime.*
import io.github.kouzakiumi.dsh_pocket.chat.ChatHomeStatus
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import io.github.kouzakiumi.dsh_pocket.terminal.*
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Resolve exactly the workspace shown above the draft. Never substitute the host default
 * when a chosen workspace disappears during a terminal handshake. */
internal data class DraftTerminalFolder(val selected: String?, val id: String?, val cwd: String?) {
    fun matches(selection: String?, workspaces: List<Workspace>) =
        selected == selection && (id == null || workspaces.singleOrNull { it.workspaceId == id }?.path == cwd)
}

internal fun draftTerminalFolder(
    selected: String?, defaultCwd: String?, workspaces: List<Workspace>, sessions: List<SessionSummary>,
): DraftTerminalFolder? {
    val folder = newChatWorkspace(selected, defaultCwd, workspaces, sessions)
    if (selected != null && folder == null) return null
    if (folder != null && (folder.path.isBlank() || folder.workspaceId.isBlank() ||
            workspaces.count { it.workspaceId == folder.workspaceId } != 1)) return null
    return DraftTerminalFolder(selected, folder?.workspaceId, folder?.path ?: defaultCwd)
}

internal suspend fun DraftTerminalFolder.open(
    carrier: DshCarrier, draft: NewConversation, current: () -> Boolean,
): AgentTerminal = agentTerminal(carrier, cwd, current = current, legacyOwnsFolder = true) {
    // A host terminal needs no session. Only an explicit legacy response reaches this branch.
    check(current() && carrier.allowsEndpoint("session/list") && !draft.busy)
    val directory = SessionDirectory.from(carrier) { check(current()) }
    val preset = draft.effectivePreset()
    val session = draft.allocate(id, preset) {
        check(current() && carrier.allowsEndpoint("session/create"))
        val created = directory.createSession(workspaceId = id, cwd = cwd.takeIf { id == null }, agentPreset = preset)
        currentCoroutineContext().ensureActive()
        check(current() && created.sessionId != HOST_TERMINAL_OWNER)
        created.sessionId
    }
    check(current() && !draft.busy && draft.effectivePreset() == preset)
    val row = directory.listSessions().singleOrNull { it.sessionId == session }
    currentCoroutineContext().ensureActive()
    check(current() && row != null && !row.isSubagent && (cwd == null || row.cwd == cwd))
    session
}

@Composable
internal fun DraftTerminal(
    model: ChatHostModel, carrier: DshCarrier, strings: L10n,
    current: () -> Boolean, back: () -> Unit,
) {
    val login = remember { model.loginIdentity }
    val revision = remember { model.modelRevision }
    val draft = remember { model.newChat }
    val actions = remember { model.workspaceActions }
    val folder = remember {
        draftTerminalFolder(model.drawer?.workspaceId, model.defaultCwd,
            model.workspace?.workspaces.orEmpty(), model.sessions)
    }
    fun active() = current() && model.owns(carrier) && model.loginIdentity == login &&
        model.modelRevision == revision && model.workspaceActions === actions &&
        model.newChat === draft && model.selection == null && model.status != ChatHomeStatus.SignInRequired &&
        folder?.matches(model.drawer?.workspaceId, model.workspace?.workspaces.orEmpty()) == true
    if (draft == null || actions == null || folder == null || !active()) {
        LaunchedEffect(Unit) { back() }
        return
    }
    CheckedTerminal(strings, ::active, back, carrier.canRequestAgentTerminal()) { valid ->
        folder.open(carrier, draft, valid)
    }
}

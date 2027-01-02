package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.runtime.*
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.navigation.NavBackStackEntry
import io.github.kouzakiumi.dsh_pocket.chat.ChatHomeStatus
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import io.github.kouzakiumi.dsh_pocket.terminal.*
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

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

/** Read one fresh grant without restarting the chat or keeping a second drawer feed. */
internal suspend fun DshCarrier.readTerminalWorkspace(current: () -> Boolean = { true }): WorkspaceSnapshot? {
    if (!allowsEndpoint("workspace/follow")) return null
    return withTimeoutOrNull(10_000) {
        readWhenReady(current) { workspaceFeed(this@readTerminalWorkspace).first() }
    }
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
    val row = readWhenReady(current) { directory.listSessions() }.singleOrNull { it.sessionId == session }
    currentCoroutineContext().ensureActive()
    check(current() && row != null && !row.isSubagent && (cwd == null || row.cwd == cwd))
    session
}

/** The chat route retires the drawer's write actions and clears its selection on exit.
 * Carry only the requested folder and login across that boundary, never those actions. */
internal fun ChatHostModel.captureDraftTerminal(carrier: DshCarrier): DraftTerminalTarget? {
    val login = loginIdentity ?: return null
    val draft = newChat ?: return null
    val snapshot = workspace ?: return null
    if (!owns(carrier) || selection != null || draft.busy || workspaceActions == null ||
        workspaceFailed || status == ChatHomeStatus.SignInRequired) return null
    val selected = drawer?.workspaceId
    val folder = draftTerminalFolder(selected, defaultCwd, snapshot.workspaces, sessions) ?: return null
    return DraftTerminalTarget(login, modelRevision, draft, folder).takeIf { it.owns(this, carrier) }
}

internal class DraftTerminalTarget(
    private val login: String, private val revision: Int, private val draft: NewConversation,
    val folder: DraftTerminalFolder,
) {
    fun owns(model: ChatHostModel, carrier: DshCarrier) =
        model.owns(carrier) && model.loginIdentity == login && model.modelRevision == revision &&
            model.selection == null && model.newChat === draft && model.status != ChatHomeStatus.SignInRequired &&
            model.chatView?.state?.prefs?.selected == folder.selected

    suspend fun open(model: ChatHostModel, carrier: DshCarrier, current: () -> Boolean): AgentTerminal {
        fun active() = current() && owns(model, carrier)
        check(active() && !draft.busy)
        if (folder.id != null) {
            // The drawer's last snapshot is no longer an access grant. Each retry reads
            // a fresh baseline, and a removed or moved folder must never open the default.
            val registry = carrier.readTerminalWorkspace(::active)
            currentCoroutineContext().ensureActive()
            check(active() && registry != null &&
                folder.matches(model.chatView?.state?.prefs?.selected, registry.workspaces))
        }
        return folder.open(carrier, draft, ::active)
    }
}

/** A configuration change may reuse this visit. Process recovery cannot restore an old grant. */
internal class DraftTerminalVisit : ViewModel() {
    var target: DraftTerminalTarget? = null
    companion object {
        fun of(entry: NavBackStackEntry) = ViewModelProvider(entry)[DraftTerminalVisit::class.java]
    }
}

@Composable
internal fun DraftTerminal(
    model: ChatHostModel, carrier: DshCarrier, target: DraftTerminalTarget?, strings: L10n,
    current: () -> Boolean, back: () -> Unit,
) {
    if (target == null || !target.owns(model, carrier) || !current()) {
        LaunchedEffect(Unit) { back() }
        return
    }
    CheckedTerminal(strings, current, back, carrier.canRequestAgentTerminal()) { valid ->
        target.open(model, carrier, valid)
    }
}

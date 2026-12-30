package io.github.kouzakiumi.dsh_pocket.agent

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import io.github.kouzakiumi.dsh_pocket.chat.AgentSessionSnapshotStore
import io.github.kouzakiumi.dsh_pocket.chat.ChatAgentDrawerSource
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.activityWaitingAnswer
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.activityWaitingApproval
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentChannel
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentLiveSession
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentOperations
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentSessionSummary
import java.time.Instant

/** Owned by one shell login, engine visit and selected workspace. The embedded route
 * lends its existing channel to the drawer. No extra live attachment or roster poll. */
class AgentDrawerBinding(
    internal val backendId: String,
    private val workspace: String?,
    private val snapshots: AgentSessionSnapshotStore? = null,
) {
    private var published by mutableStateOf<ChatAgentDrawerSource?>(null)

    // Evaluate current() only in effects and actions. Reading the route's latest callback
    // from the composing parent would make a new callback invalidate that parent again.
    fun source(live: List<AgentLiveSession>): ChatAgentDrawerSource? = published?.copy(live = live)

    @Composable
    internal fun Bind(
        controller: AgentController, channel: AgentChannel, state: AgentUiState, strings: L10n,
        current: () -> Boolean,
    ) {
        val active by rememberUpdatedState(current)
        val chat = state.chat
        val backend = state.backends.singleOrNull { it.id == backendId }
        val detecting = state.loading && state.detection == 0
        val unavailable = !detecting && (backend == null || !backend.installed || backend.unchecked || backend.stale)
        val canCreate = !state.listFailed && backend != null && (!backend.signInMissing || backend.loginInSession || chat != null)
        val retryCurrent = chat?.connection == AgentConnection.Disconnected || chat?.connection == AgentConnection.Ended
        // Keep the same owner across background detection bumps so AgentDrawerCache is never wiped.
        val owner = remember(this, controller, channel) { Any() }
        val visit = chat?.id
        val running = chat?.timeline?.running == true
        val pending = when {
            chat == null -> null
            chat.timeline.permissions.isNotEmpty() -> strings.activityWaitingApproval
            chat.timeline.questions.isNotEmpty() -> strings.activityWaitingAnswer
            else -> null
        }
        val turn = chat?.timeline?.turns?.lastOrNull()
        val summary = chat?.sessionId?.takeIf { it.isNotBlank() }?.let { id ->
            AgentSessionSummary(id, chat.title.orEmpty(), chat.cwd, turn?.let { Instant.ofEpochMilli(it.end ?: it.start) })
        }
        // Publishing the whole chat or a fresh callback on every frame would invalidate the
        // enclosing shell and, in turn, compose this route again. Only project drawer fields.
        val canRename = backend?.canRename == true
        val canArchive = backend?.canArchive == true
        val canDelete = backend?.canDelete == true
        val installed = backend?.installed == true
        val entry = remember(owner, visit, summary, running, pending, strings.locale, detecting, unavailable, retryCurrent, canCreate, installed, canRename, canArchive, canDelete) {
            fun owns(): Boolean = published?.owner === owner && active() && controller.state.value.let { latest ->
                (latest.chat == null || latest.chat.backendId == backendId) &&
                    (workspace == null || controller.newChatCwd() == workspace)
            }
            fun sameVisit() = controller.state.value.chat.let { it?.id == visit && it?.sessionId == summary?.id }
            ChatAgentDrawerSource(
                owner, backendId, workspace, strings, active = ::owns, sameVisit = ::sameVisit,
                load = {
                    check(owns() && !detecting && !unavailable)
                    AgentOperations(channel).sessions(backendId, cwd = workspace, lang = strings.locale.tag)
                },
                loadAll = if (workspace == null) null else ({
                    check(owns() && !detecting && !unavailable)
                    AgentOperations(channel).sessions(backendId, cwd = null, lang = strings.locale.tag)
                }),
                onResume = { row ->
                    if (owns() && !detecting && !unavailable && sameVisit() && controller.state.value.chat?.sessionId != row.id)
                        controller.resume(row, backendId)
                },
                onNew = {
                    if (owns() && canCreate && (!detecting || installed) && !unavailable && sameVisit()) {
                        controller.startNew(backendId)
                    }
                },
                canCreate = canCreate,
                canRename = canRename,
                canArchive = canArchive,
                canDelete = canDelete,
                onRename = { row, title ->
                    if (owns() && canRename) controller.renameSession(backendId, row.id, title, row.cwd.ifBlank { workspace })
                },
                onCloseLive = { live -> if (owns()) controller.closeLive(live) },
                onCloseAllLive = { if (owns()) controller.closeAllLive(backendId) },
                onRemove = { row ->
                    if (owns() && (canArchive || canDelete)) {
                        controller.deleteSession(backendId, row.id, row.cwd.ifBlank { workspace })
                    }
                },
                onRetryCurrent = if (!retryCurrent) null else ({
                    if (owns() && sameVisit()) controller.retryCurrentSession()
                }),
                current = summary, running = running, pending = pending,
                retryDetection = if (!unavailable) null else ({
                    if (owns() && !controller.state.value.loading) controller.refresh()
                }),
                snapshot = snapshots?.peek(backendId, workspace),
                readSnapshot = snapshots?.let { store -> { store.load(backendId, workspace) } },
                saveSnapshot = snapshots?.let { store -> { rows -> store.save(backendId, workspace, rows) } },
                detecting = detecting,
            )
        }
        SideEffect { published = entry }
        DisposableEffect(owner) {
            onDispose { if (published?.owner === owner) published = null }
        }
    }
}

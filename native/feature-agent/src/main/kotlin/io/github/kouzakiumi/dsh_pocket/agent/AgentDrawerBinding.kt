package io.github.kouzakiumi.dsh_pocket.agent

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import io.github.kouzakiumi.dsh_pocket.chat.AgentSessionCatalog
import io.github.kouzakiumi.dsh_pocket.chat.ChatAgentDrawerSource
import io.github.kouzakiumi.dsh_pocket.chat.invalidatesAgentHistory
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.activityWaitingAnswer
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.activityWaitingApproval
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatCommandHistoryChanged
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
    private val catalog: AgentSessionCatalog? = null,
) {
    private var published by mutableStateOf<ChatAgentDrawerSource?>(null)

    // Evaluate current() only in effects and actions. Reading the route's latest callback
    // from the composing parent would make a new callback invalidate that parent again.
    fun source(live: List<AgentLiveSession>?): ChatAgentDrawerSource? =
        published?.let { current -> if (live == null) current else current.copy(live = live) }

    val catalogRevision: Int get() = published?.catalogRevision ?: 0

    @Composable
    internal fun Bind(
        controller: AgentController, channel: AgentChannel, state: AgentUiState, strings: L10n,
        current: () -> Boolean,
    ) {
        val active by rememberUpdatedState(current)
        val chat = state.chat
        val backend = state.backends.singleOrNull { it.id == backendId }
        val snapshots = catalog?.get(backendId)
        val unconfirmed = catalog != null && snapshots == null
        val detecting = state.loading && state.detection == 0
        val unavailable = !detecting && (unconfirmed || backend == null || !backend.installed || backend.unchecked || backend.stale)
        val canCreate = !unconfirmed && !state.listFailed && backend != null && (!backend.signInMissing || backend.loginInSession || chat != null)
        val retryCurrent = chat?.connection == AgentConnection.Disconnected || chat?.connection == AgentConnection.Ended
        // Keep the same owner across background detection bumps so AgentDrawerCache is never wiped.
        val owner = remember(this, controller, channel, snapshots, backend?.catalogScope) { Any() }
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
        val ready = !detecting && !unavailable && !state.listFailed
        val canChangeLive = ready && backend?.canGuardSessionMutations == true
        val inactiveOnly = backend?.inactiveRemovalOnly == true
        val canRename = canChangeLive && backend?.canRename == true
        val canArchive = ready && (canChangeLive || inactiveOnly) && backend?.canArchive == true
        val canDelete = ready && (canChangeLive || inactiveOnly) && backend?.canDelete == true
        val revision = state.catalogRevision
        val changing = state.changingSessions
        val issue = if (revision == 0 || changing) null else when (val note = state.sessionChangeNotice?.takeIf { it === state.notice }) {
            AgentNotice.SessionChanged -> strings.chatCommandHistoryChanged
            is AgentNotice.Failed -> agentFailureText(note.message, strings)
            else -> null
        }
        val installed = backend?.installed == true
        val entry = remember(owner, visit, summary, running, pending, strings.locale, detecting, unavailable, retryCurrent, canCreate, installed,
            canRename, canArchive, canDelete, canChangeLive, inactiveOnly, revision, changing, issue, state.live) {
            fun owns(): Boolean = published?.owner === owner && active() && catalog?.get(backendId) === snapshots &&
                controller.state.value.let { latest ->
                (latest.chat == null || latest.chat.backendId == backendId) &&
                    (workspace == null || controller.newChatCwd() == workspace)
            }
            fun sameVisit() = controller.state.value.chat.let { it?.id == visit && it?.sessionId == summary?.id }
            fun select(row: AgentSessionSummary, live: List<AgentLiveSession>) {
                val current = controller.state.value.chat
                if (owns() && !detecting && !unavailable && sameVisit() &&
                    (current?.backendId != backendId || current.sessionId != row.id)) {
                    controller.selectSession(row, backendId, live)
                }
            }
            suspend fun sessions(folder: String?): List<AgentSessionSummary> {
                check(owns() && !detecting && !unavailable)
                return try {
                    AgentOperations(channel).sessions(backendId, cwd = folder, lang = strings.locale.tag,
                        catalogScope = if (catalog == null) backend?.catalogScope else snapshots?.catalogScope)
                } catch (error: Exception) {
                    if (owns() && error.invalidatesAgentHistory()) catalog?.reject(backendId, snapshots)
                    throw error
                }
            }
            fun canChange() = owns() && sameVisit() && controller.state.value.let { now ->
                now.catalogRevision == revision && !now.changingSessions && !now.listFailed &&
                    now.backends.singleOrNull { it.id == backendId }?.let { item ->
                        backend != null && item.installed && !item.unchecked && !item.stale && item.canRename == backend.canRename &&
                            item.canDelete == backend.canDelete && item.canArchive == backend.canArchive &&
                            item.inactiveRemovalOnly == inactiveOnly && item.canGuardSessionMutations == canChangeLive
                    } == true
            }
            ChatAgentDrawerSource(
                owner, backendId, workspace, strings, active = ::owns, sameVisit = ::sameVisit,
                load = { sessions(workspace) },
                loadAll = if (workspace == null) null else ({ sessions(null) }),
                onResume = { row -> select(row, state.live) },
                onSelect = ::select,
                onNew = {
                    if (owns() && canCreate && (!detecting || installed) && !unavailable && sameVisit()) {
                        controller.startNew(backendId)
                    }
                },
                canCreate = canCreate,
                canRename = canRename,
                canArchive = canArchive,
                canDelete = canDelete,
                live = state.live, canChangeLive = canChangeLive && !inactiveOnly,
                catalogRevision = revision, changingSessions = changing, changeError = issue,
                onRename = { row, live, title ->
                    if (canChange() && canRename && (live == null || canChangeLive)) {
                        controller.renameSession(backendId, row.id, title, row.cwd.ifBlank { null }, live?.instanceId)
                    }
                },
                onCloseLive = { live -> if (canChange()) controller.closeLive(live) },
                onCloseAllLive = { targets ->
                    if (canChange() && targets.all { it.backendId == backendId }) controller.closeAllLive(targets)
                },
                onRemove = { row, live ->
                    if (canChange() && (canArchive || canDelete) && (live == null || (canChangeLive && !inactiveOnly))) {
                        controller.deleteSession(backendId, row.id, row.cwd.ifBlank { null }, live, inactiveOnly)
                    }
                },
                onRetryCurrent = if (!retryCurrent) null else ({
                    if (owns() && sameVisit()) controller.retryCurrentSession()
                }),
                current = summary.takeUnless { unconfirmed }, running = running, pending = pending,
                retryDetection = if (!unavailable) null else ({
                    if (owns() && !controller.state.value.loading) {
                        if (unconfirmed) controller.refreshCatalog() else controller.refresh()
                    }
                }),
                snapshot = snapshots?.peek(backendId, workspace),
                readSnapshot = snapshots?.let { store -> { store.load(backendId, workspace) } },
                saveSnapshot = snapshots?.let { store -> { rows ->
                    if (controller.state.value.let { it.catalogRevision == revision && !it.changingSessions })
                        store.save(backendId, workspace, rows)
                } },
                readAllSnapshot = snapshots?.let { store -> { store.load(backendId, null) } },
                saveAllSnapshot = snapshots?.let { store -> { rows ->
                    if (controller.state.value.let { it.catalogRevision == revision && !it.changingSessions })
                        store.save(backendId, null, rows)
                } },
                detecting = detecting,
            )
        }
        SideEffect { published = entry }
        DisposableEffect(owner) {
            onDispose { if (published?.owner === owner) published = null }
        }
    }
}

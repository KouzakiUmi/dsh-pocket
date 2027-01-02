package io.github.kouzakiumi.dsh_pocket.agent

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import io.github.kouzakiumi.dsh_pocket.chat.AgentSessionCatalog
import io.github.kouzakiumi.dsh_pocket.chat.AgentSessionSnapshotStore
import io.github.kouzakiumi.dsh_pocket.chat.ChatAgentDrawerSource
import io.github.kouzakiumi.dsh_pocket.chat.historyRow
import io.github.kouzakiumi.dsh_pocket.chat.invalidatesAgentHistory
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.activityWaitingAnswer
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.activityWaitingApproval
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatCommandHistoryChanged
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentChannel
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentLiveSession
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentOperations
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentSessionSummary
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRemoteException
import io.github.kouzakiumi.dsh_pocket.core.protocol.readWhenReady
import java.time.Instant

/** Owned by one shell login, engine visit and selected workspace. The embedded route
 * lends its existing channel to the drawer. No extra live attachment or roster poll. */
class AgentDrawerBinding(
    internal val backendId: String,
    private val workspace: String?,
    private val catalog: AgentSessionCatalog? = null,
) {
    private var published by mutableStateOf<ChatAgentDrawerSource?>(null)
    private var publishedCatalog: AgentSessionSnapshotStore? = null
    private var retriedCatalog = false

    // Evaluate current() only in effects and actions. Reading the route's latest callback
    // from the composing parent would make a new callback invalidate that parent again.
    fun source(live: List<AgentLiveSession>?): ChatAgentDrawerSource? =
        published?.takeIf { publishedCatalog === catalog?.get(backendId) }?.let { current ->
            // A Host-wide management probe also includes processes kept alive from other accounts.
            if (live == null || catalog != null) current else current.copy(live = live)
        }

    val catalogRevision: Int get() = published?.catalogRevision ?: 0

    @Composable
    internal fun Bind(
        controller: AgentController, channel: AgentChannel, state: AgentUiState, strings: L10n,
        current: () -> Boolean,
    ) {
        val active by rememberUpdatedState(current)
        val snapshots = catalog?.get(backendId)
        val backend = if (catalog == null) state.backends.singleOrNull { it.id == backendId } else snapshots?.backend
        val roster = if (catalog == null) state.live else snapshots?.live.orEmpty()
        val chat = state.chat?.takeIf {
            it.backendId == backendId && !(it.liveOnly && it.connection == AgentConnection.Disconnected) &&
                (catalog == null || (snapshots != null && controller.conversationCatalog === snapshots))
        }
        val unconfirmed = catalog != null && snapshots == null
        LaunchedEffect(controller, snapshots, state.detection > 0) {
            if (snapshots != null && backend?.unchecked == true && state.detection > 0 && !state.loading && active()) {
                controller.loadList(null, target = AgentEntryTarget(backendId, browseOnly = true) { active() })
            }
        }
        val detecting = state.loading && (state.detection == 0 || unconfirmed || backend?.unchecked == true)
        val unavailable = !detecting && (unconfirmed || backend == null || !backend.installed || backend.unchecked || backend.stale)
        val canCreate = !unconfirmed && !state.listFailed && backend != null && (!backend.signInMissing || backend.loginInSession || chat != null)
        val retryCurrent = chat?.connection == AgentConnection.Disconnected || chat?.connection == AgentConnection.Ended
        // Keep the same owner across background detection bumps so AgentDrawerCache is never wiped.
        val owner = remember(this, controller, channel, snapshots, backend?.catalogScope) { Any() }
        val visit = state.chat?.id
        val session = state.chat?.sessionId
        val running = chat?.timeline?.running == true
        val pending = when {
            chat == null -> null
            chat.timeline.awaitingApproval -> strings.activityWaitingApproval
            chat.timeline.awaitingAnswer -> strings.activityWaitingAnswer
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
        val entry = remember(owner, visit, session, summary, running, pending, strings.locale, detecting, unavailable, retryCurrent, canCreate, installed,
            canRename, canArchive, canDelete, canChangeLive, inactiveOnly, revision, changing, issue, roster) {
            fun owns(): Boolean = published?.owner === owner && active() && catalog?.get(backendId) === snapshots &&
                controller.state.value.let { latest ->
                    (latest.chat == null || latest.chat.backendId == backendId) &&
                        latest.catalogRevision == revision && !latest.changingSessions
                }
            fun sameVisit() = controller.state.value.chat.let { it?.id == visit && it?.sessionId == session }
            fun select(row: AgentSessionSummary, live: List<AgentLiveSession>, liveOnly: Boolean = false) {
                val current = controller.state.value.chat
                if (owns() && !detecting && !unavailable && sameVisit() &&
                    (!liveOnly || snapshots == null || live.any { shown ->
                        shown.sessionId == row.id && snapshots.live.any {
                            it.key == shown.key && it.instanceId == shown.instanceId && it.cwd == shown.cwd
                        }
                    }) &&
                    (controller.conversationCatalog !== snapshots || current?.backendId != backendId || current.sessionId != row.id ||
                        current.liveOnly && current.connection == AgentConnection.Disconnected)) {
                    controller.selectSession(row, backendId, snapshots?.live ?: live, liveOnly)
                }
            }
            suspend fun sessions(folder: String?): List<AgentSessionSummary> {
                check(owns() && !detecting && !unavailable)
                return try {
                    readWhenReady({ owns() && !detecting && !unavailable }) {
                        AgentOperations(channel).sessions(backendId, cwd = folder, lang = strings.locale.tag,
                            catalogScope = if (catalog == null) backend?.catalogScope else snapshots?.catalogScope)
                    }.also {
                        if (owns()) {
                            retriedCatalog = false
                            controller.confirmSaved(backendId, it)
                        }
                    }
                } catch (error: Exception) {
                    if (owns() && error.invalidatesAgentHistory() && catalog != null) {
                        catalog.reject(backendId, snapshots)
                        // An account switch retires the old history while this drawer
                        // is visible. Ask once now, without waiting for the next poll.
                        if (!retriedCatalog &&
                            (error as? DshRemoteException)?.code == "agent-backends/catalog-stale") {
                            retriedCatalog = true
                            controller.loadList(null, target = AgentEntryTarget(backendId, browseOnly = true) { active() })
                        }
                    }
                    throw error
                }
            }
            fun canChange() = owns() && sameVisit() && controller.state.value.let { now ->
                now.catalogRevision == revision && !now.changingSessions && !now.listFailed &&
                    (if (catalog == null) now.backends.singleOrNull { it.id == backendId } else snapshots?.backend)?.let { item ->
                        backend != null && item.installed && !item.unchecked && !item.stale && item.canRename == backend.canRename &&
                            item.canDelete == backend.canDelete && item.canArchive == backend.canArchive &&
                            item.inactiveRemovalOnly == inactiveOnly && item.canGuardSessionMutations == canChangeLive
                    } == true
            }
            ChatAgentDrawerSource(
                owner, backendId, workspace, strings, active = ::owns, sameVisit = ::sameVisit,
                load = { sessions(workspace) },
                loadAll = if (workspace == null) null else ({ sessions(null) }),
                onResume = { row -> select(row, roster) },
                onSelect = { row, live -> select(row, live) },
                onAttachOnly = { item -> select(item.historyRow(), roster, liveOnly = true) },
                onNew = {
                    if (owns() && canCreate && (!detecting || installed) && !unavailable && sameVisit()) {
                        controller.startNew(backendId, workspace ?: controller.newChatCwd())
                    }
                },
                canCreate = canCreate,
                canRename = canRename,
                canArchive = canArchive,
                canDelete = canDelete,
                live = roster, canChangeLive = canChangeLive && !inactiveOnly,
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
                        retriedCatalog = false
                        controller.loadList(null, target = AgentEntryTarget(backendId, browseOnly = true) { active() })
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
        SideEffect {
            publishedCatalog = snapshots
            published = entry
        }
        DisposableEffect(owner) {
            onDispose { if (published?.owner === owner) published = null }
        }
    }
}

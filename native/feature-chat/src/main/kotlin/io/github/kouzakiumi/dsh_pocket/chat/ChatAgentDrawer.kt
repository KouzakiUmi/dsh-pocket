package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.kouzakiumi.dsh_pocket.core.design.DshConfirmDialog
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentLiveSession
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentSessionSummary
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrierLostException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshHttpException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRemoteException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshTransportException
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive

/** One authenticated Agent route and directory. [owner] changes with the actual binding,
 * never when a status dot, the selected session or the current turn changes. */
data class ChatAgentDrawerSource(
    val owner: Any,
    val backendId: String,
    val workspace: String?,
    val strings: L10n,
    val active: () -> Boolean,
    val load: suspend () -> List<AgentSessionSummary>,
    val onResume: (AgentSessionSummary) -> Unit,
    val onNew: () -> Unit,
    val current: AgentSessionSummary? = null,
    val running: Boolean = false,
    val live: List<AgentLiveSession> = emptyList(),
    val retryDetection: (() -> Unit)? = null,
    val sameVisit: () -> Boolean = { true },
    val pending: String? = null,
    val snapshot: List<AgentSessionSummary>? = null,
    val readSnapshot: (suspend () -> List<AgentSessionSummary>?)? = null,
    val saveSnapshot: (suspend (List<AgentSessionSummary>) -> Unit)? = null,
    val detecting: Boolean = false,
    val onRetryCurrent: (() -> Unit)? = null,
    val canCreate: Boolean = true,
    val canRename: Boolean = false,
    val canArchive: Boolean = false,
    val canDelete: Boolean = false,
    val loadAll: (suspend () -> List<AgentSessionSummary>)? = null,
    val onRename: ((AgentSessionSummary, AgentLiveSession?, String) -> Unit)? = null,
    val onCloseLive: ((AgentLiveSession) -> Unit)? = null,
    val onCloseAllLive: ((List<AgentLiveSession>) -> Unit)? = null,
    val onRemove: ((AgentSessionSummary, AgentLiveSession?) -> Unit)? = null,
    val canChangeLive: Boolean = false,
    val catalogRevision: Int = 0,
    val changingSessions: Boolean = false,
    val changeError: String? = null,
    val readAllSnapshot: (suspend () -> List<AgentSessionSummary>?)? = null,
    val saveAllSnapshot: (suspend (List<AgentSessionSummary>) -> Unit)? = null,
    /** Use the live roster actually shown by the drawer, which can be newer than the page's roster. */
    val onSelect: ((AgentSessionSummary, List<AgentLiveSession>) -> Unit)? = null,
    /** No saved address has been confirmed for this row. */
    val onAttachOnly: ((AgentLiveSession) -> Unit)? = null,
)

private data class AgentActionTarget(val row: AgentSessionSummary, val live: AgentLiveSession?)

fun agentEndMessage(strings: L10n, targets: List<AgentLiveSession>): String {
    val rows = targets.joinToString("\n\n") {
        val title = it.title?.takeIf(String::isNotBlank) ?: it.sessionId
        val detail = listOf(it.backendId, it.cwd).filter(String::isNotBlank).joinToString(" · ")
        "$title\n$detail"
    }
    return if (targets.any { it.status == "running" || it.status == "requires-action" }) {
        rows + "\n\n" + strings.shellArchiveStopsTurn
    } else rows
}

internal data class AgentDrawerRow(
    val session: AgentSessionSummary,
    val current: Boolean,
    val running: Boolean,
    val pending: String? = null,
    val liveOnly: AgentLiveSession? = null,
)

/** Keep disambiguators visible even for truncated names. Never use a display name as a resume address. */
fun agentSessionTitles(names: List<String?>, untitled: String): List<String> {
    val titles = names.map { it?.trim().orEmpty().ifEmpty { untitled } }
    val counts = titles.groupingBy { it }.eachCount()
    val seen = mutableMapOf<String, Int>()
    return titles.map { title ->
        if (counts[title] == 1) title else {
            var number = (seen[title] ?: 0) + 1
            while ("#$number  $title" in counts) number++
            seen[title] = number
            "#$number  $title"
        }
    }
}

private fun String.inFolder(folder: String?): Boolean = folder == null ||
    (isNotBlank() && trimEnd('/', '\\') == folder.trimEnd('/', '\\'))

/** The running CLI can announce a session before its first catalog write. Do not put
 * these provisional titles on disk or use them as addresses for a future resume. */
fun unsavedAgentSessions(
    backendId: String, folder: String?, saved: List<AgentSessionSummary>, live: List<AgentLiveSession>,
): Map<String, AgentLiveSession> {
    val known = saved.mapTo(mutableSetOf()) { it.id }
    return live.filter { it.backendId == backendId && it.status != "disposed" && it.key == "$backendId/${it.sessionId}" }.distinct()
        .groupBy { it.sessionId }.mapNotNull { (id, candidates) ->
            val row = candidates.singleOrNull() ?: return@mapNotNull null
            if (id.isBlank() || id in known || !row.cwd.inFolder(folder)) null else id to row
        }.toMap()
}

fun AgentLiveSession.historyRow() =
    AgentSessionSummary(sessionId, title.orEmpty(), cwd, lastActive ?: startedAt, model)

internal fun agentDrawerRows(
    source: ChatAgentDrawerSource,
    history: List<AgentSessionSummary>,
    allProjects: Boolean = false,
): List<AgentDrawerRow> {
    val scope = if (allProjects) null else source.workspace
    val live = source.live.filter { it.backendId == source.backendId && it.status != "disposed" && it.cwd.inFolder(scope) }
        .groupBy { it.sessionId }.mapValues { (_, rows) -> chatEngineTone(rows.map { it.status }) }
    // A saved id is also the resume address. Don't turn an ambiguous result into a choice.
    val rows = history.filter { it.id.isNotBlank() && it.cwd.inFolder(scope) }
        .groupBy { it.id }.values.mapNotNullTo(mutableListOf()) { it.singleOrNull() }
    val current = source.current?.takeIf { it.id.isNotBlank() }
    val unsavedCurrent = current?.id?.takeUnless { id -> history.any { it.id == id } }
    val unsaved = if (source.onAttachOnly == null || source.retryDetection != null || source.detecting) emptyMap()
        else unsavedAgentSessions(source.backendId, scope, history, source.live)
    for ((id, item) in unsaved) if (id != current?.id) rows.add(item.historyRow())
    if (current != null) {
        val index = rows.indexOfFirst { it.id == current.id }
        val saved = rows.getOrNull(index)
        if (saved != null || current.cwd.inFolder(scope)) {
            val merged = current.copy(
                title = current.title.ifBlank { saved?.title.orEmpty() },
                cwd = saved?.cwd ?: current.cwd,
                updatedAt = listOfNotNull(current.updatedAt, saved?.updatedAt).maxOrNull(),
                model = saved?.model ?: current.model,
            )
            if (saved == null) rows.add(merged) else rows[index] = merged
        }
    }
    return rows.sortedByDescending { it.updatedAt ?: if (it.id == unsavedCurrent) Instant.MAX else Instant.MIN }
        .map { session ->
            val selected = session.id == current?.id
            val tone = live[session.id]
            AgentDrawerRow(session, selected, if (selected) source.running else tone != null,
                pending = when {
                    selected -> source.pending
                    tone == ChatEngineTone.Warn -> source.strings.agentLiveWaiting
                    else -> null
                }, liveOnly = if (selected) null else unsaved[session.id])
        }
}

// Only a changed history replaces the page and retires its actions.
internal class AgentDrawerPage(val history: List<AgentSessionSummary>)

// The live roster can see the active session before its first timeline frame or
// while it is waiting for approval. It may be the same session as the open chat.
private fun ChatAgentDrawerSource.hasActiveTurn(allFolders: Boolean) =
    running || pending != null || live.any { it.backendId == backendId &&
        (it.status == "running" || it.status == "requires-action") && (allFolders || it.cwd.inFolder(workspace)) }

internal enum class AgentDrawerFailure { Read, Unsupported, BackgroundRefresh, ManualRefresh }

private fun Exception.temporaryHistoryFailure() = when (this) {
    is DshHttpException -> statusCode == 408 || statusCode == 429 || statusCode in 500..599
    is DshTransportException, is DshCarrierLostException, is java.io.IOException -> true
    is DshRemoteException -> code.substringAfterLast('/') in setOf("timeout", "offline", "unavailable", "catalog-unavailable")
    else -> false
}

internal class AgentDrawerCache {
    val scroll = LazyListState()
    var page by mutableStateOf<AgentDrawerPage?>(null)
    var failure by mutableStateOf<AgentDrawerFailure?>(null)
        private set
    var denied by mutableStateOf(false)
        private set
    var loading by mutableStateOf(false)
    var pulled by mutableStateOf(false)
        private set
    var request by mutableIntStateOf(0)
    var active = true
    var running = false
    var lastSuccess: Long? = null
    var replies = 0
        private set
    var revision = 0
    var turns = 0
    var allFolders by mutableStateOf(false)
        private set

    fun selectFolderScope(all: Boolean) {
        if (allFolders == all) return
        allFolders = all
        loading = false
        pulled = false
        page = null
        failure = null
        lastSuccess = null
        request++
    }

    fun refresh(manual: Boolean = false) {
        if (manual && active) pulled = true
        if (active && !loading) {
            lastSuccess = null
            request++
        }
    }

    suspend fun read(source: ChatAgentDrawerSource, latest: () -> ChatAgentDrawerSource = { source }) {
        if (!active || !source.active() || source.changingSessions || source.detecting || source.retryDetection != null) return
        val ticket = request
        fun valid(now: ChatAgentDrawerSource) = active && request == ticket && now.owner === source.owner &&
            now.backendId == source.backendId && now.workspace == source.workspace && now.active() &&
            now.catalogRevision == source.catalogRevision && !now.changingSessions && !now.detecting && now.retryDetection == null
        if (revision != source.catalogRevision) {
            revision = source.catalogRevision
            lastSuccess = null
        }
        if (lastSuccess?.let { System.nanoTime() - it < 10_000_000_000L } == true) return
        val started = turns
        val fetchAll = allFolders && source.loadAll != null
        loading = true
        failure = null
        try {
            val rows = if (fetchAll) checkNotNull(source.loadAll).invoke() else source.load()
            currentCoroutineContext().ensureActive()
            val now = latest()
            if (!valid(now)) return
            denied = false
            replies++
            if (page?.history != rows) page = AgentDrawerPage(rows)
            if (started == turns) lastSuccess = System.nanoTime()
            try {
                if (fetchAll) now.saveAllSnapshot?.invoke(rows) else now.saveSnapshot?.invoke(rows)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Local persistence is optional. Keep the successful host reply.
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            val now = latest()
            if (!valid(now)) return
            lastSuccess = null
            if (error.invalidatesAgentHistory()) {
                denied = true
                page = AgentDrawerPage(emptyList())
            }
            val code = (error as? DshRemoteException)?.code
            failure = when {
                denied -> AgentDrawerFailure.Read
                code == "agent-backends/unsupported" -> AgentDrawerFailure.Unsupported
                // Some ACP peers serialize session/list with the active prompt. Keep
                // the current row/snapshot and let turn completion trigger one refresh.
                (running || now.hasActiveTurn(fetchAll)) && code in setOf("agent-backends/busy", "agent-backends/catalog-unavailable",
                    "agent-backends/failed") -> null
                error.temporaryHistoryFailure() -> if (pulled) AgentDrawerFailure.ManualRefresh else AgentDrawerFailure.BackgroundRefresh
                else -> AgentDrawerFailure.Read
            }
        } finally {
            if (ticket == request) {
                pulled = false
                loading = false
            }
            // If a turn ended during a long request the one-second refresh may already
            // have fired. Coalesce that change into a single follow-up, never a poll.
            if (started != turns && currentCoroutineContext().isActive && valid(latest())) refresh()
        }
    }
}

internal class AgentDrawerList(
    val source: ChatAgentDrawerSource, val cache: AgentDrawerCache, val rows: List<AgentDrawerRow>,
) {
    private val page = cache.page
    val titles = agentSessionTitles(rows.map { it.session.title }, source.strings.commonUntitledChat)
    val canOpen: Boolean get() = cache.active && !cache.denied && !source.changingSessions && !source.detecting && source.retryDetection == null
    val canCreate: Boolean get() = canOpen && source.canCreate
    private fun current() = canOpen && source.active() && source.sameVisit()

    fun startNew(): Boolean {
        if (!current() || !source.canCreate) return false
        source.onNew()
        return true
    }

    fun open(clicked: AgentDrawerRow): Boolean {
        if (!current() || cache.page !== page) return false
        val row = rows.singleOrNull {
            it.session.id == clicked.session.id && it.session.cwd == clicked.session.cwd &&
                it.liveOnly?.key == clicked.liveOnly?.key && it.liveOnly?.instanceId == clicked.liveOnly?.instanceId
        } ?: return false
        if (row.current) {
            source.onRetryCurrent?.invoke()
        } else if (row.liveOnly != null) {
            val attach = source.onAttachOnly ?: return false
            if (row.liveOnly !in source.live) return false
            attach(row.liveOnly)
        } else {
            val saved = page?.history?.singleOrNull { it.id == row.session.id && it.cwd == row.session.cwd } ?: return false
            source.onSelect?.invoke(saved, source.live) ?: source.onResume(saved)
        }
        return true
    }

    fun retry(manual: Boolean = false) {
        if (cache.active && source.active() && source.sameVisit() && cache.page === page) {
            source.retryDetection?.invoke() ?: cache.refresh(manual)
        }
    }
}

@Composable
internal fun rememberAgentDrawer(source: ChatAgentDrawerSource, visible: Boolean): AgentDrawerList {
    val latest by rememberUpdatedState(source)
    val cache = remember(source.owner, source.backendId, source.workspace) {
        AgentDrawerCache().also { seeded ->
            source.snapshot?.let { seeded.page = AgentDrawerPage(it) }
        }
    }
    val shown by rememberUpdatedState(visible)
    DisposableEffect(cache) { onDispose { cache.active = false } }
    val allFolders = cache.allFolders && source.loadAll != null
    // Management can read and persist history while this drawer is hidden.
    // Revisit the same login's local store independently of the network and its freshness timer.
    LaunchedEffect(visible, source.owner, source.backendId, source.workspace, allFolders, source.catalogRevision,
        if (allFolders) null else source.snapshot) {
        if (!visible || !cache.active || cache.denied || !latest.active()) return@LaunchedEffect
        val page = cache.page
        val replies = cache.replies
        val stored = try {
            if (allFolders) latest.readAllSnapshot?.invoke() else latest.readSnapshot?.invoke()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        currentCoroutineContext().ensureActive()
        if (stored != null && cache.active && !cache.denied && latest.active() && cache.page === page &&
            cache.replies == replies && cache.allFolders == allFolders && stored != page?.history) {
            cache.page = AgentDrawerPage(stored)
        }
    }
    LaunchedEffect(cache, visible, cache.request, source.detecting, source.retryDetection == null, source.catalogRevision,
        source.changingSessions) {
        if (visible && !latest.changingSessions) cache.read(latest) { latest }
    }
    val activeTurn = source.hasActiveTurn(allFolders)
    LaunchedEffect(cache, activeTurn) {
        val ended = cache.running && !activeTurn
        cache.running = activeTurn
        if (ended) {
            cache.turns++
            cache.lastSuccess = null
            if (shown) {
                delay(1_000)
                if (shown && cache.lastSuccess == null) cache.refresh()
            }
        }
    }
    val page = cache.page
    val denied = cache.denied
    return remember(cache, source, page, allFolders, denied) {
        AgentDrawerList(source, cache, if (denied) emptyList() else agentDrawerRows(source, page?.history.orEmpty(), allFolders))
    }
}

/** Shared by the conversation's actions and the drawer. A title is often
 * generated automatically, so replacement should only take one keystroke. */
@Composable
fun AgentRenameDialog(
    initial: String, strings: L10n, tag: String, onDismiss: () -> Unit, onRename: (String) -> Unit,
) {
    val focus = remember { FocusRequester() }
    var title by remember { mutableStateOf(TextFieldValue(initial, selection = TextRange(0, initial.length))) }
    val name = title.text.trim()
    val tooLong = name.length > 200
    val valid = name.isNotEmpty() && !tooLong && name != initial.trim()
    var confirmed by remember { mutableStateOf(false) }
    fun applyTitle() {
        if (confirmed || !valid) return
        confirmed = true
        onDismiss()
        onRename(name)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(strings.commonRename) },
        shape = DshThemeTokens.style.cardShape(),
        text = {
            OutlinedTextField(
                value = title,
                onValueChange = { title = it },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("$tag-input").focusRequester(focus),
                isError = tooLong,
                supportingText = if (tooLong) ({ Text(strings.engineFieldMaxCharacters(200L)) }) else null,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { applyTitle() }),
                shape = DshThemeTokens.style.cardShape(),
            )
            LaunchedEffect(focus) { focus.requestFocus() }
        },
        confirmButton = {
            TextButton(::applyTitle, enabled = valid && !confirmed, modifier = Modifier.testTag("$tag-confirm")) {
                Text(strings.commonRename)
            }
        },
        dismissButton = { TextButton(onDismiss) { Text(strings.commonCancel) } },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AgentSessionList(
    list: AgentDrawerList?, label: String, labels: ChatHomeLabels, modifier: Modifier,
    header: (@Composable () -> Unit)?, closeDrawer: () -> Unit, query: String = "",
) {
    val latestList by rememberUpdatedState(list)
    val cache = list?.cache
    val source = list?.source
    val visit = source?.current?.id
    val grant = source?.owner.takeUnless { cache?.denied == true }
    var confirmEndAll by remember(grant, visit, cache?.allFolders) { mutableStateOf<List<AgentLiveSession>?>(null) }
    var renaming by remember(grant, visit, cache?.allFolders) { mutableStateOf<AgentActionTarget?>(null) }
    var endingLive by remember(grant, visit, cache?.allFolders) { mutableStateOf<AgentLiveSession?>(null) }
    var removing by remember(grant, visit, cache?.allFolders) { mutableStateOf<AgentActionTarget?>(null) }
    // Keep original positions for duplicate titles and resolve taps against the latest visible page.
    val matches = remember(list, query) {
        list?.rows?.indices?.filter { index ->
            val row = list.rows[index].session
            query.isEmpty() || list.titles[index].contains(query, ignoreCase = true) ||
                row.cwd.contains(query, ignoreCase = true) || row.model?.contains(query, ignoreCase = true) == true ||
                row.id.contains(query, ignoreCase = true)
        }.orEmpty()
    }
    // The engine, folder and search all constrain the batch. Pin instances when the
    // dialog opens so roster updates cannot silently add another session.
    val visibleLive = remember(list, matches) {
        if (list == null) emptyMap() else {
            val byId = list.source.live.filter { it.backendId == list.source.backendId && it.status != "disposed" }
                .groupBy { it.sessionId }
            matches.mapNotNull { index ->
                val row = list.rows[index].session
                byId[row.id]?.singleOrNull()?.takeIf { it.cwd.inFolder(row.cwd.ifBlank { null }) }
                    ?.let { row.id to it }
            }.toMap()
        }
    }
    confirmEndAll?.let { targets ->
        if (source != null && source.onCloseAllLive != null) DshConfirmDialog(
            title = source.strings.agentLiveEndAllTitle(targets.size.toLong()),
            message = agentEndMessage(source.strings, targets),
            confirmLabel = source.strings.agentLiveEndAll,
            dismissLabel = source.strings.commonCancel,
            destructive = true,
            confirmModifier = Modifier.testTag("home-agent-end-all-confirm"),
            onConfirm = {
                confirmEndAll = null
                source.onCloseAllLive.invoke(targets)
            },
            onDismiss = { confirmEndAll = null },
        )
    }
    endingLive?.let { live ->
        if (source != null && source.onCloseLive != null) DshConfirmDialog(
            title = source.strings.agentLiveEndTitle,
            message = agentEndMessage(source.strings, listOf(live)),
            confirmLabel = source.strings.agentLiveEnd,
            dismissLabel = source.strings.commonCancel,
            destructive = true,
            onConfirm = {
                endingLive = null
                source.onCloseLive.invoke(live)
            },
            onDismiss = { endingLive = null },
        )
    }
    removing?.let { target ->
        if (source != null && source.onRemove != null) {
            val archive = source.canArchive && !source.canDelete
            val message = buildList {
                add(target.row.title.ifBlank { target.row.id })
                if (target.row.cwd.isNotBlank()) add(target.row.cwd)
                if (target.live != null) {
                    add(source.strings.agentLiveEndSession)
                    if (target.live.status != "idle") add(source.strings.shellArchiveStopsTurn)
                }
                if (!archive) add(source.strings.shellDeleteNoUndo)
            }.joinToString("\n")
            DshConfirmDialog(
                title = if (archive) source.strings.shellArchive else source.strings.commonDelete,
                message = message,
                confirmLabel = if (archive) source.strings.shellArchive else source.strings.commonDelete,
                dismissLabel = source.strings.commonCancel,
                destructive = !archive || target.live != null,
                confirmModifier = Modifier.testTag("home-agent-remove-confirm"),
                onConfirm = {
                    removing = null
                    source.onRemove.invoke(target.row, target.live)
                },
                onDismiss = { removing = null },
            )
        }
    }
    renaming?.let { target ->
        if (source != null && source.onRename != null) {
            AgentRenameDialog(target.row.title, source.strings, "home-agent-rename", { renaming = null }) { next ->
                source.onRename.invoke(target.row, target.live, next)
            }
        }
    }
    // Re-evaluate after a late local snapshot. A search with no matches is still a usable list.
    val hasRows = !list?.rows.isNullOrEmpty()
    val issue = if (source?.retryDetection != null && !source.detecting) AgentDrawerFailure.Read else cache?.failure
    val failure = when (issue) {
        null -> null
        AgentDrawerFailure.Unsupported -> source?.strings?.agentBackendHistoryUnsupported
        AgentDrawerFailure.Read -> source?.strings?.agentBackendHistoryFailed
        else -> source?.strings?.agentBackendHistoryFailed.takeUnless { hasRows }
    }
    PullToRefreshBox(isRefreshing = cache?.pulled == true && cache.loading,
        onRefresh = { list?.retry(manual = true) }, modifier = modifier) {
        LazyColumn(Modifier.fillMaxSize().testTag(ChatHomeTags.SessionList), state = cache?.scroll ?: remember { LazyListState() },
            contentPadding = PaddingValues(bottom = 16.dp)) {
            if (header != null) item(key = "home-controls") { Column { header() } }
            if (source?.workspace != null && source.loadAll != null && cache != null) {
                item(key = "agent-scope-toggle") {
                    val folderName = source.workspace.trimEnd('/', '\\').substringAfterLast('/').substringAfterLast('\\')
                        .ifEmpty { source.workspace }
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilterChip(
                            selected = !cache.allFolders,
                            onClick = { cache.selectFolderScope(false) },
                            label = { Text(folderName, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            modifier = Modifier.weight(1f, fill = false).testTag("home-agent-scope-project"),
                        )
                        FilterChip(
                            selected = cache.allFolders,
                            onClick = { cache.selectFolderScope(true) },
                            label = { Text(source.strings.remoteWorkspaceAllChats, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            modifier = Modifier.testTag("home-agent-scope-all"),
                        )
                    }
                }
            }
            if (!hasRows && cache?.page == null && failure == null) {
                item(key = "agent-loading") { AgentSessionSkeleton(labels.loading) }
                return@LazyColumn
            }
            if (source != null) item(key = "agent-heading") {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    if (hasRows && issue == AgentDrawerFailure.ManualRefresh) {
                        // Reuse the section heading's line. Never move the row under the user's finger.
                        Row(Modifier.weight(1f).testTag("home-agent-refresh-retry")
                            .clickable(role = Role.Button, onClickLabel = labels.retry) { list.retry(manual = true) }
                            .padding(start = 20.dp, top = 16.dp, bottom = 6.dp, end = 10.dp)) {
                            Text(source.strings.readListFailed, Modifier.weight(1f, fill = false),
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.labelMedium, color = DshThemeTokens.colors.textTertiary)
                            Text(" · " + labels.retry, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        }
                    } else Box(Modifier.weight(1f)) { SectionTitle(source.strings.agentBackendHistoryTitle(label)) }
                    if (visibleLive.size > 1 && source.onCloseAllLive != null) {
                        TextButton(
                            enabled = !source.changingSessions && list.canOpen,
                            onClick = { confirmEndAll = visibleLive.values.toList() },
                            modifier = Modifier.padding(end = 10.dp).testTag("home-agent-end-all"),
                        ) { Text(source.strings.agentLiveEndAll, style = MaterialTheme.typography.labelMedium) }
                    }
                }
            }
            if (source?.changingSessions == true) item(key = "agent-changing") {
                LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 16.dp))
            }
            source?.changeError?.let { message ->
                item(key = "agent-change-error") {
                    Text(message, Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
            if (failure != null) item(key = "agent-failure") {
                Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
                    Text(failure, style = MaterialTheme.typography.bodySmall, color = DshThemeTokens.colors.textTertiary)
                    if (failure != source?.strings?.agentBackendHistoryUnsupported) {
                        TextButton(onClick = { list?.retry(manual = true) }, modifier = Modifier.testTag("home-agent-retry")) { Text(labels.retry) }
                    }
                }
            } else if (matches.isEmpty() && source != null) item(key = "agent-empty") {
                Text(if (query.isEmpty()) source.strings.agentBackendHistoryEmpty else labels.noMatches,
                    Modifier.padding(horizontal = 20.dp, vertical = 8.dp), style = MaterialTheme.typography.bodySmall,
                    color = DshThemeTokens.colors.textTertiary)
            }
            if (list != null) itemsIndexed(matches, key = { _, index -> "agent-session-" + list.rows[index].session.id }) { _, index ->
                val row = list.rows[index]
                val liveRow = visibleLive[row.session.id]
                val available = list.canOpen && !list.source.changingSessions
                val editable = available && row.liveOnly == null && if (liveRow == null) !row.current || list.source.onRetryCurrent != null
                    else list.source.canChangeLive && !liveRow.instanceId.isNullOrBlank()
                key(cache?.page) {
                    AgentSessionTile(
                        row = row,
                        title = list.titles[index],
                        source = list.source,
                        allProjects = cache?.allFolders == true,
                        liveRow = liveRow,
                        onClick = { if (latestList?.takeIf { it.cache === cache }?.open(row) == true) closeDrawer() },
                        onRename = if (editable && list.source.canRename && list.source.onRename != null) ({
                            renaming = AgentActionTarget(row.session, liveRow)
                        }) else null,
                        onEndLive = if (available && liveRow != null && list.source.onCloseLive != null) ({
                            endingLive = liveRow
                        }) else null,
                        onRemove = if (editable && (list.source.canArchive || list.source.canDelete) && list.source.onRemove != null) ({
                            removing = AgentActionTarget(row.session, liveRow)
                        }) else null,
                    )
                }
            }
        }
    }
}

@Composable
private fun AgentSessionSkeleton(label: String) {
    val opacity = if (LocalChatPreferences.current.animations && systemMotionAllowed()) {
        rememberInfiniteTransition(label = "agent-loading").animateFloat(
            .55f, 1f, infiniteRepeatable(tween(2400, easing = DrawerStandardEasing), RepeatMode.Reverse),
            label = "agent-loading-opacity",
        )
    } else null
    val fill = MaterialTheme.colorScheme.onSurface.copy(alpha = if (DshThemeTokens.isDark) .09f else .07f)
    Column(Modifier.fillMaxWidth().semantics { contentDescription = label }.graphicsLayer { alpha = opacity?.value ?: 1f }
        .padding(start = 20.dp, end = 20.dp, top = 23.dp)) {
        Box(Modifier.size(28.dp, 8.dp).background(fill, CircleShape))
        Spacer(Modifier.height(9.dp))
        for (width in listOf(.72f, .5f, .64f, .42f, .58f)) {
            Column(Modifier.fillMaxWidth().height(56.dp), verticalArrangement = Arrangement.Center) {
                Box(Modifier.fillMaxWidth(width).height(10.dp).background(fill, CircleShape))
                Spacer(Modifier.height(10.dp))
                Box(Modifier.fillMaxWidth(width * .45f).height(8.dp).background(fill, CircleShape))
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AgentSessionTile(
    row: AgentDrawerRow,
    title: String,
    source: ChatAgentDrawerSource,
    allProjects: Boolean = false,
    liveRow: AgentLiveSession? = null,
    onClick: () -> Unit,
    onRename: (() -> Unit)? = null,
    onEndLive: (() -> Unit)? = null,
    onRemove: (() -> Unit)? = null,
) {
    val session = row.session
    val hasMenu = onRename != null || onEndLive != null || onRemove != null
    var menuOpen by remember(session.id) { mutableStateOf(false) }
    val detail = listOfNotNull(
        session.updatedAt?.takeIf { it > Instant.EPOCH }?.let { sessionWhen(it.toEpochMilli(), source.strings) },
        session.cwd.takeIf { (source.workspace == null || allProjects) && it.isNotEmpty() }?.let { path ->
            path.trimEnd('/', '\\').substringAfterLast('/').substringAfterLast('\\').ifEmpty { path }
        },
    ).joinToString(" · ")
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp).heightIn(min = if (detail.isEmpty()) 48.dp else 56.dp)
        .clip(DshThemeTokens.style.cardShape()).then(if (row.current) Modifier.background(colors.primaryContainer) else Modifier)
        .combinedClickable(
            role = Role.Button,
            onClick = onClick,
            onLongClick = if (hasMenu) ({ menuOpen = true }) else null,
        ).testTag("home-agent-session-" + session.id)
        .semantics { selected = row.current }.padding(start = 10.dp, end = if (hasMenu) 2.dp else 10.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        ChatGlyph(0xe0b3, size = 20,
            color = if (row.current) colors.onPrimaryContainer else colors.onSurfaceVariant)
        Column(Modifier.weight(1f).padding(start = 10.dp)) {
            Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = if (row.current) colors.onPrimaryContainer else colors.onSurface,
                style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp, lineHeight = 21.sp,
                    fontWeight = if (row.current) FontWeight.SemiBold else FontWeight.Normal))
            if (detail.isNotEmpty()) Text(detail, maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall, color = if (row.current) colors.onPrimaryContainer else colors.onSurfaceVariant)
        }
        if (row.pending != null) {
            Spacer(Modifier.width(8.dp))
            ChatGlyph(0xe082, row.pending, size = 18, color = DshThemeTokens.colors.warning)
        } else if (row.running) ChatStatusDot(true, MaterialTheme.colorScheme.primary,
            Modifier.padding(start = 10.dp).size(7.dp).semantics { contentDescription = source.strings.shellCurrentlyRunning })
        if (hasMenu) {
            Box {
                IconButton(
                    onClick = { menuOpen = true },
                    modifier = Modifier.size(36.dp).testTag("home-agent-menu-" + session.id)
                        .semantics { contentDescription = source.strings.commonMore },
                ) {
                    Text("⋯", fontSize = 18.sp, color = if (row.current) colors.onPrimaryContainer else colors.onSurfaceVariant)
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    if (onRename != null) {
                        DropdownMenuItem(
                            text = { Text(source.strings.commonRename) },
                            leadingIcon = { ChatGlyph(0xe034, size = 18) },
                            onClick = { menuOpen = false; onRename() },
                        )
                    }
                    if (onEndLive != null && liveRow != null) {
                        DropdownMenuItem(
                            text = { Text(source.strings.agentLiveEndSession) },
                            leadingIcon = { ChatGlyph(0xe002, size = 18) },
                            onClick = { menuOpen = false; onEndLive() },
                        )
                    }
                    if (onRemove != null) {
                        val archive = source.canArchive && !source.canDelete
                        DropdownMenuItem(
                            text = {
                                Text(
                                    if (archive) source.strings.shellArchive else source.strings.commonDelete,
                                    color = if (archive) colors.onSurface else colors.error,
                                )
                            },
                            leadingIcon = {
                                ChatGlyph(
                                    if (archive) 0xe089 else 0xe035,
                                    size = 18,
                                    color = if (archive) colors.onSurfaceVariant else colors.error,
                                )
                            },
                            onClick = { menuOpen = false; onRemove() },
                        )
                    }
                }
            }
        }
    }
}

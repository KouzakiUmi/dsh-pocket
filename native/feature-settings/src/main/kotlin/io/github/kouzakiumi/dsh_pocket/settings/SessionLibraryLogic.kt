package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.protocol.readWhenReady
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRemoteException
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionDirectory
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionSearchHit
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionSearchPage
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionSummary
import io.github.kouzakiumi.dsh_pocket.core.protocol.WorkspaceSnapshot
import io.github.kouzakiumi.dsh_pocket.core.protocol.workspaceFeed
import io.github.kouzakiumi.dsh_pocket.core.protocol.searchSessionWindow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Narrow seam over [SessionDirectory] and [workspaceFeed] for JVM testing. */
internal interface SessionLibraryGateway {
    suspend fun listSessions(): List<SessionSummary>
    suspend fun searchSessionsPage(query: String): SessionSearchPage
    suspend fun continueSearch(query: String, seen: List<String>): SessionSearchPage =
        error("Search continuation is not supported")
    suspend fun archiveSession(sessionId: String, stopActivity: Boolean? = null): List<String>
    suspend fun cleanupFailed(sessionId: String, current: () -> Boolean): Boolean = false
    suspend fun unarchiveSession(sessionId: String): List<String>
    fun workspaceFeed(onReset: () -> Unit): Flow<WorkspaceSnapshot>
}

internal class CarrierSessionLibraryGateway(
    private val carrier: DshCarrier,
    private val cleanupCurrent: () -> Boolean = { true },
) : SessionLibraryGateway {
    private val directory = SessionDirectory.from(carrier)

    override suspend fun listSessions(): List<SessionSummary> = directory.listSessions()

    override suspend fun searchSessionsPage(query: String): SessionSearchPage =
        carrier.searchSessionWindow(query)

    override suspend fun continueSearch(query: String, seen: List<String>): SessionSearchPage =
        carrier.searchSessionWindow(query, seen)

    override suspend fun archiveSession(sessionId: String, stopActivity: Boolean?): List<String> =
        directory.archiveSession(sessionId, stopActivity = stopActivity)

    override suspend fun cleanupFailed(sessionId: String, current: () -> Boolean) =
        trackWorktreeCleanup(carrier, setOf(sessionId)) { current() && cleanupCurrent() }

    override suspend fun unarchiveSession(sessionId: String): List<String> =
        directory.unarchiveSession(sessionId)

    override fun workspaceFeed(onReset: () -> Unit): Flow<WorkspaceSnapshot> =
        io.github.kouzakiumi.dsh_pocket.core.protocol.workspaceFeed(carrier, onReset)
}

/** Browse mode matching Dart `SessionSearchPage`. */
enum class SessionLibraryFilter {
    All,
    Archived,
}

/** Status of the Host's optional FTS content-search query. */
enum class SessionContentSearchStatus {
    Idle,
    Searching,
    Ok,
    Unsupported,
    Failed,
}

/** Display row combining a session summary, archive membership, and optional search snippet. */
data class SessionLibraryRow(
    val session: SessionSummary,
    val archived: Boolean,
    val snippet: String? = null,
    val folder: String? = null,
)

/** Immutable UI state for [SessionLibrary]. */
data class SessionLibraryState(
    val sessions: List<SessionSummary> = emptyList(),
    val archivedIds: Set<String> = emptySet(),
    val query: String = "",
    val filter: SessionLibraryFilter = SessionLibraryFilter.All,
    val contentHits: List<SessionSearchHit> = emptyList(),
    val contentHasMore: Boolean = false,
    val canLoadMore: Boolean = false,
    val contentSearchStatus: SessionContentSearchStatus = SessionContentSearchStatus.Idle,
    val loading: Boolean = false,
    val error: String? = null,
    val actionError: String? = null,
    val busySessionIds: Set<String> = emptySet(),
    val workspaceReady: Boolean = true,
    val workspaceFailed: Boolean = false,
    val epoch: Long = 0L,
) {
    /** Materialized, filtered, and ordered rows with subagents excluded and archived last. */
    val rows: List<SessionLibraryRow>
        get() = filterAndSortSessionRows(
            sessions = sessions,
            archivedIds = archivedIds,
            query = query,
            contentHits = contentHits,
            filter = filter,
        )
}

/**
 * Matches titles instantaneously, merges remote content hits with snippets, filters out
 * subagents (preventing cross-session confusion), and orders active rows before archived rows.
 */
fun filterAndSortSessionRows(
    sessions: List<SessionSummary>,
    archivedIds: Set<String>,
    query: String,
    contentHits: List<SessionSearchHit> = emptyList(),
    filter: SessionLibraryFilter = SessionLibraryFilter.All,
): List<SessionLibraryRow> {
    val tokens = libraryTerms(query)
    val snippetById = LinkedHashMap<String, String>()
    for (hit in contentHits) {
        if (hit.sessionId.isNotBlank() && !snippetById.containsKey(hit.sessionId)) {
            snippetById[hit.sessionId] = hit.snippet
        }
    }

    val eligible = sessions.filterNot { it.isSubagent || it.blank }
    val firstFolder = libraryFolder(eligible.firstOrNull()?.cwd)
    val showFolders = eligible.any { libraryFolder(it.cwd) != firstFolder }
    val ranked = snippetById.keys.withIndex().associate { it.value to it.index }
    val titles = mutableListOf<SessionLibraryRow>()
    val content = mutableListOf<SessionLibraryRow>()
    for (session in eligible) {
        val archived = session.sessionId in archivedIds
        if (filter == SessionLibraryFilter.Archived && !archived) continue
        val folder = if (showFolders) libraryFolder(session.cwd) else null
        val title = if (tokens.isEmpty()) "" else foldLibraryText(session.title.orEmpty().trim() + "\n" + folder.orEmpty())
        val row = SessionLibraryRow(session, archived, snippetById[session.sessionId], folder)
        if (tokens.all(title::contains)) titles.add(row)
        else if (row.snippet != null) content.add(row)
    }
    titles.sortWith(compareByDescending<SessionLibraryRow> { it.session.updatedAt }.thenBy { it.session.sessionId })
    content.sortBy { ranked[it.session.sessionId] }
    // The host ranks content-only hits. Local matches have priority within each section.
    return (titles + content).sortedBy { it.archived }
}

/**
 * Coordinates one-shot directory loads, live `workspace/follow` archive state, debounced
 * `session/search`, and explicit writes bound to the displayed archive inventory.
 *
 * Once [cancel] is invoked (route dispose or carrier swap), every in-flight operation is
 * cancelled and late completions are dropped.
 */
internal class SessionLibraryController(
    private val gateway: SessionLibraryGateway,
    private val scope: CoroutineScope,
    private val searchDebounceMs: Long = 250L,
    initialFilter: SessionLibraryFilter = SessionLibraryFilter.All,
    private val onCleanupFailed: () -> Unit = {},
) {
    private val _state = MutableStateFlow(SessionLibraryState(filter = initialFilter, workspaceReady = false))
    val state: StateFlow<SessionLibraryState> = _state.asStateFlow()

    @Volatile
    private var cancelled = false
    private var feedGeneration = 0
    private var loadGeneration = 0
    private var searchGeneration = 0
    private var feedJob: Job? = null
    private var baselineDeadline: Job? = null
    private var loadJob: Job? = null
    private var searchJob: Job? = null

    fun start() {
        if (cancelled) return
        startFeed()
        reload()
    }

    private fun startFeed() {
        feedJob?.cancel()
        baselineDeadline?.cancel()
        val gen = ++feedGeneration
        fun reset(failed: Boolean) {
            if (!cancelled && gen == feedGeneration) {
                ++searchGeneration
                searchJob?.cancel()
                _state.update {
                    it.copy(workspaceReady = false, workspaceFailed = failed, epoch = it.epoch + 1,
                        busySessionIds = emptySet(), contentHits = emptyList(), contentHasMore = false,
                        canLoadMore = false, contentSearchStatus = SessionContentSearchStatus.Idle)
                }
            }
        }
        reset(false)
        baselineDeadline = scope.launch {
            delay(15_000L)
            if (!_state.value.workspaceReady) reset(true)
        }
        feedJob = scope.launch {
            try {
                gateway.workspaceFeed { reset(true) }.collect { snapshot ->
                    if (cancelled || gen != feedGeneration) return@collect
                    baselineDeadline?.cancel()
                    _state.update { it.copy(archivedIds = snapshot.archivedIds, workspaceReady = true, workspaceFailed = false) }
                    val shown = _state.value
                    if (shown.query.isNotBlank() && shown.contentSearchStatus == SessionContentSearchStatus.Idle)
                        updateQuery(shown.query)
                }
            } catch (c: CancellationException) {
                throw c
            } catch (_: Throwable) {
                reset(true)
            }
        }
    }

    fun reload() {
        if (cancelled) return
        loadJob?.cancel()
        val gen = ++loadGeneration
        _state.update { it.copy(loading = true, error = null) }
        loadJob = scope.launch {
            try {
                val items = readWhenReady({ !cancelled && gen == loadGeneration }) { gateway.listSessions() }
                if (cancelled || gen != loadGeneration) return@launch
                _state.update { it.copy(sessions = items, loading = false, error = null) }
            } catch (c: CancellationException) {
                throw c
            } catch (error: Throwable) {
                if (cancelled || gen != loadGeneration) return@launch
                _state.update {
                    it.copy(
                        loading = false,
                        error = error.message?.takeIf { m -> m.isNotBlank() } ?: error::class.simpleName,
                    )
                }
            }
        }
        if (feedJob?.isActive != true || _state.value.workspaceFailed) {
            startFeed()
        }
    }

    fun setFilter(filter: SessionLibraryFilter) {
        if (cancelled) return
        _state.update { it.copy(filter = filter) }
    }

    fun loadMore(shown: SessionLibraryState) {
        val state = _state.value
        if (cancelled || !state.canLoadMore || state.contentSearchStatus == SessionContentSearchStatus.Searching ||
            state.epoch != shown.epoch || state.contentHits !== shown.contentHits ||
            !sameLibraryQuery(state.query, shown.query)) return
        val gen = ++searchGeneration
        val seen = state.contentHits.map { it.sessionId }
        _state.update { it.copy(contentSearchStatus = SessionContentSearchStatus.Searching) }
        searchJob = scope.launch {
            try {
                val page = withTimeoutOrNull(20_000) {
                    readWhenReady({ !cancelled && gen == searchGeneration }, optionalRoute = true) {
                        gateway.continueSearch(state.query.trim(), seen)
                    }
                }
                    ?: error("Search timed out")
                if (cancelled || searchGeneration != gen) return@launch
                val hits = (state.contentHits + page.items).distinctBy { it.sessionId }
                val progressed = hits.size > state.contentHits.size
                _state.update { it.copy(contentHits = hits, contentHasMore = progressed && page.hasMore,
                    canLoadMore = progressed && page.canLoadMore, contentSearchStatus = SessionContentSearchStatus.Ok) }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                if (!cancelled && gen == searchGeneration)
                    _state.update { it.copy(contentSearchStatus = SessionContentSearchStatus.Failed) }
            }
        }
    }

    fun updateQuery(query: String) {
        if (cancelled) return
        val previous = _state.value
        if (sameLibraryQuery(previous.query, query) &&
            previous.contentSearchStatus !in setOf(SessionContentSearchStatus.Idle, SessionContentSearchStatus.Failed)
        ) {
            _state.update { it.copy(query = query) }
            return
        }
        searchJob?.cancel()
        val gen = ++searchGeneration
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            _state.update {
                it.copy(
                    query = query,
                    contentHits = emptyList(),
                    canLoadMore = false,
                    contentHasMore = false,
                    contentSearchStatus = SessionContentSearchStatus.Idle,
                )
            }
            return
        }
        _state.update {
            it.copy(
                query = query,
                contentHits = emptyList(),
                canLoadMore = false,
                contentHasMore = false,
                contentSearchStatus = SessionContentSearchStatus.Searching,
            )
        }
        searchJob = scope.launch {
            if (searchDebounceMs > 0L) delay(searchDebounceMs)
            if (cancelled || gen != searchGeneration) return@launch
            try {
                val page = withTimeoutOrNull(20_000) {
                    readWhenReady({ !cancelled && gen == searchGeneration }, optionalRoute = true) { gateway.searchSessionsPage(trimmed) }
                }
                    ?: error("Session search timed out")
                if (cancelled || gen != searchGeneration) return@launch
                _state.update {
                    it.copy(
                        contentHits = page.items,
                        contentHasMore = page.hasMore,
                        canLoadMore = page.canLoadMore,
                        contentSearchStatus = SessionContentSearchStatus.Ok,
                    )
                }
            } catch (c: CancellationException) {
                throw c
            } catch (error: DshRemoteException) {
                if (cancelled || gen != searchGeneration) return@launch
                val message = error.message.lowercase()
                val unsupported = error.code in setOf(
                    "METHOD_NOT_ALLOWED", "gateway/invocation-unavailable", "gateway/method-unavailable",
                    "gateway/service-unavailable", "gateway/lookup-unavailable",
                ) || message.contains("search is disabled") || message.contains("search is unavailable") ||
                    message.contains("search_disabled")
                _state.update {
                    it.copy(
                        contentHits = emptyList(),
                        contentHasMore = false,
                        contentSearchStatus = if (unsupported) {
                            SessionContentSearchStatus.Unsupported
                        } else {
                            SessionContentSearchStatus.Failed
                        },
                    )
                }
            } catch (_: Throwable) {
                if (cancelled || gen != searchGeneration) return@launch
                _state.update {
                    it.copy(
                        contentHits = emptyList(),
                        contentHasMore = false,
                        contentSearchStatus = SessionContentSearchStatus.Failed,
                    )
                }
            }
        }
    }

    private fun available(id: String, epoch: Long, archived: Boolean): SessionSummary? {
        val state = _state.value
        if (cancelled || epoch != state.epoch || !state.workspaceReady || id in state.busySessionIds ||
            (id in state.archivedIds) != archived) return null
        return state.sessions.singleOrNull { it.sessionId == id && !it.isSubagent && !it.blank }
    }

    fun canOpen(id: String, epoch: Long) = available(id, epoch, false) != null

    fun deleteArchived(
        session: SessionSummary, epoch: Long, delete: suspend (String) -> String?,
    ) {
        val id = session.sessionId
        if (session.running || available(id, epoch, true) !== session) return
        _state.update { it.copy(busySessionIds = it.busySessionIds + id, actionError = null) }
        scope.launch {
            val failure = try {
                val state = _state.value
                if (cancelled || state.epoch != epoch || !state.workspaceReady) return@launch
                if (id in state.archivedIds && state.sessions.any { it === session }) delete(id) else ""
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { "" }
            if (cancelled || _state.value.epoch != epoch) return@launch
            _state.update { state ->
                state.copy(busySessionIds = state.busySessionIds - id, actionError = failure,
                    sessions = if (failure == null) state.sessions.filterNot { it === session } else state.sessions)
            }
            if (failure == null) reload()
        }
    }

    /** Pass [stopActivity] = true for running sessions after confirmation. */
    fun archive(sessionId: String, stopActivity: Boolean = false, epoch: Long = _state.value.epoch) {
        val row = available(sessionId, epoch, false) ?: return
        if (row.running && !stopActivity) return
        _state.update {
            it.copy(
                busySessionIds = it.busySessionIds + sessionId,
                actionError = null,
            )
        }
        scope.launch {
            try {
                if (cancelled || _state.value.epoch != epoch) return@launch
                val updated = gateway.archiveSession(
                    sessionId = sessionId,
                    stopActivity = if (stopActivity) true else null,
                )
                if (cancelled || _state.value.epoch != epoch) return@launch
                _state.update {
                    it.copy(
                        archivedIds = updated.toSet(),
                        busySessionIds = it.busySessionIds - sessionId,
                    )
                }
                if (sessionId !in updated) return@launch
            } catch (c: CancellationException) {
                throw c
            } catch (error: Throwable) {
                if (cancelled || _state.value.epoch != epoch) return@launch
                _state.update {
                    it.copy(
                        busySessionIds = it.busySessionIds - sessionId,
                        actionError = error.message?.takeIf { m -> m.isNotBlank() } ?: "",
                    )
                }
                return@launch
            }
            // The archive is final. Never send a cleanup error through the archive error path.
            fun owned() = !cancelled && _state.value.epoch == epoch && sessionId in _state.value.archivedIds
            if (owned() && gateway.cleanupFailed(sessionId, ::owned) && owned()) onCleanupFailed()
        }
    }

    /** Restores an archived session; invokes [onRestored] only after the Host confirms it is unarchived. */
    fun restore(sessionId: String, epoch: Long = _state.value.epoch, onRestored: (() -> Unit)? = null) {
        available(sessionId, epoch, true) ?: return
        _state.update {
            it.copy(
                busySessionIds = it.busySessionIds + sessionId,
                actionError = null,
            )
        }
        scope.launch {
            try {
                if (cancelled || _state.value.epoch != epoch) return@launch
                val updated = gateway.unarchiveSession(sessionId).toSet()
                if (cancelled || _state.value.epoch != epoch) return@launch
                _state.update {
                    it.copy(
                        archivedIds = updated,
                        busySessionIds = it.busySessionIds - sessionId,
                    )
                }
                if (sessionId !in updated) {
                    onRestored?.invoke()
                }
            } catch (c: CancellationException) {
                throw c
            } catch (error: Throwable) {
                if (cancelled || _state.value.epoch != epoch) return@launch
                _state.update {
                    it.copy(
                        busySessionIds = it.busySessionIds - sessionId,
                        actionError = error.message?.takeIf { m -> m.isNotBlank() } ?: "",
                    )
                }
            }
        }
    }

    fun dismissActionError() {
        if (cancelled) return
        _state.update { it.copy(actionError = null) }
    }

    fun cancel() {
        if (cancelled) return
        cancelled = true
        feedGeneration += 1
        loadGeneration += 1
        searchGeneration += 1
        baselineDeadline?.cancel()
        feedJob?.cancel()
        loadJob?.cancel()
        searchJob?.cancel()
        feedJob = null
        loadJob = null
        searchJob = null
    }
}

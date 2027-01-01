package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRemoteException
import io.github.kouzakiumi.dsh_pocket.core.protocol.HostReadDelay
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionProjections
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionSearchHit
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionSearchPage
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionSummary
import io.github.kouzakiumi.dsh_pocket.core.protocol.WorkspaceSnapshot
import java.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionLibraryLogicTest {

    private fun summary(
        id: String,
        title: String,
        epochMillis: Long = 100L,
        running: Boolean = false,
        origin: String? = null,
        cwd: String? = "/repo",
    ) = SessionSummary(
        sessionId = id,
        updatedAt = Instant.ofEpochMilli(epochMillis),
        running = running,
        blank = false,
        agentAvailable = true,
        cwd = cwd,
        origin = origin,
        projections = SessionProjections(
            asOfSeq = 1,
            values = buildJsonObject { put("title", title) },
        ),
    )

    private class FakeGateway(
        var sessions: List<SessionSummary> = emptyList(),
        var onSearch: suspend (String) -> SessionSearchPage = { SessionSearchPage(emptyList(), false) },
        var onArchive: suspend (String, Boolean?) -> List<String> = { id, _ -> listOf(id) },
        var onUnarchive: suspend (String) -> List<String> = { emptyList() },
    ) : SessionLibraryGateway {
        val feed = MutableSharedFlow<WorkspaceSnapshot>(extraBufferCapacity = 4)
        val cleanupCalls = mutableListOf<String>()
        override suspend fun cleanupFailed(sessionId: String, current: () -> Boolean): Boolean {
            assertTrue(current())
            cleanupCalls.add(sessionId)
            return true
        }
        val archiveCalls = mutableListOf<Pair<String, Boolean?>>()
        val unarchiveCalls = mutableListOf<String>()
        val searchCalls = mutableListOf<String>()
        var onMore: suspend (List<String>) -> SessionSearchPage = { error("Unexpected continuation") }
        override suspend fun continueSearch(query: String, seen: List<String>) = onMore(seen)

        var beforeList: () -> Unit = {}
        override suspend fun listSessions(): List<SessionSummary> {
            beforeList()
            return sessions
        }

        override suspend fun searchSessionsPage(query: String): SessionSearchPage {
            searchCalls.add(query)
            return onSearch(query)
        }

        override suspend fun archiveSession(sessionId: String, stopActivity: Boolean?): List<String> {
            archiveCalls.add(sessionId to stopActivity)
            return onArchive(sessionId, stopActivity)
        }

        override suspend fun unarchiveSession(sessionId: String): List<String> {
            unarchiveCalls.add(sessionId)
            return onUnarchive(sessionId)
        }

        var reset: () -> Unit = {}
        override fun workspaceFeed(onReset: () -> Unit): Flow<WorkspaceSnapshot> {
            reset = onReset
            return feed
        }
    }

    @Test(timeout = 10_000)
    fun archivedDeletionNeedsTheCurrentSnapshotAndAnIdleVisibleRow(): Unit = runBlocking {
        val supervisor = SupervisorJob(coroutineContext.job)
        val archived = summary("old", "Old")
        val running = summary("running", "Running", running = true)
        val gateway = FakeGateway(sessions = listOf(archived, running, summary("active", "Now")))
        val controller = SessionLibraryController(gateway, CoroutineScope(coroutineContext + supervisor),
            initialFilter = SessionLibraryFilter.Archived)
        val attempts = mutableListOf<String>()
        val write: suspend (String) -> String? = { id -> attempts += id; "uncertain" }
        try {
            controller.start()
            yield()
            val snapshot = WorkspaceSnapshot(emptyList(), emptyList(), setOf("old", "running"))
            gateway.feed.emit(snapshot)
            yield()
            val initial = controller.state.value
            assertEquals(setOf("old", "running"), initial.rows.map { it.session.sessionId }.toSet())
            controller.deleteArchived(running, initial.epoch, write)
            controller.deleteArchived(archived.copy(), initial.epoch, write)
            gateway.reset()
            gateway.feed.emit(snapshot)
            yield()
            controller.deleteArchived(archived, initial.epoch, write)
            controller.restore("old", initial.epoch)
            assertTrue(attempts.isEmpty())
            assertTrue(gateway.unarchiveCalls.isEmpty())
            val epoch = controller.state.value.epoch
            controller.deleteArchived(archived, epoch, write)
            controller.deleteArchived(archived, epoch, write)
            yield()
            assertEquals(listOf("old"), attempts)
            assertEquals("uncertain", controller.state.value.actionError)
            assertTrue("old" in controller.state.value.archivedIds)
        } finally {
            controller.cancel()
            supervisor.cancel()
        }
    }

    @Test
    fun filterAndSortExcludesSubagentsMergesSnippetsAndPutsArchivedLast() {
        val active = summary("s1", "Alpha build", epochMillis = 200L)
        val archived = summary("s2", "Alpha archive", epochMillis = 900L)
        val contentOnly = summary("s3", "Unrelated", epochMillis = 500L)
        val subagent = summary("sub", "Alpha worker", epochMillis = 1000L, origin = "subagent")

        val rows = filterAndSortSessionRows(
            sessions = listOf(subagent, archived, contentOnly, active),
            archivedIds = setOf("s2"),
            query = "alpha",
            contentHits = listOf(SessionSearchHit("s3", "matched alpha in body")),
        )
        // 2.3.25 puts local title matches before the host's ranked content-only hits.
        assertEquals(listOf("s1", "s3", "s2"), rows.map { it.session.sessionId })
        assertEquals("matched alpha in body", rows[1].snippet)
        assertFalse(rows[0].archived)
        assertTrue(rows[2].archived)

        val archivedOnly = filterAndSortSessionRows(
            sessions = listOf(subagent, archived, active),
            archivedIds = setOf("s2"),
            query = "",
            filter = SessionLibraryFilter.Archived,
        )
        assertEquals(listOf("s2"), archivedOnly.map { it.session.sessionId })
    }

    @Test(timeout = 5_000) fun aFailedContinuationKeepsHitsAndAnOldButtonCannotAdvanceAnotherQuery() = runBlocking {
        val gateway = FakeGateway(onSearch = { SessionSearchPage(listOf(SessionSearchHit("a", it)), true, true) })
        val controller = SessionLibraryController(gateway, this, searchDebounceMs = 0)
        var attempts = 0
        gateway.onMore = {
            assertEquals(listOf("a"), it)
            if (++attempts == 1) error("offline")
            SessionSearchPage(listOf(SessionSearchHit("b", "next")), false)
        }
        controller.updateQuery("old")
        yield()
        val old = controller.state.value
        controller.loadMore(old)
        controller.loadMore(old)
        yield()
        assertEquals(SessionContentSearchStatus.Failed, controller.state.value.contentSearchStatus)
        assertEquals(old.contentHits, controller.state.value.contentHits)
        controller.loadMore(controller.state.value)
        yield()
        assertEquals(listOf("a", "b"), controller.state.value.contentHits.map { it.sessionId })
        controller.updateQuery("new")
        yield()
        controller.loadMore(old)
        yield()
        assertEquals(2, attempts)
        controller.cancel()
    }

    @Test fun fullWidthTermsAndFolderNamesRespectVisibilityAndHostRanking() {
        val rows = listOf(summary("id-only", "AＢＣ build", cwd = "/private/repo"),
            summary("x", "Other", 80L, cwd = "/work/Project"),
            summary("y", "Other", 150L, cwd = "C:\\work\\archive\\"),
            summary("blank", "ABC build").copy(blank = true))
        fun find(query: String) = filterAndSortSessionRows(rows, emptySet(), query).map { it.session.sessionId }
        assertEquals(listOf("id-only"), find("ＢuIld　abc ABC"))
        assertEquals(listOf("x"), find("project other"))
        assertEquals(listOf("y"), find("archive"))
        assertTrue(find("private").isEmpty())
        assertTrue(find("id-only").isEmpty())
        val hits = listOf(SessionSearchHit("x", "alpha"), SessionSearchHit("y", "alpha"),
            SessionSearchHit("x", "duplicate"), SessionSearchHit("blank", "alpha"))
        val ranked = filterAndSortSessionRows(rows, emptySet(), "alpha", hits)
        assertEquals(listOf("x", "y"), ranked.map { it.session.sessionId })
        assertEquals("alpha", ranked.first().snippet)
        assertTrue(sameLibraryQuery(" a B  ", "A    b"))
        assertFalse(sameLibraryQuery("Ａ", "a"))
        assertFalse(sameLibraryQuery("a", "a a"))
    }

    @Test fun excerptOffsetsSurviveSurrogatePairsAndOverlappingTerms() {
        val excerpt = libraryExcerpt("0123456789🙂0123456789012ＡＢＣ", listOf("ab", "bc"))
        assertTrue(excerpt.text.startsWith("…🙂"))
        assertEquals("ＡＢＣ", excerpt.text.substring(excerpt.matches.single()))
        assertEquals(listOf(1..2), libraryExcerpt("a𐐀b", listOf("𐐨")).matches)
    }

    @Test fun libraryListRetriesOnlyWhileMounted(): Unit = runBlocking {
        for (leave in listOf(false, true)) {
            var calls = 0
            val gateway = FakeGateway(sessions = listOf(summary("one", "First")))
            gateway.beforeList = {
                if (++calls == 1) throw DshRemoteException("gateway/not-ready", "starting")
            }
            lateinit var controller: SessionLibraryController
            val scope = CoroutineScope(coroutineContext + HostReadDelay {
                assertEquals(250L, it)
                if (leave) controller.cancel()
            })
            controller = SessionLibraryController(gateway, scope)
            try {
                controller.start()
                yield()
                assertEquals(if (leave) 1 else 2, calls)
                assertEquals(if (leave) emptyList() else gateway.sessions, controller.state.value.sessions)
                assertTrue(controller.state.value.error == null)
            } finally {
                controller.cancel()
            }
        }
    }

    @Test(timeout = 30_000)
    fun searchDebouncesCancelsStaleQueriesAndDegradesOnFailure(): Unit = runBlocking(HostReadDelay {}) {
        val supervisor = SupervisorJob(coroutineContext.job)
        val scope = CoroutineScope(coroutineContext + supervisor)
        val firstGate = CompletableDeferred<SessionSearchPage>()
        var mode = "ok"
        val gateway = FakeGateway(
            sessions = listOf(summary("s1", "Build CI"), summary("s2", "Other")),
            onSearch = { q ->
                when {
                    mode == "unsupported" -> throw DshRemoteException("gateway/invocation-unavailable", "No search")
                    mode == "failed" -> throw DshRemoteException("gateway/internal", "Disabled error")
                    q == "old" -> firstGate.await()
                    else -> SessionSearchPage(listOf(SessionSearchHit("s2", "hit $q")), hasMore = true)
                }
            },
        )
        val controller = SessionLibraryController(gateway, scope, searchDebounceMs = 20L)
        try {
            controller.start()
            yield()

            controller.updateQuery("old")
            delay(30L)
            yield()
            // New query supersedes in-flight "old".
            controller.updateQuery("new")
            delay(30L)
            yield()
            firstGate.complete(SessionSearchPage(listOf(SessionSearchHit("s1", "stale")), hasMore = false))
            yield()
            assertEquals(SessionContentSearchStatus.Ok, controller.state.value.contentSearchStatus)
            assertTrue(controller.state.value.contentHasMore)
            assertEquals(listOf("s2"), controller.state.value.contentHits.map { it.sessionId })
            controller.updateQuery(" NEW  ")
            assertEquals(SessionContentSearchStatus.Ok, controller.state.value.contentSearchStatus)
            assertEquals(listOf("old", "new"), gateway.searchCalls)

            mode = "unsupported"
            controller.updateQuery("x")
            delay(30L)
            yield()
            assertEquals(SessionContentSearchStatus.Unsupported, controller.state.value.contentSearchStatus)

            mode = "failed"
            controller.updateQuery("y")
            delay(30L)
            yield()
            assertEquals(SessionContentSearchStatus.Failed, controller.state.value.contentSearchStatus)
        } finally {
            controller.cancel()
            supervisor.cancel()
        }
    }

    @Test(timeout = 30_000)
    fun archiveRestoreFeedUpdatesAndDoubleTapGuardBehaveSafely(): Unit = runBlocking {
        val supervisor = SupervisorJob(coroutineContext.job)
        val scope = CoroutineScope(coroutineContext + supervisor)
        val writeGate = CompletableDeferred<List<String>>()
        val gateway = FakeGateway(
            sessions = listOf(summary("s1", "Active", running = true), summary("s2", "Old")),
            onArchive = { _, _ -> writeGate.await() },
            onUnarchive = { emptyList() },
        )
        var warnings = 0
        val controller = SessionLibraryController(gateway, scope, searchDebounceMs = 0L, onCleanupFailed = { warnings++ })
        try {
            controller.start()
            yield()
            gateway.feed.emit(WorkspaceSnapshot(emptyList(), emptyList(), setOf("s2")))
            yield()
            assertEquals(setOf("s2"), controller.state.value.archivedIds)

            // Double-tap archive sends only once.
            controller.archive("s1", stopActivity = true)
            controller.archive("s1", stopActivity = true)
            yield()
            assertEquals(listOf("s1" to true), gateway.archiveCalls)

            assertTrue(gateway.cleanupCalls.isEmpty())
            writeGate.complete(listOf("s1", "s2"))
            yield()
            assertEquals(listOf("s1"), gateway.cleanupCalls)
            assertEquals(1, warnings)
            assertEquals(1, gateway.archiveCalls.size)
            assertEquals(null, controller.state.value.actionError)
            assertEquals(setOf("s1", "s2"), controller.state.value.archivedIds)
            assertTrue(controller.state.value.busySessionIds.isEmpty())

            // Restore-and-open fires callback only after Host confirms removal from archived set.
            var opened = 0
            controller.restore("s2") { opened += 1 }
            yield()
            assertEquals(listOf("s2"), gateway.unarchiveCalls)
            assertEquals(1, opened)
            assertTrue(controller.state.value.archivedIds.isEmpty())

            // If Host keeps session archived, callback must NOT fire.
            gateway.onUnarchive = { listOf("s1") }
            var openedRefused = 0
            controller.restore("s1") { openedRefused += 1 }
            yield()
            assertEquals(0, openedRefused)
        } finally {
            controller.cancel()
            supervisor.cancel()
        }
    }
}

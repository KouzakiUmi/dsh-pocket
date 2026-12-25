package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRemoteException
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
        val archiveCalls = mutableListOf<Pair<String, Boolean?>>()
        val unarchiveCalls = mutableListOf<String>()
        val searchCalls = mutableListOf<String>()

        override suspend fun listSessions(): List<SessionSummary> = sessions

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

        override fun workspaceFeed(): Flow<WorkspaceSnapshot> = feed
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
        assertEquals(listOf("s3", "s1", "s2"), rows.map { it.session.sessionId })
        assertEquals("matched alpha in body", rows.first().snippet)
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

    @Test(timeout = 30_000)
    fun searchDebouncesCancelsStaleQueriesAndDegradesOnFailure(): Unit = runBlocking {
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
        val controller = SessionLibraryController(gateway, scope, searchDebounceMs = 0L)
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

            writeGate.complete(listOf("s1", "s2"))
            yield()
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

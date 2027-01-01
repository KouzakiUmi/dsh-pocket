package io.github.kouzakiumi.dsh_pocket.shell

import io.github.kouzakiumi.dsh_pocket.chat.WorkspaceEdit
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import kotlin.time.Duration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.*
import org.junit.Test

class WorkspaceActionsTest {
    private val strings = L10n.forTag("en")
    private val a = Workspace("a", "/a", "Alpha", listOf("s"))
    private val b = Workspace("b", "/b", "Beta", emptyList())
    private val c = Workspace("c", "/c", "Third", emptyList())
    private val initial = WorkspaceSnapshot(listOf(a, b, c), emptyList(), emptySet())
    private val calls = mutableListOf<Pair<String, JsonObject>>()
    private val selected = mutableListOf<String>()
    private val cleanups = mutableListOf<Set<String>>()
    private var expired = 0
    private var refreshNeeded = 0

    private fun actions(
        timeoutMs: Long = 2_000,
        reply: suspend () -> String,
    ): WorkspaceActions {
        val carrier = object : DshCarrier {
            override val kind = "test"
            override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("unexpected second feed")
            override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
                calls += endpoint to args.getValue("request").jsonObject
                return DshRpcResult.Ok(Json.parseToJsonElement(reply()))
            }
        }
        return WorkspaceActions(SessionDirectory.from(carrier), initial, { expired++ }, timeoutMs, { refreshNeeded++ },
            onArchived = { ids, _, owned -> if (owned()) cleanups.add(ids) })
    }

    private suspend fun WorkspaceActions.applyEdit(edit: WorkspaceEdit) =
        this.edit(initial, edit, strings) { selected.add(it) }

    @Test(timeout = 10_000) fun directoryReplacementBindsTheVisibleEnvironmentAndWaitsForCanonicalPaths(): Unit = runBlocking {
        val row = a.copy(defaultEnvironmentId = "e")
        val original = WorkspaceEnvironment("e", listOf("/a"))
        val shown = initial.copy(workspaces = listOf(row), environments = mapOf("e" to original))
        val change = WorkspaceEdit.Directories(row, original, listOf("/new/", "/a"))
        val owner = actions { """{"environment":{"environmentId":"e","resources":[
            {"kind":"dir","path":"/new"},{"kind":"dir","path":"/a"}]}}""" }
        owner.update(shown)
        val result = async(start = CoroutineStart.UNDISPATCHED) { owner.edit(shown, change, strings) {} }
        assertFalse(result.isCompleted)
        val (method, request) = calls.single()
        assertEquals("workspace/updateEnvironment", method)
        assertEquals(Json.parseToJsonElement("""{"environmentId":"e","resources":[
            {"kind":"dir","path":"/new/"},{"kind":"dir","path":"/a"}]}"""), request)
        owner.update(shown.copy(environments = mapOf("e" to original.copy(directories = listOf("/new", "/a")))))
        assertNull(result.await())
        assertEquals(strings.workspaceDirectoriesChanged, owner.edit(shown, change, strings) {})
        assertEquals(1, calls.size)
    }

    @Test(timeout = 10_000) fun archiveWaitsForAnOwnedFeedCutAndCannotReplayAfterRetirement(): Unit = runBlocking {
        val owner = actions { """{"archivedSessionIds":["s"]}""" }
        val result = async(start = CoroutineStart.UNDISPATCHED) { owner.archive("s", strings) }
        assertFalse(result.isCompleted)
        val (method, request) = calls.single()
        assertEquals("workspace/archiveSession", method)
        assertEquals("s", request.getValue("sessionId").jsonPrimitive.content)
        assertEquals("true", request.getValue("stopActivity").jsonPrimitive.content)
        assertTrue(cleanups.isEmpty())
        owner.update(initial.copy(archivedIds = setOf("s")))
        assertNull(result.await())
        assertEquals(listOf(setOf("s")), cleanups)
        assertNotNull(owner.archive("s", strings))
        owner.retire()
        assertNotNull(owner.archive("other", strings))
        assertEquals(1, calls.size)
    }

    @Test(timeout = 10_000) fun batchCleanupNeedsEveryConfirmationAndDoesNotReplayWrites(): Unit = runBlocking {
        val owner = actions { """{"archivedSessionIds":["a","b","c"]}""" }
        suspend fun accept(id: String, batch: ArchiveBatch, archived: Set<String>) {
            val result = async(start = CoroutineStart.UNDISPATCHED) { owner.archive(id, strings, batch = batch) }
            owner.update(initial.copy(archivedIds = archived))
            assertNull(result.await())
        }
        val partial = ArchiveBatch(setOf("a", "missing"))
        accept("a", partial, setOf("a"))
        assertNotNull(owner.archive("missing", strings, batch = partial))
        val all = ArchiveBatch(setOf("b", "c"))
        accept("b", all, setOf("a", "b"))
        assertTrue(cleanups.isEmpty())
        accept("c", all, setOf("a", "b", "c"))
        assertEquals(listOf(setOf("b", "c")), cleanups)
        assertEquals(4, calls.size)
    }

    @Test(timeout = 10_000) fun editorWritesUseOneGrantAndArchiveNeverStopsAWorkingSession(): Unit = runBlocking {
        val response = CompletableDeferred<String>()
        val owner = actions {
            when (calls.size) {
                1 -> response.await()
                2 -> """{"archivedSessionIds":["s"]}"""
                else -> error("unexpected replay")
            }
        }
        val titles = mutableListOf<String>()
        suspend fun rename() = owner.rename("s", "  New name  ", strings, { fail("unexpected refresh") }) { titles += it }
        val first = async(start = CoroutineStart.UNDISPATCHED) { rename() }
        assertEquals(strings.shellRenameFailed, rename())
        assertEquals(strings.shellArchiveFailed, owner.archive("s", strings, stopActivity = false))
        assertEquals("session/rename", calls.single().first)
        assertEquals("New name", calls.single().second.getValue("title").jsonPrimitive.content)
        response.complete("""{"title":"Confirmed name"}""")
        assertNull(first.await())
        assertEquals(listOf("Confirmed name"), titles)
        val archive = async(start = CoroutineStart.UNDISPATCHED) { owner.archive("s", strings, stopActivity = false) }
        assertFalse(archive.isCompleted)
        assertEquals("false", calls.last().second.getValue("stopActivity").jsonPrimitive.content)
        owner.update(initial.copy(archivedIds = setOf("s")))
        assertNull(archive.await())
        assertEquals(strings.shellRenameFailed, rename())
        assertEquals(2, calls.size)
    }

    @Test(timeout = 10_000) fun lostRenameAcknowledgementRequestsOnlyTheSessionListAndNeverReplays(): Unit = runBlocking {
        val owner = actions { throw DshTransportException("lost") }
        var reads = 0
        val failure = owner.rename("s", "Draft", strings, { reads++ }) { fail("unconfirmed name") }
        assertEquals(strings.hostCardUnconfirmed, failure)
        assertEquals(1, reads)
        assertEquals(0, refreshNeeded)
        owner.retire()
        assertNotNull(owner.rename("s", "Draft", strings, { reads++ }) { fail("retired name") })
        assertEquals(1, calls.size)
    }

    @Test(timeout = 10_000) fun retiredRenameCannotUpdateAnotherAccountWithTheSameId(): Unit = runBlocking {
        val response = CompletableDeferred<String>()
        val owner = actions { response.await() }
        val pending = async(start = CoroutineStart.UNDISPATCHED) {
            owner.rename("s", "Old title", strings, { fail("retired refresh") }) { fail("retired title") }
        }
        owner.retire()
        owner.update(initial)
        response.complete("""{"title":"Old title"}""")
        pending.join()
        assertTrue(pending.isCancelled)
        assertEquals(1, calls.size)
    }

    @Test(timeout = 10_000) fun movesUseTheDisplayedOrderAndOmitTheLastAnchor(): Unit = runBlocking {
        suspend fun checkMove(row: Workspace, up: Boolean, order: List<Workspace>, before: String?) {
            val actions = actions {
                val ids = order.joinToString(",") { "\"${it.workspaceId}\"" }
                """{"workspaceIds":[$ids]}"""
            }
            val move = async(start = CoroutineStart.UNDISPATCHED) { actions.applyEdit(WorkspaceEdit.Move(row, up)) }
            val (method, request) = calls.last()
            assertEquals("workspace/insertBefore", method)
            assertEquals(row.workspaceId, request.getValue("workspaceId").jsonPrimitive.content)
            assertEquals(before, request["beforeWorkspaceId"]?.jsonPrimitive?.content)
            assertFalse(move.isCompleted)
            actions.update(initial.copy(workspaces = order))
            assertNull(move.await())
            // Another client moved the row. A repeated click from the old layout must not move its new neighbour.
            assertNotNull(actions.applyEdit(WorkspaceEdit.Move(row, up)))
        }
        checkMove(b, true, listOf(b, a, c), "a")
        checkMove(a, false, listOf(b, a, c), "c")
        checkMove(b, false, listOf(a, c, b), null)
        assertEquals(3, calls.size)
    }

    @Test(timeout = 10_000) fun addUsesTheHostIdAndHandlesUpdatesBeforeTheReply(): Unit = runBlocking {
        val response = CompletableDeferred<String>()
        val actions = actions { response.await() }
        assertEquals(strings.remoteWorkspaceErrInvalidPath, actions.applyEdit(WorkspaceEdit.Add("relative")))
        val add = async(start = CoroutineStart.UNDISPATCHED) { actions.applyEdit(WorkspaceEdit.Add("/project")) }
        assertEquals("workspace/create", calls.single().first)
        assertEquals("/project", calls.single().second.getValue("path").jsonPrimitive.content)
        assertNotNull(actions.applyEdit(WorkspaceEdit.Add("/project")))
        actions.update(initial.copy(workspaces = listOf(Workspace("new", "/canonical", "Project", emptyList()))))
        assertTrue(selected.isEmpty())
        response.complete("""{"created":true,"workspace":{"workspaceId":"new","path":"/canonical","title":"Project"}}""")
        assertNull(add.await())
        assertEquals(listOf("new"), selected)
        assertEquals(1, calls.size)
    }

    @Test(timeout = 10_000) fun staleRowsAndArchivedOrAlreadyPinnedSessionsCannotWrite(): Unit = runBlocking {
        val actions = actions { error("stale intent wrote to the Host") }
        actions.update(initial.copy(
            workspaces = listOf(a.copy(title = "Replaced"), c),
            pinnedIds = listOf("s"), archivedIds = setOf("archived"),
        ))
        assertNotNull(actions.applyEdit(WorkspaceEdit.Remove(a)))
        assertNotNull(actions.applyEdit(WorkspaceEdit.Rename(b, "Another")))
        assertNotNull(actions.pin("archived", true, strings))
        assertNotNull(actions.pin("s", true, strings))
        actions.retire()
        actions.update(initial)
        assertNotNull(actions.applyEdit(WorkspaceEdit.Remove(a)))
        actions.authenticationFailed()
        assertEquals(0, expired)
        assertTrue(calls.isEmpty())
    }

    @Test(timeout = 10_000) fun retiringDuringConfirmationNeverSelectsOrReplays(): Unit = runBlocking {
        val actions = actions { """{"workspace":{"workspaceId":"new","path":"/project"}}""" }
        val add = async(start = CoroutineStart.UNDISPATCHED) { actions.applyEdit(WorkspaceEdit.Add("/project")) }
        assertFalse(add.isCompleted)
        actions.retire()
        actions.update(initial.copy(workspaces = listOf(Workspace("new", "/project", "New", emptyList()))))
        add.join()
        assertTrue(selected.isEmpty())
        assertEquals(1, calls.size)
    }

    @Test(timeout = 10_000) fun unconfirmedRepliesAndTypedRefusalsStayDistinct(): Unit = runBlocking {
        val actions = actions(timeoutMs = 50L) {
            when (calls.size) {
                1 -> """{"pinnedSessionIds":["s"]}"""
                2 -> throw DshRemoteException("workspace/name-conflict", "private details")
                3 -> throw DshHttpException(403, "private details")
                else -> error("unexpected replay")
            }
        }
        assertEquals(strings.hostCardUnconfirmed, actions.pin("s", true, strings))
        assertEquals(1, refreshNeeded)
        assertEquals(strings.remoteWorkspaceErrNameConflict, actions.applyEdit(WorkspaceEdit.Rename(a, "Beta")))
        assertEquals(strings.stateEngineAuthFailed, actions.applyEdit(WorkspaceEdit.Remove(a)))
        assertEquals(1, expired)
        assertEquals(3, calls.size)
    }
}

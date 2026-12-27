package io.github.kouzakiumi.dsh_pocket.shell

import io.github.kouzakiumi.dsh_pocket.core.platform.storage.WorkspacePrefs
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionSummary
import io.github.kouzakiumi.dsh_pocket.core.protocol.WorkspaceSnapshot
import java.time.Instant
import org.junit.Assert.*
import org.junit.Test

class ChatViewStateTest {
    private val writes = mutableListOf<WorkspacePrefs>()
    private val selections = mutableListOf<Pair<String?, String?>>()
    private val main = SessionSummary("main", Instant.EPOCH, running = false, blank = false, agentAvailable = true)
    private val live = WorkspaceSnapshot(emptyList(), emptyList(), emptySet())

    private fun view(saved: WorkspacePrefs = WorkspacePrefs(), sessionId: String? = "main") =
        ChatViewState(saved, sessionId, { writes.add(it) }, { old, next -> selections.add(old to next) })

    @Test fun blankRecoveryNeedsTheSameFirstPromptAndNeverResurrectsAChildOrArchive() {
        val fresh = main.copy(blank = true)
        assertNull(view().takeRestore(listOf(fresh), live) { it == "other" })
        assertEquals("main", view().takeRestore(listOf(fresh), live) { it == "main" })
        assertNull(view().takeRestore(listOf(fresh), live.copy(archivedIds = setOf("main"))) { true })
        assertNull(view().takeRestore(listOf(fresh.copy(origin = "subagent")), live) { true })
        assertNull(view().takeRestore(listOf(fresh, fresh), live) { true })
    }

    @Test fun detailChoicesFollowChatSelectionOnlyInsideThisLogin() {
        val view = view()
        view.overviewPlugins = true
        view.lastDetailTab = DetailTab.Changes
        view.select("next")
        assertTrue(view.overviewPlugins)
        assertEquals(DetailTab.Changes, view.lastDetailTab)
        assertTrue(writes.isEmpty())
        view.signOut()
        assertFalse(view.overviewPlugins)
        assertEquals(DetailTab.Trajectory, view.lastDetailTab)
    }

    @Test fun waitForBothLiveResultsAndRestoreOnceWithoutRewritingTheSelection() {
        val view = view(WorkspacePrefs(selected = "other"))
        assertNull(view.takeRestore(null, live))
        assertNull(view.takeRestore(listOf(main), null))
        assertEquals("main", view.takeRestore(listOf(main), live))
        assertNull(view.takeRestore(listOf(main), live))
        assertTrue(selections.isEmpty())
        view.signOut()
        assertEquals(listOf("main" to null), selections)
    }

    @Test fun aMissingBlankAmbiguousArchivedOrChildRowIsNeverResurrected() {
        for ((rows, registry) in listOf(
            emptyList<SessionSummary>() to live,
            listOf(main.copy(blank = true)) to live,
            listOf(main.copy(origin = "subagent")) to live,
            listOf(main, main) to live,
            listOf(main) to live.copy(archivedIds = setOf("main")),
        )) {
            val state = view()
            selections.clear()
            assertNull(state.takeRestore(rows, registry))
            assertNull(state.takeRestore(listOf(main), live))
            assertEquals(listOf("main" to null), selections)
        }
    }

    @Test fun userChoicesWinOverADelayedRegistryEvenAfterSwitchingBack() {
        val view = view()
        assertNull(view.takeRestore(listOf(main), null))
        view.select("two")
        view.select("main")
        assertNull(view.takeRestore(listOf(main), live))
        view.select(null)
        assertNull(view.takeRestore(listOf(main), live))
        assertEquals(listOf("main" to "two", "two" to "main", "main" to null), selections)
    }

    @Test fun explicitlyChoosingAllChatsCancelsTheOldFilterAndPendingRestore() {
        val view = view(WorkspacePrefs(selected = "a"))
        view.filter(null)
        assertNull(view.takeRestore(listOf(main), live))
        assertNull(view.prefs.selected)
        assertEquals(listOf(WorkspacePrefs()), writes)
    }

    @Test fun localEditsPreserveUnrelatedGroupsAndRememberThePickedParent() {
        val view = view(WorkspacePrefs(
            selected = "gone", pinned = listOf("gone", "c", "a"),
            groups = mapOf("gone" to "Old", "b" to "Former", "c" to "Other"),
            recent = listOf("/first", "/home/user", "/second", "/third"),
        ))
        view.pin("a", false)
        view.group("b", " Work ")
        view.forget("gone")
        view.added("b", "/home/user/project")
        assertEquals(
            WorkspacePrefs("b", listOf("c"), mapOf("b" to "Work", "c" to "Other"),
                listOf("/home/user", "/first", "/second", "/third")),
            writes.last(),
        )
        assertNull(view.takeRestore(listOf(main), live))
        view.forget("b")
        assertNull(view.prefs.selected)
        assertEquals(mapOf("c" to "Other"), view.prefs.groups)
    }

    @Test fun parentFoldersRespectTheHostRootAndSeparator() {
        assertNull(parentFolder("/"))
        assertNull(parentFolder("relative"))
        assertEquals("/", parentFolder("/project/"))
        assertEquals("/a b", parentFolder("/a b/project"))
        assertNull(parentFolder("C:\\"))
        assertEquals("D:\\", parentFolder("D:\\source"))
        assertEquals("D:/work", parentFolder("D:/work/project/"))
    }

    @Test fun disconnectingWithoutAnOwnedSelectionPreservesOtherHosts() {
        view(sessionId = null).signOut()
        assertTrue(selections.isEmpty())
    }

    @Test fun signOutRetiresBindingsWithoutResettingTheirCounter() {
        val bindings = SessionBindings()
        val host = Any()
        val before = bindings.of(host, "id=test")
        bindings.clear()
        assertTrue(bindings.of(host, "id=test") > before)
    }
}

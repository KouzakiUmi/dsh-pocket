package io.github.kouzakiumi.dsh_pocket.shell

import io.github.kouzakiumi.dsh_pocket.core.platform.storage.WorkspacePrefs
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionSummary
import io.github.kouzakiumi.dsh_pocket.core.protocol.WorkspaceSnapshot
import io.github.kouzakiumi.dsh_pocket.settings.WebLaunch
import java.time.Instant
import org.junit.Assert.*
import org.junit.Test

class WebHomeTransferTest {
    private val main = SessionSummary("main", Instant.EPOCH, running = false, blank = false, agentAvailable = true)
    private val second = main.copy(sessionId = "other")
    private val rows = listOf(main, second)
    private val registry = WorkspaceSnapshot(emptyList(), emptyList(), emptySet())
    private val writes = mutableListOf<String?>()
    private val state = ChatViewState(WorkspacePrefs(), "main", {}, { _, next -> writes += next })

    @Test fun switchRetiresExactlyOneReaderBeforeShowingTheWebPageAndReentersOnce() {
        val home = WebHomeTransfer()
        var retirements = 0
        var resumes = 0
        fun start(web: Boolean) = home.start(web, "main", {
            assertNull(home.visit)
            retirements++
        }, {
            resumes++
            state.resumeFromWeb()
        })
        start(false)
        assertEquals("main", state.takeRestore(rows, registry))
        home.pause()
        start(true)
        val page = requireNotNull(home.visit)
        assertEquals("main", page.session)
        assertFalse(home.report(page, "other", state, rows, registry))
        assertSame(page, home.visit)
        home.pause()
        assertFalse(home.report(page, null, state, rows, registry))
        start(true)
        home.resolve(state, rows, registry)
        assertSame(page, home.visit)
        assertEquals("other", page.session)
        start(false)
        start(false)
        assertEquals(1, retirements)
        assertEquals(1, resumes)
        assertNull(home.visit)
        assertFalse(home.report(page, "main", state, rows, registry))
        assertEquals("other", state.takeRestore(rows, registry))
        assertNull(state.takeRestore(rows, registry))
        assertEquals(listOf("other"), writes)
    }

    @Test fun workspaceDraftRetiresWebAndKeepsItsFilterUntilTheUserReturnsToWeb() {
        val home = WebHomeTransfer()
        home.start(true, null, {}, {})
        home.resolve(state, rows, registry)
        val previous = requireNotNull(home.visit)
        home.report(previous, "other", state, rows, null)
        state.filter("target")
        home.workspaceDraft(state)
        assertTrue(home.workspaceInNative)
        assertFalse(home.web)
        assertNull(home.visit)
        assertFalse(home.report(previous, "other", state, rows, registry))
        home.start(false, null, { fail() }, { fail() })
        assertNull(state.takeRestore(rows, registry))
        assertEquals("target", state.prefs.selected)
        assertEquals(listOf<String?>(null), writes)
        home.resumeWebChoice()
        assertFalse(home.workspaceInNative)
        home.start(true, "created-in-target", {}, { fail() })
        assertEquals("created-in-target", home.visit?.session)
        assertFalse(home.report(previous, "main", state, rows, registry))
    }

    @Test fun workspaceDraftDoesNotDependOnAnExistingPageOrChangeNativeOnlyNavigation() {
        val native = WebHomeTransfer()
        native.start(false, null, {}, {})
        native.workspaceDraft(state)
        assertFalse(native.workspaceInNative)
        val home = WebHomeTransfer()
        home.start(true, null, {}, {})
        assertNull(home.visit)
        home.workspaceDraft(state)
        assertTrue(home.workspaceInNative)
        assertNull(home.visit)
        assertFalse(home.web)
    }

    @Test fun coldWebLaunchWaitsForTheHostAndDoesNotClickNewChat() {
        val home = WebHomeTransfer()
        home.start(true, null, {}, {})
        assertNull(home.visit)
        home.resolve(state, rows, registry)
        assertEquals("main", home.visit?.session)
        assertFalse(requireNotNull(home.visit).newChat)
        assertTrue(writes.isEmpty())
        home.start(false, null, {}, state::resumeFromWeb)
        state.select(null)
        home.start(true, null, {}, {})
        assertTrue(requireNotNull(home.visit).newChat)
        assertNull(home.visit?.session)
    }

    @Test fun webTargetsSurviveASettingsDetourButCannotCrossVisitsOrConsumeANewerRequest() {
        val home = WebHomeTransfer()
        home.start(true, null, {}, {})
        home.resolve(state, rows, registry)
        val page = requireNotNull(home.visit)
        home.pause()
        val first = WebLaunch.home()
        val second = WebLaunch.home()
        page.request(first)
        home.start(true, null, {}, {})
        assertSame(page, home.visit)
        assertSame(first, page.launch)
        page.request(second)
        page.delivered(first)
        assertSame(second, page.launch)
        page.delivered(second)
        assertNull(page.launch)
        page.request(first)
        home.navigate("other")
        assertNull(requireNotNull(home.visit).launch)
        assertEquals("other", home.visit?.session)
        val next = requireNotNull(home.visit)
        next.request(second)
        home.start(false, null, {}, {})
        home.start(true, null, {}, {})
        assertNotSame(next, home.visit)
        assertNull(requireNotNull(home.visit).launch)
        assertTrue(writes.isEmpty())
    }

    @Test fun pageReportsCannotRouteToForeignArchivedChildOrUnverifiedIds() {
        val home = WebHomeTransfer()
        home.start(true, null, {}, {})
        home.resolve(state, rows, registry)
        val old = requireNotNull(home.visit)
        for (suspect in listOf(second.copy(origin = "subagent"), second.copy(blank = true), second)) {
            val data = listOf(main, suspect)
            val folders = if (suspect === second) registry.copy(archivedIds = setOf("other")) else registry
            home.report(old, "other", state, data, folders)
            home.resolve(state, data, folders)
            assertEquals("main", old.session)
        }
        home.navigate("other")
        assertFalse(home.report(old, "main", state, rows, registry))
        assertFalse(home.report(requireNotNull(home.visit), "\n", state, rows, registry))
        assertTrue(writes.isEmpty())
        val newHost = WebHomeTransfer()
        newHost.start(true, null, {}, {})
        newHost.resolve(state, rows, registry)
        assertFalse(newHost.report(requireNotNull(home.visit), "other", state, rows, registry))
        assertTrue(writes.isEmpty())
    }

    @Test fun anUnseenWebChatOnlyBecomesRestorableAfterDirectoryVerification() {
        val home = WebHomeTransfer()
        home.start(true, null, {}, {})
        home.resolve(state, listOf(main), registry)
        val page = requireNotNull(home.visit)
        assertTrue(home.report(page, "other", state, listOf(main), registry))
        assertFalse(home.report(page, "other", state, listOf(main), registry))
        assertTrue(writes.isEmpty())
        home.resolve(state, rows, registry)
        assertEquals(listOf("other"), writes)
        assertEquals("other", page.session)
    }
}

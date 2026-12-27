package io.github.kouzakiumi.dsh_pocket.chat

import io.github.kouzakiumi.dsh_pocket.core.protocol.ModelCatalog
import io.github.kouzakiumi.dsh_pocket.core.protocol.ModelInfo
import io.github.kouzakiumi.dsh_pocket.core.protocol.ModelSelectionResult
import io.github.kouzakiumi.dsh_pocket.core.protocol.ProviderGroup
import io.github.kouzakiumi.dsh_pocket.nativeclient.ModelSelection
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import org.junit.Assert.*
import org.junit.Test

class ChatModelCatalogTest {
    private val choice = ModelSelection("p", "one")
    private fun rows(name: String) = ModelCatalog(choice, listOf("p"),
        listOf(ProviderGroup("p", "Provider", listOf(ModelInfo("p", "one", name)))), emptyList())

    private class Session(override val sessionId: String) : ChatModelGateway {
        var writes = 0
        var reads = 0
        override suspend fun listModels(): ModelCatalog = error("Unexpected second catalog request")
        override suspend fun readModelSelection(): ModelSelection {
            reads++
            return ModelSelection("p", sessionId)
        }
        override suspend fun setModelResult(provider: String, model: String, reasoningEffort: String?): ModelSelectionResult {
            writes++
            return ModelSelectionResult(ModelSelection(provider, model, reasoningEffort))
        }
    }

    @Test(timeout = 10_000) fun delayedHeaderRequestSurvivesSheetDismissalAndKeepsSeparateProjections() = runBlocking {
        val first = CompletableDeferred<ModelCatalog>()
        var calls = 0
        val catalogs = ChatModelCatalog(this) { calls++; first.await() }
        catalogs.start()
        val old = Session("old")
        val opened = ChatModelSheetController(old, this, catalogs)
        opened.load()
        catalogs.hostChanged(1)
        yield()
        opened.cancel()
        val next = Session("new")
        val sheet = ChatModelSheetController(next, this, catalogs)
        sheet.load()
        first.complete(rows("First"))
        val state = sheet.state.first { it.phase is ChatModelPhase.Ready }
        val ready = state.phase as ChatModelPhase.Ready
        assertEquals(1, calls)
        assertSame(catalogs.state.value.catalog, ready.catalog)
        assertEquals("new", ready.currentSelection?.model)
        assertEquals(0, old.reads)
        assertEquals(1, next.reads)
        sheet.cancel()
    }

    @Test(timeout = 10_000) fun reconnectAndSettingsRefreshDisableOldRowsUntilTheLatestReply() = runBlocking {
        val stale = CompletableDeferred<ModelCatalog>()
        val latest = CompletableDeferred<ModelCatalog>()
        var calls = 0
        val catalogs = ChatModelCatalog(this) {
            when (++calls) {
                1 -> rows("Original")
                2 -> withContext(NonCancellable) { stale.await() }
                else -> latest.await()
            }
        }
        val session = Session("one")
        val sheet = ChatModelSheetController(session, this, catalogs)
        sheet.load()
        sheet.state.first { it.phase is ChatModelPhase.Ready }
        sheet.updateQuery("word")
        val original = catalogs.state.value
        catalogs.hostChanged(2)
        yield()
        assertFalse(catalogs.accepts(original))
        assertSame(original.catalog, catalogs.state.value.catalog)
        sheet.select(choice) { fail() }
        catalogs.hostChanged(3)
        latest.complete(rows("Current"))
        sheet.state.first { (it.phase as? ChatModelPhase.Ready)?.catalog == rows("Current") }
        stale.complete(rows("Stale"))
        yield()
        assertEquals(rows("Current"), catalogs.state.value.catalog)
        assertEquals("word", sheet.state.value.query)
        assertEquals(0, session.writes)
        assertEquals(1, session.reads)
        assertEquals(3, calls)
        sheet.cancel()
    }

    @Test(timeout = 10_000) fun aFailureStaysManualAndRetryAlsoRepairsTheHeader() = runBlocking {
        var calls = 0
        val catalogs = ChatModelCatalog(this) { if (++calls == 1) error("transport detail") else rows("OK") }
        val sheet = ChatModelSheetController(Session("one"), this, catalogs)
        sheet.load()
        sheet.state.first { it.phase is ChatModelPhase.Error }
        catalogs.start()
        assertEquals(1, calls)
        sheet.load()
        sheet.state.first { it.phase is ChatModelPhase.Ready }
        assertEquals(rows("OK"), catalogs.state.value.catalog)
        assertEquals(2, calls)
        sheet.cancel()
    }

    @Test(timeout = 10_000) fun replacementLoginRejectsLateResultsEvenWithTheSameModelId() = runBlocking {
        var owns = true
        val late = CompletableDeferred<ModelCatalog>()
        val old = ChatModelCatalog(this, { owns }) { late.await() }
        old.start()
        yield()
        owns = false
        val current = ChatModelCatalog(this) { rows("New host") }
        current.start()
        late.complete(rows("Old host"))
        current.state.first { !it.loading }
        assertNull(old.state.value.catalog)
        assertEquals(rows("New host"), current.state.value.catalog)
        val snapshot = current.state.value
        current.retire()
        assertFalse(current.accepts(snapshot))
        assertNull(current.state.value.catalog)
    }
}

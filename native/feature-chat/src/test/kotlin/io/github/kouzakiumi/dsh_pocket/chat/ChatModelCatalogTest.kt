package io.github.kouzakiumi.dsh_pocket.chat

import io.github.kouzakiumi.dsh_pocket.core.protocol.DshHttpException
import io.github.kouzakiumi.dsh_pocket.core.protocol.ModelCatalog
import io.github.kouzakiumi.dsh_pocket.core.protocol.ModelInfo
import io.github.kouzakiumi.dsh_pocket.core.protocol.ModelProviderFailure
import io.github.kouzakiumi.dsh_pocket.core.protocol.ModelSelectionResult
import io.github.kouzakiumi.dsh_pocket.core.protocol.ProviderGroup
import io.github.kouzakiumi.dsh_pocket.core.protocol.ReasoningEffort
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
    @Test fun sharedCatalogReportsARecoveryHintAndClearsItOnExplicitRetry() = runBlocking {
        var calls = 0
        val catalog = ChatModelCatalog(this) {
            if (++calls == 1) throw DshHttpException(503, "HTTP 503 from models/catalog")
            rows("Healthy")
        }
        catalog.start()
        assertEquals(ModelRequestFailure.Unavailable, catalog.state.first { !it.loading }.failure)
        assertEquals(1, calls)
        catalog.retry()
        val recovered = catalog.state.first { !it.loading }
        assertNull(recovered.failure)
        assertEquals("Healthy", recovered.catalog?.models?.single()?.name)
        assertEquals(2, calls)
        assertEquals(ModelRequestFailure.SignIn, modelRequestFailure(DshHttpException(401, "login")))
        assertEquals(ModelRequestFailure.Refused, modelRequestFailure(DshHttpException(403, "guard")))
        assertNull(modelRequestFailure(IllegalArgumentException("unexpected response")))
    }

    private val choice = ModelSelection("p", "one")
    private fun rows(name: String) = ModelCatalog(choice, listOf("p"),
        listOf(ProviderGroup("p", "Provider", listOf(ModelInfo("p", "one", name)))), emptyList())

    private class Session(override val sessionId: String, val beforeWrite: suspend () -> Unit = {}) : ChatModelGateway {
        var writes = 0
        var reads = 0
        override suspend fun listModels(): ModelCatalog = error("Unexpected second catalog request")
        override suspend fun readModelSelection(): ModelSelection {
            reads++
            return ModelSelection("p", sessionId)
        }
        override suspend fun setModelResult(provider: String, model: String, reasoningEffort: String?): ModelSelectionResult {
            writes++
            beforeWrite()
            return ModelSelectionResult(ModelSelection(provider, model, reasoningEffort))
        }
    }

    @Test(timeout = 10_000) fun emptyAndPartialRetriesJoinOneReadWithoutWritingOrDroppingSearch() = runBlocking {
        val empty = rows("Empty").copy(groups = emptyList(), routableProviders = emptyList())
        val partial = rows("Available").copy(failures = listOf(ModelProviderFailure("slow", "Slow", "timeout")))
        val all = rows("All")
        val reply = CompletableDeferred<ModelCatalog>()
        var reads = 0
        val catalogs = ChatModelCatalog(this) {
            when (++reads) {
                1 -> empty
                2 -> partial
                else -> reply.await()
            }
        }
        val session = Session("one")
        val sheet = ChatModelSheetController(session, this, catalogs)
        try {
            sheet.load()
            sheet.state.first { (it.phase as? ChatModelPhase.Ready)?.catalog == empty }
            assertEquals(0, session.reads)
            sheet.load()
            sheet.state.first { (it.phase as? ChatModelPhase.Ready)?.catalog == partial }
            assertEquals(1, session.reads)
            sheet.updateQuery("one")
            sheet.load()
            yield()
            sheet.load()
            sheet.select(choice) { fail() }
            yield()
            assertEquals(3, reads)
            assertEquals(partial, catalogs.state.value.catalog)
            reply.complete(all)
            sheet.state.first { (it.phase as? ChatModelPhase.Ready)?.catalog == all }
            assertEquals("one", sheet.state.value.query)
            assertEquals(0, session.writes)
            assertEquals(all, catalogs.state.value.catalog)
        } finally {
            sheet.cancel()
        }
    }

    @Test(timeout = 10_000) fun firstReadyNeverReplaysAFailedReadRegardlessOfTiming() = runBlocking {
        for (readyBeforeFailure in listOf(false, true)) {
            var calls = 0
            val release = CompletableDeferred<Unit>()
            val catalogs = ChatModelCatalog(this) {
                if (++calls == 1) {
                    release.await()
                    error("Catalog refused or transport retry already exhausted")
                }
                rows("Manual reload")
            }
            catalogs.start()
            yield()
            if (readyBeforeFailure) catalogs.hostChanged(1)
            release.complete(Unit)
            val failure = catalogs.state.first { !it.loading }
            if (!readyBeforeFailure) catalogs.hostChanged(1)
            catalogs.start()
            yield()
            assertEquals(1, calls)
            assertSame(failure, catalogs.state.value)
            assertNull(failure.catalog)
            catalogs.refresh()
            assertEquals(rows("Manual reload"), catalogs.state.first { !it.loading }.catalog)
            assertEquals(2, calls)
        }
    }

    @Test(timeout = 10_000) fun changedCatalogRetiresRetriesAndValidatesCurrentRoutesAndEfforts() = runBlocking {
        val before = choice.copy(reasoningEffort = "high")
        val after = choice.copy(reasoningEffort = "custom")
        fun level(id: String): ModelCatalog {
            val model = ModelInfo("p", "one", id, efforts = listOf(ReasoningEffort(id, id)))
            return rows(id).copy(groups = listOf(ProviderGroup("p", "Provider", listOf(model))))
        }
        var data = level("high")
        val catalogs = ChatModelCatalog(this) { data }
        val session = Session("one") { error("Write refused") }
        val sheet = ChatModelSheetController(session, this, catalogs)
        sheet.load()
        sheet.state.first { it.phase is ChatModelPhase.Ready }
        sheet.select(before) { fail() }
        sheet.state.first { (it.pendingRetry as? ChatModelStep.Write)?.selection == before }
        sheet.retrySelection { fail() }
        sheet.state.first { (it.pendingRetry as? ChatModelStep.Write)?.selection == before }
        assertEquals(2, session.writes)
        data = level("custom")
        catalogs.hostChanged(2)
        sheet.state.first { (it.phase as? ChatModelPhase.Ready)?.catalog == data }
        assertNull(sheet.state.value.pendingRetry)
        sheet.retrySelection { fail() }
        sheet.select(before) { fail() }
        sheet.select(after.copy(provider = "old")) { fail() }
        sheet.select(after.copy(model = "gone")) { fail() }
        yield()
        assertEquals(2, session.writes)
        sheet.select(after) { fail() }
        sheet.state.first { (it.pendingRetry as? ChatModelStep.Write)?.selection == after }
        assertEquals(3, session.writes)
        // Same IDs and levels, different account generation. The user must choose again.
        catalogs.hostChanged(3)
        sheet.state.first { it.pendingRetry == null }
        sheet.retrySelection { fail() }
        yield()
        assertEquals(3, session.writes)
        sheet.cancel()
    }

    @Test(timeout = 10_000) fun aQueuedSelectionIsDroppedIfTheCatalogChangesBeforeDispatch() = runBlocking {
        var calls = 0
        val catalogs = ChatModelCatalog(this) { rows((++calls).toString()) }
        val session = Session("one")
        val sheet = ChatModelSheetController(session, this, catalogs)
        sheet.load()
        sheet.state.first { it.phase is ChatModelPhase.Ready }
        sheet.select(choice) { fail() }
        catalogs.hostChanged(2)
        sheet.state.first { (it.phase as? ChatModelPhase.Ready)?.catalog == rows("2") }
        assertNull(sheet.state.value.selecting)
        assertEquals(0, session.writes)
        sheet.cancel()
    }

    @Test(timeout = 10_000) fun aLateWriteFailureDoesNotRestoreARetryOnAnotherCatalog() = runBlocking {
        val release = CompletableDeferred<Unit>()
        var calls = 0
        val catalogs = ChatModelCatalog(this) { rows((++calls).toString()) }
        val session = Session("one") { release.await(); error("Late refusal") }
        val sheet = ChatModelSheetController(session, this, catalogs)
        sheet.load()
        sheet.state.first { it.phase is ChatModelPhase.Ready }
        sheet.select(choice) { fail() }
        yield()
        assertEquals(1, session.writes)
        catalogs.hostChanged(2)
        sheet.state.first { (it.phase as? ChatModelPhase.Ready)?.catalog == rows("2") }
        release.complete(Unit)
        val failed = sheet.state.first { it.actionError != null }
        assertNull(failed.pendingRetry)
        sheet.retrySelection { fail() }
        yield()
        assertEquals(1, session.writes)
        sheet.cancel()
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

    @Test(timeout = 10_000) fun reopeningDuringRefreshKeepsRowsUntilDeniedWithoutAllowingAStaleWrite() = runBlocking {
        val slow = CompletableDeferred<Unit>()
        var calls = 0
        val catalogs = ChatModelCatalog(this) {
            when (++calls) {
                1 -> rows("Known")
                2 -> { slow.await(); throw DshHttpException(503, "temporary") }
                else -> throw DshHttpException(403, "access revoked")
            }
        }
        catalogs.start()
        val known = catalogs.state.first { !it.loading }
        catalogs.refresh()
        val session = Session("one")
        val opened = ChatModelSheetController(session, this, catalogs, initialSelection = choice)
        try {
            opened.load()
            val cached = opened.state.first { it.phase is ChatModelPhase.Ready }.phase as ChatModelPhase.Ready
            assertSame(known.catalog, cached.catalog)
            assertEquals(choice, cached.currentSelection)
            opened.updateQuery("known")
            opened.select(choice) { fail() }
            slow.complete(Unit)
            val offline = catalogs.state.first { !it.loading }
            assertEquals(ModelRequestFailure.Unavailable, offline.failure)
            assertSame(known.catalog, offline.catalog)
            assertFalse(catalogs.accepts(offline))
            opened.select(choice) { fail() }
            opened.load()
            opened.state.first { it.phase is ChatModelPhase.Error }
            assertNull(catalogs.state.value.catalog)
            assertEquals(ModelRequestFailure.Refused, catalogs.state.value.failure)
            assertEquals(3, calls)
            assertEquals(0, session.writes)
            assertEquals(0, session.reads)
        } finally {
            slow.complete(Unit)
            opened.cancel()
        }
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

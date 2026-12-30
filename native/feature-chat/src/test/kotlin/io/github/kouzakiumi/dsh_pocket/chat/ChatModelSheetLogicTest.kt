package io.github.kouzakiumi.dsh_pocket.chat

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10nLocale
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRemoteException
import io.github.kouzakiumi.dsh_pocket.core.protocol.ModelCatalog
import io.github.kouzakiumi.dsh_pocket.core.protocol.ModelDefaultSave
import io.github.kouzakiumi.dsh_pocket.core.protocol.ModelDefaultSaveStatus
import io.github.kouzakiumi.dsh_pocket.core.protocol.ModelInfo
import io.github.kouzakiumi.dsh_pocket.core.protocol.ModelProviderFailure
import io.github.kouzakiumi.dsh_pocket.core.protocol.ModelSelectionResult
import io.github.kouzakiumi.dsh_pocket.core.protocol.ProviderGroup
import io.github.kouzakiumi.dsh_pocket.core.protocol.ReasoningEffort
import io.github.kouzakiumi.dsh_pocket.core.protocol.RetiredSessionOperation
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionModelSnapshot
import io.github.kouzakiumi.dsh_pocket.nativeclient.ModelSelection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatModelSheetLogicTest {
    @Test fun headerDropsOnlyTheRepeatedVendorAndDeepSeekPrefix() {
        assertEquals("V4 Pro", shortModelName("DeepSeek-V4-Pro"))
        assertEquals("V4.1 Flash", shortModelName("deepseek/deepseek-v4.1-flash"))
        assertEquals("A/shared", shortModelName("a/shared"))
        assertEquals("B/shared", shortModelName("b/shared"))
        assertEquals("DeepSeek", shortModelName("DeepSeek"))
    }

    private val flash = ModelInfo(
        provider = "deepseek-official",
        id = "deepseek-flash",
        name = "DeepSeek Flash",
        description = "Fast coding model",
        efforts = listOf(
            ReasoningEffort("off", "Off"),
            ReasoningEffort("medium", "Medium"),
            ReasoningEffort("high", "High"),
        ),
        defaultEffort = "medium",
    )
    private val pro = ModelInfo(
        provider = "openai-compat",
        id = "gpt-5-mini",
        name = "GPT-5 Mini",
        description = "Compact reasoning",
    )
    private val sampleCatalog = ModelCatalog(
        defaultSelection = ModelSelection("deepseek-official", "deepseek-flash", "medium"),
        routableProviders = listOf("deepseek-official", "openai-compat"),
        groups = listOf(
            ProviderGroup("deepseek-official", "DeepSeek", listOf(flash)),
            ProviderGroup("openai-compat", "OpenAI Compatible", listOf(pro)),
        ),
        failures = listOf(ModelProviderFailure("pi-ai", "Pi AI", "missing key")),
    )

    private class FakeGateway(
        override val sessionId: String = "s1",
        var onListModels: suspend () -> ModelCatalog = { error("unexpected listModels") },
        var onReadSelection: suspend () -> ModelSelection? = { null },
        var onSetModel: suspend (String, String, String?) -> ModelSelectionResult = { _, _, _ ->
            error("unexpected setModelResult")
        },
    ) : ChatModelGateway {
        override var liveModel: SessionModelSnapshot? = null
        var listCalls = 0
        var readCalls = 0
        val setCalls = mutableListOf<ModelSelection>()

        override suspend fun listModels(): ModelCatalog {
            listCalls += 1
            return onListModels()
        }

        override suspend fun readModelSelection(): ModelSelection? {
            readCalls += 1
            return onReadSelection()
        }

        override suspend fun setModelResult(
            provider: String,
            model: String,
            reasoningEffort: String?,
        ): ModelSelectionResult {
            setCalls.add(ModelSelection(provider, model, reasoningEffort))
            return onSetModel(provider, model, reasoningEffort)
        }
    }

    @Test(timeout = 10_000)
    fun failedProjectionKeepsTheSessionHintAndRetriesOnlyThatRead() = runBlocking {
        val hint = ModelSelection(pro.provider, pro.id)
        val updated = ModelSelection(flash.provider, flash.id, "high")
        val gate = CompletableDeferred<ModelSelection>()
        val gateway = FakeGateway(
            onListModels = { sampleCatalog.copy(failures = emptyList()) },
            onReadSelection = { error("sensitive diagnostic") },
        )
        val controller = ChatModelSheetController(gateway, this, initialSelection = hint)
        try {
            controller.load()
            val failed = controller.state.first {
                (it.phase as? ChatModelPhase.Ready)?.projection == ChatModelPhase.Projection.Failed
            }
            assertEquals(hint, (failed.phase as ChatModelPhase.Ready).currentSelection)
            assertNull(failed.actionError)
            gateway.onReadSelection = { gate.await() }
            controller.retryProjection()
            controller.retryProjection()
            assertEquals(hint, (controller.state.value.phase as ChatModelPhase.Ready).currentSelection)
            gate.complete(updated)
            controller.state.first { (it.phase as? ChatModelPhase.Ready)?.currentSelection == updated }
            assertEquals(1, gateway.listCalls)
            assertEquals(2, gateway.readCalls)
            assertTrue(gateway.setCalls.isEmpty())
        } finally {
            controller.cancel()
        }
    }

    @Test(timeout = 10_000)
    fun reopeningPublishesOnlyTheActualSelectionUsingTheExistingProjectionRead() = runBlocking {
        val hint = ModelSelection(pro.provider, pro.id)
        val actual = ModelSelection(flash.provider, flash.id, "high")
        for (result in listOf(null, hint, actual, actual.copy(model = " "))) {
            val gateway = FakeGateway(onListModels = { sampleCatalog }, onReadSelection = { result })
            val reads = mutableListOf<ChatModelReading>()
            val controller = ChatModelSheetController(gateway, this, initialSelection = hint,
                onAccepted = { error("no write") }, onReadSelection = { reads += it })
            controller.load()
            controller.state.first { (it.phase as? ChatModelPhase.Ready)?.projection == ChatModelPhase.Projection.Read }
            assertEquals(listOfNotNull(result?.takeIf { it.model.isNotBlank() }), reads.map { it.selection })
            assertEquals(1, gateway.readCalls)
            assertEquals(1, gateway.listCalls)
            assertTrue(gateway.setCalls.isEmpty())
            controller.cancel()
        }
    }

    @Test(timeout = 10_000)
    fun aFailedReadCanRecoverButANewerLiveEventOrRetiredLoginWins() = runBlocking {
        val old = ModelSelection(pro.provider, pro.id)
        val remote = ModelSelection(flash.provider, flash.id, "high")
        for (mode in listOf("retry", "live", "clear", "retire")) {
            var owns = true
            val before = SessionModelSnapshot(7, old)
            val gateway = FakeGateway(onReadSelection = { error("no projection") })
            gateway.liveModel = before
            val reads = mutableListOf<ChatModelReading>()
            val catalogs = ChatModelCatalog(this, { owns }) { sampleCatalog }
            val controller = ChatModelSheetController(gateway, this, catalogs, initialSelection = old,
                onReadSelection = { reads += it })
            val gate = CompletableDeferred<ModelSelection>()
            try {
                controller.load()
                controller.state.first { (it.phase as? ChatModelPhase.Ready)?.projection == ChatModelPhase.Projection.Failed }
                assertTrue(reads.isEmpty())
                gateway.onReadSelection = { gate.await() }
                controller.retryProjection()
                when (mode) {
                    "retire" -> owns = false
                    "live" -> gateway.liveModel = SessionModelSnapshot(8, remote)
                    "clear" -> gateway.liveModel = SessionModelSnapshot(8, null)
                }
                gate.complete(old)
                yield()
                if (mode == "retry") {
                    assertEquals(old, reads.single().selection)
                    assertTrue(before === reads.single().previous)
                } else assertTrue(reads.isEmpty())
                val shown = (controller.state.value.phase as ChatModelPhase.Ready).currentSelection
                if (mode == "live") assertEquals(remote, shown)
                if (mode == "clear") assertNull(shown)
                assertEquals(2, gateway.readCalls)
                assertTrue(gateway.setCalls.isEmpty())
            } finally {
                gate.complete(old)
                controller.cancel()
            }
        }
    }

    @Test(timeout = 10_000)
    fun liveModelAfterProjectionMovesTheCheckAndClearNeverRestoresTheCatalogDefault() = runBlocking {
        val selected = checkNotNull(sampleCatalog.defaultSelection)
        val other = ModelSelection(pro.provider, pro.id)
        val old = SessionModelSnapshot(1, other)
        val gateway = FakeGateway(onListModels = { sampleCatalog }, onReadSelection = { selected })
        gateway.liveModel = old
        val sheet = ChatModelSheetController(gateway, this, initialSelection = other)
        sheet.load()
        sheet.state.first { (it.phase as? ChatModelPhase.Ready)?.currentSelection == selected }
        fun phase() = sheet.state.value.phase as ChatModelPhase.Ready
        sheet.observeLiveModel(old)
        assertEquals(selected, phase().currentSelection)
        sheet.updateQuery("keep")
        val next = SessionModelSnapshot(2, other)
        gateway.liveModel = next
        sheet.observeLiveModel(next)
        assertEquals(other, phase().currentSelection)
        gateway.liveModel = SessionModelSnapshot(3, null)
        sheet.observeLiveModel(gateway.liveModel)
        sheet.observeLiveModel(next)
        assertTrue(phase().explicitlyCleared)
        assertNull(phase().currentSelection)
        assertEquals("keep", sheet.state.value.query)
        assertEquals(1, gateway.readCalls)
        assertTrue(gateway.setCalls.isEmpty())
        sheet.cancel()
    }

    @Test(timeout = 10_000)
    fun stalledProjectionDoesNotHideRowsOrUndoAConfirmedSelection() = runBlocking {
        for (shared in listOf(false, true)) {
            val gate = CompletableDeferred<ModelSelection?>()
            val target = ModelSelection(pro.provider, pro.id)
            var initial = true
            val gateway = FakeGateway(
                onListModels = { sampleCatalog },
                onReadSelection = {
                    if (initial) {
                        initial = false
                        withContext(NonCancellable) { gate.await() }
                    } else target
                },
                onSetModel = { _, _, _ -> ModelSelectionResult(target) },
            )
            val catalogs = if (shared) ChatModelCatalog(this, read = gateway::listModels) else null
            val controller = ChatModelSheetController(gateway, this, catalogs,
                onReadSelection = { error("stale initial read") })
            try {
                controller.load()
                val ready = controller.state.first { it.phase is ChatModelPhase.Ready }.phase as ChatModelPhase.Ready
                assertEquals(sampleCatalog, ready.catalog)
                assertNull(ready.currentSelection)
                assertEquals(1, gateway.readCalls)
                val confirmed = CompletableDeferred<ModelSelection>()
                controller.select(target) { confirmed.complete(it) }
                assertEquals(target, confirmed.await())
                gate.complete(sampleCatalog.defaultSelection)
                yield()
                assertEquals(target, (controller.state.value.phase as ChatModelPhase.Ready).currentSelection)
                assertEquals(1, gateway.listCalls)
                assertEquals(2, gateway.readCalls)
                assertEquals(listOf(target), gateway.setCalls)
            } finally {
                gate.complete(null)
                controller.cancel()
            }
        }
    }

    @Test
    fun onlyVisibleFieldsAreSearchedAndDuplicateLabelsRemainDistinct() {
        val group = sampleCatalog.groups.first()
        val duplicate = flash.copy(id = "alternate", description = "Long context")
        val shown = pickerGroups(listOf(group.copy(models = listOf(
            flash, flash.copy(name = "hidden duplicate ID"), duplicate, pro, flash.copy(id = " "),
        )), group.copy(id = "missing")))
        val index = PickerModelIndex(shown.single())
        assertEquals(listOf(flash, duplicate), index.visible(" flASH ").map { it.model })
        val match = index.visible("long context").single()
        assertEquals(duplicate, match.model)
        assertEquals("Long context · alternate", index.subtitle(match))
        assertTrue(index.visible("deepseek").isEmpty())
        assertTrue(index.visible("openai").isEmpty())
        assertTrue(index.visible("flash long").isEmpty())
        assertEquals(flash, index.visible("coding").single().model)
    }

    @Test fun receiptsAndControlsDistinguishTwinsWithoutLengtheningOrdinaryLabels() {
        val first = ModelInfo("fixture", "t1", "Twins")
        val second = first.copy(id = "t2", name = "DeepSeek-Twins")
        val twins = ProviderGroup("fixture", "Test One", listOf(first, second))
        assertEquals("Twins (t1)", modelSelectionLabel(twins, ModelSelection("fixture", "t1")))
        assertEquals("Twins (t2)", modelSelectionLabel(twins, ModelSelection("fixture", "t2")))
        val other = ProviderGroup("other", "Test One", listOf(ModelInfo("other", "t1", "Different")))
        val catalog = sampleCatalog.copy(groups = listOf(twins, other))
        val choice = ModelSelection("fixture", "t1")
        assertEquals("Test One (fixture) · Twins (t1)", modelRouteLabel(choice, catalog))
        assertEquals("Test One (other) · Different", modelRouteLabel(ModelSelection("other", "t1"), catalog))
        assertEquals("absent · t1", modelRouteLabel(ModelSelection("absent", "t1"), catalog))
        assertEquals("Pi AI · org/model", modelRouteLabel(ModelSelection("pi-ai", "org/model"), catalog))
        val partial = catalog.copy(failures = listOf(ModelProviderFailure("ssh", "Test One", "offline")))
        assertEquals("Test One (ssh) · t1", modelRouteLabel(ModelSelection("ssh", "t1"), partial))
        assertEquals("fixture · t1", modelRouteLabel(choice, null))
        assertEquals("fixture · vendor/v4-x", modelRouteLabel(ModelSelection("fixture", "vendor/v4-x"), null))
        assertEquals("Flash", modelSelectionLabel(sampleCatalog.groups.first(), ModelSelection(flash.provider, flash.id)))
        assertEquals("V4 Pro", modelSelectionLabel(twins, ModelSelection("other", "deepseek-v4-pro")))
    }

    @Test
    fun keepSupportedEffortAcrossProvidersAndPreferAThinkingLevelWhenDefaultIsAbsent() {
        val other = ModelSelection("other", "host", "high")
        assertEquals("high", defaultEffortForModel(flash, other))
        val noDefault = flash.copy(defaultEffort = null, efforts = flash.efforts.filter { it.id != "medium" })
        assertEquals("high", defaultEffortForModel(noDefault, null))
        assertEquals("off", defaultEffortForModel(noDefault.copy(efforts = noDefault.efforts.take(1)), null))
    }

    @Test
    fun defaultEffortAndEffortLabelsBehaveDeterministically() {
        assertNull(defaultEffortForModel(pro, null))
        assertEquals("medium", defaultEffortForModel(flash, null))
        assertEquals(
            "high",
            defaultEffortForModel(flash, ModelSelection("deepseek-official", "deepseek-flash", "high")),
        )
        assertEquals(
            "medium",
            defaultEffortForModel(flash, ModelSelection("deepseek-official", "deepseek-flash", "legacy")),
        )
        assertEquals(
            "medium",
            defaultEffortForModel(flash.copy(defaultEffort = null), null),
        )

        for (locale in L10nLocale.entries) {
            val strings = L10n.of(locale)
            for (id in listOf("off", "minimal", "low", "medium", "high", "xhigh", "max")) {
                assertTrue(resolveEffortLabel(ReasoningEffort(id, id), strings).isNotBlank())
            }
            assertEquals("Custom Level", resolveEffortLabel(ReasoningEffort("custom", "Custom Level"), strings))
        }
    }

    @Test
    fun verifyModelReadbackFailsClosedOnAnyMismatch() {
        val applied = ModelSelection("deepseek-official", "deepseek-flash", "high")
        assertEquals(
            ChatModelApplyOutcome.Confirmed(applied),
            verifyModelReadback(applied, null),
        )
        assertEquals(
            ChatModelApplyOutcome.Confirmed(applied),
            verifyModelReadback(applied, applied),
        )
        assertTrue(
            verifyModelReadback(applied, applied.copy(reasoningEffort = "low"))
                is ChatModelApplyOutcome.Mismatch,
        )
        assertTrue(
            verifyModelReadback(applied, applied.copy(model = "other"))
                is ChatModelApplyOutcome.Mismatch,
        )
        assertTrue(
            verifyModelReadback(applied, applied.copy(provider = "other"))
                is ChatModelApplyOutcome.Mismatch,
        )
    }

    @Test(timeout = 30_000)
    fun loadSelectAndReadbackConfirmNormalizedSelectionAndDefaultSaveWarning(): Unit = runBlocking {
        val supervisor = SupervisorJob(coroutineContext.job)
        val scope = CoroutineScope(coroutineContext + supervisor)
        try {
            val initial = ModelSelection("openai-compat", "gpt-5-mini")
            var serverSelection: ModelSelection? = initial
            val normalized = ModelSelection("deepseek-official", "deepseek-flash", "medium")
            val gateway = FakeGateway(
                onListModels = { sampleCatalog },
                onReadSelection = { serverSelection },
                onSetModel = { _, _, _ ->
                    serverSelection = normalized
                    ModelSelectionResult(
                        selected = normalized,
                        defaultSave = ModelDefaultSave(ModelDefaultSaveStatus.FAILED, "settings/save-failed"),
                    )
                },
            )
            val controller = ChatModelSheetController(gateway, scope)
            controller.load()
            yield()
            val ready = controller.state.value.phase as ChatModelPhase.Ready
            assertEquals(sampleCatalog, ready.catalog)
            assertEquals(initial, ready.currentSelection)

            val confirmed = mutableListOf<ModelSelection>()
            val requested = ModelSelection("deepseek-official", "deepseek-flash", "high")
            controller.select(requested) { confirmed.add(it) }
            yield()

            assertEquals(listOf(requested), gateway.setCalls)
            assertEquals(2, gateway.readCalls)
            assertEquals(listOf(normalized), confirmed)
            assertTrue(controller.state.value.defaultSaveFailed)
            assertNull(controller.state.value.selecting)
            assertNull(controller.state.value.actionError)
            assertEquals(normalized, (controller.state.value.phase as ChatModelPhase.Ready).currentSelection)
        } finally {
            supervisor.cancel()
        }
    }

    @Test(timeout = 30_000)
    fun loadFailureAndSelectFailureOrMismatchOfferExplicitRetryWithoutAutoRetry(): Unit = runBlocking {
        val supervisor = SupervisorJob(coroutineContext.job)
        val scope = CoroutineScope(coroutineContext + supervisor)
        try {
            var failLoad = true
            var failWrite = true
            var mismatchReadback = true
            val target = ModelSelection("deepseek-official", "deepseek-flash", "high")
            val other = ModelSelection("openai-compat", "gpt-5-mini")
            val gateway = FakeGateway(
                onListModels = {
                    if (failLoad) throw DshRemoteException("gateway/unavailable", "Host offline")
                    sampleCatalog
                },
                onReadSelection = {
                    if (mismatchReadback) other else target
                },
                onSetModel = { provider, model, effort ->
                    if (failWrite) throw DshRemoteException("session/model-unavailable", "Unavailable")
                    ModelSelectionResult(
                        selected = ModelSelection(provider, model, effort),
                        defaultSave = ModelDefaultSave(ModelDefaultSaveStatus.SAVED),
                    )
                },
            )
            val controller = ChatModelSheetController(gateway, scope)
            controller.load()
            yield()
            assertEquals(ModelRequestFailure.Unavailable, (controller.state.value.phase as ChatModelPhase.Error).failure)
            assertEquals(1, gateway.listCalls)

            // Retry load succeeds.
            failLoad = false
            controller.load()
            yield()
            assertTrue(controller.state.value.phase is ChatModelPhase.Ready)

            // Write failure: does not auto-retry and does not confirm.
            val confirmed = mutableListOf<ModelSelection>()
            controller.select(target) { confirmed.add(it) }
            yield()
            assertEquals(1, gateway.setCalls.size)
            assertEquals("", controller.state.value.actionError)
            assertEquals(ModelRequestFailure.Model, (controller.state.value.pendingRetry as ChatModelStep.Write).failure)
            assertEquals(target, (controller.state.value.pendingRetry as ChatModelStep.Write).selection)
            assertTrue(confirmed.isEmpty())

            // Explicit retry hits readback mismatch: still does not confirm.
            failWrite = false
            controller.retrySelection { confirmed.add(it) }
            yield()
            assertEquals(2, gateway.setCalls.size)
            assertNotNull(controller.state.value.actionError)
            assertEquals(target, (controller.state.value.pendingRetry as ChatModelStep.Confirm).selection)
            assertTrue(confirmed.isEmpty())
            assertEquals(other, (controller.state.value.phase as ChatModelPhase.Ready).currentSelection)

            // After an acknowledgement even an explicit mismatch can only be refreshed.
            mismatchReadback = false
            controller.retrySelection { confirmed.add(it) }
            yield()
            assertEquals(2, gateway.setCalls.size)
            assertEquals(3, gateway.readCalls)
            assertEquals(listOf(target), confirmed)
            assertNull(controller.state.value.actionError)
            assertNull(controller.state.value.pendingRetry)
            assertFalse(controller.state.value.defaultSaveFailed)
        } finally {
            supervisor.cancel()
        }
    }

    @Test(timeout = 30_000)
    fun readbackErrorAndDoubleTapAreSafelyGuarded(): Unit = runBlocking {
        val supervisor = SupervisorJob(coroutineContext.job)
        val scope = CoroutineScope(coroutineContext + supervisor)
        try {
            val writeGate = CompletableDeferred<ModelSelectionResult>()
            var failReadback = false
            val target = ModelSelection("deepseek-official", "deepseek-flash", "high")
            val gateway = FakeGateway(
                onListModels = { sampleCatalog },
                onReadSelection = {
                    if (failReadback) throw DshRemoteException("gateway/internal", "Readback down")
                    null
                },
                onSetModel = { _, _, _ -> writeGate.await() },
            )
            val controller = ChatModelSheetController(gateway, scope)
            controller.load()
            yield()

            val confirmed = mutableListOf<ModelSelection>()
            controller.select(target) { confirmed.add(it) }
            yield()
            // Second tap while write is in flight is ignored.
            controller.select(ModelSelection("openai-compat", "gpt-5-mini")) { confirmed.add(it) }
            yield()
            assertEquals(1, gateway.setCalls.size)

            failReadback = true
            writeGate.complete(ModelSelectionResult(selected = target, selectedReported = false))
            yield()
            assertTrue(confirmed.isEmpty())
            assertEquals("", controller.state.value.actionError)
            val pending = controller.state.value.pendingRetry as ChatModelStep.Confirm
            assertEquals(target, pending.selection)
            assertFalse(pending.acknowledged)
            controller.retrySelection { confirmed.add(it) }
            controller.retrySelection { error("double refresh") }
            yield()
            assertEquals(3, gateway.readCalls)
            assertEquals(listOf(target), gateway.setCalls)
            // Neither the request fallback nor an absent projection confirms a legacy write.
            failReadback = false
            controller.retrySelection { confirmed.add(it) }
            yield()
            assertTrue(confirmed.isEmpty())
            assertTrue(controller.state.value.pendingRetry is ChatModelStep.Confirm)
            gateway.onReadSelection = { target }
            controller.retrySelection { confirmed.add(it) }
            yield()
            assertEquals(5, gateway.readCalls)
            assertEquals(listOf(target), confirmed)
            assertEquals(listOf(target), gateway.setCalls)
        } finally {
            supervisor.cancel()
        }
    }

    @Test(timeout = 10_000)
    fun slowConfirmationKeepsTheReceiptAndItsLateResultCannotUndoANewChoice() = runBlocking {
        val requested = ModelSelection(flash.provider, flash.id, "high")
        val normalized = requested.copy(reasoningEffort = "medium")
        val other = ModelSelection(pro.provider, pro.id)
        val late = CompletableDeferred<ModelSelection>()
        val gateway = FakeGateway(
            onListModels = { sampleCatalog },
            onReadSelection = { other },
            onSetModel = { _, _, _ ->
                ModelSelectionResult(normalized, ModelDefaultSave(ModelDefaultSaveStatus.FAILED))
            },
        )
        var receipts = 0
        val controller = ChatModelSheetController(gateway, this, confirmationTimeoutMillis = 40L,
            onAccepted = { receipts++; if (receipts == 1) assertEquals(normalized, it.selection) })
        val confirmed = mutableListOf<ModelSelection>()
        try {
            controller.load()
            controller.state.first { it.phase is ChatModelPhase.Ready }
            gateway.onReadSelection = { withContext(NonCancellable) { late.await() } }
            controller.select(requested) { confirmed.add(it) }
            val waiting = controller.state.first { it.pendingRetry is ChatModelStep.Confirm }
            assertEquals(1, receipts)
            assertEquals(normalized, waiting.pendingRetry?.selection)
            assertTrue((waiting.pendingRetry as ChatModelStep.Confirm).acknowledged)
            assertTrue(waiting.defaultSaveFailed)
            assertNull(waiting.selecting)
            assertNull((waiting.phase as ChatModelPhase.Ready).currentSelection)
            assertTrue(confirmed.isEmpty())

            gateway.onReadSelection = { normalized }
            controller.retrySelection { confirmed.add(it) }
            controller.state.first { it.selecting == null }
            assertEquals(listOf(requested), gateway.setCalls)
            assertEquals(listOf(normalized), confirmed)
            assertEquals(1, receipts)
            assertTrue(controller.state.value.defaultSaveFailed)
            gateway.onSetModel = { _, _, _ -> ModelSelectionResult(other, ModelDefaultSave(ModelDefaultSaveStatus.SAVED)) }
            gateway.onReadSelection = { other }
            controller.select(other) { confirmed.add(it) }
            controller.state.first { it.selecting == null }
            late.complete(normalized)
            yield()
            assertEquals(listOf(requested, other), gateway.setCalls)
            assertEquals(listOf(normalized, other), confirmed)
            assertEquals(other, (controller.state.value.phase as ChatModelPhase.Ready).currentSelection)
            assertFalse(controller.state.value.defaultSaveFailed)
        } finally {
            late.complete(normalized)
            controller.cancel()
        }
    }

    @Test(timeout = 10_000)
    fun newerLiveChoiceOrClearWinsOverAnOlderConfirmationReply() = runBlocking {
        val old = ModelSelection(pro.provider, pro.id)
        val requested = ModelSelection(flash.provider, flash.id, "high")
        val remote = requested.copy(reasoningEffort = "medium")
        for (latest in listOf(remote, null, requested)) {
            val read = CompletableDeferred<ModelSelection>()
            val gateway = FakeGateway(
                onListModels = { sampleCatalog },
                onReadSelection = { old },
                onSetModel = { _, _, _ -> ModelSelectionResult(requested) },
            )
            gateway.liveModel = SessionModelSnapshot(7, old)
            var receipts = 0
            val controller = ChatModelSheetController(gateway, this, onAccepted = { receipts++ })
            controller.load()
            controller.state.first { it.phase is ChatModelPhase.Ready }
            gateway.onReadSelection = { read.await() }
            val confirmed = mutableListOf<ModelSelection>()
            controller.select(requested) { confirmed.add(it) }
            yield()
            assertEquals(1, receipts)
            assertEquals(2, gateway.readCalls)
            gateway.liveModel = SessionModelSnapshot(9, latest)
            read.complete(requested)
            val result = controller.state.first { it.selecting == null }
            val phase = result.phase as ChatModelPhase.Ready
            assertEquals(latest, phase.currentSelection)
            assertEquals(ChatModelPhase.Projection.Read, phase.projection)
            assertEquals(if (latest == requested) listOf(requested) else emptyList<ModelSelection>(), confirmed)
            assertEquals(latest != requested, result.pendingRetry is ChatModelStep.Confirm)
            assertEquals(listOf(requested), gateway.setCalls)
            controller.cancel()
        }
    }

    @Test(timeout = 10_000)
    fun noEarlyReceiptForLegacyRefusedOrRetiredWrites() = runBlocking {
        val target = ModelSelection(pro.provider, pro.id)
        val gateway = FakeGateway(
            onListModels = { sampleCatalog }, onReadSelection = { target },
            onSetModel = { _, _, _ -> ModelSelectionResult(target, selectedReported = false) },
        )
        val confirmed = mutableListOf<ModelSelection>()
        var receipts = 0
        val controller = ChatModelSheetController(gateway, this, onAccepted = { receipts++ })
        controller.load()
        controller.state.first { it.phase is ChatModelPhase.Ready }
        controller.select(target) { confirmed.add(it) }
        controller.state.first { it.selecting == null }
        assertEquals(listOf(target), confirmed)
        gateway.onSetModel = { _, _, _ -> error("rejected") }
        controller.select(target) { error("refused") }
        controller.state.first { it.pendingRetry is ChatModelStep.Write }
        val late = CompletableDeferred<ModelSelectionResult>()
        gateway.onSetModel = { _, _, _ -> withContext(NonCancellable) { late.await() } }
        controller.retrySelection { error("cancelled") }
        yield()
        controller.cancel()
        late.complete(ModelSelectionResult(target))
        yield()
        assertEquals(0, receipts)
        assertEquals(2, gateway.readCalls)
    }

    @Test(timeout = 10_000)
    fun anOldRefreshCannotWriteAfterAnExplicitChoiceDismissalOrFailedReload() = runBlocking {
        val first = ModelSelection(flash.provider, flash.id, "high")
        val next = ModelSelection(pro.provider, pro.id)
        val gateway = FakeGateway(
            onListModels = { sampleCatalog },
            onReadSelection = { next },
            onSetModel = { _, _, _ -> ModelSelectionResult(first) },
        )
        val controller = ChatModelSheetController(gateway, this)
        controller.load()
        controller.state.first { it.phase is ChatModelPhase.Ready }
        controller.select(first) { error("mismatch") }
        val refresh = controller.state.first { it.pendingRetry is ChatModelStep.Confirm }.pendingRetry
        gateway.onSetModel = { _, _, _ -> error("write refused") }
        controller.select(next) { error("refused") }
        val writeRetry = controller.state.first { it.pendingRetry is ChatModelStep.Write }.pendingRetry
        controller.retrySelection(refresh) { error("stale refresh") }
        yield()
        assertEquals(listOf(first, next), gateway.setCalls)
        controller.dismissActionError()
        controller.retrySelection(writeRetry) { error("dismissed") }
        yield()
        assertEquals(listOf(first, next), gateway.setCalls)
        controller.select(first) { error("refused") }
        controller.state.first { it.pendingRetry is ChatModelStep.Write }
        gateway.onListModels = { error("catalog failed") }
        controller.load()
        val failed = controller.state.first { it.phase is ChatModelPhase.Error }
        assertNull(failed.pendingRetry)
        controller.retrySelection { error("catalog unavailable") }
        yield()
        assertEquals(listOf(first, next, first), gateway.setCalls)
        controller.cancel()
    }

    @Test(timeout = 10_000)
    fun confirmationCanRecoverEvenWhenRefreshingTheCatalogFails() = runBlocking {
        val selected = ModelSelection(pro.provider, pro.id)
        val gateway = FakeGateway(
            onListModels = { sampleCatalog },
            onReadSelection = { sampleCatalog.defaultSelection },
            onSetModel = { _, _, _ -> ModelSelectionResult(selected, ModelDefaultSave(ModelDefaultSaveStatus.SAVED)) },
        )
        val controller = ChatModelSheetController(gateway, this)
        controller.load()
        controller.state.first { it.phase is ChatModelPhase.Ready }
        controller.select(selected) { error("mismatch") }
        controller.state.first { it.pendingRetry is ChatModelStep.Confirm }
        gateway.onListModels = { error("offline") }
        controller.load()
        val failed = controller.state.first { it.phase is ChatModelPhase.Error }
        assertTrue((failed.pendingRetry as ChatModelStep.Confirm).acknowledged)
        gateway.onReadSelection = { selected }
        val confirmed = CompletableDeferred<ModelSelection>()
        controller.retrySelection { confirmed.complete(it) }
        assertEquals(selected, confirmed.await())
        assertEquals(2, gateway.listCalls)
        assertEquals(3, gateway.readCalls)
        assertEquals(listOf(selected), gateway.setCalls)
        controller.cancel()
    }

    @Test(timeout = 10_000)
    fun defaultSaveRefreshRetainsJustTheReadAndLoginRetirementDropsLateReplies() = runBlocking {
        val selected = ModelSelection(flash.provider, flash.id, "high")
        var current = true
        var lists = 0
        val catalogs = ChatModelCatalog(this, { current }) { lists++; sampleCatalog }
        val gateway = FakeGateway(
            onReadSelection = { null },
            onSetModel = { _, _, _ ->
                // The default save can emit settings/document-updated before the RPC replies.
                catalogs.hostChanged(2)
                ModelSelectionResult(selected)
            },
        )
        val controller = ChatModelSheetController(gateway, this, catalogs)
        val late = CompletableDeferred<ModelSelection>()
        val confirmed = mutableListOf<ModelSelection>()
        try {
            controller.load()
            controller.state.first { it.phase is ChatModelPhase.Ready }
            gateway.onReadSelection = { error("private projection detail") }
            controller.select(selected) { confirmed.add(it) }
            controller.state.first { it.pendingRetry is ChatModelStep.Confirm }
            catalogs.state.first { !it.loading }
            yield()
            assertEquals(2, lists)
            assertEquals(selected, controller.state.value.pendingRetry?.selection)
            gateway.onReadSelection = { late.await() }
            controller.retrySelection { confirmed.add(it) }
            yield()
            assertEquals(3, gateway.readCalls)
            current = false
            late.complete(selected)
            controller.state.first { it.selecting == null }
            controller.retrySelection { error("expired") }
            controller.select(selected) { error("expired") }
            yield()
            assertTrue(confirmed.isEmpty())
            assertNull(controller.state.value.pendingRetry)
            assertEquals(3, gateway.readCalls)
            assertEquals(listOf(selected), gateway.setCalls)
        } finally {
            late.complete(selected)
            controller.cancel()
        }
    }

    @Test(timeout = 10_000)
    fun dismissingDuringConfirmationDropsLateRepliesWithoutRetry() = runBlocking {
        val selected = ModelSelection(pro.provider, pro.id)
        val late = CompletableDeferred<ModelSelection>()
        val gateway = FakeGateway(
            onListModels = { sampleCatalog },
            onSetModel = { _, _, _ -> ModelSelectionResult(selected) },
        )
        val controller = ChatModelSheetController(gateway, this)
        controller.load()
        controller.state.first { it.phase is ChatModelPhase.Ready }
        gateway.onReadSelection = { withContext(NonCancellable) { late.await() } }
        val confirmed = mutableListOf<ModelSelection>()
        controller.select(selected) { confirmed.add(it) }
        yield()
        controller.cancel()
        late.complete(selected)
        yield()
        assertTrue(confirmed.isEmpty())
        assertNull(controller.state.value.pendingRetry)
        assertEquals(listOf(selected), gateway.setCalls)
        assertEquals(2, gateway.readCalls)
    }

    @Test(timeout = 30_000)
    fun cancelOnDismissOrRotationAbortsInFlightCallsAndDropsLateConfirmations(): Unit = runBlocking {
        val supervisor = SupervisorJob(coroutineContext.job)
        val scope = CoroutineScope(coroutineContext + supervisor)
        try {
            val writeGate = CompletableDeferred<ModelSelectionResult>()
            val listCancelled = CompletableDeferred<Boolean>()
            val listGate = CompletableDeferred<ModelCatalog>()
            val loadGateway = FakeGateway(
                onListModels = {
                    try {
                        listGate.await()
                    } catch (c: CancellationException) {
                        listCancelled.complete(true)
                        throw c
                    }
                },
            )
            val loadController = ChatModelSheetController(loadGateway, scope)
            loadController.load()
            yield()
            loadController.cancel()
            yield()
            assertTrue(listCancelled.await())
            assertTrue(loadController.state.value.phase is ChatModelPhase.Loading)

            val selectGateway = FakeGateway(
                onListModels = { sampleCatalog },
                onReadSelection = { null },
                onSetModel = { _, _, _ -> writeGate.await() },
            )
            val selectController = ChatModelSheetController(selectGateway, scope)
            selectController.load()
            yield()
            val confirmed = mutableListOf<ModelSelection>()
            selectController.select(ModelSelection("deepseek-official", "deepseek-flash", "high")) {
                confirmed.add(it)
            }
            yield()
            selectController.cancel()
            writeGate.complete(ModelSelectionResult(ModelSelection("deepseek-official", "deepseek-flash", "high")))
            yield()
            assertTrue(confirmed.isEmpty())
            assertEquals(1, selectGateway.setCalls.size)

            // RetiredSessionOperation is treated as cancellation, never as a retryable error.
            val retiredGateway = FakeGateway(
                onListModels = { sampleCatalog },
                onReadSelection = { null },
                onSetModel = { _, _, _ -> throw RetiredSessionOperation() },
            )
            val retiredController = ChatModelSheetController(retiredGateway, scope)
            retiredController.load()
            yield()
            retiredController.select(ModelSelection("deepseek-official", "deepseek-flash", "high")) {
                confirmed.add(it)
            }
            yield()
            assertNull(retiredController.state.value.actionError)
            assertNull(retiredController.state.value.pendingRetry)
            assertTrue(confirmed.isEmpty())
        } finally {
            supervisor.cancel()
        }
    }
}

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
            val controller = ChatModelSheetController(gateway, this, catalogs)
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
            assertEquals("Host offline", (controller.state.value.phase as ChatModelPhase.Error).message)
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
            assertEquals("Unavailable", controller.state.value.actionError)
            assertEquals(target, controller.state.value.pendingRetry)
            assertTrue(confirmed.isEmpty())

            // Explicit retry hits readback mismatch: still does not confirm.
            failWrite = false
            controller.retrySelection { confirmed.add(it) }
            yield()
            assertEquals(2, gateway.setCalls.size)
            assertNotNull(controller.state.value.actionError)
            assertEquals(target, controller.state.value.pendingRetry)
            assertTrue(confirmed.isEmpty())
            assertEquals(other, (controller.state.value.phase as ChatModelPhase.Ready).currentSelection)

            // Explicit retry with matching readback confirms cleanly.
            mismatchReadback = false
            controller.retrySelection { confirmed.add(it) }
            yield()
            assertEquals(3, gateway.setCalls.size)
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
            writeGate.complete(ModelSelectionResult(selected = target))
            yield()
            assertTrue(confirmed.isEmpty())
            assertEquals("Readback down", controller.state.value.actionError)
            assertEquals(target, controller.state.value.pendingRetry)
        } finally {
            supervisor.cancel()
        }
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

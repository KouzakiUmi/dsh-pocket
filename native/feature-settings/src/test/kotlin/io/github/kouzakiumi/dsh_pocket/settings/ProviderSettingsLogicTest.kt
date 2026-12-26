package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.platform.storage.SecretStore
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import kotlin.time.Duration
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class ProviderSettingsLogicTest {
    private class Keys : SecretStore {
        val saved = mutableMapOf<String, String>()
        override suspend fun read(key: String): String? = error("must never read a stored secret")
        override suspend fun readAll(): Map<String, String> = error("must never enumerate a vault")
        override suspend fun contains(key: String): Boolean = error("write only")
        override suspend fun write(key: String, value: String) { saved[key] = value }
        override suspend fun delete(key: String) { saved.remove(key) }
        override suspend fun deleteAll(): Unit = error("must not reset unrelated keys")
    }

    @Test fun encryptedVaultKeysMatchTheExistingPhoneOperatorFormat(): Unit = runBlocking {
        val keys = Keys()
        val local = DeviceProviderKeys(keys)
        val binding = ProviderKeyBinding(
            "custom-team", ProviderProtocol.Anthropic, "https://example.test/v1", "CUSTOM_TEAM_API_KEY",
            "fixture-key", mapOf("Z" to "last", "X-Label" to "Beta"),
        )
        local.save(binding)
        assertEquals("fixture-key", keys.saved["provider_key_custom-team"])
        val record = keys.saved.getValue("phone_operator_binding_custom-team")
        assertFalse(record.contains("fixture-key"))
        assertFalse(binding.toString().contains("fixture-key"))
        assertEquals(Json.parseToJsonElement("""{
            "endpoint":"https://example.test/v1/messages","api":"anthropic-messages","keyRef":"CUSTOM_TEAM_API_KEY",
            "digest":"66e7c82b49bb291dd09c8e020448311c4a7bb96aeb5c5db769f66812b13a50b5",
            "headersDigest":"92a46125b8f9711f9337ada2a4fc6e10f6d49c91cab868f93a0ea4fcf15255b6"
        }"""), Json.parseToJsonElement(record))
        local.deepSeek("another-key")
        local.remove("custom-team")
        assertEquals(mapOf("deepseek_api_key" to "another-key"), keys.saved)
        local.deepSeek(null)
        assertTrue(keys.saved.isEmpty())
    }

    @Test fun modelSizesAndStartingEffortsMatchTheCatalogRules() {
        assertEquals(1_500_000, providerTokenCount("1.5M"))
        assertEquals(128_000, providerTokenCount("128 k"))
        assertEquals(131_072, providerTokenCount("131,072"))
        assertNull(providerTokenCount(" "))
        for (invalid in listOf("0", "-2", ".1", "0.0001k", "4000M", "1e6")) {
            assertTrue(runCatching { providerTokenCount(invalid) }.exceptionOrNull() is ProviderFailure)
        }
        val model = ModelInfo("one", "same-id", "First",
            efforts = listOf("off", "low", "medium", "high").map { ReasoningEffort(it, it) })
        assertEquals("medium", model.asProviderSelection().reasoningEffort)
        assertEquals("high", model.copy(defaultEffort = "high").asProviderSelection().reasoningEffort)
        assertEquals("low", model.copy(efforts = model.efforts.take(2)).asProviderSelection().reasoningEffort)
        assertNull(model.copy(efforts = emptyList()).asProviderSelection().reasoningEffort)
    }

    private class DelayedCarrier : DshCarrier {
        override val kind = "test"
        override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("unused")
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var authPhase = "prompt"
        var loginURL = "https://auth.openai.com/codex/device"
        var answerCount = 0
        var cancelled = 0
        var blockStart = false
        var discovers = 0
        var rejects = false
        override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
            val data = when (endpoint) {
                "settings/describe" -> """{"namespaces":[{"ns":"llm-pi-ai","revision":1,"value":{"providers":{}}}]}"""
                "llm/listProviders", "llm/listConfigurableProviders" -> "[]"
                "credentials/describe" -> "{}"
                "appAuth/list" -> """{"providers":[{"id":"openai-codex","signedIn":false},{"id":"openai-siwc","signedIn":false}]}"""
                "appAuth/begin" -> {
                    if (blockStart) { started.complete(Unit); release.await() }
                    """{"attemptId":"attempt-01"}"""
                }
                "appAuth/poll" -> """{"phase":"$authPhase","url":"$loginURL","message":"paste redirect"}"""
                "appAuth/answer" -> { answerCount++; authPhase = "done"; "{}" }
                "appAuth/cancel" -> { cancelled++; "{}" }
                "llm/discoverModels" -> {
                    discovers++
                    if (rejects) return DshRpcResult.Error(DshRemoteException("bad", "fixture-key\nprivate-header"))
                    withContext(NonCancellable) { started.complete(Unit); release.await() }
                    """[{"id":"new","name":"New"},{"id":"old"}]"""
                }
                else -> error(endpoint)
            }
            return DshRpcResult.Ok(Json.parseToJsonElement(data))
        }
    }

    private suspend fun ProviderController.ready() {
        withTimeout(2_000) { while (state.value.busy) yield() }
    }

    @Test fun loginAnswersOnceAndRejectsUntrustedUiUrls(): Unit = runBlocking {
        val host = DelayedCarrier()
        val api = ProviderApi(host)
        val account = api.load().subscriptions.single()
        val local = ProviderApi(host, DeviceProviderKeys(Keys()))
        assertTrue(local.load().subscriptions.any { it.official })
        val answers = Channel<String>(1)
        assertTrue(followProviderLogin(api.subscriptions, account, false, answers, update = { step ->
            if (step.phase == ProviderLoginPhase.Prompt) {
                assertTrue(step.requestRedirect)
                assertEquals(host.loginURL, step.url)
                assertFalse(step.toString().contains(host.loginURL))
                answers.trySend("one-shot-code")
            }
        }, interval = 2))
        assertEquals(1, host.answerCount)
        assertEquals(0, host.cancelled)
        host.authPhase = "open"
        host.loginURL = "https://auth.openai.com@wrong.test/fake"
        val error = runCatching {
            followProviderLogin(api.subscriptions, account, false, Channel(1), update = { assertNull(it.url) }, interval = 2)
        }.exceptionOrNull()
        assertTrue(error is ProviderFailure)
        assertEquals(1, host.cancelled)
    }

    @Test fun cancelledLoginReleasesALateBeginIdOnlyOnTheOriginalConnection(): Unit = runBlocking {
        val host = DelayedCarrier().apply { blockStart = true }
        val api = ProviderApi(host)
        val account = api.load().subscriptions.single()
        val job = launch {
            followProviderLogin(api.subscriptions, account, false, Channel(1), update = { fail("stale stage") })
        }
        withTimeout(2_000) { host.started.await() }
        job.cancel()
        host.release.complete(Unit)
        job.join()
        assertEquals(1, host.cancelled)
        assertEquals(0, host.answerCount)
    }

    private val draft = ProviderDraft(
        "Team", baseUrl = "https://api.example.test/v1", key = "fixture-key",
        models = listOf(ProviderModel("old", contextWindow = 128000)),
    )

    @Test fun repeatedClickAndLateHostCompletionCannotReviveTheDraft(): Unit = runBlocking {
        val host = DelayedCarrier()
        val controller = ProviderController(ProviderApi(host), this)
        controller.load()
        controller.ready()
        controller.editor()
        controller.update(draft)
        controller.discover()
        controller.discover()
        withTimeout(2_000) { host.started.await() }
        assertEquals(1, host.discovers)
        assertFalse(controller.state.value.toString().contains(draft.key))
        controller.close()
        controller.load()
        host.release.complete(Unit)
        coroutineContext.job.children.toList().joinAll()
        assertEquals(ProviderState(), controller.state.value)
    }

    @Test fun candidatesAdoptOnlyNewModelsAndBackClearsSensitiveFields(): Unit = runBlocking {
        val host = DelayedCarrier().apply { release.complete(Unit) }
        val controller = ProviderController(ProviderApi(host), this)
        controller.load()
        controller.ready()
        controller.editor()
        controller.update(draft)
        controller.discover()
        controller.ready()
        assertEquals(ProviderPage.Candidates, controller.state.value.page)
        controller.adopt(setOf("old", "new"))
        val models = controller.state.value.draft!!.models
        assertEquals(listOf("old", "new"), models.map { it.id })
        assertEquals(128000, models.first().contextWindow)
        host.rejects = true
        controller.discover()
        controller.ready()
        assertEquals(ProviderIssue.Failed, controller.state.value.issue)
        assertTrue(controller.state.value.dirty)
        controller.back()
        controller.editor()
        assertEquals(ProviderDraft(), controller.state.value.draft)
        controller.close()
    }
}

package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.SecretStore
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.time.Duration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onNodeWithText
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n

class ProviderSettingsTest {
    @get:Rule val compose = createComposeRule()
    private val strings = L10n.forTag("en")

    private class Host(saved: Boolean = false, val readOnly: Boolean = false) : DshCarrier {
        // Matching saved settings do not give a replacement login the editor's authority.
        override fun equals(other: Any?) = other is Host
        override fun hashCode() = 1
        override val kind = "provider-test"
        override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("unused")
        val calls = CopyOnWriteArrayList<Pair<String, JsonObject>>()
        var revision = 1
        var profile = if (saved) Json.parseToJsonElement("""{
            "displayName":"Team","baseURL":"https://example.test/v1","api":"openai-completions",
            "apiKeyEnv":"CUSTOM_TEAM_API_KEY","headers":{"X-Private":"hidden-header"},
            "models":[{"id":"m1"}]
        }""").jsonObject else null
        var hasKey = saved
        var fail = false
        var subscription: Boolean? = null
        var defaults: JsonObject? = null
        var pending: CompletableDeferred<Unit>? = null
        var rejectDiscovery = false
        fun requests(name: String) = calls.filter { it.first == name }.map { it.second }

        override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
            calls += endpoint to args
            val result = when (endpoint) {
                "settings/describe" -> {
                    if (fail) return DshRpcResult.Error(DshRemoteException("bad", "hidden-value"))
                    val routes = buildJsonObject { profile?.let { put("custom-team", it) } }
                    buildJsonObject {
                        put("writable", !readOnly)
                        putJsonArray("namespaces") {
                            add(buildJsonObject {
                                put("ns", "llm-pi-ai")
                                put("revision", revision)
                                putJsonObject("value") { put("providers", routes) }
                                putJsonObject("user") { put("providers", routes) }
                            })
                            defaults?.let { add(it) }
                        }
                    }
                }
                "credentials/describe" -> buildJsonObject {
                    args.getValue("refs").jsonArray.forEach {
                        val name = it.jsonPrimitive.content
                        putJsonObject(name) {
                            put("configured", name == "CUSTOM_TEAM_API_KEY" && hasKey)
                            put("writable", true)
                            put("value", "hidden-value")
                        }
                    }
                }
                "appAuth/list" -> buildJsonObject {
                    putJsonArray("providers") {
                        subscription?.let { signedIn ->
                            add(buildJsonObject { put("id", "openai-codex"); put("signedIn", signedIn) })
                        }
                    }
                }
                "appAuth/signOut" -> { subscription = false; null }
                "models/catalog" -> Json.parseToJsonElement("""{"groups":[
                    {"id":"openai-codex","models":[{"id":"official","name":"Official model"}]},
                    {"id":"custom-team","models":[{"id":"m1","name":"Team model",
                    "reasoning":{"efforts":[{"id":"low"},{"id":"high"}]}}]}
                ]}""")
                "llm/listProviders" -> Json.parseToJsonElement("""[{"id":"custom-team"}]""")
                "llm/listConfigurableProviders" -> JsonArray(emptyList())
                "llm/discoverModels" -> {
                    if (rejectDiscovery) return DshRpcResult.Error(DshRemoteException("failure", "fixture-key"))
                    pending?.let { withContext(NonCancellable) { it.await() } }
                    Json.parseToJsonElement("""[{"id":"m1","name":"One"},{"id":"m2"}]""")
                }
                "settings/mutate" -> {
                    val ops = args.getValue("ops").jsonArray
                    if (args.getValue("ns").jsonPrimitive.content == "agent-default-model") {
                        val value = buildJsonObject {
                            for (op in ops) {
                                val field = op.jsonObject.getValue("path").jsonArray.single().jsonPrimitive.content
                                op.jsonObject["value"]?.let { put(field, it) }
                            }
                        }
                        defaults = JsonObject(defaults!! + ("value" to value))
                    } else {
                        profile = ops.single().jsonObject["value"] as? JsonObject
                    }
                    revision++
                    JsonObject(emptyMap())
                }
                "credentials/set" -> { hasKey = true; null }
                "credentials/unset" -> { hasKey = false; null }
                else -> error(endpoint)
            }
            return DshRpcResult.Ok(result)
        }
    }

    private fun show(host: Host) {
        compose.setContent { DshTheme(darkTheme = false) { ProviderSettings(host, strings) {} } }
    }

    private fun await(tag: String) {
        compose.waitUntil(5_000) { compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun row(tag: String): SemanticsNodeInteraction {
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag(tag))
        return compose.onNodeWithTag(tag).performScrollTo()
    }

    private fun startDraft() {
        await("provider-default")
        compose.onNodeWithTag("provider-add").performClick()
        row("provider-name").performTextInput("Team")
        row("provider-url").performTextInput("https://example.test/v1")
        row("provider-key").performClick()
        compose.onNodeWithTag("provider-secret-input")
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Password)).performTextInput("fixture-key")
        compose.onNodeWithText(strings.commonConfirm).performClick()
        compose.onNodeWithText("fixture-key").assertDoesNotExist()
    }

    @Test fun accountAndKeyAreSeparateLocalChoicesAndRemoteDirectoryNeverUsesThePhoneLogin() {
        val host = Host()
        val local = mutableStateOf(true)
        var opens = 0
        val secrets = object : SecretStore {
            override suspend fun read(key: String): String? = error("no read from account row")
            override suspend fun write(key: String, value: String): Unit = error("no write")
            override suspend fun delete(key: String): Unit = error("no delete")
            override suspend fun readAll(): Map<String, String> = error("no enumeration")
            override suspend fun deleteAll(): Unit = error("no deleteAll")
            override suspend fun contains(key: String): Boolean = error("no query")
        }
        compose.setContent {
            DshTheme(darkTheme = false) {
                ProviderSettings(host, strings, secrets.takeIf { local.value }, false, ProviderEntry.List,
                    onAccount = { opens++ }, onConfigurationChanged = { fail("cancel must not save") }, onBack = {})
            }
        }
        await("provider-default")
        row("provider-deepseek").performClick()
        row("provider-deepseek-key").performClick()
        compose.onNodeWithTag("provider-secret-input").performTextInput("fixture-key")
        compose.onNodeWithText(strings.commonCancel).performClick()
        compose.runOnIdle { local.value = false }
        await("provider-default")
        row("provider-deepseek").assertHasNoClickAction()
        compose.onNodeWithTag("provider-deepseek-key").assertDoesNotExist()
        assertEquals(1, opens)
        assertTrue(host.requests("credentials/set").isEmpty())
        assertTrue(host.requests("credentials/unset").isEmpty())
    }

    @Test fun channelBindingUsesTheSameProviderChecksAndWillNotRemoveAnUnrelatedRoute(): Unit =
        kotlinx.coroutines.runBlocking {
            val host = Host()
            var owns = true
            var changed = 0
            val providers = ChannelProviders(host, null, false, { owns }, { changed++ })
            val row = ChannelSummary("id", "Team", mapOf("openai" to "https://example.test/v1"),
                listOf("m1[1m]"), emptySet(), emptySet(), true)
            val route = providers.change(null, row, "fixture-key") { check(owns) }
            assertEquals("custom-team", route)
            assertEquals("CUSTOM_TEAM_API_KEY", host.requests("credentials/set").single().getValue("ref").jsonPrimitive.content)
            assertFalse(host.requests("settings/mutate").single().toString().contains("fixture-key"))
            assertEquals("m1", host.profile!!.getValue("models").jsonArray.single().jsonObject.getValue("id").jsonPrimitive.content)
            val linked = row.copy(linkedToDsh = true, dshRoute = route)
            val forged = linked.copy(endpoints = mapOf("openai" to "https://unrelated.example/v1"))
            assertTrue(runCatching { providers.change(forged, forged, null) {} }.isFailure)
            assertTrue(runCatching { providers.change(linked, linked, null) { owns = false } }.isFailure)
            assertEquals(1, host.requests("settings/mutate").size)
            owns = true
            assertNull(providers.change(linked, linked, null) { check(owns) })
            assertNull(host.profile)
            assertEquals(2, changed)
        }

    @Test fun createFromDiscoveredModelsReadBackThenCancelAndConfirmRemoval() {
        val host = Host()
        show(host)
        startDraft()
        row("provider-discover").performClick()
        await("provider-adopt")
        row("provider-candidate-m1").performClick()
        compose.onNodeWithTag("provider-adopt").performClick()
        row("provider-model-m1").assertExists()
        compose.onNodeWithTag("provider-save").performClick()
        await("provider-detail")
        val mutation = host.requests("settings/mutate").single()
        assertFalse(mutation.toString().contains("fixture-key"))
        assertEquals("CUSTOM_TEAM_API_KEY", host.requests("credentials/set").single().getValue("ref").jsonPrimitive.content)
        assertTrue(host.hasKey)
        row("provider-delete").performClick()
        compose.onNodeWithText(strings.commonCancel).performClick()
        assertEquals(1, host.requests("settings/mutate").size)
        assertTrue(host.hasKey)
        row("provider-delete").performClick()
        compose.onNodeWithText(strings.commonDelete).performClick()
        await("provider-default")
        assertEquals(1, host.requests("credentials/unset").size)
        assertFalse(host.hasKey)
        assertNull(host.profile)
    }

    @Test fun retryAndReadOnlyViewNeverEchoHostRepliesOrStoredValues() {
        val host = Host(saved = true, readOnly = true).apply { fail = true }
        show(host)
        await("provider-retry")
        compose.onNodeWithText("hidden-value", substring = true).assertDoesNotExist()
        compose.runOnIdle { host.fail = false }
        compose.onNodeWithTag("provider-retry").performClick()
        await("provider-default")
        compose.onNodeWithTag("provider-add").assertIsNotEnabled()
        row("provider-row-custom-team").performClick()
        compose.onNodeWithTag("provider-edit").assertIsNotEnabled()
        row("provider-delete").assertIsNotEnabled()
        compose.onNodeWithText("hidden-header", substring = true).assertDoesNotExist()
        compose.onNodeWithText("hidden-value", substring = true).assertDoesNotExist()
        compose.onNodeWithText("CUSTOM_TEAM_API_KEY", substring = true).assertDoesNotExist()
        assertTrue(host.requests("settings/mutate").isEmpty())
    }

    @Test fun failedDiscoveryAndAbandonedManualModelNeverLeaveTheKeyBehind() {
        val host = Host().apply { rejectDiscovery = true }
        show(host)
        startDraft()
        row("provider-discover").performClick()
        await("provider-notice")
        compose.onNodeWithText("fixture-key", substring = true).assertDoesNotExist()
        row("provider-model-add").performClick()
        compose.onNodeWithTag("provider-model-id").performTextInput("manual")
        compose.onNodeWithTag("provider-model-context").performScrollTo().performTextInput("128K")
        compose.onNodeWithTag("provider-model-apply").performClick()
        row("provider-model-manual").assertExists()
        compose.onNodeWithContentDescription(strings.commonBack).performClick()
        compose.onNodeWithText(strings.botsDiscard).performClick()
        compose.onNodeWithTag("provider-add").performClick()
        row("provider-key").assertTextContains(strings.engineProviderEnterKey)
        assertTrue(host.requests("credentials/set").isEmpty())
        assertTrue(host.requests("settings/mutate").isEmpty())
    }

    @Test fun selectDefaultWithEffortAndFixedModeHasOneConfirmedMutation() {
        val host = Host(saved = true).apply {
            defaults = Json.parseToJsonElement("""{
                "ns":"agent-default-model","revision":2,"value":{"rememberLastSelection":true},
                "schema":{"type":"object","dict":{"provider":{"type":"string"},"model":{"type":"string"},
                    "reasoningEffort":{"type":"string"},"rememberLastSelection":{"type":"boolean"}}}
            }""").jsonObject
        }
        show(host)
        await("provider-default")
        compose.onNodeWithTag("provider-default").performClick()
        row("provider-default-custom-team-m1").performClick()
        row("provider-effort-high").performClick()
        row("provider-default-last").performClick()
        compose.onNodeWithTag("provider-default-save").performClick()
        await("provider-default")
        assertEquals(1, host.requests("settings/mutate").size)
        assertEquals(Json.parseToJsonElement("""{
            "provider":"custom-team","model":"m1","reasoningEffort":"high","rememberLastSelection":false
        }"""), host.defaults?.get("value"))
        compose.onNodeWithTag("provider-default").assertTextContains(strings.engineNewChatDefaultsFixed)
    }

    @Test fun subscriptionSignOutNeedsExplicitConfirmationAndReadback() {
        val host = Host().apply { subscription = true }
        show(host)
        await("provider-default")
        row("provider-subscription-openai-codex").performClick()
        row("provider-signout").performClick()
        compose.onNodeWithText(strings.commonCancel).performClick()
        assertTrue(host.requests("appAuth/signOut").isEmpty())
        row("provider-signout").performClick()
        compose.onNode(hasText(strings.commonSignOut) and hasAnyAncestor(hasTestTag("provider-confirm-signout"))).performClick()
        await("provider-default")
        assertEquals(JsonPrimitive("openai-codex"), host.requests("appAuth/signOut").single()["provider"])
        row("provider-subscription-openai-codex").assertTextContains(strings.commonSignIn)
    }

    @Test fun hostSwitchAndReturnDropPendingDiscoveryAndDraft() {
        val old = Host()
        val gate = CompletableDeferred<Unit>()
        old.pending = gate
        val active = mutableStateOf(old, referentialEqualityPolicy())
        compose.setContent { DshTheme(darkTheme = false) { ProviderSettings(active.value, strings) {} } }
        try {
            startDraft()
            row("provider-discover").performClick()
            compose.waitUntil(5_000) { old.requests("llm/discoverModels").size == 1 }
            val other = Host(readOnly = true)
            compose.runOnIdle { active.value = other }
            await("provider-default")
            compose.onNodeWithTag("provider-add").assertIsNotEnabled()
            compose.runOnIdle { active.value = old }
            compose.waitUntil(5_000) { old.requests("settings/describe").size >= 2 }
            compose.onNodeWithTag("provider-add").performClick()
            compose.runOnIdle { gate.complete(Unit) }
            row("provider-key").assertTextContains(strings.engineProviderEnterKey)
            compose.onNodeWithTag("provider-adopt").assertDoesNotExist()
            assertTrue(other.requests("llm/discoverModels").isEmpty())
            assertTrue(old.requests("settings/mutate").isEmpty())
        } finally {
            gate.complete(Unit)
        }
    }

    @Test fun geminiModelDialogShowsOnlyGeminiEfforts() {
        compose.setContent {
            DshTheme(darkTheme = false) {
                ProviderModelDialog(L10n.forTag("en"), null, null, emptyList(), {}, ProviderProtocol.Gemini) {}
            }
        }
        compose.onNodeWithTag("provider-model-thinking").performScrollTo().performClick()
        for (level in listOf("minimal", "low", "medium", "high", "xhigh")) {
            compose.onNodeWithTag("provider-model-level-$level").performScrollTo().assertIsDisplayed()
        }
        compose.onNodeWithTag("provider-model-level-off").assertDoesNotExist()
        compose.onNodeWithTag("provider-model-level-max").assertDoesNotExist()
    }

    @Test fun modelDialogSplitsIntoBasicInfoTokenLimitsAndCapabilitiesGroups() {
        val strings = L10n.forTag("en")
        compose.setContent {
            DshTheme(darkTheme = false) {
                ProviderModelDialog(strings, null, null, emptyList(), {}) {}
            }
        }
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag("provider-model-group-basic").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("provider-model-group-basic").assertIsDisplayed()
        compose.onNodeWithTag("provider-model-id").assertIsDisplayed()
        compose.onNodeWithTag("provider-model-name").assertIsDisplayed()
        compose.onNodeWithTag("provider-model-group-limits").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("provider-model-context").assertIsDisplayed()
        compose.onNodeWithTag("provider-model-output").assertIsDisplayed()
        compose.onNodeWithTag("provider-model-group-capabilities").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("provider-model-thinking").performScrollTo().performClick()
        compose.onNodeWithTag("provider-model-level-off").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(strings.engineModelTokenLimits).assertExists()
        compose.onNodeWithText(strings.engineModelCapabilities).assertExists()
    }
}

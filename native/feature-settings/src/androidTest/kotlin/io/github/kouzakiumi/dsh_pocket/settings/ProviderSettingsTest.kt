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

    /** RC2 settings/describe uses references to a union of policies and a required route pair. */
    private class AuxiliaryHost(private val providers: Host = Host()) : DshCarrier by providers {
        val shared = "auxiliary-model"
        val title = "$shared-session-title"
        val writes = CopyOnWriteArrayList<JsonObject>()
        var beforeReply: suspend (String) -> Unit = {}
        var lastRead = 0
            private set
        private val revisions = mutableMapOf(shared to 0, title to 0)
        private val saved = mutableMapOf<String, JsonObject>()
        private val catalog = Json.parseToJsonElement("""{
            "auxiliarySlots":[{"id":"session-title","settingsNs":"$title","label":{"en":"Session titles"},
                "defaultModel":"auxiliary","defaultEffort":"lowest","notice":"sessionLog"}],
            "auxiliaryAutomatic":"primary","default":{"provider":"lab-beta","model":"model-b"},
            "routableProviders":["lab-alpha","lab-beta"],"failures":[],"groups":[
                {"id":"lab-alpha","name":"Lab A","models":[{"id":"model-a","name":"Alpha",
                    "reasoning":{"efforts":[{"id":"quick","name":"Quick"},{"id":"full","name":"Full"}]}}]},
                {"id":"lab-beta","name":"Lab B","models":[{"id":"model-b","name":"Beta"}]}]
        }""")

        private fun section(ns: String): JsonObject {
            val base = buildJsonObject { if (ns == shared) put("model", "automatic") }
            val user = saved[ns] ?: JsonObject(emptyMap())
            val policies = if (ns == shared) """
                "4":{"type":"const","meta":{"required":true},"value":"automatic"},
                "6":{"type":"union","meta":{"default":"automatic"},"list":[4,3]}
            """ else """
                "4":{"type":"const","meta":{"required":true},"value":"auxiliary"},
                "5":{"type":"const","meta":{"required":true},"value":"primary"},
                "6":{"type":"union","meta":{},"list":[4,5,3]}
            """
            val schema = Json.parseToJsonElement("""{"uid":8,"refs":{
                "1":{"type":"string","meta":{"min":1,"required":true}},
                "2":{"type":"string","meta":{"min":1,"required":true}},
                "3":{"type":"object","meta":{"default":{}},"dict":{"provider":1,"model":2}},
                $policies,
                "7":{"type":"string","meta":{"min":1}},
                "8":{"type":"object","meta":{"default":{}},"dict":{"model":6,"reasoningEffort":7}}
            }}""")
            return buildJsonObject {
                put("ns", ns)
                put("autoGenerate", false)
                put("schema", schema)
                put("base", base)
                put("user", user)
                put("value", JsonObject(base + user))
                put("revision", revisions.getValue(ns))
                put("applies", "live")
                put("secrets", JsonArray(emptyList()))
            }
        }

        override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
            val result = when (endpoint) {
                "models/catalog" -> catalog
                "settings/describe" -> buildJsonObject {
                    lastRead = writes.size
                    put("writable", true)
                    putJsonArray("namespaces") {
                        add(Json.parseToJsonElement("""{"ns":"llm-pi-ai","revision":1,"value":{"providers":{}}}"""))
                        add(section(shared))
                        add(section(title))
                    }
                }
                "settings/mutate" -> {
                    writes += args
                    val ns = args.getValue("ns").jsonPrimitive.content
                    val user = saved[ns].orEmpty().toMutableMap()
                    for (item in args.getValue("ops").jsonArray) {
                        val op = item.jsonObject
                        val key = op.getValue("path").jsonArray.single().jsonPrimitive.content
                        if (op["op"] == JsonPrimitive("unset")) user.remove(key) else user[key] = op.getValue("value")
                    }
                    saved[ns] = JsonObject(user)
                    revisions[ns] = revisions.getValue(ns) + 1
                    section(ns)
                }
                else -> return providers.call(endpoint, args, timeout)
            }
            beforeReply(endpoint)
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

    @Test fun auxiliaryUnionRoutesAndEffortReadBackAcrossProviderPageVisits() {
        val host = AuxiliaryHost()
        val confirmed = CopyOnWriteArrayList<Int>()
        compose.setContent {
            DshTheme(darkTheme = false) {
                ProviderSettings(host, strings, null, false, ProviderEntry.List, onAccount = null,
                    onConfigurationChanged = { confirmed += host.lastRead }, onBack = {}, currentHost = { true })
            }
        }
        fun open() {
            await("provider-default")
            row("provider-auxiliary").assertTextContains(strings.auxiliaryModels).performClick()
            await("auxiliary-${host.shared}-false")
        }
        fun route(ns: String) = row("auxiliary-$ns-false").assertIsEnabled()
        fun effort(ns: String) = row("auxiliary-$ns-true").assertIsEnabled()
        fun choose(ns: String, revision: Int, tag: String, ops: String) {
            val count = host.writes.size
            if (tag.startsWith("engine-route-")) {
                compose.onNodeWithTag("engine-route-list").performScrollToNode(hasTestTag(tag))
            }
            compose.onNodeWithTag(tag).assertIsDisplayed().performClick()
            compose.waitUntil(5_000) { confirmed.size > count }
            assertEquals(count + 1, host.writes.size)
            assertEquals(count + 1, confirmed[count])
            assertEquals(Json.parseToJsonElement("""{
                "ns":"$ns","expectedRevision":$revision,"ops":[$ops]
            }"""), host.writes.last())
        }
        fun model(value: String) = """{"op":"set","path":["model"],"value":$value},
            {"op":"unset","path":["reasoningEffort"]}"""

        open()
        route(host.title).assertTextContains(strings.auxiliaryShared)
        route(host.shared).assertTextContains(strings.auxiliaryAutomatic).performClick()
        compose.onNodeWithTag("engine-route-policy-0").assertIsSelected()
        compose.onNodeWithTag("engine-route-search").performTextInput("model-a")
        compose.onNodeWithTag("engine-route-lab-beta-model-b").assertDoesNotExist()
        choose(host.shared, 0, "engine-route-lab-alpha-model-a", model("""{"provider":"lab-alpha","model":"model-a"}"""))
        route(host.shared).assertTextContains("Alpha")
        effort(host.shared).performClick()
        choose(host.shared, 1, "engine-effort-1", """{"op":"set","path":["reasoningEffort"],"value":"quick"}""")
        route(host.title).performClick()
        compose.onNodeWithTag("engine-route-policy-0").assertIsSelected()
        choose(host.title, 0, "engine-route-policy-1", model("\"primary\""))

        compose.onNodeWithContentDescription(strings.commonBack).performClick()
        open()
        route(host.shared).assertTextContains("Alpha")
        effort(host.shared).assertTextContains("Quick")
        route(host.title).assertTextContains(strings.auxiliaryPrimary).performClick()
        compose.onNodeWithTag("engine-route-policy-1").assertIsSelected()
        choose(host.title, 1, "engine-route-policy-0", model("\"auxiliary\""))
        route(host.title).assertTextContains(strings.auxiliaryShared)
        route(host.shared).performClick()
        compose.onNodeWithTag("engine-route-lab-alpha-model-a").assertIsSelected()
        choose(host.shared, 2, "engine-route-policy-0", model("\"automatic\""))
        route(host.shared).assertTextContains(strings.auxiliaryAutomatic)
        assertEquals(5, host.writes.size)
        assertEquals(listOf(1, 2, 3, 4, 5), confirmed.toList())
    }

    @Test fun auxiliaryBackAndGrantChangesDuringPreflightNeverWriteOrBlockTheDirectory() {
        val host = AuxiliaryHost()
        val grant = mutableStateOf(Any(), referentialEqualityPolicy())
        compose.setContent {
            val opened = grant.value
            DshTheme(darkTheme = false) {
                ProviderSettings(host, strings, null, false, ProviderEntry.List, onAccount = null,
                    onConfigurationChanged = { error("abandoned choice") }, onBack = { error("left providers") },
                    currentHost = { opened === grant.value }, auxiliaryGrant = opened)
            }
        }
        for (endpoint in listOf("models/catalog", "settings/describe")) {
            await("provider-default")
            row("provider-auxiliary").assertIsEnabled().performClick()
            val tag = "auxiliary-${host.shared}-false"
            await(tag)
            row(tag).performClick()
            val started = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val finished = CompletableDeferred<Unit>()
            host.beforeReply = {
                if (it == endpoint && started.complete(Unit)) {
                    withContext(NonCancellable) { release.await(); finished.complete(Unit) }
                }
            }
            try {
                compose.onNodeWithTag("engine-route-lab-alpha-model-a").performClick()
                compose.waitUntil(5_000) { started.isCompleted }
                if (endpoint == "models/catalog") {
                    compose.onNodeWithContentDescription(strings.commonBack).performClick()
                    await("provider-default")
                    row("provider-auxiliary").assertIsEnabled()
                } else {
                    // A new grant can reuse this carrier and all its model IDs.
                    compose.runOnIdle { grant.value = Any() }
                    compose.waitForIdle()
                    await(tag)
                    row(tag).assertIsEnabled()
                }
            } finally { release.complete(Unit) }
            compose.waitUntil(5_000) { finished.isCompleted }
            compose.waitForIdle()
            assertTrue(host.writes.isEmpty())
        }
    }

    @Test fun returningAfterAuxiliaryDispatchFinishesOneReadbackWithoutLeavingTheProviderPage() {
        val host = AuxiliaryHost()
        val confirmed = CopyOnWriteArrayList<Int>()
        val verifying = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        host.beforeReply = {
            if (it == "settings/describe" && host.writes.isNotEmpty() && verifying.complete(Unit)) release.await()
        }
        compose.setContent {
            DshTheme(darkTheme = false) {
                ProviderSettings(host, strings, null, false, ProviderEntry.List, onAccount = null,
                    onConfigurationChanged = { error("auxiliary edits cannot replace credentials") },
                    onBack = { error("left providers") }, currentHost = { true },
                    onAuxiliaryChanged = { confirmed += host.lastRead })
            }
        }
        await("provider-default")
        row("provider-auxiliary").performClick()
        await("auxiliary-${host.shared}-false")
        row("auxiliary-${host.shared}-false").performClick()
        try {
            compose.onNodeWithTag("engine-route-lab-alpha-model-a").performClick()
            compose.waitUntil(5_000) { verifying.isCompleted }
            compose.onNodeWithContentDescription(strings.commonBack).performClick()
            await("provider-default")
            row("provider-auxiliary").assertIsNotEnabled().assertTextContains(strings.engineProviderSaving)
            assertTrue(confirmed.isEmpty())
        } finally { release.complete(Unit) }
        compose.waitUntil(5_000) { confirmed.isNotEmpty() }
        row("provider-auxiliary").assertIsEnabled()
        assertEquals(listOf(1), confirmed.toList())
        assertEquals(1, host.writes.size)
        compose.onNodeWithTag("provider-auxiliary-settings").assertDoesNotExist()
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

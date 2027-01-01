package io.github.kouzakiumi.dsh_pocket.core.protocol

import io.github.kouzakiumi.dsh_pocket.nativeclient.ModelSelection
import kotlin.time.Duration
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class ProviderApiTest {
    @Test fun startupRetriesOnlyTheFailingReadBeforeMappingIssues(): Unit = runBlocking(HostReadDelay {}) {
        val host = Host()
        var settings = 0
        var credentials = 0
        var accounts = 0
        var writes = 0
        val cold = object : DshCarrier by host {
            override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
                when (endpoint) {
                    "settings/describe" -> if (++settings <= 3)
                        return DshRpcResult.Error(DshRemoteException("gateway/not-ready", "cold"))
                    "credentials/describe" -> if (++credentials == 1) throw DshHttpException(503, "cold")
                    "appAuth/list" -> if (++accounts == 1) throw DshHttpException(503, "starting")
                    "settings/mutate" -> { writes++; throw DshHttpException(503, "lost") }
                }
                return host.call(endpoint, args, timeout)
            }
        }
        val api = ProviderApi(cold)
        api.load()
        assertEquals(4, settings)
        assertEquals(2, credentials)
        assertEquals(2, accounts)
        val failure = runCatching {
            cold.settingsRpc("settings/mutate", JsonObject(emptyMap()), readyWhile = { true }) {}
        }.exceptionOrNull()
        assertTrue(failure is DshHttpException)
        assertEquals(1, writes)
    }

    @Test fun closedOptionalLookupRetiresTheWholeSnapshot(): Unit = runBlocking(HostReadDelay { fail("unexpected wait") }) {
        val host = Host()
        val retired = object : DshCarrier by host {
            override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
                if (endpoint == "appAuth/list") throw DshClosedException()
                return host.call(endpoint, args, timeout)
            }
        }
        val error = runCatching { ProviderApi(retired).load() }.exceptionOrNull()
        assertEquals(ProviderIssue.Offline, (error as? ProviderFailure)?.issue)
    }

    @Test fun missingSettingsAreReportedImmediately(): Unit = runBlocking(HostReadDelay { fail("unexpected wait") }) {
        val host = object : DshCarrier by Host() {
            override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?) =
                DshRpcResult.Error(DshRemoteException("gateway/method-not-found", "missing"))
        }
        val error = runCatching { ProviderApi(host).load() }.exceptionOrNull()
        assertEquals(ProviderIssue.Unsupported, (error as? ProviderFailure)?.issue)
    }

    @Test fun emptyPickerChecksOnlyPresenceAndPreservesUnknownOrReadOnlyKeys(): Unit = runBlocking {
        val host = Host()
        val api = ProviderApi(host)
        assertEquals(ProviderSetup(true, true), api.setup())
        assertEquals(listOf("settings/describe", "credentials/describe"), host.calls.map { it.first })
        host.writable = false
        assertEquals(ProviderSetup(true, false), api.setup())
        host.omitConfigured = true
        assertNull(api.setup())
        host.omitConfigured = false
        host.stored += "DEEPSEEK_API_KEY"
        assertNull(api.setup())
        host.stored.clear()
        host.saved()
        assertNull(api.setup())
        assertTrue(host.calls.all { it.first.endsWith("/describe") })
    }

    @Test fun emptyPickerReportsTransportFailureButNeverProbesAReplacedHost(): Unit = runBlocking {
        val host = Host()
        val offline = object : DshCarrier by host {
            override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
                if (endpoint == "credentials/describe") throw DshTransportException("private-host")
                return host.call(endpoint, args, timeout)
            }
        }
        val failure = runCatching { ProviderApi(offline).setup() }.exceptionOrNull()
        assertTrue(failure is ProviderFailure && !failure.message.orEmpty().contains("private-host"))
        host.calls.clear()
        assertNull(ProviderApi(host).setup { host.calls.isEmpty() })
        assertEquals(listOf("settings/describe"), host.calls.map { it.first })
    }

    private fun json(text: String) = Json.parseToJsonElement(text)
    private val route = "custom-team"
    private val ref = "CUSTOM_TEAM_API_KEY"
    private val raw = json("""{
        "displayName":"Team","api":"openai-completions","baseURL":"https://example.test/v1",
        "apiKeyEnv":"CUSTOM_TEAM_API_KEY","headers":{"X-Team":"private-header"},
        "streamIdleTimeoutMs":45000,"defaultInput":["text","image"],
        "models":[{"id":"m1","compat":{"keep":true},"reasoningEfforts":{"off":null,"high":"special","none":"bogus"}}]
    }""").jsonObject
    private val draft = ProviderDraft("Team", baseUrl = "https://example.test/v1", key = " fixture-key ",
        models = listOf(ProviderModel("m1")))

    /** Apply the actual path operations so a changed path or a missing field breaks readback. */
    private inner class Host : DshCarrier {
        override val kind = "fixture"
        override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("unary only")

        val calls = mutableListOf<Pair<String, JsonObject>>()
        val routes = mutableMapOf<String, JsonElement>()
        val inherited = mutableSetOf<String>()
        val stored = mutableSetOf<String>()
        val locked = mutableSetOf<String>()
        var revision = 4
        var writable = true
        var ignoreWrites = false
        var failKey = false
        var omitConfigured = false
        var defaults: JsonObject? = null
        var schema: JsonElement? = null
        var signedIn = true
        var authChange = false
        var afterMutation: suspend () -> Unit = {}
        var discovery: (JsonObject) -> JsonElement = { json("""[{"id":"m1"}]""") }
        var supported: (String) -> Boolean = { true }
        override fun allowsEndpoint(endpoint: String) = supported(endpoint)

        fun requests(name: String) = calls.filter { it.first == name }.map { it.second }
        fun saved() = apply { routes[route] = raw; stored += ref }
        private fun describe() = buildJsonObject {
            put("writable", writable)
            putJsonArray("namespaces") {
                add(buildJsonObject {
                    put("ns", "llm-pi-ai")
                    schema?.let { put("schema", it) }
                    put("revision", revision)
                    putJsonObject("value") { put("providers", JsonObject(routes.toMap())) }
                    putJsonObject("user") { put("providers", JsonObject(routes.toMap())) }
                    putJsonObject("base") { put("providers", JsonObject(routes.filterKeys { it in inherited })) }
                })
                defaults?.let { add(it) }
            }
        }

        private fun patch(data: JsonObject, field: String, value: JsonElement?) = JsonObject(
            if (value == null) data - field else data + (field to value),
        )

        private suspend fun write(args: JsonObject) {
            if (!ignoreWrites) for (entry in args.getValue("ops").jsonArray) {
                val op = entry.jsonObject
                val path = op.getValue("path").jsonArray.map { it.jsonPrimitive.content }
                val value = op["value"]
                if (args.text("ns") == "agent-default-model") {
                    val section = defaults!!
                    defaults = patch(section, "value", patch(section.obj("value"), path.single(), value))
                } else {
                    val id = path[1]
                    if (path.size == 4) {
                        val record = routes.getValue(id).jsonObject
                        routes[id] = patch(record, path[2], patch(record.obj(path[2]), path.last(), value))
                    } else if (path.size == 3) routes[id] = patch(routes.getValue(id).jsonObject, path.last(), value)
                    else if (value == null) routes.remove(id) else routes[id] = value
                }
            }
            revision++
            afterMutation()
        }

        override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
            calls += endpoint to args
            val value = when (endpoint) {
                "settings/describe" -> describe()
                "settings/mutate" -> { write(args); describe() }
                "credentials/describe" -> buildJsonObject {
                    args.names("refs").orEmpty().forEach { name -> putJsonObject(name) {
                        if (!omitConfigured) put("configured", name in stored)
                        put("writable", name !in locked)
                        put("value", "private-credential")
                    } }
                }
                "credentials/set" -> {
                    if (failKey) return DshRpcResult.Error(DshRemoteException("credential/rejected", "fixture-key"))
                    stored += args.text("ref")!!
                    null
                }
                "credentials/unset" -> { stored -= args.text("ref")!!; null }
                "llm/listProviders" -> buildJsonArray { routes.keys.forEach { add(buildJsonObject { put("id", it) }) } }
                "llm/listConfigurableProviders" -> JsonArray(emptyList())
                "llm/discoverModels", "llm/discoverModelsWithHeaders" -> discovery(args.obj("request"))
                "appAuth/list" -> json("""{"providers":[
                    {"id":"openai-codex","signedIn":$signedIn,"account":"${if (authChange) "new" else "old"}"},
                    {"id":"openai-siwc","signedIn":true},{"id":"unknown","signedIn":true}]}""")
                "appAuth/signOut" -> { signedIn = false; null }
                "models/catalog" -> json("""{"groups":[{"id":"openai-codex","models":[{"id":"same"}]},
                    {"id":"custom-team","models":[{"id":"m1",
                    "reasoning":{"efforts":[{"id":"low"},{"id":"high"}]}}]}]}""")
                else -> error(endpoint)
            }
            return DshRpcResult.Ok(value)
        }
    }

    private suspend fun issue(expected: ProviderIssue, block: suspend () -> Unit): ProviderFailure {
        val failure = runCatching { block() }.exceptionOrNull()
        assertTrue(failure is ProviderFailure)
        assertEquals(expected, (failure as ProviderFailure).issue)
        return failure
    }

    @Test fun loginRestoresOnlyMissingWritableCredentialsForDeclaredUnsharedRoutes(): Unit = runBlocking {
        val host = Host()
        val deep = "DEEPSEEK_API_KEY"
        fun add(id: String, name: String) {
            host.routes[id] = JsonObject(raw + ("apiKeyEnv" to JsonPrimitive(name)))
        }
        add(route, ref)
        add("custom-lan", "CUSTOM_LAN_API_KEY")
        host.stored += "CUSTOM_LAN_API_KEY"
        add("custom-lab", "CUSTOM_LAB_API_KEY")
        host.locked += "CUSTOM_LAB_API_KEY"
        add("custom-shared", "CUSTOM_SHARED_API_KEY")
        add("alias", "CUSTOM_SHARED_API_KEY")
        add("unrelated", "SSH_AUTH_SOCK")
        val keys = mapOf(null to "fixture-main", route to "fixture-team", "custom-gone" to "fixture-orphan")
        val reads = mutableListOf<String?>()
        suspend fun restore() = ProviderApi(host).restoreLocalKeys({ true }, { reads.add(it); keys[it] }, {
            it.ref == ref && it.route == route && it.baseUrl == draft.baseUrl && it.headers["X-Team"] == "private-header"
        })
        assertEquals(2, restore())
        assertEquals(listOf(null, route), reads)
        assertEquals(listOf(deep, ref), host.requests("credentials/set").map { it.text("ref") })
        assertEquals(setOf(deep, ref, "CUSTOM_LAN_API_KEY"), host.stored)
        assertEquals(0, restore())
        assertEquals(2, reads.size)
        assertTrue(host.calls.none { it.first == "credentials/unset" || it.first == "settings/mutate" })
        assertTrue(host.calls.filter { it.first != "credentials/set" }.none { "fixture-" in it.second.toString() })
    }

    @Test fun changedLoginDestinationOrConcurrentEditRetiresTheRestoration(): Unit = runBlocking {
        val deep = "DEEPSEEK_API_KEY"
        for (case in listOf("logout", "target", "binding", "saved", "bad-record", "rejected")) {
            val host = Host().apply {
                routes[route] = raw
                stored += deep
                failKey = case == "rejected"
            }
            var live = true
            val count = ProviderApi(host).restoreLocalKeys({ live }, { id ->
                assertEquals(route, id)
                when (case) {
                    "logout" -> live = false
                    "target" -> host.routes[route] = JsonObject(raw + ("baseURL" to JsonPrimitive("https://other.test")))
                    "saved" -> host.stored += ref
                    "bad-record" -> error("isolated test fixture")
                }
                "fixture-token"
            }, { case != "binding" })
            assertEquals(0, count)
            assertEquals(if (case == "rejected") 1 else 0, host.requests("credentials/set").size)
        }
    }

    @Test fun noLoginOrNoWriteCapabilityLeavesVaultClosedAndMalformedRowsAreNotMissing(): Unit = runBlocking {
        for (live in listOf(true, false)) {
            val host = Host().apply { supported = { it != "credentials/set" || !live } }
            assertEquals(0, ProviderApi(host).restoreLocalKeys({ live }, { error("no read") }, { false }))
            assertTrue(host.calls.isEmpty())
        }
        val host = Host().apply { omitConfigured = true }
        var reads = 0
        assertEquals(0, ProviderApi(host).restoreLocalKeys({ true }, { reads++; "fixture" }, { true }))
        assertEquals(0, reads)
        assertTrue(host.requests("credentials/set").isEmpty())
    }

    @Test fun geminiUsesOnlyAdvertisedProtocolAndFiveWireNamesAcrossAProtocolChange(): Unit = runBlocking {
        val host = Host().saved()
        val api = ProviderApi(host)
        val changed = draft.copy(protocol = ProviderProtocol.Gemini, baseUrl = "https://example.test/models/",
            models = listOf(ProviderModel("m1", efforts = providerEfforts.toSet())))
        val legacy = api.load()
        assertFalse(legacy.supportsGemini)
        issue(ProviderIssue.Unsupported) { api.discover(legacy, null, changed) }
        issue(ProviderIssue.Unsupported) { api.save(legacy, route, changed) }
        assertTrue(host.requests("llm/discoverModels").isEmpty())
        host.schema = json("""{"uid":0,"refs":{
            "0":{"type":"object","dict":{"providers":1}},"1":{"type":"dict","inner":2},
            "2":{"type":"transform","inner":3},"3":{"type":"object","dict":{"api":4}},
            "4":{"type":"union","list":[5,6]},"5":{"type":"const","value":"openai-completions"},
            "6":{"type":"const","value":"google-generative-ai"}
        }}""")
        val supported = api.load()
        assertTrue(supported.supportsGemini)
        host.discovery = { throw DshRemoteException("llm/rejected", "answered 404") }
        issue(ProviderIssue.DiscoveryMissing) { api.discover(supported, null, changed) }
        val request = host.requests("llm/discoverModels").single().obj("request")
        assertEquals("google-generative-ai", request.text("api"))
        assertEquals("https://example.test", request.text("baseURL"))
        val schema = host.schema
        host.schema = json("""{"uid":1,"refs":{"1":{"type":"lazy","inner":1}}}""")
        issue(ProviderIssue.Unsupported) { api.save(supported, route, changed) }
        assertTrue(host.requests("settings/mutate").isEmpty())
        host.schema = schema
        api.save(supported, route, changed)
        val saved = host.routes.getValue(route).jsonObject.getValue("models").jsonArray.single().jsonObject
        assertEquals(JsonPrimitive(true), saved.obj("compat")["keep"])
        assertEquals(json("""{"minimal":"minimal","low":"low","medium":"medium","high":"high","xhigh":"xhigh"}"""),
            saved["reasoningEfforts"])
    }

    @Test fun createNormalizesAndIsolatesSecretFromRevisionedSettings(): Unit = runBlocking {
        val host = Host()
        val api = ProviderApi(host)
        val id = api.save(api.load(), null, draft.copy(baseUrl = " https://example.test/v1/chat/completions// "))
        assertEquals(route, id)
        val mutation = host.requests("settings/mutate").single()
        assertEquals("llm-pi-ai", mutation.text("ns"))
        assertEquals(4L, mutation["expectedRevision"]?.jsonPrimitive?.long)
        val op = mutation.getValue("ops").jsonArray.single().jsonObject
        assertEquals(listOf("providers", route), op.names("path"))
        assertEquals("https://example.test/v1", op.obj("value").text("baseURL"))
        assertEquals(ref, op.obj("value").text("apiKeyEnv"))
        assertFalse(mutation.toString().contains("fixture-key"))
        assertFalse(draft.toString().contains("fixture-key"))
        val credential = host.requests("credentials/set").single()
        assertEquals(ref, credential.text("ref"))
        assertEquals("fixture-key", credential.text("value"))
        assertTrue(host.calls.indexOf("settings/mutate" to mutation) < host.calls.indexOf("credentials/set" to credential))
    }

    @Test fun readAndEditNeverSurfaceCredentialsOrReplaceUnknownFields(): Unit = runBlocking {
        val host = Host().saved()
        host.routes["openai-codex"] = json("""{"displayName":"Subscription"}""")
        val api = ProviderApi(host)
        val initial = api.load()
        val profile = initial.profiles.single()
        assertEquals(ProviderHealth.Ready, profile.health)
        assertTrue(profile.acceptsImages)
        assertFalse(initial.toString().contains("private-"))
        assertFalse(initial.toString().contains(ref))
        assertEquals(listOf("X-Team"), profile.headerNames)
        val model = profile.models.single()
        assertEquals(setOf("off", "high"), model.efforts)
        api.save(initial, route, profile.draft().copy(models = listOf(model.copy(contextWindow = 64000))))
        val operation = host.requests("settings/mutate").single().getValue("ops").jsonArray.single().jsonObject
        assertEquals(listOf("providers", route, "models"), operation.names("path"))
        val saved = operation.getValue("value").jsonArray.single().jsonObject
        assertEquals(JsonPrimitive(true), saved.obj("compat")["keep"])
        assertEquals(json("""{"off":null,"high":"special"}"""), saved["reasoningEfforts"])
        assertTrue(host.requests("credentials/set").isEmpty())
        assertEquals(raw["headers"], host.routes.getValue(route).jsonObject["headers"])
    }

    @Test fun conflictsAndUnconfirmedWritesNeverDispatchTheCredential(): Unit = runBlocking {
        val host = Host()
        val api = ProviderApi(host)
        val initial = api.load()
        host.revision++
        issue(ProviderIssue.Conflict) { api.save(initial, null, draft) }
        assertTrue(host.requests("settings/mutate").isEmpty())
        host.ignoreWrites = true
        issue(ProviderIssue.ConfirmFailed) { api.save(api.load(), null, draft) }
        assertTrue(host.requests("credentials/set").isEmpty())
        host.writable = false
        issue(ProviderIssue.ReadOnly) { api.save(api.load(), null, draft) }
        assertEquals(1, host.requests("settings/mutate").size)
    }

    @Test fun evenSameRevisionSameRouteSnapshotsCannotCrossConnectionsOrRetargetAKey(): Unit = runBlocking {
        val first = Host().saved()
        val api = ProviderApi(first)
        val before = api.load()
        val other = Host().saved()
        val next = ProviderApi(other)
        issue(ProviderIssue.Conflict) { next.save(before, route, draft) }
        issue(ProviderIssue.Conflict) { next.discover(before, null, draft) }
        issue(ProviderIssue.Conflict) { next.deepSeek(before, "fixture-key") }
        issue(ProviderIssue.Conflict) { next.subscriptions.signOut(before.subscriptions.single()) }
        assertTrue(other.calls.isEmpty())
        first.routes[route] = JsonObject(raw + ("baseURL" to JsonPrimitive("https://other.test")))
        issue(ProviderIssue.Conflict) { api.discover(before, route, before.profile(route)!!.draft()) }
        first.routes[route] = JsonObject(raw + ("apiKeyEnv" to JsonPrimitive("OTHER_KEY")))
        issue(ProviderIssue.Conflict) { api.remove(before, route) }
        assertTrue(first.requests("settings/mutate").isEmpty())
        assertTrue(first.requests("llm/discoverModels").isEmpty())
    }

    @Test fun partialSaveRetriesOnlyTheMissingCredential(): Unit = runBlocking {
        val host = Host().apply { failKey = true }
        val api = ProviderApi(host)
        val partial = issue(ProviderIssue.KeyWrite) { api.save(api.load(), null, draft) }
        assertEquals(route, partial.savedRoute)
        assertFalse(partial.toString().contains("fixture-key"))
        assertNull(partial.cause)
        host.failKey = false
        val current = api.load()
        assertEquals(ProviderHealth.MissingKey, current.profile(route)?.health)
        api.save(current, route, draft)
        assertEquals(1, host.requests("settings/mutate").size)
        assertEquals(2, host.requests("credentials/set").size)
        assertEquals(setOf(route), host.routes.keys)
    }

    @Test fun discoveryRetriesOnlyBareOpenAi404AndKeepsAllHeaders(): Unit = runBlocking {
        val host = Host().apply {
            discovery = {
                if (it.text("baseURL") == "https://example.test") throw DshRemoteException("llm/rejected", "answered 404")
                json("""[{"id":"second","contextWindow":131072,"inputModalities":["text","image"]},
                    {"id":"second"},{"id":""},{"id":"third"}]""")
            }
        }
        val api = ProviderApi(host)
        val result = api.discover(api.load(), null, draft.copy(
            baseUrl = "https://example.test", headers = listOf(ProviderHeader("X-Team", "value")),
        ))
        assertEquals(listOf("second", "third"), result.models.map { it.id })
        assertEquals(131072, result.models.first().contextWindow)
        assertEquals("https://example.test/v1", result.baseUrl)
        val requests = host.requests("llm/discoverModelsWithHeaders")
        assertEquals(2, requests.size)
        requests.forEach {
            assertEquals(json("""[{"name":"X-Team","value":"value"}]"""), it.obj("request")["headers"])
            assertFalse(it.obj("request").containsKey("provider"))
        }
        host.supported = { it != "llm/discoverModelsWithHeaders" }
        issue(ProviderIssue.HeaderUnsupported) {
            api.discover(api.load(), null, draft.copy(headers = listOf(ProviderHeader("X-Team", "value"))))
        }
        assertTrue(host.requests("llm/discoverModels").isEmpty())
    }

    @Test fun changedAddressCannotReuseStoredSecretsEvenDuringDiscovery(): Unit = runBlocking {
        val host = Host().saved()
        val api = ProviderApi(host)
        val snapshot = api.load()
        val saved = snapshot.profile(route)!!.draft()
        api.discover(snapshot, route, saved)
        val original = host.requests("llm/discoverModels").single().obj("request")
        assertEquals(route, original.text("provider"))
        assertFalse("apiKey" in original || "headers" in original)
        val moved = saved.copy(baseUrl = "https://changed.test")
        issue(ProviderIssue.KeyRequired) { api.discover(snapshot, route, moved) }
        issue(ProviderIssue.KeyRequired) { api.save(snapshot, route, moved) }
        issue(ProviderIssue.HeaderTarget) { api.discover(snapshot, route, moved.copy(key = "replacement")) }
        val updated = moved.copy(key = "replacement", headers = emptyList())
        api.discover(snapshot, route, updated)
        val request = host.requests("llm/discoverModelsWithHeaders").single().obj("request")
        assertFalse("provider" in request)
        assertEquals(JsonArray(emptyList()), request["headers"])
        api.save(snapshot, route, updated)
        assertNotEquals(ref, host.requests("credentials/set").single().text("ref"))
    }

    @Test fun deleteOnlyCleansAnExclusiveWritableManagedKeyAfterReadback(): Unit = runBlocking {
        for (case in listOf("shared", "environment", "inherited", "external", "raced", "new-key", "removed")) {
            val host = Host().saved()
            when (case) {
                "shared" -> host.routes["custom-other"] = raw
                "environment" -> host.locked += ref
                "inherited" -> host.inherited += route
                "external" -> host.routes[route] = JsonObject(raw + ("apiKeyEnv" to JsonPrimitive("EXTERNAL")))
                "raced" -> host.afterMutation = { host.routes["custom-other"] = raw }
                "new-key" -> { host.stored.clear(); host.afterMutation = { host.stored += ref } }
            }
            val api = ProviderApi(host)
            val snapshot = api.load()
            if (case == "inherited") {
                issue(ProviderIssue.ReadOnly) { api.remove(snapshot, route) }
                assertTrue(host.requests("settings/mutate").isEmpty())
            } else {
                api.remove(snapshot, route)
                assertFalse(route in host.routes)
            }
            assertEquals(case, if (case == "removed") 1 else 0, host.requests("credentials/unset").size)
        }
    }

    @Test fun cancellationDuringNonCooperativeWriteCannotStartCredentialCleanup(): Unit = runBlocking {
        val host = Host().saved()
        val api = ProviderApi(host)
        val snapshot = api.load()
        val pending = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        host.afterMutation = { withContext(NonCancellable) { pending.complete(Unit); resume.await() } }
        val job = launch { api.remove(snapshot, route) }
        withTimeout(2_000) { pending.await() }
        job.cancel()
        resume.complete(Unit)
        job.join()
        assertTrue(host.requests("credentials/unset").isEmpty())
        assertEquals("settings/mutate", host.calls.last().first)
    }

    private fun defaults() = json("""{
        "ns":"agent-default-model","revision":6,"value":{"provider":"custom-team","model":"m1",
        "reasoningEffort":"low","rememberLastSelection":true},
        "schema":{"uid":0,"refs":{"0":{"type":"object","dict":{"provider":1,"model":1,"reasoningEffort":1,
        "rememberLastSelection":2}},"1":{"type":"string"},"2":{"type":"boolean"}}}
    }""").jsonObject

    @Test fun defaultsWriteOneAtomicSelectionAndVerifyResolvedReadback(): Unit = runBlocking {
        val host = Host().saved().apply { defaults = this@ProviderApiTest.defaults() }
        val api = ProviderApi(host)
        val selected = ModelSelection(route, "m1", "high")
        val first = api.load()
        issue(ProviderIssue.SelectionUnavailable) { api.saveDefault(first, selected.copy(reasoningEffort = "max"), false) }
        assertTrue(host.requests("settings/mutate").isEmpty())
        api.saveDefault(first, selected, false)
        val request = host.requests("settings/mutate").single()
        assertEquals("agent-default-model", request.text("ns"))
        assertEquals(JsonPrimitive(6), request["expectedRevision"])
        assertEquals(listOf("provider", "model", "reasoningEffort", "rememberLastSelection"),
            request.getValue("ops").jsonArray.map { it.jsonObject.names("path")!!.single() })
        assertEquals(selected, api.load().defaults?.selection)
        host.ignoreWrites = true
        issue(ProviderIssue.DefaultsUnconfirmed) { api.saveDefault(api.load(), selected, true) }
        val schema = defaults().toString().replace("\"type\":\"string\"", "\"type\":\"string\",\"meta\":{\"disabled\":true}")
        assertFalse(readProviderDefaults(json(schema).jsonObject, true)!!.writable)
        val inherited = first.defaults!!.copy(inheritedEffort = true)
        issue(ProviderIssue.InheritedEffort) {
            defaultProviderOps(inherited, first.catalog!!, selected.copy(reasoningEffort = null), false)
        }
    }

    @Test fun subscriptionVisibilitySignOutAndOverridePreservation(): Unit = runBlocking {
        val host = Host()
        host.routes["openai-codex"] = json("""{"modelOverrides":{"same":{
            "contextWindow":65536,"maxTokens":2000,"compat":{"keep":true}
        }}}""")
        assertTrue(ProviderApi(host, workOnly = true).load().subscriptions.isEmpty())
        assertTrue(host.requests("appAuth/list").isEmpty())
        val api = ProviderApi(host)
        val snapshot = api.load()
        assertTrue(snapshot.profiles.isEmpty())
        val row = snapshot.subscriptions.single()
        assertEquals("openai-codex", row.id)
        assertEquals(65536, row.contexts?.get("same"))
        api.saveContext(snapshot, row, "same", 128000)
        val first = host.requests("settings/mutate").single().getValue("ops").jsonArray.single().jsonObject
        assertEquals(listOf("providers", row.id, "modelOverrides", "same"), first.names("path"))
        assertEquals(JsonPrimitive(128000), first.obj("value")["contextWindow"])
        val updated = api.load()
        api.saveContext(updated, updated.subscriptions.single(), "same", null)
        val retained = host.routes.getValue(row.id).jsonObject.obj("modelOverrides").obj("same")
        assertEquals(json("""{"maxTokens":2000,"compat":{"keep":true}}"""), retained)
        host.authChange = true
        issue(ProviderIssue.Conflict) { api.subscriptions.signOut(row) }
        assertTrue(host.requests("appAuth/signOut").isEmpty())
        api.subscriptions.signOut(api.load().subscriptions.single())
        assertEquals("openai-codex", host.requests("appAuth/signOut").single().text("provider"))
        assertFalse(host.signedIn)
    }

    @Test fun deepSeekReadsOnlyStatusAndRefusesEnvironmentOwnedChanges(): Unit = runBlocking {
        val host = Host()
        val api = ProviderApi(host)
        api.deepSeek(api.load(), "fixture-key")
        assertEquals("DEEPSEEK_API_KEY", host.requests("credentials/set").single().text("ref"))
        val before = api.load()
        host.locked += "DEEPSEEK_API_KEY"
        issue(ProviderIssue.KeyLocked) { api.deepSeek(before, null) }
        assertTrue(host.requests("credentials/unset").isEmpty())
        host.locked.clear()
        api.deepSeek(api.load(), null)
        assertTrue(host.stored.isEmpty())
    }

    @Test fun reservedHeadersKeysAndMalformedAddressesAreRejected() {
        assertEquals("custom-team-2", newProviderId("", "https://api.team.test", setOf(route)))
        assertEquals("https://messages", ProviderProtocol.Anthropic.normalize("https://messages/v1/messages/"))
        for (url in listOf("https://key@service.test", "ftp://service.test", "https://service.test?key=abc", "no url")) {
            assertTrue(runCatching { ProviderProtocol.Completions.normalize(url) }.isFailure)
        }
        for (key in listOf("", "API_KEY=value", "'abc'", "bad\u0001", "🔑")) {
            assertTrue(runCatching { normalizeProviderKey(key, true) }.isFailure)
        }
        for (entries in listOf(
            listOf(ProviderHeader("x", "ok"), ProviderHeader("X", "duplicate")),
            listOf(ProviderHeader("user-Agent", "not allowed")),
            listOf(ProviderHeader("x", "bad\r\nvalue")),
        )) assertTrue(runCatching { resolveProviderHeaders(entries, JsonObject(emptyMap()), true) }.isFailure)
    }
}

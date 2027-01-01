package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import java.io.File
import kotlin.time.Duration
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

private fun fixture(path: String): JsonObject {
    var folder: File? = File("").absoluteFile
    while (folder != null) {
        val source = File(folder, path)
        if (source.isFile) return Json.parseToJsonElement(source.readText()).jsonObject
        folder = folder.parentFile
    }
    error("Missing settings fixture $path")
}

private fun schemaFixture(name: String) = fixture("app/test/engine_settings/fixtures/schemastery-$name.json")

private class SettingsPeer : DshCarrier {
    override val kind = "fixture"
    val sections = fixture("packages/dsh_client/test/fixtures/settings_describe.json")["namespaces"]!!.jsonArray
        .map { it.jsonObject }.associateBy { it.getValue("ns").jsonPrimitive.content }.toMutableMap()
    val mutations = mutableListOf<JsonObject>()
    val credentials = mutableSetOf<String>()
    var secretCalls = 0
    var environment = false
    var writable = true
    var restricted = emptySet<String>()
    var conflict: String? = null
    var ignoreWrite = false
    var reject = false
    var afterRead: (() -> Unit)? = null
    var afterMutation: (() -> Unit)? = null
    var offerModels = true
    var afterModels: (() -> Unit)? = null

    override fun allowsEndpoint(endpoint: String) = endpoint !in restricted
    override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("No conversation link")

    fun change(ns: String, field: String, input: JsonElement?) {
        val section = sections.getValue(ns)
        val values = section.getValue("value").jsonObject.toMutableMap()
        val user = section["user"]?.jsonObject.orEmpty().toMutableMap()
        if (input != null) {
            values[field] = input
            user[field] = input
        } else {
            user.remove(field)
            val inherited = section["base"]?.jsonObject?.get(field)
            if (inherited == null) values.remove(field) else values[field] = inherited
        }
        sections[ns] = JsonObject(section + mapOf(
            "value" to JsonObject(values), "user" to JsonObject(user),
            "revision" to JsonPrimitive(section.getValue("revision").jsonPrimitive.long + 1),
        ))
    }

    override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
        check(allowsEndpoint(endpoint))
        val reply = when (endpoint) {
            "settings/describe" -> buildJsonObject {
                put("writable", writable)
                put("namespaces", JsonArray(sections.values.toList()))
            }.also { afterRead?.invoke() }
            "credentials/describe" -> buildJsonObject {
                for (ref in args.getValue("refs").jsonArray) {
                    val id = ref.jsonPrimitive.content
                    putJsonObject(id) {
                        put("configured", environment || id in credentials)
                        put("writable", true)
                        put("source", if (environment) "env" else "file")
                    }
                }
            }
            "credentials/set", "credentials/unset" -> {
                secretCalls++
                val key = args.getValue("ref").jsonPrimitive.content
                if (endpoint.endsWith("/set")) {
                    check(args.getValue("value") == JsonPrimitive("fixture-secret"))
                    credentials.add(key)
                } else credentials.remove(key)
                JsonNull
            }
            "settings/mutate" -> {
                val ns = args.getValue("ns").jsonPrimitive.content
                val before = sections.getValue(ns)
                assertEquals(before["revision"], args["expectedRevision"])
                mutations.add(args)
                conflict?.let {
                    conflict = null
                    change(ns, it, JsonPrimitive(5))
                    return DshRpcResult.Error(DshRemoteException("settings/conflict", "conflict"))
                }
                if (reject) return DshRpcResult.Error(DshRemoteException("settings/rejected", "fixture-secret"))
                if (!ignoreWrite) for (operation in args.getValue("ops").jsonArray) {
                    val op = operation.jsonObject
                    val key = op.getValue("path").jsonArray.single().jsonPrimitive.content
                    if (ns == "custom" && key == "apiKey") {
                        val slot = buildJsonObject {
                            put("path", op.getValue("path"))
                            put("set", "value" in op)
                        }
                        sections[ns] = JsonObject(before + ("secrets" to JsonArray(listOf(slot))))
                    } else change(ns, key, op["value"])
                }
                afterMutation?.invoke()
                sections.getValue(ns)
            }
            "models/catalog" -> Json.parseToJsonElement(if (offerModels) {
                """{"groups":[{"id":"p","models":[{"id":"m","name":"Model"}]}]}"""
            } else """{"groups":[]}""").also { afterModels?.invoke() }
            else -> error("Unexpected endpoint $endpoint")
        }
        return DshRpcResult.Ok(reply)
    }
}

class EngineSettingsLogicTest {
    @Test fun auxiliaryModelReplacementClearsOnlyItsOwnEffortAndAnEffortEditKeepsTheRoute() {
        val route = buildJsonObject { put("provider", "p"); put("model", "m") }
        val ops = auxiliaryEdits(false, route).map { it.wire() }
        assertEquals(Json.parseToJsonElement("""[
            {"op":"set","path":["model"],"value":{"provider":"p","model":"m"}},
            {"op":"unset","path":["reasoningEffort"]}
        ]""").jsonArray, ops)
        assertEquals(Json.parseToJsonElement("""{"op":"set","path":["reasoningEffort"],"value":"low"}"""),
            auxiliaryEdits(true, JsonPrimitive("low")).single().wire())
        assertEquals(Json.parseToJsonElement("""{"op":"unset","path":["reasoningEffort"]}"""),
            auxiliaryEdits(true, null).single().wire())
    }

    private val peer = SettingsPeer()
    private val api = EngineSettingsApi(peer, "en")

    @Test fun uploadModulesCannotReappearInGeneratedSettingsOrOrdinaryEdits(): Unit = runBlocking {
        val logger = peer.sections.getValue(SESSION_LOG_NS)
        val blocked = listOf(SESSION_LOG_NS, "session-telemetry-otel", "desktop-product-telemetry", "product-analytics",
            "client-product-analytics", "product-telemetry-otel", "host-product-telemetry-otel",
            "ui-settings-session-log", "client-ui-settings-session-log", "plugin-package-inventory-deepseek")
        val keep = listOf("session-log-download", "session-log-export", "usage", "custom-analytics")
        for (ns in blocked + keep) peer.sections[ns] = JsonObject(logger + ("ns" to JsonPrimitive(ns)))
        val local = EngineSettingsApi(peer, "en", local = true)
        val settings = local.load()
        assertTrue(blocked.none { it in settings.sections })
        assertTrue(keep.all { it in settings.sections })
        assertFalse(SESSION_LOG_NS in enginePages.getValue("general"))
        assertFalse(SESSION_LOG_NS in api.load().sections)
        val scope = setOf(SESSION_LOG_NS)
        assertTrue(EngineSettingsApi(peer, "en", local = true, scoped = scope).load().sections.isEmpty())
        val enable = listOf(EngineChange("enabled", JsonPrimitive(true)))
        fails(EngineIssue.ReadOnly) { local.save(settings, SESSION_LOG_NS, enable) }
        // Do not convert explicit opt-out to an unset even if the current default is false.
        peer.sections[SESSION_LOG_NS] = JsonObject(logger + mapOf(
            "base" to buildJsonObject { put("enabled", false) }, "user" to buildJsonObject { put("enabled", true) },
        ))
        val remote = EngineSettingsApi(peer, "en", scoped = scope)
        val before = remote.load()
        assertTrue(before.sections.getValue(SESSION_LOG_NS).enabled("enabled"))
        fails(EngineIssue.ReadOnly) { remote.save(before, SESSION_LOG_NS, enable) }
        fails(EngineIssue.ReadOnly) { remote.save(before, SESSION_LOG_NS, listOf(EngineChange("enabled", null))) }
        assertTrue(peer.mutations.isEmpty())
        val after = remote.save(before, SESSION_LOG_NS, listOf(EngineChange("enabled", JsonPrimitive(false))))
        assertFalse(after.sections.getValue(SESSION_LOG_NS).enabled("enabled"))
        fails(EngineIssue.ReadOnly) { remote.save(after, SESSION_LOG_NS, enable) }
        assertEquals(1, peer.mutations.size)
        assertEquals(JsonPrimitive(false), peer.mutations.single().getValue("ops").jsonArray.single().jsonObject["value"])
    }

    private fun interrupted(endpoint: String) = DshTransportException(endpoint, java.io.EOFException())

    @Test fun settingsAndCatalogRecoverIndependentlyOnColdStart(): Unit = runBlocking(HostReadDelay {}) {
        var reads = 0
        var catalogs = 0
        peer.afterRead = { if (++reads <= 3) throw DshHttpException(502, "cold") }
        peer.afterModels = { if (++catalogs == 1) throw DshRemoteException("gateway/service-unavailable", "cold") }
        assertTrue("subagent" in api.load().sections)
        assertEquals("m", api.models().models.single().id)
        assertEquals(4, reads)
        assertEquals(2, catalogs)
        assertTrue(peer.mutations.isEmpty())
    }

    @Test fun retirementDuringBackoffStopsTheSettingsRead(): Unit = runBlocking(HostReadDelay { api.retire() }) {
        var reads = 0
        peer.afterRead = { reads++; throw DshHttpException(503, "cold") }
        fails(EngineIssue.Host) { api.load() }
        assertEquals(1, reads)
    }

    @Test fun modelRetryRechecksBothTheLoginAndItsAdvertisedCapabilities(): Unit = runBlocking {
        for (retire in listOf(true, false)) {
            var requests = 0
            var current = true
            val carrier = SettingsPeer()
            val api = EngineSettingsApi(carrier, "en") { current }
            carrier.afterModels = {
                requests++
                if (retire) current = false else carrier.restricted = setOf("models/catalog")
                throw interrupted("models/catalog")
            }
            val failure = runCatching { api.models() }.exceptionOrNull()
            if (retire) assertEquals(EngineIssue.Host, (failure as? EngineFailure)?.issue)
            else assertTrue(failure is DshCarrierRefusedException)
            assertEquals(1, requests)
        }
    }

    @Test fun aTruncatedSettingsSnapshotIsReadAgainOnlyOnce(): Unit = runBlocking {
        var reads = 0
        peer.afterRead = { if (++reads == 1) throw interrupted("settings/describe") }
        assertTrue("subagent" in api.load().sections)
        assertEquals(2, reads)

        reads = 0
        peer.afterRead = { if (++reads <= 2) throw interrupted("settings/describe") }
        assertTrue(runCatching { api.load() }.exceptionOrNull() is DshTransportException)
        assertEquals(2, reads)
    }

    @Test fun interruptedSettingsReadCannotRetryUnderANewLogin(): Unit = runBlocking {
        var current = true
        val original = EngineSettingsApi(peer, "en", current = { current })
        var reads = 0
        peer.afterRead = {
            reads++
            current = false
            throw interrupted("settings/describe")
        }
        fails(EngineIssue.Host) { original.load() }
        assertEquals(1, reads)
    }

    @Test fun losingAMutationReplyDoesNotReplayAnAcceptedSettingsWrite(): Unit = runBlocking {
        peer.afterMutation = { throw interrupted("settings/mutate") }
        val edits = listOf(EngineChange("maxDepth", JsonPrimitive(3)))
        fails(EngineIssue.Unconfirmed) { api.save(api.load(), "subagent", edits) }
        assertEquals(1, peer.mutations.size)
        assertEquals(JsonPrimitive(3), peer.sections.getValue("subagent").getValue("user").jsonObject["maxDepth"])
    }

    @Test fun interruptedReadbackRetriesOnlyTheConfirmation(): Unit = runBlocking {
        var confirmations = 0
        peer.afterRead = {
            if (peer.mutations.isNotEmpty() && ++confirmations == 1) throw interrupted("settings/describe")
        }
        val after = api.save(api.load(), "subagent", listOf(EngineChange("maxDepth", JsonPrimitive(3))))
        assertEquals(JsonPrimitive(3), after.sections.getValue("subagent")["maxDepth"]?.user)
        assertEquals(2, confirmations)
        assertEquals(1, peer.mutations.size)
    }

    @Test fun busyPreferenceRecoversWithoutReadingCredentials(): Unit = runBlocking(HostReadDelay {}) {
        var reads = 0
        peer.afterRead = { if (++reads == 1) throw DshHttpException(503, "cold") }
        peer.change("ui-conversation", "busyEnter", JsonPrimitive("steer"))
        assertTrue(api.busySteer())
        assertEquals(2, reads)
        assertEquals(0, peer.secretCalls)
        assertTrue(peer.mutations.isEmpty())
    }

    @Test fun agentBusyModeReadsOnlyTheExplicitHostChoiceAndDropsReplacedHosts(): Unit = runBlocking {
        assertFalse(api.busySteer())
        peer.change("ui-conversation", "busyEnter", JsonPrimitive("steer"))
        assertTrue(api.busySteer())
        assertTrue(peer.mutations.isEmpty())
        assertEquals(0, peer.secretCalls)
        peer.afterRead = { api.retire() }
        fails(EngineIssue.Host) { api.busySteer() }
        assertFalse(EngineSettingsApi(SettingsPeer(), "en").busySteer())
    }

    private suspend fun fails(issue: EngineIssue, block: suspend () -> Unit) {
        val failure = runCatching { block() }.exceptionOrNull()
        assertTrue(failure is EngineFailure)
        assertEquals(issue, (failure as EngineFailure).issue)
        assertFalse(failure.message.orEmpty().contains("fixture-secret"))
    }

    @Test fun renamedMediaPluginKeepsExtensionsAndRejectsStaleKeyTargets(): Unit = runBlocking {
        val source = fixture("app/test/media/fixtures/settings_describe_media_m0.json")
            .getValue("namespaces").jsonArray.single().jsonObject
        val ns = "studio"
        peer.sections[ns] = JsonObject(source + ("ns" to JsonPrimitive(ns)))
        val row = source.getValue("value").jsonObject.getValue("services").jsonArray.single().jsonObject
        val office = JsonObject(row + mapOf("models" to JsonPrimitive("gpt-image-2"), "extension" to JsonPrimitive(7)))
        peer.change(ns, "services", JsonArray(listOf(office)))
        assertNull(api.load().sections[ns])
        val media = EngineSettingsApi(peer, "en", mediaOnly = true)
        val original = media.load()
        val service = original.mediaPlugins().single().services.single()
        val saved = media.saveSecret(original, ns, service.keyPath, "fixture-secret")
        val plugin = saved.mediaPlugins().single()
        val choice = generationModels(listOf(plugin)).single()
        assertEquals("〔生成图像 · 1:1 · 2 张 · GPT Image 2〈office/gpt-image-2〉〕", choice.selection("1:1", 2, null).header)
        val moved = service.copy(baseUrl = "https://example.test:9443/v1")
        assertEquals("https://example.test:9443/v1/images/generations", moved.requestPreview(plugin.catalog))
        assertNull(moved.requestPreview(Json.parseToJsonElement(
            """{"profiles":{"openai-gpt-image":{"path":"//other.test/path"}}}"""
        ).jsonObject))
        assertEquals(listOf("https://api.openai.com"), moved.confirmOrigins(service, plugin.services, "?"))
        media.save(saved, ns, listOf(plugin.save(moved)))
        val mutation = peer.mutations.single()
        assertTrue("fixture-secret" !in mutation.toString())
        val changed = mutation.getValue("ops").jsonArray.single().jsonObject.getValue("value").jsonArray.single()
        assertEquals(JsonPrimitive(7), changed.jsonObject["extension"])
        fails(EngineIssue.Target) { media.saveSecret(saved, ns, service.keyPath, null) }
        assertEquals(1, peer.secretCalls)
    }

    @Test fun realDescriptionResolvesLayersAndKeepsProviderAndPermissionOwnersSeparate(): Unit = runBlocking {
        val data = api.load()
        assertTrue(listOf("web", "subagent", "ui-chat", "plugin-market", "cot-translation").all { it in data.sections })
        assertTrue(setOf("llm-pi-ai", "llm-deepseek", "permission", "agent-default-model").none { it in data.sections })
        val shell = data.sections.getValue(data.shell)
        val timeout = checkNotNull(shell["timeoutMs"])
        assertEquals("60", timeout.spec.input(timeout.value, timeout.name))
        assertTrue(sameEngineValue(JsonPrimitive(1250), timeout.spec.parse("1.25", timeout.name)))
        val search = data.sections.getValue(MESSAGES_SEARCH)
        assertEquals(SHARED_MODEL_KEY, search["apiKey"]?.credential)
        assertNull(search["apiKeyEnv"])
        assertNull(search["apiKey"]?.current)
        assertFalse(data.configured(checkNotNull(search["apiKey"])))
        assertEquals(EngineKind.Choice, data.sections.getValue("ui-chat")["transcriptView"]?.spec?.kind)
    }

    @Test fun schemasteryValidationUsesStoredUnitsOffsetsAndUtf16() {
        for ((name, fixture) in schemaFixture("validation")) {
            val row = fixture.jsonObject
            val spec = EngineSchema(row.getValue("schema").jsonObject, "en").read()
            for (test in row.getValue("cases").jsonArray) {
                val item = test.jsonObject
                assertEquals(name, item.getValue("valid").jsonPrimitive.boolean, spec.accepts(item.getValue("value")))
            }
        }
        val roles = EngineSchema(schemaFixture("roles"), "en").read().members
        assertEquals(EngineKind.Hidden, roles.getValue("hidden").kind)
        assertEquals(EngineKind.Secret, roles.getValue("password").kind)
        assertTrue(roles.getValue("disabled").disabled)
        assertEquals("textarea", roles.getValue("transformed").role)
        val percent = roles.getValue("opacity")
        assertTrue(sameEngineValue(JsonPrimitive(0.25), percent.parse("25", "opacity")))
        assertThrows(EngineFailure::class.java) { percent.parse("25.5", "opacity") }
    }

    @Test fun sequenceDraftPreservesExtraEntriesAndUnknownBits() {
        val fields = EngineSchema(schemaFixture("sequence"), "en").read().members
        val tuple = EngineDraft(fields.getValue("tuple"), "tuple", Json.parseToJsonElement("""["name",2,true,"fast","tail"]"""))
        tuple.parts[0].text = "edited"
        assertEquals(Json.parseToJsonElement("""["edited",2,true,"fast","tail"]"""), tuple.value())
        val list = EngineDraft(fields.getValue("toggles"), "toggles", JsonArray(emptyList()))
        assertThrows(EngineFailure::class.java) { list.value() }
        list.append(JsonPrimitive(true))
        assertEquals(Json.parseToJsonElement("[true]"), list.value())
        val any = EngineDraft(fields.getValue("data"), "data", null)
        any.text = "null"
        assertSame(JsonNull, any.value())
        val bits = EngineSchema(schemaFixture("bitset"), "en").read().members.getValue("permissions")
        val draft = EngineDraft(bits, "permissions", JsonPrimitive(17))
        draft.changeBit(1, false)
        draft.changeBit(bits.bits.getValue("High"), true)
        assertEquals(Int.MIN_VALUE + 16, draft.value().jsonPrimitive.int)
    }

    @Test fun inheritedNoOpAndResetAndOnlyOneRetryForUnrelatedConflict(): Unit = runBlocking {
        val before = api.load()
        val ns = "subagent"
        api.save(before, ns, listOf(EngineChange("maxDepth", JsonPrimitive(1))))
        assertTrue(peer.mutations.isEmpty())
        peer.conflict = "maxActiveSubagents"
        val after = api.save(before, ns, listOf(EngineChange("maxDepth", JsonPrimitive(3))))
        assertEquals(listOf(0L, 1L), peer.mutations.map { it.getValue("expectedRevision").jsonPrimitive.long })
        assertEquals(JsonPrimitive(5), after.sections[ns]?.get("maxActiveSubagents")?.current)
        val restored = api.save(after, ns, listOf(EngineChange("maxDepth", JsonPrimitive(1))))
        assertEquals(JsonPrimitive("unset"), peer.mutations.last().getValue("ops").jsonArray.single().jsonObject["op"])
        assertFalse(checkNotNull(restored.sections[ns]?.get("maxDepth")).modified)
    }

    @Test fun sameFieldConflictAndUnconfirmedMutationDoNotReplay(): Unit = runBlocking {
        val edits = listOf(EngineChange("maxDepth", JsonPrimitive(3)))
        peer.conflict = "maxDepth"
        fails(EngineIssue.Conflict) { api.save(api.load(), "subagent", edits) }
        assertEquals(1, peer.mutations.size)
        peer.ignoreWrite = true
        fails(EngineIssue.Unconfirmed) { api.save(api.load(), "subagent", edits) }
        assertEquals(2, peer.mutations.size)
        peer.reject = true
        fails(EngineIssue.Rejected) { api.save(api.load(), "subagent", edits) }
        assertEquals(3, peer.mutations.size)
    }

    @Test fun overlayProfileAndHostGenerationBlockWrites(): Unit = runBlocking {
        val before = api.load()
        val ns = "subagent"
        val edits = listOf(EngineChange("maxDepth", JsonPrimitive(3)))
        val other = EngineSettingsApi(peer, "en")
        fails(EngineIssue.Host) { other.save(before, ns, edits) }
        peer.writable = false
        fails(EngineIssue.ReadOnly) { api.save(before, ns, edits) }
        peer.writable = true
        val row = peer.sections.getValue(ns)
        peer.sections[ns] = JsonObject(row + ("value" to JsonObject(
            row.getValue("value").jsonObject + ("maxActiveSubagents" to JsonPrimitive(6)),
        )))
        fails(EngineIssue.Locked) { api.save(before, ns, edits) }
        peer.afterRead = { api.retire() }
        fails(EngineIssue.Host) { api.save(before, ns, edits) }
        assertTrue(peer.mutations.isEmpty())
    }

    @Test fun webSwitchCommitsBothServicesAndClearsBothInheritedOverrides(): Unit = runBlocking {
        val data = api.load()
        val current = api.save(data, "web", searchChanges(data.sections.getValue("web"), true))
        assertTrue(current.searchApi)
        val operations = peer.mutations.single().getValue("ops").jsonArray
        assertEquals(listOf("deepseek-search-api", "deepseek-fetch-api"), operations.map {
            it.jsonObject.getValue("value").jsonPrimitive.content
        })
        val after = api.save(current, "web", searchChanges(current.sections.getValue("web"), false))
        assertFalse(after.searchApi)
        assertEquals(2, peer.mutations.last().getValue("ops").jsonArray.count { it.jsonObject.engineText("op") == "unset" })
    }

    @Test fun subagentFirstPickIsAtomicAndLastChoiceCannotBeRemoved(): Unit = runBlocking {
        val data = api.load()
        val section = data.sections.getValue(SUBAGENT_MODELS)
        val choice = EngineRoute("p", "m")
        val changes = modelChanges(section, choice, pending = true)
        peer.offerModels = false
        fails(EngineIssue.UnavailableModel) { api.save(data, section.ns, changes) }
        assertTrue(peer.mutations.isEmpty())
        peer.offerModels = true
        val after = api.save(data, section.ns, changes).sections.getValue(section.ns)
        assertTrue(after.enabled("enabled"))
        assertEquals(listOf(choice), after.routes())
        assertEquals(2, peer.mutations.single().getValue("ops").jsonArray.size)
        fails(EngineIssue.KeepModel) { modelChanges(after, choice, pending = false) }
    }

    private fun subagentDefaults(
        modelMeta: String = "{}", secrets: String = "[]", base: EngineRoute? = null, parent: Boolean = false,
    ) {
        val permission = if (parent) ""","allowParentModel":7""" else ""
        val initial = buildJsonObject {
            put("enabled", false)
            put("allowedModels", JsonArray(emptyList()))
            if (base != null) put("defaultModel", base.json())
        }
        peer.sections[SUBAGENT_MODELS] = Json.parseToJsonElement("""{
            "ns":"$SUBAGENT_MODELS","revision":2,"value":$initial,"base":$initial,"user":{},"secrets":$secrets,
            "schema":{"uid":1,"refs":{
                "1":{"type":"object","dict":{"enabled":2,"allowedModels":3,"defaultModel":4$permission}},
                "2":{"type":"boolean"},"3":{"type":"array","inner":4},
                "4":{"type":"object","dict":{"provider":5,"model":6}},
                "5":{"type":"string","meta":{"min":1,"required":true}},"6":{"type":"string","meta":$modelMeta},
                "7":{"type":"boolean"}
            }}
        }""").jsonObject
    }

    @Test fun onlyExplicitParentPolicyAllowsAnEmptyListAndProtectsTheFixedDefault(): Unit = runBlocking {
        val ns = SUBAGENT_MODELS
        val route = EngineRoute("p", "m")
        val enable = EngineChange("enabled", JsonPrimitive(true))
        fun parent(on: Boolean) = EngineChange(SUBAGENT_PARENT_MODEL, JsonPrimitive(on))
        subagentDefaults()
        fails(EngineIssue.Invalid) { api.save(api.load(), ns, listOf(enable, parent(false))) }
        subagentDefaults(parent = true)
        val first = api.load()
        assertFalse(first.sections.getValue(ns).includesDefaultModel)
        fails(EngineIssue.KeepModel) { api.save(first, ns, listOf(enable)) }
        assertTrue(peer.mutations.isEmpty())
        val started = api.save(first, ns, listOf(enable, parent(false)))
        val inherited = started.sections.getValue(ns)
        assertTrue(inherited.includesDefaultModel)
        assertTrue(inherited.routes().isEmpty())
        assertNull(inherited.fixedAuthorization)
        val picked = api.save(started, ns, modelChanges(inherited, route, false))
        val fixed = api.save(picked, ns, listOf(EngineChange(SUBAGENT_DEFAULT_MODEL, route.json())))
        val authorized = fixed.sections.getValue(ns)
        assertEquals(route, authorized.fixedAuthorization)
        fails(EngineIssue.Locked) { modelChanges(authorized, route, false) }
        assertEquals(JsonArray(listOf(route.json())), providerModelChanges(authorized, listOf(route), false).single().value)
        val allowed = api.save(fixed, ns, listOf(parent(true)))
        assertTrue(allowed.sections.getValue(ns).enabled(SUBAGENT_PARENT_MODEL))
        val cleared = api.save(allowed, ns, listOf(EngineChange(SUBAGENT_DEFAULT_MODEL, null)))
        assertEquals(listOf(route), cleared.sections.getValue(ns).routes())
        val last = api.save(cleared, ns, modelChanges(cleared.sections.getValue(ns), route, false))
        assertTrue(last.sections.getValue(ns).routes().isEmpty())
        assertTrue(last.sections.getValue(ns).includesDefaultModel)
    }

    @Test fun changingParentAccessVerifiesTheRestOfTheGrantAndNeverRetriesConflicts(): Unit = runBlocking {
        val ns = SUBAGENT_MODELS
        subagentDefaults(parent = true, base = EngineRoute("p", "m"))
        peer.change(ns, "enabled", JsonPrimitive(true))
        peer.change(ns, SUBAGENT_PARENT_MODEL, JsonPrimitive(false))
        val change = listOf(EngineChange(SUBAGENT_PARENT_MODEL, JsonPrimitive(true)))
        peer.conflict = "unrelated"
        fails(EngineIssue.Conflict) { api.save(api.load(), ns, change) }
        assertEquals(1, peer.mutations.size)
        peer.afterMutation = { peer.change(ns, "enabled", JsonPrimitive(false)) }
        fails(EngineIssue.Unconfirmed) { api.save(api.load(), ns, change) }
        assertEquals(2, peer.mutations.size)
    }

    @Test fun subagentDefaultChangesOneWholeRouteAndClearsWithoutCatalogOrConsent(): Unit = runBlocking {
        val ns = SUBAGENT_MODELS
        assertNull(api.load().sections.getValue(ns)["defaultModel"])
        subagentDefaults()
        val data = api.load()
        val section = data.sections.getValue(ns)
        assertTrue(api.writable(data, section, checkNotNull(section["defaultModel"])))
        assertNull(section.find(listOf("defaultModel", "provider")))
        val target = EngineRoute("p", "m").json()
        val changes = listOf(EngineChange("defaultModel", target))
        fails(EngineIssue.Invalid) { api.save(data, ns, listOf(EngineChange("defaultModel",
            buildJsonObject { put("provider", "p") }))) }
        fails(EngineIssue.Invalid) { api.save(data, ns, listOf(
            EngineChange(listOf("defaultModel", "model"), JsonPrimitive("m")))) }
        peer.offerModels = false
        fails(EngineIssue.UnavailableModel) { api.save(data, ns, changes) }
        assertTrue(peer.mutations.isEmpty())
        peer.offerModels = true
        val saved = api.save(data, ns, changes)
        val updated = saved.sections.getValue(ns)
        assertEquals(target, updated["defaultModel"]?.user)
        assertFalse(updated.enabled("enabled"))
        assertTrue(updated.routes().isEmpty())
        assertEquals(Json.parseToJsonElement("""[{"op":"set","path":["defaultModel"],"value":$target}]"""),
            peer.mutations.single()["ops"])
        peer.restricted = setOf("models/catalog")
        val cleared = api.save(saved, ns, listOf(EngineChange("defaultModel", null)))
        assertNull(cleared.sections.getValue(ns)["defaultModel"]?.value)
        assertEquals(Json.parseToJsonElement("""[{"op":"unset","path":["defaultModel"]}]"""),
            peer.mutations.last()["ops"])
    }

    @Test fun subagentDefaultRequiresExplicitPersistenceAndRejectsStaleOrProtectedFields(): Unit = runBlocking {
        val ns = SUBAGENT_MODELS
        val route = EngineRoute("p", "m")
        val edits = listOf(EngineChange("defaultModel", route.json()))
        subagentDefaults(base = route)
        val before = api.load()
        peer.ignoreWrite = true
        fails(EngineIssue.Unconfirmed) { api.save(before, ns, edits) }
        peer.ignoreWrite = false
        peer.change(ns, "defaultModel", EngineRoute("other", "m").json())
        fails(EngineIssue.Conflict) { api.save(before, ns, edits) }
        val switched = api.save(api.load(), ns, edits)
        assertEquals(route.json(), switched.sections.getValue(ns)["defaultModel"]?.user)
        val restored = api.save(switched, ns, listOf(EngineChange("defaultModel", null)))
        assertEquals(route.json(), restored.sections.getValue(ns)["defaultModel"]?.value)
        assertNull(restored.sections.getValue(ns)["defaultModel"]?.user)
        subagentDefaults(modelMeta = """{"disabled":true}""")
        fails(EngineIssue.ReadOnly) { api.save(api.load(), ns, edits) }
        subagentDefaults(modelMeta = """{"role":"secret"}""")
        assertNull(api.load().sections.getValue(ns)["defaultModel"])
        subagentDefaults(secrets = """[{"path":["defaultModel","provider"],"set":true}]""")
        fails(EngineIssue.Conflict) { api.save(api.load(), ns, edits) }
        assertEquals(3, peer.mutations.size)
    }

    @Test fun credentialsAreWriteOnlyAndTargetsAreRecheckedBeforeSaving(): Unit = runBlocking {
        val ns = MESSAGES_SEARCH
        val field = listOf("apiKey")
        val previous = api.load()
        peer.change(ns, "apiKeyEnv", JsonPrimitive("TARGET_B"))
        fails(EngineIssue.Target) { api.saveSecret(previous, ns, field, "fixture-secret") }
        assertEquals(0, peer.secretCalls)
        val stored = api.saveSecret(api.load(), ns, field, "fixture-secret")
        assertEquals(setOf("TARGET_B"), peer.credentials)
        assertTrue(stored.configured(checkNotNull(stored.sections[ns]?.get("apiKey"))))
        api.saveSecret(stored, ns, field, null)
        assertTrue(peer.credentials.isEmpty())
        assertTrue(peer.mutations.isEmpty())
        peer.environment = true
        fails(EngineIssue.Environment) { api.saveSecret(api.load(), ns, field, null) }
        assertEquals(2, peer.secretCalls)
    }

    @Test fun localSharedKeyIsOwnedByProviderSettingsOnly(): Unit = runBlocking {
        val local = EngineSettingsApi(peer, "zh", local = true)
        val data = local.load()
        val field = checkNotNull(data.sections[MESSAGES_SEARCH]?.get("apiKey"))
        assertTrue(local.shared(field))
        fails(EngineIssue.ReadOnly) { local.saveSecret(data, MESSAGES_SEARCH, field.path, "fixture-secret") }
        assertEquals(0, peer.secretCalls)
    }

    @Test fun wrappedAndBareSecretsNeverBecomeTextFields(): Unit = runBlocking {
        val schema = schemaFixture("secret-wrapper")
        val entry = buildJsonObject {
            put("ns", "custom")
            put("revision", 1)
            put("schema", schema)
            putJsonObject("value") { put("apiKey", "fixture-secret") }
            putJsonArray("secrets") { addJsonObject { putJsonArray("path") { add("apiKey") }; put("set", false) } }
        }
        peer.sections["custom"] = entry
        val original = api.load()
        val secret = checkNotNull(original.sections["custom"]?.get("apiKey"))
        assertEquals("TARGET_A", secret.credential)
        assertNull(secret.current)
        assertNull(secret.spec.default)
        assertFalse(secret.toString().contains("fixture-secret"))
        val direct = Json.parseToJsonElement("""{"type":"object","dict":{"apiKey":{"type":"string","meta":{"role":"secret"}}}}""")
        peer.sections["custom"] = JsonObject(entry + ("schema" to direct))
        fails(EngineIssue.Target) { api.saveSecret(original, "custom", secret.path, "fixture-secret") }
        val result = api.saveSecret(api.load(), "custom", secret.path, "fixture-secret")
        assertTrue(result.configured(checkNotNull(result.sections["custom"]?.get("apiKey"))))
        assertEquals(0, peer.secretCalls)
        assertEquals(1, peer.mutations.size)
    }

    @Test fun busyEnterReturnsSteerQueueOrNull(): Unit = runBlocking {
        peer.change("ui-conversation", "busyEnter", JsonPrimitive("steer"))
        assertEquals("steer", api.busyEnter())
        assertTrue(api.busySteer())
        peer.change("ui-conversation", "busyEnter", JsonPrimitive("queue"))
        assertEquals("queue", api.busyEnter())
        assertFalse(api.busySteer())
        peer.change("ui-conversation", "busyEnter", JsonPrimitive("other"))
        assertNull(api.busyEnter())
        assertFalse(api.busySteer())
    }
}

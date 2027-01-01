package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshHttpException
import io.github.kouzakiumi.dsh_pocket.core.protocol.HostReadDelay
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshMuxLink
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshMuxOptions
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRpcResult
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRemoteException
import kotlin.time.Duration
import kotlinx.serialization.json.JsonObject
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshTransportException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginSettingsLogicTest {
    @Test fun installedAndOfficialGroupsMatchAcrossNamesAndTranslatedDescriptions() {
        val delayed = PluginBundle("later", official = true, availability = "missing", installTargetSpec = "later@1.0.0")
        val installed = PluginBundle("search-team", installed = true, meta = PluginDisplayMeta(
            description = LocalizedPluginText.fromJson(Json.parseToJsonElement("""{"zh":"查找文档","en":"Find text"}"""))))
        val official = PluginBundle("base", installed = true, official = true)
        val broken = PluginBundle("repair", enabled = true, error = PluginManagerError("invalid"))
        val state = PluginSettingsState(bundles = listOf(delayed, PluginBundle("unused"), official, installed, broken))
        assertEquals(listOf(installed, broken, official, delayed), state.filteredBundles("zh"))
        assertEquals(listOf(installed), state.copy(query = "  文档  TEAM ").filteredBundles("en"))
        assertTrue(state.copy(query = "TEAM absent").filteredBundles("zh").isEmpty())
    }

    @Test fun localArchiveNeverReplacesAnInstalledOrOfficialPluginOrReplaysALostReply() = runBlocking {
        val files = java.nio.file.Files.createTempDirectory("plugin-host").toFile()
        try {
            val staged = testPluginArchive(files)
            var inventory = "[]"
            var live = false
            val writes = mutableListOf<String>()
            val carrier = object : DshCarrier {
                override val kind = "local"
                override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("unexpected")
                override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
                    if (endpoint == "pluginManager/listBundles") return DshRpcResult.Ok(Json.parseToJsonElement(inventory))
                    writes += endpoint
                    if (endpoint == "pluginManager/installBundle") {
                        assertEquals(staged.specFor(true), args.getValue("spec").jsonPrimitive.content)
                        val options = args.getValue("options").jsonObject
                        assertEquals("job", options.getValue("requestId").jsonPrimitive.content)
                        assertTrue(options.getValue("saveExact").jsonPrimitive.boolean)
                        assertTrue(options.getValue("enabled").jsonPrimitive.boolean)
                        throw DshTransportException("lost reply")
                    }
                    assertEquals("pluginManager/waitForInstall", endpoint)
                    assertEquals("job", args.getValue("requestId").jsonPrimitive.content)
                    return DshRpcResult.Ok(Json.parseToJsonElement("""{"application":"applied"}"""))
                }
            }
            val gateway = CarrierPluginSettingsGateway(carrier)
            val source = LocalPluginInstall(staged, direct = true) { live }
            val action = PluginChange(null, null, source)
            assertFalse(action.removing)
            assertTrue(runCatching { action.apply(gateway, emptyList(), "job") }.isFailure)
            live = true
            for (fields in listOf(""""installed":true""", """"availability":"missing","official":true""", """"availability":"profile"""")) {
                inventory = """[{"name":"${staged.name}",$fields}]"""
                val failure = runCatching { action.apply(gateway, emptyList(), "job") }.exceptionOrNull()
                assertTrue(failure is AlreadyInstalled)
            }
            assertFalse(source.retain)
            assertTrue(writes.isEmpty())
            inventory = "[]"
            assertTrue(action.apply(gateway, emptyList(), "job").succeeded)
            assertTrue(source.retain)
            assertEquals(listOf("pluginManager/installBundle", "pluginManager/waitForInstall"), writes)
        } finally {
            files.deleteRecursively()
        }
    }

    @Test fun installedArtworkDoesNotReplaceAQueryErrorOrBrokenThirdPartySelection() {
        val official = PluginBundle("builtin", official = true, installed = true)
        val ready = PluginSettingsState(PluginHostCapabilities(canListBundles = true), bundles = listOf(official))
        assertTrue(ready.showEmptyInstalled())
        assertFalse(ready.copy(loading = true).showEmptyInstalled())
        assertFalse(ready.copy(error = PluginLoadFailure.Other).showEmptyInstalled())
        assertFalse(ready.copy(query = "none").showEmptyInstalled())
        assertFalse(ready.copy(capabilities = PluginHostCapabilities(canListPlugins = true)).showEmptyInstalled())
        val broken = PluginBundle("third", enabled = true, error = PluginManagerError("missing"))
        assertFalse(ready.copy(bundles = listOf(official, broken)).showEmptyInstalled())
        assertFalse(ready.copy(bundles = listOf(PluginBundle("other", installed = true))).showEmptyInstalled())
    }

    @Test fun oldTeamBundleRequiresCurrentWritableInventoryAndVerifiedReadback(): Unit = runBlocking {
        val disabled = PluginBundle(TEAM_PROFILE, installed = true, version = "1")
        val host = FakeGateway(bundles = listOf(disabled))
        val writes = mutableListOf<String>()
        host.onToggleBundle = { name, enabled ->
            writes += name
            host.bundles = listOf(disabled.copy(enabled = enabled))
            PluginOperationResult(changed = true, application = PluginApplication.Applied, target = name, enabled = enabled)
        }
        assertEquals(disabled, host.teamProfile())
        assertFalse(host.canEnableTeam(disabled, true))
        assertFalse(host.canEnableTeam(disabled.copy(readOnlyReason = "locked"), false))
        assertFalse(host.canEnableTeam(disabled.copy(name = "some-other-bundle"), false))
        host.caps = host.caps.copy(canToggleBundles = false)
        assertTrue(runCatching { host.enableTeam(disabled, false) { true } }.isFailure)
        host.caps = host.caps.copy(canToggleBundles = true)
        assertTrue(runCatching { host.enableTeam(disabled, false) { false } }.isFailure)
        host.bundles = listOf(disabled.copy(version = "2"))
        assertTrue(runCatching { host.enableTeam(disabled, false) { true } }.isFailure)
        assertTrue(writes.isEmpty())
        host.bundles = listOf(disabled)
        assertTrue(host.enableTeam(disabled, false) { true }.succeeded)
        assertTrue(runCatching { host.enableTeam(disabled, false) { true } }.isFailure)
        assertEquals(listOf(TEAM_PROFILE), writes)
    }

    @org.junit.Test fun sessionNavigationPermitsOnlyTheOriginalWebOpenerHopAndQuotesTheSessionId() {
        val root = "http://127.0.0.1:8291/"
        val hop = root + "?dsh-go-hop=1876207441000"
        org.junit.Assert.assertTrue(webSessionHop(root, hop))
        for (other in listOf(hop + "&a=1", hop + "#next", hop.replace("8291", "8292"), root + "?dsh-go-hop=")) {
            org.junit.Assert.assertFalse(webSessionHop(root, other))
        }
        val id = "draft\"index"
        org.junit.Assert.assertTrue(webSessionTarget(id).contains(kotlinx.serialization.json.JsonPrimitive(id).toString()))
    }


    @Test fun marketIconsResolveAgainstTheSelectedMirrorAndOnlyAcceptBoundedPictures() {
        val index = Json.parseToJsonElement("""{"format":1,"plugins":[
            {"name":"pkg","icon":"icons/pkg.webp","versions":[{"version":"1.1.0","publishTimestamp":1,"source":{"type":"npm"}}]}
        ]}""").jsonObject
        val entry = parseMarket(index, null, "en", "2.3.31", "https://mirror.example.org/catalog/index.json").single()
        assertEquals("https://mirror.example.org/catalog/icons/pkg.webp", entry.icon)
        assertEquals("data:image/png;base64,YQ==", pluginPicture("data:image/png;base64,YQ=="))
        assertNull(pluginPicture("data:image/svg+xml;base64,YQ=="))
        assertNull(pluginPicture("data:image/png;base64,broken"))
        assertNull(pluginPicture("data:image/jpeg;base64," + "A".repeat(43692)))
        assertNull(pluginPicture("http://cdn.example.org/a.png"))
        assertNull(pluginPicture("content://local/avatar"))
    }

    @Test
    fun marketUpdateRequiresPinnedIntegrityAndUnchangedInventoryBeforeRemoval(): Unit = runBlocking {
        val index = Json.parseToJsonElement(
            """{"format":1,"plugins":[
                {"name":"pkg","versions":[{"version":"1.1.0","publishTimestamp":1,"source":{"type":"npm"}}]},
                {"name":"bad","versions":[{"version":"1.0.0","publishTimestamp":1,
                    "source":{"type":"npm","registry":"https://secret@other.invalid/"}}]}
            ]}""",
        ).jsonObject
        val sidecar = Json.parseToJsonElement(
            """{"schema":1,"plugins":{"pkg":{"tier":"community","version":"1.1.0","integrity":"sha512-YWJj",
                "risk":{"level":"low","flags":["install-scripts"]}}}}""",
        ).jsonObject
        val entry = parseMarket(index, sidecar, "en", "2.3.23+1").single()
        assertEquals("high", entry.risk)
        val before = PluginBundle("pkg", installed = true, removable = true, version = "1.0.0")
        val action = PluginChange(before, entry)
        val writes = mutableListOf<String>()
        var version = "1.0.1"
        val carrier = object : DshCarrier {
            override val kind = "fixture"
            override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("unexpected")
            override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
                if (endpoint == "pluginManager/listBundles") return DshRpcResult.Ok(Json.parseToJsonElement(
                    """[{"name":"pkg","installed":true,"removable":true,"version":"$version"}]""",
                ))
                writes += endpoint
                if (endpoint == "pluginManager/installBundle") {
                    assertEquals("pkg@1.1.0", args.getValue("spec").jsonPrimitive.content)
                    assertFalse("approvedBuilds" in args.getValue("options").jsonObject)
                }
                return DshRpcResult.Ok(Json.parseToJsonElement("""{"application":"applied"}"""))
            }
        }
        val gateway = CarrierPluginSettingsGateway(carrier)
        assertFalse(gateway.capabilities().canConfigure)
        assertEquals(null, gateway.listPluginConfig())
        assertTrue(runCatching { gateway.readPluginConfig("entry") }.isFailure)
        assertTrue(writes.isEmpty())
        assertTrue(runCatching { action.apply(gateway, emptyList(), "bad") { _, _ -> "mismatch" } }.isFailure)
        assertTrue(runCatching { action.apply(gateway, emptyList(), "stale") { _, _ -> entry.integrity } }.isFailure)
        assertTrue(writes.isEmpty())
        version = before.version!!
        assertTrue(action.apply(gateway, emptyList(), "ok") { _, _ -> entry.integrity }.succeeded)
        assertEquals(listOf("pluginManager/removeBundle", "pluginManager/installBundle"), writes)
    }

    private class FakeGateway(
        var caps: PluginHostCapabilities = PluginHostCapabilities(
            canListBundles = true,
            canListPlugins = true,
            canToggleBundles = true,
            canTogglePlugins = true,
            canConfigure = true,
        ),
        var bundles: List<PluginBundle> = emptyList(),
        var plugins: List<PluginEntry> = emptyList(),
        var configSummaries: List<PluginConfigEntrySummary>? = emptyList(),
        var configDetail: PluginConfigEntryDetail? = null,
        var onToggleBundle: suspend (String, Boolean) -> PluginOperationResult = { name, enabled ->
            PluginOperationResult(changed = true, application = PluginApplication.Applied, target = name, enabled = enabled)
        },
        var onTogglePlugin: suspend (String, Boolean) -> PluginOperationResult = { id, enabled ->
            PluginOperationResult(changed = true, application = PluginApplication.Applied, target = id, enabled = enabled)
        },
        var onReadConfig: suspend (String) -> PluginConfigEntryDetail = { configDetail!! },
        var onWriteConfig: suspend (String, String, List<PluginConfigOp>) -> PluginConfigEntryDetail = { _, _, _ -> configDetail!! },
    ) : PluginSettingsGateway {
        var listBundleCalls = 0
        var listPluginCalls = 0
        var readConfigCalls = 0
        val writeConfigCalls = mutableListOf<Triple<String, String, List<PluginConfigOp>>>()

        override fun capabilities(): PluginHostCapabilities = caps
        override suspend fun listBundles(): List<PluginBundle> {
            listBundleCalls += 1
            return bundles
        }
        override suspend fun listPlugins(): List<PluginEntry> {
            listPluginCalls += 1
            return plugins
        }
        override suspend fun setBundleEnabled(name: String, enabled: Boolean) = onToggleBundle(name, enabled)
        override suspend fun setPluginEnabled(entryId: String, enabled: Boolean) = onTogglePlugin(entryId, enabled)
        override suspend fun listPluginConfig() = configSummaries
        override suspend fun readPluginConfig(entryId: String): PluginConfigEntryDetail {
            readConfigCalls += 1
            return onReadConfig(entryId)
        }
        override suspend fun writePluginConfig(
            entryId: String,
            revision: String,
            ops: List<PluginConfigOp>,
        ): PluginConfigEntryDetail {
            writeConfigCalls.add(Triple(entryId, revision, ops))
            return onWriteConfig(entryId, revision, ops)
        }
    }

    @Test fun uploadersAreInspectableButCannotBeEnabledOrEditedAsPlugins(): Unit = runBlocking {
        val logger = PluginBundle("@deepseek-ai/dsh-session-log-deepseek", official = true, installed = true,
            rows = listOf(PluginBundleRow("include:opaque", SESSION_LOG_NS, entryId = "opaque")))
        val vendor = PluginBundle("@vendor/dsh-session-log-deepseek", enabled = true,
            error = PluginManagerError("broken"))
        val panel = PluginEntry("vendor", "session-log-export")
        var toggles = 0
        val gateway = FakeGateway(
            bundles = listOf(logger, vendor),
            plugins = listOf(PluginEntry("opaque", "loader"), PluginEntry("indirect", "loader"), panel),
            configSummaries = listOf(PluginConfigEntrySummary("indirect", "@deepseek-ai/dsh-product-analytics", configurable = true)),
            onToggleBundle = { _, _ -> toggles++; error("unexpected activation") },
            onTogglePlugin = { _, _ -> toggles++; error("unexpected activation") },
        )
        val controller = PluginSettingsController(gateway, this, initialConfig = "include:dsh-client-ui-settings-session-log")
        controller.load()
        val state = controller.state.first { !it.loading }
        assertTrue(state.canChangeBundle && state.canChangeEntry)
        assertEquals(gateway.bundles, state.bundles)
        assertEquals(gateway.plugins, state.plugins)
        assertEquals(listOf(vendor), state.filteredBundles("en"))
        assertEquals(listOf(panel), state.filteredPlugins("en"))
        assertFalse(state.showStandaloneEntries)
        controller.openDetail(logger.name)
        controller.toggleBundle(logger.name, true)
        assertFalse(state.uploadEntry("include:session-log-download"))
        for (id in listOf("opaque", "indirect", "include:session-telemetry-otel", "include:ui-settings-session-log")) {
            controller.openConfig(id)
            controller.togglePlugin(id, true)
        }
        yield()
        assertEquals(PluginScreenPage.List, controller.state.value.page)
        assertEquals(0, gateway.readConfigCalls + toggles)
        assertNull(PluginConfigEntryDetail.fromJson(Json.parseToJsonElement(
            """{"v":1,"entryId":"opaque","package":"@deepseek-ai/dsh-product-analytics","schema":{},"revision":"r"}""")))
    }

    @Test fun firstFrameReflectsTheRequestedPageBeforeHostReadsStart(): Unit = runBlocking {
        val gateway = FakeGateway()
        val inventory = PluginSettingsController(gateway, this)
        val detail = PluginSettingsController(gateway, this, initialBundle = "tools")
        val config = PluginSettingsController(gateway, this, initialConfig = "search")
        assertTrue(inventory.state.value.loading)
        assertFalse(inventory.state.value.showEmptyInstalled())
        assertEquals(PluginScreenPage.Detail("tools"), detail.state.value.page)
        assertTrue(detail.state.value.loading)
        assertEquals(PluginScreenPage.Config("search"), config.state.value.page)
        assertTrue(config.state.value.configLoading)
        assertEquals(0, gateway.listBundleCalls + gateway.listPluginCalls + gateway.readConfigCalls)

        inventory.load()
        yield()
        assertTrue(inventory.state.value.showEmptyInstalled())
        val unsupported = PluginSettingsController(FakeGateway(caps = PluginHostCapabilities()), this)
        assertFalse(unsupported.state.value.loading)
    }

    private fun sampleDetail(writable: Boolean = true, rev: String = "rev-1"): PluginConfigEntryDetail =
        PluginConfigEntryDetail.fromJson(
            Json.parseToJsonElement(
                """
                {
                  "v": 1,
                  "entryId": "search-plugin",
                  "revision": "$rev",
                  "writable": $writable,
                  "schema": {
                    "uid": "root",
                    "refs": {
                      "root": {"type": "object", "dict": {"enabled": "f1", "mode": "f2", "apiKey": "f3"}},
                      "f1": {"type": "boolean"},
                      "f2": {"type": "union", "list": [{"type": "const", "value": "fast"}, {"type": "const", "value": "deep"}]},
                      "f3": {"type": "string", "meta": {"role": "secret", "description": "Provider key"}}
                    }
                  },
                  "value": {
                    "enabled": true,
                    "mode": "fast",
                    "apiKey": "sk-SUPER-SECRET"
                  },
                  "secrets": [
                    {"path": ["apiKey"], "configured": true, "credentialRef": "SEARCH_KEY", "writable": true}
                  ]
                }
                """.trimIndent(),
            ),
        )!!

    @Test
    fun localizedTextRedactionAndSchemaExtractionProtectSecrets() {
        val text = LocalizedPluginText.fromJson(
            Json.parseToJsonElement("""{"zh_CN":"插件","en":"Plugin"}"""),
        )!!
        assertEquals("插件", text.resolve("zh-CN"))
        assertEquals("Plugin", text.resolve("ja"))

        val plainZh = LocalizedPluginText.fromJson(JsonPrimitive("中文说明"))!!
        assertEquals("中文说明", plainZh.resolve("zh"))

        val detail = sampleDetail()
        // Secret value MUST be stripped at parse time and never appear in toString().
        assertNull(detail.value["apiKey"])
        assertFalse(detail.toString().contains("sk-SUPER-SECRET"))
        assertTrue(detail.value["enabled"]!!.jsonPrimitive.boolean)
        assertEquals("fast", detail.value["mode"]!!.jsonPrimitive.content)

        val fields = extractPluginConfigFields(detail, "en")
        assertEquals(listOf("enabled", "mode", "apiKey"), fields.map { it.label })
        assertEquals(PluginFieldKind.BooleanField, fields[0].kind)
        assertEquals(PluginFieldKind.EnumField, fields[1].kind)
        assertEquals(listOf("fast", "deep"), fields[1].options)
        assertTrue(fields[2].isSecret)
    }

    @Test(timeout = 10_000) fun guardedNestedValuesUseTheirSchemaAndDoNotReplayAnUnconfirmedWrite(): Unit = runBlocking {
        val detail = PluginConfigEntryDetail.fromJson(Json.parseToJsonElement(
            """{"v":1,"entryId":"entry","revision":"r1","writable":true,
                "schema":{"type":"object","dict":{"config":{"type":"object","dict":{
                    "timeoutMs":{"type":"number","meta":{"min":10}},
                    "pin":{"type":"string","meta":{"role":"secret"}},
                    "label":{"type":"string","meta":{"disabled":true}},
                    "tags":{"type":"array","inner":{"type":"string"}}
                }}}},
                "secrets":[{"path":["config","pin"],"configured":true}],
                "value":{"config":{"timeoutMs":30,"pin":"DONT-SHOW","label":"locked","tags":["one"]}}}"""
        ))!!
        assertFalse(detail.value.toString().contains("DONT-SHOW"))
        val schema = extractPluginConfigFields(detail).associateBy { it.key }
        assertEquals(PluginFieldKind.NumberField, schema.getValue("config.timeoutMs").kind)
        assertEquals(PluginFieldKind.StructuredField, schema.getValue("config.tags").kind)
        assertTrue(schema.getValue("config.pin").isSecret)
        assertTrue(schema.getValue("config.label").disabled)
        var readable = true
        val gateway = FakeGateway(onReadConfig = { if (!readable) throw DshTransportException("stopped") else detail },
            onWriteConfig = { _, _, _ -> readable = false; throw DshTransportException("unknown") })
        val controller = PluginSettingsController(gateway, this)
        controller.openDetail("bundle")
        controller.openConfig("entry")
        yield()
        controller.setDraftValue(listOf("config"), JsonObject(emptyMap()))
        controller.setDraftValue(listOf("config", "pin"), JsonPrimitive("x"))
        controller.unsetDraftValue(listOf("config", "label"))
        controller.setDraftValue(listOf("config", "timeoutMs"), JsonPrimitive(1))
        controller.setDraftValue(listOf("config", "tags"), JsonPrimitive("oops"))
        assertTrue(controller.state.value.configDraft.isEmpty())
        controller.setDraftValue(listOf("config", "timeoutMs"), JsonPrimitive(125))
        controller.saveConfig()
        yield()
        assertEquals(PluginNoticeKind.ConfigUnconfirmed, controller.state.value.noticeKind)
        assertNull(controller.state.value.configDetail)
        controller.saveConfig()
        yield()
        assertEquals(1, gateway.writeConfigCalls.size)
        assertEquals(listOf("config", "timeoutMs"), gateway.writeConfigCalls.single().third.single().path)
        assertTrue(controller.navigateBack())
        assertEquals(PluginScreenPage.Detail("bundle"), controller.state.value.page)
        controller.cancel()
    }

    @Test(timeout = 10_000)
    fun verifiedPackagesAppearBeforeTheLoaderAndOnlyTheSameInstallationKeepsPartialResults(): Unit = runBlocking {
        val bundle = PluginBundle("tools", enabled = true, installed = true)
        val entry = PluginEntry("search-plugin", "search")
        val summary = PluginConfigEntrySummary(entry.entryId, configurable = true)
        val loader = CompletableDeferred<Unit>()
        val host = FakeGateway(bundles = listOf(bundle), plugins = listOf(entry), configSummaries = listOf(summary))
        var unavailable = false
        val gateway = object : PluginSettingsGateway by host {
            override suspend fun listPlugins(): List<PluginEntry> {
                loader.await()
                if (unavailable) error("offline")
                return host.plugins
            }
            override suspend fun listPluginConfig(): List<PluginConfigEntrySummary>? {
                if (unavailable) error("offline")
                return host.configSummaries
            }
        }
        val controller = PluginSettingsController(gateway, this)
        suspend fun refresh(): PluginSettingsState {
            controller.load()
            return controller.state.first { !it.loading }
        }
        controller.load()
        with(controller.state.first { it.bundles.isNotEmpty() }) {
            assertTrue(loading)
            assertFalse(canChangeBundle)
            assertEquals(listOf(bundle), bundles)
        }
        controller.openDetail(bundle.name)
        loader.complete(Unit)
        assertEquals(listOf(entry), controller.state.first { !it.loading }.plugins)
        unavailable = true
        with(refresh()) {
            assertTrue(entriesFailed)
            assertFalse(canChangeEntry)
            assertEquals(listOf(entry), plugins)
            assertEquals(summary, configSummaries[entry.entryId])
            assertTrue(summariesFailed)
            assertNull(configSummaryFor(PluginBundleRow(entry.entryId, entry.moduleName)))
            assertEquals(PluginScreenPage.Detail(bundle.name), page)
        }
        host.bundles = listOf(bundle.copy(version = "v2"))
        with(refresh()) { assertTrue(plugins.isEmpty() && configSummaries.isEmpty()) }
        unavailable = false
        assertEquals(listOf(entry), refresh().plugins)
        host.plugins = emptyList()
        host.configSummaries = emptyList()
        with(refresh()) { assertTrue(!entriesFailed && plugins.isEmpty() && configSummaries.isEmpty()) }
        controller.cancel()
    }

    @Test(timeout = 10_000)
    fun refusalRetiresAnEditedFormAndItsPendingWriteWithoutAReadbackOrRetry(): Unit = runBlocking {
        val detail = sampleDetail(writable = true)
        val started = CompletableDeferred<Unit>()
        val stopped = CompletableDeferred<Unit>()
        val host = FakeGateway(bundles = listOf(PluginBundle("tools")), configDetail = detail,
            onWriteConfig = { _, _, _ ->
                started.complete(Unit)
                try { kotlinx.coroutines.awaitCancellation() } finally { stopped.complete(Unit) }
            })
        var denied = false
        val gateway = object : PluginSettingsGateway by host {
            override suspend fun listBundles(): List<PluginBundle> {
                if (denied) throw DshHttpException(401, "login changed")
                return host.bundles
            }
        }
        val controller = PluginSettingsController(gateway, this)
        controller.load()
        controller.openConfig(detail.entryId)
        controller.state.first { !it.loading && it.configDetail != null }
        controller.setDraftValue(listOf("mode"), JsonPrimitive("deep"))
        controller.load()
        assertTrue(controller.state.first { !it.loading }.configDraft.isNotEmpty())
        controller.saveConfig()
        started.await()
        denied = true
        val loaderReads = host.listPluginCalls
        controller.load()
        stopped.await()
        assertEquals(loaderReads, host.listPluginCalls)
        with(controller.state.value) {
            assertEquals(PluginLoadFailure.SignIn, configReadFailure)
            assertFalse(configLoading || configSaving || loading)
            assertTrue(bundles.isEmpty() && configDraft.isEmpty() && configDetail == null)
        }
        controller.saveConfig()
        assertEquals(1, host.readConfigCalls)
        assertEquals(1, host.writeConfigCalls.size)
        controller.cancel()
    }

    @Test(timeout = 10_000)
    fun aRefreshDuringAToggleCannotStrandItsBusyIndicatorOrRaceItsReadback(): Unit = runBlocking {
        val host = FakeGateway(bundles = listOf(PluginBundle("tools")))
        val accepted = CompletableDeferred<Unit>()
        host.onToggleBundle = { name, enabled ->
            accepted.await()
            host.bundles = listOf(PluginBundle(name, enabled = enabled))
            PluginOperationResult(changed = true, application = PluginApplication.Applied, target = name, enabled = enabled)
        }
        val controller = PluginSettingsController(host, this)
        controller.load()
        controller.state.first { !it.loading }
        controller.toggleBundle("tools", true)
        controller.load()
        accepted.complete(Unit)
        assertTrue(controller.state.first { it.busyKeys.isEmpty() }.bundles.single().enabled)
        assertEquals(2, host.listBundleCalls)
        controller.cancel()
    }

    @Test(timeout = 10_000)
    fun configAndLoaderOverlapButARefusalCancelsThePendingLookupAndClearsPriorData(): Unit = runBlocking {
        val bundle = PluginBundle("tools", enabled = true, installed = true)
        val entry = PluginEntry("search-plugin", "search")
        val config = PluginConfigEntrySummary(entry.entryId, configurable = true)
        val loaderStarted = CompletableDeferred<Unit>()
        val configStarted = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        var refused = false
        val gateway = object : PluginSettingsGateway by FakeGateway(bundles = listOf(bundle)) {
            override suspend fun listPlugins(): List<PluginEntry> {
                loaderStarted.complete(Unit)
                configStarted.await()
                if (refused) try {
                    kotlinx.coroutines.awaitCancellation()
                } finally {
                    cancelled.complete(Unit)
                }
                return listOf(entry)
            }

            override suspend fun listPluginConfig(): List<PluginConfigEntrySummary> {
                configStarted.complete(Unit)
                loaderStarted.await()
                if (refused) throw DshHttpException(403, "denied")
                return listOf(config)
            }
        }
        val controller = PluginSettingsController(gateway, this)
        controller.load()
        with(controller.state.first { !it.loading }) {
            assertEquals(listOf(entry), plugins)
            assertEquals(config, configSummaries[entry.entryId])
        }
        refused = true
        controller.load()
        with(controller.state.first { !it.loading }) {
            assertTrue(cancelled.isCompleted)
            assertEquals(PluginLoadFailure.Forbidden, error)
            assertTrue(bundles.isEmpty() && plugins.isEmpty() && configSummaries.isEmpty())
            assertFalse(entriesFailed)
        }
    }

    @Test(timeout = 30_000)
    fun loaderFailureDoesNotDiscardVerifiedBundlesOrTheirConfigAndRetryRecovers(): Unit = runBlocking(HostReadDelay {}) {
        val bundle = PluginBundle(name = "tools", enabled = true, installed = true)
        val entry = PluginEntry("search-plugin", "search")
        val config = PluginConfigEntrySummary(entry.entryId, configurable = true)
        val gateway = FakeGateway(bundles = listOf(bundle), configSummaries = listOf(config))
        var fail = true
        var attempts = 0
        val partial = object : PluginSettingsGateway by gateway {
            override suspend fun listPlugins(): List<PluginEntry> {
                attempts++
                if (fail) throw DshTransportException("timeout")
                return listOf(entry)
            }
        }
        val controller = PluginSettingsController(partial, this)
        controller.load()
        with(controller.state.first { !it.loading }) {
            assertEquals(3, attempts)
            assertEquals(1, gateway.listBundleCalls)
            assertTrue(entriesFailed)
            assertNull(error)
            assertEquals(listOf(bundle), bundles)
            assertEquals(config, configSummaries[entry.entryId])
        }
        fail = false
        controller.load()
        yield()
        assertFalse(controller.state.value.entriesFailed)
        assertEquals(listOf(entry), controller.state.value.plugins)
        controller.cancel()
    }

    @Test(timeout = 10_000)
    fun retryKeepsTheOriginatingDetailOnlyForTheCurrentVisit(): Unit = runBlocking {
        val detail = sampleDetail()
        var attempts = 0
        val gateway = FakeGateway(onReadConfig = {
            if (++attempts == 1) error("offline")
            detail
        })
        val controller = PluginSettingsController(gateway, this)
        controller.openDetail("tools")
        controller.openConfig(detail.entryId)
        yield()
        assertEquals(PluginNoticeKind.ConfigFailed, controller.state.value.noticeKind)
        controller.openConfig(detail.entryId)
        yield()
        assertEquals(detail, controller.state.value.configDetail)
        assertEquals(PluginScreenPage.Detail("tools"), controller.state.value.page.detailPage)
        assertTrue(controller.navigateBack())
        assertEquals(PluginScreenPage.Detail("tools"), controller.state.value.page)
        assertTrue(controller.navigateBack())
        controller.openConfig(detail.entryId)
        assertNull(controller.state.value.page.detailPage)
        assertTrue(controller.navigateBack())
        assertEquals(PluginScreenPage.List, controller.state.value.page)
        controller.cancel()
    }

    @Test(timeout = 10_000)
    fun catalogRefreshCannotStrandDirectConfigReadOrItsSaveReadback(): Unit = runBlocking {
        val detail = sampleDetail()
        val first = CompletableDeferred<PluginConfigEntryDetail>()
        val saved = CompletableDeferred<PluginConfigEntryDetail>()
        var reads = 0
        val gateway = FakeGateway(onReadConfig = { if (++reads == 1) first.await() else saved.await() },
            onWriteConfig = { _, _, _ -> detail })
        val controller = PluginSettingsController(gateway, this)
        controller.load()
        controller.openConfig(detail.entryId)
        yield()
        assertTrue(controller.state.value.configLoading)
        controller.load()
        first.complete(detail)
        yield()
        assertFalse(controller.state.value.configLoading)
        assertEquals(detail, controller.state.value.configDetail)
        controller.setDraftValue(listOf("mode"), JsonPrimitive("deep"))
        controller.saveConfig()
        yield()
        controller.load()
        saved.complete(detail.copy(value = JsonObject(detail.value + ("mode" to JsonPrimitive("deep")))))
        yield()
        assertFalse(controller.state.value.configSaving)
        assertEquals(PluginNoticeKind.Saved, controller.state.value.noticeKind)
        assertEquals(1, gateway.writeConfigCalls.size)
        controller.cancel()
    }

    @Test(timeout = 30_000)
    fun unsupportedHostSkipsAllCalls(): Unit = runBlocking {
        val supervisor = SupervisorJob(coroutineContext.job)
        val scope = CoroutineScope(coroutineContext + supervisor)
        val gateway = FakeGateway(caps = PluginHostCapabilities())
        val controller = PluginSettingsController(gateway, scope)
        try {
            controller.load()
            yield()
            assertFalse(controller.state.value.capabilities.canManagePlugins)
            assertEquals(0, gateway.listBundleCalls)
            assertEquals(0, gateway.listPluginCalls)
        } finally {
            controller.cancel()
            supervisor.cancel()
        }
    }

    @Test(timeout = 30_000)
    fun toggleAndConfigWritesAlwaysReadBackAndBlockSecretOrReadOnlyEdits(): Unit = runBlocking {
        val supervisor = SupervisorJob(coroutineContext.job)
        val scope = CoroutineScope(coroutineContext + supervisor)
        var detail = sampleDetail(writable = true, rev = "rev-1")
        val bundle = PluginBundle(name = "pkg-a", enabled = false)
        val entry = PluginEntry(entryId = "search-plugin", moduleName = "search", enabled = true)
        val gateway = FakeGateway(
            bundles = listOf(bundle),
            plugins = listOf(entry),
            configSummaries = listOf(PluginConfigEntrySummary(entryId = "search-plugin", configurable = true)),
            onReadConfig = { detail },
            onToggleBundle = { name, enabled ->
                PluginOperationResult(
                    changed = true,
                    application = PluginApplication.RestartRequired,
                    target = name,
                    enabled = enabled,
                )
            },
            onWriteConfig = { _, _, _ ->
                detail = sampleDetail(writable = true, rev = "rev-2").copy(
                    value = JsonObject(detail.value + ("mode" to JsonPrimitive("deep")))
                )
                detail
            },
        )
        val controller = PluginSettingsController(gateway, scope)
        try {
            controller.load()
            yield()
            assertEquals(1, gateway.listBundleCalls)
            assertEquals(1, gateway.listPluginCalls)

            // Toggle bundle -> writes once, then ALWAYS re-reads bundles & plugins and reports RestartRequired.
            controller.toggleBundle("pkg-a", true)
            yield()
            assertEquals(2, gateway.listBundleCalls)
            assertEquals(2, gateway.listPluginCalls)
            assertEquals(PluginNoticeKind.RestartRequired, controller.state.value.noticeKind)

            // Open config -> read detail, ignore edits to secret path, write non-secret edit, read back!
            controller.openConfig("search-plugin")
            yield()
            assertEquals(1, gateway.readConfigCalls)

            controller.setDraftValue(listOf("apiKey"), JsonPrimitive("leaked-value"))
            assertTrue(controller.state.value.configDraft.isEmpty())

            controller.setDraftValue(listOf("mode"), JsonPrimitive("deep"))
            assertFalse(controller.state.value.toString().contains("deep"))
            controller.saveConfig()
            yield()
            assertEquals(1, gateway.writeConfigCalls.size)
            assertEquals("rev-1", gateway.writeConfigCalls.single().second)
            assertEquals(listOf(listOf("mode")), gateway.writeConfigCalls.single().third.map { it.path })
            assertEquals(2, gateway.readConfigCalls) // initial + mandatory readback after write
            assertEquals("rev-2", controller.state.value.configDetail?.revision)
            assertTrue(controller.state.value.configDraft.isEmpty())
            assertEquals(PluginNoticeKind.Saved, controller.state.value.noticeKind)

            // Transport timeout leaves outcome unknown -> reloads entry safely, no retry write.
            gateway.onWriteConfig = { _, _, _ -> throw DshTransportException("timeout") }
            controller.setDraftValue(listOf("enabled"), JsonPrimitive(false))
            controller.saveConfig()
            yield()
            assertEquals(2, gateway.writeConfigCalls.size)
            assertEquals(3, gateway.readConfigCalls)
            assertEquals(PluginNoticeKind.ConfigUnknownReloaded, controller.state.value.noticeKind)

            // Remote failure surfaces error cleanly without auto-retry.
            gateway.onWriteConfig = { _, _, _ -> throw DshRemoteException("plugin-config/conflict", "Conflict") }
            controller.saveConfig()
            yield()
            assertEquals(3, gateway.writeConfigCalls.size)
            assertEquals(PluginNoticeKind.ConfigFailed, controller.state.value.noticeKind)
            assertEquals("Conflict", controller.state.value.noticeMessage)
        } finally {
            controller.cancel()
            supervisor.cancel()
        }
    }

    @Test(timeout = 30_000)
    fun cancelDropsInFlightLoadAndPreventsStateMutation(): Unit = runBlocking {
        val supervisor = SupervisorJob(coroutineContext.job)
        val scope = CoroutineScope(coroutineContext + supervisor)
        val gate = CompletableDeferred<List<PluginBundle>>()
        val gateway = FakeGateway(
            onToggleBundle = { _, _ -> error("unexpected") },
        )
        val slowGateway = object : PluginSettingsGateway by gateway {
            override suspend fun listBundles(): List<PluginBundle> = gate.await()
        }
        val controller = PluginSettingsController(slowGateway, scope)
        try {
            controller.load()
            yield()
            assertTrue(controller.state.value.loading)
            controller.cancel()
            gate.complete(listOf(PluginBundle(name = "late")))
            yield()
            assertTrue(controller.state.value.bundles.isEmpty())
        } finally {
            supervisor.cancel()
        }
    }

    @Test
    fun marketUiStateRetainsFiltersCatalogsAndDetailAcrossTabAndSourceSwitches() {
        val officialEntry = MarketEntry(
            "@dsh-go/alpha", "Alpha", "Official entry", "", MarketTarget("1.0.0", "@dsh-go/alpha@1.0.0"),
            false, "low", emptyList(), null, null, emptyList(), true, listed = true,
        )
        val proEntry = MarketEntry(
            "@community/beta", "Beta", "Community entry", "", MarketTarget("2.0.0", "@community/beta@2.0.0"),
            false, "low", emptyList(), null, null, emptyList(), true, listed = true,
        )
        val ui = PluginMarketUiState()
        ui.query = "alpha"
        ui.officialFilter = MarketFilter(category = "tools", order = MarketOrder.Likes)
        ui.communityFilter = MarketFilter(web = true, order = MarketOrder.Newest)
        ui.catalogs = mapOf(MarketSource.Official to listOf(officialEntry), MarketSource.Pro to listOf(proEntry))
        ui.source = MarketSource.Pro
        ui.community = MarketSource.Pro

        assertEquals("alpha", ui.query)
        assertEquals(MarketSource.Pro, ui.source)
        assertEquals("tools", ui.officialFilter.category)
        assertEquals(MarketOrder.Likes, ui.officialFilter.order)
        assertTrue(ui.communityFilter.web)
        assertEquals(MarketOrder.Newest, ui.communityFilter.order)
        assertEquals(proEntry, ui.resolveDetail("@community/beta", MarketSource.Pro))
        assertEquals(officialEntry, ui.resolveDetail("@dsh-go/alpha", MarketSource.Pro))
        assertNull(ui.resolveDetail("@missing/none", MarketSource.Official))
    }

    @Test fun standaloneManagementDependsOnTheUnfilteredCatalog() {
        val caps = PluginHostCapabilities(canListBundles = true, canListPlugins = true)
        val state = PluginSettingsState(capabilities = caps, query = "panel",
            plugins = listOf(PluginEntry("panel", "panel")), bundles = listOf(PluginBundle("other", installed = true)))
        assertTrue(state.filteredBundles("en").isEmpty())
        assertFalse(state.showStandaloneEntries)
        assertFalse(state.copy(bundles = listOf(PluginBundle("hidden"))).showStandaloneEntries)
        val empty = state.copy(bundles = emptyList())
        assertTrue(empty.showStandaloneEntries)
        assertTrue(empty.copy(capabilities = caps.copy(canListBundles = false)).showStandaloneEntries)
        assertFalse(empty.copy(capabilities = caps.copy(canListPlugins = false)).showStandaloneEntries)
    }

    @Test(timeout = 10_000) fun bundleFailureKeepsLoaderManagementUntilRetry(): Unit = runBlocking {
        val entry = PluginEntry("include:panel", "panel")
        val summary = PluginConfigEntrySummary("panel", configurable = true)
        val host = FakeGateway(plugins = listOf(entry), configSummaries = listOf(summary))
        var failed = true
        val gateway = object : PluginSettingsGateway by host {
            override suspend fun listBundles(): List<PluginBundle> {
                if (failed) error("bundle lookup failed")
                return listOf(PluginBundle("tools"))
            }
        }
        val controller = PluginSettingsController(gateway, this)
        controller.load()
        with(controller.state.first { !it.loading }) {
            assertTrue(bundlesFailed && showStandaloneEntries && canChangeEntry)
            assertNull(error)
            assertEquals(listOf(entry), filteredPlugins("en"))
            assertEquals(summary, configSummaryFor(PluginBundleRow(entry.entryId, entry.moduleName)))
        }
        failed = false
        controller.load()
        with(controller.state.first { !it.loading }) {
            assertFalse(bundlesFailed)
            assertFalse(showStandaloneEntries)
        }
        controller.cancel()
    }

    @Test fun configUsesExactEntryThenRowAliasesWithoutCrossingPackages() {
        val row = PluginBundleRow("include:first", "shared", entryId = "opaque")
        val exact = PluginConfigEntrySummary("opaque", "tools", configurable = true)
        val alias = exact.copy(entryId = "first")
        val second = exact.copy(entryId = "include:second")
        val state = PluginSettingsState(configSummaries = listOf(exact, alias, second).associateBy { it.entryId })
        assertEquals(exact, state.configSummaryFor(row, "tools"))
        assertEquals(alias, state.configSummaryFor(row.copy(entryId = null), "tools"))
        assertEquals(second, state.configSummaryFor(PluginBundleRow("second", "shared"), "tools"))
        assertNull(state.configSummaryFor(PluginBundleRow("missing", "shared")))
        assertNull(state.configSummaryFor(row, "other"))
        assertNull(state.copy(summariesFailed = true).configSummaryFor(row))
        assertNull(state.configSummaryFor(row.copy(moduleName = "dsh-product-analytics")))
    }

    @Test
    fun installedPluginCountDeduplicatesBundleOwnedEntriesAndResolvesIncludeConfigSummaries() {
        val thirdParty = PluginBundle(
            name = "my-plugin",
            installed = true,
            rows = listOf(PluginBundleRow("include:my-row", "my-module", entryId = "opaque-1")),
        )
        val official = PluginBundle(
            name = "@deepseek-ai/dsh-base",
            official = true,
            installed = true,
            rows = listOf(PluginBundleRow("include:base-row", "base-mod", entryId = "base-entry")),
        )
        val broken = PluginBundle(
            name = "broken-third-party",
            enabled = true,
            error = PluginManagerError("boom"),
        )
        val hiddenUploader = PluginBundle(
            name = "@deepseek-ai/dsh-session-log-deepseek",
            official = true,
            installed = true,
            rows = listOf(PluginBundleRow("include:log-row", "session-log", entryId = "log-entry")),
        )
        val onDemand = PluginBundle(
            name = "opt-in",
            official = true,
            availability = "missing",
            installTargetSpec = "opt-in@1.0.0",
        )
        val optionalUninstalled = PluginBundle(
            name = "optional-pkg",
            official = true,
            optional = true,
            installed = false,
        )
        val bundles = listOf(thirdParty, official, broken, hiddenUploader, onDemand, optionalUninstalled)
        assertEquals(3, bundles.installedPluginCount())

        val state = PluginSettingsState(
            bundles = bundles,
            plugins = listOf(
                PluginEntry("opaque-1", "my-module"),
                PluginEntry("include:base-row", "base-mod"),
                PluginEntry("log-row", "session-log"),
                PluginEntry("standalone", "extra-mod"),
            ),
            configSummaries = mapOf(
                "my-row" to PluginConfigEntrySummary("my-row", "my-plugin", configurable = true),
                "log-row" to PluginConfigEntrySummary("log-row", "@deepseek-ai/dsh-session-log-deepseek", configurable = true),
            ),
        )
        assertEquals(listOf("standalone"), state.filteredPlugins("en").map { it.entryId })
        assertFalse(state.copy(capabilities = PluginHostCapabilities(
            canListBundles = true, canListPlugins = true)).showStandaloneEntries)
        assertEquals("my-row", state.configSummaryFor(thirdParty.rows.single())?.entryId)
        assertNull(state.configSummaryFor(hiddenUploader.rows.single()))
    }
}

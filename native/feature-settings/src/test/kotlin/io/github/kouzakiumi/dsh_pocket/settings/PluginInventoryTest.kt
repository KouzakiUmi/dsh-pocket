package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import kotlin.time.Duration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class PluginInventoryTest {
    private val s = L10n.of(L10nLocale.En)

    private class Reader(val respond: suspend (String) -> DshRpcResult) : DshCarrier {
        override val kind = "test"
        val calls = mutableListOf<String>()
        override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("unexpected")
        override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
            calls += endpoint
            return respond(endpoint)
        }
    }

    @Test fun bundleLookupSharesOneDisconnectRecoveryAndNeverRetriesChanges(): Unit = runBlocking {
        var reads = 0
        val host = Reader { endpoint ->
            if (endpoint == "pluginManager/listBundles" && ++reads == 2) {
                DshRpcResult.Ok(Json.parseToJsonElement("""[{"name":"dsh-unified-router"}]"""))
            } else throw java.net.ProtocolException("unexpected end of stream")
        }
        val gateway = CarrierPluginSettingsGateway(host)
        assertEquals("dsh-unified-router", readWhenReady({ true }, gateway::listBundles).single().name)
        assertTrue(runCatching { gateway.setBundleEnabled("dsh-unified-router", false) }.isFailure)
        assertEquals(listOf("pluginManager/listBundles", "pluginManager/listBundles",
            "pluginManager/setBundleEnabled"), host.calls)
        var attempts = 0
        val failure = runCatching {
            readWhenReady({ true }) {
                if (++attempts == 1) throw DshTransportException("idle", java.io.EOFException())
                throw java.net.ProtocolException("unexpected end of stream")
            }
        }.exceptionOrNull()
        assertTrue(failure is java.net.ProtocolException)
        assertEquals(2, attempts)
    }

    @Test fun namedMissingInventoryUsesTheLegacyListWithoutWaiting(): Unit = runBlocking(
        HostReadDelay { fail("unexpected wait") },
    ) {
        val host = Reader { endpoint ->
            if (endpoint == "pluginInventory/list") {
                DshRpcResult.Error(DshRemoteException("gateway/invocation-unavailable", "missing",
                    buildJsonObject { put("endpoint", endpoint) }))
            } else DshRpcResult.Ok(JsonArray(emptyList()))
        }
        readInventory(host, s) { true }
        assertEquals(listOf("pluginInventory/list", "pluginManager/listPlugins", "pluginManager/listBundles"), host.calls)
    }

    @Test fun transientRosterFailuresAreRetriedBeforeLoadingSupplementsAndAreNeverWrites() = runBlocking(HostReadDelay {}) {
        var tries = 0
        val host = Reader {
            when (it) {
                "pluginInventory/list" -> when (++tries) {
                    1 -> DshRpcResult.Error(DshRemoteException("gateway/not-ready", "cold"))
                    2 -> throw DshHttpException(503, "busy")
                    else -> DshRpcResult.Ok(Json.parseToJsonElement("""{"entries":[],"agentPresets":[{"id":"p"}]}"""))
                }
                "pluginManager/listBundles" -> DshRpcResult.Ok(JsonArray(emptyList()))
                else -> error("unexpected call")
            }
        }
        assertEquals("p", readInventory(host, s) { true }.presets.single().id)
        assertEquals(List(3) { "pluginInventory/list" } + "pluginManager/listBundles", host.calls)
    }

    @Test fun credentialsCancellationAndObsoleteOwnersCannotFallBackOrReadSupplementaryData() = runBlocking {
        for (failure in listOf(DshRemoteException("forbidden", "access denied"), DshHttpException(401, "login"),
            CancellationException(), DshProtocolException("malformed"))) {
            val host = Reader { throw failure }
            val error = runCatching { readInventory(host, s) { true } }.exceptionOrNull()
            assertEquals(failure::class, error!!::class)
            assertEquals(listOf("pluginInventory/list"), host.calls)
        }
        var current = true
        val retired = Reader {
            current = false
            DshRpcResult.Ok(Json.parseToJsonElement("""{"entries":[]}"""))
        }
        assertTrue(runCatching { readInventory(retired, s) { current } }.isFailure)
        assertEquals(listOf("pluginInventory/list"), retired.calls)
    }

    @Test fun supplementaryRefusalRetiresEvenAnAlreadyDisplayedRoster(): Unit = runBlocking {
        for ((denial, expected) in listOf(
            DshHttpException(403, "refused") to PluginLoadFailure.Forbidden,
            DshRemoteException("pluginManager/unauthorized", "login") to PluginLoadFailure.SignIn,
        )) {
            val published = CompletableDeferred<Unit>()
            val host = Reader { endpoint ->
                when (endpoint) {
                    "pluginInventory/list" -> DshRpcResult.Ok(Json.parseToJsonElement("""{"entries":[]}"""))
                    "pluginManager/listBundles" -> { published.await(); throw denial }
                    else -> error("Unexpected lookup")
                }
            }
            val failure = runCatching {
                withTimeout(5_000) { readInventory(host, s, { published.complete(Unit) }) { true } }
            }.exceptionOrNull()
            assertTrue(published.isCompleted)
            assertEquals(expected, checkNotNull(failure).pluginLoadFailure())
            assertEquals(listOf("pluginInventory/list", "pluginManager/listBundles"), host.calls)
        }
    }

    @Test fun missingApiCanUseListAndFailedSourcesDoNotBlockTheRoster() = runBlocking {
        val published = CompletableDeferred<Unit>()
        val host = Reader {
            when (it) {
                "pluginInventory/list" -> DshRpcResult.Error(DshRemoteException("gateway/method-not-found", "old"))
                "pluginManager/listPlugins" -> DshRpcResult.Ok(Json.parseToJsonElement("""[{"entryId":"a","moduleName":"x"}]"""))
                "pluginManager/listBundles" -> {
                    published.await()
                    throw DshProtocolException("invalid sources")
                }
                else -> error("unexpected")
            }
        }
        val result = withTimeout(5_000L) {
            readInventory(host, s, onRoster = {
                assertEquals("a", it.global.single().entryId)
                published.complete(Unit)
            }) { true }
        }
        assertEquals("a", result.global.single().entryId)
        assertTrue(result.sourcesFailed)
        assertFalse(result.configurationFailed)
        assertEquals(listOf("pluginInventory/list", "pluginManager/listPlugins", "pluginManager/listBundles"), host.calls)
    }

    @Test fun includeAliasesResolveOpaqueRowsWithoutBorrowingSettingsFromTheSameModule() {
        val raw = Json.parseToJsonElement("""{"entries":[
            {"entryId":"opaque","moduleName":"shared"},
            {"entryId":"include:b","moduleName":"shared"},
            {"entryId":"unknown","moduleName":"shared"}
        ],"agentPresets":[{"id":"p","rows":[
            {"entryId":"include:a","moduleName":"shared"},{"moduleName":"shared"}
        ]}]}""").jsonObject
        val bundles = listOf(
            PluginBundle("other", version = "2", rows = listOf(PluginBundleRow("b", "shared"))),
            PluginBundle("tools", version = "1", rows = listOf(PluginBundleRow("include:a", "shared", entryId = "opaque"))),
        )
        val config = listOf(PluginConfigEntrySummary("a", "tools", configurable = true),
            PluginConfigEntrySummary("include:b", "other", configurable = true),
            PluginConfigEntrySummary("shared", configurable = true))
        val data = inventoryOf(raw, bundles, config, s)
        assertEquals(listOf("a", "include:b", null), data.global.map(data::settingsId))
        assertNull(data.global.last().source)
        val preset = data.presets.single().rows
        assertEquals("1", preset.first().version)
        assertEquals(listOf("a", null), preset.map(data::settingsId))
        val exact = PluginConfigEntrySummary("opaque", "tools", configurable = true)
        assertEquals("opaque", data.copy(configuration = config + exact).settingsId(preset.first()))
        val uploader = exact.copy(packageName = "@deepseek-ai/dsh-product-analytics")
        assertNull(data.copy(configuration = config + uploader).settingsId(preset.first()))
        assertNull(data.copy(configurationFailed = true).settingsId(preset.first()))
        assertNull(data.copy(configuration = emptyList()).settingsId(data.global.first()))
        assertNull(data.copy(configuration = listOf(config.first().copy(packageName = "other"))).settingsId(data.global.first()))
    }

    @Test fun exactOwnerAndEntryIconsWinAndOnlyMatchingConfigurationIsAvailable() {
        val raw = Json.parseToJsonElement("""{"entries":[
            {"entryId":"include:x","moduleName":"shared","meta":{"title":"语音"}},
            {"entryId":"include:y","moduleName":"shared","meta":{"icon":"own"}},
            {"entryId":"include:agent-loop","moduleName":"loop"}
        ]}""").jsonObject
        val bundles = listOf("y", "x").map { id ->
            PluginBundle(id, meta = PluginDisplayMeta(icon = "bundle-" + id),
                rows = listOf(PluginBundleRow(id, "shared", entryId = "include:" + id)))
        }
        val data = inventoryOf(raw, bundles, listOf(PluginConfigEntrySummary("x", configurable = true),
            PluginConfigEntrySummary("agent-loop")), s)
        assertEquals(listOf("bundle-x", "own", null), data.global.map { it.icon })
        assertEquals(listOf(true, false, true), data.global.map(data::hasSettings))
        assertFalse(data.copy(configurationFailed = true).hasSettings(data.global.first()))
    }

    @Test fun groupsBrokenBeforeNamedEntriesAndKeepsConditionalPresetsSeparate() {
        val snapshot = Json.parseToJsonElement("""{
          "entries":[
            {"entryId":"include:a","moduleName":"a","enabled":true,"fiberPhase":"active","meta":{"title":{"en":"A","zh-CN":"组件"}}},
            {"entryId":"include:b","moduleName":"cordis-plugin-b","enabled":false},
            {"entryId":"broken","moduleName":"failed","enabled":false,"fiberPhase":"failed"},
            {"entryId":"deadbeef","moduleName":"local","meta":{"title":"本地"}}
          ],
          "agentPresets":[{"id":"minimal","isDefault":true,"rows":[
            {"entryId":"b","moduleName":"cordis-plugin-b","enabled":"conditional","condition":"env"},
            {"entryId":"a","moduleName":"a","enabled":"conditional","fiberPhase":"failed"}
          ]},{"id":"other","broken":"bad config"}]
        }""").jsonObject
        val row = PluginBundleRow("a", "a", entryId = "include:a")
        val bundles = listOf(PluginBundle("old", rows = listOf(row)),
            PluginBundle("@deepseek-ai/dsh-base", enabled = true, version = "1.0", rows = listOf(row)))
        val data = inventoryOf(snapshot, bundles, emptyList(), s)
        val (groups, system) = data.groups(s, "")
        assertEquals(listOf(s.pluginsError, s.stateBundleBuiltIn + " · 1.0", s.stateConfigFile), groups.map { it.first })
        assertEquals("b", system.single().title)
        assertEquals(listOf("minimal"), system.single().enabledIn)
        val component = data.groups(s, "A   INCLUDE:A").first.single().second.single()
        assertEquals("a", component.rowId)
        assertEquals("A", component.title)
        assertEquals(ComponentState.Running, component.state)
        assertTrue(component.enabledIn.isEmpty())
        val zh = L10n.of(L10nLocale.Zh)
        val zhData = inventoryOf(snapshot, bundles, emptyList(), zh)
        assertEquals("组件", zhData.groups(zh, "组件   INCLUDE:A").first.single().second.single().title)
        val enOnlySnapshot = Json.parseToJsonElement("""{"entries":[
            {"entryId":"include:en","moduleName":"en-plugin","enabled":true,"meta":{"title":{"en":"English Tool"}}}
        ]}""").jsonObject
        val enOnly = inventoryOf(enOnlySnapshot, emptyList(), emptyList(), s).global.single()
        assertFalse(enOnly.system)
        assertEquals("English Tool", enOnly.title)
        val preset = data.presets.first()
        assertTrue(preset.isDefault)
        assertEquals(listOf(ComponentState.Conditional, ComponentState.Failed), preset.rows.map { it.state })
        assertEquals("env", preset.rows.first().condition)
        assertEquals("bad config", data.presets.last().broken)
    }

    @Test fun restrictedHostsOnlyReadTheExistingPluginListAndRejectAnExpiredOwner() = runBlocking {
        val calls = mutableListOf<String>()
        val host = object : DshCarrier {
            override val kind = "test"
            override fun allowsEndpoint(endpoint: String) = endpoint == "pluginManager/listPlugins"
            override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("unexpected")
            override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
                calls += endpoint
                return DshRpcResult.Ok(Json.parseToJsonElement("""[{"entryId":"include:x","moduleName":"x"}]"""))
            }
        }
        assertEquals("x", readInventory(host, s) { true }.global.single().rowId)
        assertTrue(runCatching { readInventory(host, s) { false } }.isFailure)
        assertEquals(listOf("pluginManager/listPlugins"), calls)
    }
}

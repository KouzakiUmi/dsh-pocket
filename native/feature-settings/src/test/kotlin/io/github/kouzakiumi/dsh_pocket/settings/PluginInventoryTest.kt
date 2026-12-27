package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import kotlin.time.Duration
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class PluginInventoryTest {
    private val s = L10n.of(L10nLocale.En)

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
        val component = data.groups(s, "组件   INCLUDE:A").first.single().second.single()
        assertEquals("a", component.rowId)
        assertEquals(ComponentState.Running, component.state)
        assertTrue(component.enabledIn.isEmpty())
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

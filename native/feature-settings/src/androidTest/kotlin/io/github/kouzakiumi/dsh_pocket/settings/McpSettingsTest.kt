package io.github.kouzakiumi.dsh_pocket.settings

import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10nLocale
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonCancel
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.connectorsProbe
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.connectorsProbeOk
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.connectorsRestart
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshMuxFrameHandler
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshMuxLink
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshMuxLossHandler
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshMuxOptions
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRpcResult
import kotlin.time.Duration
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import androidx.compose.ui.test.onAllNodesWithTag

class McpSettingsTest {

    @get:Rule
    val rule = createComposeRule()

    private val en = L10n.of(L10nLocale.En)

    private open class UnsupportedCarrier : DshCarrier {
        override val kind: String = "unsupported"
        override fun allowsEndpoint(endpoint: String): Boolean = false
        override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult =
            DshRpcResult.Ok(JsonObject(emptyMap()))
        override suspend fun openLink(options: DshMuxOptions): DshMuxLink = object : DshMuxLink {
            override fun start(onFrame: DshMuxFrameHandler, onLost: DshMuxLossHandler) = Unit
            override fun open(streamId: String, endpoint: String, payload: JsonObject) = Unit
            override fun sendItem(streamId: String, value: JsonElement?) = Unit
            override fun endUplink(streamId: String) = Unit
            override fun cancel(streamId: String) = Unit
            override suspend fun close(code: Int, reason: String) = Unit
        }
    }

    @Test
    fun unsupportedCarrierShowsUnsupportedMessage() {
        rule.setContent {
            DshTheme(darkTheme = false) {
                McpSettings(carrier = UnsupportedCarrier(), strings = en, onBack = {})
            }
        }
        rule.onNodeWithTag(McpSettingsTags.Root).assertIsDisplayed()
        rule.onNodeWithTag(McpSettingsTags.Unsupported).assertIsDisplayed()
    }

    @Test
    fun hostOnlyMcpCanShowInheritedServersButNeverEditAReadOnlyProfile() {
        val carrier = object : UnsupportedCarrier() {
            override fun allowsEndpoint(endpoint: String) = endpoint == "settings/describe"
            override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
                assertEquals("settings/describe", endpoint)
                return DshRpcResult.Ok(Json.parseToJsonElement(
                    """{"namespaces":[{"ns":"mcp-manager","revision":2,
                         "value":{"servers":{"docs":{"transport":"stdio","command":"tool"}}},
                         "user":{"servers":{}},"base":{"servers":{"docs":{}}}}]}"""
                ))
            }
        }
        rule.setContent { DshTheme(darkTheme = false) { McpSettings(carrier, en, onBack = {}) } }
        rule.onNodeWithTag("mcp-host-add").assertDoesNotExist()
        rule.onNodeWithTag("mcp-host-docs").performClick()
        rule.onNodeWithTag("mcp-host-form").assertIsDisplayed()
        rule.onNodeWithTag("mcp-host-enabled").performScrollTo().assertIsNotEnabled()
        rule.onNodeWithTag("mcp-host-save").assertDoesNotExist()
        rule.onNodeWithTag("mcp-host-delete").assertDoesNotExist()
    }

    @Test
    fun backFromAnEmbeddedPluginListReturnsToMcpBeforeExitingSettings() {
        var access = true
        var exits = 0
        lateinit var back: OnBackPressedDispatcher
        val carrier = object : UnsupportedCarrier() {
            override fun allowsEndpoint(endpoint: String) = access && endpoint == "pluginManager/listBundles"
            override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?) =
                DshRpcResult.Ok(Json.parseToJsonElement("""[
                    {"name":"${CarrierMcpSettingsGateway.CONNECTORS}","version":"0.4.0","installed":true},
                    {"name":"${OfficialConnector.Feishu.pkg}","installed":true,"enabled":true}
                ]"""))
        }
        rule.setContent {
            back = checkNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
            BackHandler { exits++ }
            DshTheme(darkTheme = false) { McpSettings(carrier, en, onBack = { exits++ }) }
        }
        rule.onNodeWithTag("connector-feishu").performScrollTo().assertIsEnabled()
        // The menu still has the connector, but opening it now yields the unsupported list.
        rule.runOnIdle { access = false }
        rule.onNodeWithTag("connector-feishu").performClick()
        rule.onNodeWithTag(PluginSettingsTags.Unsupported).assertExists()
        rule.runOnIdle { back.onBackPressed() }
        rule.onNodeWithTag(McpSettingsTags.Root).assertExists()
        rule.runOnIdle {
            assertEquals(0, exits)
            back.onBackPressed()
            assertEquals(1, exits)
        }
    }

    private fun manager(snapshot: String, method: String, response: String, calls: MutableList<String>) =
        object : DshCarrier, DshMuxLink {
            override val kind = "remote-relay"
            private lateinit var frame: DshMuxFrameHandler
            override fun allowsEndpoint(endpoint: String) = endpoint == "mcpManager/watch" || endpoint == method
            override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
                assertEquals(method, endpoint)
                calls.add(endpoint)
                return DshRpcResult.Ok(Json.parseToJsonElement(response))
            }
            override suspend fun openLink(options: DshMuxOptions): DshMuxLink = this
            override fun start(onFrame: DshMuxFrameHandler, onLost: DshMuxLossHandler) { frame = onFrame }
            override fun open(streamId: String, endpoint: String, payload: JsonObject) {
                frame(buildJsonObject {
                    put("streamId", streamId)
                    put("type", "item")
                    put("value", Json.parseToJsonElement(snapshot))
                })
            }
            override fun sendItem(streamId: String, value: JsonElement?) = error("no uplink")
            override fun endUplink(streamId: String) = error("no uplink")
            override fun cancel(streamId: String) = Unit
            override suspend fun close(code: Int, reason: String) = Unit
        }

    @Test
    fun hostFormHandsOffAnExistingAuthorizationOnlyOnExplicitTapWithoutConnectorExports() {
        val opened = mutableListOf<String>()
        val calls = mutableListOf<String>()
        val url = "https://auth.example.test/authorize?state=private"
        val carrier = manager(
            """[{"name":"mail","configured":true,"status":{"state":"waiting-authorization"},
                "authorization":{"id":"op","phase":"pending","authorizationUrl":"$url"}}]""",
            "settings/describe",
            """{"namespaces":[{"ns":"mcp-manager","revision":2,"value":{"servers":{
                "mail":{"transport":"streamable-http","url":"https://mail.example.test","oauth":{}}}}}]}""",
            calls,
        )
        rule.setContent {
            val scope = rememberCoroutineScope()
            val accounts = remember {
                ConnectorAccounts(PresetHost(carrier) { true }, scope, { false }) { opened.add(it) }
            }
            CompositionLocalProvider(LocalConnectorAccounts provides accounts) {
                DshTheme(darkTheme = false) { McpSettings(carrier, en, onBack = {}, safeMode = false) }
            }
        }
        rule.onNodeWithTag("mcp-host-mail").performClick()
        rule.runOnIdle { assertEquals(emptyList<String>(), opened) }
        rule.onNodeWithTag("mcp-host-save").assertDoesNotExist()
        rule.onNodeWithTag("mcp-host-authorize").performScrollTo().assertIsDisplayed().assertIsEnabled().performClick()
        rule.runOnIdle {
            assertEquals(listOf(url), opened)
            assertEquals(listOf("settings/describe"), calls)
        }
    }

    @Test
    fun managerCanBeUsedWithoutTheConnectorsEditorAndHonorsHostPermissions() {
        val calls = mutableListOf<String>()
        val carrier = manager(
            """[{"name":"mail","configured":true,"status":{"state":"connected","toolCount":1}}]""",
            "mcpManager/probe",
            """{"ok":true,"durationMs":5,"closeConfirmed":true,"toolNames":["send"],"truncated":false}""",
            calls,
        )
        rule.setContent {
            DshTheme(darkTheme = false) { McpSettings(carrier, en, onBack = {}) }
        }
        rule.onNodeWithTag(McpSettingsTags.Add).assertDoesNotExist()
        rule.onNodeWithTag("mcp-actions-mail").performClick()
        rule.onNodeWithText(en.connectorsRestart).assertDoesNotExist()
        rule.runOnIdle { assertEquals(0, calls.size) }
        rule.onNodeWithText(en.connectorsProbe).performClick()
        rule.onNodeWithText(en.connectorsProbeOk(5L)).assertIsDisplayed()
        rule.runOnIdle { assertEquals(listOf("mcpManager/probe"), calls) }
    }

    @Test
    fun inheritedHidesDeleteAndStdioSaveAndDeleteRequireConfirmation() {
        val deleted = mutableListOf<String>()
        var saved = 0
        val inherited = CustomMcpServer(id = "inh", name = "builtin", inherited = true, state = "on")
        val custom = CustomMcpServer(id = "c1", name = "custom", inherited = false, state = "off")
        var state by mutableStateOf(
            McpSettingsState(
                capabilities = McpHostCapabilities(canListCustom = true, canSave = true, canRemove = true, canToggle = true),
                available = true,
                revision = "r1",
                servers = listOf(inherited, custom),
            ),
        )

        rule.setContent {
            DshTheme(darkTheme = false) {
                McpSettingsContent(
                    state = state,
                    strings = en,
                    onBack = { state = state.copy(page = McpPageMode.List) },
                    onRefresh = {},
                    onStartAdd = { state = state.copy(page = McpPageMode.Edit()) },
                    onStartEdit = {},
                    onToggle = { _, _ -> },
                    onDelete = { s -> deleted.add(s.id) },
                    onUpdateDraft = { fn -> state = state.copy(draft = fn(state.draft)) },
                    onValidate = { true },
                    onSave = { saved += 1 },
                    onDismissBanner = {},
                )
            }
        }

        // Inherited server hides delete button.
        rule.onNodeWithTag(McpSettingsTags.serverRow("inh")).assertIsDisplayed()
        rule.onNodeWithTag(McpSettingsTags.serverDelete("inh")).assertDoesNotExist()

        // Custom server deletion requires explicit confirmation dialog.
        rule.onNodeWithTag(McpSettingsTags.serverDelete("c1")).performClick()
        rule.onNodeWithTag(McpSettingsTags.DeleteDialog).assertIsDisplayed()
        rule.runOnIdle { assertTrue(deleted.isEmpty()) }
        rule.onNodeWithTag(McpSettingsTags.DeleteConfirm).performClick()

        // Stdio local-command save requires explicit risk confirmation dialog.
        rule.runOnIdle {
            assertEquals(listOf("c1"), deleted)
            state = state.copy(
                page = McpPageMode.Edit(),
                draft = McpServerDraft(name = "local-cmd", transport = McpTransport.Stdio, command = "node"),
            )
        }
        fun requestSave() {
            rule.onNodeWithTag(McpSettingsTags.Save)
                .performScrollTo().assertIsDisplayed().assertIsEnabled().performClick()
            rule.onNodeWithTag(McpSettingsTags.RiskDialog).assertIsDisplayed()
            rule.runOnIdle { assertEquals(0, saved) }
        }
        requestSave()
        rule.onNodeWithText(en.commonCancel).performClick()
        rule.onNodeWithTag(McpSettingsTags.RiskDialog).assertDoesNotExist()
        rule.runOnIdle { assertEquals(0, saved) }
        requestSave()
        rule.onNodeWithTag(McpSettingsTags.RiskConfirm).performClick()
        rule.runOnIdle { assertEquals(1, saved) }
    }

    @Test
    fun editFormSeparatesBasicRemoteAuthLocalAccountEnvAdvancedAndProbeGroups() {
        var state by mutableStateOf(
            McpSettingsState(
                capabilities = McpHostCapabilities(canListCustom = true, canSave = true, canRemove = true, canToggle = true),
                available = true,
                revision = "r1",
                page = McpPageMode.Edit(),
                draft = McpServerDraft(name = "svc", transport = McpTransport.StreamableHttp),
            ),
        )
        rule.setContent {
            DshTheme(darkTheme = false) {
                McpSettingsContent(
                    state = state,
                    strings = en,
                    onBack = { state = state.copy(page = McpPageMode.List) },
                    onRefresh = {},
                    onStartAdd = {},
                    onStartEdit = {},
                    onToggle = { _, _ -> },
                    onDelete = { },
                    onUpdateDraft = { fn -> state = state.copy(draft = fn(state.draft)) },
                    onValidate = { true },
                    onSave = { },
                    onDismissBanner = {},
                )
            }
        }
        rule.waitUntil(5_000) {
            rule.onAllNodesWithTag("mcp-group-basic").fetchSemanticsNodes().isNotEmpty()
        }
        for (tag in listOf("mcp-group-basic", "mcp-group-remote", "mcp-group-auth", "mcp-group-headers")) {
            rule.onNodeWithTag(tag).performScrollTo().assertIsDisplayed()
        }
        for (tag in listOf("mcp-group-account", "mcp-group-advanced", "mcp-group-probe")) {
            rule.onNodeWithTag(tag).assertExists()
        }
        rule.onNodeWithTag(McpSettingsTags.UrlInput).assertExists()
        rule.onNodeWithTag("mcp-group-local").assertDoesNotExist()

        rule.onNodeWithTag(McpSettingsTags.TransportStdio).performScrollTo().performClick()
        rule.waitUntil(5_000) {
            rule.onAllNodesWithTag("mcp-group-local").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag("mcp-group-local").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("mcp-group-env").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("mcp-group-remote").assertDoesNotExist()
        rule.onNodeWithTag("mcp-group-auth").assertDoesNotExist()
    }
}

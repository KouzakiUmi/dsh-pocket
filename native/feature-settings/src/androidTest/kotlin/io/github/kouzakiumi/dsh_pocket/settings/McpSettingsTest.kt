package io.github.kouzakiumi.dsh_pocket.settings

import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.performTextReplacement
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRemoteException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshTransportException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.hostCardUnconfirmed
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.pluginConfigDiscard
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
        rule.runOnIdle {
            back.onBackPressed()
            assertEquals("The embedded list must consume Back", 0, exits)
        }
        rule.onNodeWithTag(PluginSettingsTags.Unsupported).assertDoesNotExist()
        rule.onNodeWithTag(McpSettingsTags.Root).assertIsDisplayed()
        rule.runOnIdle {
            assertEquals(0, exits)
            back.onBackPressed()
            assertEquals(1, exits)
        }
    }

    private class AdvancedHost : PluginSettingsGateway by CarrierPluginSettingsGateway(UnsupportedCarrier()) {
        private val value = buildJsonObject {
            put("transport", "streamable-http")
            put("url", "https://docs.example.test")
            put("startupTimeoutMs", 1000)
        }
        val server = CustomMcpServer("id", "docs", false, "on", value)
        val edit = McpAdvancedEdit(server)
        val rows = object : McpSettingsGateway by CarrierMcpSettingsGateway(UnsupportedCarrier()) {
            override fun capabilities() = McpHostCapabilities(canListCustom = true, canSave = true)
            override suspend fun listCustomServers() = CustomMcpServerList(true, "r1", listOf(server))
            // Interface delegation would otherwise subscribe to the unsupported carrier.
            override fun customServers() = kotlinx.coroutines.flow.flow { emit(listCustomServers()) }
        }
        var reads = 0
        val writes = mutableListOf<String>()
        val release = CompletableDeferred<Unit>()
        var failure: Exception? = null
        var readFailure: Exception? = null
        var pauseRead: (suspend () -> Unit)? = null
        var authorized = true
        var closed = 0
        lateinit var back: OnBackPressedDispatcher

        override fun isCurrent() = authorized
        override suspend fun readPluginConfig(entryId: String): PluginConfigEntryDetail {
            val rev = ++reads
            pauseRead?.invoke()
            readFailure?.let { throw it }
            val next = if (rev == 1) value else buildJsonObject {
                put("transport", "streamable-http")
                put("url", "https://docs.example.test")
                put("startupTimeoutMs", 3000)
                put("closeTimeoutMs", 4000)
            }
            return PluginConfigEntryDetail(entryId, "r$rev", JsonObject(emptyMap()), next)
        }

        override suspend fun writePluginConfig(
            entryId: String, revision: String, ops: List<PluginConfigOp>,
        ): PluginConfigEntryDetail {
            writes += revision
            release.await()
            failure?.let { throw it }
            return PluginConfigEntryDetail(entryId, "ok", JsonObject(emptyMap()), value)
        }
    }

    private fun openAdvanced(host: AdvancedHost) {
        rule.setContent {
            host.back = checkNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
            val scope = rememberCoroutineScope()
            val controller = remember { McpSettingsController(host.rows, scope) }
            var ready by remember { mutableStateOf(false) }
            LaunchedEffect(controller) {
                controller.load()
                controller.state.first { it.servers.isNotEmpty() }
                controller.startEdit(host.server)
                ready = true
            }
            DshTheme(darkTheme = false) {
                if (ready && host.edit.visible) McpAdvancedPage(host, controller, host.edit, en, Modifier, scope) {
                    host.closed++
                    host.edit.visible = false
                }
            }
        }
        rule.waitUntil(5_000) {
            rule.onAllNodesWithTag("mcp-host-startupTimeoutMs").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag("mcp-host-startupTimeoutMs").performScrollTo().assertIsEnabled().performTextReplacement("2")
        rule.onNodeWithTag("mcp-advanced-save").performClick()
    }

    @Test fun advancedConflictRefreshOnlyReadsAndDoesNotOverwriteOtherFields() {
        val host = AdvancedHost()
        host.failure = DshRemoteException("plugin-config/conflict", "private message")
        host.release.complete(Unit)
        openAdvanced(host)
        rule.runOnIdle { host.readFailure = DshTransportException("offline") }
        rule.onNodeWithTag("mcp-advanced-refresh").assertIsEnabled().performClick()
        rule.onNodeWithTag("mcp-host-startupTimeoutMs").assertTextContains("2").assertIsNotEnabled()
        rule.runOnIdle { host.readFailure = null }
        rule.onNodeWithTag("mcp-advanced-refresh").performClick()
        rule.onNodeWithTag("mcp-advanced-keep").performClick()
        rule.onNodeWithTag("mcp-host-startupTimeoutMs").assertTextContains("2").assertIsEnabled()
        rule.onNodeWithTag("mcp-host-closeTimeoutMs").assertTextContains("4")
        rule.runOnIdle {
            assertEquals(listOf("r1"), host.writes)
            host.failure = null
        }
        rule.onNodeWithTag("mcp-advanced-save").performClick()
        rule.runOnIdle {
            assertEquals(listOf("r1", "r3"), host.writes)
            assertEquals(1, host.closed)
        }
    }

    @Test fun advancedUncertainWriteCanUseFreshHostValuesWithoutAnotherWrite() {
        val host = AdvancedHost()
        host.failure = DshTransportException("lost")
        host.release.complete(Unit)
        openAdvanced(host)
        rule.onNodeWithTag("mcp-advanced-refresh").performClick()
        rule.onNodeWithTag("mcp-advanced-latest").performClick()
        rule.onNodeWithTag("mcp-host-startupTimeoutMs").assertTextContains("3").assertIsEnabled()
        rule.onNodeWithTag("mcp-advanced-save").performClick()
        rule.runOnIdle { assertEquals(listOf("r1"), host.writes); assertEquals(1, host.closed) }
    }

    @Test fun backDuringAnAdvancedSaveLeavesTheEditorAndTheParentRetainsTheReceipt() {
        val host = AdvancedHost()
        openAdvanced(host)
        rule.runOnIdle { assertTrue(host.edit.saving); host.back.onBackPressed() }
        rule.onNodeWithTag("mcp-advanced-form").assertDoesNotExist()
        rule.runOnIdle {
            assertTrue(host.edit.saving)
            host.failure = DshTransportException("lost")
            host.release.complete(Unit)
        }
        rule.runOnIdle {
            assertTrue(host.edit.locked)
            assertEquals(0, host.closed)
            assertEquals(listOf("r1"), host.writes)
            host.edit.visible = true
        }
        rule.onNodeWithTag("mcp-advanced-refresh").assertIsEnabled()
        rule.onNodeWithTag("mcp-host-startupTimeoutMs").assertTextContains("2")
        rule.runOnIdle { assertEquals(1, host.reads) }
    }

    @Test fun advancedSaveFromARetiredGrantCannotPopTheFormOrExposeItsDraft() {
        val host = AdvancedHost()
        openAdvanced(host)
        rule.runOnIdle {
            assertTrue(host.edit.saving)
            host.authorized = false
            host.release.complete(Unit)
        }
        rule.onNodeWithTag("mcp-advanced-form").assertExists()
        rule.onNodeWithTag("mcp-host-startupTimeoutMs").assertDoesNotExist()
        rule.runOnIdle {
            assertEquals(null, host.edit.detail)
            assertEquals("", host.edit.draft["startupTimeoutMs"])
            assertEquals(0, host.closed)
            assertEquals(listOf("r1"), host.writes)
        }
    }

    @Test fun backDuringAdvancedRecheckRejectsLateValuesAndKeepsTheDiscardDecision() {
        val host = AdvancedHost()
        host.failure = DshRemoteException("plugin-config/conflict", "private message")
        host.release.complete(Unit)
        openAdvanced(host)
        val started = CompletableDeferred<Unit>()
        val reply = CompletableDeferred<Unit>()
        val done = CompletableDeferred<Unit>()
        host.pauseRead = {
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                started.complete(Unit)
                reply.await()
                done.complete(Unit)
            }
        }
        try {
            rule.onNodeWithTag("mcp-advanced-refresh").performClick()
            rule.waitUntil(5_000) { started.isCompleted }
            rule.runOnIdle { host.back.onBackPressed() }
            rule.onNodeWithText(en.pluginConfigDiscard).assertExists()
        } finally { reply.complete(Unit) }
        rule.waitUntil(5_000) { done.isCompleted }
        rule.onNodeWithTag("mcp-advanced-keep").assertDoesNotExist()
        rule.onNodeWithText(en.commonCancel).performClick()
        rule.onNodeWithTag("mcp-host-startupTimeoutMs").assertTextContains("2")
        rule.onNodeWithTag("mcp-advanced-refresh").assertIsEnabled()
        rule.runOnIdle {
            assertEquals(0, host.closed)
            assertEquals(listOf("r1"), host.writes)
            host.back.onBackPressed()
        }
        rule.onNodeWithText(en.pluginConfigDiscard).performClick()
        rule.runOnIdle { assertEquals(1, host.closed) }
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

    @Test fun lostImportAndFailedRescanKeepTheSourceAndPicksWithoutReplayingTheWrite() {
        val watch = manager("""{"available":true,"revision":"1","servers":[]}""", "", "", mutableListOf())
        val scan = Json.parseToJsonElement("""[
            {"kind":"codex","path":"one","state":"read","servers":[
                {"id":"a","digest":"aa","name":"Unchecked","disabled":false}]},
            {"kind":"claude-code","path":"two","state":"read","servers":[
                {"id":"b","digest":"bb","name":"Selected","disabled":true}]}
        ]""")
        var reads = 0
        val writes = mutableListOf<JsonObject>()
        val gate = CompletableDeferred<Unit>()
        val carrier = object : DshCarrier by watch {
            override fun allowsEndpoint(endpoint: String) = endpoint.startsWith("connectors/")
            override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
                return when (endpoint) {
                    "connectors/scanImports" -> {
                        if (++reads == 2) throw DshTransportException("scan offline")
                        if (reads == 3) gate.await()
                        DshRpcResult.Ok(scan)
                    }
                    "connectors/importServers" -> {
                        writes.add(args)
                        throw DshTransportException("lost reply")
                    }
                    else -> error("unexpected request")
                }
            }
        }
        val gateway = CarrierMcpSettingsGateway(carrier)
        rule.setContent { DshTheme(darkTheme = false) { McpImportSheet(gateway, en) {} } }
        rule.onNodeWithText("Unchecked").assertIsOn().performClick()
        rule.onNodeWithText("Claude Code").performClick()
        rule.onNodeWithText("Selected").assertIsOff().performClick()
        rule.onNodeWithTag("mcp-import-confirm").performClick()
        rule.onNodeWithText(en.hostCardUnconfirmed).assertIsDisplayed()
        rule.onNodeWithText("Selected").assertIsOn()
        rule.onNodeWithTag("mcp-import-confirm").assertDoesNotExist()
        rule.onNodeWithTag("mcp-import-rescan").performClick()
        rule.onNodeWithText("Selected").assertIsOn()
        rule.onNodeWithTag("mcp-import-rescan").performClick()
        rule.onNodeWithText("Selected").assertIsOn().assertIsNotEnabled()
        rule.runOnIdle { gate.complete(Unit) }
        rule.onNodeWithText("Selected").assertIsOn().assertIsEnabled()
        rule.onNodeWithTag("mcp-import-confirm").assertIsEnabled()
        rule.onNodeWithText("Codex").performClick()
        rule.onNodeWithText("Unchecked").assertIsOff()
        rule.runOnIdle {
            assertEquals(3, reads)
            assertEquals(listOf(Json.parseToJsonElement("""{"picks":[{"id":"b","digest":"bb"}]}""")), writes)
        }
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

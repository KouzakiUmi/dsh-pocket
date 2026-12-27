package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10nLocale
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
import org.junit.Rule
import org.junit.Test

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
        rule.onNodeWithTag("mcp-host-save").assertDoesNotExist()
        rule.onNodeWithTag("mcp-host-delete").assertDoesNotExist()
    }

    @Test
    fun managerCanBeUsedWithoutTheConnectorsEditorAndHonorsHostPermissions() {
        val calls = mutableListOf<String>()
        val carrier = object : DshCarrier, DshMuxLink {
            override val kind = "remote-relay"
            private lateinit var frame: DshMuxFrameHandler
            override fun allowsEndpoint(endpoint: String) = endpoint in setOf("mcpManager/watch", "mcpManager/probe")
            override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
                calls.add(endpoint)
                return DshRpcResult.Ok(Json.parseToJsonElement(
                    """{"ok":true,"durationMs":5,"closeConfirmed":true,"toolNames":["send"],"truncated":false}"""
                ))
            }
            override suspend fun openLink(options: DshMuxOptions): DshMuxLink = this
            override fun start(onFrame: DshMuxFrameHandler, onLost: DshMuxLossHandler) { frame = onFrame }
            override fun open(streamId: String, endpoint: String, payload: JsonObject) {
                frame(buildJsonObject {
                    put("streamId", streamId)
                    put("type", "item")
                    put("value", Json.parseToJsonElement(
                        """[{"name":"mail","configured":true,"status":{"state":"connected","toolCount":1}}]"""
                    ))
                })
            }
            override fun sendItem(streamId: String, value: JsonElement?) = error("no uplink")
            override fun endUplink(streamId: String) = error("no uplink")
            override fun cancel(streamId: String) = Unit
            override suspend fun close(code: Int, reason: String) = Unit
        }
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
        rule.onNodeWithTag(McpSettingsTags.DeleteConfirm).performClick()
        assertEquals(listOf("c1"), deleted)

        // Stdio local-command save requires explicit risk confirmation dialog.
        state = state.copy(
            page = McpPageMode.Edit(),
            draft = McpServerDraft(name = "local-cmd", transport = McpTransport.Stdio, command = "node"),
        )
        rule.waitForIdle()
        rule.onNodeWithTag(McpSettingsTags.Save).performClick()
        rule.onNodeWithTag(McpSettingsTags.RiskDialog).assertIsDisplayed()
        rule.onNodeWithTag(McpSettingsTags.RiskConfirm).performClick()
        assertEquals(1, saved)
    }
}

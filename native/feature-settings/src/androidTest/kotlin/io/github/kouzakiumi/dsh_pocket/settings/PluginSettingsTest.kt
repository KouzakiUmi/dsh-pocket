package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10nLocale
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.pluginsMarketTitle
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonClose
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonLater
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.pluginsRestartEngine
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.phoneSafeRestartIncomplete
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshMuxFrameHandler
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshMuxLink
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshMuxLossHandler
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshMuxOptions
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRpcResult
import kotlin.time.Duration
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class PluginSettingsTest {

    @get:Rule
    val rule = createComposeRule()

    private val en = L10n.of(L10nLocale.En)

    @Test fun restartIsExplicitAndARejectedRestartIsNeverRetried() {
        var visible by mutableStateOf(true)
        var actions = 0
        rule.setContent {
            DshTheme(darkTheme = false) {
                if (visible) PluginRestartDialog(en, "Test plugin", restart = {
                    actions++
                    error("refused")
                }) { visible = false }
            }
        }
        rule.onNodeWithText(en.commonLater).performClick()
        rule.runOnIdle {
            assertEquals(false, visible)
            assertEquals(0, actions)
            visible = true
        }
        rule.onNodeWithText(en.pluginsRestartEngine).performClick()
        rule.onNodeWithText(en.phoneSafeRestartIncomplete).assertIsDisplayed()
        rule.onNodeWithText(en.pluginsRestartEngine).assertDoesNotExist()
        rule.onNodeWithText(en.commonClose).performClick()
        rule.runOnIdle { assertEquals(1, actions) }
    }

    @Test fun relayRemovalOffersOnlyTheComputerCommand() {
        var visible by mutableStateOf(true)
        val bundle = PluginBundle(name = "fixture", installed = true, removable = true)
        rule.setContent {
            DshTheme(darkTheme = false) {
                if (visible) PluginCommandSheet(en, PluginChange(bundle, null), { true }) { visible = false }
            }
        }
        rule.onNodeWithText("dsh plugin --profile web remove fixture").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("plugins-computer-copy").assertExists()
        rule.onNodeWithText(en.commonClose).performScrollTo().performClick()
        rule.runOnIdle { assertEquals(false, visible) }
    }

    private class UnsupportedCarrier : DshCarrier {
        override val kind: String = "unsupported"
        override fun allowsEndpoint(endpoint: String): Boolean = false
        override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult =
            DshRpcResult.Ok(JsonArray(emptyList()))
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
    fun unsupportedCarrierDisplaysUnsupportedState() {
        rule.setContent {
            DshTheme(darkTheme = false) {
                PluginSettings(
                    carrier = UnsupportedCarrier(),
                    strings = en,
                    onBack = {},
                )
            }
        }
        rule.onNodeWithTag(PluginSettingsTags.Root).assertIsDisplayed()
        rule.onNodeWithTag(PluginSettingsTags.Unsupported).assertIsDisplayed()
        rule.onNodeWithText(en.pluginsMarketTitle).assertIsDisplayed()
    }

    @Test
    fun installedTabOpensManagerOnlyConnectorsAndLimitsFileImportsToLocalRuntime() {
        val carrier = object : DshCarrier by UnsupportedCarrier() {
            override fun allowsEndpoint(endpoint: String) = endpoint in setOf(
                "mcpManager/watch", "pluginManager/listBundles", "pluginManager/installBundle", "pluginManager/removeBundle",
            )
        }
        var opened = 0
        var local by mutableStateOf(true)
        rule.setContent {
            DshTheme(darkTheme = false) {
                PluginSettings(carrier, en, {}, local = local, localDirect = if (local) false else null,
                    onConnectors = { opened++ })
            }
        }
        rule.onNodeWithTag("plugins-installed").assertIsSelected()
        rule.onNodeWithTag("plugins-import-local").assertIsDisplayed()
        rule.onNodeWithTag("plugins-connectors").performScrollTo().performClick()
        rule.runOnIdle { assertEquals(1, opened); local = false }
        rule.onNodeWithTag("plugins-import-local").assertDoesNotExist()
        rule.onNodeWithTag("plugins-connectors").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun listSearchToggleDetailAndRedactedConfigFlow() {
        val toggles = mutableListOf<Pair<String, Boolean>>()
        var saved = 0
        var connectors = 0
        val detail = PluginConfigEntryDetail.fromJson(
            Json.parseToJsonElement(
                """
                {
                  "v": 1,
                  "entryId": "search",
                  "revision": "r1",
                  "writable": true,
                  "schema": {
                    "uid": "root",
                    "refs": {
                      "root": {"type": "object", "dict": {"enabled": "f1", "apiKey": "f2"}},
                      "f1": {"type": "boolean"},
                      "f2": {"type": "string", "meta": {"role": "secret"}}
                    }
                  },
                  "value": {"enabled": true, "apiKey": "NEVER-SHOW-ME"},
                  "secrets": [{"path": ["apiKey"], "configured": true, "credentialRef": "KEY", "writable": true}]
                }
                """.trimIndent(),
            ),
        )!!
        var state by mutableStateOf(
            PluginSettingsState(
                capabilities = PluginHostCapabilities(
                    canListBundles = true,
                    canListPlugins = true,
                    canToggleBundles = true,
                    canTogglePlugins = true,
                    canConfigure = true,
                ),
                bundles = listOf(
                    PluginBundle(name = "bundle-a", installed = true, version = "1.0.0", enabled = true),
                    PluginBundle(name = "bundle-b", installed = true, version = "2.0.0", enabled = false),
                ),
                plugins = listOf(
                    PluginEntry(entryId = "search", moduleName = "search", enabled = true),
                ),
                configSummaries = mapOf(
                    "search" to PluginConfigEntrySummary(entryId = "search", configurable = true),
                ),
            ),
        )

        rule.setContent {
            DshTheme(darkTheme = false) {
                PluginSettingsContent(
                    state = state,
                    strings = en,
                    onBack = { state = state.copy(page = PluginScreenPage.List) },
                    onRefresh = {},
                    onConnectors = { connectors++ },
                    onQueryChange = { q -> state = state.copy(query = q) },
                    onOpenDetail = { name -> state = state.copy(page = PluginScreenPage.Detail(name)) },
                    onOpenConfig = { id ->
                        state = state.copy(page = PluginScreenPage.Config(id), configDetail = detail)
                    },
                    onToggleBundle = { name, enb -> toggles.add(name to enb) },
                    onTogglePlugin = { id, enb -> toggles.add(id to enb) },
                    onDraftChange = { path, value -> state = state.copy(configDraft = state.configDraft + (path to value)) },
                    onDraftUnset = {},
                    onDiscardDraft = { state = state.copy(configDraft = emptyMap()) },
                    onSaveConfig = { saved += 1 },
                    onDismissNotice = {},
                )
            }
        }

        rule.onNodeWithTag("plugins-connectors").assertIsDisplayed().performClick()
        assertEquals(1, connectors)
        rule.onNodeWithTag(PluginSettingsTags.bundleRow("bundle-a")).assertIsDisplayed()
        rule.onNodeWithTag(PluginSettingsTags.bundleToggle("bundle-a")).performClick()
        assertEquals(listOf("bundle-a" to false), toggles)

        // Search narrows list.
        rule.onNodeWithTag(PluginSettingsTags.Search).performTextInput("search")
        rule.waitForIdle()
        rule.onNodeWithTag("plugins-connectors").assertDoesNotExist()
        rule.onNodeWithTag(PluginSettingsTags.pluginRow("search")).assertIsDisplayed()
        rule.onNodeWithTag(PluginSettingsTags.bundleRow("bundle-a")).assertDoesNotExist()

        // Open redacted config -> secret value never displayed!
        rule.onNodeWithTag(PluginSettingsTags.configureButton("search")).performClick()
        rule.waitForIdle()
        rule.onNodeWithTag(PluginSettingsTags.secretRow("apiKey")).assertIsDisplayed()
        rule.onNodeWithText("NEVER-SHOW-ME").assertDoesNotExist()

        // Stage non-secret edit and save.
        state = state.copy(configDraft = mapOf(listOf("enabled") to JsonPrimitive(false)))
        rule.waitForIdle()
        rule.onNodeWithTag(PluginSettingsTags.Save).performClick()
        assertEquals(1, saved)
    }
}

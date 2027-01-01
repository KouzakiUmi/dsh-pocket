package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsRow
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.FlutterSharedPrefsStore
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentBackendInfo
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshMuxLink
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshMuxOptions
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRpcResult
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.time.Duration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** The public screen over a carrier: what is shown and which operations reach the Host. */
class AgentSettingsTest {
    @get:Rule
    val rule = createComposeRule()

    private val host = FakeAgentCarrier()
    private val strings = L10n.of(L10nLocale.Zh)

    private fun show() {
        rule.setContent {
            DshTheme(darkTheme = false) { AgentSettings(host, L10n.of(L10nLocale.Zh), onBack = {}) }
        }
    }

    private fun await(tag: String) {
        rule.waitUntil(5_000) {
            runCatching { rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag(tag)) }.isSuccess
        }
    }

    private fun count(tag: String): Int = rule.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().size

    private fun awaitRow(tag: String, label: String) {
        await(tag)
        // A status-only row keeps its text as a child. Clickable rows merge it into the row itself.
        val exact = hasText(label)
        val row = hasTestTag(tag) and (exact or hasAnyDescendant(exact))
        rule.waitUntil(5_000) { rule.onAllNodes(row).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun showPi() {
        host.backend = "acp:pi"
        rule.setContent {
            DshTheme(darkTheme = false) { AgentSettings(host, strings, onBack = {}, initialBackend = host.backend) }
        }
        awaitRow(AgentSettingsTags.PiTransport, strings.agentBackendPiTransportAcp)
    }

    @Test
    fun oldPiHostShowsReadOnlyAcp() {
        showPi()
        rule.onNodeWithTag(AgentSettingsTags.PiTransport).assertIsNotEnabled()
        assertTrue(host.ops("settings").none { "piTransport" in it })
    }

    @Test
    fun piTransportDisablesWhileSavingAndShowsConfirmedRpc() {
        host.piTransport = "acp"
        val gate = CompletableDeferred<Unit>()
        host.transportGate = gate
        showPi()
        val row = rule.onNodeWithTag(AgentSettingsTags.PiTransport)
        rule.waitUntil(5_000) { runCatching { row.assertIsEnabled() }.isSuccess }
        row.performClick()
        rule.onNodeWithTag(AgentSettingsTags.piTransportChoice("acp")).assertIsSelected()
        rule.onNodeWithTag(AgentSettingsTags.piTransportChoice("rpc")).performClick()
        try {
            rule.waitUntil(5_000) { host.ops("settings").any { "piTransport" in it } }
            row.assertIsNotEnabled()
        } finally {
            gate.complete(Unit)
        }
        awaitRow(AgentSettingsTags.PiTransport, strings.agentBackendPiTransportRpc)
        row.assertIsEnabled()
        assertEquals(1, host.ops("settings").count { "piTransport" in it })
    }

    @Test
    fun agyWithoutCredentialsKeepsLoginHintAndSkipsHostSettings() {
        host.backend = "acp:agy"
        host.missing = true
        rule.setContent {
            DshTheme(darkTheme = false) { AgentSettings(host, strings, onBack = {}, initialBackend = host.backend) }
        }
        awaitRow("agent-pair-default", strings.agentSignInMissing)
        rule.onNodeWithTag("agent-pair-default").assertIsNotEnabled()
        rule.onNodeWithTag("agy-orchestrator-planner").assertDoesNotExist()
        assertTrue(host.ops("agy-models").isEmpty() && host.ops("agy-settings").isEmpty())
    }

    @Test
    fun agyChannelOffersCatalogPairWithoutOAuthAndClearsEffort() {
        host.backend = "acp:agy"
        host.missing = true
        host.assigned = true
        host.official = "missing"
        val prefs = FlutterSharedPrefsStore(InstrumentationRegistry.getInstrumentation().targetContext, "test_agy_route")
        val key = "agent_defaults.ssh.fixture.acp:agy"
        val availability = AgentAvailability(prefs, "ssh", "fixture")
        assertTrue(prefs.putString(key, """{"modelChannelDefaults":{"work":{"effort":"high",
            "models":[{"id":"learned","label":"ACP model"}]}}}"""))
        try {
            rule.setContent {
                DshTheme(darkTheme = false) {
                    AgentSettings(host, strings, onBack = {}, availability = availability,
                        initialBackend = host.backend, onChannels = {})
                }
            }
            awaitRow("agy-orchestrator-planner", "Gemini Neon (High)")
            await("agent-pair-default")
            val pair = rule.onNodeWithTag("agent-pair-default")
            rule.waitUntil(5_000) { runCatching { pair.assertIsEnabled() }.isSuccess }
            pair.performClick()
            rule.onNodeWithText("Orchestrator").performClick()
            awaitRow("agent-pair-default", "Orchestrator")
            awaitRow("agent-default-model", "Orchestrator")
            rule.onNodeWithTag("agent-default-effort").assertDoesNotExist()
            assertTrue(prefs.string(key).orEmpty().contains("gemini-pro-orchestrator"))
        } finally {
            prefs.remove(key)
        }
    }

    @Test
    fun agyCustomExecutorRemainsSelectedAndCanBeReplaced() {
        host.backend = "acp:agy"
        host.executor = "Local executor"
        rule.setContent {
            DshTheme(darkTheme = false) { AgentSettings(host, strings, onBack = {}, initialBackend = host.backend) }
        }
        awaitRow("agy-orchestrator-executor", "Local executor")
        val row = rule.onNodeWithTag("agy-orchestrator-executor")
        rule.waitUntil(5_000) { runCatching { row.assertIsEnabled() }.isSuccess }
        row.performClick()
        rule.onNode(hasText("Local executor") and isSelected()).assertExists()
        rule.onNodeWithText("Gemini Helium (Low)").performClick()
        awaitRow("agy-orchestrator-executor", "Gemini Helium (Low)")
        assertEquals("gemini-helium-low", host.executor)
        assertEquals("Gemini Neon (High)", host.planner)
    }

    @Test
    fun agyRolePickerMapsTheCliLabelAndConfirmsOnlyTheSelectedRole() {
        host.backend = "acp:agy"
        rule.setContent {
            DshTheme(darkTheme = false) { AgentSettings(host, strings, onBack = {}, initialBackend = host.backend) }
        }
        awaitRow("agy-orchestrator-planner", "Gemini Neon (High)")
        rule.waitUntil(5_000) { runCatching { rule.onNodeWithTag("agy-orchestrator-planner").assertIsEnabled() }.isSuccess }
        rule.onNodeWithTag("agy-orchestrator-planner").performClick()
        rule.onNodeWithText("Gemini Helium (Low)").assertDoesNotExist()
        rule.onNodeWithText("Gemini Neon (Low)").performClick()
        awaitRow("agy-orchestrator-planner", "Gemini Neon (Low)")
        val writes = host.ops("agy-settings").filter { "planner" in it }
        assertEquals("gemini-4-neon-low", writes.single()["planner"]?.jsonPrimitive?.content)
        assertTrue("executor" !in writes.single() && "useG1Credits" !in writes.single())
        assertTrue(host.ops("submit").isEmpty())
    }

    @Test
    fun devinShowsTerminalGuidanceWithoutSendingFusionAsChatInput() {
        host.backend = "acp:devin"
        rule.setContent {
            DshTheme(darkTheme = false) { AgentSettings(host, strings, onBack = {}, initialBackend = host.backend) }
        }
        awaitRow("agent-pair-cli", "CLI · /fusion")
        assertTrue(host.ops("agy-settings").isEmpty())
        assertTrue(host.ops("submit").isEmpty() && host.ops("open").isEmpty())
    }

    @Test
    fun allChannelsOpensTheManagerAndBackendShowsOnlyItsVerifiedAssignmentAfterReturn() {
        var manager by mutableStateOf(false)
        var backend by mutableStateOf<String?>(null)
        var providers = 0
        rule.setContent {
            DshTheme(darkTheme = false) {
                if (manager) ChannelSettings(host, strings, backend, { manager = false })
                else AgentSettings(host, strings, onBack = {},
                    onAllChannels = { backend = null; manager = true },
                    onProviders = { providers++ },
                    onChannels = { backend = it; manager = true })
            }
        }
        awaitRow("agents-channels", "Work、Home")
        await("agents-dsh")
        rule.onNodeWithTag("agents-dsh").performClick()
        rule.runOnIdle { assertEquals(1, providers) }
        await("agents-channels")
        rule.onNodeWithTag("agents-channels").performClick()
        await("channel-edit-work")
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Claude fixture"))
        rule.onNodeWithText("Claude fixture").performClick()
        rule.onNodeWithText(strings.commonConfirm).performClick()
        rule.waitUntil(5_000) { host.assigned && host.ops("channels").size >= 4 }
        val change = host.ops("channel-use").single()
        assertEquals("work", change.getValue("channelId").jsonPrimitive.content)
        assertEquals("claude", change.getValue("backend").jsonPrimitive.content)
        assertEquals("true", change.getValue("on").jsonPrimitive.content)
        rule.onNodeWithContentDescription(strings.commonBack).performClick()
        awaitRow("agents-channels", "Work、Home")
        awaitRow(AgentSettingsTags.backend("claude"), strings.modelChannelsRunsOn("Work"))
        rule.onNodeWithTag(AgentSettingsTags.backend("claude")).performClick()
        awaitRow("agent-settings-status", strings.modelChannelsRunsOn("Work"))
        awaitRow("agent-settings-channels", "Work · " + strings.channelTransportGateway)
        rule.onNodeWithTag("agent-settings-channels").performClick()
        await("channel-all")
        rule.runOnIdle { assertEquals("claude", backend) }
        host.assigned = false
        rule.onNodeWithContentDescription(strings.commonBack).performClick()
        awaitRow("agent-settings-channels", strings.channelOfficial)
        assertEquals(1, host.ops("channel-use").size)
    }

    @Test fun returningToOfficialDropsTheOldApiKeyFromTheHeaderAndUseAction() {
        var manager by mutableStateOf(false)
        var used = false
        host.assigned = true
        host.official = "missing"
        rule.setContent {
            DshTheme(darkTheme = false) {
                if (manager) ChannelSettings(host, strings, "claude", { manager = false })
                else AgentSettings(host, strings, onBack = {}, initialBackend = "claude",
                    onChannels = { manager = true }, onUse = { used = true },
                    authentication = { request ->
                        if (request.onChoose != null && request.backend.signInMissing) {
                            DshSettingsRow("Sign in", Modifier.testTag("test-choice-login"))
                        }
                    })
            }
        }
        awaitRow("agent-settings-status", strings.modelChannelsRunsOn("Work"))
        await("agent-settings-channels")
        rule.onNodeWithTag("agent-settings-channels").performClick()
        await("channel-all")
        val reads = host.ops("channels").size
        val probes = host.ops("list").size
        host.assigned = false
        rule.onNodeWithContentDescription(strings.commonBack).performClick()
        awaitRow("agent-settings-status", strings.agentBackendNeedsLogin)
        awaitRow("agent-settings-sign-in", strings.agentSignInMissing)
        await("agent-settings-use")
        rule.onNodeWithTag("agent-settings-use").performClick()
        rule.waitUntil(5_000) { count("test-choice-login") == 1 }
        assertEquals(reads + 1, host.ops("channels").size)
        assertEquals(probes, host.ops("list").size)
        assertTrue(!used && host.ops("open").isEmpty() && host.ops("auth").isEmpty())
    }

    @Test
    fun assignedChannelRetainsAccountManagementWithoutPromptingForSignIn() {
        host.assigned = true
        rule.setContent {
            DshTheme(darkTheme = false) {
                AgentSettings(host, strings, onBack = {}, initialBackend = "claude", onChannels = {},
                    authentication = { request ->
                        DshSettingsRow("Account", Modifier.testTag("test-account"), onClick = request.back)
                    })
            }
        }
        awaitRow("agent-settings-account", strings.agentControlAccount)
        rule.onNodeWithTag("agent-settings-sign-in").assertDoesNotExist()
        rule.onNodeWithTag("agent-settings-account").performClick()
        rule.waitUntil(5_000) { count("test-account") == 1 }
        rule.onNodeWithTag("test-account").performClick()
        awaitRow("agent-settings-channels", "Work · " + strings.channelTransportGateway)
        assertTrue(host.ops("auth").isEmpty())
        assertTrue(host.ops("channel-use").isEmpty())
    }

    @Test
    fun returningFromChannelsRestoresOnlyTheLoginPageOnTheSameHost() {
        var manager by mutableStateOf(false)
        rule.setContent {
            DshTheme(darkTheme = false) {
                if (manager) ChannelSettings(host, strings, "claude", { manager = false })
                else AgentSettings(host, strings, onBack = {}, initialBackend = "claude",
                    authentication = { request ->
                        val label = rememberAgentChannelLabel(request.channel, request.backend.id, strings)
                        Column {
                            DshSettingsRow("Login", Modifier.testTag("test-login-route"), subtitle = label,
                                onClick = { if (request.current()) manager = true })
                            DshSettingsRow("Leave", Modifier.testTag("test-login-back"), onClick = request.back)
                        }
                    }, onChannels = {})
            }
        }
        await("agent-settings-sign-in")
        rule.onNodeWithTag("agent-settings-sign-in").performClick()
        rule.waitUntil(5_000) { rule.onAllNodesWithText(strings.channelOfficial).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("test-login-route").performClick()
        await("channel-all")
        val managerReads = host.ops("channels").size
        host.assigned = true
        rule.onNodeWithContentDescription(strings.commonBack).performClick()
        rule.waitUntil(5_000) {
            rule.onAllNodes(hasTestTag("test-login-route") and hasText("Work · " + strings.channelTransportGateway))
                .fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals(managerReads + 1, host.ops("channels").size)
        rule.onNodeWithTag("test-login-back").performClick()
        awaitRow("agent-settings-channels", "Work · " + strings.channelTransportGateway)
        assertTrue(host.ops("channel-use").isEmpty())
    }

    @Test
    fun returningToDetailShowsTheAssignedModelsWithoutChangingEitherPreference() {
        val prefs = FlutterSharedPrefsStore(InstrumentationRegistry.getInstrumentation().targetContext, "test_channel_routes")
        val key = "agent_defaults.ssh.fixture.claude"
        val saved = """{"model":"official","busySend":"queue","models":[{"id":"official","label":"Official pick"}],
            "modelChannelDefaults":{"work":{"model":"work-model","models":[{"id":"work-model","label":"Work pick"}]}}}"""
        val availability = AgentAvailability(prefs, "ssh", "fixture")
        var manager by mutableStateOf(false)
        assertTrue(prefs.putString(key, saved))
        try {
            rule.setContent {
                DshTheme(darkTheme = false) {
                    if (manager) ChannelSettings(host, strings, "claude", { manager = false })
                    else AgentSettings(host, strings, onBack = {}, availability = availability, initialBackend = "claude",
                        onChannels = { manager = true })
                }
            }
            awaitRow("agent-default-model", "Official pick")
            for (assigned in listOf(true, false)) {
                await("agent-settings-channels")
                rule.onNodeWithTag("agent-settings-channels").performClick()
                await("channel-all")
                host.assigned = assigned
                rule.onNodeWithContentDescription(strings.commonBack).performClick()
                awaitRow("agent-default-model", if (assigned) "Work pick" else "Official pick")
                awaitRow("agent-default-busy-send", strings.engineGeneralQueueSend)
            }
            assertEquals(saved, prefs.string(key))
            assertTrue(host.ops("channel-use").isEmpty() && host.ops("open").isEmpty())
        } finally {
            prefs.remove(key)
        }
    }

    @Test
    fun slowChannelReturnKeepsLastChoicesVisibleAndRetriesOnlyTheDirectory() {
        val prefs = FlutterSharedPrefsStore(InstrumentationRegistry.getInstrumentation().targetContext, "test_channel_pending")
        val key = "agent_defaults.ssh.fixture.claude"
        val saved = """{"model":"official","busySend":"queue","models":[{"id":"official","label":"Official pick"}],
            "modelChannelDefaults":{"work":{"model":"work-model","models":[{"id":"work-model","label":"Work pick"}]}}}"""
        val availability = AgentAvailability(prefs, "ssh", "fixture")
        val gate = CompletableDeferred<Unit>()
        var manager by mutableStateOf(false)
        host.assigned = true
        assertTrue(prefs.putString(key, saved))
        try {
            rule.setContent {
                DshTheme(darkTheme = false) {
                    if (manager) ChannelSettings(host, strings, "claude", { manager = false })
                    else AgentSettings(host, strings, onBack = {}, availability = availability, initialBackend = "claude",
                        authentication = {}, onUse = {}, onChannels = { manager = true })
                }
            }
            awaitRow("agent-default-model", "Work pick")
            await("agent-settings-channels")
            rule.onNodeWithTag("agent-settings-channels").performClick()
            await("channel-all")
            val reads = host.ops("channels").size
            val probes = host.ops("list").size
            host.assigned = false
            host.channelGate = gate
            host.channelsError = "failed"
            rule.onNodeWithContentDescription(strings.commonBack).performClick()
            rule.waitUntil(5_000) { host.ops("channels").size > reads }
            awaitRow("agent-default-model", "Work pick")
            rule.onNodeWithTag("agent-default-model").assertIsNotEnabled()
            await("agent-settings-account")
            rule.onNodeWithTag("agent-settings-account").assertIsEnabled()
            await("agent-settings-use")
            rule.onNodeWithTag("agent-settings-use").assertIsEnabled()
            gate.complete(Unit)
            await("agent-settings-channels-retry")
            awaitRow("agent-default-model", "Work pick")
            rule.onNodeWithTag("agent-default-model").assertIsNotEnabled()
            awaitRow("agent-default-busy-send", strings.engineGeneralQueueSend)
            rule.onNodeWithTag("agent-default-busy-send").assertIsEnabled()
            assertEquals(reads + 1, host.ops("channels").size)
            host.channelsError = null
            await("agent-settings-channels-retry")
            rule.onNodeWithTag("agent-settings-channels-retry").performClick()
            awaitRow("agent-default-model", "Official pick")
            rule.onNodeWithTag("agent-default-model").assertIsEnabled()
            assertEquals(reads + 2, host.ops("channels").size)
            assertEquals(probes, host.ops("list").size)
            assertEquals(saved, prefs.string(key))
            assertTrue(host.ops("channel-use").isEmpty() && host.ops("open").isEmpty())
        } finally {
            gate.complete(Unit)
            prefs.remove(key)
        }
    }

    @Test
    fun unsupportedAndFailedDirectoriesAreDistinctAndOnlyUnsupportedOffersBackendKeys() {
        host.channelsError = "unknown-op"
        rule.setContent {
            DshTheme(darkTheme = false) {
                AgentSettings(host, strings, onBack = {}, onAllChannels = {}, onChannels = {}, authentication = {})
            }
        }
        awaitRow("agents-channels", strings.modelChannelsUnsupported)
        rule.onNodeWithTag("agents-dsh").assertDoesNotExist()
        host.channelsError = "failed"
        rule.onNodeWithTag(AgentSettingsTags.Refresh).performClick()
        awaitRow("agents-channels", strings.modelChannelsLoadFailed)
        rule.onNodeWithText("private reply").assertDoesNotExist()
        await(AgentSettingsTags.backend("claude"))
        rule.onNodeWithTag(AgentSettingsTags.backend("claude")).performClick()
        awaitRow("agent-settings-channels", strings.modelChannelsLoadFailed)
        rule.onNodeWithTag("agent-settings-keys").assertDoesNotExist()
        host.channelsError = "unknown-op"
        await("agent-settings-detect")
        rule.onNodeWithTag("agent-settings-detect").performClick()
        await("agent-settings-keys")
        rule.onNodeWithTag("agent-settings-channels").assertDoesNotExist()
    }

    @Test
    fun settingsSeparatesMissingAgentsFromAvailableAgentsAndCustomEntry() {
        val missing = AgentBackendInfo("acp:pi", "Pi", true, false, installVersion = "2")
        val ready = AgentBackendInfo("acp:ready", "Ready", true, true)
        var customOpened = false
        rule.setContent {
            DshTheme(darkTheme = false) {
                AgentSettingsScreen(
                    AgentSettingsState(phase = AgentSettingsPhase.Ready, backends = listOf(missing, ready)),
                    strings,
                    AgentSettingsActions(
                        onBack = {}, onReload = {}, onRefresh = {}, onEnabled = { _, _ -> },
                        onRequestEnd = {}, onConfirmEnd = {}, onCancelEnd = {}, onIdleMinutes = {},
                        onMaxLive = {}, onCodexLaunch = { _, _ -> }, onDismissNotice = {},
                        onCustom = { customOpened = true },
                    ),
                )
            }
        }
        val inMissing = hasAnyAncestor(hasTestTag("agent-settings-missing"))
        await(AgentSettingsTags.backend(ready.id))
        rule.onNodeWithTag(AgentSettingsTags.backend(ready.id)).assert(!inMissing)
        await("agent-settings-missing")
        val missingRow = hasTestTag(AgentSettingsTags.backend(missing.id))
        rule.onNode(missingRow).assert(inMissing)
        // The row status uses the same text as the section heading.
        rule.onNode(inMissing and hasText(strings.agentBackendNotInstalled) and
            !missingRow and !hasAnyAncestor(missingRow)).assertExists()
        await("agent-settings-custom")
        rule.onNodeWithTag("agent-settings-custom").assert(!inMissing).performClick()
        rule.runOnIdle { assertTrue(customOpened) }
    }

    @Test
    fun pickerExpandsMissingSelectionAndRoutesItToSettings() {
        val missing = AgentBackendInfo("acp:agy", "AGY", true, false)
        val pending = AgentBackendInfo("acp:pending", "Pending", true, false, unchecked = true)
        var selected by mutableStateOf(pending.id)
        val settings = mutableListOf<String>()
        rule.setContent {
            DshTheme(darkTheme = false) {
                AgentEnginePickerRows(strings, listOf(missing, pending), emptySet(), selected,
                    hasNativeDsh = true, onPick = { error("Unexpected pick") }, onSettings = { settings += it.id },
                    onManage = {}, modifier = Modifier.verticalScroll(rememberScrollState()))
            }
        }
        val row = rule.onNodeWithTag("switcher-agent-acp:agy")
        row.assertDoesNotExist()
        rule.onNodeWithTag("switcher-agent-acp:pending").assertIsSelected().assert(hasText(strings.agentNotChecked))
        rule.runOnIdle { selected = missing.id }
        rule.onNodeWithTag("switcher-more").assert(hasText(strings.agentBackendNotInstalled))
        row.assertIsSelected().assert(hasText(strings.agentBackendNotInstalled)).performScrollTo().performClick()
        rule.runOnIdle { assertEquals(listOf(missing.id), settings) }
    }

    @Test
    fun selectedMissingAgentStaysDisabledOnFailureAndWhileInstallingThenBecomesSelectable() {
        val item = AgentBackendInfo("acp:pi", "Pi", true, false)
        var failed by mutableStateOf(true)
        var installed by mutableStateOf(false)
        val picks = mutableListOf<String?>()
        rule.setContent {
            DshTheme(darkTheme = false) {
                AgentEnginePickerRows(strings, listOf(item.copy(installed = installed)), emptySet(), item.id,
                    hasNativeDsh = true, onPick = { picks += it?.id }, onSettings = { error("Unexpected settings") },
                    onManage = {}, failed = failed, onRetry = { failed = false },
                    installing = if (failed || installed) emptyMap() else mapOf(item.id to "2/3"),
                    modifier = Modifier.verticalScroll(rememberScrollState()))
            }
        }
        val group = rule.onNodeWithTag("switcher-more")
        val row = rule.onNodeWithTag("switcher-agent-acp:pi")
        group.assertIsNotEnabled()
        row.assertIsSelected().assertIsNotEnabled()
        rule.onNodeWithTag("switcher-retry").performScrollTo().performClick()
        group.assertIsEnabled()
        row.assertIsNotEnabled().assert(hasText(strings.agentBackendInstalling)).assert(hasText("2/3"))
        rule.runOnIdle { installed = true }
        group.assertDoesNotExist()
        row.assertIsSelected().assertIsEnabled().performScrollTo().performClick()
        rule.runOnIdle { assertEquals(listOf(item.id), picks) }
    }

    @Test
    fun livePickerRoutesSignInAndDetailsSeparatelyAndRetiresCollapsedRows() {
        val login = AgentBackendInfo("claude", "Claude", false, true, auth = "missing")
        val timeout = AgentBackendInfo("acp:qwen", "Qwen", true, false, hint = "detection timed out", installVersion = "1")
        val other = AgentBackendInfo("acp:other", "Other", true, false, installVersion = "1")
        val hidden = AgentBackendInfo("codex", "Codex", false, true)
        val choices = mutableListOf<String?>()
        val settings = mutableListOf<String>()
        var managed = 0
        rule.setContent {
            DshTheme(darkTheme = false) {
                AgentEnginePickerRows(strings, listOf(login, timeout, other, hidden), setOf(hidden.id), login.id,
                    hasNativeDsh = true, onPick = { choices += it?.id }, onSettings = { settings += it.id },
                    onManage = { managed++ }, modifier = Modifier.verticalScroll(rememberScrollState()))
            }
        }
        fun row(tag: String) = rule.onNodeWithTag("switcher-" + tag)
        row("agent-codex").assertDoesNotExist()
        row("agent-acp:other").assertDoesNotExist()
        row("dsh").assertIsNotSelected().performScrollTo().performClick()
        row("agent-claude").assertIsSelected().assert(hasText(strings.agentBackendNeedsLogin))
            .performScrollTo().performClick().performSemanticsAction(SemanticsActions.OnLongClick)
        row("agent-acp:qwen").assert(hasText(strings.agentDetectionTimeout)).performScrollTo().performClick()
        row("more").assert(hasText(strings.agentBackendNotInstalled)).performScrollTo().performClick()
        val extra = row("agent-acp:other").performScrollTo().performClick()
        val stale = checkNotNull(extra.fetchSemanticsNode().config[SemanticsActions.OnClick].action)
        row("more").assert(hasText(strings.commonCollapse)).performScrollTo().performClick()
        extra.assertDoesNotExist()
        rule.runOnIdle { stale() }
        row("manage-agents").performScrollTo().performClick()
        rule.runOnIdle {
            assertEquals(listOf(null, login.id), choices)
            assertEquals(listOf(login.id, timeout.id, other.id), settings)
            assertEquals(1, managed)
        }
    }

    @Test
    fun livePickerDisablesStaleAndInstallingActionsAndShowsOnlyOneDsh() {
        val wrapper = AgentBackendInfo("acp:dsh", "DSH", true, true)
        val pending = AgentBackendInfo("codex", "Codex", false, true, unchecked = true)
        var failed by mutableStateOf(true)
        var loading by mutableStateOf(false)
        var enabled by mutableStateOf(true)
        var installing by mutableStateOf(true)
        val choices = mutableListOf<String?>()
        val settings = mutableListOf<String>()
        rule.setContent {
            DshTheme(darkTheme = false) {
                AgentEnginePickerRows(strings, listOf(wrapper, pending), emptySet(), wrapper.id, hasNativeDsh = false,
                    onPick = { choices += it?.id }, onSettings = { settings += it.id }, onManage = {},
                    failed = failed, loading = loading, enabled = enabled,
                    onRetry = { failed = false; loading = true },
                    installing = if (installing) mapOf(pending.id to "2/3") else emptyMap(),
                    modifier = Modifier.verticalScroll(rememberScrollState()))
            }
        }
        rule.onNodeWithTag("switcher-dsh").assertDoesNotExist()
        val dsh = rule.onNodeWithTag("switcher-agent-acp:dsh").assertIsNotEnabled().assertIsSelected()
        val codex = rule.onNodeWithTag("switcher-agent-codex")
        rule.onNodeWithTag("switcher-retry").assert(hasText(strings.agentBackendDetectFailed))
            .assert(!hasText(strings.commonRetry)).performScrollTo().performClick()
        rule.onNodeWithTag("switcher-detecting").assertExists()
        dsh.assertIsNotEnabled()
        rule.runOnIdle { loading = false }
        codex.assertIsNotEnabled().assert(hasText(strings.agentBackendInstalling)).assert(hasText("2/3"))
        dsh.performScrollTo().performClick()
        val old = checkNotNull(dsh.fetchSemanticsNode().config[SemanticsActions.OnClick].action)
        rule.runOnIdle { enabled = false; installing = false }
        dsh.assertIsNotEnabled()
        rule.onNodeWithTag("switcher-manage-agents").assertIsNotEnabled()
        rule.runOnIdle { old(); enabled = true }
        codex.assert(hasText(strings.agentNotChecked)).performScrollTo().performClick()
        rule.runOnIdle {
            assertEquals(listOf(wrapper.id), choices)
            assertEquals(listOf(pending.id), settings)
        }
    }

    @Test
    fun directChoiceRedetectsOnceAndDoesNotRunAgainAfterAHostOrPageChange() {
        var shown by mutableStateOf(true)
        var owner by mutableStateOf(host)
        val selected = mutableListOf<String>()
        rule.setContent {
            DshTheme(darkTheme = false) {
                if (shown) AgentSettings(owner, strings, onBack = {}, initialBackend = "claude", initialChoose = true,
                    onUse = { selected += it })
            }
        }
        await("agent-settings-use")
        rule.runOnIdle {
            assertEquals(listOf("claude"), selected)
            assertEquals("true", host.ops("list").single()["refresh"]?.jsonPrimitive?.content)
            shown = false
        }
        rule.waitForIdle()
        rule.runOnIdle { shown = true }
        rule.waitUntil(5_000) { host.ops("list").size == 2 }
        val replacement = FakeAgentCarrier()
        rule.runOnIdle { owner = replacement }
        rule.waitUntil(5_000) { replacement.ops("list").isNotEmpty() }
        await("agent-settings-use")
        rule.runOnIdle { assertEquals(listOf("claude"), selected) }
    }

    @Test
    fun directMissingLoginExitsOnBackAndLosesAccessWhenTheHostRevokesAgents() {
        host.missing = true
        var open by mutableStateOf(true)
        val selected = mutableListOf<String>()
        lateinit var login: AgentAuthentication
        rule.setContent {
            DshTheme(darkTheme = false) {
                if (open) AgentSettings(host, strings, onBack = { open = false }, initialBackend = "claude",
                    initialChoose = true, onUse = { selected += it }, authentication = { request ->
                        androidx.compose.runtime.SideEffect { login = request }
                        DshSettingsRow("Back", Modifier.testTag("leave-direct-login"), onClick = request.back)
                    })
            }
        }
        rule.waitUntil(5_000) { count("leave-direct-login") == 1 }
        val choose = rule.runOnIdle { checkNotNull(login.onChoose) }
        rule.runOnIdle {
            assertTrue(login.current())
            host.allowed = false
            assertTrue(!login.current())
            choose()
            assertTrue(selected.isEmpty())
        }
        rule.onNodeWithTag("leave-direct-login").performClick()
        rule.runOnIdle {
            host.allowed = true
            choose()
            assertTrue(!open && selected.isEmpty())
            assertEquals(1, host.ops("list").size)
        }
    }

    @Test
    fun codexLaunchValidatesBytesAndConfirmsPresetAndResetOnTheHost() {
        host.launchSettings = true
        show()
        val docs = "codex-launch-project_doc_max_bytes"
        awaitRow(docs, "跟随 CLI")
        rule.onNodeWithTag(docs).performClick()
        rule.onNodeWithTag("codex-launch-input").performTextReplacement("1048577")
        rule.onNodeWithTag("codex-launch-save").assertIsNotEnabled()
        rule.onNodeWithTag("codex-launch-preset-131072").performScrollTo().performClick()
        rule.onNodeWithTag("codex-launch-input").assertTextContains("131072")
        rule.onNodeWithTag("codex-launch-save").performScrollTo().performClick()
        awaitRow(docs, "128 KiB")
        rule.onNodeWithTag(docs).performClick()
        rule.onNodeWithTag("codex-launch-reset").performScrollTo().performClick()
        awaitRow(docs, "跟随 CLI")
        val writes = host.ops("settings").mapNotNull { it["codexLaunch"]?.jsonObject }
        assertEquals(listOf("131072", "null"), writes.map { it.getValue("project_doc_max_bytes").toString() })
        assertTrue(writes.none { "tool_output_token_limit" in it })
        assertTrue(host.ops("open").isEmpty() && host.ops("submit").isEmpty())
    }

    @Test
    fun missingInstallationDoesNotAutoChooseAfterManualInstallAndRefresh() {
        host.installed = false
        val selected = mutableListOf<String>()
        rule.setContent {
            DshTheme(darkTheme = false) {
                AgentSettings(host, strings, onBack = {}, initialBackend = "claude", initialChoose = true,
                    onUse = { selected += it })
            }
        }
        await("agent-settings-install")
        rule.onNodeWithTag("agent-settings-install").performClick()
        await("agent-settings-use")
        rule.runOnIdle { assertTrue(selected.isEmpty()) }
    }

    @Test
    fun onlyUseCanChooseAndALateResultCannotChooseForAnotherLoginOrHost() {
        host.missing = true
        var current = true
        val selected = mutableListOf<String>()
        lateinit var active: AgentAuthentication
        rule.setContent {
            DshTheme(darkTheme = false) {
                AgentSettings(host, strings, onBack = {}, initialBackend = "claude", current = { current },
                    onUse = { selected += it }, authentication = { request ->
                        androidx.compose.runtime.SideEffect { active = request }
                        DshSettingsRow("Login", Modifier.testTag("test-auth"), onClick = request.back)
                    })
            }
        }
        fun enter(tag: String): AgentAuthentication {
            await(tag)
            rule.waitUntil(5_000) { runCatching { rule.onNodeWithTag(tag).assertIsEnabled() }.isSuccess }
            rule.onNodeWithTag(tag).performClick()
            rule.waitUntil(5_000) { count("test-auth") == 1 }
            return rule.runOnIdle { active }
        }
        val login = enter("agent-settings-sign-in")
        assertTrue(!login.keys && login.onChoose == null)
        rule.runOnIdle { login.back() }
        val keys = enter("agent-settings-keys")
        assertTrue(keys.keys && keys.onChoose == null)
        rule.runOnIdle { keys.back() }
        val previous = enter("agent-settings-use")
        val retired = checkNotNull(previous.onChoose)
        rule.runOnIdle { previous.back() }
        val live = enter("agent-settings-use")
        val use = checkNotNull(live.onChoose)
        rule.runOnIdle {
            retired()
            previous.back()
            assertTrue(live.current() && !previous.current())
            current = false
            use()
            assertTrue(selected.isEmpty())
            current = true
            use()
            use()
            assertTrue(!live.current())
            assertEquals(listOf("claude"), selected)
        }
    }

    @Test
    fun useRechecksTheSameAgentAfterItsChannelsPageLeavesComposition() {
        host.missing = true
        var manager by mutableStateOf(false)
        val selected = mutableListOf<String>()
        rule.setContent {
            DshTheme(darkTheme = false) {
                if (manager) DshSettingsRow("Done", Modifier.testTag("close-channels"), onClick = { manager = false })
                else AgentSettings(host, strings, onBack = {}, initialBackend = "claude", onUse = { selected += it },
                    onChannels = { id -> assertEquals("claude", id); manager = true },
                    authentication = { request ->
                        DshSettingsRow("Channels", Modifier.testTag("login-channels"), onClick = request.onChannels)
                    })
            }
        }
        await("agent-settings-use")
        rule.onNodeWithTag("agent-settings-use").performClick()
        fun returnFromChannels(assigned: Boolean) {
            rule.waitUntil(5_000) { count("login-channels") == 1 }
            rule.onNodeWithTag("login-channels").performClick()
            rule.onNodeWithTag("close-channels").assertIsDisplayed()
            val before = host.ops("channels").size
            host.assigned = assigned
            rule.onNodeWithTag("close-channels").performClick()
            rule.waitUntil(5_000) { host.ops("channels").size > before }
        }
        returnFromChannels(false)
        rule.runOnIdle { assertTrue(selected.isEmpty()) }
        returnFromChannels(true)
        await("agent-settings-use")
        rule.runOnIdle { assertEquals(listOf("claude"), selected) }
    }

    @Test
    fun signedInAgyOffersManagementOnlyAfterDetectionAndAnExplicitConfirmation() {
        host.backend = "acp:agy"
        show()
        fun tap(tag: String) {
            await(tag)
            rule.waitUntil(5_000) { runCatching { rule.onNodeWithTag(tag).assertIsEnabled() }.isSuccess }
            rule.onNodeWithTag(tag).performClick()
        }
        tap(AgentSettingsTags.backend(host.backend))
        await("agent-settings-detect")
        rule.waitUntil(5_000) { host.ops("agy-models").isNotEmpty() }
        rule.onNodeWithText("1.6.5 · ${strings.agentSignInAccount}").assertExists()
        rule.onNodeWithText(strings.agentUninstallUnmanaged).assertDoesNotExist()
        rule.onNodeWithTag("agent-settings-uninstall").assertDoesNotExist()
        rule.onNodeWithTag("agent-settings-verify-install").assertDoesNotExist()

        host.canVerifyInstall = true
        val initialModels = host.ops("agy-models").size
        tap("agent-settings-detect")
        awaitRow("agent-settings-verify-install", strings.agentVerifyInstallTitle)
        rule.waitUntil(5_000) { host.ops("agy-models").size > initialModels }
        tap("agent-settings-verify-install")
        rule.onNodeWithText(strings.agentVerifyInstallBody).assertExists()
        rule.onNodeWithTag("agent-verify-install-cancel").performClick()
        assertTrue(host.ops("verify-install").isEmpty())
        tap("agent-settings-verify-install")
        val lists = host.ops("list").size
        val models = host.ops("agy-models").size
        val settings = host.ops("agy-settings").size
        rule.onNodeWithTag("agent-verify-install-confirm").performClick()
        await("agent-maintenance-result")
        rule.onNodeWithText(strings.agentVerifyInstallDone).assertExists()
        await("agent-settings-uninstall")
        rule.onNodeWithTag("agent-settings-verify-install").assertDoesNotExist()
        assertEquals(buildJsonObject {
            put("op", "verify-install")
            put("backend", "acp:agy")
            put("confirm", true)
        }, host.ops("verify-install").single())
        assertEquals(lists + 1, host.ops("list").size)
        assertEquals(buildJsonObject {
            put("op", "list")
            put("lang", "zh")
            put("refresh", false)
            putJsonArray("only") { }
        }, host.ops("list").last())
        assertEquals(models, host.ops("agy-models").size)
        assertEquals(settings, host.ops("agy-settings").size)
        assertTrue(host.ops("uninstall").isEmpty() && host.ops("install").isEmpty() && host.ops("login").isEmpty())
        tap("agent-settings-detect")
        rule.waitUntil(5_000) { count("agent-maintenance-result") == 0 && host.ops("agy-models").size > models }
        assertEquals("true", host.ops("list").last()["refresh"]?.jsonPrimitive?.content)
        assertEquals(1, host.ops("verify-install").size)
    }

    @Test
    fun backendRowOffersLoginAndRequiresExplicitRemovalThenRedetects() {
        host.managed = true
        val opened = mutableListOf<String>()
        rule.setContent {
            DshTheme(darkTheme = false) {
                AgentSettings(host, L10n.of(L10nLocale.Zh), onBack = {},
                    authentication = { request ->
                        androidx.compose.runtime.LaunchedEffect(request.backend.id) {
                            if (request.current()) opened += request.backend.id
                            request.back()
                        }
                    })
            }
        }
        fun tap(tag: String) {
            await(tag)
            rule.onNodeWithTag(tag).performClick()
        }
        tap(AgentSettingsTags.backend("claude"))
        tap("agent-settings-sign-in")
        rule.waitUntil(5_000) { host.ops("list").size == 2 }
        rule.runOnIdle { assertEquals(listOf("claude"), opened) }
        tap("agent-settings-uninstall")
        rule.onNodeWithTag("agent-uninstall-cancel").performClick()
        assertTrue(host.ops("uninstall").isEmpty())
        tap("agent-settings-uninstall")
        rule.onNodeWithTag("agent-uninstall-confirm").performClick()
        rule.waitUntil(5_000) { host.ops("list").size == 3 }
        val args = host.ops("uninstall").single()
        assertEquals("claude", args["backend"]?.jsonPrimitive?.content)
        assertEquals("true", args["confirm"]?.jsonPrimitive?.content)
        assertEquals("true", host.ops("list").last()["refresh"]?.jsonPrimitive?.content)
    }

    @Test
    fun liveSessionOpensWithoutEndingAndInstallTargetsOnlyTheChosenBackend() {
        host.installed = false
        val opened = mutableListOf<String>()
        rule.setContent {
            DshTheme(darkTheme = false) {
                AgentSettings(host, L10n.of(L10nLocale.Zh), onBack = {}, onLive = { opened += it.key })
            }
        }
        await("agent-settings-live-claude/1")
        rule.onNodeWithTag("agent-settings-live-claude/1").performClick()
        rule.runOnIdle { assertEquals(listOf("claude/1"), opened) }
        assertTrue(host.ops("close").isEmpty())
        await(AgentSettingsTags.backend("claude"))
        rule.onNodeWithTag(AgentSettingsTags.backend("claude")).performClick()
        await("agent-settings-install")
        rule.onNodeWithTag("agent-settings-install").performClick()
        rule.waitUntil(5_000) { host.ops("list").size == 2 }
        assertEquals("claude", host.ops("install").single()["backend"]?.jsonPrimitive?.content)
        await("agent-maintenance-result")
    }

    @Test
    fun endingAWorkingSessionAsksFirst() {
        show()
        await(AgentSettingsTags.end("claude/1"))
        rule.onNodeWithTag(AgentSettingsTags.end("claude/1")).performClick()
        rule.waitUntil(5_000) { count(AgentSettingsTags.EndConfirm) == 1 }
        assertTrue(host.ops("close").isEmpty())

        rule.onNodeWithTag(AgentSettingsTags.EndConfirm).performClick()
        rule.waitUntil(5_000) { host.ops("close").size == 1 }
        assertEquals("claude/1", host.ops("close").single().getValue("key").jsonPrimitive.content)
    }

    @Test
    fun pickedSessionLimitReachesTheHost() {
        show()
        await(AgentSettingsTags.MaxLive)
        rule.onNodeWithTag(AgentSettingsTags.MaxLive).performClick()
        rule.onNodeWithTag(AgentSettingsTags.choice(3)).performClick()
        rule.waitUntil(5_000) { host.ops("settings").any { "maxLive" in it } }
        assertEquals(3, host.maxLive)
    }

    @Test
    fun hostWithoutAgentsSaysSo() {
        host.allowed = false
        show()
        rule.waitUntil(5_000) { count(AgentSettingsTags.Unsupported) == 1 }
    }
}

private class FakeAgentCarrier : DshCarrier {
    override val kind = "fake"
    @Volatile var backend = "claude"
    @Volatile var piTransport: String? = null
    @Volatile var transportGate: CompletableDeferred<Unit>? = null
    @Volatile var planner = "Gemini Neon (High)"
    @Volatile var executor = ""
    var allowed = true
    @Volatile var managed = false
    @Volatile var canVerifyInstall = false
    var missing = false
    @Volatile var installed = true
    @Volatile var maxLive = 2
    @Volatile var launchSettings = false
    @Volatile private var docsBudget: Int? = null
    @Volatile var assigned = false
    @Volatile var official: String? = null
    @Volatile var channelsError: String? = null
    @Volatile var channelGate: CompletableDeferred<Unit>? = null
    private val requests = CopyOnWriteArrayList<JsonObject>()

    fun ops(op: String) = requests.filter { it.getValue("op").jsonPrimitive.content == op }

    override fun allowsEndpoint(endpoint: String) = allowed

    override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
        val request = args.getValue("request").jsonObject
        requests += request
        val op = request.getValue("op").jsonPrimitive.content
        request["piTransport"]?.let {
            transportGate?.await()
            piTransport = it.jsonPrimitive.content
        }
        request["maxLive"]?.let { maxLive = it.jsonPrimitive.content.toInt() }
        if (op == "channels") channelGate?.await()
        if (op == "channels") channelsError?.let { code ->
            return DshRpcResult.Ok(buildJsonObject {
                put("ok", false)
                putJsonObject("error") { put("code", code); put("message", "private reply") }
            })
        }
        return DshRpcResult.Ok(
            buildJsonObject {
                put("ok", true)
                putJsonObject("result") {
                    if (op == "channels") {
                        val target = if (backend == "acp:agy") backend else "claude"
                        putJsonArray("channels") {
                            addJsonObject {
                                put("id", "work")
                                put("name", "Work")
                                put("transport", "gateway")
                                putJsonArray("fits") { add(target) }
                            }
                            addJsonObject { put("id", "home"); put("name", "Home") }
                        }
                        putJsonArray("targets") {
                            addJsonObject {
                                put("backend", target)
                                put("label", "Claude fixture")
                                official?.let { put("oauth", it); put("account", "ok") }
                                if (assigned) put("active", "work")
                            }
                        }
                    } else if (op == "channel-use") {
                        assigned = request.getValue("on").jsonPrimitive.content == "true"
                    } else if (op == "agy-models") {
                        putJsonArray("models") {
                            addJsonObject { put("id", "gemini-pro-orchestrator"); put("label", "Orchestrator") }
                            addJsonObject {
                                put("id", "gemini-4-neon")
                                put("label", "Gemini Neon")
                                putJsonArray("efforts") { add("low"); add("high") }
                            }
                            addJsonObject {
                                put("id", "gemini-helium")
                                put("label", "Gemini Helium")
                                putJsonArray("efforts") { add("low") }
                            }
                        }
                    } else if (op == "agy-settings") {
                        request["planner"]?.let { planner = it.jsonPrimitive.content }
                        request["executor"]?.let { executor = it.jsonPrimitive.content }
                        putJsonObject("orchestrator") {
                            put("planner", planner)
                            put("executor", executor)
                        }
                        put("useG1Credits", false)
                    } else if (op == "settings") {
                        piTransport?.let { put("piTransport", it) }
                        put("idleMinutes", 10)
                        put("maxLive", maxLive)
                        if (launchSettings) {
                            request["codexLaunch"]?.jsonObject?.get("project_doc_max_bytes")?.let {
                                docsBudget = it.jsonPrimitive.content.toIntOrNull()
                            }
                            putJsonObject("codexLaunch") { docsBudget?.let { put("project_doc_max_bytes", it) } }
                        }
                    } else if (op == "verify-install") {
                        managed = true
                        put("ok", true)
                    } else if (op == "install") {
                        installed = true
                        put("ok", true)
                    } else if (op == "list") {
                        putJsonArray("backends") {
                            addJsonObject {
                                put("id", backend)
                                piTransport?.let { put("piTransport", it) }
                                if (backend.startsWith("acp:")) put("kind", "acp")
                                if (backend == "acp:agy") {
                                    put("label", "Antigravity")
                                    put("version", "1.6.5")
                                    put("oauth", if (missing) "missing" else "ok")
                                    if (canVerifyInstall && !managed) put("canVerifyInstall", true)
                                } else put("label", "Claude")
                                put("installed", installed)
                                if (assigned) {
                                    putJsonObject("activeChannel") { put("id", "work"); put("name", "Work") }
                                    putJsonObject("apiKey") { put("id", "work"); put("name", "Work") }
                                }
                                if (missing) put("auth", "missing")
                                if (managed) put("canUninstall", true)
                                if (!installed) putJsonObject("install") { put("version", "1") }
                            }
                        }
                        putJsonArray("live") {
                            if (ops("close").isEmpty()) {
                                addJsonObject {
                                    put("key", "claude/1")
                                    put("backendId", "claude")
                                    put("sessionId", "1")
                                    put("status", "running")
                                }
                            }
                        }
                    }
                }
            },
        )
    }

    override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("the screen needs no link")
}

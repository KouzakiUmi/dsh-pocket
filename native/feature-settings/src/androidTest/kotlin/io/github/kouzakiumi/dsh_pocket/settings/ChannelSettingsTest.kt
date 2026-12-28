package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.channelInUse
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.channelRestartNow
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.channelRestartLater
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.channelSavedRestartHint
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.agentLiveEnd
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.channelNeedsAddressAndKey
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonCancel
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonConfirm
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonDelete
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonRetry
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonSave
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.modelChannelRemoveBody
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.modelChannelsDshHint
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.modelChannelsUnsupported
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentChannel
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRemoteException
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.time.Duration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithTag
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.engineProviderBasicInfo

class ChannelSettingsTest {
    @get:Rule val compose = createComposeRule()

    private val strings = L10n.forTag("en")

    @Test fun scopedPickerShowsManagementWithoutSwitchingAndConfirmsOnlyTheNamedBackend() {
        val channel = FakeAgentChannel(assigned = false)
        var reads = 0
        val routes = ModelRoutes(object : AgentChannel {
            override suspend fun request(op: String, args: JsonObject, timeout: Duration): JsonElement {
                if (op == "channels" && ++reads == 1) throw DshRemoteException("agent-backends/not-ready", "starting")
                return channel.request(op, args, timeout)
            }
        })
        var managed = 0
        var switched = 0
        compose.setContent {
            DshTheme(darkTheme = false) {
                AgentChannelChoices(routes, strings, "claude", { true }, { managed++ }, { switched++ }, {})
            }
        }
        scrollToItem("channel-choice-c1").assertIsNotSelected()
        assertEquals(2, reads)
        scrollToItem("channel-sheet-manage").assertIsDisplayed().assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(1, managed) }
        tapChoice()
        compose.onNodeWithText(strings.commonCancel).performClick()
        assertTrue(channel.requests.none { it.op == "channel-use" })
        tapChoice()
        compose.onNodeWithText(strings.commonConfirm).performClick()
        compose.waitUntil(5_000) { switched == 1 }
        val change = channel.requests.single { it.op == "channel-use" }.args
        assertEquals(JsonPrimitive("claude"), change["backend"])
        assertEquals(JsonPrimitive("c1"), change["channelId"])
        assertEquals(JsonPrimitive(false), change["restartLive"])
    }

    @Test fun restartingWorkingSessionsRequiresAnExtraConfirmationAndLaterNeverEndsThem() {
        var used = false
        var switched = false
        val routes = ModelRoutes(object : AgentChannel {
            override suspend fun request(op: String, args: JsonObject, timeout: Duration): JsonElement {
                return when (op) {
                    "channels" -> snapshot(channelRow(uses = if (used) setOf("claude") else emptySet()))
                    "list" -> Json.parseToJsonElement(
                        """{"live":[{"key":"claude/s","sessionId":"s","backendId":"claude","status":"running"}]}""")
                    "channel-use" -> {
                        assertEquals(JsonPrimitive(false), args["restartLive"])
                        used = true
                        buildJsonObject { put("restartRequired", true) }
                    }
                    else -> error("unexpected operation")
                }
            }
        })
        compose.setContent {
            DshTheme(darkTheme = false) {
                AgentChannelChoices(routes, strings, "claude", { true }, {}, { switched = true }, {},
                    onRestart = { _, _ -> error("not authorized") })
            }
        }
        tapChoice()
        compose.onNodeWithText(strings.channelRestartNow).performClick()
        compose.onNodeWithText(strings.agentLiveEnd).assertExists()
        compose.onNodeWithText(strings.commonCancel).performClick()
        compose.runOnIdle { assertTrue(!used) }
        tapChoice()
        compose.onNodeWithText(strings.channelRestartLater).performClick()
        compose.runOnIdle { assertTrue(used && switched) }
    }

    @Test fun newChannelNeedsAKeyAndCancelClearsIt() {
        val routes = ModelRoutes(object : AgentChannel {
            override suspend fun request(op: String, args: JsonObject, timeout: Duration): JsonElement {
                check(op == "channels")
                return buildJsonObject { putJsonArray("channels") {} }
            }
        })
        compose.setContent { DshTheme(darkTheme = false) { ModelRouteList(routes, L10n.forTag("en")) {} } }
        compose.onNodeWithTag("channel-add").performClick()
        saveButton().assertIsNotEnabled()
        tapEditor("channel-preset-custom")
        compose.onNodeWithTag("channel-secret").performScrollTo().performTextInput("fixture")
        compose.onNodeWithText("Save").assertIsNotEnabled()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithTag("channel-add").performClick()
        compose.onNodeWithTag("channel-secret").assert(hasText("fixture").not())
    }

    @Test fun listShowsChannelsTargetsAndGateway() {
        val channel = FakeAgentChannel()
        show(channel)

        await("channel-edit-c1")
        compose.onNodeWithText("Work").assertExists()
        awaitText("Claude")
        compose.onNodeWithText("Claude").assertExists()
        await("channel-gateway")
        compose.onNodeWithText("127.0.0.1:1234").assertExists()
    }

    @Test fun unsupportedHostCanBeRetriedWithoutExposingTheReply() {
        var attempts = 0
        show(object : AgentChannel {
            override suspend fun request(op: String, args: JsonObject, timeout: Duration): JsonElement {
                check(op == "channels")
                if (++attempts == 1) throw DshRemoteException("agent-backends/unknown-op", "private reply")
                return snapshot(channelRow())
            }
        })
        compose.onNodeWithText(strings.modelChannelsUnsupported).assertExists()
        compose.onNodeWithText("private reply").assertDoesNotExist()
        compose.onNodeWithText(strings.commonRetry).performClick()
        await("channel-edit-c1")
    }

    @Test fun createSavesKeyAndReadsBackTheChannel() {
        val channel = FakeAgentChannel(hasChannel = false)
        show(channel)

        tap("channel-add")
        tapEditor("channel-preset-custom")
        enter("channel-name", "Work")
        enter("channel-endpoint-openai", "https://example.test/v1")
        enter("channel-models", "m1, m2")
        enter("channel-secret", "secret")
        enter("channel-note", "office")
        tapEditor("channel-transport-gateway")
        tapEditor("channel-auth-bearer")
        saveButton().performClick()

        awaitRequest(channel, "channel-save")
        val save = channel.requests.first { it.op == "channel-save" }.args
        assertEquals("Work", save.text("name"))
        assertEquals("secret", save.text("key"))
        assertEquals("https://example.test/v1", save.jsonObject("endpoints").text("openai"))
        assertEquals(listOf("m1", "m2"), save.stringList("models"))
        assertEquals("office", save.text("note"))
        assertEquals("gateway", save.text("transport"))
        assertEquals("bearer", save.text("authHeader"))
        assertTrue("channelId" !in save)

        compose.waitUntil(5_000) {
            compose.onAllNodesWithText(strings.commonSave).fetchSemanticsNodes().isEmpty()
        }
        await("channel-edit-c1")
        compose.onNodeWithText("Work").assertExists()
        compose.onNodeWithTag("channel-edit-c1")
            .assertTextContains("m1", substring = true)
            .assertTextContains("m2", substring = true)
            .assertTextContains("Gateway", substring = true)
            .assertTextContains("bearer", substring = true)

        awaitText("Claude")
        compose.onNodeWithText("Claude").performClick()
        compose.onNodeWithText(strings.commonConfirm).performClick()
        awaitRequest(channel, "channel-use")
        val use = channel.requests.first { it.op == "channel-use" }.args
        assertEquals("c1", use.text("channelId"))
        assertEquals("claude", use.text("backend"))
        assertEquals("true", use.getValue("on").jsonPrimitive.content)
    }

    @Test fun directSwitchKeepsTheHostsRestartHintAfterReadbackAndClearsItOnTheNextSwitch() {
        val channel = FakeAgentChannel()
        show(object : AgentChannel {
            override suspend fun request(op: String, args: JsonObject, timeout: Duration): JsonElement {
                val reply = channel.request(op, args, timeout)
                if (op != "channel-use") return reply
                // Only the write reports whether running sessions need to restart.
                return buildJsonObject { put("restartRequired", args.getValue("on")) }
            }
        })

        fun switchChannel() {
            awaitText("Claude")
            compose.onNodeWithText("Claude").performClick()
            compose.onNodeWithText(strings.commonConfirm).performClick()
        }

        switchChannel()
        awaitText(strings.channelSavedRestartHint)
        compose.onNodeWithText(strings.channelSavedRestartHint).assertIsDisplayed()
        switchChannel()
        await("channel-add")
        compose.onNodeWithText(strings.channelSavedRestartHint).assertDoesNotExist()
        val changes = channel.requests.filter { it.op == "channel-use" }
        assertEquals(listOf(JsonPrimitive(true), JsonPrimitive(false)), changes.map { it.args["on"] })
        assertTrue(changes.all { it.args["restartLive"] == JsonPrimitive(false) })
    }

    @Test fun singleRouteCanBeReturnedToItsAccount() {
        val channel = FakeAgentChannel(assigned = true)
        show(channel)

        awaitText("Claude")
        compose.onNodeWithText("Claude").performClick()
        compose.onNodeWithText(strings.commonConfirm).performClick()

        awaitRequest(channel, "channel-use")
        val use = channel.requests.first { it.op == "channel-use" }.args
        assertEquals("c1", use.text("channelId"))
        assertEquals("claude", use.text("backend"))
        assertEquals("false", use.getValue("on").jsonPrimitive.content)
    }

    @Test fun deleteRequiresConfirmationBeforeRemoving() {
        val channel = FakeAgentChannel()
        show(channel)

        tap("channel-delete-c1")
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText(strings.modelChannelRemoveBody).fetchSemanticsNodes().isNotEmpty()
        }
        assertTrue(channel.requests.none { it.op == "channel-remove" })

        compose.onNodeWithText(strings.commonCancel).performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText(strings.modelChannelRemoveBody).fetchSemanticsNodes().isEmpty()
        }
        assertTrue(channel.requests.none { it.op == "channel-remove" })
        compose.onNodeWithTag("channel-delete-c1").assertExists()

        tap("channel-delete-c1")
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText(strings.modelChannelRemoveBody).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onAllNodesWithText(strings.commonDelete).onLast().performClick()

        awaitRequest(channel, "channel-remove")
        assertEquals("c1", channel.requests.first { it.op == "channel-remove" }.args.text("channelId"))
        compose.waitUntil(5_000) {
            compose.onAllNodes(hasTestTag("channel-delete-c1")).fetchSemanticsNodes().isEmpty()
        }
    }

    @Test fun fetchModelsUsesTheDraftKeyAndFillsTheModelFieldOnlyAfterSelection() {
        val channel = FakeAgentChannel(hasChannel = false)
        show(channel)

        tap("channel-add")
        tapEditor("channel-preset-custom")
        enter("channel-name", "Work")
        enter("channel-endpoint-openai", "https://example.test/v1")
        enter("channel-secret", "secret")
        tapEditor("channel-fetch")

        awaitRequest(channel, "channel-models")
        val fetch = channel.requests.first { it.op == "channel-models" }.args
        assertEquals("https://example.test/v1", fetch.jsonObject("endpoints").text("openai"))
        assertEquals("secret", fetch.text("key"))
        assertTrue("channelId" !in fetch)

        choosePicker("channel-picker-option-0")
        choosePicker("channel-picker-option-1")
        choosePicker("channel-picker-confirm")
        compose.waitUntil(5_000) {
            runCatching {
                compose.onNodeWithTag("channel-models").assertTextContains("fetched-a", substring = true)
            }.isSuccess
        }
        scrollToItem("channel-models")
        compose.onNodeWithTag("channel-models")
            .assertTextContains("fetched-a", substring = true)
            .assertTextContains("fetched-b", substring = true)
    }

    @Test fun changingEndpointRequiresANewKeyBeforeSavingOrFetching() {
        val channel = FakeAgentChannel()
        show(channel)

        tap("channel-edit-c1")
        scrollToItem("channel-endpoint-openai")
        saveButton().assertIsEnabled()
        scrollToItem("channel-endpoint-openai")
        compose.onNodeWithTag("channel-endpoint-openai")
            .performTextReplacement("https://new.example/v1")
        saveButton().assertIsNotEnabled()
        tapEditor("channel-fetch")
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText(strings.channelNeedsAddressAndKey).fetchSemanticsNodes().isNotEmpty()
        }
        assertTrue(channel.requests.none { it.op == "channel-models" })

        enter("channel-secret", "new-secret")
        saveButton().assertIsEnabled()
        tapEditor("channel-fetch")

        awaitRequest(channel, "channel-models")
        val fetch = channel.requests.first { it.op == "channel-models" }.args
        assertTrue("channelId" !in fetch)
        assertEquals("https://new.example/v1", fetch.jsonObject("endpoints").text("openai"))
        assertEquals("new-secret", fetch.text("key"))
        assertEquals("bearer", fetch.text("authHeader"))

        choosePicker("channel-picker-option-1")
        choosePicker("channel-picker-dismiss")
        scrollToItem("channel-models").assertTextContains("m1", substring = true)
        compose.waitUntil(5_000) { runCatching { saveButton().assertIsEnabled() }.isSuccess }
        saveButton().performClick()
        awaitRequest(channel, "channel-save")
        val save = channel.requests.first { it.op == "channel-save" }.args
        assertEquals("c1", save.text("channelId"))
        assertEquals("https://new.example/v1", save.jsonObject("endpoints").text("openai"))
        assertEquals("new-secret", save.text("key"))
        assertEquals(listOf("m1"), save.stringList("models"))
    }

    @Test fun lateFetchDoesNotOverwriteManualModelEdits() {
        val fetchStarted = CompletableDeferred<Unit>()
        val releaseFetch = CompletableDeferred<Unit>()
        val channel = FakeAgentChannel(hasChannel = false) {
            fetchStarted.complete(Unit)
            releaseFetch.await()
        }
        show(channel)

        tap("channel-add")
        tapEditor("channel-preset-custom")
        enter("channel-name", "Work")
        enter("channel-endpoint-openai", "https://example.test/v1")
        enter("channel-secret", "secret")
        tapEditor("channel-fetch")
        compose.waitUntil(5_000) { fetchStarted.isCompleted }

        enter("channel-models", "manual-model")
        releaseFetch.complete(Unit)

        scrollToItem("channel-fetch")
        compose.waitUntil(5_000) {
            runCatching { compose.onNodeWithTag("channel-fetch").assertIsEnabled() }.isSuccess
        }
        scrollToItem("channel-models")
        compose.onNodeWithTag("channel-models")
            .assertTextContains("manual-model", substring = true)
        assertTrue(
            compose.onAllNodes(
                hasTestTag("channel-models") and hasText("fetched-a", substring = true),
            ).fetchSemanticsNodes().isEmpty(),
        )
        assertTrue(
            compose.onAllNodes(
                hasTestTag("channel-models") and hasText("fetched-b", substring = true),
            ).fetchSemanticsNodes().isEmpty(),
        )

        saveButton().performClick()
        awaitRequest(channel, "channel-save")
        assertEquals(
            listOf("manual-model"),
            channel.requests.first { it.op == "channel-save" }.args.stringList("models"),
        )
    }

    @Test fun presetDefaultSelectionSlotsAndReasoningSurviveSavingAndReopening() {
        val channel = FakeAgentChannel(hasChannel = false)
        show(channel)
        tap("channel-add")
        scrollToItem("channel-preset-deepseek").assertIsSelected()
        tapEditor("channel-preset-kimi")
        scrollToItem("channel-name").assertTextContains("Kimi")
        enter("channel-secret", "fixture")
        tapEditor("channel-fetch")
        choosePicker("channel-picker-option-2")
        choosePicker("channel-picker-confirm")
        tapEditor("channel-default-1")
        tapEditor("channel-advanced")
        enter("channel-slot-fast", "fast-test")
        enter("channel-slot-subagent", "different-test")
        tapEditor("channel-reasoning")
        choosePicker("channel-picker-option-0")
        choosePicker("channel-picker-confirm")
        saveButton().performClick()
        awaitRequest(channel, "channel-save")
        val save = channel.requests.single { it.op == "channel-save" }.args
        assertEquals(listOf("fetched-b", "kimi-k3[1m]"), save.stringList("models"))
        assertEquals(listOf("fetched-b"), save.stringList("piReasoningModels"))
        assertEquals("moonshotai-cn", save.text("piProvider"))
        assertEquals("fast-test", save.jsonObject("modelSlots").text("fast"))
        assertEquals("different-test", save.jsonObject("modelSlots").text("subagent"))
        tap("channel-edit-c1")
        scrollToItem("channel-preset-kimi").assertIsSelected()
        scrollToItem("channel-default-0").assertTextContains("fetched-b").assertIsSelected()
        scrollToItem("channel-slot-fast").assertTextContains("fast-test")
        scrollToItem("channel-slot-subagent").assertTextContains("different-test")
        scrollToItem("channel-secret").assert(hasText("fixture").not())
    }

    @Test fun editingProtectedOptionsChecksTheRouteAndOnlyDisplaysNamesAfterReopen() {
        val channel = FakeAgentChannel()
        show(channel)
        tap("channel-edit-c1")
        tapEditor("channel-advanced")
        tapEditor("channel-header-add")
        enter("channel-header-name-0", "X-Project")
        enter("channel-header-value-0", "test-private")
        tapEditor("channel-env-add")
        enter("channel-env-name-0", "TEST_NAME")
        enter("channel-env-value-0", "test-env")
        tapEditor("channel-probe")
        awaitRequest(channel, "channel-test")
        val probe = channel.requests.single { it.op == "channel-test" }.args
        assertEquals("test-private", probe.jsonObject("headers").text("X-Project"))
        assertTrue("extraEnv" !in probe && "key" !in probe)
        scrollToItem("channel-probe-result").assertTextContains("42 ms", substring = true)
        compose.onNodeWithText("private response", substring = true).assertDoesNotExist()
        saveButton().performClick()
        awaitRequest(channel, "channel-save")
        val save = channel.requests.single { it.op == "channel-save" }.args
        assertEquals("test-env", save.jsonObject("extraEnv").text("TEST_NAME"))
        compose.waitUntil(5_000) { compose.onAllNodes(hasTestTag("channel-secret")).fetchSemanticsNodes().isEmpty() }
        tap("channel-edit-c1")
        scrollToItem("channel-header-name-0").assertTextContains("X-Project")
        scrollToItem("channel-env-name-0").assertTextContains("TEST_NAME")
        scrollToItem("channel-header-value-0").assert(hasText("test-private").not())
        scrollToItem("channel-env-value-0").assert(hasText("test-env").not())
        scrollToItem("channel-endpoint-openai").assertIsNotEnabled()
        tapEditor("channel-header-remove-0")
        tapEditor("channel-env-remove-0")
        saveButton().performClick()
        compose.waitUntil(5_000) { channel.requests.count { it.op == "channel-save" } == 2 }
        val removed = channel.requests.last { it.op == "channel-save" }.args
        assertTrue(removed.jsonObject("headers").isEmpty() && removed.jsonObject("extraEnv").isEmpty())
    }

    @Test fun localImportShowsNamesAndDestinationsAndRequiresAnExplicitOneTimeApproval() {
        val channel = FakeAgentChannel(hasChannel = false)
        var approvals = 0
        val token = "a".repeat(32)
        val issuer = object : ChannelCredentialIssuer {
            override suspend fun names() = listOf("FIXTURE_KEY")
            override suspend fun approve(ref: String, name: String, endpoints: Map<String, String>): String {
                approvals++
                assertEquals("FIXTURE_KEY", ref)
                assertEquals(channelPresets.first().endpoints, endpoints)
                return token
            }
        }
        val routes = ModelRoutes(channel, credentials = issuer)
        compose.setContent { DshTheme(darkTheme = false) { ModelRouteList(routes, strings) {} } }
        tap("channel-add")
        tapEditor("channel-import")
        choosePicker("channel-import-ref-0")
        choosePicker("channel-import-service-deepseek")
        compose.onNodeWithTag("channel-secret").assertDoesNotExist()
        saveButton().assertIsNotEnabled()
        tapEditor("channel-user-claude")
        saveButton().performClick()
        compose.onNodeWithTag("channel-confirm-ref").assertTextContains("FIXTURE_KEY")
        compose.onNodeWithTag("channel-confirm-endpoints")
            .assertTextContains("https://api.deepseek.com/anthropic", substring = true)
            .assertTextContains("https://api.deepseek.com", substring = true)
        compose.onNodeWithTag("channel-confirm-agents").assertTextContains("Claude")
        choosePicker("channel-confirm-cancel")
        assertEquals(0, approvals)
        assertTrue(channel.requests.none { it.op == "channel-save" })
        saveButton().performClick()
        choosePicker("channel-confirm-import")
        awaitRequest(channel, "channel-use")
        assertEquals(1, approvals)
        val saved = channel.requests.single { it.op == "channel-save" }.args
        assertEquals(token, saved.text("dshImport"))
        assertTrue("key" !in saved && "channelId" !in saved && "FIXTURE_KEY" !in saved.toString())
        assertEquals("claude", channel.requests.single { it.op == "channel-use" }.args.text("backend"))
        compose.onNodeWithText(token, substring = true).assertDoesNotExist()
    }

    @Test fun dshLinkRequiresAFreshKeyAndConfirmedRemovalRechecksTheHost() {
        val channel = FakeAgentChannel()
        val actions = mutableListOf<Boolean>()
        val routes = ModelRoutes(channel, providers = ChannelProviderLink { _, _, key, verify ->
            verify()
            actions += key != null
            if (key != null) "custom-work" else null
        })
        compose.setContent { DshTheme(darkTheme = false) { ModelRouteList(routes, strings) {} } }
        tap("channel-edit-c1")
        tapEditor("channel-user-dsh")
        saveButton().assertIsNotEnabled()
        enter("channel-secret", "fixture")
        saveButton().performClick()
        awaitRequest(channel, "channel-dsh")
        compose.waitUntil(5_000) { compose.onAllNodes(hasTestTag("channel-secret")).fetchSemanticsNodes().isEmpty() }
        assertEquals("custom-work", channel.requests.single { it.op == "channel-dsh" }.args.text("route"))
        await("channel-delete-c1")
        compose.onNodeWithTag("channel-delete-c1").assertIsNotEnabled()
        tap("channel-edit-c1")
        scrollToItem("channel-user-dsh").assertIsSelected()
        tapEditor("channel-user-dsh")
        saveButton().performClick()
        choosePicker("channel-unlink-cancel")
        assertEquals(listOf(true), actions)
        saveButton().performClick()
        choosePicker("channel-unlink-confirm")
        compose.waitUntil(5_000) { channel.requests.count { it.op == "channel-dsh" } == 2 }
        assertEquals(JsonNull, channel.requests.last { it.op == "channel-dsh" }.args["route"])
        assertEquals(listOf(true, false), actions)
    }

    @Test fun dshLinkedChannelCannotBeDeleted() {
        val channel = FakeAgentChannel(dsh = "dsh-work")
        show(channel)

        await("channel-delete-c1")
        compose.onNodeWithTag("channel-delete-c1")
            .assertIsNotEnabled()
            .performTouchInput { click() }
        compose.waitForIdle()
        compose.onNodeWithText(strings.modelChannelsDshHint, substring = true).assertExists()
        compose.onNodeWithText(strings.channelInUse, substring = true).assertExists()
        assertTrue(
            compose.onAllNodesWithText(strings.modelChannelRemoveBody).fetchSemanticsNodes().isEmpty(),
        )
        assertTrue(channel.requests.none { it.op == "channel-remove" })
    }

    @Test fun editorGroupsFieldsIntoFlutterSixSections() {
        show(FakeAgentChannel(hasChannel = false))
        tap("channel-add")
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag("channel-group-basic").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("channel-group-basic").assertIsDisplayed()
        compose.onNodeWithTag("channel-preset-custom").assertExists()
        compose.onNodeWithTag("channel-name").assertExists()
        compose.onNodeWithTag("channel-note").assertExists()

        for (tag in listOf("channel-group-endpoints", "channel-group-models", "channel-group-advanced", "channel-group-users")) {
            compose.onNodeWithTag(tag).performScrollTo().assertIsDisplayed()
        }
        compose.onNodeWithTag("channel-group-actions").assertExists()
        compose.onNodeWithTag("channel-group-endpoints").performScrollTo()
        compose.onNodeWithTag("channel-endpoint-openai").assertExists()
        compose.onNodeWithTag("channel-secret").assertExists()
        compose.onNodeWithTag("channel-group-models").performScrollTo()
        compose.onNodeWithTag("channel-models").assertExists()
        compose.onNodeWithTag("channel-probe").assertExists()
        compose.onNodeWithTag("channel-advanced").performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithTag("channel-auth-bearer").performScrollTo().assertExists()
        compose.onNodeWithText(strings.engineProviderBasicInfo).assertExists()
    }

    private fun show(channel: AgentChannel) {
        val routes = ModelRoutes(channel)
        compose.setContent { DshTheme(darkTheme = false) { ModelRouteList(routes, strings) {} } }
    }

    private fun await(tag: String) {
        compose.waitUntil(5_000) {
            runCatching {
                compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag(tag))
            }.isSuccess
        }
    }

    private fun awaitText(text: String) {
        compose.waitUntil(5_000) {
            runCatching {
                compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(text))
            }.isSuccess
        }
    }

    // The editor and the quick sheet compose every item in a verticalScroll Column.
    // Only the management page's lazy list needs performScrollToNode on its parent.
    private fun scrollToItem(tag: String): SemanticsNodeInteraction {
        compose.waitUntil(5_000) {
            compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()
        }
        return compose.onNodeWithTag(tag).performScrollTo()
    }

    private fun tapChoice() {
        scrollToItem("channel-choice-c1").assertIsDisplayed().assertIsEnabled().assertIsNotSelected().performClick()
    }

    private fun tap(tag: String) {
        await(tag)
        compose.onNodeWithTag(tag).performClick()
    }

    private fun tapEditor(tag: String) {
        // The IME can move the scrolling dialog between locating a chip and injecting a touch.
        scrollToItem(tag).assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
    }

    private fun choosePicker(tag: String) {
        compose.waitUntil(5_000) { compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag(tag).assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
    }

    private fun enter(tag: String, text: String) {
        scrollToItem(tag).performTextInput(text)
    }

    private fun saveButton() = compose.onNodeWithText(strings.commonSave)

    private fun awaitRequest(channel: FakeAgentChannel, op: String) {
        compose.waitUntil(5_000) { channel.requests.any { it.op == op } }
    }

    private data class Request(val op: String, val args: JsonObject)

    private class FakeAgentChannel(
        hasChannel: Boolean = true,
        assigned: Boolean = false,
        dsh: String? = null,
        private val beforeModels: (suspend () -> Unit)? = null,
    ) : AgentChannel {
        private var row: JsonObject? = if (hasChannel) {
            channelRow(uses = if (assigned) setOf("claude") else emptySet(), dsh = dsh)
        } else {
            null
        }
        val requests = CopyOnWriteArrayList<Request>()

        override suspend fun request(op: String, args: JsonObject, timeout: Duration): JsonElement {
            requests += Request(op, args)
            return when (op) {
                "channels" -> snapshot(row)
                "channel-save" -> {
                    val old = row
                    val id = args.text("channelId") ?: "c1"
                    row = channelRow(
                        id = id,
                        name = args.text("name").orEmpty(),
                        endpoints = args.jsonObject("endpoints").stringMap(),
                        models = args.stringList("models"),
                        uses = old?.stringSet("uses") ?: emptySet(),
                        note = args.text("note") ?: old?.text("note").orEmpty(),
                        transport = args.text("transport") ?: old?.text("transport").orEmpty()
                            .ifBlank { "direct" },
                        authHeader = args.text("authHeader") ?: old?.text("authHeader").orEmpty()
                            .ifBlank { "auto" },
                        dsh = old?.text("dsh"),
                    )
                    val mapping = args.filterKeys {
                        it in setOf("modelSlots", "piProvider", "piReasoningModels", "fallbackIds", "headers", "extraEnv")
                    }
                    row = JsonObject(checkNotNull(row) + mapping)
                    val saved = checkNotNull(row)
                    buildJsonObject {
                        putJsonObject("channel") {
                            saved.forEach { (key, value) -> put(key, value) }
                        }
                    }
                }
                "channel-use" -> {
                    val current = row
                    val backend = args.text("backend").orEmpty()
                    val enabled = args["on"]?.jsonPrimitive?.booleanOrNull == true
                    if (current != null && args.text("channelId") == current.text("id")) {
                        val uses = current.stringSet("uses").toMutableSet()
                        if (enabled) uses += backend else uses -= backend
                        row = channelRow(
                            id = current.text("id").orEmpty(),
                            name = current.text("name").orEmpty(),
                            endpoints = current.jsonObject("endpoints").stringMap(),
                            models = current.stringList("models"),
                            uses = uses,
                            note = current.text("note").orEmpty(),
                            transport = current.text("transport").orEmpty().ifBlank { "direct" },
                            authHeader = current.text("authHeader").orEmpty().ifBlank { "auto" },
                        )
                    }
                    snapshot(row)
                }
                "channel-dsh" -> {
                    row = JsonObject(checkNotNull(row) + ("dsh" to args.getValue("route")))
                    buildJsonObject { put("channel", checkNotNull(row)) }
                }
                "channel-remove" -> {
                    row = null
                    buildJsonObject { }
                }
                "channel-test" -> buildJsonObject {
                    put("ok", true)
                    put("latencyMs", 42)
                    put("method", "chat")
                    put("hint", "private response")
                }
                "channel-models" -> {
                    beforeModels?.invoke()
                    buildJsonObject {
                        putJsonArray("models") { add("fetched-a"); add("fetched-b") }
                    }
                }
                else -> buildJsonObject { }
            }
        }
    }
}

private fun channelRow(
    id: String = "c1",
    name: String = "Work",
    endpoints: Map<String, String> = mapOf("openai" to "https://example.test/v1"),
    models: List<String> = listOf("m1"),
    uses: Set<String> = emptySet(),
    note: String = "office",
    transport: String = "gateway",
    authHeader: String = "bearer",
    dsh: String? = null,
): JsonObject = buildJsonObject {
    put("id", id)
    put("name", name)
    putJsonObject("endpoints") { endpoints.forEach { (protocol, url) -> put(protocol, url) } }
    putJsonArray("models") { models.forEach { add(it) } }
    put("hasKey", true)
    put("keyTail", "1234")
    putJsonArray("fits") { add("claude") }
    putJsonArray("uses") { uses.forEach { add(it) } }
    put("note", note)
    put("transport", transport)
    put("authHeader", authHeader)
    if (dsh != null) put("dsh", dsh)
}

private fun snapshot(row: JsonObject?): JsonObject = buildJsonObject {
    putJsonArray("channels") { row?.let { add(it) } }
    putJsonArray("targets") {
        addJsonObject {
            put("backend", "claude")
            put("label", "Claude")
            put("installed", true)
            put("mode", "one")
            val active = row?.takeIf { "claude" in it.stringSet("uses") }?.text("id")
            if (active == null) put("active", JsonNull) else put("active", active)
            put("oauth", "ok")
            put("nativeProtocol", "anthropic")
        }
    }
    putJsonObject("gateway") {
        put("running", true)
        put("host", "127.0.0.1")
        put("port", 1234)
    }
}

private fun JsonObject.text(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonObject.jsonObject(key: String): JsonObject = this[key] as? JsonObject ?: JsonObject(emptyMap())

private fun JsonObject.stringList(key: String): List<String> =
    (this[key] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }

private fun JsonObject.stringSet(key: String): Set<String> = stringList(key).toSet()

private fun JsonObject.stringMap(): Map<String, String> = mapValues { (_, value) ->
    (value as? JsonPrimitive)?.contentOrNull.orEmpty()
}

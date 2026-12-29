package io.github.kouzakiumi.dsh_pocket.agent

import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.design.ThemePack
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentChannel
import kotlin.time.Duration
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class AgentCustomPageTest {
    @get:Rule val rule = createComposeRule()
    private val s = L10n.forTag("zh")
    private val id = "acp:custom-123"
    private val existing = Json.parseToJsonElement("""{"id":"$id","label":"Example","command":"my-agent","args":["--acp"]}""").jsonObject
    private class Host(var entry: JsonObject? = null) : AgentChannel {
        var failRead = false
        val requests = mutableListOf<Pair<String, JsonObject>>()
        override suspend fun request(op: String, args: JsonObject, timeout: Duration): JsonElement {
            requests += op to args
            return when (op) {
                "custom-agents" -> {
                    check(!failRead) { "PRIVATE" }
                    buildJsonObject { put("agents", JsonArray(listOfNotNull(entry))) }
                }
                "custom-agent-add" -> JsonObject(args.getValue("agent").jsonObject +
                    ("id" to JsonPrimitive("acp:custom-123"))).also { entry = it }
                "custom-agent-remove" -> JsonObject(emptyMap()).also { entry = null }
                else -> error("Unexpected operation")
            }
        }
    }

    private var host by mutableStateOf(Host())
    private var theme by mutableStateOf<ThemePack?>(null)

    @Test fun keyManagerShowsTheSelectedRouteAndDiscardsEditStateWhenTheBackendChanges() {
        val hostA = object : AgentChannel {
            override suspend fun request(op: String, args: JsonObject, timeout: Duration): JsonElement {
                check(op == "api-keys")
                return Json.parseToJsonElement("""{"backend":"codex","active":"a","keys":[
                    {"id":"a","name":"Team","baseUrl":"https://api.openai.com/v1","keyTail":"masked1234"},
                    {"id":"b","name":"Backup"}]}""")
            }
        }
        var backend by mutableStateOf("codex")
        rule.setContent { DshTheme(darkTheme = false) { AgentKeyPage(hostA, backend, s, { true }) {} } }
        rule.onNodeWithTag("agent-key-summary").assertExists()
        rule.onNodeWithText(s.agentApiKeysUses("Team")).assertExists()
        rule.onNodeWithTag("agent-key-0").assertIsSelected().performClick()
        rule.onNodeWithTag("agent-key-use").assertDoesNotExist()
        rule.onNodeWithTag("agent-key-details").assertTextContains("api.openai.com")
        rule.onNodeWithTag("agent-key-edit").performClick()
        rule.onNodeWithTag("agent-key-form").performScrollToNode(hasTestTag("agent-key-name"))
        rule.onNodeWithTag("agent-key-name").performScrollTo().assertTextContains("Team")
        rule.onNodeWithText("masked1234", substring = true).assertDoesNotExist()
        rule.runOnIdle { backend = "acp:custom" }
        rule.onNodeWithTag("agent-key-secret").assertDoesNotExist()
        rule.onNodeWithTag("agent-key-add").assertDoesNotExist()
        rule.onNodeWithText(s.agentApiKeysUnsupported).assertExists()
        rule.onNodeWithText(s.commonRetry).assertDoesNotExist()
    }

    private fun show() {
        rule.setContent {
            val active = host
            DshTheme(darkTheme = theme == ThemePack.TERMINAL_NOIR, themePack = theme) {
                AgentCustomPage(active, s, { host === active }) {}
            }
        }
    }

    @Test fun retryChoosePresetInspectCommandAddAndConfirmDelete() {
        host.failRead = true
        show()
        rule.onNodeWithText("PRIVATE", substring = true).assertDoesNotExist()
        rule.runOnIdle { host.failRead = false }
        rule.onNodeWithText(s.commonRetry).performClick()
        rule.onNodeWithTag("agent-custom-add").performClick()
        rule.onNodeWithTag("agent-custom-save").assertIsNotEnabled()
        rule.onNodeWithText("TRAE CLI").performScrollTo().performClick()
        rule.onNodeWithTag("agent-custom-name").assertTextContains("TRAE CLI")
        rule.onNodeWithTag("agent-custom-command").performScrollTo()
            .performTextReplacement("traecli acp serve --profile \"two words\"")
        rule.runOnIdle { theme = ThemePack.TERMINAL_NOIR }
        rule.onNodeWithTag("agent-custom-word-4").assertTextEquals("two words")
        rule.onNodeWithTag("agent-custom-save").performClick()
        rule.onNodeWithTag("agent-custom-row-$id")
            .assertTextContains("traecli acp serve", substring = true)
            .performClick()
        rule.onNodeWithTag("agent-custom-delete").performClick()
        rule.onNodeWithText(s.commonCancel).performClick()
        rule.runOnIdle { assertEquals(0, host.requests.count { it.first == "custom-agent-remove" }) }
        rule.onNodeWithTag("agent-custom-row-$id").performClick()
        rule.onNodeWithTag("agent-custom-delete").performClick()
        rule.onNodeWithTag("agent-custom-confirm").performClick()
        rule.onNodeWithText(s.agentCustomEmpty).assertExists()
        rule.runOnIdle {
            assertEquals(listOf("custom-agents", "custom-agents", "custom-agent-add", "custom-agents",
                "custom-agent-remove", "custom-agents"), host.requests.map { it.first })
            val sent = host.requests[2].second.getValue("agent").jsonObject
            assertEquals(JsonPrimitive("traecli"), sent["command"])
            assertEquals(Json.parseToJsonElement("""["acp","serve","--profile","two words"]"""), sent["args"])
            assertEquals(JsonPrimitive(id), host.requests[4].second["backend"])
        }
    }

    @Test fun copilotShortcutExplainsHostSetupAndConfirmsBeforeSavingOnlyTheAcpCommand() {
        show()
        rule.onNodeWithTag("agent-custom-copilot").performScrollTo()
            .assertTextContains("Copilot Free", substring = true).performClick()
        rule.onNodeWithTag("agent-custom-copilot-guide").assertIsDisplayed()
        rule.onNodeWithText("npm install -g @github/copilot\ncopilot login").assertExists()
        rule.onNodeWithText("/user switch", substring = true).assertExists()
        rule.onNodeWithTag("agent-custom-name").assertTextContains("GitHub Copilot")
        rule.onNodeWithTag("agent-custom-command").assertTextContains("copilot --acp --stdio")
        rule.onNodeWithTag("agent-custom-save").performClick()
        rule.onNodeWithTag("agent-custom-copilot-confirm").assertIsDisplayed()
        rule.onNodeWithText(s.commonCancel).performClick()
        rule.runOnIdle { assertEquals(listOf("custom-agents"), host.requests.map { it.first }) }
        rule.onNodeWithTag("agent-custom-save").performClick()
        rule.onNodeWithTag("agent-custom-copilot-confirm").performClick()
        rule.onNodeWithTag("agent-custom-copilot").assertDoesNotExist()
        rule.onNodeWithTag("agent-custom-row-$id").performClick()
        rule.onNodeWithTag("agent-custom-copilot-guide").assertExists()
        rule.runOnIdle {
            assertEquals(listOf("custom-agents", "custom-agent-add", "custom-agents"), host.requests.map { it.first })
            assertEquals(Json.parseToJsonElement(
                """{"agent":{"label":"GitHub Copilot","command":"copilot","args":["--acp","--stdio"]}}"""
            ), host.requests[1].second)
        }
    }

    @Test fun autohandSetupOnlySavesTheVerifiedAcpArgvAndNeverRunsSetup() {
        show()
        rule.onNodeWithTag("agent-custom-autohand").performScrollTo()
            .assertTextContains("Fantail", substring = true).performClick()
        rule.onNodeWithText("npm install -g autohand-cli\nautohand --setup").assertExists()
        rule.onNodeWithTag("agent-custom-command").assertTextContains("autohand --acp")
        rule.onNodeWithTag("agent-custom-save").performClick()
        rule.onNodeWithTag("agent-custom-autohand-confirm").performClick()
        rule.onNodeWithTag("agent-custom-autohand").assertDoesNotExist()
        rule.onNodeWithTag("agent-custom-row-$id").performScrollTo().performClick()
        rule.onNodeWithTag("agent-custom-autohand-guide").assertExists()
        rule.runOnIdle {
            assertEquals(listOf("custom-agents", "custom-agent-add", "custom-agents"), host.requests.map { it.first })
            assertEquals(Json.parseToJsonElement(
                """{"agent":{"label":"Autohand Code","command":"autohand","args":["--acp"]}}"""
            ), host.requests[1].second)
        }
    }

    @Test fun junieSetupRequiresConfirmationAndRecognizesAnExistingAlternateSpelling() {
        val first = host
        show()
        rule.onNodeWithTag("agent-custom-add").performScrollTo().performClick()
        rule.onNodeWithTag("agent-custom-junie-preset").performScrollTo().performClick()
        rule.onNodeWithTag("agent-custom-junie-guide").assertExists()
        rule.onNodeWithText("/model", substring = true).assertExists()
        rule.onNodeWithTag("agent-custom-command").assertTextContains("junie --acp=true")
        rule.onNodeWithTag("agent-custom-save").performClick()
        rule.onNodeWithTag("agent-custom-junie-confirm").assertIsDisplayed()
        rule.runOnIdle {
            host = Host(Json.parseToJsonElement(
                """{"id":"$id","label":"Custom name","command":"junie","args":["--acp","true"]}"""
            ).jsonObject)
        }
        rule.onNodeWithTag("agent-custom-junie-confirm").assertDoesNotExist()
        rule.onNodeWithTag("agent-custom-junie").assertDoesNotExist()
        rule.onNodeWithTag("agent-custom-row-$id").performScrollTo().performClick()
        rule.onNodeWithTag("agent-custom-junie-guide").assertExists()
        rule.runOnIdle { assertTrue((first.requests + host.requests).all { it.first == "custom-agents" }) }
    }

    @Test fun copilotConfirmationDoesNotFollowTheUserToADifferentHost() {
        val first = host
        show()
        rule.onNodeWithTag("agent-custom-add").performClick()
        rule.onNodeWithTag("agent-custom-copilot-preset").performScrollTo().performClick()
        rule.onNodeWithTag("agent-custom-save").performClick()
        rule.onNodeWithTag("agent-custom-copilot-confirm").assertExists()
        rule.runOnIdle {
            host = Host(Json.parseToJsonElement(
                """{"id":"$id","label":"Renamed","command":"copilot","args":["--acp"]}"""
            ).jsonObject)
        }
        rule.onNodeWithTag("agent-custom-copilot-confirm").assertDoesNotExist()
        rule.onNodeWithTag("agent-custom-save").assertDoesNotExist()
        rule.onNodeWithTag("agent-custom-copilot").assertDoesNotExist()
        rule.onNodeWithTag("agent-custom-row-$id").performClick()
        rule.onNodeWithTag("agent-custom-copilot-guide").assertExists()
        rule.runOnIdle { assertTrue((first.requests + host.requests).all { it.first == "custom-agents" }) }
    }

    @Test fun returningToSameHostDiscardsBothAnAddFormAndADeleteConfirmation() {
        val a = Host(existing)
        val b = Host(existing)
        host = a
        show()
        rule.onNodeWithTag("agent-custom-add").performClick()
        rule.onNodeWithText("TRAE CLI").performScrollTo().performClick()
        rule.runOnIdle { host = b }
        rule.onNodeWithTag("agent-custom-save").assertDoesNotExist()
        rule.runOnIdle { host = a }
        rule.onNodeWithTag("agent-custom-row-$id").performClick()
        rule.onNodeWithTag("agent-custom-delete").performClick()
        rule.onNodeWithTag("agent-custom-confirm").assertExists()
        rule.runOnIdle { host = b }
        rule.onNodeWithTag("agent-custom-confirm").assertDoesNotExist()
        rule.runOnIdle { host = a }
        rule.onNodeWithTag("agent-custom-confirm").assertDoesNotExist()
        rule.runOnIdle { assertTrue((a.requests + b.requests).all { it.first == "custom-agents" }) }
    }
}

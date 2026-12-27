package io.github.kouzakiumi.dsh_pocket.agent

import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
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
    private fun show() {
        rule.setContent {
            val active = host
            DshTheme(darkTheme = false) { AgentCustomPage(active, s, { host === active }) {} }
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
        rule.onNodeWithTag("agent-custom-word-4").assertTextEquals("two words")
        rule.onNodeWithTag("agent-custom-save").performClick()
        rule.onNodeWithTag("agent-custom-row-$id").performClick()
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

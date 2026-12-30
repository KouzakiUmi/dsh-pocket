package io.github.kouzakiumi.dsh_pocket.agent

import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentChannel
import kotlin.time.Duration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class AgentKeyPageTest {
    @get:Rule val rule = createComposeRule()
    private val s = L10n.forTag("zh")

    private class Host : AgentChannel {
        var active: String? = "openai"
        var ignoreSwitch = false
        var pending: CompletableDeferred<Unit>? = null
        val writes = mutableListOf<String>()
        val rows = mutableListOf(
            Json.parseToJsonElement("""{"id":"openai","name":"OpenAI","keyTail":"1111","baseUrl":"https://api.openai.com/v1"}"""),
            Json.parseToJsonElement("""{"id":"team","name":"Team","keyTail":"2222","baseUrl":"https://example.org:8443/PRIVATE?token=HIDDEN"}"""),
        )
        override fun equals(other: Any?) = other is Host
        override fun hashCode() = 1
        override suspend fun request(op: String, args: JsonObject, timeout: Duration): JsonElement {
            if (op != "api-keys") writes += op
            when (op) {
                "api-keys" -> pending?.await()
                "api-key-use" -> if (!ignoreSwitch) active = args.getValue("keyId").jsonPrimitive.contentOrNull
                "api-key-save" -> {
                    val name = args.getValue("name").jsonPrimitive.content
                    active = agentKeyId(name)
                    rows.removeAll { it.jsonObject["id"] == JsonPrimitive(active) }
                    rows += buildJsonObject {
                        put("id", active)
                        put("name", name)
                        put("baseUrl", args.getValue("baseUrl"))
                        put("keyTail", args.getValue("key").jsonPrimitive.content.takeLast(4))
                    }
                }
                else -> error("Unexpected operation")
            }
            return buildJsonObject {
                put("backend", "codex")
                put("active", active)
                put("keys", JsonArray(rows.toList()))
            }
        }
    }

    private val current = mutableStateOf(Host(), referentialEqualityPolicy())
    private fun show(back: () -> Unit = {}) {
        rule.setContent {
            val host = current.value
            DshTheme(darkTheme = false) {
                AgentKeyPage(host, "codex", s, { current.value === host }, hostLabel = "Workstation", back = back)
            }
        }
    }

    // Account rows may be outside the composed window on a short screen or while the IME closes.
    private fun accountRow(tag: String): SemanticsNodeInteraction {
        rule.onNodeWithTag("agent-key-list").performScrollToNode(hasTestTag(tag))
        return rule.onNodeWithTag(tag).performScrollTo()
    }

    @Test fun refreshingMaskedAccountsKeepsTheSummaryInPlaceAndAllowsBack() {
        var left = false
        val host = current.value
        show { left = true }
        val summary = rule.onNodeWithTag("agent-key-summary")
        val before = summary.getUnclippedBoundsInRoot()
        val refresh = CompletableDeferred<Unit>()
        rule.runOnIdle { host.pending = refresh }
        rule.onNodeWithTag("agent-key-refresh").performClick().assertIsNotEnabled()
        assertEquals(before, summary.getUnclippedBoundsInRoot())
        rule.onNodeWithTag("agent-key-destination").assertTextContains("api.openai.com", substring = true)
        rule.onNodeWithContentDescription(s.commonBack).performClick()
        rule.runOnIdle {
            assertTrue(left)
            assertTrue(host.writes.isEmpty())
            refresh.complete(Unit)
        }
    }

    @Test fun switchRequiresAcknowledgementAndRetryOnlyReadsTheMaskedRoute() {
        val host = current.value
        host.ignoreSwitch = true
        show()
        rule.onNodeWithText("Workstation", substring = true).assertExists()
        rule.onNodeWithTag("agent-key-destination").assertTextContains("api.openai.com", substring = true)
        accountRow("agent-key-1").assertTextContains("example.org:8443", substring = true).performClick()
        rule.onNodeWithText("PRIVATE", substring = true).assertDoesNotExist()
        rule.onNodeWithTag("agent-key-use").performClick()
        rule.onNodeWithTag("agent-key-retry").assertTextContains(s.agentApiKeySwitchFailed(s.hostCardUnconfirmed))
        rule.onNodeWithTag("agent-key-summary").assertDoesNotExist()
        rule.onNodeWithTag("agent-key-retry").performClick()
        accountRow("agent-key-0").assertIsSelected()
        rule.runOnIdle { assertEquals(listOf("api-key-use"), host.writes); host.ignoreSwitch = false }
        accountRow("agent-key-1").performClick()
        rule.onNodeWithTag("agent-key-use").performClick()
        rule.onNodeWithTag("agent-key-destination").assertTextContains("example.org:8443 · API Key …2222")
        rule.onNodeWithText("HIDDEN", substring = true).assertDoesNotExist()
        accountRow("agent-key-account").performClick()
        accountRow("agent-key-account").assertIsSelected()
        rule.runOnIdle { assertNull(host.active); assertEquals(3, host.writes.size) }
    }

    @Test fun aSecondOfficialAccountGetsANewNameAndAReplacementCannotFollowAnotherHost() {
        val host = current.value
        show()
        accountRow("agent-key-add").performClick()
        rule.onNodeWithTag("agent-key-form").performScrollToNode(hasTestTag("agent-key-name"))
        rule.onNodeWithTag("agent-key-name").assertTextContains("OpenAI 2").performTextReplacement("OpenAI!")
        rule.onNodeWithTag("agent-key-save").assertIsNotEnabled()
        rule.onNodeWithTag("agent-key-name").performTextReplacement("OpenAI 2")
        rule.onNodeWithTag("agent-key-secret").performScrollTo().performTextInput("testvalue")
        rule.onNodeWithTag("agent-key-save").performClick()
        rule.onNodeWithText(s.agentApiKeysUses("OpenAI 2")).assertExists()
        rule.runOnIdle { assertEquals("openai-2", host.active); assertEquals(3, host.rows.size) }
        accountRow("agent-key-0").performClick()
        rule.onNodeWithTag("agent-key-edit").performClick()
        rule.onNodeWithTag("agent-key-form").performScrollToNode(hasTestTag("agent-key-secret"))
        rule.onNodeWithTag("agent-key-secret").performScrollTo().performTextInput("othertest")
        rule.onNodeWithTag("agent-key-save").performClick()
        rule.onNodeWithTag("agent-key-confirm-replace").assertIsDisplayed()
        rule.runOnIdle { current.value = Host() }
        rule.onNodeWithTag("agent-key-confirm-replace").assertDoesNotExist()
        rule.onNodeWithTag("agent-key-secret").assertDoesNotExist()
        rule.runOnIdle {
            assertEquals(listOf("api-key-save"), host.writes)
            assertTrue(current.value.writes.isEmpty())
        }
    }
}

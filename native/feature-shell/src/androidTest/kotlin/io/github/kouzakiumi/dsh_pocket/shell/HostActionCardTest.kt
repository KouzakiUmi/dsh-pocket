package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.AssistantChatItem
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.time.Duration
import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class HostActionCardTest {
    @get:Rule val rule = createComposeRule()

    @Test fun theHostAloneSuppliesTheTargetAndTheReceiptLocksTheCard() {
        val s = L10n.forTag("en")
        val sent = CopyOnWriteArrayList<JsonObject>()
        val host = object : DshCarrier {
            override val kind = "fixture"
            override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("unexpected link")
            override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
                val value = when (endpoint) {
                    "session/projections" -> """{"asOfSeq":9,"values":{"actionCards":{"proposals":{"one":{
                        "cardId":"one","action":"enable_official_plugin","details":{"name":"verified-target"}
                    }}}}}"""
                    "actionCards/act" -> {
                        sent.add(args)
                        """{"status":"settled","decision":{"action":"enable_official_plugin","cardId":"one","phase":"enabled"}}"""
                    }
                    else -> error("unexpected endpoint")
                }
                return DshRpcResult.Ok(Json.parseToJsonElement(value))
            }
        }
        val cards = HostActionCards(host, "current", false) { true }
        val reply = AssistantChatItem("a9", "action-card untrusted-name", "", seq = 9, messageId = "one")
        val front = androidx.compose.runtime.mutableStateOf(true)
        rule.setContent { DshTheme(darkTheme = false) { HostActionCard(s, cards, reply, interactive = front.value) { true } } }
        rule.onNodeWithText("verified-target").assertIsDisplayed()
        rule.onNodeWithText("untrusted-name").assertDoesNotExist()
        val card = rule.onNodeWithTag("host-card-one")
        val position = card.fetchSemanticsNode().boundsInRoot
        rule.runOnIdle { front.value = false }
        rule.onNodeWithTag("host-card-enable").assertIsNotEnabled()
        assertEquals(position, card.fetchSemanticsNode().boundsInRoot)
        rule.runOnIdle { front.value = true }
        rule.onNodeWithTag("host-card-enable").performClick()
        rule.onNodeWithText(s.hostCardEnabled).assertIsDisplayed()
        rule.onNodeWithTag("host-card-enable").assertDoesNotExist()
        assertEquals(Json.parseToJsonElement("""{"agentId":"current","cardId":"one","verb":"enable"}"""), sent.single())
    }
}

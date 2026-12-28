package io.github.kouzakiumi.dsh_pocket.agent

import androidx.compose.runtime.*
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import io.github.kouzakiumi.dsh_pocket.chat.ChatComposerTags
import io.github.kouzakiumi.dsh_pocket.chat.ChatScreenTags
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class ChildPromptScreenTest {
    @get:Rule val rule = createComposeRule()
    private val s = L10n.forTag("zh")
    private val prompts = CopyOnWriteArrayList<JsonObject>()
    private val opened = AtomicInteger()
    private val drafts = ChildDrafts()
    @Volatile private var disconnect: (() -> Unit)? = null
    @Volatile private var loseReply = false
    @Volatile private var running = false
    @Volatile private var echo: String? = null
    private val carrier = object : DshCarrier {
        override val kind = "fixture"
        override val hostVersion = "0.3.0"
        override fun allowsEndpoint(endpoint: String) = endpoint != "session/control"
        override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
            if (endpoint == "session/projections") return DshRpcResult.Ok(Json.parseToJsonElement(
                """{"values":{"agentTeam":{"enabled":true},"subagentCatalog":[{"id":"child","mode":"continuable"}]}}"""))
            if (endpoint == "session/list") return DshRpcResult.Ok(Json.parseToJsonElement(
                """{"items":[{"sessionId":"root"},{"sessionId":"child","origin":"subagent",
                    "parentSessionId":"root","projections":{"values":{"subagent":{"mode":"continuable"}}}}]}"""))
            check(endpoint == "subagents/prompt")
            prompts += args.getValue("request").jsonObject
            if (loseReply) throw DshCarrierLostException("test")
            return DshRpcResult.Ok(JsonObject(emptyMap()))
        }
        override suspend fun openLink(options: DshMuxOptions) = object : DshMuxLink {
            lateinit var emit: DshMuxFrameHandler
            override fun start(onFrame: DshMuxFrameHandler, onLost: DshMuxLossHandler) {
                emit = onFrame
                disconnect = { onLost(DshCarrierLostException("test"), null) }
            }
            override fun open(streamId: String, endpoint: String, payload: JsonObject) {
                check(endpoint == "session/follow")
                opened.incrementAndGet()
                val row = if (running) """{"event":{"type":"turn/start","seq":0,"data":{}}}""" else echo?.let {
                    """{"event":{"type":"user/message","seq":0,"data":{"role":"user",
                      "source":{"kind":"user","rpcId":"$it"},"content":[{"type":"text","text":"echo"}]}}}"""
                }.orEmpty()
                emit(buildJsonObject {
                    put("type", "item")
                    put("streamId", streamId)
                    put("value", Json.parseToJsonElement("""{"type":"snapshot","cursor":0,"records":[$row],
                        "header":{"id":"child","origin":"subagent","parentSession":"root"}}"""))
                })
            }
            override fun sendItem(streamId: String, value: JsonElement?) = error("unexpected uplink")
            override fun endUplink(streamId: String) = error("unexpected uplink")
            override fun cancel(streamId: String) {}
            override suspend fun close(code: Int, reason: String) {}
        }
    }
    private var visit by mutableIntStateOf(0)
    private var mode by mutableStateOf("continuable")
    private var visible by mutableStateOf(true)
    private fun show() {
        rule.setContent {
            DshTheme(darkTheme = false) {
                if (visible) key(visit) {
                    val member = TeamMember("child", "Review", false, "active", null, false, null, null, mode)
                    ChildPromptScreen(carrier, "root", member, s, load = { null }, onBack = {},
                        current = { true }, drafts = drafts)
                }
            }
        }
    }
    private fun waitForGrant() {
        rule.waitUntil(5_000) {
            rule.onAllNodes(hasTestTag("child-grant") and isEnabled()).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test fun teamDestinationRequiresAVisitGrantAndReturnsDirectlyToTheRoot() {
        val address = SubagentNode("root", "child", "Review", null, "continuable", 0, false, null, teamMember = true)
        rule.setContent {
            DshTheme(darkTheme = false) {
                if (visible) TeamMemberVisit(carrier, "root", address, s, { visible }, drafts) { visible = false }
                else androidx.compose.material3.Text("root chat")
            }
        }
        waitForGrant()
        rule.onNodeWithTag(ChatScreenTags.TopBar).assertExists()
        rule.onNodeWithTag("child-grant").assertIsNotSelected().performClick()
        rule.onNodeWithTag(ChatComposerTags.Field).performTextInput("continue review")
        rule.onNodeWithTag(ChatComposerTags.Primary).performClick()
        rule.waitUntil(5_000) { prompts.size == 1 }
        assertEquals("child", prompts.single().text("childSessionId"))
        rule.onNodeWithTag(ChatScreenTags.Back).performClick()
        rule.onNodeWithText("root chat").assertExists()
        rule.onNodeWithTag("agent-team").assertDoesNotExist()
        rule.onNodeWithTag("child-grant").assertDoesNotExist()
    }

    @Test fun runningChildMenuNeedsTheVisitGrantAndOnlyOffersItsTwoDeliveryModes() {
        running = true
        show()
        waitForGrant()
        rule.onNodeWithTag("child-grant").performClick()
        rule.onNodeWithTag(ChatComposerTags.Field).performTextInput("later")
        rule.onNodeWithTag(ChatComposerTags.Primary).performSemanticsAction(SemanticsActions.OnLongClick)
        rule.onNodeWithTag("send-mode-interrupt").assertDoesNotExist()
        rule.onNodeWithTag("send-mode-steer").assertExists()
        rule.onNodeWithTag("send-mode-queue").performClick()
        rule.waitUntil(5_000) { prompts.size == 1 }
        assertEquals("queue", prompts.single()["delivery"]!!.jsonPrimitive.content)
        assertEquals("child", prompts.single()["childSessionId"]!!.jsonPrimitive.content)
        assertEquals(1, opened.get())
    }

    @Test fun interruptedFollowKeepsTextButRequestsAnotherGrant() {
        show()
        waitForGrant()
        rule.onNodeWithTag("child-grant").performClick()
        rule.onNodeWithTag(ChatComposerTags.Field).performTextInput("still here")
        rule.runOnIdle { checkNotNull(disconnect).invoke() }
        rule.waitUntil(5_000) { rule.onAllNodesWithText(s.commonRetry).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("child-grant").assertIsNotEnabled().assertIsNotSelected()
        rule.onNodeWithTag(ChatComposerTags.Field).assertTextContains("still here")
        rule.onNodeWithTag(ChatComposerTags.Primary).assertIsNotEnabled()
        rule.onNodeWithText(s.commonRetry).performClick()
        waitForGrant()
        rule.onNodeWithTag("child-grant").assertIsNotSelected()
        rule.onNodeWithTag(ChatComposerTags.Field).assertTextContains("still here")
        assertTrue(prompts.isEmpty())
    }

    @Test fun reconnectTwiceThenLeaveAndReopenNeverRestoresAGrant() {
        show()
        waitForGrant()
        repeat(2) { index ->
            rule.onNodeWithTag("child-grant").assertIsNotSelected().performClick()
            if (index == 0) rule.onNodeWithTag(ChatComposerTags.Field).performTextInput("keep me")
            val oldDisconnect = rule.runOnIdle { checkNotNull(disconnect) }
            rule.runOnIdle { oldDisconnect() }
            rule.waitUntil(5_000) { rule.onAllNodesWithText(s.commonRetry).fetchSemanticsNodes().isNotEmpty() }
            rule.onNodeWithTag(ChatComposerTags.Primary).assertIsNotEnabled()
            rule.onNodeWithText(s.commonRetry).performClick()
            waitForGrant()
            rule.runOnIdle { oldDisconnect() }
            rule.onNodeWithTag("child-grant").assertIsEnabled().assertIsNotSelected()
            rule.onNodeWithTag(ChatComposerTags.Field).assertTextContains("keep me")
            rule.onNodeWithTag(ChatComposerTags.Primary).assertIsNotEnabled()
        }
        rule.runOnIdle { visible = false }
        rule.onNodeWithTag(ChatComposerTags.Field).assertDoesNotExist()
        rule.runOnIdle { visible = true }
        waitForGrant()
        rule.onNodeWithTag("child-grant").assertIsNotSelected()
        rule.onNodeWithTag(ChatComposerTags.Field).assertTextContains("keep me")
        assertEquals(4, opened.get())
        assertTrue(prompts.isEmpty())
    }

    @Test fun lostReceiptSurvivesVisitsAndAnEchoSettlesTheOriginalRequest() {
        loseReply = true
        show()
        for (index in 0..1) {
            waitForGrant()
            rule.onNodeWithTag("child-grant").assertIsNotSelected().performClick()
            val input = rule.onNodeWithTag(ChatComposerTags.Field)
            if (index == 0) input.performTextInput("only once") else input.assertTextContains("only once")
            rule.onNodeWithTag(ChatComposerTags.Primary).performClick()
            rule.waitUntil(5_000) {
                prompts.size == index + 1 &&
                    rule.onAllNodesWithText(s.chatTimelineReceiptUnknown).fetchSemanticsNodes().isNotEmpty()
            }
            rule.runOnIdle {
                if (index == 1) echo = prompts.first().text("requestId")
                visit++
            }
            rule.waitUntil(5_000) { opened.get() == index + 2 }
        }
        waitForGrant()
        assertEquals(prompts.first().text("requestId"), prompts.last().text("requestId"))
        rule.onNodeWithText("echo").assertExists()
        rule.onNodeWithText("only once").assertDoesNotExist()
        rule.onNodeWithText(s.chatTimelineReceiptUnknown).assertDoesNotExist()
        rule.onNodeWithTag("child-grant").assertIsNotSelected()
        assertEquals(2, prompts.size)
    }

    @Test fun grantIsOffOnArrivalAndCannotCarryToTheNextVisit() {
        show()
        waitForGrant()
        rule.onNodeWithTag("child-grant").assertIsNotSelected().performClick()
        rule.onNodeWithTag(ChatComposerTags.Field).performTextInput("continue review")
        rule.onNodeWithTag(ChatComposerTags.Primary).performClick()
        rule.waitUntil(5_000) { prompts.size == 1 }
        assertEquals("child", prompts.single().text("childSessionId"))
        assertEquals("queue", prompts.single().text("delivery"))
        rule.runOnIdle { visit++ }
        rule.waitUntil(5_000) { opened.get() == 2 }
        waitForGrant()
        rule.onNodeWithTag("child-grant").assertIsNotSelected()
        rule.onNodeWithTag(ChatComposerTags.Primary).assertIsNotEnabled()
        assertEquals(1, prompts.size)
    }

    @Test fun unknownAndOneShotMembersHaveOnlyTheSnapshotReader() {
        mode = "one-shot"
        show()
        rule.onNodeWithTag("child-grant").assertDoesNotExist()
        rule.onNodeWithTag(ChatComposerTags.Field).assertDoesNotExist()
        rule.runOnIdle { mode = "unknown" }
        rule.onNodeWithTag("child-grant").assertDoesNotExist()
        rule.onNodeWithTag(ChatComposerTags.Field).assertDoesNotExist()
        assertEquals(0, opened.get())
        assertTrue(prompts.isEmpty())
    }
}

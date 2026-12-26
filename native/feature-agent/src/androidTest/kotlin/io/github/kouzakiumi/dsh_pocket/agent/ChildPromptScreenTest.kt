package io.github.kouzakiumi.dsh_pocket.agent

import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import io.github.kouzakiumi.dsh_pocket.chat.ChatComposerTags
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
    private val carrier = object : DshCarrier {
        override val kind = "fixture"
        override val hostVersion = "0.3.0"
        override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
            if (endpoint == "session/list") return DshRpcResult.Ok(Json.parseToJsonElement(
                """{"items":[{"sessionId":"root"},{"sessionId":"child","origin":"subagent",
                    "parentSessionId":"root","projections":{"values":{"subagent":{"mode":"continuable"}}}}]}"""))
            check(endpoint == "subagents/prompt")
            prompts += args.getValue("request").jsonObject
            return DshRpcResult.Ok(JsonObject(emptyMap()))
        }
        override suspend fun openLink(options: DshMuxOptions) = object : DshMuxLink {
            lateinit var emit: DshMuxFrameHandler
            override fun start(onFrame: DshMuxFrameHandler, onLost: DshMuxLossHandler) { emit = onFrame }
            override fun open(streamId: String, endpoint: String, payload: JsonObject) {
                check(endpoint == "session/follow")
                opened.incrementAndGet()
                emit(buildJsonObject {
                    put("type", "item")
                    put("streamId", streamId)
                    put("value", Json.parseToJsonElement("""{"type":"snapshot","cursor":0,"records":[],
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
    private fun show() {
        rule.setContent {
            DshTheme(darkTheme = false) {
                key(visit) {
                    val member = TeamMember("child", "Review", false, "active", null, false, null, null, mode)
                    ChildPreview(carrier, "root", member, s, load = { emptyList() }, onBack = {}, current = { true })
                }
            }
        }
    }
    private fun waitForGrant() {
        rule.waitUntil(5_000) { rule.onAllNodesWithTag("child-grant").fetchSemanticsNodes().isNotEmpty() }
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

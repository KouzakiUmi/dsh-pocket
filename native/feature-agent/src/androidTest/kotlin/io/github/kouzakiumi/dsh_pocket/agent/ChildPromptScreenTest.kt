package io.github.kouzakiumi.dsh_pocket.agent

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import io.github.kouzakiumi.dsh_pocket.chat.ChatComposerTags
import io.github.kouzakiumi.dsh_pocket.chat.ChatModelSheetTags
import io.github.kouzakiumi.dsh_pocket.chat.ChatPanelLayer
import io.github.kouzakiumi.dsh_pocket.chat.ChatPanelSlide
import io.github.kouzakiumi.dsh_pocket.chat.ChatScreenTags
import io.github.kouzakiumi.dsh_pocket.chat.ChatTimelineState
import io.github.kouzakiumi.dsh_pocket.chat.rememberChatTimelineState
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.UserChatItem
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class ChildPromptScreenTest {
    // ChildPrompt uses flowOn(Dispatchers.Default); keep collection on the test dispatcher so
    // a background emission cannot write Compose state concurrently and corrupt the SlotTable.
    @get:Rule val rule = createComposeRule(effectContext = StandardTestDispatcher())
    private val s = L10n.forTag("zh")
    private val prompts = CopyOnWriteArrayList<JsonObject>()
    private val opened = AtomicInteger()
    private val drafts = ChildDrafts()
    @Volatile private var disconnect: (() -> Unit)? = null
    @Volatile private var loseReply = false
    @Volatile private var running = false
    @Volatile private var echo: String? = null
    private val modelChanges = CopyOnWriteArrayList<JsonObject>()
    private val firstModelReply = CompletableDeferred<Unit>()
    private val carrier = object : DshCarrier {
        override val kind = "fixture"
        override val hostVersion = "0.3.0"
        override fun allowsEndpoint(endpoint: String) = endpoint != "session/control"
        override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
            if (endpoint == "models/catalog") return DshRpcResult.Ok(Json.parseToJsonElement(
                """{"groups":[{"id":"provider","models":[{"id":"fast"},{"id":"other"}]}]}"""))
            if (endpoint == "subagents/selectModelByUser") {
                modelChanges.add(args.getValue("request").jsonObject)
                if (modelChanges.size == 1) {
                    firstModelReply.await()
                    return DshRpcResult.Error(DshRemoteException("model/unavailable", "unavailable"))
                }
                return DshRpcResult.Ok(Json.parseToJsonElement("""{"selected":{"provider":"provider","model":"other"}}"""))
            }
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

    @Test fun slowChildModelSelectionLeavesTheEditorAndGrantInPlaceEvenAfterRefusal() {
        show()
        waitForGrant()
        val grant = rule.onNodeWithTag("child-grant")
        grant.performClick()
        val picker = rule.onNodeWithTag("child-model-open")
        fun choose(id: String) {
            picker.assertIsEnabled().performClick()
            val row = ChatModelSheetTags.modelRow("provider", id)
            rule.waitUntil(5_000) { rule.onAllNodesWithTag(row).fetchSemanticsNodes().isNotEmpty() }
            rule.onNodeWithTag(row).performClick()
        }
        try {
            choose("fast")
            rule.waitUntil(5_000) { modelChanges.size == 1 }
            rule.onNodeWithTag(ChatModelSheetTags.Sheet).assertDoesNotExist()
            rule.onNodeWithTag("child-model-failed").assertDoesNotExist()
            picker.assertIsNotEnabled()
            rule.onNodeWithTag(ChatComposerTags.Field).performTextInput("still writing")
            rule.onNodeWithTag(ChatComposerTags.Primary).assertIsNotEnabled()
            grant.assertIsSelected()
            assertEquals("child", modelChanges.single().text("childSessionId"))
        } finally {
            firstModelReply.complete(Unit)
        }
        rule.waitUntil(5_000) {
            rule.onAllNodesWithTag("child-model-failed").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag("child-model-failed").assertExists()
        rule.onNodeWithTag(ChatComposerTags.Field).assertTextContains("still writing")
        grant.assertIsSelected()
        rule.onNodeWithTag(ChatComposerTags.Primary).assertIsEnabled()
        choose("other")
        rule.waitUntil(5_000) { modelChanges.size == 2 }
        val selected = hasTestTag("child-model-open") and isEnabled() and hasText("other")
        rule.waitUntil(5_000) {
            rule.onAllNodes(selected).fetchSemanticsNodes().isNotEmpty() &&
                rule.onAllNodesWithTag("child-model-failed").fetchSemanticsNodes().isEmpty() &&
                rule.onAllNodesWithTag(ChatModelSheetTags.Sheet).fetchSemanticsNodes().isEmpty()
        }
        picker.assertIsEnabled().assertTextContains("other")
        rule.onNodeWithTag("child-model-failed").assertDoesNotExist()
        rule.onNodeWithTag(ChatModelSheetTags.Sheet).assertDoesNotExist()
        assertEquals(listOf("fast", "other"), modelChanges.map { it.text("model") })
        assertTrue(prompts.isEmpty())
    }

    @Test fun childHistoryAtTheButtonHeightBoundaryKeepsItsViewportAndReadingAnchor() {
        var height by mutableStateOf(400.dp)
        var first by mutableIntStateOf(21)
        val window = ChildWindow(21, 23)
        val page = CompletableDeferred<Unit>()
        val loads = mutableListOf<ChildWindow>()
        lateinit var timeline: ChatTimelineState
        lateinit var density: Density
        rule.setContent {
            DshTheme(darkTheme = false) {
                density = LocalDensity.current
                timeline = rememberChatTimelineState()
                Column(Modifier.height(height)) {
                    val rows = (first..23).map { UserChatItem(it, 0, "row $it", emptyList(), emptyList()) }
                    ChildTimeline(s, rows, window.takeIf { first == 21 }, timeline) {
                        loads += it
                        page.await()
                        first = 1
                    }
                }
            }
        }
        val boundary = rule.runOnIdle {
            val layout = timeline.listState.layoutInfo
            val rows = layout.visibleItemsInfo
            assertEquals(4, rows.size)
            // Without the button the first message fits in part. Subtracting its full
            // height from the viewport would push that message entirely out of view.
            val tail = rows.drop(2).sumOf { it.size } + layout.beforeContentPadding + layout.afterContentPadding
            val px = tail + rows.first().size / 2
            height = with(density) { px.toDp() }
            px
        }
        rule.onNodeWithText("row 23").assertIsDisplayed()
        repeat(3) {
            rule.mainClock.advanceTimeByFrame()
            rule.runOnIdle {
                assertEquals(boundary, timeline.listState.layoutInfo.viewportSize.height)
                assertTrue(timeline.pinned)
                assertFalse(timeline.listState.canScrollForward)
            }
        }
        rule.onNodeWithTag("chat_timeline").performScrollToIndex(0)
        rule.waitUntil(5_000) {
            rule.runOnIdle { !timeline.pinned && timeline.listState.firstVisibleItemIndex == 0 }
        }
        fun anchor() = rule.runOnIdle {
            assertFalse(timeline.pinned)
            assertEquals(boundary, timeline.listState.layoutInfo.viewportSize.height)
            timeline.listState.layoutInfo.visibleItemsInfo.single { it.key == "u21" }.offset
        }
        val top = anchor()
        rule.onNodeWithTag("child-history").assertIsDisplayed().assertHasClickAction().performClick()
        rule.waitUntil(5_000) { rule.runOnIdle { loads.size == 1 } }
        assertEquals(top, anchor())
        rule.runOnIdle {
            assertEquals(listOf(window), loads)
            page.complete(Unit)
        }
        // The loading indicator replaces the button before the new page is laid out.
        rule.waitUntil(5_000) {
            rule.runOnIdle { first == 1 && timeline.listState.layoutInfo.totalItemsCount == window.through }
        }
        assertEquals(top, anchor())
        rule.onNodeWithTag("chat_timeline").performScrollToIndex(0)
        rule.waitUntil(5_000) {
            rule.onNodeWithText("row 1").isDisplayed() &&
                rule.onAllNodesWithTag("child-history").fetchSemanticsNodes().isEmpty()
        }
        rule.onNodeWithText("row 1").assertIsDisplayed()
        rule.onNodeWithTag("child-history").assertDoesNotExist()
    }

    @Test fun emptyChildWithEarlierEventsCanRetryWithoutLeavingTheConversation() {
        val window = ChildWindow(3, 5)
        var attempts = 0
        rule.setContent {
            DshTheme(darkTheme = false) {
                Column {
                    ChildTimeline(s, emptyList(), window) {
                        attempts++
                        error("offline")
                    }
                }
            }
        }
        rule.onNodeWithText(s.chatTimelineChronicleEmpty).assertIsDisplayed()
        rule.onNodeWithTag("child-history").performClick()
        rule.onNodeWithTag(AgentActivityTags.Retry).assertIsDisplayed().performClick()
        rule.runOnIdle { assertEquals(2, attempts) }
    }

    @Test fun teamDestinationRequiresAVisitGrantAndReturnsDirectlyToTheRoot() {
        val address = SubagentNode("root", "child", "Review", null, "continuable", 0, false, null, teamMember = true)
        rule.setContent {
            DshTheme(darkTheme = false) {
                if (visible) TeamMemberVisit(carrier, "root", address, s, { visible }, drafts, back = { visible = false })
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

    private fun verifyQuickPanel(childMode: String) {
        var panel: ChatPanelSlide? = null
        rule.setContent {
            DshTheme(darkTheme = false) {
                val member = TeamMember("child", "Review", false, "active", null, false, null, null, childMode)
                ChildPromptScreen(
                    carrier, "root", member, s, load = { null }, onBack = {}, current = { true }, drafts = drafts,
                    quickPanelEnabled = true,
                    quickPanel = { slide ->
                        SideEffect { panel = slide }
                        ChatPanelLayer(slide, s.commonClose, "subagent-panel-layer", "subagent-quick-panel") {
                            TextButton(slide::close, Modifier.testTag("subagent-panel-close")) {
                                Text(s.commonClose)
                            }
                        }
                    },
                )
            }
        }
        fun waitForOpenPanel() {
            rule.waitUntil(5_000) {
                rule.runOnIdle { panel?.fraction == 1f } &&
                    rule.onNodeWithTag("subagent-quick-panel").isDisplayed()
            }
        }
        if (childMode == "continuable") waitForGrant()
        rule.onNodeWithTag("subagent-quick-panel").assertDoesNotExist()
        rule.onNodeWithText("Review").performClick()
        waitForOpenPanel()
        rule.onNodeWithTag("subagent-quick-panel").assertIsDisplayed()
        rule.onNodeWithTag("subagent-panel-close").performClick()
        rule.waitUntil(5_000) {
            rule.onAllNodesWithTag("subagent-quick-panel").fetchSemanticsNodes().isEmpty()
        }
        rule.onNodeWithTag("agent-team-conversation").performTouchInput {
            swipe(start = Offset(width * 0.9f, height * 0.5f), end = Offset(width * 0.2f, height * 0.5f))
        }
        waitForOpenPanel()
        rule.onNodeWithTag("subagent-quick-panel").assertIsDisplayed()
        rule.onNodeWithTag("subagent-panel-close").performClick()
        rule.waitUntil(5_000) {
            rule.onAllNodesWithTag("subagent-quick-panel").fetchSemanticsNodes().isEmpty()
        }
    }

    @Test fun quickPanelOpensViaTitleTapAndLeftSwipeForContinuableSubagent() {
        verifyQuickPanel("continuable")
    }

    @Test fun quickPanelOpensViaTitleTapAndLeftSwipeForOneShotSubagent() {
        verifyQuickPanel("one-shot")
    }
}

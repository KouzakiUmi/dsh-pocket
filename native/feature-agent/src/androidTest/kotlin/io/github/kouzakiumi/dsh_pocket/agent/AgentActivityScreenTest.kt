package io.github.kouzakiumi.dsh_pocket.agent

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.text.AnnotatedString
import io.github.kouzakiumi.dsh_pocket.chat.ChatComposerTags
import io.github.kouzakiumi.dsh_pocket.chat.ChatPreferences
import io.github.kouzakiumi.dsh_pocket.chat.ChatScreenTags
import io.github.kouzakiumi.dsh_pocket.chat.LocalChatPreferences
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentBackendInfo
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentChannel
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentOperations
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentPush
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshMuxFrameHandler
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshMuxLink
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshMuxLossHandler
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshMuxOptions
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRpcResult
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshTransportException
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.time.Duration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** Use the route's controller and actions with only the Host replaced. */
internal class AgentTestHost : AgentChannel {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val pushes = MutableSharedFlow<AgentPush>(extraBufferCapacity = 32)
    val requests = mutableListOf<Pair<String, JsonObject>>()
    val replies = mutableMapOf<String, suspend () -> String>()
    val controller = AgentController(AgentOperations(this), pushes, scope, "zh")

    override suspend fun request(op: String, args: JsonObject, timeout: Duration): JsonElement {
        requests += op to args
        return Json.parseToJsonElement(replies[op]?.invoke() ?: "{}")
    }

    fun open(events: String, capabilities: String) {
        replies["open"] = {
            """{"key":"claude/s","backendId":"claude","sessionId":"s","capabilities":{$capabilities},"events":[$events]}"""
        }
        controller.startNew("claude")
    }

    fun emit(event: String, key: String = "claude/s") {
        check(pushes.tryEmit(AgentPush.Events(key, listOf(Json.parseToJsonElement(event).jsonObject))))
    }

    fun close() = scope.cancel()
}

class AgentActivityScreenTest {
    @get:Rule val compose = createComposeRule()
    private val host = AgentTestHost()
    private val strings = L10n.of(L10nLocale.Zh)
    private val task = """{"type":"task.start","taskId":"t","description":"watch"}"""
    private val lane = """{"type":"subagent.start","agentId":"a","parentCallId":"call","description":"investigate"}"""
    private val question = """{"type":"question.request","request":{"requestId":"q","questions":[{"question":"Which?"}]}}"""

    @After fun close() = host.close()

    private fun show(events: String, capabilities: String) {
        compose.setContent {
            DshTheme(darkTheme = false) {
                val controller = host.controller
                val state by controller.state.collectAsState()
                AgentScreen(state, strings, controller.actions {})
            }
        }
        compose.runOnIdle { host.open(events, capabilities) }
    }

    private fun node(tag: String) = compose.onNodeWithTag(tag)
    private fun click(tag: String) {
        val button = node(tag)
        when (tag) {
            AgentActivityTags.Expand, AgentActivityTags.Compact, AgentActivityTags.Queue, AgentActivityTags.Tasks,
            AgentActivityTags.Lanes, AgentActivityTags.Usage -> button.performScrollTo()
        }
        button.performClick()
    }
    private fun confirm() = compose.onNode(
        hasText(strings.commonStop) and hasAnyAncestor(hasTestTag(AgentActivityTags.Confirm)),
    )
    private fun calls(op: String) = compose.runOnIdle { host.requests.filter { it.first == op }.map { it.second } }

    private fun promptMenu() = node("chat_item-u1-bubble").performScrollTo()
        .performSemanticsAction(SemanticsActions.OnLongClick)

    @Test fun editAfterAnErrorHoldsTheOtherDraftAndOnlyRestoresThePrompt() {
        show("""{"type":"user.message","id":"m","text":"original"},
            {"type":"turn.start"},{"type":"turn.end","reason":{"kind":"error","message":"401"}}""", "")
        promptMenu()
        node("chat_item-u1-quote").performScrollTo().performClick()
        node(ChatComposerTags.Field).performTextInput("next idea")
        promptMenu()
        node("chat_item-u1-edit").assertTextContains(strings.chatRestoreDraft).performScrollTo().performClick()
        node(ChatComposerTags.Field).assertTextContains("original")
        node("agent-held").assertExists()
        compose.runOnIdle {
            val chat = checkNotNull(host.controller.state.value.chat)
            val saved = host.controller.outbox.shown(chat).single()
            assertEquals("next idea", saved.input.text)
            assertEquals("original", saved.input.quote)
            assertEquals(DeliveryPhase.Saved, saved.phase)
            assertEquals(null, host.controller.composerDrafts.editor(chat).quote.value)
        }
        node("chat_item-u1-bubble").assertExists()
        assertEquals(0, calls("submit").size)
        assertEquals(0, calls("fork").size)
    }

    @Test fun fullDraftShelfLeavesTheOriginalComposerIntact() {
        show("""{"type":"user.message","text":"old"}""", "")
        node(ChatComposerTags.Field).performTextInput("keep")
        compose.runOnIdle {
            val chat = checkNotNull(host.controller.state.value.chat)
            repeat(30) { check(host.controller.outbox.add(DeliveryRow(chat.storageKey, AgentInput("held $it")))) }
        }
        promptMenu()
        node("chat_item-u1-edit").performScrollTo().performClick()
        compose.onNodeWithText(strings.chatHoldFull).assertExists()
        node(ChatComposerTags.Field).assertTextContains("keep")
        assertEquals(0, calls("submit").size)
    }

    @Test fun anEditMenuCannotReuseAReplacedPromptOrDropItsFile() {
        show("""{"type":"user.message","id":"m","text":"old"}""", "")
        promptMenu()
        val stale = checkNotNull(node("chat_item-u1-edit").fetchSemanticsNode().config[SemanticsActions.OnClick].action)
        compose.runOnIdle { host.emit("""{"type":"user.message","id":"m","text":"read\n\nAttached file: /tmp/note"}""") }
        compose.runOnIdle { stale() }
        node(ChatComposerTags.Field).assertTextContains("")
        promptMenu()
        node("chat_item-u1-edit").assertDoesNotExist()
        assertEquals(0, calls("submit").size)
    }

    @Test fun teamLeadReturnsToRootWithoutOpeningAChild() {
        val carrier = TestTeamCarrier()
        var closed = 0
        compose.setContent {
            DshTheme(darkTheme = false) {
                AgentTeamPage(carrier, "root", strings, onBack = { closed++ }, current = { true },
                    onOpenSubagent = { error("lead isn't a child") })
            }
        }
        node("agent-team-disable").assertDoesNotExist()
        click("agent-team-member-root")
        assertEquals(1, closed)
        assertEquals(0, carrier.calls.count { it == "session/follow" })
    }

    @Test fun rosterOnlyDispatchesAnAddressAndTheDestinationReturnsToRootNotTheMenu() {
        val carrier = TestTeamCarrier()
        var opened by mutableStateOf<SubagentNode?>(null)
        var menu by mutableStateOf(true)
        compose.setContent {
            DshTheme(darkTheme = false) {
                val address = opened
                when {
                    menu -> AgentTeamPage(carrier, "root", strings, onBack = { menu = false }, current = { menu },
                        onOpenSubagent = { opened = it; menu = false })
                    address != null -> TeamMemberVisit(carrier, "root", address, strings,
                        current = { opened === address }, drafts = null, back = { opened = null })
                    else -> androidx.compose.material3.Text("root chat")
                }
            }
        }
        click("agent-team-member-child")
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("chat_timeline").fetchSemanticsNodes().isNotEmpty() }
        assertEquals("root", opened?.parent)
        assertEquals(true, opened?.teamMember)
        node("agent-team").assertDoesNotExist()
        node(ChatScreenTags.TopBar).assertExists()
        compose.onNodeWithText("a member prompt").assertExists()
        node(ChatComposerTags.Field).assertDoesNotExist()
        click(ChatScreenTags.Back)
        compose.onNodeWithText("root chat").assertExists()
        node("agent-team-conversation").assertDoesNotExist()
        node("agent-team-member-child").assertDoesNotExist()
        assertEquals(2, carrier.calls.count { it == "session/projections" })
        assertEquals(1, carrier.calls.count { it == "session/follow" })
    }

    @Test fun destinationKeepsTheChildAcrossTaskChangesButLeavesOnRemoval() {
        val carrier = TestTeamCarrier(control = true)
        val address = SubagentNode("root", "child", "Review", null, "unknown", 0, false, null, teamMember = true)
        var active by mutableStateOf(true)
        compose.setContent {
            DshTheme(darkTheme = false) {
                if (active) TeamMemberVisit(carrier, "root", address, strings, { active }, null, back = { active = false })
            }
        }
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("chat_timeline").fetchSemanticsNodes().isNotEmpty() }
        compose.runOnIdle {
            carrier.push("""{"type":"projection","sessionId":"root","seq":2,"changes":[
                {"key":"subagentCatalog","val":[{"id":"child","mode":"continuable"},{"id":"new","mode":"continuable"}]},
                {"key":"agentTeam","val":{"enabled":true,"tasks":[{"id":"t1","subject":"new task"}]}}]}""")
        }
        compose.onNodeWithText("a member prompt").assertExists()
        assertEquals(1, carrier.calls.count { it == "session/follow" })
        compose.runOnIdle {
            carrier.push("""{"type":"projection","sessionId":"root","seq":3,"key":"subagentCatalog","value":[]}""")
        }
        compose.waitUntil(5_000) { !active }
        node("agent-team-conversation").assertDoesNotExist()
        assertEquals(1, carrier.calls.count { it == "session/control" })
    }

    @Test fun wrongRootNeverStartsATeamOrChildRead() {
        val carrier = TestTeamCarrier()
        val address = SubagentNode("other", "child", "Review", null, "continuable", 0, false, null, teamMember = true)
        var closed = 0
        compose.setContent {
            DshTheme(darkTheme = false) {
                TeamMemberVisit(carrier, "root", address, strings, { true }, null, back = { closed++ })
            }
        }
        compose.runOnIdle { assertEquals(1, closed); assertEquals(emptyList<String>(), carrier.calls.toList()) }
    }

    @Test fun rosterAndTasksStillRefreshWithoutOpeningAChildReader() {
        val carrier = TestTeamCarrier(control = true)
        compose.setContent {
            DshTheme(darkTheme = false) {
                AgentTeamPage(carrier, "root", strings, onBack = {}, current = { true }, onOpenSubagent = {})
            }
        }
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("agent-team-member-child").fetchSemanticsNodes().isNotEmpty() }
        compose.runOnIdle {
            carrier.push("""{"type":"projection","sessionId":"root","seq":2,"changes":[
                {"key":"subagentCatalog","val":[{"id":"child","mode":"continuable"},{"id":"new","mode":"continuable"}]},
                {"key":"agentTeam","val":{"enabled":true,"tasks":[{"id":"t1","subject":"new task"}]}}]}""")
        }
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("agent-team-member-new").fetchSemanticsNodes().isNotEmpty() }
        click("agent-team-Tasks")
        compose.onNodeWithText("new task").assertExists()
        assertEquals(1, carrier.calls.count { it == "session/control" })
        assertEquals(0, carrier.calls.count { it == "session/follow" })
    }

    @Test fun treeAndDelegationsAreSeparateCardsAndAStaleTapCannotOpenAnotherChild() {
        val child = SubagentNode("root", "child", "Review", null, "continuable", 0, false, "test", provider = "Work")
        var rows by mutableStateOf(listOf(child))
        val opened = mutableListOf<SubagentNode>()
        compose.setContent {
            DshTheme(darkTheme = false) {
                SubagentSections(rows, strings, { true }, { opened += it }) { androidx.compose.material3.Text("delegated") }
            }
        }
        node("subagent-tree").assertExists()
        compose.onNodeWithText("Work · test", substring = true).assertExists()
        node("subagent-delegations").assertExists()
        compose.onNodeWithText(strings.hubSessionDelegations).assertExists()
        val stale = checkNotNull(node("subagent-child").fetchSemanticsNode().config[SemanticsActions.OnClick].action)
        click("subagent-child")
        node("agent-team-conversation").assertDoesNotExist()
        compose.runOnIdle { rows = listOf(child.copy(mode = "one-shot")) }
        compose.runOnIdle { stale() }
        assertEquals(listOf(child), opened)
        compose.runOnIdle { rows = emptyList() }
        node("subagent-tree").assertDoesNotExist()
        node("subagent-delegations").assertExists()
        compose.onNodeWithText(strings.hubSessionDelegations).assertDoesNotExist()
    }

    @Test fun stallStopIsInlineAndExpiresOnProgressAndWhileCancelling() {
        val controller = host.controller
        val warning = """{"type":"notice","key":"codex-model-stalled","level":"warning","text":"Waiting"}"""
        val pending = CompletableDeferred<String>()
        host.replies["open"] = {
            """{"key":"codex/s","backendId":"codex","sessionId":"s","instanceId":"p","activeTurn":{"turnToken":7},
                "capabilities":{},"events":[{"type":"turn.start","turn":1},$warning]}"""
        }
        host.replies["cancel"] = { pending.await() }
        var current = true
        compose.setContent {
            DshTheme(darkTheme = false) {
                val state by controller.state.collectAsState()
                AgentScreen(state, strings, controller.actions(current = { current }) {})
            }
        }
        compose.runOnIdle { controller.startNew("codex") }
        fun stopButton() = node("chat_item-" + checkNotNull(controller.state.value.chat?.timeline?.stall).key + "-recover")
        val stop = stopButton().assertExists()
        val stale = checkNotNull(stop.fetchSemanticsNode().config[SemanticsActions.OnClick].action)
        compose.runOnIdle {
            current = false
            stale()
            current = true
            host.emit("""{"type":"assistant.delta","attemptId":"a","delta":{"kind":"text","text":"ok"}}""", "codex/s")
        }
        stop.assertDoesNotExist()
        compose.runOnIdle { host.emit(warning, "codex/s") }
        compose.runOnIdle { stale() }
        assertEquals(0, calls("cancel").size)
        val renewed = stopButton()
        val callback = checkNotNull(renewed.fetchSemanticsNode().config[SemanticsActions.OnClick].action)
        renewed.performClick()
        renewed.assertDoesNotExist()
        compose.runOnIdle { callback() }
        val target = calls("cancel").single().getValue("target").jsonObject
        assertEquals("7", target["turnToken"].toString())
        compose.runOnIdle {
            host.emit("""{"type":"turn.end","turn":1,"reason":{"kind":"completed"}}""", "codex/s")
            pending.complete("{}")
        }
        renewed.assertDoesNotExist()
        compose.runOnIdle { callback() }
        assertEquals(1, calls("cancel").size)
    }

    @Test fun aDirectoryTargetWithoutOauthOrModelsCanManageChannelsWithoutOpeningAnotherChat() {
        val controller = host.controller
        val opened = mutableListOf<String>()
        var route by mutableStateOf<String?>("Work")
        var activePicker: AgentChannelActions? = null
        host.replies["list"] = {
            """{"backends":[{"id":"claude","label":"Claude","installed":true}]}"""
        }
        compose.setContent {
            DshTheme(darkTheme = false) {
                val state by controller.state.collectAsState()
                AgentScreen(state, strings, controller.actions {}.copy(
                    inventoryActions = AgentInventoryActions(
                        channelLabel = { route }, channels = { opened += "manage" }),
                    channelPicker = { activePicker = it },
                ))
            }
        }
        compose.runOnIdle { host.open("", ""); controller.refresh() }
        click(AgentControlTags.Open)
        // This legacy attachment has no bound channel. "Work" is only the next chat's default.
        node("agent-route-claude").assertTextContains(strings.modelChannelsTitle).performScrollTo().performClick()
        compose.runOnIdle {
            val picker = checkNotNull(activePicker)
            assertEquals("claude", picker.backend)
            picker.manage()
            picker.manage()
            route = null
        }
        node(AgentControlTags.Open).assertDoesNotExist()
        assertEquals(listOf("manage"), opened)
        assertEquals(1, calls("open").size)
    }

    @Suppress("DEPRECATION")
    @Test fun piBashKeepsTheExpandedCommandAndCopiesTheFinalOutputSeparately() {
        val copied = mutableListOf<String>()
        val controller = host.controller
        host.replies["open"] = {
            """{"key":"acp:pi/s","backendId":"acp:pi","sessionId":"s","status":"running","events":[
                {"type":"turn.start","turn":1},
                {"type":"tool.call","callId":"pi","name":"Bash","argsJson":"{}",
                 "presentation":{"card":"terminal","title":"bash","command":"cd /work\nprintf 完整"}}
            ]}"""
        }
        compose.setContent {
            val original = LocalClipboardManager.current
            val capture = remember(original) {
                object : ClipboardManager by original {
                    override fun setText(annotatedString: AnnotatedString) { copied.add(annotatedString.text) }
                }
            }
            CompositionLocalProvider(LocalClipboardManager provides capture) {
                DshTheme(darkTheme = false) {
                    val state by controller.state.collectAsState()
                    AgentScreen(state, strings, controller.actions {})
                }
            }
        }
        compose.runOnIdle { controller.startNew("acp:pi") }
        node("chat_item-tpi-tool").performScrollTo().performClick()
        compose.onNodeWithText("printf 完整").assertExists()
        compose.onNodeWithContentDescription(strings.agentCustomCopyCommand).performScrollTo().performClick()
        compose.runOnIdle {
            host.emit("""{"type":"tool.output","callId":"pi","text":"第一行\n"}""", "acp:pi/s")
        }
        compose.onNodeWithText("第一行").assertExists()
        val output = "第一行\n" + "内容\n".repeat(100) + "最后一行"
        compose.runOnIdle {
            host.emit(buildJsonObject {
                put("type", "tool.result")
                put("callId", "pi")
                put("presentation", buildJsonObject {
                    put("card", "terminal")
                    put("output", output)
                    put("exitCode", 0)
                })
            }.toString(), "acp:pi/s")
        }
        compose.onNodeWithContentDescription(strings.commonCopy + " · " + strings.activityOutput)
            .performScrollTo().performClick()
        compose.runOnIdle { assertEquals(listOf("cd /work\nprintf 完整", output), copied) }
        node("step-output-full").performScrollTo().performClick()
        node("step-output-reader").assertIsDisplayed()
        node("step-output-jump").performClick()
        compose.onNode(hasText("最后一行") and hasAnyAncestor(hasTestTag("step-output-list"))).assertIsDisplayed()
    }

    @Test fun piShowsOnlyTheProviderOfTheRunningModelAmongAllEnabledChannels() {
        val controller = host.controller
        host.replies["open"] = {
            """{"key":"acp:pi/s","backendId":"acp:pi","sessionId":"s","capabilities":{
                "models":{"current":"lab/model-a","options":[{"id":"lab/model-a","label":"model-a (lab)"}]}}}"""
        }
        compose.setContent {
            DshTheme(darkTheme = false) {
                val state by controller.state.collectAsState()
                AgentScreen(state, strings, controller.actions {}.copy(
                    inventoryActions = AgentInventoryActions(channelLabel = { "Work, lab" }, channels = {}),
                    channelPicker = {},
                ))
            }
        }
        compose.runOnIdle { controller.startNew("acp:pi") }
        click(AgentControlTags.Open)
        node("agent-route-acp:pi").assertTextContains("lab")
        compose.onNodeWithText(strings.channelOfficial).assertDoesNotExist()
        assertEquals(1, calls("open").size)
    }

    @Test fun welcomeOpensTheEnginePickerOrOrdinaryLoginWithoutReplacingTheDraft() {
        val controller = host.controller
        var current = true
        val opened = mutableListOf<String>()
        host.replies["list"] = {
            """{"backends":[{"id":"claude","label":"Claude","installed":true,"auth":"missing"}]}"""
        }
        compose.setContent {
            DshTheme(darkTheme = false) {
                val state by controller.state.collectAsState()
                AgentScreen(state, strings, controller.actions(current = { current }) {}.copy(
                    onPickEngine = { opened += "picker" }, onSignIn = { opened += it.id }))
            }
        }
        compose.runOnIdle { host.open("", ""); controller.refresh() }
        node(ChatComposerTags.Field).performTextInput("keep draft")
        val engine = node(AgentTags.PickEngine).performScrollTo().performClick()
        val login = node(AgentTags.WelcomeSignIn).performScrollTo().performClick()
        compose.onNodeWithText("keep draft").assertExists()
        val oldLogin = checkNotNull(login.fetchSemanticsNode().config[SemanticsActions.OnClick].action)
        val oldEngine = checkNotNull(engine.fetchSemanticsNode().config[SemanticsActions.OnClick].action)
        compose.runOnIdle {
            current = false
            oldEngine()
            oldLogin()
            current = true
            host.replies["list"] = {
                """{"backends":[{"id":"claude","installed":true,"auth":"missing","apiKey":{"name":"Work"}}]}"""
            }
            controller.refresh()
        }
        login.assertDoesNotExist()
        engine.assertExists()
        compose.runOnIdle { oldLogin(); oldEngine() }
        val beforeQuestion = checkNotNull(engine.fetchSemanticsNode().config[SemanticsActions.OnClick].action)
        compose.runOnIdle { host.emit(question) }
        engine.assertDoesNotExist()
        compose.runOnIdle { beforeQuestion() }
        assertEquals(listOf("picker", "claude"), opened)
        assertEquals(1, calls("open").size)
        assertEquals(0, calls("submit").size)
    }

    @Test fun aRestoredEmptySessionCannotOfferChangingTheNewChatEngine() {
        val controller = host.controller
        val saved = AgentChat("claude", key = "claude/restored", sessionId = "restored", connection = AgentConnection.Connected)
        val info = AgentBackendInfo("claude", "Claude", false, true, auth = "missing")
        compose.setContent {
            DshTheme(darkTheme = false) {
                AgentScreen(AgentUiState(chat = saved, backends = listOf(info)), strings, controller.actions {}.copy(
                    onPickEngine = { error("resumed session") }, onSignIn = { error("resumed session") }))
            }
        }
        node("chat-welcome").assertExists()
        node(AgentTags.PickEngine).assertDoesNotExist()
        node(AgentTags.WelcomeSignIn).assertDoesNotExist()
    }

    @Test fun workspaceChipReopensTheEmptyChatAndKeepsTheDraftWithoutSending() {
        val controller = host.controller
        controller.newChatCwd = { "/old" }
        compose.setContent {
            DshTheme(darkTheme = false) {
                val state by controller.state.collectAsState()
                AgentScreen(state, strings, controller.actions {}.copy(workspacePicker = { cwd, select, _ ->
                    androidx.compose.material3.TextButton({ select("/project") }) { androidx.compose.material3.Text("from $cwd") }
                }))
            }
        }
        compose.runOnIdle { host.open("", "") }
        node(ChatComposerTags.Field).performTextInput("keep draft")
        node(AgentTags.Workspace).performScrollTo().performClick()
        compose.onNodeWithText("from /old").performClick()
        compose.onNodeWithText("project").assertExists()
        compose.onNodeWithText("keep draft").assertExists()
        assertEquals(listOf("/old", "/project"), calls("open").map { it.getValue("target").jsonObject.text("cwd") })
        assertEquals(0, calls("submit").size)
    }

    @Test fun historyCanShowAllFoldersAndResumesThePickedFoldersSession() {
        val controller = host.controller
        controller.newChatCwd = { "/here" }
        host.replies["sessions"] = { """{"sessions":[{"id":"a","cwd":"/here"},{"id":"b","cwd":"/there"}]}""" }
        host.replies["open"] = { """{"key":"claude/b","backendId":"claude","sessionId":"b","events":[]}""" }
        compose.setContent {
            DshTheme(darkTheme = false) {
                val state by controller.state.collectAsState()
                AgentScreen(state, strings, controller.actions {})
            }
        }
        compose.runOnIdle { controller.openHistory("claude") }
        node(AgentTags.saved("a")).assertExists()
        node(AgentTags.saved("b")).assertDoesNotExist()
        click(AgentTags.HistoryAll)
        click(AgentTags.saved("b"))
        assertEquals("/there", calls("open").single().getValue("target").jsonObject.text("cwd"))
        node(AgentTags.Workspace).assertDoesNotExist()
    }

    @Test fun replyMenuTogglesReadingAndSharesOnlyTheAgentTranscript() {
        val controller = host.controller
        val speech = mutableListOf<String>()
        var playing by mutableStateOf(false)
        compose.setContent {
            DshTheme(darkTheme = false) {
                val state by controller.state.collectAsState()
                AgentScreen(state, strings, controller.actions {}.copy(
                    replyReader = { _, _ -> AgentReplyReader(playing, { speech += it; playing = true },
                        { speech += "stop"; playing = false }) },
                    shareReply = { items, _, replyKey, current, close ->
                        if (current()) androidx.compose.material3.TextButton(close) {
                            androidx.compose.material3.Text("${items.single().key}/$replyKey")
                        }
                    },
                ))
            }
        }
        compose.runOnIdle { host.open("""{"type":"assistant.message","attemptId":"x","blocks":[{"type":"text","text":"passage"}]}""", "") }
        repeat(2) {
            click("chat_item-a:x-more")
            node("chat_item-a:x-menu-read").performScrollTo().performClick()
        }
        assertEquals(listOf("passage", "stop"), speech)
        click("chat_item-a:x-more")
        node("chat_item-a:x-menu-share").performScrollTo().performClick()
        compose.onNodeWithText("a:x/a:x").performClick()
        node("chat_item-a:x-more").assertExists()
        assertEquals(0, calls("submit").size)
    }

    @Test fun handoffStartsOnlyAfterReviewAndOpensAnEditableUnsentDraft() {
        host.replies["list"] = {
            """{"backends":[{"id":"claude","label":"Claude","installed":true},
                {"id":"codex","label":"Codex","installed":true},{"id":"old","installed":true,"stale":true}]}"""
        }
        host.replies["handoff"] = { """{"userMessages":[{"text":"my request"}]}""" }
        show("", "")
        compose.runOnIdle { host.controller.refresh() }
        click("chat-title-pill")
        node(AgentHandoffTags.Open).performScrollTo().performClick()
        node(AgentHandoffTags.target("claude")).assertDoesNotExist()
        node(AgentHandoffTags.target("old")).assertDoesNotExist()
        click(AgentHandoffTags.target("codex"))
        assertEquals("claude/s", calls("handoff").single().text("key"))
        assertEquals(1, calls("open").size)
        compose.onNodeWithText("my request", substring = true).assertExists()
        val stale = checkNotNull(node(AgentHandoffTags.Start).fetchSemanticsNode().config[SemanticsActions.OnClick].action)
        click(AgentHandoffTags.Back)
        compose.runOnIdle { stale() }
        assertEquals(1, calls("open").size)
        click(AgentHandoffTags.target("codex"))
        host.replies["open"] = { """{"key":"codex/t","backendId":"codex","sessionId":"t","events":[]}""" }
        click(AgentHandoffTags.Start)
        assertEquals(2, calls("open").size)
        assertEquals(0, calls("submit").size)
        node(AgentHandoffTags.Sheet).assertDoesNotExist()
        compose.onNodeWithText("my request", substring = true).assertExists()
        node(ChatComposerTags.Field).performTextInput(" more")
        compose.onNodeWithText("more", substring = true).assertExists()
    }

    @Test fun piExtensionChoicesAndLongConfirmationsAnswerByIdWithoutGrantingAccess() {
        val controller = host.controller
        host.replies["open"] = {
            """{"key":"acp:pi/s","backendId":"acp:pi","sessionId":"s","capabilities":{
                "modes":{"current":"default","options":[{"id":"danger-full-access","label":"Full"}]}},
                "events":[{"type":"permission.request","request":{"requestId":"pi-ui-a:1","callId":"pi-ui-a",
                "callKind":"other","toolName":"Select","input":{"method":"select","title":"选择演示主题",
                "options":["砂金","湖蓝","Cancel","No thanks"]},"options":[
                {"kind":"allow-once","id":"choice-0","label":"砂金"},{"kind":"allow-once","id":"choice-1","label":"湖蓝"},
                {"kind":"reject","id":"choice-2","label":"Cancel"},{"kind":"reject","id":"choice-3","label":"No thanks"}]}}]}"""
        }
        compose.setContent {
            DshTheme(darkTheme = false) {
                val state by controller.state.collectAsState()
                AgentScreen(state, strings, controller.actions {})
            }
        }
        compose.runOnIdle { controller.startNew("acp:pi") }
        compose.onNodeWithText("选择演示主题").assertExists()
        val blue = compose.onNodeWithText("湖蓝")
        val stale = checkNotNull(blue.fetchSemanticsNode().config[SemanticsActions.OnClick].action)
        compose.onNodeWithText("No thanks").performScrollTo().performClick()
        val first = calls("permission").single().getValue("decision").jsonObject
        assertEquals("reject", first.text("kind"))
        assertEquals("choice-3", first.text("optionId"))
        val message = "保留上次选择，".repeat(32) + "这次继续吗？"
        val answer = "仅应用于当前演示，不修改其余设备的默认主题"
        compose.runOnIdle {
            host.emit("""{"type":"permission.settled","requestId":"pi-ui-a:1","outcome":"rejected"}""", "acp:pi/s")
            host.emit("""{"type":"permission.request","request":{"requestId":"pi-ui-b:2","callId":"pi-ui-b",
                "callKind":"other","toolName":"Confirm","input":{"method":"confirm","title":"应用演示主题","message":"$message"},
                "options":[{"id":"yes","kind":"allow-once","label":"$answer"},{"id":"no","kind":"reject","label":"暂不应用"}]}}""",
                "acp:pi/s")
        }
        compose.onNodeWithText("应用演示主题").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(message).assertExists()
        compose.onNodeWithText("暂不应用").assertExists()
        compose.onNodeWithText(strings.chatAllowOnce).assertDoesNotExist()
        node("approval-allow-session").assertDoesNotExist()
        node("approval-allow-always").assertDoesNotExist()
        compose.runOnIdle { stale() }
        compose.onNodeWithText(answer).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(answer).performClick()
        val second = calls("permission").last()
        assertEquals("pi-ui-b:2", second.text("requestId"))
        assertEquals("yes", second.getValue("decision").jsonObject.text("optionId"))
        assertEquals(2, calls("permission").size)
        assertEquals(0, calls("mode").size)
        assertEquals(0, calls("submit").size)
    }

    @Test fun aPlainAnswerStaysEditableUntilTheHostAcceptsIt() {
        val receipt = CompletableDeferred<String>()
        host.replies["question"] = { receipt.await() }
        show(question, "")
        compose.onNodeWithText(strings.chatAnswerHint).assertExists()
        node(ChatComposerTags.Field).performTextInput("option")
        click(ChatComposerTags.Primary)
        assertEquals("q", calls("question").single().text("requestId"))
        assertEquals(0, calls("submit").size)
        compose.onNodeWithText("option").assertExists()
        compose.runOnIdle { receipt.complete("{}") }
        compose.onNodeWithText("option").assertDoesNotExist()
    }

    @Test fun quotingAReplyWhileAQuestionWaitsSendsAMessageInsteadOfAnswering() {
        host.replies["submit"] = { """{"accepted":true}""" }
        show("""{"type":"assistant.message","attemptId":"x","blocks":[{"type":"text","text":"passage"}]},$question""", "")
        click("chat_item-a:x-more")
        click("chat_item-a:x-quote")
        node(ChatComposerTags.Field).performTextInput("clarify")
        click(ChatComposerTags.Primary)
        assertEquals("> passage\n\nclarify", calls("submit").single().getValue("input").jsonObject.text("text"))
        assertEquals(0, calls("question").size)
        compose.runOnIdle {
            val accepted = checkNotNull(host.controller.state.value.chat?.acceptedDraft)
            assertEquals("clarify", accepted.text)
            assertEquals("passage", accepted.quote)
        }
        node(ChatComposerTags.Quote).assertDoesNotExist()
    }

    @Test fun goTabDiscoversOnlyInsideThePanelAndRetiresWhenTheGrantOrCarrierChanges() {
        var carrier by mutableStateOf(MemberCarrier("same host"), referentialEqualityPolicy())
        var offered by mutableStateOf(true)
        var discoveries = 0
        var displays = 0
        lateinit var live: () -> Boolean
        compose.setContent {
            DshTheme(darkTheme = false) {
                AgentRoute(carrier, strings, onBack = {}, initialSessionKey = "claude/s",
                    pluginPane = { backend, sessionId, current ->
                        check(backend == "claude" && sessionId == "s" && current())
                        androidx.compose.runtime.DisposableEffect(Unit) {
                            discoveries++
                            live = current
                            onDispose {}
                        }
                        if (!offered) null else ({
                            androidx.compose.runtime.DisposableEffect(Unit) {
                                displays++
                                onDispose { displays-- }
                            }
                            androidx.compose.material3.Text("Plugin for $backend $sessionId")
                        })
                    })
            }
        }
        compose.waitUntil(5_000) { compose.onAllNodesWithTag(AgentActivityTags.Tasks).fetchSemanticsNodes().isNotEmpty() }
        compose.runOnIdle { assertEquals(0, discoveries) }
        click("chat-title-pill")
        val tab = node("agent-pane-plugins")
        tab.assertExists()
        compose.runOnIdle {
            assertEquals(1, discoveries)
            assertEquals(0, displays)
        }
        tab.performClick()
        compose.onNodeWithText("Plugin for claude s").assertIsDisplayed()
        compose.runOnIdle { offered = false }
        tab.assertDoesNotExist()
        compose.runOnIdle {
            assertEquals(0, displays)
            offered = true
        }
        tab.performClick()
        compose.runOnIdle {
            assertEquals(1, displays)
            carrier = MemberCarrier("same host")
        }
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag(AgentTags.live("claude/s")).fetchSemanticsNodes().isNotEmpty()
        }
        compose.runOnIdle {
            check(!live())
            assertEquals(0, displays)
            assertEquals(1, discoveries)
        }
    }

    @Test fun aHiveHandoffUsesTheActualRouteAndAnEqualCarrierReplacementDoesNotReopenTheSameKey() {
        val first = MemberCarrier("same host")
        val replacement = MemberCarrier("same host")
        var carrier by mutableStateOf(first, referentialEqualityPolicy())
        var consumed = 0
        compose.setContent {
            DshTheme(darkTheme = false) {
                AgentRoute(
                    carrier, strings, onBack = {}, initialSessionKey = "claude/s",
                    onInitialSessionHandled = { consumed++ },
                )
            }
        }
        compose.waitUntil(5_000) { compose.onAllNodesWithTag(AgentActivityTags.Tasks).fetchSemanticsNodes().isNotEmpty() }
        click(AgentActivityTags.Tasks)
        click(AgentActivityTags.stopTask("t"))
        val stale = checkNotNull(confirm().fetchSemanticsNode().config[SemanticsActions.OnClick].action)
        compose.runOnIdle { carrier = replacement }
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag(AgentTags.live("claude/s")).fetchSemanticsNodes().isNotEmpty()
        }
        node(AgentActivityTags.Confirm).assertDoesNotExist()
        compose.runOnIdle { stale() }
        assertEquals(1, consumed)
        assertEquals(listOf("list", "watch:claude/s"), first.requests.toList())
        assertEquals(listOf("list"), replacement.requests.toList())
    }

    @Test fun taskOutputUsesLiveTextAndTheOldConfirmationCannotStopAReusedId() {
        val delayed = CompletableDeferred<String>()
        host.replies["task-output"] = { delayed.await() }
        host.replies["task-stop"] = { """{"stopped":true}""" }
        show(task, """"tasks":true""")
        click(AgentActivityTags.Tasks)
        click(AgentActivityTags.output("t"))
        assertEquals(1, calls("task-output").size)
        compose.runOnIdle {
            host.emit("""{"type":"task.output","taskId":"t","text":"stream tail"}""")
            delayed.complete("""{"text":"stale file"}""")
        }
        compose.onNodeWithText("stream tail").assertExists()
        compose.onNodeWithText("stale file").assertDoesNotExist()
        click(AgentActivityTags.stopTask("t"))
        val old = checkNotNull(confirm().fetchSemanticsNode().config[SemanticsActions.OnClick].action)
        compose.runOnIdle { host.emit(task) }
        node(AgentActivityTags.Confirm).assertDoesNotExist()
        compose.runOnIdle { old() }
        assertEquals(0, calls("task-stop").size)
        click(AgentActivityTags.stopTask("t"))
        confirm().performClick()
        node(AgentActivityTags.stopTask("t")).assertIsNotEnabled()
        assertEquals("t", calls("task-stop").single().text("taskId"))
        assertEquals(0, calls("cancel").size)
    }

    @Test fun aFailedOutputReadOffersAnExplicitRetry() {
        host.replies["task-output"] = { throw DshTransportException("lost") }
        show(task, """"tasks":true""")
        click(AgentActivityTags.Tasks)
        click(AgentActivityTags.output("t"))
        compose.onNodeWithText(strings.featuresJobOutputReadFailed).assertExists()
        compose.runOnIdle { host.replies["task-output"] = { """{"text":"after retry"}""" } }
        click(AgentActivityTags.Retry)
        compose.onNodeWithText("after retry").assertExists()
        assertEquals(2, calls("task-output").size)
    }

    @Test fun aLiveChildFoldsItsOwnCompletedProcessWithoutClosingTheParentTurn() {
        show(
            """$lane,{"type":"turn.start","turn":1},
                {"type":"turn.start","turn":1,"parentCallId":"call"},
                {"type":"tool.call","name":"read","callId":"check","parentCallId":"call"},
                {"type":"tool.result","callId":"check","text":"done","parentCallId":"call"},
                {"type":"assistant.message","attemptId":"end","parentCallId":"call","provider":"Worker","model":"Lite",
                 "blocks":[{"type":"text","text":"child answer"}]}""",
            """"subagents":true,"subagentHistory":true""",
        )
        click(AgentActivityTags.Lanes)
        compose.onNodeWithText("Worker · Lite", substring = true).assertExists()
        click(AgentActivityTags.lane("call"))
        compose.onNodeWithText("Worker · Lite", substring = true).assertExists()
        node("chat_item-tcheck-tool").assertExists()
        compose.runOnIdle { host.emit("""{"type":"turn.end","turn":1,"parentCallId":"call"}""") }
        val process = node("chat-disclosure-fold:turn:1:tcheck")
        process.assertExists()
        node("chat_item-tcheck-tool").assertDoesNotExist()
        compose.onNodeWithText("child answer").assertExists()
        process.performClick()
        node("chat_item-tcheck-tool").assertExists()
        assertEquals(0, calls("subagent-history").size)
        compose.runOnIdle { assertEquals(null, host.controller.state.value.chat!!.timeline.turns.single().endSeq) }
    }

    @Test fun liveSubagentHasItsOwnTranscriptAndAConfirmedStopOnlyNamesIt() {
        host.replies["subagent-stop"] = { """{"stopped":true}""" }
        show(
            """$lane,{"type":"user.message","id":"child","text":"inside","parentCallId":"call"}""",
            """"subagents":true,"subagentHistory":true""",
        )
        compose.onNodeWithText("inside").assertDoesNotExist()
        click(AgentActivityTags.Lanes)
        click(AgentActivityTags.lane("call"))
        compose.onNodeWithText("inside").assertExists()
        assertEquals(0, calls("subagent-history").size)
        click(AgentActivityTags.stopLane("call"))
        confirm().performClick()
        assertEquals("a", calls("subagent-stop").single().text("agentId"))
        compose.runOnIdle { host.emit("""{"type":"subagent.end","agentId":"a","status":"cancelled","summary":"halted"}""") }
        node(AgentActivityTags.stopLane("call")).assertDoesNotExist()
        compose.onNodeWithText("halted").assertExists()
    }

    @Test fun inventorySearchTemporarilyExpandsMatchesAndRefreshKeepsTheVisibleSkill() {
        val rows = (1..40).joinToString(",") { """{"name":"skill-$it","description":"detail-$it"}""" }
        host.replies["inventory"] = { """{"skills":[$rows],"subagents":[{"name":"worker"}]}""" }
        compose.setContent {
            val state by host.controller.state.collectAsState()
            val chat = state.chat
            if (chat != null && chat.connection == AgentConnection.Connected) DshTheme(darkTheme = false) {
                AgentInventoryPage(chat, null, InventoryPart.Skills, strings,
                    AgentScreenActions(AgentControlActions(), host.controller.activity)) {}
            }
        }
        compose.runOnIdle { host.open("", "") }
        node("agent-group-skills").assertExists()
        node("agent-skills-0").assertDoesNotExist()
        node("agent-inventory-search").performTextInput("DETAIL-35")
        node("agent-skills-0").assertTextContains("skill-35")
        node("agent-inventory-search").performTextClearance()
        node("agent-skills-0").assertDoesNotExist()
        node("agent-group-skills").performScrollTo().performClick()
        node("agent-inventory-list").performScrollToNode(hasTestTag("agent-skills-30"))
        node("agent-skills-30").assertIsDisplayed()
        node("agent-inventory-refresh").performClick()
        node("agent-skills-30").assertIsDisplayed()
        assertEquals(2, calls("inventory").size)
    }

    @Test fun usageNeedsAReadingOrActionAndDoesNotInventAContextFraction() {
        val acp = AgentChat("acp:probe", connection = AgentConnection.Connected)
        var chat by mutableStateOf(acp)
        var opened: AgentPanel? = null
        compose.setContent {
            DshTheme(darkTheme = false) { AgentActivityButtons(chat, strings) { opened = it } }
        }
        val usage = node(AgentActivityTags.Usage)
        usage.assertDoesNotExist()
        compose.runOnIdle { chat = acp.copy(timeline = AgentTimelineSnapshot(usage = AgentUsage(max = 100))) }
        usage.assertDoesNotExist()
        compose.runOnIdle { chat = acp.copy(timeline = AgentTimelineSnapshot(usage = AgentUsage(used = 0, max = 100))) }
        usage.assertTextContains("${strings.activityUsage} · 0%").performClick()
        assertEquals(AgentPanel.Usage, opened)
        compose.runOnIdle { chat = acp.copy(timeline = AgentTimelineSnapshot(usage = AgentUsage(used = 5, max = 0))) }
        usage.assertDoesNotExist()
        compose.runOnIdle { chat = AgentChat("claude", capabilities = acp.capabilities.copy(context = true)) }
        usage.assertTextContains(strings.activityUsage)
        compose.runOnIdle { chat = AgentChat("codex", capabilities = acp.capabilities.copy(compact = true)) }
        usage.assertTextContains(strings.activityUsage)
    }

    @Test fun usageDetailsAndCompactRequireAnExplicitChoice() {
        host.replies["context"] = {
            """{"used":10,"max":20,"files":[{"path":"guide.md","tokens":4}]}"""
        }
        show("""{"type":"context.usage","used":75,"max":100}""", """"context":true,"compact":true""")
        click(AgentActivityTags.Usage)
        compose.onNodeWithText("75% · 75 / 100").assertExists()
        click(AgentActivityTags.Expand)
        compose.onNodeWithText("guide.md · 4").assertExists()
        assertEquals("full", calls("context").single().text("detail"))
        click(AgentActivityTags.Compact)
        assertEquals(0, calls("compact").size)
        compose.onNodeWithText(strings.agentControlCompactConfirm).performClick()
        assertEquals("claude/s", calls("compact").single().text("key"))
    }

    @Test fun aDroppedMessageResendsOnceWithoutTouchingTheComposer() {
        host.replies["submit"] = { """{"accepted":true}""" }
        show(
            """{"type":"pending.changed","items":[{"id":"x","text":"missing"}]},
                {"type":"pending.changed","items":[],"dropped":["x"]}""",
            """"queues":true""",
        )
        node(ChatComposerTags.Field).performTextInput("unrelated draft")
        click(AgentActivityTags.Queue)
        // The IME can still be moving the sheet. Invoke the visible button's action
        // once and await its receipt instead of tapping a stale screen coordinate.
        val resend = node(AgentActivityTags.resend("x")).performScrollTo().assertIsDisplayed().assertIsEnabled()
        val stale = checkNotNull(resend.fetchSemanticsNode().config[SemanticsActions.OnClick].action)
        resend.performSemanticsAction(SemanticsActions.OnClick)
        compose.waitUntil(5_000) { host.controller.state.value.chat?.activity?.resent?.isNotEmpty() == true }
        compose.onNodeWithText("unrelated draft").assertExists()
        click(AgentActivityTags.Queue)
        node(AgentActivityTags.resend("x")).assertDoesNotExist()
        compose.runOnIdle { stale() }
        val submitted = calls("submit")
        assertEquals(1, submitted.size)
        assertEquals("missing", (submitted.single()["input"] as JsonObject).text("text"))
        compose.onNodeWithText("unrelated draft").assertExists()
    }

    @Test fun quickPanelShowsPlansChangeTurnsAndOpensFullUsageSheet() {
        compose.setContent {
            DshTheme(darkTheme = false) {
                CompositionLocalProvider(LocalChatPreferences provides ChatPreferences(animations = false)) {
                    val controller = host.controller
                    val state by controller.state.collectAsState()
                    AgentScreen(state, strings, controller.actions {})
                }
            }
        }
        compose.runOnIdle {
            host.open("", """"context":true,"compact":true""")
            host.emit("""{"type":"turn.start","turn":1}""")
            host.emit(
                """{"type":"question.request","time":1000,"request":{"requestId":"req-old",
                    "questions":[{"question":"Old?","detail":"# Old Plan\nStep 1",
                    "intent":{"kind":"plan-review","approve":"Go"}}]}}""",
            )
            host.emit("""{"type":"question.settled","requestId":"req-old"}""")
            host.emit("""{"type":"turn.end","turn":1,"reason":{"kind":"completed"}}""")
            host.emit("""{"type":"turn.start","turn":2}""")
            host.emit(
                """{"type":"tool.call","callId":"e1","name":"edit",
                    "argsJson":"{\"file_path\":\"src/app.kt\",\"old_string\":\"a\",\"new_string\":\"b\"}"}""",
            )
            host.emit("""{"type":"tool.result","callId":"e1","text":"ok"}""")
            host.emit(
                """{"type":"question.request","time":2000,"request":{"requestId":"req-new",
                    "questions":[{"question":"New?","detail":"# New Plan\nLine 1\nLine 2",
                    "intent":{"kind":"plan-review","approve":"Go"}}]}}""",
            )
            host.emit("""{"type":"context.usage","used":1200,"max":10000}""")
        }
        node("chat_timeline").assertIsDisplayed().performTouchInput {
            swipe(Offset(width * .86f, height * .25f), Offset(width * .14f, height * .25f), durationMillis = 300L)
        }
        node("agent-quick-panel").assertIsDisplayed()

        node("agent-pane-progress").performScrollTo().performClick()
        node("agent-plan-req-new").performScrollTo().assertIsDisplayed()
            .assertTextContains("New Plan", substring = true)
            .assertTextContains(strings.agentPlanOpen, substring = true)
        node("agent-plan-expand-req-new").assertExists()
        node("agent-plan-req-old").performScrollTo().assertIsDisplayed()
            .assertTextContains("Old Plan", substring = true)
        node("agent-plan-expand-req-old").assertDoesNotExist()
        node("agent-plan-req-old").performClick()
        node("agent-plan-expand-req-old").assertExists()

        node("agent-pane-changes").performScrollTo().performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("session-change-src/app.kt").fetchSemanticsNodes().isNotEmpty() }
        node("session-change-src/app.kt").assertTextContains(strings.hubSessionTurn(2L), substring = true)

        node("agent-pane-close").performClick()
        node("chat-title-pill").performClick()
        node(AgentTags.Details).assertIsDisplayed()
        node("session-change-src/app.kt").assertIsDisplayed()
        node("agent-pane-usage").performScrollTo().performClick()
        node("agent-usage-open-full").performScrollTo().performClick()
        node("agent-quick-panel").assertDoesNotExist()
        node(AgentTags.Details).assertDoesNotExist()
        node(AgentActivityTags.Panel).assertIsDisplayed()
        node(AgentActivityTags.Compact).assertExists()
    }

    @Test fun quickPanelShowsSubagentRelaysUnderLanesTab() {
        compose.setContent {
            DshTheme(darkTheme = false) {
                CompositionLocalProvider(LocalChatPreferences provides ChatPreferences(animations = false)) {
                    val controller = host.controller
                    val state by controller.state.collectAsState()
                    AgentScreen(state, strings, controller.actions {})
                }
            }
        }
        compose.runOnIdle {
            host.open("", "")
            host.emit("""{"type":"user.message","id":"u1","text":"delegate"}""")
            host.emit("""{"type":"subagent.start","agentId":"scout","parentCallId":"c1","kind":"explorer","description":"Scout"}""")
            host.emit(
                """{"type":"agent.message","message":{"messageId":"m1","from":"scout","to":null,
                    "text":"found bug","state":"delivered","observedAt":5}}""",
            )
        }
        node("chat_timeline").assertIsDisplayed().performTouchInput {
            swipe(Offset(width * .86f, height * .25f), Offset(width * .14f, height * .25f), durationMillis = 300L)
        }
        node("agent-quick-panel").assertIsDisplayed()
        node("agent-pane-lanes").performScrollTo().performClick()
        node("agent-relay-m1").performScrollTo().assertIsDisplayed()
            .assertTextContains("found bug", substring = true)
            .assertTextContains(strings.agentRelayDelivered, substring = true)
            .assertTextContains(strings.agentRelayMain, substring = true)
    }
}

private class TestTeamCarrier(private val control: Boolean = false) : DshCarrier {
    override val kind = "test"
    override fun allowsEndpoint(endpoint: String) = endpoint != "session/control" || control
    lateinit var push: (String) -> Unit
    val calls = CopyOnWriteArrayList<String>()
    override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
        calls += endpoint
        val reply = when (endpoint) {
            "session/projections" -> """{"values":{"agentTeam":{"enabled":true},
                "subagentCatalog":[{"id":"child","mode":"continuable","label":"Review"}]}}"""
            "session/list" -> """{"items":[]}"""
            else -> error(endpoint)
        }
        return DshRpcResult.Ok(Json.parseToJsonElement(reply))
    }
    override suspend fun openLink(options: DshMuxOptions): DshMuxLink = object : DshMuxLink {
        private lateinit var deliver: DshMuxFrameHandler
        override fun start(onFrame: DshMuxFrameHandler, onLost: DshMuxLossHandler) { deliver = onFrame }
        override fun open(streamId: String, endpoint: String, payload: JsonObject) {
            calls += endpoint
            if (endpoint == "session/control") {
                push = { content ->
                    deliver(buildJsonObject {
                        put("type", "item")
                        put("streamId", streamId)
                        put("value", Json.parseToJsonElement(content))
                    })
                }
                push("""{"type":"baseline","value":{"projections":{"root":{"asOfSeq":1,
                    "values":{"agentTeam":{"enabled":true},
                    "subagentCatalog":[{"id":"child","mode":"continuable","label":"Review"}]}}}}}""")
                return
            }
            val frame = """{"type":"snapshot","header":{"id":"child","origin":"subagent","parentSession":"root"},
                "records":[{"event":{"type":"user/message","seq":1,"data":{"role":"user","source":{"kind":"user"},
                "content":[{"type":"text","text":"a member prompt"}]}}}]}"""
            deliver(buildJsonObject {
                put("type", "item")
                put("streamId", streamId)
                put("value", Json.parseToJsonElement(frame))
            })
        }
        override fun sendItem(streamId: String, value: JsonElement?) = error("No uplink")
        override fun endUplink(streamId: String) = error("No uplink")
        override fun cancel(streamId: String) { calls += "cancel" }
        override suspend fun close(code: Int, reason: String) { calls += "close" }
    }
}

internal data class MemberCarrier(override val kind: String) : DshCarrier {
    val requests = CopyOnWriteArrayList<String>()
    private val member = """"key":"claude/s","backendId":"claude","sessionId":"s","instanceId":"member""""

    override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
        check(endpoint == "agentBackends/call")
        requests += checkNotNull(args.getValue("request").jsonObject.text("op"))
        val reply = """{"ok":true,"result":{"live":[{$member}]}}"""
        return DshRpcResult.Ok(Json.parseToJsonElement(reply))
    }

    override suspend fun openLink(options: DshMuxOptions): DshMuxLink = object : DshMuxLink {
        private lateinit var deliver: DshMuxFrameHandler

        override fun start(onFrame: DshMuxFrameHandler, onLost: DshMuxLossHandler) {
            deliver = onFrame
        }

        override fun open(streamId: String, endpoint: String, payload: JsonObject) {
            check(endpoint == "agentBackends/watch")
            requests += "watch:${payload.getValue("args").jsonObject.getValue("request").jsonObject.text("key")}"
            val frame = """{$member,"capabilities":{"tasks":true},
                "events":[{"type":"task.start","taskId":"t","description":"one"}]}"""
            deliver(buildJsonObject {
                put("type", "item")
                put("streamId", streamId)
                put("value", Json.parseToJsonElement(frame))
            })
        }

        override fun sendItem(streamId: String, value: JsonElement?) = Unit
        override fun endUplink(streamId: String) = Unit
        override fun cancel(streamId: String) = Unit
        override suspend fun close(code: Int, reason: String) = Unit
    }
}

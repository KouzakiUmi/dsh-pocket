package io.github.kouzakiumi.dsh_pocket.agent

import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.chat.ChatComposerLabels
import io.github.kouzakiumi.dsh_pocket.chat.ChatComposerTags
import io.github.kouzakiumi.dsh_pocket.chat.ChatImageInput
import io.github.kouzakiumi.dsh_pocket.chat.rememberChatImageInput
import io.github.kouzakiumi.dsh_pocket.chat.ChatHomeLabels
import io.github.kouzakiumi.dsh_pocket.chat.ChatHomeShell
import io.github.kouzakiumi.dsh_pocket.chat.ChatHomeTags
import io.github.kouzakiumi.dsh_pocket.chat.ChatModelSheetTags
import io.github.kouzakiumi.dsh_pocket.chat.ChatPreferences
import io.github.kouzakiumi.dsh_pocket.chat.LocalChatPreferences
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsRow
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.design.ThemeEmptyLayout
import io.github.kouzakiumi.dsh_pocket.core.design.ThemeEmptyStateSpec
import io.github.kouzakiumi.dsh_pocket.core.design.ThemeHeroStyle
import io.github.kouzakiumi.dsh_pocket.core.design.ThemePack
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.entry.IncomingShareFile
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonDelete
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresPresetCopyName
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10nLocale
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonSettings
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.agentAuthenticationFailure
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatErrTurn
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.agentCodexCopyExplain
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.agentCodexRouteMissing
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.agentControlModeSemantics
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.agentControlMode
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.agentControlAccount
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.agentSignInSwitchTitle
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.agentSignInMissing
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonConfirm
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.agentModeBypass
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonDefault
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.channelOfficial
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresLoadFailed
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.hostCardUnconfirmed
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.agentSuggestExplainPrompt
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.agentGoalPause
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.agentControlGoalBudget
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatAllowOnce
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatApproveCommand
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.agentCustomCopyCommand
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatRestoreDraftBusy
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatWithdrawFailed
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatSubmit
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.agentAuthSubmit
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.agentLoginSignedIn
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.agentPlanReviewSendNote
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonWaitingApproval
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonCancel
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonBack
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.hiveLookAskFocus
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.riskAllowForChatBody
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.nearbyNewChatDefault
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonSaveFailedRetry
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.riskFullAccessAction
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentBackendInfo
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentLiveSession
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentOption
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentSessionCapabilities
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentSessionSummary
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshMuxLink
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshMuxOptions
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRemoteException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRpcResult
import io.github.kouzakiumi.dsh_pocket.nativeclient.AssistantChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.NoticeChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.UserChatItem
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.time.Duration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class AgentScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val strings = L10n.of(L10nLocale.Zh)
    private val host = AgentTestHost()
    @After fun closeHost() = host.close()
    private val events = mutableListOf<String>()
    private var state by mutableStateOf(AgentUiState())

    private fun show(
        initial: AgentUiState,
        drafts: AgentDrafts? = null,
        busySteer: Boolean = false,
        onOpenDrawer: (() -> Unit)? = null,
    ) {
        state = initial
        compose.setContent {
            DshTheme(darkTheme = false) {
                AgentScreen(
                    state,
                    strings,
                    AgentScreenActions(
                        activity = host.controller.activity,
                        onOpenDrawer = onOpenDrawer,
                        controls = AgentControlActions(
                            onOpen = { events += "open-controls" },
                            onRefresh = { events += "refresh" },
                            onModel = { events += "model:$it" },
                            onEffort = { events += "effort:$it" },
                            onMode = { mode, accepted -> events += "mode:$mode:$accepted" },
                        ),
                        onNew = { events += "new:$it" },
                        onHistory = { events += "history:$it" },
                        onAttach = { events += "attach:${it.instanceId}" },
                        onResume = { row, _ -> events += "resume:${row.id}" },
                        onGoal = { _, action, objective -> events += "goal:$action:$objective" },
                        onSend = { text, _ -> events += "send:$text" },
                        onReview = { _, _, ask -> events += "review:$ask" },
                        busySteer = busySteer,
                        onSendMode = { _, steer, text, _ -> events += "mode:$steer:$text" },
                        onInterrupt = { _, text, _, _ -> events += "interrupt:$text" },
                        onSendAttachments = { _, _, _, _, _ -> events += "files" },
                        onRespond = { id, decision, _ -> events += "respond:$id:${decision.wire}" },
                        onAllowForSession = { _, request, confirmed -> events += "session:" + request.requestId + ":" + confirmed },
                        onAnswer = { id, answers ->
                            val note = answers?.singleOrNull()?.custom
                            events += "answer:$id:${answers?.map { it.selected }}" + (note?.let { ":$it" } ?: "")
                        },
                    ),
                    drafts = drafts,
                )
            }
        }
    }

    private fun recorded() = compose.runOnIdle { events.toList() }

    private class TestPalette : AgentPalette {
        var last: (() -> Unit)? = null
        var defaultPick: (() -> Unit)? = null
        var reviewAvailable by mutableStateOf(true)
        override fun key(event: androidx.compose.ui.input.key.KeyEvent) = false
        override fun pick() = defaultPick?.let { it(); true } ?: false
        override fun destination(chat: AgentChat, name: String, current: () -> Boolean) = Unit
        override fun resolve(chat: AgentChat, backend: AgentBackendInfo?, name: String) = when (name.lowercase()) {
            "channel", "login", "model" -> AgentCommandKind.App
            "compact" -> AgentCommandKind.OptionalArgument
            "review" -> if (reviewAvailable) AgentCommandKind.Argument else AgentCommandKind.Unknown
            "init" -> AgentCommandKind.Unsupported
            else -> AgentCommandKind.Unknown
        }
        @Composable override fun Candidates(
            chat: AgentChat, backend: AgentBackendInfo?, field: TextFieldState, query: String,
            allowDefault: Boolean, current: () -> Boolean, run: (String, Boolean) -> Unit,
        ) {
            val name = when {
                query.startsWith("ch") -> "channel"
                query.startsWith("co") -> "compact"
                else -> "review"
            }
            val pick = { if (current()) run(name, name == "channel") }
            androidx.compose.runtime.SideEffect {
                last = pick
                defaultPick = pick.takeIf { allowDefault && name == "compact" && query == name }
            }
            TextButton(pick, Modifier.testTag("slash-choice")) { Text("/" + name) }
        }
    }

    private fun commandScreen(palette: TestPalette, backend: String = "claude", authorized: () -> Boolean = { true }) {
        compose.setContent {
            DshTheme(darkTheme = false) {
                val controller = host.controller
                val live by controller.state.collectAsState()
                AgentScreen(live, strings, controller.actions(enabled = { authorized() }) {}.copy(
                    palette = palette,
                    controls = AgentControlActions(onOpen = { events += "model" }),
                    inventoryActions = AgentInventoryActions(channelLabel = { "route" }, channels = {}),
                    channelPicker = { Text("picker", Modifier.testTag("slash-channel")) },
                    onSend = { text, images ->
                        events += "send:$text"
                        if (text == "/login") controller.send(text, images)
                    },
                ))
            }
        }
        compose.runOnIdle {
            host.replies["open"] = {
                """{"key":"$backend/s","backendId":"$backend","sessionId":"s","capabilities":{"auth":{"login":true}}}"""
            }
            host.controller.startNew(backend)
        }
    }

    @Test fun codexProviderChangeShowsTheDestinationAndKeepsTheOriginalDraftAfterCopying() {
        val originalKey = agentDraftKey("codex", null, "s1")
        val saved = mutableMapOf(originalKey to "private draft")
        val drafts = AgentDrafts(saved::get) { key, value -> saved[key] = value }
        val controller = host.controller
        val token = "531b4a0f-aebe-4033-bcc1-e73eff58ff58"
        host.replies["open"] = { throw DshRemoteException("agent-backends/codex-provider-mismatch", "private details") }
        host.replies["preview"] = { """{"events":[{"type":"user.message","id":"one","text":"prior message"}]}""" }
        host.replies["codex-fork-offer"] = { """{"token":"$token","providerLabel":"Office 2"}""" }
        host.replies["codex-fork"] = { """{"sessionId":"s2","cwd":"/work"}""" }
        compose.setContent {
            DshTheme(darkTheme = true) {
                val live by controller.state.collectAsState()
                AgentScreen(live, strings, controller.actions {}, drafts = drafts)
            }
        }
        compose.runOnIdle { controller.resume(AgentSessionSummary("s1", "Original", "/work"), "codex") }
        compose.onNodeWithText(strings.agentCodexRouteMissing).assertIsDisplayed()
        compose.onNodeWithText("private details", substring = true).assertDoesNotExist()
        compose.onNodeWithTag(AgentActivityTags.Retry).assertExists()
        compose.onNodeWithTag(ChatComposerTags.Field).assertTextContains("private draft")
        val request = compose.onNodeWithTag("agent-codex-copy-request")
        request.performClick()
        compose.onNodeWithText(strings.agentCodexCopyExplain("Office 2")).assertExists()
        compose.onNodeWithText(token, substring = true).assertDoesNotExist()
        compose.onNodeWithTag("agent-codex-copy-cancel").performClick()
        compose.runOnIdle {
            assertEquals(0, host.requests.count { it.first == "codex-fork" })
            assertEquals("s1", controller.state.value.chat?.sessionId)
            host.replies["open"] = { """{"key":"codex/s2","backendId":"codex","sessionId":"s2","cwd":"/work"}""" }
        }
        request.performClick()
        compose.onNodeWithTag("agent-codex-copy-confirm").performClick()
        compose.onNodeWithTag("agent-codex-recovery").assertDoesNotExist()
        compose.onNodeWithTag(ChatComposerTags.Field).assertTextContains("")
        compose.runOnIdle {
            assertEquals("codex/s2", controller.state.value.chat?.key)
            assertEquals(strings.featuresPresetCopyName("Original"), controller.state.value.chat?.title)
            assertEquals("private draft", saved[originalKey])
            assertEquals(1, host.requests.count { it.first == "codex-fork" })
            assertEquals(0, host.requests.count { it.first == "submit" })
        }
    }

    @Test fun slashPicksFocusArgumentsAndDoNotCrossAnAuthorizationOrDraftChange() {
        var authorized = true
        val palette = TestPalette()
        commandScreen(palette) { authorized }
        val field = compose.onNodeWithTag(ChatComposerTags.Field)
        field.performTextInput("/")
        val choice = compose.onNodeWithTag("slash-choice")
        choice.assertExists()
        val stale = compose.runOnIdle { checkNotNull(palette.last) }
        field.performTextReplacement("/re")
        compose.runOnIdle { stale(); authorized = false }
        choice.performClick()
        field.assertTextContains("/re")
        compose.runOnIdle { authorized = true }
        choice.performClick()
        field.assertIsFocused().assertTextContains("/review ")
        field.performTextInput("PR 37")
        compose.onNodeWithTag(ChatComposerTags.Primary).performClick()
        assertEquals(listOf("send:/review PR 37"), recorded())
        field.performTextReplacement("/ch")
        choice.performClick()
        compose.onNodeWithTag("slash-channel").assertExists()
        assertEquals(listOf("send:/review PR 37"), recorded())
    }

    @Test fun piOptionalCommandPickOnlyCompletesAndSendRunsWithOrWithoutInstructions() {
        commandScreen(TestPalette(), "acp:pi")
        val field = compose.onNodeWithTag(ChatComposerTags.Field)
        val send = compose.onNodeWithTag(ChatComposerTags.Primary)
        field.performTextInput("/co")
        compose.onNodeWithTag("slash-choice").performClick()
        field.assertTextContains("/compact ")
        assertTrue(recorded().isEmpty())
        send.performClick()
        assertEquals(listOf("send:/compact"), recorded())
        field.performTextReplacement("/compact")
        send.performClick()
        field.performTextReplacement("/compact 保留用户要求")
        send.performClick()
        assertEquals(listOf("send:/compact", "send:/compact", "send:/compact 保留用户要求"), recorded())
    }

    @Test fun withdrawnArgumentCommandKeepsItsDraftWhileNewUnknownPathsStillSend() {
        val palette = TestPalette()
        commandScreen(palette)
        val field = compose.onNodeWithTag(ChatComposerTags.Field)
        val send = compose.onNodeWithTag(ChatComposerTags.Primary)
        field.performTextInput("/re")
        compose.onNodeWithTag("slash-choice").performClick()
        field.assertTextContains("/review ")
        field.performTextInput("PR 37")
        compose.runOnIdle { palette.reviewAvailable = false }
        send.performClick()
        compose.onNodeWithTag("agent-command-error").assertExists()
        field.assertTextContains("/review PR 37")
        assertTrue(recorded().isEmpty())
        field.performTextReplacement("/tmp/work read this file")
        send.performClick()
        assertEquals(listOf("send:/tmp/work read this file"), recorded())
    }

    @Test fun typedAppCommandsWithKeyboardSpacesStayLocalAndUnsupportedActionsKeepTheirDraft() {
        commandScreen(TestPalette())
        val field = compose.onNodeWithTag(ChatComposerTags.Field)
        val send = compose.onNodeWithTag(ChatComposerTags.Primary)
        field.performTextReplacement("/")
        send.performClick()
        field.assertTextContains("/")
        field.performTextReplacement("/init")
        send.performClick()
        compose.onNodeWithTag("agent-command-error").assertExists()
        field.assertTextContains("/init")
        assertTrue(recorded().isEmpty())
        field.performTextReplacement("/LOGIN ")
        send.performClick()
        compose.runOnIdle {
            assertEquals(1, host.requests.count { it.first == "auth" })
            assertEquals(0, host.requests.count { it.first == "submit" })
        }
        field.performTextReplacement("/model ")
        send.performClick()
        assertEquals(listOf("send:/login", "model"), recorded())
    }

    private fun chat(timeline: AgentTimelineSnapshot = AgentTimelineSnapshot()) =
        AgentChat("claude", id = 1, key = "claude/s1", connection = AgentConnection.Connected, timeline = timeline)

    @Test fun codexInstructionWarningCanOpenSettingsWithoutChangingBudgetsOrSending() {
        val log = AgentTimelineSnapshot(items = listOf(
            NoticeChatItem(1, "info", "Loaded only 32768 of 68960 bytes. Increase project_doc_max_bytes."),
            NoticeChatItem(2, "warning", "Other warning"),
        ))
        state = AgentUiState(chat = chat(log).copy(backendId = "codex", key = "codex/s1"))
        var current = true
        compose.setContent {
            DshTheme(darkTheme = true) {
                AgentScreen(state, strings, AgentScreenActions(AgentControlActions(), host.controller.activity,
                    ownsComposer = { current },
                    inventoryActions = AgentInventoryActions(settings = { events += "settings" })))
            }
        }
        compose.onNodeWithText(strings.commonSettings).assertIsDisplayed().performClick()
        compose.runOnIdle { current = false }
        compose.onNodeWithText(strings.commonSettings).performClick()
        assertEquals(listOf("settings"), recorded())
        compose.runOnIdle { state = state.copy(chat = chat(log)) }
        compose.onNodeWithText(strings.commonSettings).assertDoesNotExist()
    }

    @Test fun piAuthenticationIsReadableBeforeExpandingAndOpensOnlyTheActiveAgentSettings() {
        val raw = "需要登录。请使用 /login，之后自行重新提交消息。"
        val log = AgentTimeline()
        fun event(text: String) = log.apply(listOf(Json.parseToJsonElement(text).jsonObject))
        event("""{"type":"turn.start","turn":1}""")
        event("""{"type":"turn.end","turn":1,"reason":{"kind":"error","message":"$raw"}}""")
        event("""{"type":"notice","level":"error","text":"$raw"}""")
        val active = chat(log.snapshot()).copy(backendId = "acp:pi", key = "acp:pi/s1", channelName = "Lab")
        state = AgentUiState(chat = active)
        var current = true
        var available by mutableStateOf(true)
        compose.setContent {
            DshTheme(darkTheme = true) {
                AgentScreen(state, strings, AgentScreenActions(AgentControlActions(), host.controller.activity,
                    ownsComposer = { current },
                    onSend = { _, _ -> error("unexpected replay") },
                    inventoryActions = if (available) AgentInventoryActions(settings = { events += "settings" }) else null))
            }
        }
        compose.onNodeWithText(strings.agentAuthenticationFailure).assertIsDisplayed()
        compose.onNodeWithText(raw).assertDoesNotExist()
        compose.onNodeWithText(strings.chatErrTurn).assertDoesNotExist()
        compose.onNodeWithText(strings.commonSettings).performClick()
        compose.runOnIdle { current = false }
        compose.onNodeWithText(strings.commonSettings).performClick()
        assertEquals(listOf("settings"), recorded())
        compose.runOnIdle {
            current = true
            state = AgentUiState(chat = active.copy(timeline = AgentTimelineSnapshot()), notice = AgentNotice.Failed(raw))
        }
        compose.onNodeWithTag(AgentActivityTags.Retry).assertTextContains(strings.commonSettings).performClick()
        assertEquals(listOf("settings", "settings"), recorded())
        compose.runOnIdle { available = false }
        compose.onNodeWithTag(AgentActivityTags.Retry).assertDoesNotExist()
        compose.onNodeWithText(strings.agentAuthenticationFailure).assertIsDisplayed()
    }

    @Test fun emptyAgentAttemptsDoNotSplitToolGroupsAndOnlyTheMatchedEndFoldsTheProcess() {
        val log = AgentTimeline()
        fun event(raw: String) = log.apply(listOf(Json.parseToJsonElement(raw).jsonObject))
        event("""{"type":"turn.start","turn":11}""")
        for (id in 1..3) {
            event("""{"type":"assistant.message","attemptId":"step$id","blocks":[]}""")
            event("""{"type":"tool.call","name":"bash","callId":"cmd$id","argsJson":"{}"}""")
            event("""{"type":"tool.result","callId":"cmd$id","text":"ok"}""")
        }
        event("""{"type":"assistant.message","attemptId":"last","blocks":[{"type":"text","text":"Agent answer"}]}""")
        event("""{"type":"session.status","status":"idle"}""")
        var fold by mutableStateOf(true)
        state = AgentUiState(chat = chat(log.snapshot()))
        compose.setContent {
            DshTheme(darkTheme = false) {
                CompositionLocalProvider(LocalChatPreferences provides ChatPreferences(foldCompletedTurns = fold, animations = false)) {
                    AgentScreen(state, strings, AgentScreenActions(AgentControlActions(), host.controller.activity))
                }
            }
        }
        val process = compose.onNodeWithTag("chat-disclosure-fold:turn:1:tcmd1")
        val group = compose.onNodeWithTag("chat-disclosure-fold:tools:tcmd1")
        process.assertDoesNotExist()
        group.assertExists()
        compose.runOnIdle {
            event("""{"type":"turn.end","turn":11,"reason":{"kind":"completed"}}""")
            state = state.copy(chat = state.chat!!.copy(timeline = log.snapshot()))
        }
        group.assertDoesNotExist()
        compose.onNodeWithText("Agent answer").assertExists()
        process.performClick()
        group.assertExists()
        process.performClick()
        group.assertDoesNotExist()
        compose.runOnIdle { fold = false }
        process.assertDoesNotExist()
        group.assertExists()
        compose.onNodeWithText("Agent answer").assertExists()
    }

    @Test fun anExpandedGoalSurvivesAThemeChangeAndWaitsForARealBudgetReading() {
        var pack by mutableStateOf(ThemePack.PAPER)
        var goal by mutableStateOf(AgentGoal("finish", "active", budget = 100L))
        val actions = AgentScreenActions(AgentControlActions(), host.controller.activity)
        val current = chat()
        compose.setContent {
            DshTheme(darkTheme = pack == ThemePack.TERMINAL_NOIR, themePack = pack) {
                AgentGoalStrip(current, goal, strings, actions) {}
            }
        }
        compose.onNodeWithTag("agent-goal").performClick()
        val budget = compose.onNodeWithText(strings.agentControlGoalBudget("0", "100"))
        budget.assertDoesNotExist()
        compose.runOnIdle {
            pack = ThemePack.TERMINAL_NOIR
            goal = goal.copy(used = 0L)
        }
        budget.assertExists()
    }

    @Test fun blockedGoalOpensItsReasonAndOffersContinueInsteadOfPause() {
        val goal = AgentGoal("finish", "blocked", used = 99L, budget = 100L, blocked = "awaiting review")
        val shown = chat(AgentTimelineSnapshot(goal = goal))
        show(AgentUiState(chat = shown.copy(capabilities = shown.capabilities.copy(goals = true))))
        compose.onNodeWithTag("agent-goal").performClick()
        compose.onNodeWithText("finish").assertExists()
        compose.onNodeWithText(strings.agentGoalPause).assertDoesNotExist()
        compose.onNodeWithTag("agent-goal-pause").performScrollTo().performClick()
        assertEquals(listOf("goal:Resume:null"), recorded())
    }

    private fun showChoosingLogin(
        pi: Boolean = false, pending: Boolean = false, configured: Boolean = false,
        terminal: ((String, () -> Boolean) -> Unit)? = null, current: () -> Boolean = { true },
    ): List<String> {
        val calls = CopyOnWriteArrayList<String>()
        val id = if (pi) "acp:pi" else "claude"
        val carrier = object : DshCarrier {
            override val kind = "fake"
            override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("No session should open")
            override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
                val request = args.getValue("request").jsonObject
                val op = request.getValue("op").jsonPrimitive.content
                val action = if (op == "auth") request.getValue("action").jsonPrimitive.content else op
                calls += action
                val reply = when {
                    action == "api-keys" -> """{"backend":"claude","active":"a","keys":[{"id":"a"}]}"""
                    action == "cancel" -> """{"backend":"claude","state":"cancelled"}"""
                    action == "login" && pi -> """{"backend":"acp:pi","state":"done","provider":"fixture"}"""
                    pending && (action == "login" || "loginId" in request) ->
                        """{"backend":"claude","loginId":"attempt","state":"starting"}"""
                    action == "login" -> """{"backend":"claude","state":"completed"}"""
                    action == "status" && pi && configured -> """{"backend":"acp:pi","login":true,"providers":[
                        {"id":"saved","name":"Saved","state":"ready","source":"stored"},
                        {"id":"host","name":"Host","state":"ready","source":"env"}]}"""
                    action == "logout" && pi -> """{"backend":"acp:pi","providers":[]}"""
                    action == "status" && pi -> """{"backend":"acp:pi","login":true,"providers":[
                        {"id":"fixture","name":"Fixture","signIn":"browser"}]}"""
                    action == "status" && configured && pending && "cancel" in calls ->
                        """{"backend":"claude","auth":"missing","login":true}"""
                    action == "status" && configured -> """{"backend":"claude","auth":"ok","login":true}"""
                    action == "status" && terminal != null -> """{"backend":"claude","auth":"missing","login":false}"""
                    action == "status" -> """{"backend":"claude","auth":"missing","login":true}"""
                    else -> error("Unexpected operation: $action")
                }
                return DshRpcResult.Ok(Json.parseToJsonElement("""{"ok":true,"result":$reply}"""))
            }
        }
        val backend = AgentBackendInfo(id, if (pi) "Pi" else "Claude", acp = pi, installed = true,
            auth = if (configured) "ok" else "missing")
        compose.setContent {
            DshTheme(darkTheme = false) {
                AgentSignInPage(carrier, backend, strings, local = false, current = current, onTerminal = terminal,
                    onChannels = null, back = {}, onChoose = if (configured) null else ({ events += id }))
            }
        }
        return calls
    }

    private fun loginRow(tag: String) = compose.onNodeWithTag(tag).also { row ->
        compose.waitUntil(5_000) {
            runCatching {
                compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag(tag))
                row.assertIsEnabled()
            }.isSuccess
        }
    }

    @Test fun useAnywayRequiresTheCurrentOwnerAndConsumesOnlyOneTap() {
        var current = true
        val calls = showChoosingLogin { current }
        val tap = checkNotNull(loginRow("agent-sign-in-use-anyway").fetchSemanticsNode().config[SemanticsActions.OnClick].action)
        compose.runOnIdle {
            current = false
            tap()
            assertEquals(emptyList<String>(), events)
            current = true
            tap()
            tap()
        }
        assertEquals(listOf("claude"), recorded())
        assertEquals(listOf("status"), calls)
    }

    private fun assertSignedInAccount() {
        // Success removes the account row's login action. The subtitle is a separate
        // semantics node once the row no longer merges children through clickable.
        compose.onNode(hasText(strings.agentLoginSignedIn("Claude")) and
            hasAnyAncestor(hasTestTag("agent-login-account")), useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag("agent-login-account").assertHasNoClickAction()
    }

    @Test fun terminalLoginNeedsATapAndLosesAccessWithTheHost() {
        var current = true
        var owner: (() -> Boolean)? = null
        val calls = showChoosingLogin(terminal = { command, valid ->
            events += command
            owner = valid
        }) { current }
        val row = loginRow("agent-login-terminal")
        assertEquals(emptyList<String>(), recorded())
        val old = checkNotNull(row.fetchSemanticsNode().config[SemanticsActions.OnClick].action)
        row.performClick()
        compose.runOnIdle {
            assertEquals(true, checkNotNull(owner).invoke())
            current = false
            assertEquals(false, checkNotNull(owner).invoke())
            old()
        }
        assertEquals(listOf("claude login"), recorded())
        assertEquals(listOf("status"), calls)
    }

    @Test fun signedInAccountStillRequiresConfirmationToSwitch() {
        val calls = showChoosingLogin(configured = true)
        loginRow("agent-login-switch").performClick()
        compose.onNodeWithText(strings.agentSignInSwitchTitle).assertExists()
        compose.onNodeWithText(strings.commonCancel).performClick()
        assertSignedInAccount()
        assertEquals(listOf("status"), calls)
    }

    @Test fun cancellingAnAccountSwitchRechecksTheHostBeforeClaimingAnAccountIsSignedIn() {
        val calls = showChoosingLogin(configured = true, pending = true)
        loginRow("agent-login-switch").performClick()
        compose.onNodeWithTag("agent-login-switch-confirm").performClick()
        loginRow("agent-login-cancel").performClick()
        compose.waitUntil(5_000) { "cancel" in calls && calls.last() == "status" }
        loginRow("agent-login-account").assertHasClickAction().assertTextContains(strings.agentSignInMissing)
        compose.onNodeWithTag("agent-login-switch").assertDoesNotExist()
        assertEquals(1, calls.count { it == "login" })
    }

    @Test fun piOnlyDisconnectsAStoredProviderAfterExplicitConfirmation() {
        val calls = showChoosingLogin(pi = true, configured = true)
        loginRow("agent-connected-host").assertHasNoClickAction()
        loginRow("agent-connected-saved").performClick()
        compose.onNodeWithText(strings.commonCancel).performClick()
        assertEquals(listOf("status"), calls)
        loginRow("agent-connected-saved").performClick()
        compose.onNodeWithText(strings.commonConfirm).performClick()
        compose.waitUntil(5_000) { "logout" in calls }
        assertEquals(listOf("status", "logout"), calls)
        assertEquals(emptyList<String>(), recorded())
    }

    @Test fun completedLoginSelectsOnceAfterShowingSuccessDespiteStaleAccountRecheck() {
        val calls = showChoosingLogin()
        loginRow("agent-login-account").assertTextContains(strings.agentControlAccount).performClick()
        compose.waitUntil(5_000) { calls.count { it == "status" } == 2 }
        assertSignedInAccount()
        compose.mainClock.advanceTimeBy(1_200)
        compose.waitUntil(5_000) { events.isNotEmpty() }
        assertEquals(listOf("claude"), recorded())
        assertEquals(listOf("status", "login", "status"), calls)
    }

    @Test fun losingTheHostDuringThePostLoginRecheckRetiresTheDelayedChoice() {
        var calls: List<String> = emptyList()
        calls = showChoosingLogin { calls.count { it == "status" } < 2 }
        loginRow("agent-login-account").performClick()
        compose.waitUntil(5_000) { calls.count { it == "status" } == 2 }
        assertSignedInAccount()
        compose.mainClock.advanceTimeBy(1_200)
        assertEquals(emptyList<String>(), recorded())
    }

    @Test fun abandoningAPendingLoginNeverSelectsTheBackend() {
        val calls = showChoosingLogin(pending = true)
        loginRow("agent-login-account").performClick()
        val cancel = loginRow("agent-login-cancel")
        compose.onNodeWithTag("agent-sign-in-use-anyway").assertDoesNotExist()
        cancel.performClick()
        loginRow("agent-sign-in-use-anyway").assertIsDisplayed()
        compose.mainClock.advanceTimeBy(2_100)
        assertEquals(emptyList<String>(), recorded())
        assertEquals(1, calls.count { it == "cancel" })
    }

    @Test fun returningFromKeysSelectsOnlyAfterTheHostConfirmsTheActiveEntry() {
        val calls = showChoosingLogin()
        loginRow("agent-login-keys").performClick()
        loginRow("agent-key-0").assertIsDisplayed()
        compose.onNodeWithContentDescription(strings.commonBack).performClick()
        compose.waitUntil(5_000) { events.isNotEmpty() }
        assertEquals(listOf("claude"), recorded())
        assertEquals(listOf("status", "api-keys", "api-keys"), calls)
    }

    @Test fun piChoosesAfterTheSelectedProviderConnectsAndIsRechecked() {
        val calls = showChoosingLogin(pi = true)
        loginRow("agent-provider-oauth-fixture").performClick()
        compose.waitUntil(5_000) { events.isNotEmpty() }
        assertEquals(listOf("acp:pi"), recorded())
        assertEquals(listOf("status", "login", "status"), calls)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun embeddedDrawerUsesTheSelectedBackendAndDirectoryOnTheRouteChannelAndNeverReopensCurrent() {
        val calls = CopyOnWriteArrayList<JsonObject>()
        fun JsonObject.field(name: String) = get(name)?.jsonPrimitive?.content
        fun opens() = calls.filter { it.field("op") == "open" }
        val carrier = object : DshCarrier {
            override val kind = "fake"
            override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("No open has completed")
            override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
                val request = args.getValue("request").jsonObject
                calls += request
                val reply = when (request.field("op")) {
                    "list" -> """{"backends":[{"id":"claude","installed":true,"resumable":true}]}"""
                    "sessions" -> """{"sessions":[{"id":"history","title":"Saved","cwd":"/project"}]}"""
                    // Keep the host reply pending. A second tap must not issue another open
                    // even before the first live snapshot arrives.
                    "open" -> awaitCancellation()
                    else -> error("Unexpected request")
                }
                return DshRpcResult.Ok(Json.parseToJsonElement("""{"ok":true,"result":$reply}"""))
            }
        }
        var current = true
        val drawer = AgentDrawerBinding("claude", "/project")
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(DpSize(1100.dp, 800.dp))) {
                DshTheme(darkTheme = false) {
                    ChatHomeShell(emptyList(), ChatHomeLabels.from(strings), onOpenSession = { error("DSH") },
                        onNewSession = { error("DSH") }, onOpenSettings = {}, engineChosenId = "claude",
                        agentSessions = drawer.source(emptyList())) {
                        AgentRoute(carrier, strings, onBack = {}, current = { current }, initialBackend = "claude",
                            newChatCwd = { "/project" }, agentDrawer = drawer)
                    }
                }
            }
        }
        val tag = "home-agent-session-history"
        compose.waitUntil(5_000) { opens().size == 1 && compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
        val read = calls.single { it.field("op") == "sessions" }
        assertEquals("claude", read.field("backend"))
        assertEquals("/project", read.field("cwd"))
        assertEquals(strings.locale.tag, read.field("lang"))
        compose.onNodeWithTag(tag).performClick()
        compose.waitUntil(5_000) { opens().size == 2 }
        compose.onNodeWithTag(tag).assertIsSelected().performClick()
        val resume = opens().last().getValue("target").jsonObject
        assertEquals("resume", resume.field("kind"))
        assertEquals("history", resume.field("sessionId"))
        compose.onNodeWithTag(ChatHomeTags.NewChat).performClick()
        compose.waitUntil(5_000) { opens().size == 3 }
        compose.runOnIdle { current = false }
        compose.onNodeWithTag(tag).performClick()
        compose.onNodeWithTag(ChatHomeTags.NewChat).performClick()
        compose.waitForIdle()
        assertEquals(1, calls.count { it.field("op") == "list" })
        assertEquals(1, calls.count { it.field("op") == "sessions" })
        assertEquals(listOf("create", "resume", "create"), opens().map { it.getValue("target").jsonObject.field("kind") })
        for (request in opens()) {
            assertEquals("claude", request.field("backend"))
            assertEquals("/project", request.getValue("target").jsonObject.field("cwd"))
        }
    }

    @Test fun channelEntrySurvivesMissingNativeDshAndLoginUsesTheHostTargetRatherThanAnOauthHint() {
        val carrier = object : DshCarrier {
            override val kind = "fake"
            override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("No session should open")
            override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
                val op = args.getValue("request").jsonObject.getValue("op").jsonPrimitive.content
                val reply = when (op) {
                    "list" -> """{"backends":[{"id":"claude","installed":true,"auth":"missing"},
                        {"id":"acp:dsh","kind":"acp","installed":true}]}"""
                    "auth" -> """{"backend":"claude","auth":"missing"}"""
                    else -> error("Unexpected operation: $op")
                }
                return DshRpcResult.Ok(Json.parseToJsonElement("""{"ok":true,"result":$reply}"""))
            }
        }
        var providers by mutableStateOf(true)
        var current = true
        compose.setContent {
            DshTheme(darkTheme = false) {
                AgentRoute(carrier, strings, onBack = {}, current = { current },
                    onChannels = { events += "all" },
                    channelEntry = { _, open ->
                        DshSettingsRow("Work、Home", Modifier.testTag("directory-entry"), onClick = open)
                    },
                    channelLabel = { _, id -> if (id == "claude") "Work" else null },
                    onBackendChannels = { events += it },
                    onProviders = if (providers) ({ events += "providers" }) else null)
            }
        }
        fun waitFor(tag: String) = compose.waitUntil(5_000) {
            compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
        }
        waitFor("directory-entry")
        compose.onNodeWithTag("directory-entry").performClick()
        val openProviders = checkNotNull(compose.onNodeWithTag("agents-dsh").fetchSemanticsNode()
            .config[SemanticsActions.OnClick].action)
        compose.onNodeWithTag("agents-dsh").performClick()
        compose.onNodeWithTag(AgentTags.backend("acp:dsh")).assertDoesNotExist()
        compose.runOnIdle { providers = false }
        compose.onNodeWithTag("agents-dsh").assertDoesNotExist()
        compose.runOnIdle { openProviders() }
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag(AgentTags.backend("acp:dsh")))
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag("directory-entry"))
        val row = compose.onNodeWithTag("directory-entry")
        val stale = checkNotNull(row.fetchSemanticsNode().config[SemanticsActions.OnClick].action)
        row.performClick()
        compose.onNodeWithTag("agent-sign-in-claude").performScrollTo().performClick()
        waitFor("sign-in-channels")
        compose.waitUntil(5_000) { runCatching { compose.onNodeWithTag("sign-in-channels").assertIsEnabled() }.isSuccess }
        compose.runOnIdle { stale() }
        compose.onNodeWithTag("agent-login-keys").assertDoesNotExist()
        compose.onNodeWithTag("agent-sign-in-use-anyway").assertDoesNotExist()
        compose.onNodeWithTag("sign-in-channels").assertTextContains("Work").performClick()
        compose.runOnIdle { current = false }
        compose.onNodeWithTag("sign-in-channels").performClick()
        assertEquals(listOf("all", "providers", "all", "claude"), recorded())
    }

    @Test fun returningFromLoginKeepsEqualBackendRowsClickableAndRejectsTheOldSettingsButton() {
        var detections = 0
        val carrier = object : DshCarrier {
            override val kind = "fake"
            override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("No live session")
            override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
                val reply = when (args.getValue("request").jsonObject.getValue("op").jsonPrimitive.content) {
                    "list" -> """{"backends":[{"id":"claude","installed":true,"auth":"missing"}]}"""
                    "auth" -> """{"backend":"claude","auth":"missing"}"""
                    else -> error("Unexpected operation")
                }
                return DshRpcResult.Ok(Json.parseToJsonElement("""{"ok":true,"result":$reply}"""))
            }
        }
        compose.setContent {
            DshTheme(darkTheme = true) {
                AgentRoute(carrier, strings, onBack = {}, onDetected = { detections++ },
                    onBackendSettings = { events += it.id }, onBackendChannels = {})
            }
        }
        compose.waitUntil(5_000) { detections == 1 }
        val settings = compose.onNodeWithTag("agent-settings-claude")
        val old = checkNotNull(settings.fetchSemanticsNode().config[SemanticsActions.OnClick].action)
        val login = compose.onNodeWithTag("agent-sign-in-claude")
        login.performScrollTo().performClick()
        compose.onNodeWithContentDescription(strings.commonBack).performClick()
        compose.waitUntil(5_000) { detections == 2 }
        compose.runOnIdle { old() }
        assertEquals(emptyList<String>(), recorded())
        settings.performScrollTo().performClick()
        assertEquals(listOf("claude"), recorded())
        login.performScrollTo().performClick()
        compose.onNodeWithTag("agent-login-page").assertIsDisplayed()
    }

    @Test fun liveInventoryUsesTheHostDirectoryAndOwnSettingsCallbacksWithoutASlashPalette() {
        val active = chat()
        val missing = AgentBackendInfo("claude", "Claude", acp = false, installed = true, auth = "missing")
        var backend by mutableStateOf(missing, referentialEqualityPolicy())
        var route by mutableStateOf<String?>(strings.channelOfficial)
        compose.setContent {
            DshTheme(darkTheme = false) {
                val actions = AgentScreenActions(AgentControlActions(), host.controller.activity,
                    keyPage = { _, _, _ -> Text("editor") },
                    inventoryActions = AgentInventoryActions(
                        channelLabel = { route }, channels = { events += "channels" },
                        settings = { events += "settings" }, signIn = { events += "login" },
                    ))
                AgentInventoryPage(active, backend, InventoryPart.Settings, strings, actions) {}
            }
        }
        val login = compose.onNodeWithTag("agent-inventory-login")
        val old = checkNotNull(login.fetchSemanticsNode().config[SemanticsActions.OnClick].action)
        compose.runOnIdle { backend = missing.copy() }
        compose.runOnIdle { old() }
        assertEquals(emptyList<String>(), recorded())
        login.performScrollTo().performClick()
        compose.onNodeWithTag("agent-settings-keys").assertDoesNotExist()
        compose.onNodeWithTag("agent-settings-channels").performScrollTo().performClick()
        compose.onNodeWithTag("agent-inventory-settings").performScrollTo().performClick()
        compose.runOnIdle { backend = missing.copy(auth = "ok") }
        login.assertDoesNotExist()
        compose.runOnIdle {
            old()
            route = null
            backend = missing.copy(apiKey = buildJsonObject {})
        }
        login.assertDoesNotExist()
        compose.onNodeWithTag("agent-settings-channels").assertDoesNotExist()
        compose.onNodeWithTag("agent-settings-keys").performScrollTo().performClick()
        compose.onNodeWithText("editor").assertExists()
        assertEquals(listOf("login", "channels", "settings"), recorded())
    }

    @Test fun backendsOfferWhatTheyCanDo() {
        show(
            AgentUiState(
                backends = listOf(
                    AgentBackendInfo("claude", "Claude Code", acp = false, installed = true, resumable = true),
                    AgentBackendInfo("codex", "Codex", acp = false, installed = true, auth = "missing"),
                ),
            ),
        )
        compose.onNodeWithTag(AgentTags.newChat("claude")).performClick()
        compose.onNodeWithTag(AgentTags.history("claude")).performClick()
        compose.onNodeWithTag(AgentTags.newChat("codex")).assertIsNotEnabled()
        assertEquals(listOf("new:claude", "history:claude"), recorded())
    }

    @Test fun permissionAndQuestionCardsReportTheChoice() {
        show(
            AgentUiState(
                chat = chat(
                    AgentTimelineSnapshot(
                        permissions = listOf(AgentPermissionRequest("r", "shell", "ls", emptyList())),
                        questions = listOf(
                            AgentQuestionRequest(
                                "q",
                                listOf(
                                    AgentQuestionItem(
                                        "Which?",
                                        null,
                                        null,
                                        listOf(AgentQuestionOption("A", null)),
                                        multiSelect = false,
                                    ),
                                ),
                                secret = false,
                                link = null,
                                allowsFreeText = false,
                            ),
                        ),
                    ),
                ),
            ),
        )
        compose.onNodeWithText(strings.commonWaitingApproval).assertExists()
        compose.onNodeWithText(strings.chatAllowOnce).performScrollTo().performClick()
        compose.onNodeWithText(strings.chatSubmit).assertIsNotEnabled()
        compose.onNodeWithText("A").performScrollTo().performClick()
        compose.onNodeWithText(strings.chatSubmit).performScrollTo().assertIsEnabled().performClick()
        assertEquals(listOf("respond:r:allow-once", "answer:q:[[A]]"), recorded())
    }

    @Test fun sessionPermissionIsSeparateFromTheBackendRuleAndConfirmationBelongsToOneCard() {
        val prompt = AgentPermissionRequest("r", "bash", "npm test", listOf(
            AgentPermissionChoice("once", "allow-once", "Once"),
            AgentPermissionChoice("always", "allow-always", "Always allow: npm test"),
        ), displayReason = mapOf("zh" to "需要授权"), description = "Run checks", command = true)
        fun showing(request: AgentPermissionRequest) = AgentUiState(
            chat = chat(AgentTimelineSnapshot(permissions = listOf(request))))
        show(showing(prompt))
        compose.onNodeWithText(strings.chatApproveCommand).assertExists()
        compose.onNodeWithContentDescription(strings.agentCustomCopyCommand).assertExists()
        compose.onNodeWithText("npm test").assertExists()
        compose.onNodeWithText("Run checks").assertExists()
        compose.onNodeWithText("需要授权").assertExists()
        compose.onNodeWithTag("approval-allow-always").performScrollTo().performClick()
        compose.onNodeWithTag("approval-allow-session").performScrollTo().performClick()
        compose.onNodeWithText(strings.riskAllowForChatBody).assertExists()
        compose.onNodeWithText(strings.commonCancel).performClick()
        assertEquals(listOf("respond:r:allow-always"), recorded())
        compose.onNodeWithTag("approval-allow-session").performScrollTo().performClick()
        compose.runOnIdle { state = showing(prompt.copy(ticket = AgentWorkId())) }
        compose.onNodeWithTag("risk-confirm").assertDoesNotExist()
        compose.onNodeWithTag("approval-allow-session").performScrollTo().performClick()
        compose.onNodeWithTag("risk-confirm").performClick()
        assertEquals(listOf("respond:r:allow-always", "session:r:true"), recorded())
        compose.runOnIdle {
            state = showing(prompt.copy(choices = listOf(AgentPermissionChoice("no", "reject", "No"))))
        }
        compose.onNodeWithTag("approval-allow-session").assertDoesNotExist()
        compose.onNodeWithTag("approval-allow-always").assertDoesNotExist()
    }

    @Test fun theModeCapsuleCanTurnOffSyntheticSessionGrantsEvenOnOlderHosts() {
        val live = chat()
        val normal = AgentSessionCapabilities(mode = "default")
        show(AgentUiState(chat = live.copy(capabilities = normal)))
        compose.onNodeWithTag("agent-mode-quick-reset").assertDoesNotExist()
        compose.runOnIdle {
            state = AgentUiState(chat = live.copy(capabilities = normal.copy(
                mode = "bypassPermissions", syntheticBypass = true)))
        }
        compose.onNodeWithContentDescription(strings.agentControlModeSemantics(strings.agentModeBypass))
            .assertWidthIsEqualTo(40.dp).performSemanticsAction(SemanticsActions.OnLongClick)
        assertEquals(listOf("mode:default:false"), recorded())
    }

    @Test fun longPlanDisclosureKeepsTheDecisionOutsideTheScrolledText() {
        val detail = (1..80).joinToString("\n") { "Step $it" }
        val plan = AgentQuestionRequest("q", listOf(AgentQuestionItem("Plan?", null, detail, emptyList(), false)),
            false, null, true, dedicated = true, planReview = AgentPlanReview("Accept", listOf("Alternate"), "Revise"))
        show(AgentUiState(chat = chat(AgentTimelineSnapshot(questions = listOf(plan)))))
        val toggle = compose.onNodeWithTag("agent-plan-toggle")
        toggle.performScrollTo().performClick()
        compose.onNodeWithTag("agent-plan-detail").assertExists()
        compose.onNodeWithText("Alternate").performScrollTo().assertIsDisplayed()
        toggle.performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithTag("agent-plan-detail").assertDoesNotExist()
        assertEquals(emptyList<String>(), recorded())
    }

    @Test fun planReviewOnlySendsTheRequestedRevisionAfterConfirmation() {
        val plan = AgentQuestionRequest("q", listOf(AgentQuestionItem("Plan?", null, "Details", emptyList(), false)),
            false, null, true, dedicated = true, planReview = AgentPlanReview("Accept", listOf("Alternate"), "Revise"))
        show(AgentUiState(chat = chat(AgentTimelineSnapshot(questions = listOf(plan)))))
        compose.onNodeWithText("Alternate").assertExists()
        compose.onNodeWithText("Revise").performScrollTo().performClick()
        val note = compose.onNodeWithTag("agent-plan-note").assertIsDisplayed()
        val changes = (1..6).joinToString("\n") { "more tests $it" }
        note.performTextInput(changes)
        note.assertTextContains(changes)
        assertEquals(emptyList<String>(), recorded())
        compose.onNodeWithText(strings.agentPlanReviewSendNote).assertIsDisplayed().assertIsEnabled().performClick()
        assertEquals(listOf("answer:q:[[Revise]]:$changes"), recorded())
    }

    @Test fun replacingAnAuthCardDropsTheInputEvenForTheSameRequestId() {
        fun request() = AgentQuestionRequest("auth", listOf(AgentQuestionItem("Code?", null, null, emptyList(), false)),
            true, null, true)
        show(AgentUiState(chat = chat(AgentTimelineSnapshot(questions = listOf(request())))))
        compose.onNodeWithTag("agent-auth-input").performScrollTo().performTextInput("fixture")
        compose.onNodeWithText(strings.agentAuthSubmit).assertIsEnabled()
        compose.runOnIdle {
            state = state.copy(chat = state.chat!!.copy(timeline = AgentTimelineSnapshot(questions = listOf(request()))))
        }
        compose.onNodeWithText(strings.agentAuthSubmit).assertIsNotEnabled()
        assertEquals(emptyList<String>(), recorded())
    }

    @Test fun modelDialogOffersTheLiveChannelAndBackendSettingsEvenWithoutModelChoices() {
        compose.setContent {
            DshTheme(darkTheme = false) {
                ControlsDialog(chat(), strings, AgentControlActions(), channel = "Work",
                    onChannel = { events += "channel" }, onSettings = { events += "settings" }) {}
            }
        }
        compose.onNodeWithText("Work").assertExists()
        compose.onNodeWithTag("agent-route-claude").performScrollTo().performClick()
        compose.onNodeWithTag("agent-model-settings").performScrollTo().performClick()
        assertEquals(listOf("channel", "settings"), recorded())
    }

    @Test fun aNewChatDefaultShowsTheSavedChoiceAndRequiresItsOwnBypassConfirmation() {
        val caps = AgentSessionCapabilities(mode = "bypassPermissions", modes = listOf(
            AgentOption("default", "Ask"), AgentOption("bypassPermissions", "Skip"), AgentOption("plan", "Plan")))
        var live by mutableStateOf(chat().copy(capabilities = caps, modeDefault = AgentModeDefault("default")))
        compose.setContent {
            DshTheme(darkTheme = false) {
                ControlsDialog(live, strings, AgentControlActions(
                    onDefaultMode = { mode, accepted -> events += "save:$mode:$accepted" },
                    onMode = { _, _ -> error("saving a default must not switch the live conversation") },
                )) {}
            }
        }
        val button = compose.onNodeWithTag(AgentControlTags.SetDefault)
        compose.onNodeWithText(strings.nearbyNewChatDefault("Ask")).assertExists()
        button.performScrollTo().performClick()
        compose.onNodeWithText(strings.commonCancel).performClick()
        button.performScrollTo().performClick()
        compose.onNodeWithText(strings.riskFullAccessAction).assertExists()
        compose.runOnIdle { live = live.copy(capabilities = caps.copy(mode = "plan")) }
        compose.onNodeWithText(strings.riskFullAccessAction).assertDoesNotExist()
        assertEquals(emptyList<String>(), recorded())
        button.performScrollTo().performClick()
        assertEquals(listOf("save:plan:false"), recorded())
        compose.runOnIdle { live = live.copy(capabilities = caps, modeDefault = AgentModeDefault("default", saveFailed = true)) }
        compose.onNodeWithText(strings.commonSaveFailedRetry).assertExists()
        button.performScrollTo().performClick()
        compose.onNodeWithText(strings.riskFullAccessAction).performClick()
        assertEquals(listOf("save:plan:false", "save:bypassPermissions:true"), recorded())
        compose.runOnIdle { live = live.copy(modeDefault = AgentModeDefault("bypassPermissions")) }
        compose.onNodeWithText(strings.nearbyNewChatDefault("Skip")).assertExists()
        button.assertDoesNotExist()
        compose.onNodeWithTag(AgentControlTags.Dialog).assertExists()
    }

    @Test fun aBypassModeNeedsConfirmation() {
        show(
            AgentUiState(
                chat = chat().copy(
                    capabilities = AgentSessionCapabilities(
                        models = listOf(AgentOption("m1", "One"), AgentOption("m2", "Two")),
                        model = "m1",
                        modes = listOf(AgentOption("default", "Ask"), AgentOption("bypassPermissions", "Skip")),
                        mode = "default",
                    ),
                ),
            ),
        )
        compose.onNodeWithTag(AgentControlTags.Open).performClick()
        compose.onNodeWithTag(AgentControlTags.model("m1")).assertIsSelected()
        compose.onNodeWithTag(AgentControlTags.model("m2")).performScrollTo().performClick()
        compose.onNodeWithTag(AgentControlTags.Modes).performClick()
        compose.onNodeWithTag(AgentControlTags.mode("bypassPermissions")).performScrollTo().performClick()
        assertEquals(listOf("open-controls", "model:m2"), recorded())
        compose.onNodeWithText(strings.riskFullAccessAction).performClick()
        assertEquals("mode:bypassPermissions:true", recorded().last())
    }

    @Test fun compactWarningOpensPermissionsAndShowsTheCorrectFailureAndReadRetryInPlace() {
        val caps = AgentSessionCapabilities(
            models = listOf(AgentOption("m", "Model")), model = "m",
            modes = listOf(AgentOption("default", "Default"), AgentOption("bypassPermissions", "Bypass permissions")),
            mode = "bypassPermissions",
        )
        show(AgentUiState(chat = chat().copy(capabilities = caps)))
        compose.onNodeWithTag("agent-mode-quick-reset").assertDoesNotExist()
        compose.onNodeWithContentDescription(strings.agentControlModeSemantics(strings.agentModeBypass))
            .assertHeightIsEqualTo(40.dp).assertWidthIsEqualTo(40.dp).performClick()
        compose.onNodeWithTag(AgentControlTags.Modes).assertIsSelected()
        compose.onNodeWithTag(AgentControlTags.mode("bypassPermissions")).assertIsSelected()
        compose.onNodeWithTag(AgentControlTags.mode("default")).assertTextContains(strings.commonDefault)
        compose.onNodeWithTag(AgentControlTags.model("m")).assertDoesNotExist()
        compose.runOnIdle { state = state.copy(notice = AgentNotice.ConfigUnconfirmed("claude", AgentSetting.MODE)) }
        compose.onNodeWithText(strings.agentControlMode + " · " + strings.hostCardUnconfirmed).assertIsDisplayed()
        compose.runOnIdle { state = state.copy(notice = AgentNotice.ConfigReadFailed) }
        compose.onNodeWithText(strings.featuresLoadFailed).assertIsDisplayed()
        compose.onNodeWithTag(AgentActivityTags.Retry).performClick()
        assertEquals(listOf("open-controls", "refresh"), recorded())
    }

    @Test fun emptyCodexCatalogKeepsThePickerAndAllowsRetryOnTheSameAttachment() {
        val pending = AgentSessionCapabilities(model = "m1", modelsDeclared = true,
            modes = listOf(AgentOption("default", "Default")), mode = "default")
        val shown = chat().copy(backendId = "codex", key = "codex/s1", capabilities = pending)
        show(AgentUiState(chat = shown))
        compose.onNodeWithTag(AgentControlTags.Open).performClick()
        compose.onNodeWithTag(AgentControlTags.Models).assertIsSelected()
        compose.onNodeWithTag(AgentControlTags.RetryModels).performClick()
        compose.runOnIdle { state = state.copy(chat = shown.copy(capabilities = pending.copy(
            models = listOf(AgentOption("m1", "Current"), AgentOption("m2", "Next")),
        ))) }
        compose.onNodeWithTag(AgentControlTags.RetryModels).assertDoesNotExist()
        compose.onNodeWithTag(AgentControlTags.model("m1")).assertIsSelected()
        compose.onNodeWithTag(AgentControlTags.model("m2")).performClick()
        assertEquals(listOf("open-controls", "refresh", "model:m2"), recorded())
    }

    @Test fun modelQueryMatchesAnIdOutsideTheViewportAndEffortOnlyExpandsOnRequest() {
        val caps = AgentSessionCapabilities(
            models = (1..80).map { AgentOption("model-$it", "Option $it") }, model = "model-1",
            efforts = listOf(AgentOption("high", "High")), effort = "high",
        )
        show(AgentUiState(chat = chat().copy(capabilities = caps)))
        compose.onNodeWithTag(AgentControlTags.Open).performClick()
        compose.onNodeWithTag(AgentControlTags.model("model-1")).assertIsSelected()
        compose.onNodeWithTag(AgentControlTags.effort("high")).assertDoesNotExist()
        compose.onNodeWithTag(AgentControlTags.Efforts).performClick()
        compose.onNodeWithTag(AgentControlTags.effort("high")).assertIsSelected()
        compose.onNodeWithTag(AgentControlTags.Efforts).performClick()
        compose.onNodeWithTag(ChatModelSheetTags.Search).performTextInput("MODEL-80")
        compose.onNodeWithTag(AgentControlTags.model("model-1")).assertDoesNotExist()
        compose.onNodeWithTag(AgentControlTags.model("model-80")).performClick()
        assertEquals(listOf("open-controls", "model:model-80"), recorded())
    }

    @Test fun overviewKeepsTheFullHostPathBehindItsFolderSummary() {
        val directory = "/work/my-project"
        val session = chat().copy(cwd = directory, instanceId = "attached", sessionId = "s1",
            channelName = "Pinned", capabilities = AgentSessionCapabilities(model = "model-id",
                models = listOf(AgentOption("model-id", "Medium"))))
        val live = AgentLiveSession("claude/s1", "claude", "s1", directory, "idle", instanceId = "replacement",
            activeChannel = Json.parseToJsonElement("""{"name":"New route"}""").jsonObject)
        show(AgentUiState(chat = session, live = listOf(live)))
        compose.onNodeWithTag("chat-title-pill").performClick()
        compose.onNodeWithTag("agent-overview-model").assertTextContains("Pinned · Medium")
        compose.runOnIdle { state = state.copy(live = listOf(live.copy(instanceId = "attached"))) }
        compose.onNodeWithTag("agent-overview-model").assertTextContains("New route · Medium")
        val legacy = session.copy(instanceId = null)
        assertEquals("Pinned", legacy.modelChannel(listOf(live.copy(instanceId = null))))
        assertEquals("Pinned", session.modelChannel(listOf(live.copy(instanceId = "attached", catalogScope = "other"))))
        compose.onNodeWithTag("agent-overview-directory").assertDoesNotExist()
        compose.onNodeWithTag("agent-overview-location").performScrollTo().performClick()
        compose.onNodeWithTag("agent-overview-directory").assertTextContains(directory)
        compose.onNodeWithTag("agent-overview-location").performClick()
        compose.onNodeWithTag("agent-overview-directory").assertDoesNotExist()
    }

    @Test fun nonQueueingAcpOffersOnlyInterruptWhileTheAgentIsBusy() {
        val acp = AgentChat("acp:qwen", id = 1, key = "acp:qwen/s1", connection = AgentConnection.Connected,
            timeline = AgentTimelineSnapshot(running = true))
        show(AgentUiState(chat = acp))
        compose.onNodeWithTag(ChatComposerTags.Field).performTextInput("first")
        compose.onNodeWithTag(ChatComposerTags.Primary).performSemanticsAction(SemanticsActions.OnLongClick)
        compose.onNodeWithTag("send-mode-steer").assertDoesNotExist()
        compose.onNodeWithTag("send-mode-queue").assertDoesNotExist()
        compose.onNodeWithTag("send-mode-interrupt").performClick()
        assertEquals(listOf("interrupt:first"), recorded())
    }

    private fun enterAndSendPrompt(text: String) {
        val field = compose.onNodeWithTag(ChatComposerTags.Field)
        field.assertTextContains("").performTextInput(text)
        field.assertIsFocused().assertTextContains(text)
        // The same tag also identifies Stop. Click the current Send action directly
        // so a moving IME inset cannot displace the target between down and up.
        compose.onNodeWithTag(ChatComposerTags.Primary)
            .assertIsDisplayed().assertIsEnabled()
            .assertContentDescriptionEquals(ChatComposerLabels.from(strings).send)
            .performSemanticsAction(SemanticsActions.OnClick) { click -> assertTrue(click()) }
    }

    @Test fun aHostSteerPreferenceSelectsSteerOrInterruptOnlyForARunningPrompt() {
        val active = chat(AgentTimelineSnapshot(running = true))
        show(AgentUiState(chat = active), busySteer = true)
        enterAndSendPrompt("first")
        assertEquals(listOf("mode:true:first"), recorded())
        compose.runOnIdle {
            state = state.copy(chat = AgentChat("acp:qwen", id = 2, key = "acp:qwen/s1",
                connection = AgentConnection.Connected, timeline = AgentTimelineSnapshot(running = true)))
        }
        compose.onNodeWithTag(ChatComposerTags.Primary)
            .assertContentDescriptionEquals(ChatComposerLabels.from(strings).stop)
        enterAndSendPrompt("second")
        assertEquals("interrupt:second", recorded().last())
        assertEquals(listOf("mode:true:first", "interrupt:second"), recorded())
    }

    @Test fun aHostSteerPreferenceSendsNormallyWhenAcpIsIdle() {
        val idle = AgentChat("acp:qwen", id = 2, key = "acp:qwen/s1", connection = AgentConnection.Connected)
        show(AgentUiState(chat = idle), busySteer = true)
        enterAndSendPrompt("idle")
        assertEquals(listOf("send:idle"), recorded())
    }

    @Test fun failedHostSetupShowsPhoneGuidanceAndKeepsUnrecognizedDiagnostics() {
        val sdk = "The Claude Agent SDK is not installed: run pnpm add @anthropic-ai/claude-agent-sdk@0.3.346 in the dsh-tui install directory"
        show(AgentUiState(chat = chat(), notice = AgentNotice.Failed(sdk)))
        compose.onNodeWithText("主机缺少 Claude Agent SDK。请在主机上安装 Claude Agent SDK 0.3.346 后重试。").assertExists()
        compose.onNodeWithText(sdk).assertDoesNotExist()
        val diagnostic = "Cannot open /src/dsh-tui/config"
        compose.runOnIdle { state = state.copy(notice = AgentNotice.Failed(diagnostic)) }
        compose.onNodeWithText(diagnostic).assertExists()
    }

    @Test fun plainStopKeepsTheComposerWritableAndAllowsHoldingButNotSending() {
        val active = chat(AgentTimelineSnapshot(running = true)).copy(stopping = true)
        show(AgentUiState(chat = active))
        val key = compose.onNodeWithTag(ChatComposerTags.Primary)
        key.assertIsNotEnabled()
        val field = compose.onNodeWithTag(ChatComposerTags.Field)
        field.performTextInput("for later")
        key.assertIsNotEnabled()
        compose.onNodeWithTag("agent-hold").performClick()
        compose.onNodeWithTag("agent-held").performClick()
        compose.onNodeWithTag("agent-restore-0").performClick()
        field.assertTextContains("for later")
        key.assertIsNotEnabled()
        compose.runOnIdle { state = state.copy(chat = active.copy(stopping = false, timeline = AgentTimelineSnapshot())) }
        field.assertTextContains("for later")
        key.assertIsEnabled()
        assertTrue(recorded().isEmpty())
    }

    @Test fun holdingAndRestoringAnAgentMessageDoesNotSubmitOrOverwriteAnotherDraft() {
        show(AgentUiState(chat = chat()))
        compose.onNodeWithTag(ChatComposerTags.Field).performTextInput("hold this")
        compose.onNodeWithTag("agent-hold").performClick()
        compose.onNodeWithTag(ChatComposerTags.Field).performTextInput("keep too")
        compose.onNodeWithTag("agent-hold").performClick()
        compose.onNodeWithTag("agent-held").performClick()
        compose.onNodeWithTag("agent-restore-0").performClick()
        compose.onNodeWithTag(ChatComposerTags.Field).assertTextContains("hold this")
        compose.onNodeWithTag("agent-held").assertExists()
        assertTrue(recorded().isEmpty())
    }

    @Test fun aLateReceiptForADifferentEditorSnapshotDoesNotClearTheNewSubmission() {
        show(AgentUiState(chat = chat()))
        compose.onNodeWithTag(ChatComposerTags.Field).performTextInput("new attachment note")
        compose.onNodeWithTag(ChatComposerTags.Primary).performClick()
        compose.runOnIdle { state = state.copy(chat = state.chat!!.copy(acceptedCount = 1,
            acceptedDraft = io.github.kouzakiumi.dsh_pocket.chat.ChatDraftSubmission("earlier message"))) }
        compose.onNodeWithTag(ChatComposerTags.Field).assertTextContains("new attachment note")
    }

    @Test fun theDraftClearsOnlyOnceAccepted() {
        show(AgentUiState(chat = chat()))
        compose.onNodeWithTag(ChatComposerTags.Field).performTextInput("hello")
        compose.onNodeWithTag(ChatComposerTags.Primary).performClick()
        compose.onNodeWithText("hello").assertExists()
        compose.runOnIdle { state = state.copy(chat = state.chat!!.copy(acceptedCount = 1)) }
        compose.onNodeWithText("hello").assertDoesNotExist()
        assertEquals(listOf("send:hello"), recorded())
    }

    @Test fun welcomeCardsFillAndFocusTheEditorWithoutSending() {
        show(AgentUiState(chat = chat()))
        compose.onNodeWithTag("chat-suggest-0").performScrollTo().performClick()
        compose.onNodeWithTag(ChatComposerTags.Field).assertIsFocused().assertTextContains(strings.agentSuggestExplainPrompt)
        assertEquals(emptyList<String>(), recorded())
    }

    @Test fun compactAgentWelcomeKeepsItsMarkAndMatchesTheHeightOfTheOtherSetupOptions() {
        val pack = ThemePack("fixture", "Fixture", emptyState = ThemeEmptyStateSpec(
            layout = ThemeEmptyLayout.compact, heroStyle = ThemeHeroStyle.hidden))
        val capabilities = AgentSessionCapabilities(mode = "default", modes = listOf(AgentOption("default", "Ask")))
        var live by mutableStateOf(chat().copy(capabilities = capabilities))
        val presses = mutableListOf<String>()
        compose.setContent {
            DshTheme(darkTheme = true, themePack = pack) {
                CompositionLocalProvider(LocalChatPreferences provides ChatPreferences(animations = false)) {
                    Box(Modifier.size(340.dp, 320.dp)) {
                        AgentWelcome(live, if (live.backendId == "claude") "Claude" else "Demo", strings,
                            onSuggestion = { presses += it }, onControls = { presses += "mode" }, onResetMode = {},
                            onPickEngine = {}, onWorkspace = {})
                    }
                }
            }
        }
        compose.onNodeWithTag("agent-welcome-mark").assertHeightIsEqualTo(34.dp)
        compose.onNodeWithTag(AgentTags.PickEngine).performScrollTo().assertHeightIsEqualTo(32.dp)
        compose.onNodeWithTag(AgentTags.Workspace).performScrollTo().assertHeightIsEqualTo(32.dp)
        compose.onNodeWithContentDescription(strings.agentControlModeSemantics("Ask"))
            .performScrollTo().assertHeightIsEqualTo(32.dp).performClick()
        compose.onNodeWithTag("chat-suggest-0").performScrollTo().performClick()
        compose.runOnIdle {
            assertEquals(listOf("mode", strings.agentSuggestExplainPrompt), presses)
            live = live.copy(backendId = "acp:custom", capabilities = AgentSessionCapabilities(mode = "default"))
        }
        compose.onNodeWithTag("agent-welcome-mark").assertDoesNotExist()
        compose.onNodeWithTag("agent-welcome-initials").performScrollTo().assertHeightIsEqualTo(42.dp)
        compose.onNodeWithTag(AgentControlTags.Open).assertDoesNotExist()
    }

    @Test fun agentWelcomeAppliesTheSuggestionsPreferenceWithoutRemovingItsTips() {
        var showSuggestions by mutableStateOf(false)
        val prompts = mutableListOf<String>()
        compose.setContent {
            DshTheme(darkTheme = false) {
                CompositionLocalProvider(
                    LocalChatPreferences provides ChatPreferences(suggestions = showSuggestions, animations = false),
                ) {
                    AgentWelcome(chat(), "Claude", strings, { prompts += it }, {}, {})
                }
            }
        }
        compose.onNodeWithTag("chat-suggest-0").assertDoesNotExist()
        compose.onNodeWithTag("chat-tip").performScrollTo().assertIsDisplayed()
        compose.runOnIdle { showSuggestions = true }
        compose.onNodeWithTag("chat-suggest-0").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(listOf(strings.agentSuggestExplainPrompt), prompts) }
        compose.onNodeWithTag("chat-tip").assertExists()
    }

    @Test fun openingSavedHistoryDoesNotOfferNewChatSuggestions() {
        show(AgentUiState(chat = chat().copy(connection = AgentConnection.Opening, sessionId = "s1")))
        compose.onNodeWithTag("chat-suggest-0").assertDoesNotExist()
        compose.runOnIdle { state = state.copy(chat = chat().copy(cwd = "/work/project")) }
        compose.onNodeWithTag("chat-title-pill").performClick()
        compose.onNodeWithTag(AgentTags.Details).assertExists()
        compose.onNodeWithTag("agent-overview-directory").assertDoesNotExist()
        compose.onNodeWithTag("agent-overview-location").performScrollTo().performClick()
        compose.onNodeWithText("/work/project").assertExists()
    }

    @Test fun pendingHistoryShowsWorkingSessionsBeforeTheirFirstSaveAndOnlyAttaches() {
        val running = AgentLiveSession("claude/one", "claude", "one", "/work", "running", title = "Work", instanceId = "i")
        val elsewhere = running.copy(key = "claude/two", sessionId = "two", cwd = "/other")
        show(AgentUiState(history = AgentHistory("claude", workspace = "/work", allFolders = false),
            live = listOf(running, elsewhere)))
        compose.onNodeWithTag(AgentTags.saved("two")).assertDoesNotExist()
        val early = compose.onNodeWithTag(AgentTags.saved("one")).assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top
        compose.runOnIdle {
            state = state.copy(history = state.history!!.copy(loading = false,
                sessions = listOf(AgentSessionSummary("saved", "Later", "/work"))))
        }
        compose.onNodeWithTag(AgentTags.saved("saved")).assertIsDisplayed()
        val row = compose.onNodeWithTag(AgentTags.saved("one")).assertIsDisplayed()
        assertEquals(early, row.fetchSemanticsNode().boundsInRoot.top, 1f)
        row.performClick()
        assertEquals(listOf("attach:i"), recorded())
    }

    @Test fun anExpiredPreviewAlwaysOffersTheCurrentDirectoryEvenAfterTheNoticeIsDismissed() {
        show(AgentUiState(chat = chat().copy(connection = AgentConnection.Disconnected, key = null,
            sessionId = "s1", previewExpired = true, liveOnly = true)))
        compose.onNodeWithText("预览已失效，请从当前账号的历史会话中重新打开。").assertIsDisplayed()
        compose.onNodeWithTag(AgentActivityTags.Retry).assertDoesNotExist()
        compose.onNodeWithTag("agent-refresh-history").performClick()
        assertEquals(listOf("history:claude"), recorded())
    }

    @Test fun anEndedUnsavedInstanceOffersTheHistoryInsteadOfRetryingTheOldSession() {
        show(AgentUiState(chat = chat().copy(backendId = "claude", connection = AgentConnection.Disconnected,
            sessionId = "s1", liveOnly = true), notice = AgentNotice.SessionChanged))
        compose.onNodeWithTag(AgentActivityTags.Retry).assertDoesNotExist()
        compose.onNodeWithTag("agent-refresh-history").performClick()
        assertEquals(listOf("history:claude"), recorded())
    }

    @Test fun failedHistoryReadsOfferTheSameBackendAgain() {
        show(AgentUiState(history = AgentHistory("claude", loading = false, failed = true)))
        compose.onNodeWithTag(AgentActivityTags.Retry).performClick()
        assertEquals(listOf("history:claude"), recorded())
    }

    @Test fun secondLookRequiresConfirmationOfLatestIdleAnswerAndKeepsDraft() {
        val log = AgentTimelineSnapshot(items = listOf(AssistantChatItem("a1", "answer", "", seq = 1)))
        show(AgentUiState(chat = chat(log)))
        compose.onNodeWithTag(ChatComposerTags.Field).performTextInput("draft")
        fun open() {
            compose.onNodeWithTag("chat_item-a1-more").performClick()
            compose.onNodeWithTag("chat_item-a1-menu-second-look").performScrollTo().performClick()
        }
        open()
        compose.onNodeWithTag("second-look-dsh").assertExists()
        compose.runOnIdle { state = state.copy(chat = state.chat!!.copy(timeline = log.copy(running = true))) }
        compose.onNodeWithTag("second-look-sheet").assertDoesNotExist()
        assertEquals(emptyList<String>(), recorded())
        compose.runOnIdle { state = state.copy(chat = state.chat!!.copy(timeline = log)) }
        open()
        compose.onNodeWithTag("second-look-focus").performTextInput("check")
        compose.onNodeWithTag("second-look-confirm").performScrollTo().performClick()
        assertEquals(listOf("review:" + strings.hiveLookAskFocus("DSH", "check")), recorded())
        compose.onNodeWithTag(ChatComposerTags.Field).assertTextContains("draft")
    }

    @Test fun aQuoteTravelsWithOneSendAndOnlyClearsOnAcceptance() {
        val log = AgentTimelineSnapshot(items = listOf(AssistantChatItem("a1", "first\n\nlast", "", seq = 1)))
        show(AgentUiState(chat = chat(log)))
        compose.onNodeWithTag("chat_item-a1-more").performClick()
        compose.onNodeWithTag("chat_item-a1-quote").performClick()
        compose.onNodeWithTag(ChatComposerTags.Quote).assertExists()
        compose.onNodeWithTag(ChatComposerTags.Field).performTextInput("explain")
        compose.onNodeWithTag(ChatComposerTags.Primary).performClick()
        assertEquals(listOf("send:> first\n>\n> last\n\nexplain"), recorded())
        compose.onNodeWithTag(ChatComposerTags.Quote).assertExists()
        compose.onNodeWithTag(ChatComposerTags.Field).performTextInput(" more")
        compose.runOnIdle { state = state.copy(chat = state.chat!!.copy(acceptedCount = 1)) }
        compose.onNodeWithTag(ChatComposerTags.Quote).assertDoesNotExist()
        compose.onNodeWithTag(ChatComposerTags.Field).assertTextContains("explain more")
    }

    @Test fun acpWithoutUsageStillOffersFilesButDoesNotOpenAnEmptyContextSheet() {
        show(AgentUiState(chat = chat().copy(backendId = "acp:probe",
            timeline = AgentTimelineSnapshot(usage = AgentUsage(max = 200_000)))))
        compose.onNodeWithTag(ChatComposerTags.Plus).performClick()
        compose.onNodeWithTag("chat-pick-files").assertExists()
        compose.onNodeWithTag("agent-attachment-usage").assertDoesNotExist()
    }

    @Test fun aBackendWithoutImageSupportStillOffersFilesAndContext() {
        show(AgentUiState(chat = chat().copy(capabilities = AgentSessionCapabilities(context = true))))
        compose.onNodeWithTag(ChatComposerTags.Plus).performClick()
        compose.onNodeWithTag("chat-pick-files").assertExists()
        compose.onNodeWithTag("agent-attachment-usage").assertExists()
        compose.onNodeWithTag("chat-picker-close").performClick()
        assertEquals(emptyList<String>(), recorded())
    }

    @Test fun changingVisitsDropsTheQuoteEvenWhenTheSessionIdIsReused() {
        val log = AgentTimelineSnapshot(items = listOf(AssistantChatItem("a1", "quote", "", seq = 1)))
        show(AgentUiState(chat = chat(log)))
        compose.onNodeWithTag("chat_item-a1-more").performClick()
        compose.onNodeWithTag("chat_item-a1-quote").performClick()
        compose.onNodeWithTag(ChatComposerTags.Quote).assertExists()
        compose.runOnIdle { state = state.copy(chat = chat(log)) }
        compose.onNodeWithTag(ChatComposerTags.Quote).assertDoesNotExist()
    }

    @Test fun aConfirmedOffscreenDraftWaitsForTheMatchingLiveInstance() {
        val original = AgentChat("claude", key = "claude/s1", sessionId = "s1", cwd = "/work", catalogScope = "a")
        val drafts = AgentDrafts(read = { "same message" })
        val sent = DeliveryRow(original.storageKey, AgentInput("same message"), "id", "i", "previous")
        sent.phase = DeliveryPhase.Confirmed
        drafts.outbox.add(sent)
        show(AgentUiState(chat = original), drafts)
        val field = compose.onNodeWithTag(ChatComposerTags.Field)
        field.assertTextContains("same message")
        compose.runOnIdle { state = state.copy(chat = original.copy(instanceId = "different", connection = AgentConnection.Connected)) }
        field.assertTextContains("same message")
        compose.runOnIdle { state = state.copy(chat = original.copy(instanceId = "i", connection = AgentConnection.Connected)) }
        field.assertTextContains("")
        assertTrue(recorded().isEmpty())
    }

    @Test fun openingTheSameIdOnAnotherAccountNeverShowsThePreviousEditorOrItsTray() {
        val log = AgentTimelineSnapshot(items = listOf(AssistantChatItem("a1", "quote", "", seq = 1)))
        val original = AgentChat("claude", key = "claude/s1", sessionId = "s1", cwd = "/alpha",
            catalogScope = "one", connection = AgentConnection.Connected, timeline = log)
        val remote = original.copy(catalogScope = "two", connection = AgentConnection.Opening)
        val store = mutableMapOf<String, String>()
        val drafts = AgentDrafts(store::get) { id, value -> store[id] = value }
        show(AgentUiState(chat = original), drafts)
        val field = compose.onNodeWithTag(ChatComposerTags.Field)
        field.performTextInput("held for one")
        compose.onNodeWithTag("agent-hold").performClick()
        field.performTextInput("text for one")
        compose.onNodeWithTag("chat_item-a1-more").performClick()
        compose.onNodeWithTag("chat_item-a1-quote").performClick()
        compose.onNodeWithTag("agent-held").assertExists()
        compose.runOnIdle { state = state.copy(chat = remote) }
        field.assertTextContains("")
        compose.onNodeWithTag(ChatComposerTags.Quote).assertDoesNotExist()
        compose.onNodeWithTag("agent-held").assertDoesNotExist()
        compose.runOnIdle { state = state.copy(chat = remote.copy(connection = AgentConnection.Disconnected)) }
        field.assertTextContains("")
        compose.runOnIdle { state = state.copy(chat = original.copy(draftKey = "return")) }
        field.assertTextContains("text for one")
        compose.onNodeWithTag(ChatComposerTags.Quote).assertExists()
        compose.onNodeWithTag("agent-held").assertExists()
        assertTrue(recorded().isEmpty())
    }

    @Test fun aBusyNewEditorRetainsThePriorDestinationDraftWithoutSubmittingEither() {
        val first = AgentChat("claude", cwd = "/alpha", catalogScope = "one", connection = AgentConnection.Connected)
        val target = first.copy(key = "claude/s1", sessionId = "s1")
        val store = mutableMapOf(target.storageKey to "older unsent text")
        val drafts = AgentDrafts(store::get) { id, value -> store[id] = value }
        show(AgentUiState(chat = first), drafts)
        val field = compose.onNodeWithTag(ChatComposerTags.Field)
        field.performTextInput("typing while opening")
        compose.runOnIdle { state = state.copy(chat = target) }
        field.assertTextContains("typing while opening")
        compose.onNodeWithTag("agent-held").performClick()
        compose.onNodeWithText("older unsent text", substring = true).assertExists()
        assertTrue(recorded().isEmpty())
    }

    @Test fun aHostKeepsAgentTextAndQuotesSeparateAndMovesTheEditorWhenTheLiveKeyArrives() {
        val log = AgentTimelineSnapshot(items = listOf(AssistantChatItem("a1", "quote", "", seq = 1)))
        val first = AgentChat("claude", initialDraft = "handoff", connection = AgentConnection.Connected, timeline = log)
        val live = first.copy(key = "claude/s1")
        val other = AgentChat("claude", key = "claude/s2", connection = AgentConnection.Connected)
        val stored = mutableMapOf(first.storageKey to "draft")
        val drafts = AgentDrafts(read = stored::get, write = { key, text -> stored[key] = text })
        show(AgentUiState(chat = first), drafts)
        val field = compose.onNodeWithTag(ChatComposerTags.Field)
        field.assertTextContains("draft\n\nhandoff")
        compose.onNodeWithTag("chat_item-a1-more").performClick()
        compose.onNodeWithTag("chat_item-a1-quote").performClick()
        compose.runOnIdle { state = state.copy(chat = live) }
        compose.onNodeWithTag(ChatComposerTags.Quote).assertExists()
        compose.runOnIdle { assertEquals("", stored[first.storageKey]); state = state.copy(chat = other) }
        compose.onNodeWithTag(ChatComposerTags.Quote).assertDoesNotExist()
        field.performTextInput("second")
        compose.runOnIdle { state = state.copy(chat = chat(log)) }
        field.assertTextContains("draft\n\nhandoff")
        compose.onNodeWithTag(ChatComposerTags.Quote).assertExists()
        compose.runOnIdle {
            assertEquals("second", stored[other.storageKey])
            drafts.close()
            state = state.copy(chat = other.copy(draftKey = "retired"))
        }
        compose.onNodeWithTag(ChatComposerTags.Quote).assertDoesNotExist()
        field.performTextInput("late")
        compose.runOnIdle { state = state.copy(chat = null) }
        compose.runOnIdle { assertEquals("second", stored[other.storageKey]) }
        assertEquals(emptyList<String>(), recorded())
    }

    // Match NativeMainActivity. The test manifest also requests adjustResize at launch.
    // Setting it after the window attaches can still pan the whole screen on Android 11.
    private fun useChatWindow() {
        compose.activityRule.scenario.onActivity { activity ->
            activity.enableEdgeToEdge()
        }
    }

    private fun delayAgentReceipt(): CompletableDeferred<String> {
        useChatWindow()
        val drafts = AgentDrafts()
        val controller = host.controller
        controller.composerDrafts = drafts
        val receipt = CompletableDeferred<String>()
        host.replies["submit"] = { receipt.await() }
        compose.setContent {
            DshTheme(darkTheme = false) {
                val live by controller.state.collectAsState()
                AgentScreen(live, strings, controller.actions {}, drafts = drafts)
            }
        }
        val lines = (1..40).joinToString(",") { """{"type":"user.message","id":"u$it","text":"line $it"}""" }
        compose.runOnIdle { host.open(lines, "") }
        compose.onNodeWithText("line 40").assertIsDisplayed()
        return receipt
    }

    // The platform IME can still be moving when Compose is idle. Hit the real control
    // once its bounds settle, including when the draft action disappears on acceptance.
    private fun tapSettledAgentControl(tag: String) {
        val control = compose.onNodeWithTag(tag)
        var bounds: androidx.compose.ui.geometry.Rect? = null
        var since = 0L
        compose.waitUntil(5_000) {
            val rect = control.fetchSemanticsNode().boundsInRoot
            val now = android.os.SystemClock.uptimeMillis()
            if (rect != bounds) {
                bounds = rect
                since = now
            }
            !rect.isEmpty && now - since >= 120
        }
        control.assertIsDisplayed().assertIsEnabled()
        if (tag == "chat-jump-to-bottom") assertAboveAgentBar(control.fetchSemanticsNode().boundsInRoot.bottom)
        control.performClick()
    }

    private fun agentBarTop() = compose.onNodeWithTag("agent-bottom-bar").fetchSemanticsNode().boundsInRoot.top

    private fun assertAboveAgentBar(bottom: Float) {
        val top = agentBarTop()
        assertTrue("Content ends at $bottom but the composer begins at $top", bottom <= top)
    }

    @Test fun delayedAgentReceiptPreservesReadingAndTheExplicitJumpStillWorks() {
        val receipt = delayAgentReceipt()
        val field = compose.onNodeWithTag(ChatComposerTags.Field)
        field.performTextInput("send once")
        tapSettledAgentControl(ChatComposerTags.Primary)
        compose.runOnIdle { assertTrue(host.controller.state.value.chat!!.sending) }
        // ScrollToIndex alone bypasses the user's drag (including IME dismissal and
        // cancelling follow-on-acceptance). Start reading with a real list gesture.
        compose.onNodeWithTag("chat_timeline").performTouchInput {
            swipe(Offset(width * .52f, height * .26f), Offset(width * .52f, height * .76f), durationMillis = 350L)
        }
        compose.onNodeWithTag("chat_timeline").performScrollToIndex(0)
        compose.onNodeWithText("line 1").assertIsDisplayed()
        compose.onNodeWithTag("chat-jump-to-bottom").assertIsDisplayed()
        compose.runOnIdle { receipt.complete("""{"accepted":true}""") }
        compose.waitUntil(5_000) {
            val chat = host.controller.state.value.chat!!
            chat.acceptedCount == 1 && !chat.sending &&
                compose.onAllNodesWithTag("agent-hold").fetchSemanticsNodes().isEmpty()
        }
        field.assertTextContains("")
        compose.onNodeWithText("line 1").assertIsDisplayed()
        tapSettledAgentControl("chat-jump-to-bottom")
        awaitLatestAgentLine()
    }

    private fun awaitLatestAgentLine() {
        val last = compose.onNodeWithText("line 40")
        compose.waitUntil(5_000) {
            last.isDisplayed() && compose.onAllNodesWithTag("chat-jump-to-bottom").fetchSemanticsNodes().isEmpty() &&
                last.fetchSemanticsNode().boundsInRoot.bottom <= agentBarTop()
        }
        last.assertIsDisplayed()
        compose.onNodeWithTag("chat-jump-to-bottom").assertDoesNotExist()
        assertAboveAgentBar(last.fetchSemanticsNode().boundsInRoot.bottom)
    }

    @Test fun queuedAgentReceiptFollowsWhenTheReaderHasNotMovedSinceSubmitting() {
        val receipt = delayAgentReceipt()
        compose.onNodeWithTag("chat_timeline").performScrollToIndex(0)
        compose.onNodeWithTag("chat-jump-to-bottom").assertIsDisplayed()
        compose.onNodeWithTag(ChatComposerTags.Field).performTextInput("queue this")
        tapSettledAgentControl(ChatComposerTags.Primary)
        compose.runOnIdle {
            assertTrue(host.controller.state.value.chat!!.sending)
            val submitted = host.requests.single { it.first == "submit" }.second.getValue("input").jsonObject
            assertEquals("queue this", submitted.getValue("text").jsonPrimitive.content)
            receipt.complete("""{"accepted":true,"queued":true}""")
        }
        compose.waitUntil(5_000) {
            val chat = host.controller.state.value.chat!!
            chat.acceptedCount == 1 && !chat.sending &&
                compose.onAllNodes(hasTestTag(ChatComposerTags.Field) and hasText("")).fetchSemanticsNodes().size == 1
        }
        compose.onNodeWithTag(ChatComposerTags.Field).assertTextContains("")
        awaitLatestAgentLine()
    }

    @Test fun retryingARefusalFromTheTrayClearsOnlyTheOriginalDraft() {
        val receipt = delayAgentReceipt()
        val field = compose.onNodeWithTag(ChatComposerTags.Field)
        field.performTextInput("review once")
        tapSettledAgentControl(ChatComposerTags.Primary)
        compose.runOnIdle {
            host.replies["submit"] = { """{"accepted":true}""" }
            receipt.complete("""{"accepted":false,"reason":"not ready"}""")
        }
        compose.onNodeWithTag(AgentActivityTags.Retry).assertExists()
        compose.onNodeWithTag("agent-held").performClick()
        compose.onNodeWithText(strings.chatRestoreDraftBusy).assertDoesNotExist()
        compose.onNodeWithTag("agent-restore-0").assertDoesNotExist()
        compose.onNodeWithTag("agent-retry-0").performClick()
        compose.waitUntil(5_000) { host.controller.state.value.chat?.acceptedCount == 1 }
        compose.runOnIdle { assertEquals(2, host.requests.count { it.first == "submit" }) }
        field.assertTextContains("")
        compose.onNodeWithTag(AgentActivityTags.Retry).assertDoesNotExist()
        compose.onNodeWithTag("agent-held").assertDoesNotExist()
    }

    @Test fun editingARefusedDraftRetiresBothRetryButtons() {
        val receipt = delayAgentReceipt()
        val field = compose.onNodeWithTag(ChatComposerTags.Field)
        field.performTextInput("original")
        tapSettledAgentControl(ChatComposerTags.Primary)
        compose.runOnIdle { receipt.complete("""{"accepted":false,"reason":"not ready"}""") }
        compose.onNodeWithTag(AgentActivityTags.Retry).assertExists()
        field.performTextReplacement("new text")
        compose.onNodeWithTag(AgentActivityTags.Retry).assertDoesNotExist()
        field.performTextReplacement("original")
        compose.onNodeWithTag(AgentActivityTags.Retry).assertDoesNotExist()
        compose.onNodeWithTag("agent-held").performClick()
        compose.onNodeWithTag("agent-retry-0").assertDoesNotExist()
        compose.onNodeWithTag("agent-restore-0").assertDoesNotExist()
        compose.onNodeWithText(strings.chatRestoreDraftBusy).assertDoesNotExist()
        compose.runOnIdle { assertEquals(1, host.requests.count { it.first == "submit" }) }
    }

    @Test fun aClosedQueueRestoresLocalTextQuoteAndFileWithoutAWithdrawalOrSend() {
        val drafts = AgentDrafts()
        val ended = chat().copy(instanceId = "old", connection = AgentConnection.Ended)
        lateinit var tray: ChatImageInput
        compose.setContent {
            DshTheme(darkTheme = false) {
                if (state.chat == null) tray = rememberChatImageInput("staging") { error("attachment") }
                else AgentScreen(state, strings, AgentScreenActions(AgentControlActions(), host.controller.activity,
                    onSend = { _, _ -> error("unexpected send") }, onDelivery = { _, _, _ -> error("retired queue") }),
                    drafts = drafts)
            }
        }
        compose.runOnIdle {
            assertTrue(tray.receiveMarkdown(IncomingShareFile("notes.md", "text/markdown", "abc".encodeToByteArray())))
            val input = AgentInput("original", "quoted passage", checkNotNull(tray.completedDraft()))
            val row = DeliveryRow(ended.storageKey, input, "id", "old")
            row.phase = DeliveryPhase.Queued
            assertTrue(drafts.outbox.add(row))
            drafts.outbox.retire(ended)
            state = AgentUiState(chat = ended)
        }
        compose.onNodeWithTag("agent-held").performClick()
        compose.onNodeWithTag("agent-check-0").assertDoesNotExist()
        compose.onNodeWithTag("agent-withdraw-0").assertDoesNotExist()
        compose.onNodeWithText(strings.commonDelete).assertIsEnabled()
        compose.onNodeWithTag("agent-restore-0").performClick()
        compose.onNodeWithTag(ChatComposerTags.Field).assertTextContains("original")
        compose.onNodeWithTag(ChatComposerTags.Quote).assertExists()
        compose.onNodeWithText("notes.md").assertExists()
    }

    @Test fun failedWithdrawalIsExplainedOnThePendingItemAndClearsOnConfirmation() {
        val controller = host.controller
        host.replies["open"] = { """{"key":"acp:agy/s","backendId":"acp:agy","sessionId":"s","instanceId":"stream",
            "capabilities":{"queues":true,"withdrawQueued":true}}""" }
        host.replies["submit"] = { """{"accepted":true,"queued":true}""" }
        host.replies["withdraw-input"] = { throw DshRemoteException("not-pending", "checking") }
        compose.setContent {
            DshTheme(darkTheme = false) {
                val live by controller.state.collectAsState()
                AgentScreen(live, strings, controller.actions {}, drafts = controller.localDrafts)
            }
        }
        compose.runOnIdle {
            controller.startNew("acp:agy")
            controller.send("one queued input")
            host.emit("""{"type":"permission.request","request":{"requestId":"r","toolName":"shell"}}""", "acp:agy/s")
        }
        compose.onNodeWithTag("agent-held").performClick()
        compose.onNodeWithTag("agent-withdraw-0").performClick()
        compose.onNodeWithTag("agent-withdraw-failed-0").assertIsDisplayed().assertTextContains(strings.chatWithdrawFailed)
        compose.runOnIdle {
            assertEquals(1, host.requests.count { it.first == "withdraw-input" })
            assertEquals(1, host.requests.count { it.first == "submission" })
            val id = requireNotNull(controller.state.value.chat?.lastSubmissionId)
            host.replies["withdraw-input"] = {
                """{"type":"input.delivery","clientMessageId":"$id","state":"withdrawn","result":{"accepted":false,"dropped":true}}"""
            }
        }
        compose.onNodeWithTag("agent-withdraw-0").performClick()
        compose.onNodeWithTag("agent-withdraw-failed-0").assertDoesNotExist()
        compose.onNodeWithTag("agent-restore-0").assertDoesNotExist()
        compose.runOnIdle { host.emit("""{"type":"permission.settled","requestId":"r","outcome":"allowed-once"}""", "acp:agy/s") }
        compose.onNodeWithTag("agent-restore-0").performClick()
        compose.onNodeWithTag(ChatComposerTags.Field).assertTextContains("one queued input")
        compose.runOnIdle { assertEquals(1, host.requests.count { it.first == "submit" }) }
    }

    @Test fun checkingALostReceiptDoesNotCountAsANewSendWhileReading() {
        val receipt = delayAgentReceipt()
        compose.onNodeWithTag("chat_timeline").performScrollToIndex(0)
        compose.onNodeWithTag("chat-jump-to-bottom").assertIsDisplayed()
        compose.onNodeWithTag(ChatComposerTags.Field).performTextInput("lost")
        tapSettledAgentControl(ChatComposerTags.Primary)
        compose.runOnIdle { receipt.completeExceptionally(DshRemoteException("submission-unknown", "lost")) }
        compose.onNodeWithTag("agent-held").performClick()
        compose.runOnIdle {
            assertEquals(1, host.requests.count { it.first == "submission" })
            val id = checkNotNull(host.controller.state.value.chat?.lastSubmissionId)
            host.replies["submission"] = {
                """{"type":"input.delivery","clientMessageId":"$id","state":"accepted","result":{"accepted":true}}"""
            }
        }
        compose.onNodeWithTag("agent-check-0").performClick()
        compose.runOnIdle { assertEquals(1, host.controller.state.value.chat!!.acceptedCount) }
        compose.onNodeWithTag(ChatComposerTags.Field).assertTextContains("")
        compose.onNodeWithText("line 1").assertIsDisplayed()
        compose.onNodeWithTag("chat-jump-to-bottom").assertIsDisplayed()
    }

    @Test fun receiptForAnEditedAgentDraftDoesNotMoveTheReader() {
        useChatWindow()
        val log = AgentTimelineSnapshot(items = (1..40).map { UserChatItem(seq = it, time = 0,
            text = "line $it", images = emptyList(), files = emptyList()) })
        show(AgentUiState(chat = chat(log)))
        compose.onNodeWithText("line 40").assertIsDisplayed()
        compose.onNodeWithTag("chat_timeline").performScrollToIndex(0)
        val field = compose.onNodeWithTag(ChatComposerTags.Field)
        field.performTextInput("first")
        tapSettledAgentControl(ChatComposerTags.Primary)
        field.performTextReplacement("next")
        compose.onNodeWithText("line 1").assertIsDisplayed()
        compose.onNodeWithTag("chat-jump-to-bottom").assertIsDisplayed()
        compose.runOnIdle { state = state.copy(chat = state.chat!!.copy(acceptedCount = 1)) }
        field.assertTextContains("next")
        compose.onNodeWithText("line 1").assertIsDisplayed()
        compose.onNodeWithTag("chat-jump-to-bottom").assertIsDisplayed()
    }

    @Test fun readingOlderAgentMessagesOffersTheSharedJumpAndDoesNotFollowAnAppend() {
        fun line(i: Int) = UserChatItem(seq = i, time = 0, text = "line $i", images = emptyList(), files = emptyList())
        val log = AgentTimelineSnapshot(items = (1..40).map(::line))
        show(AgentUiState(chat = chat(log)))
        compose.onNodeWithText("line 40").assertIsDisplayed()
        compose.onNodeWithTag("chat_timeline").performScrollToIndex(0)
        compose.onNodeWithTag("chat-jump-to-bottom").assertIsDisplayed()
        compose.runOnIdle { state = state.copy(chat = state.chat!!.copy(timeline = log.copy(items = log.items + line(41)))) }
        compose.onNodeWithText("line 1").assertIsDisplayed()
        compose.onNodeWithTag("chat-jump-to-bottom").performClick()
        compose.onNodeWithText("line 41").assertIsDisplayed()
        compose.onNodeWithTag("chat-jump-to-bottom").assertDoesNotExist()
    }

    @Test fun embeddedAgentShowsDrawerButtonOnListAndChat() {
        var opened = 0
        val log = AgentTimelineSnapshot(items = emptyList())
        show(AgentUiState(chat = null), onOpenDrawer = { opened++ })
        compose.onNodeWithTag("open-session-list").assertIsDisplayed().performClick()
        compose.runOnIdle {
            assertEquals(1, opened)
            state = AgentUiState(chat = chat(log))
        }
        compose.onNodeWithTag("open-session-list").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(2, opened) }
    }

    @Test fun agentChromeOverlaysTimelineLikeMainChat() {
        val log = AgentTimelineSnapshot(items = listOf(
            UserChatItem(seq = 1, time = 1L, text = "hello agent chrome", images = emptyList(), files = emptyList()),
        ))
        show(AgentUiState(chat = chat(log)))
        val timelineBox = compose.onNodeWithTag("chat_timeline").fetchSemanticsNode().boundsInRoot
        val barBox = compose.onNodeWithTag("chat-top-bar").fetchSemanticsNode().boundsInRoot
        val composerBox = compose.onNodeWithTag(ChatComposerTags.Field).fetchSemanticsNode().boundsInRoot
        org.junit.Assert.assertTrue(
            "agent timeline top ${timelineBox.top} should reach above header bottom ${barBox.bottom}",
            timelineBox.top < barBox.bottom,
        )
        org.junit.Assert.assertTrue(
            "agent timeline bottom ${timelineBox.bottom} should reach below composer top ${composerBox.top}",
            timelineBox.bottom > composerBox.top,
        )
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun wideTitleOpensFullDetailsBesideTheDraftWithoutSwipeAndRemembersOnlyThisAttachment() {
        val log = AgentTimelineSnapshot(plans = listOf(AgentPlan("plan", "# Current plan", null)),
            usage = AgentUsage(used = 100, max = 200))
        // The forced tablet surface runs inside a phone window. Keep the phone IME
        // from covering that surface while verifying the layout and draft.
        state = AgentUiState(chat = chat(log).copy(initialDraft = "unsent"))
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(DpSize(1300.dp, 840.dp))) {
                DshTheme(darkTheme = true) {
                    ChatHomeShell(emptyList(), ChatHomeLabels.from(strings), onOpenSession = {},
                        onNewSession = {}, onOpenSettings = {}, engineChosenId = "claude") { open ->
                        AgentScreen(state, strings, AgentScreenActions(AgentControlActions(),
                            host.controller.activity, onOpenDrawer = open, quickPanelEnabled = false,
                            onHistory = { events += "history:$it" }))
                    }
                }
            }
        }
        val title = compose.onNodeWithTag("chat-title-pill")
        val details = compose.onNodeWithTag(AgentTags.Details)
        val field = compose.onNodeWithTag(ChatComposerTags.Field)
        field.assertIsDisplayed().assertTextContains("unsent")
        title.performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithTag("home-sidebar").assertIsDisplayed()
        val bounds = details.assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        check(field.assertIsDisplayed().fetchSemanticsNode().boundsInRoot.right <= bounds.left + 1f)
        compose.onNodeWithTag("agent-quick-panel").assertDoesNotExist()
        compose.onNodeWithTag("agent-pane-progress").performClick()
        compose.onNodeWithTag("agent-plan-plan").assertIsDisplayed()
        title.performSemanticsAction(SemanticsActions.OnClick)
        details.assertDoesNotExist()
        field.assertTextContains("unsent")
        title.performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithTag("agent-pane-progress").assertIsSelected()
        compose.runOnIdle { state = state.copy(chat = chat(log).copy(id = 2, key = "claude/s2")) }
        details.assertDoesNotExist()
        title.performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithTag("agent-pane-info").assertIsSelected()
        compose.onNodeWithTag("agent-pane-history").performClick()
        assertEquals(listOf("history:claude"), recorded())
        details.assertDoesNotExist()
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun mediumTitleShowsDetailsWhenSwipeIsOffAndAStaleTabReturnsToInfo() {
        val log = AgentTimelineSnapshot(plans = listOf(AgentPlan("plan", "Review", null)),
            usage = AgentUsage(used = 100, max = 200))
        state = AgentUiState(chat = chat(log))
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(DpSize(650.dp, 800.dp))) {
                DshTheme(darkTheme = false) {
                    AgentScreen(state, strings, AgentScreenActions(AgentControlActions(),
                        host.controller.activity, quickPanelEnabled = false))
                }
            }
        }
        compose.onNodeWithTag("chat-title-pill").performClick()
        compose.onNodeWithTag(AgentTags.Details).assertIsDisplayed()
        compose.onNodeWithTag("agent-pane-progress").performClick()
        compose.onNodeWithTag("agent-plan-plan").assertIsDisplayed()
        compose.runOnIdle { state = state.copy(chat = state.chat!!.copy(timeline = log.copy(plans = emptyList()))) }
        compose.onNodeWithTag("agent-pane-info").assertIsSelected()
        compose.onNodeWithTag("agent-pane-progress").assertDoesNotExist()
        compose.onNodeWithTag("agent-pane-close").performClick()
        compose.onNodeWithTag(AgentTags.Details).assertDoesNotExist()
    }

    @Test fun narrowAgentPanelKeepsTitleAndShortcutsAndGuardsSessionActions() {
        val active = chat().copy(
            instanceId = "first", acceptedCount = 1,
            title = "修改首页的图标和布局", capabilities = chat().capabilities.copy(rename = true),
        )
        state = AgentUiState(chat = active)
        compose.setContent {
            // Like a real 320 dp phone, keep the density fixed when the IME shrinks
            // the available height. ForcedSize rescales the dialog on each IME frame.
            BoxWithConstraints {
                val fontScale = androidx.compose.ui.platform.LocalDensity.current.fontScale
                CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides
                    Density(constraints.maxWidth / 320f, fontScale)) {
                    DshTheme(darkTheme = true) {
                        AgentScreen(state, strings, AgentScreenActions(AgentControlActions(), host.controller.activity,
                            onRenameChat = { _, _ -> events += "rename" }, onCloseChat = { events += "close" },
                            onTerminal = { _, _ -> events += "terminal" }))
                    }
                }
            }
        }
        compose.onNodeWithTag("chat-title-pill").performClick()
        compose.onNodeWithTag("agent-pane-title").assertIsDisplayed().assertWidthIsAtLeast(84.dp)
        for (item in listOf("terminal", "history", "new-chat", "close")) {
            compose.onNodeWithTag("agent-pane-$item").assertIsDisplayed()
        }
        compose.onNodeWithTag("agent-pane-end-session").assertDoesNotExist()
        compose.onNodeWithTag("agent-pane-more").performClick()
        compose.onNodeWithTag("agent-pane-end-session").assertIsDisplayed()
        compose.onNodeWithTag("agent-pane-rename").performClick()
        val title = compose.onNodeWithTag("agent-pane-rename-input").assertIsDisplayed()
        compose.onNodeWithTag("agent-pane-rename-confirm").assertIsNotEnabled()
        title.performTextInput("F")
        title.assertTextContains("F")
        title.performTextInput("resh title")
        title.assertTextContains("Fresh title")
        compose.onNodeWithTag("agent-pane-rename-confirm").assertIsEnabled()
        compose.runOnIdle { state = state.copy(chat = active.copy(instanceId = "replacement")) }
        compose.onNodeWithTag("agent-pane-rename-input").assertDoesNotExist()
        assertTrue(recorded().isEmpty())
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun loadedAgentRecognizesAnAngledStartAndLeavesVerticalScrollAndCancelledDragsAlone() {
        val log = AgentTimelineSnapshot(items = List(42) { i ->
            UserChatItem(seq = i + 1, time = i.toLong(), text = "message $i", images = emptyList(), files = emptyList())
        })
        state = AgentUiState(chat = chat(log).copy(initialDraft = "unsent"))
        var slop = 0f
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(DpSize(400.dp, 800.dp))) {
                DshTheme(darkTheme = false) {
                    slop = LocalViewConfiguration.current.touchSlop
                    CompositionLocalProvider(LocalChatPreferences provides ChatPreferences(animations = false)) {
                        ChatHomeShell(emptyList(), ChatHomeLabels.from(strings), onOpenSession = {},
                            onNewSession = {}, onOpenSettings = {}, engineChosenId = "claude") { open ->
                            AgentScreen(state, strings, AgentScreenActions(AgentControlActions(),
                                host.controller.activity, onOpenDrawer = open))
                        }
                    }
                }
            }
        }
        val list = compose.onNodeWithTag("chat_timeline")
        val panel = compose.onNodeWithTag("agent-quick-panel")
        val drawer = compose.onNodeWithTag("home-sidebar")
        list.performScrollToIndex(16)
        val vertical = list.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
        val before = compose.runOnIdle { vertical.value() }
        list.performTouchInput {
            swipe(Offset(width * .55f, height * .30f), Offset(width * .46f, height * .62f), durationMillis = 350L)
        }
        compose.runOnIdle { assertTrue(vertical.value() < before) }
        panel.assertDoesNotExist()
        drawer.assertDoesNotExist()
        list.performTouchInput {
            down(Offset(width * .8f, height * .43f))
            moveTo(Offset(width * .2f, height * .43f))
            cancel()
        }
        panel.assertDoesNotExist()
        // A steady 52 dp thumb stroke over a loaded list, below the former
        // 240 dp/s threshold. Closing diagonally must not open the left drawer.
        list.performTouchInput {
            swipe(Offset(width * .7f, height * .44f), Offset(width * .57f, height * .45f), durationMillis = 375L)
        }
        panel.assertIsDisplayed()
        drawer.assertDoesNotExist()
        compose.onNodeWithTag("agent-panel-layer").performTouchInput {
            val start = Offset(width * .04f, height * .43f)
            down(start)
            moveTo(start + Offset(3.2f * slop, 1.2f * slop))
            moveTo(Offset(width * .8f, height * .49f))
            up()
        }
        panel.assertDoesNotExist()
        drawer.assertDoesNotExist()
        list.performTouchInput {
            val start = Offset(width * .8f, height * .43f)
            down(start)
            // X passes touch slop, Y does not. The first sample used to veto the entire drag.
            moveTo(start + Offset(-1.1f * slop, .8f * slop))
            moveTo(Offset(width * .48f, height * .46f))
            moveTo(Offset(width * .15f, height * .47f))
            up()
        }
        panel.assertIsDisplayed()
        drawer.assertDoesNotExist()
        compose.onNodeWithTag("agent-pane-new-chat").assertIsDisplayed()
        compose.onNodeWithTag("agent-pane-close").performClick()
        compose.onNodeWithTag(ChatComposerTags.Field).assertTextContains("unsent")
        list.performTouchInput {
            // Both axes cross slop on the very first frame on a busy phone.
            val start = Offset(width * .8f, height * .43f)
            down(start)
            moveTo(start + Offset(-1.65f * slop, 1.25f * slop))
            moveTo(Offset(width * .41f, height * .48f))
            advanceEventTime(120)
            up()
        }
        panel.assertIsDisplayed()
        drawer.assertDoesNotExist()
        compose.onNodeWithTag("agent-pane-close").performClick()
        list.performTouchInput {
            val start = Offset(width * .18f, height * .43f)
            down(start)
            moveTo(start + Offset(1.1f * slop, -.8f * slop))
            moveTo(Offset(width * .86f, height * .41f))
            up()
        }
        drawer.assertIsDisplayed()
        panel.assertDoesNotExist()
    }

    @Test fun wideCodeKeepsHorizontalScrollingAndTheTitleStillReachesTheAgentMenu() {
        val code = "```kotlin\n" + "val result = " + "item + ".repeat(100) + "0\n```"
        val log = AgentTimelineSnapshot(items = listOf(AssistantChatItem("a1", code, "", seq = 1)))
        state = AgentUiState(chat = chat(log))
        var allowNavigation by mutableStateOf(true)
        var codeSlop = 0f
        compose.setContent {
            DshTheme(darkTheme = false) {
                codeSlop = LocalViewConfiguration.current.touchSlop
                AgentScreen(state, strings, AgentScreenActions(AgentControlActions(), host.controller.activity,
                    sessionNavigation = allowNavigation,
                    quickLinks = listOf(AgentQuickLink("settings", "Settings", 0xe003) { events += "settings" })))
            }
        }
        val codePan = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange) and
            hasAnyAncestor(hasTestTag("markdown_code_block")), useUnmergedTree = true)
        codePan.assertIsDisplayed().performTouchInput {
            swipe(Offset(width * .84f, height * .5f), Offset(width * .16f, height * .5f), durationMillis = 300L)
        }
        val horizontal = codePan.fetchSemanticsNode().config[SemanticsProperties.HorizontalScrollAxisRange]
        compose.runOnIdle { assertTrue(horizontal.value() > 0f) }
        compose.onNodeWithTag("agent-quick-panel").assertDoesNotExist()
        val beforePan = compose.runOnIdle { horizontal.value() }
        codePan.performTouchInput {
            val start = Offset(width * .8f, height * .25f)
            down(start)
            moveTo(start + Offset(-3.2f * codeSlop, 1.2f * codeSlop))
            moveTo(Offset(width * .25f, height * .65f))
            up()
        }
        compose.runOnIdle { assertTrue(horizontal.value() > beforePan) }
        compose.onNodeWithTag("agent-quick-panel").assertDoesNotExist()
        compose.onNodeWithTag("chat-title-pill").performClick()
        compose.onNodeWithTag("agent-pane-history").assertIsDisplayed()
        compose.onNodeWithTag("agent-pane-new-chat").assertIsDisplayed()
        compose.onNodeWithTag("agent-link-settings").performClick()
        assertEquals(listOf("settings"), recorded())
        compose.onNodeWithTag(AgentTags.Details).assertDoesNotExist()
        compose.runOnIdle { allowNavigation = false }
        compose.onNodeWithTag("chat-title-pill").performClick()
        compose.onNodeWithTag(AgentTags.Details).assertIsDisplayed()
        compose.onNodeWithTag("agent-pane-history").assertDoesNotExist()
        compose.onNodeWithTag("agent-pane-new-chat").assertDoesNotExist()
        compose.onNodeWithTag("agent-link-settings").assertDoesNotExist()
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun agentQuickPanelSurvivesClosingOvershootAndReversalWithoutOpeningDrawer() {
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(DpSize(400.dp, 800.dp))) {
                DshTheme(darkTheme = false) {
                    CompositionLocalProvider(LocalChatPreferences provides ChatPreferences(animations = false)) {
                        ChatHomeShell(
                            emptyList(),
                            ChatHomeLabels.from(strings),
                            onOpenSession = {},
                            onNewSession = {},
                            onOpenSettings = {},
                            engineChosenId = "claude",
                        ) { openDrawer ->
                            AgentScreen(
                                AgentUiState(chat = chat()),
                                strings,
                                AgentScreenActions(
                                    AgentControlActions(),
                                    host.controller.activity,
                                    onOpenDrawer = openDrawer,
                                    quickPanelEnabled = true,
                                ),
                            )
                        }
                    }
                }
            }
        }
        // Short slow left drag (< 50%, low velocity) snaps back closed.
        compose.onNodeWithTag("chat-welcome").performTouchInput {
            val y = height * .25f
            down(Offset(width * .80f, y))
            advanceEventTime(200)
            moveTo(Offset(width * .68f, y))
            advanceEventTime(200)
            up()
        }
        compose.onNodeWithTag("agent-quick-panel").assertDoesNotExist()
        compose.onNodeWithTag("home-sidebar").assertDoesNotExist()

        // Full left swipe opens the Agent right panel without opening the left drawer.
        compose.onNodeWithTag("chat-welcome").performTouchInput {
            swipe(Offset(width * .86f, height * .25f), Offset(width * .14f, height * .25f), durationMillis = 300L)
        }
        compose.onNodeWithTag("agent-quick-panel").assertIsDisplayed()
        compose.onNodeWithTag("home-sidebar").assertDoesNotExist()

        // Long continuous right drag past fraction == 0f must stay consumed until pointer up
        // so the tail of the gesture cannot leak to ModalNavigationDrawer.
        compose.onNodeWithTag("agent-panel-layer").performTouchInput {
            val y = height * .30f
            down(Offset(width * .02f, y))
            advanceEventTime(40)
            moveTo(Offset(width * .45f, y))
            advanceEventTime(40)
            moveTo(Offset(width * .90f, y))
            advanceEventTime(40)
            moveTo(Offset(width * .98f, y))
            advanceEventTime(40)
            up()
        }
        compose.onNodeWithTag("agent-quick-panel").assertDoesNotExist()
        compose.onNodeWithTag("agent-panel-layer").assertDoesNotExist()
        compose.onNodeWithTag("home-sidebar").assertDoesNotExist()

        // Reversing back left after dragging past fraction == 0f brings the panel back cleanly.
        compose.onNodeWithTag("chat-welcome").performTouchInput {
            swipe(Offset(width * .86f, height * .25f), Offset(width * .14f, height * .25f), durationMillis = 300L)
        }
        compose.onNodeWithTag("agent-quick-panel").assertIsDisplayed()
        compose.onNodeWithTag("agent-panel-layer").performTouchInput {
            val y = height * .30f
            down(Offset(width * .02f, y))
            advanceEventTime(40)
            moveTo(Offset(width * .50f, y))
            advanceEventTime(40)
            moveTo(Offset(width * .92f, y))
            advanceEventTime(40)
            moveTo(Offset(width * .18f, y))
            advanceEventTime(200)
            up()
        }
        compose.onNodeWithTag("agent-quick-panel").assertIsDisplayed()
        compose.onNodeWithTag("home-sidebar").assertDoesNotExist()

        // Once closed, swiping right opens the left drawer normally.
        compose.onNodeWithTag("agent-pane-close").performClick()
        compose.onNodeWithTag("agent-quick-panel").assertDoesNotExist()
        compose.onNodeWithTag("chat-welcome").performTouchInput {
            swipe(Offset(width * .12f, height * .25f), Offset(width * .88f, height * .25f), durationMillis = 300L)
        }
        compose.onNodeWithTag("home-sidebar").assertIsDisplayed()
        compose.onNodeWithTag("agent-quick-panel").assertDoesNotExist()
    }

    @Test fun embeddedAgentSystemBackReturnsToHostInsteadOfOpeningListPage() {
        val carrier = object : DshCarrier {
            override val kind = "fake"
            override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("No session should open")
            override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
                val op = args.getValue("request").jsonObject.getValue("op").jsonPrimitive.content
                val reply = when (op) {
                    "list" -> """{"backends":[{"id":"claude","label":"Claude","installed":true,"auth":"ok"}]}"""
                    "sessions" -> """{"sessions":[]}"""
                    "open" -> awaitCancellation()
                    else -> """{}"""
                }
                return DshRpcResult.Ok(Json.parseToJsonElement("""{"ok":true,"result":$reply}"""))
            }
        }
        val drawer = AgentDrawerBinding("claude", "/project")
        lateinit var back: OnBackPressedDispatcher
        var left = 0
        compose.setContent {
            back = checkNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
            DshTheme(darkTheme = false) {
                AgentRoute(
                    carrier, strings, onBack = { left++ }, current = { true },
                    initialBackend = "claude", newChatCwd = { "/project" }, agentDrawer = drawer,
                )
            }
        }
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag("chat-welcome").fetchSemanticsNodes().isNotEmpty()
        }
        compose.runOnIdle { back.onBackPressed() }
        compose.runOnIdle { assertEquals(1, left) }
        compose.onNodeWithTag("agent-list").assertDoesNotExist()
    }

    @Test fun directReturnSystemBackCallsHostWithoutOpeningListPage() {
        val carrier = object : DshCarrier {
            override val kind = "fake"
            override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("No session should open")
            override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
                val op = args.getValue("request").jsonObject.getValue("op").jsonPrimitive.content
                val reply = when (op) {
                    "list" -> """{"backends":[{"id":"claude","label":"Claude","installed":true,"auth":"ok"}]}"""
                    "sessions" -> """{"sessions":[]}"""
                    "open" -> awaitCancellation()
                    else -> """{}"""
                }
                return DshRpcResult.Ok(Json.parseToJsonElement("""{"ok":true,"result":$reply}"""))
            }
        }
        lateinit var back: OnBackPressedDispatcher
        var left = 0
        compose.setContent {
            back = checkNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
            DshTheme(darkTheme = false) {
                AgentRoute(
                    carrier, strings, onBack = { left++ }, current = { true },
                    initialBackend = "claude", newChatCwd = { "/project" }, directReturn = true,
                )
            }
        }
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag("chat-welcome").fetchSemanticsNodes().isNotEmpty()
        }
        compose.runOnIdle { back.onBackPressed() }
        compose.runOnIdle { assertEquals(1, left) }
        compose.onNodeWithTag("agent-list").assertDoesNotExist()
    }

    @Test fun embeddedAgentWithOptedOutEmptyBackLetsOuterBackHandlerRun() {
        val carrier = object : DshCarrier {
            override val kind = "fake"
            override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("No session should open")
            override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
                val op = args.getValue("request").jsonObject.getValue("op").jsonPrimitive.content
                val reply = when (op) {
                    "list" -> """{"backends":[{"id":"claude","label":"Claude","installed":true,"auth":"ok"}]}"""
                    "sessions" -> """{"sessions":[]}"""
                    "open" -> awaitCancellation()
                    else -> """{}"""
                }
                return DshRpcResult.Ok(Json.parseToJsonElement("""{"ok":true,"result":$reply}"""))
            }
        }
        val drawer = AgentDrawerBinding("claude", "/project")
        lateinit var back: OnBackPressedDispatcher
        var hostBack = 0
        var outerBack = 0
        compose.setContent {
            back = checkNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
            DshTheme(darkTheme = false) {
                androidx.activity.compose.BackHandler { outerBack++ }
                AgentRoute(
                    carrier, strings, onBack = { hostBack++ }, current = { true },
                    initialBackend = "claude", newChatCwd = { "/project" },
                    agentDrawer = drawer, interceptEmptyBack = false,
                )
            }
        }
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag("chat-welcome").fetchSemanticsNodes().isNotEmpty()
        }
        compose.runOnIdle { back.onBackPressed() }
        compose.runOnIdle {
            assertEquals(0, hostBack)
            assertEquals(1, outerBack)
        }
    }

    @Test fun embeddedAttachedAgentWithOptedOutBackLetsOuterBackHandlerRun() {
        val watch = MemberCarrier("fake")
        val carrier = object : DshCarrier by watch {
            override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
                val op = args.getValue("request").jsonObject.getValue("op").jsonPrimitive.content
                val reply = when (op) {
                    "list" -> """{"backends":[{"id":"claude","label":"Claude","installed":true,"auth":"ok"}]}"""
                    "open" -> """{"key":"claude/s"}"""
                    else -> error("Unexpected request: $op")
                }
                return DshRpcResult.Ok(Json.parseToJsonElement("""{"ok":true,"result":$reply}"""))
            }
        }
        val drawer = AgentDrawerBinding("claude", "/project")
        lateinit var back: OnBackPressedDispatcher
        var hostBack = 0
        var outerBack = 0
        compose.setContent {
            back = checkNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
            DshTheme(darkTheme = false) {
                androidx.activity.compose.BackHandler { outerBack++ }
                AgentRoute(
                    carrier, strings, onBack = { hostBack++ }, current = { true },
                    initialBackend = "claude", newChatCwd = { "/project" },
                    agentDrawer = drawer, interceptEmptyBack = false,
                )
            }
        }
        // Only the watch snapshot supplies the task. The welcome page can appear before attach.
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag(AgentActivityTags.Tasks).fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals(listOf("watch:claude/s"), watch.requests.toList())
        compose.runOnIdle { back.onBackPressed() }
        compose.runOnIdle {
            assertEquals(0, hostBack)
            assertEquals(1, outerBack)
        }
    }
}

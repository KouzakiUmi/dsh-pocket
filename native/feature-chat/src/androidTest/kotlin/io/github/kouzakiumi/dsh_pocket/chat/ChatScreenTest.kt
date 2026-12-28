package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertDoesNotExist
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.text.AnnotatedString
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10nLocale
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.activityDiffCopy
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.activityDiffNoWrap
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.activityDiffWrap
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.alpha4NoPatchHunks
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.viewSuggestWorkspacePrompt
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.viewUiReplyChoice
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.viewUiResend
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonClose
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatInterruptAndSend
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatSteer
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatQueue
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.remoteSignInAgain
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.stateEngineAuthFailed
import io.github.kouzakiumi.dsh_pocket.core.protocol.HostOutcome
import io.github.kouzakiumi.dsh_pocket.core.protocol.PendingHostRequest
import io.github.kouzakiumi.dsh_pocket.core.protocol.QuestionTimeoutListener
import io.github.kouzakiumi.dsh_pocket.nativeclient.ApprovalRequest
import io.github.kouzakiumi.dsh_pocket.nativeclient.ApprovalRequestedEvent
import io.github.kouzakiumi.dsh_pocket.nativeclient.AssistantChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.HostEvent
import io.github.kouzakiumi.dsh_pocket.nativeclient.QuestionOption
import io.github.kouzakiumi.dsh_pocket.nativeclient.ToolChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.ToolStatus
import io.github.kouzakiumi.dsh_pocket.nativeclient.UserChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.UserQuestion
import io.github.kouzakiumi.dsh_pocket.nativeclient.UserQuestionRequest
import io.github.kouzakiumi.dsh_pocket.nativeclient.UserQuestionRequestedEvent
import java.io.Closeable
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ChatScreenTest {

    @get:Rule
    val rule = createComposeRule()

    private val en = L10n.of(L10nLocale.En)

    @Test fun onlyTheLatestBrokenModelCardCanRequestExplicitCorrectionAndTheDraftSurvives() {
        val bad = """{"type":"metric","value":"untrusted-input","broken":"""
        val owner = AssistantChatItem("a2", "~~~dsh-ui\n$bad\n~~~", "", seq = 2)
        val dialect = AssistantChatItem("a3", "~~~dsh-ui\n{\"items\":[{\"type\":\"stat\"}]}\n~~~", "", seq = 3)
        var latest by mutableStateOf(owner)
        var locked by mutableStateOf(false)
        val prompts = mutableListOf<String>()
        rule.setContent {
            DshTheme(darkTheme = false) {
                ChatScreen(ChatScreenState(sessionKey = "s", items = listOf(latest), initialDraft = "draft",
                    visualReplyBlocked = locked),
                    en, ChatScreenCallbacks(onSend = { error("Do not consume the draft") },
                        onVisualReply = { reply, answer ->
                            assertSame(owner, reply)
                            prompts += answer
                            locked = true
                        }))
            }
        }
        rule.onNodeWithText(en.viewUiResend).performScrollTo().performClick()
        rule.onNodeWithTag("dsh-ui-resend").assertDoesNotExist()
        assertEditableText("draft")
        rule.runOnIdle {
            assertEquals(listOf(visualRepairPrompt(bad, en)), prompts)
            latest = dialect
            locked = false
        }
        rule.onNodeWithTag("dsh-ui-resend").assertDoesNotExist()
        rule.runOnIdle { assertEquals(1, prompts.size) }
    }

    @Test fun explicitCardChoiceSendsOnlyItsAnswerAndRetainsAnUnrelatedCommandQuoteAndAttachment() {
        val card = """{"type":"options","title":"Pick","options":["Blue","Red"]}"""
        val owner = AssistantChatItem("a2", "~~~dsh-ui\n$card\n~~~", "", seq = 2)
        val file = ChatComposerAttachment("keep", "untouched.txt")
        var blocked by mutableStateOf(false)
        val answers = mutableListOf<String>()
        rule.setContent {
            DshTheme(darkTheme = false) {
                ChatScreen(ChatScreenState(sessionKey = "s", items = listOf(owner), initialDraft = "/model later",
                    attachments = listOf(file), quote = "my quote", visualReplyBlocked = blocked),
                    en, ChatScreenCallbacks(onSend = { error("No draft submission") },
                        onRemoveAttachment = { error("Unrelated attachment removed") },
                        onRemoveQuote = { error("Unrelated quote removed") },
                        onVisualReply = { reply, answer ->
                            assertSame(owner, reply)
                            answers += answer
                            blocked = true
                        }))
            }
        }
        rule.onNodeWithText("Blue").performClick()
        rule.onNodeWithText("Red").assertIsNotEnabled()
        assertEditableText("/model later")
        rule.onNodeWithText("my quote").assertExists()
        rule.runOnIdle { assertEquals(listOf("[dsh-ui reply] Pick\n" + en.viewUiReplyChoice("Blue")), answers) }
    }

    @Test fun suggestionDetailsDisappearTogetherWhenOneDoesNotFitAndLastCardKeepsItsWidth() {
        var long by mutableStateOf(false)
        rule.setContent {
            DshTheme(darkTheme = false) {
                val card = ChatSuggestion(0xe01c, androidx.compose.ui.graphics.Color.Blue, "Title", "Hint", "draft")
                ChatWelcomeContent(true, {}, listOf(card, card.copy(detail = if (long) "X".repeat(300) else "OK"), card),
                    emptyList(), "Hello", "", {}, modifier = androidx.compose.ui.Modifier.requiredWidth(350.dp))
            }
        }
        rule.onNodeWithText("OK").assertExists()
        val first = rule.onNodeWithTag("chat-suggest-0").fetchSemanticsNode().boundsInRoot
        val second = rule.onNodeWithTag("chat-suggest-1").fetchSemanticsNode().boundsInRoot
        val last = rule.onNodeWithTag("chat-suggest-2").fetchSemanticsNode().boundsInRoot
        org.junit.Assert.assertTrue(first.right < second.left)
        org.junit.Assert.assertEquals(first.width, last.width, 1f)
        rule.runOnIdle { long = true }
        rule.onNodeWithText("Hint").assertDoesNotExist()
        rule.onNodeWithTag("chat-suggest-2").assertExists()
    }

    @Test fun originalWelcomeOnlyOffersSuggestionsWhenConnectedAndReturnsThePrompt() {
        var ready by mutableStateOf(false)
        val prompts = mutableListOf<String>()
        rule.setContent {
            DshTheme(darkTheme = false) { ChatWelcome(en, ready, { prompts += it }) }
        }
        rule.onNodeWithTag("chat-suggest-0").assertDoesNotExist()
        ready = true
        for (index in 0..3) rule.onNodeWithTag("chat-suggest-$index").assertExists()
        rule.onNodeWithTag("chat-suggest-0").performScrollTo().performClick()
        assertEquals(listOf(en.viewSuggestWorkspacePrompt), prompts)
    }

    @Test fun turningOffWelcomeCardsKeepsTipsAndHostSuggestionsAreDraftActions() {
        var visible by mutableStateOf(false)
        val clicked = mutableListOf<HostUiAction>()
        val config = parseHostUiConfig(
            """{"version":1,"emptyState":{"suggestions":[{"title":"Try","action":{"type":"send","text":"draft only"}}]}}""",
            "local:local", strings = en)
        rule.setContent {
            DshTheme(darkTheme = false) {
                androidx.compose.runtime.CompositionLocalProvider(
                    LocalHostUiConfig provides config,
                    LocalHostUiAction provides { action: HostUiAction -> clicked.add(action); Unit },
                    LocalChatPreferences provides ChatPreferences(suggestions = visible, animations = false),
                ) { ChatWelcome(en, true, { error("Host action must use the draft callback") }) }
            }
        }
        rule.onNodeWithTag("chat-suggest-0").assertDoesNotExist()
        rule.onNodeWithTag("chat-tip").performScrollTo().performClick()
        assertEquals(emptyList<HostUiAction>(), clicked)
        visible = true
        rule.onNodeWithTag("chat-suggest-0").performScrollTo().performClick()
        assertEquals(listOf(HostUiAction("send", text = "draft only")), clicked)
    }

    private fun pending(sessionId: String, eventId: String, event: HostEvent): PendingHostRequest {
        val ctor = PendingHostRequest::class.java.getDeclaredConstructor(
            String::class.java,
            String::class.java,
            HostEvent::class.java,
        )
        ctor.isAccessible = true
        return ctor.newInstance(sessionId, eventId, event)
    }

    private fun assertEditableText(expected: String) {
        rule.onNodeWithTag(ChatComposerTags.Field).assert(
            SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString(expected)),
        )
    }

    @Test(timeout = 90_000)
    fun fileChangeOpensInThisConversationAndMissingTextCannotBeCopiedAsAPatch() {
        fun state(key: String, before: String?) = ChatScreenState(sessionKey = key, items = listOf(
            ToolChatItem(callId = "edit", name = "edit", arguments = "{}",
                status = ToolStatus.SUCCEEDED, meta = mapOf("diffs" to listOf(
                    buildMap {
                        put("path", "main.kt")
                        if (before != null) put("oldText", before)
                        put("newText", "after")
                    },
                ))),
        ))
        var chat by mutableStateOf(state("one", "before"))
        rule.setContent {
            DshTheme(darkTheme = false) { ChatScreen(chat, en, ChatScreenCallbacks(onSend = {})) }
        }
        val card = "$TIMELINE_ITEM_TAG-tedit-file-0-${"main.kt".hashCode()}"
        rule.onNodeWithTag(card).performClick()
        rule.onNodeWithText("-before").assertIsDisplayed()
        rule.onNodeWithText("+after").assertIsDisplayed()
        rule.onNodeWithContentDescription(en.activityDiffCopy).assertIsDisplayed()
        rule.onNodeWithContentDescription(en.activityDiffNoWrap).performClick()
        rule.onNodeWithContentDescription(en.activityDiffWrap).assertIsDisplayed()
        rule.runOnIdle { chat = state("two", null) }
        rule.onNodeWithTag("chat-file-diff").assertDoesNotExist()
        rule.onNodeWithTag(card).performClick()
        rule.onNodeWithText(en.alpha4NoPatchHunks).assertIsDisplayed()
        // Wrap is shared across diff viewers, including the next session. Check
        // retention, then restore the starting choice for other interactions.
        rule.onNodeWithContentDescription(en.activityDiffWrap).performClick()
        rule.onNodeWithContentDescription(en.activityDiffNoWrap).assertIsDisplayed()
        rule.onNodeWithContentDescription(en.activityDiffCopy).assertDoesNotExist()
        rule.onNodeWithContentDescription(en.commonClose).performClick()
        rule.onNodeWithTag(card).assertIsDisplayed()
    }

    @Test
    fun retiredSendCannotFollowDrawerSelectionOrBecomeLiveWhenTheSameChatReopens() {
        var owner by mutableStateOf(1)
        val events = mutableListOf<Pair<Int, Boolean>>()
        val taps = mutableListOf<Int>()
        val sent = mutableListOf<Pair<Int, String>>()
        rule.setContent {
            val visit = owner
            val id = if (visit == 2) "second" else "first"
            DshTheme(darkTheme = false) {
                ChatScreen(ChatScreenState(sessionKey = id, initialDraft = "draft-$visit"), en, ChatScreenCallbacks(
                    editorOwner = visit,
                    onEditor = { events += visit to (it != null) },
                    onPickMention = { taps += visit; false },
                    onSend = { sent += visit to it.text },
                ))
            }
        }
        fun send() = checkNotNull(rule.onNodeWithTag(ChatComposerTags.Primary)
            .fetchSemanticsNode().config[SemanticsActions.OnClick].action)
        val first = send()
        rule.runOnIdle { owner = 2 }
        assertEditableText("draft-2")
        val second = send()
        rule.runOnIdle { first(); owner = 3 }
        assertEditableText("draft-3")
        val reopened = send()
        rule.runOnIdle { first(); second(); owner = 4 } // New reader, same session ID.
        assertEditableText("draft-4")
        rule.runOnIdle { first(); second(); reopened() }
        rule.onNodeWithTag(ChatComposerTags.Primary).performClick()
        rule.runOnIdle {
            assertEquals(listOf(1 to true, 1 to false, 2 to true, 2 to false,
                3 to true, 3 to false, 4 to true), events)
            assertEquals(listOf(4), taps)
            assertEquals(listOf(4 to "draft-4"), sent)
        }
    }

    @Test fun progressiveEdgeShaderAcceptsBothTheHeaderAndTheComposerMask() {
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            val shader = EdgeShader()
            checkNotNull(shader.effect(720f, 1280f, 2f, ChatEdges(1f, .25f)))
            checkNotNull(shader.effect(1280f, 160f, 2f, ChatEdges(.5f, 1f)))
        }
    }

    @Test fun shortTitleTransitionKeepsTheFinalTextReadableThroughoutTheSwap() {
        var title by mutableStateOf("Initial")
        rule.setContent {
            DshTheme(darkTheme = false) {
                androidx.compose.runtime.CompositionLocalProvider(
                    LocalChatPreferences provides ChatPreferences(motion = ChatMotion(textScramble = true)),
                ) {
                    ChatMotionLabel(AnnotatedString(title), style = androidx.compose.material3.MaterialTheme.typography.titleSmall)
                }
            }
        }
        rule.onNodeWithText("Initial").assertExists()
        rule.mainClock.autoAdvance = false
        try {
            rule.runOnIdle { title = "Open 中文 1 🦋" }
            rule.mainClock.advanceTimeBy(65)
            rule.onNodeWithText("Initial").assertDoesNotExist()
            rule.onNodeWithText(title).assertExists()
            rule.mainClock.advanceTimeBy(350)
            rule.onNodeWithText(title).assertIsDisplayed()
        } finally {
            rule.mainClock.autoAdvance = true
        }
    }

    @Test fun dynamicSendToolbarOnlyOffersTheSuppliedActions() {
        val choices = mutableListOf<String>()
        val menu = ChatSendMenu(en, onDismiss = {}, onQueue = { choices += "queue" },
            onDictate = { choices += "voice" })
        rule.setContent {
            DshTheme(darkTheme = false) {
                androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.requiredWidth(300.dp)) {
                    menu.Present(dynamicToolbar = true)
                }
            }
        }
        rule.onNodeWithTag("send-mode-toolbar").assertExists()
        rule.onNodeWithTag("send-mode-interrupt").assertDoesNotExist()
        rule.onNodeWithTag("send-mode-steer").assertDoesNotExist()
        rule.onNodeWithTag("send-mode-queue").performClick()
        rule.onNodeWithTag("send-mode-dictate").performClick()
        rule.runOnIdle { assertEquals(listOf("queue", "voice"), choices) }
    }

    @Test fun runningPromptCanContinueDictationWithoutSubmittingTheDraft() {
        var starts = 0
        val callbacks = ChatScreenCallbacks(
            onSend = { error("No submission") },
            onSendOptions = { _, _ -> error("No mode selected") },
            voice = ChatComposerVoice(ComposerVoiceState.Idle,
                onStart = { hold -> check(!hold); starts++ }, onRelease = {}, onStop = {}, onCancel = {}),
        )
        rule.setContent {
            DshTheme(darkTheme = false) {
                ChatScreen(ChatScreenState(sessionKey = "one", initialDraft = "unfinished", running = true), en, callbacks)
            }
        }
        rule.onNodeWithTag(ChatComposerTags.Primary).performSemanticsAction(SemanticsActions.OnLongClick)
        rule.onNodeWithTag("send-mode-dictate").performClick()
        rule.runOnIdle { assertEquals(1, starts) }
        assertEditableText("unfinished")
    }

    @Test
    fun runningPromptOnlyInterruptsOnAnExplicitChoiceFromTheSameEditor() {
        val interrupted = mutableListOf<String>()
        val callbacks = ChatScreenCallbacks(
            onSend = { error("No plain submission") },
            onSendOptions = { _, _ -> error("No ordinary queue or steer choice") },
            onInterruptAndSend = { interrupted += it.text },
        )
        var id by mutableStateOf("first")
        rule.setContent {
            DshTheme(darkTheme = false) {
                ChatScreen(ChatScreenState(sessionKey = id, initialDraft = "draft-$id", running = true), en, callbacks)
            }
        }
        rule.onNodeWithTag(ChatComposerTags.Primary).performSemanticsAction(SemanticsActions.OnLongClick)
        rule.onNodeWithText(en.chatSteer).assertExists()
        rule.onNodeWithText(en.chatQueue).assertExists()
        rule.onNodeWithText(en.chatInterruptAndSend).assertExists()
        rule.runOnIdle { id = "second" }
        rule.onNodeWithText(en.chatInterruptAndSend).assertDoesNotExist()
        rule.onNodeWithTag(ChatComposerTags.Primary).performSemanticsAction(SemanticsActions.OnLongClick)
        rule.onNodeWithText(en.chatInterruptAndSend).performClick()
        rule.runOnIdle { assertEquals(listOf("draft-second"), interrupted) }
    }

    @Test
    fun completionReplacesOnlyTheEditorAndRecompositionKeepsLaterTyping() {
        var state by mutableStateOf(ChatScreenState(sessionKey = "one", initialDraft = "/mo"))
        rule.setContent {
            DshTheme(darkTheme = false) {
                ChatScreen(state, en, ChatScreenCallbacks(onSend = {}))
            }
        }
        assertEditableText("/mo")
        rule.runOnIdle { state = state.copy(initialDraft = "/model ", draftRevision = 1) }
        assertEditableText("/model ")
        rule.onNodeWithTag(ChatComposerTags.Field).performTextInput("local")
        rule.runOnIdle { state = state.copy(title = "renamed") }
        assertEditableText("/model local")
    }

    @Test
    fun draftSurvivesFailedSendAndClearsOnlyAfterAcceptedTokenAdvances() {
        var screenState by mutableStateOf(
            ChatScreenState(
                sessionKey = "s1",
                title = "Main chat",
                items = listOf(
                    UserChatItem(seq = 1, time = 1L, text = "Hello", images = emptyList(), files = emptyList()),
                    AssistantChatItem(id = "a2", seq = 2, text = "Hi there", reasoning = ""),
                ),
                quote = "Quoted snippet",
            ),
        )
        lateinit var focus: androidx.compose.ui.focus.FocusManager
        val submissions = mutableListOf<ChatDraftSubmission>()

        rule.setContent {
            focus = androidx.compose.ui.platform.LocalFocusManager.current
            DshTheme(darkTheme = false) {
                ChatScreen(
                    state = screenState,
                    strings = en,
                    callbacks = ChatScreenCallbacks(
                        onSend = { submissions.add(it) },
                    ),
                )
            }
        }

        rule.onNodeWithTag(ChatScreenTags.TopBar).assertIsDisplayed()
        rule.onNodeWithText("Main chat").assertIsDisplayed()
        rule.onNodeWithTag(ChatComposerTags.Quote).assertIsDisplayed()

        // Tap send -> callback receives snapshot, editor keeps draft until accepted.
        rule.onNodeWithTag(ChatComposerTags.Field).performTextInput("Follow-up")
        rule.onNodeWithTag(ChatComposerTags.Primary).performClick()
        assertEquals(listOf(ChatDraftSubmission("Follow-up", quote = "Quoted snippet")), submissions)
        assertEditableText("Follow-up")

        // Simulate failure -> draft remains editable and retry banner appears.
        rule.runOnIdle {
            focus.clearFocus()
            screenState = screenState.copy(statusError = "Network failed")
        }
        rule.waitForIdle()
        rule.onNodeWithTag(ChatScreenTags.StatusBanner).assertIsDisplayed()
        assertEditableText("Follow-up")

        // Acceptance token advances -> draft clears because text still matches submitted snapshot.
        screenState = screenState.copy(statusError = null, quote = null, draftClearToken = 1)
        rule.waitForIdle()
        assertEditableText("")
        rule.onNodeWithTag(ChatComposerTags.Quote).assertDoesNotExist()
    }

    @Test
    fun midSendEditIsPreservedWhenEarlierAcceptedTokenArrives() {
        var screenState by mutableStateOf(ChatScreenState(sessionKey = "s1", title = "Chat"))
        val submissions = mutableListOf<ChatDraftSubmission>()

        rule.setContent {
            DshTheme(darkTheme = false) {
                ChatScreen(
                    state = screenState,
                    strings = en,
                    callbacks = ChatScreenCallbacks(onSend = { submissions.add(it) }),
                )
            }
        }

        rule.onNodeWithTag(ChatComposerTags.Field).performTextInput("First")
        rule.onNodeWithTag(ChatComposerTags.Primary).performClick()
        rule.onNodeWithTag(ChatComposerTags.Field).performTextReplacement("First edited")

        screenState = screenState.copy(draftClearToken = 1)
        rule.waitForIdle()
        assertEditableText("First edited")
        assertEquals(1, submissions.size)
    }

    @Test
    fun expiredLoginDoesNotFallBackToRetryOrDismiss() {
        var signIns = 0
        var signIn by mutableStateOf<(() -> Unit)?>(null)
        rule.setContent {
            DshTheme(darkTheme = false) {
                ChatScreen(
                    state = ChatScreenState(connection = ChatConnectionState.SignInRequired),
                    strings = en,
                    callbacks = ChatScreenCallbacks(
                        onSend = {},
                        onRetry = { error("unexpected retry") },
                        onReconnect = { error("unexpected reconnect") },
                        onDismissError = { error("cannot dismiss an expired login") },
                        onSignInAgain = signIn,
                    ),
                )
            }
        }
        rule.onNodeWithText(en.stateEngineAuthFailed).assertIsDisplayed()
        rule.onNodeWithTag(ChatScreenTags.StatusRetry).assertDoesNotExist()
        rule.onNodeWithTag(ChatScreenTags.StatusDismiss).assertDoesNotExist()
        rule.onNodeWithTag(ChatScreenTags.StatusSignIn).assertDoesNotExist()
        signIn = { signIns++ }
        rule.onNodeWithTag(ChatScreenTags.StatusSignIn).assertTextContains(en.remoteSignInAgain).performClick()
        assertEquals(1, signIns)
    }

    @Test fun historyPrefetchWaitsForTheReadingEdgeAndAdvancesByLogCursor() {
        val rows = (31..110).map { UserChatItem(it, 0, "row $it", emptyList(), emptyList()) }
        var screen by mutableStateOf(ChatScreenState(sessionKey = "s", items = rows,
            history = ChatHistoryState(hasMore = true, oldestSeq = 31)))
        val requests = mutableListOf<Int?>()
        rule.setContent {
            DshTheme(darkTheme = false) {
                ChatScreen(screen, en, ChatScreenCallbacks(onSend = {}, onLoadHistory = {
                    requests += screen.history.oldestSeq
                }))
            }
        }
        rule.runOnIdle { assertEquals(0, requests.size) }
        rule.onNodeWithTag(TIMELINE_TAG).performScrollToIndex(2)
        rule.runOnIdle {
            assertEquals(listOf(31), requests)
            screen = screen.copy(history = screen.history.copy(loading = true))
        }
        rule.runOnIdle { screen = screen.copy(history = screen.history.copy(loading = false)) }
        rule.runOnIdle {
            assertEquals(listOf(31), requests)
            screen = screen.copy(history = screen.history.copy(oldestSeq = 20))
        }
        rule.runOnIdle {
            assertEquals(listOf(31, 20), requests)
            screen = screen.copy(items = (1..30).map { UserChatItem(it, 0, "row $it", emptyList(), emptyList()) } + rows,
                history = screen.history.copy(oldestSeq = 1))
        }
        rule.runOnIdle { assertEquals(listOf(31, 20), requests) }
        rule.onNodeWithTag(TIMELINE_TAG).performScrollToIndex(0)
        rule.runOnIdle { assertEquals(listOf(31, 20, 1), requests) }
    }

    @Test fun aShortHistoryPrefetchesOnlyWhenConnectedReadyAndNotAlreadyLoading() {
        var screen by mutableStateOf(ChatScreenState(sessionKey = "s", connection = ChatConnectionState.Connecting,
            items = listOf(AssistantChatItem("a", "hello", "")), history = ChatHistoryState(true, oldestSeq = 88)))
        var requests = 0
        rule.setContent {
            DshTheme(darkTheme = false) {
                ChatScreen(screen, en, ChatScreenCallbacks(onSend = {}, onLoadHistory = { requests++ }))
            }
        }
        rule.runOnIdle {
            assertEquals(0, requests)
            screen = screen.copy(connection = ChatConnectionState.Connected, sessionReady = false)
        }
        rule.runOnIdle {
            assertEquals(0, requests)
            screen = screen.copy(sessionReady = true, history = screen.history.copy(loading = true))
        }
        rule.onNodeWithTag(ChatScreenTags.HistoryHeader).assertHeightIsEqualTo(48.dp)
        rule.onNodeWithTag(ChatScreenTags.HistoryLoad).assertDoesNotExist()
        rule.runOnIdle {
            assertEquals(0, requests)
            screen = screen.copy(history = screen.history.copy(loading = false))
        }
        // A host can return no progress. Leave the same slot tappable without polling.
        rule.onNodeWithTag(ChatScreenTags.HistoryHeader).assertHeightIsEqualTo(48.dp)
        rule.onNodeWithTag(ChatScreenTags.HistoryLoad).assertIsDisplayed()
        rule.runOnIdle {
            assertEquals(1, requests)
            screen = screen.copy(history = screen.history.copy(error = "failed", oldestSeq = 42))
        }
        rule.runOnIdle { assertEquals(1, requests) }
        rule.onNodeWithTag(ChatScreenTags.HistoryRetry).performClick()
        rule.runOnIdle { assertEquals(2, requests) }
    }

    @Test
    fun rendersHistoryRetryAttachmentEntryAndPendingRequestOutcomes() {
        var retried = 0
        var historyCalls = 0
        var addAttachmentCalls = 0
        var drawerCalls = 0
        var newChatCalls = 0
        val responses = mutableListOf<Pair<PendingHostRequest, HostOutcome>>()
        val approval = pending(
            "s1",
            "ap-1",
            ApprovalRequestedEvent(
                ApprovalRequest(
                    eventId = "ap-1",
                    sessionId = "s1",
                    toolName = "bash",
                    reason = "Run test",
                    raw = JSONObject().put("command", "echo ok"),
                ),
            ),
        )
        var screenState by mutableStateOf(
            ChatScreenState(
                sessionKey = "s1",
                title = "Build",
                connection = ChatConnectionState.Disconnected,
                history = ChatHistoryState(hasMore = true),
                pendingRequests = listOf(approval),
            ),
        )

        rule.setContent {
            DshTheme(darkTheme = false) {
                ChatScreen(
                    state = screenState,
                    strings = en,
                    callbacks = ChatScreenCallbacks(
                        onSend = {},
                        onReconnect = { retried += 1 },
                        onLoadHistory = { historyCalls += 1 },
                        onAddAttachment = { addAttachmentCalls += 1 },
                        onOpenDrawer = { drawerCalls += 1 },
                        onNewChat = { newChatCalls += 1 },
                        onRespond = { req, outcome -> responses.add(req to outcome) },
                    ),
                )
            }
        }

        rule.onNodeWithTag(ChatScreenTags.Drawer).performClick()
        rule.onNodeWithTag(ChatScreenTags.NewChat).performClick()
        rule.onNodeWithTag(ChatScreenTags.StatusRetry).performClick()
        rule.onNodeWithTag(ChatComposerTags.Plus).performClick()
        assertEquals(1, drawerCalls)
        assertEquals(1, newChatCalls)
        assertEquals(1, retried)
        assertEquals(1, addAttachmentCalls)

        // While disconnected, orphan approval is inline in the timeline above composer, not a bottom stack.
        rule.onNodeWithTag(ChatScreenTags.RequestsContainer).assertDoesNotExist()
        rule.onNodeWithTag("chat-inline-request").assertIsDisplayed()
        rule.onNodeWithTag("chat_request_approval_card").assertIsDisplayed()
        rule.onNodeWithTag("chat_request_allow_once").assertIsNotEnabled()

        // Connect and allow once -> responds with the exact PendingHostRequest instance.
        screenState = screenState.copy(connection = ChatConnectionState.Connected)
        rule.waitForIdle()
        rule.onNodeWithTag(ChatScreenTags.HistoryLoad).performClick()
        assertEquals(1, historyCalls)
        rule.onNodeWithTag("chat_request_allow_once").assertIsEnabled().performClick()
        assertEquals(listOf(approval to HostOutcome.AllowOnce), responses)
    }

    @Test
    fun wiresOnClaimQuestionWaitAndClosesWhenRequestDisappears() {
        val timed = pending(
            "s1",
            "q-wait-1",
            UserQuestionRequestedEvent(
                UserQuestionRequest(
                    eventId = "q-wait-1",
                    sessionId = "s1",
                    questions = listOf(UserQuestion("q1", "Timed?", options = listOf(QuestionOption("Ok")))),
                    waitCallId = "wait-1",
                    timed = true,
                    raw = JSONObject().put("wait", JSONObject().put("callId", "wait-1").put("timed", true)),
                ),
            ),
        )
        var screenState by mutableStateOf(
            ChatScreenState(
                sessionKey = "s1",
                title = "Wait",
                connection = ChatConnectionState.Connected,
                pendingRequests = listOf(timed),
            ),
        )
        var claimedRequest: PendingHostRequest? = null
        var listener: QuestionTimeoutListener? = null
        var closes = 0

        rule.setContent {
            DshTheme(darkTheme = false) {
                ChatScreen(
                    state = screenState,
                    strings = en,
                    callbacks = ChatScreenCallbacks(
                        onSend = {},
                        onClaimQuestionWait = { req, l ->
                            claimedRequest = req
                            listener = l
                            Closeable { closes++ }
                        },
                    ),
                )
            }
        }

        rule.waitUntil(5_000) { listener != null }
        assertSame(timed, claimedRequest)
        listener!!.onRemaining(10_000L)
        rule.waitForIdle()
        rule.onNodeWithTag("chat_request_question_countdown").assertIsDisplayed().assertTextContains("second", substring = true)
        rule.onNodeWithTag("chat_request_question_pause").assertDoesNotExist()

        screenState = screenState.copy(pendingRequests = emptyList())
        rule.waitForIdle()
        assertEquals(1, closes)
    }

    @Test
    fun chromeOverlaysTimelineAndStatusBannerSitsAboveComposer() {
        rule.setContent {
            DshTheme(darkTheme = false) {
                ChatScreen(
                    state = ChatScreenState(
                        sessionKey = "chrome",
                        title = "Overlap",
                        connection = ChatConnectionState.Disconnected,
                        items = listOf(UserChatItem(seq = 1, time = 1L, text = "hello chrome", images = emptyList(), files = emptyList())),
                    ),
                    strings = en,
                    callbacks = ChatScreenCallbacks(onSend = {}, onRetry = {}),
                )
            }
        }
        val timelineBox = rule.onNodeWithTag(TIMELINE_TAG).fetchSemanticsNode().boundsInRoot
        val barBox = rule.onNodeWithTag(ChatScreenTags.TopBar).fetchSemanticsNode().boundsInRoot
        val bannerBox = rule.onNodeWithTag(ChatScreenTags.StatusBanner).fetchSemanticsNode().boundsInRoot
        val composerBox = rule.onNodeWithTag(ChatComposerTags.Field).fetchSemanticsNode().boundsInRoot
        // Timeline viewport runs under the floating header and down behind the composer.
        assertTrue("timeline top ${timelineBox.top} should reach above header bottom ${barBox.bottom}", timelineBox.top < barBox.bottom)
        assertTrue("timeline bottom ${timelineBox.bottom} should reach below composer top ${composerBox.top}", timelineBox.bottom > composerBox.top)
        assertTrue("status banner should sit above composer", bannerBox.bottom <= composerBox.top)
        assertTrue("status banner should sit below top bar", bannerBox.top >= barBox.bottom)
    }

    @Test
    fun inlineApprovalsAttachToToolOrRenderOnceAsOrphanAndQueueBridgeShowsBubbles() {
        val attachedRequest = ApprovalRequest(eventId = "ap-att", sessionId = "s", toolName = "bash")
        val attachedTicket = pending("s", "ap-att", ApprovalRequestedEvent(attachedRequest))
        val orphanTicket = pending("s", "ap-orphan", ApprovalRequestedEvent(ApprovalRequest("ap-orphan", "s", "bash")))
        val tool = ToolChatItem(
            callId = "t-att", name = "bash", arguments = "{}", status = ToolStatus.AWAITING_APPROVAL,
            pendingApproval = attachedRequest,
        )
        var lastSent: String? = null
        val handlers = ChatPendingPromptHandlers(
            onSendNow = { lastSent = it }, onSteer = {}, onWithdraw = {}, onEditFailed = {},
        )
        var prompts by mutableStateOf(
            listOf(
                ChatPendingPrompt(
                    key = "k1", promptId = "p1", text = "queued inline text", label = en.chatQueuedAfterTurn,
                    canSendNow = true, sendNowLabel = en.chatSendNow, canWithdraw = true, withdrawLabel = en.chatWithdraw,
                ),
            ),
        )
        rule.setContent {
            DshTheme(darkTheme = false) {
                ChatScreen(
                    state = ChatScreenState(
                        sessionKey = "inline",
                        title = "Inline",
                        connection = ChatConnectionState.Connected,
                        sessionReady = true,
                        items = listOf(tool),
                        pendingRequests = listOf(attachedTicket, orphanTicket),
                    ),
                    strings = en,
                    callbacks = ChatScreenCallbacks(
                        onSend = {},
                        queuedPrompts = {
                            val bridge = LocalChatInlineBridge.current
                            val current = prompts
                            SideEffect {
                                if (bridge != null && bridge.pendingPrompts != current) bridge.pendingPrompts = current
                                if (bridge != null && bridge.pendingHandlers !== handlers) bridge.pendingHandlers = handlers
                            }
                        },
                    ),
                )
            }
        }

        // Exactly two cards (attached + orphan), no bottom 280dp stack, no duplication.
        rule.waitUntil(5_000) {
            rule.onAllNodesWithTag("chat_request_approval_card").fetchSemanticsNodes().size == 2
        }
        rule.onNodeWithTag(ChatScreenTags.RequestsContainer).assertDoesNotExist()
        rule.onAllNodesWithTag("chat_request_approval_card").assertCountEquals(2)
        rule.onNodeWithTag("chat-attached-approval").assertIsDisplayed()
        rule.onNodeWithTag("chat-inline-request").assertIsDisplayed()
        val toolNode = rule.onNodeWithTag("$TIMELINE_ITEM_TAG-${tool.key}").fetchSemanticsNode().boundsInRoot
        val attachedNode = rule.onNodeWithTag("chat-attached-approval").fetchSemanticsNode().boundsInRoot
        assertTrue("attached approval (${attachedNode.top}) renders below its tool row (${toolNode.top})", attachedNode.top >= toolNode.top)

        // Inline queue bubble published via bridge renders at the timeline tail and handles actions.
        rule.onNodeWithTag("chat-pending-bubble").assertIsDisplayed()
        rule.onNodeWithText("queued inline text").assertIsDisplayed()
        rule.onNodeWithText(en.chatQueuedAfterTurn).assertIsDisplayed()
        rule.onNodeWithTag("chat-pending-send-now").performClick()
        rule.runOnIdle { assertEquals("p1", lastSent) }

        rule.runOnIdle { prompts = emptyList() }
        rule.waitUntil(5_000) {
            rule.onAllNodesWithTag("chat-pending-bubble").fetchSemanticsNodes().isEmpty()
        }
        rule.onNodeWithTag("chat-pending-bubble").assertDoesNotExist()
    }

    @Test
    fun welcomeContentIsBiasedAboveCenter() {
        rule.setContent {
            DshTheme(darkTheme = false) {
                Box(Modifier.size(400.dp, 800.dp)) {
                    ChatWelcomeContent(
                        ready = true,
                        onSuggestion = {},
                        suggestions = emptyList(),
                        tips = emptyList(),
                        title = "Welcome heading",
                        subtitle = "",
                        hero = {},
                    )
                }
            }
        }
        val container = rule.onNodeWithTag("chat-welcome").fetchSemanticsNode().boundsInRoot
        val heading = rule.onNodeWithText("Welcome heading").fetchSemanticsNode().boundsInRoot
        assertTrue(
            "welcome heading center ${heading.center.y} should be above container center ${container.center.y}",
            heading.center.y < container.center.y,
        )
    }
}

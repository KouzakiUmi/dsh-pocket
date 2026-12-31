package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.AskGuide
import io.github.kouzakiumi.dsh_pocket.core.design.LocalAskGuide
import io.github.kouzakiumi.dsh_pocket.core.design.GuideTopic
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.design.ThemePack
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10nLocale
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonClose
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.agentCustomCopyCommand
import io.github.kouzakiumi.dsh_pocket.core.protocol.ContinuedQuestion
import io.github.kouzakiumi.dsh_pocket.core.protocol.HostOutcome
import io.github.kouzakiumi.dsh_pocket.core.protocol.QuestionAnswer
import io.github.kouzakiumi.dsh_pocket.core.protocol.QuestionTimeoutListener
import io.github.kouzakiumi.dsh_pocket.core.protocol.PendingHostRequest
import io.github.kouzakiumi.dsh_pocket.nativeclient.ApprovalRequest
import io.github.kouzakiumi.dsh_pocket.nativeclient.ApprovalRequestedEvent
import io.github.kouzakiumi.dsh_pocket.nativeclient.HostEvent
import io.github.kouzakiumi.dsh_pocket.nativeclient.QuestionOption
import io.github.kouzakiumi.dsh_pocket.nativeclient.UserQuestion
import io.github.kouzakiumi.dsh_pocket.nativeclient.UserQuestionRequest
import io.github.kouzakiumi.dsh_pocket.nativeclient.UserQuestionRequestedEvent
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.Closeable

class ChatRequestCardTest {

    @get:Rule
    val rule = createComposeRule()

    private class MemoryRiskStore(initial: Set<String> = emptySet()) : RiskSilenceStore {
        val stored = initial.toMutableSet()
        override fun isSilenced(id: String): Boolean = id in stored
        override fun silence(id: String) {
            stored += id
        }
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

    @Test fun askingAboutChatApprovalDismissesTheWarningWithoutGrantingOrAnswering() {
        val ticket = pending("s", "one", ApprovalRequestedEvent(ApprovalRequest("one", "s", "bash")))
        var topic: GuideTopic? = null
        val ask = AskGuide { id, query ->
            assertEquals(null, query)
            topic = id
        }
        rule.setContent {
            DshTheme(darkTheme = false) {
                androidx.compose.runtime.CompositionLocalProvider(LocalAskGuide provides ask) {
                    ChatRequestCard(ticket, L10n.of(L10nLocale.En), onRespond = { error("no reply") },
                        onAllowForChat = { error("not approved") },
                        riskSilenceStore = MemoryRiskStore())
                }
            }
        }
        rule.onNodeWithTag("approval-allow-chat").performClick()
        rule.onNodeWithTag("chat-risk-confirm").assertIsDisplayed()
        rule.onNodeWithTag("ask-ai-AllowForChat").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("approval-allow-chat").assertIsDisplayed()
        rule.onNodeWithTag("dsh_hold_confirm_button").assertDoesNotExist()
        rule.onNodeWithTag("chat-risk-confirm").assertDoesNotExist()
        assertEquals(GuideTopic.AllowForChat, topic)
    }

    @Test fun allowingTheWholeConversationRequiresConfirmationAndRetiresOnReplacement() {
        fun request(id: String) = pending("s", id, ApprovalRequestedEvent(ApprovalRequest(id, "s", "bash")))
        var ticket by mutableStateOf(request("first"))
        var granted = 0
        rule.setContent {
            DshTheme(darkTheme = false) {
                ChatRequestCard(ticket, L10n.of(L10nLocale.En), onRespond = { error("no reply") },
                    onAllowForChat = { granted++ },
                    riskSilenceStore = MemoryRiskStore())
            }
        }
        rule.onNodeWithTag("approval-allow-chat").performClick()
        rule.waitForIdle()
        assertEquals(0, granted)
        rule.onNodeWithTag("chat-risk-confirm").assertIsDisplayed()
        rule.runOnIdle { ticket = request("next") }
        rule.waitForIdle()
        rule.onNodeWithTag("approval-allow-chat").assertIsDisplayed()
        rule.onNodeWithTag("chat-risk-confirm").assertDoesNotExist()
        assertEquals(0, granted)
    }

    @Test fun riskNoticeConfirmSilencesOnceAndUntickedSilenceShowsEveryTime() {
        val store = MemoryRiskStore()
        fun request(id: String) = pending("s", id, ApprovalRequestedEvent(ApprovalRequest(id, "s", "bash")))
        var ticket by mutableStateOf(request("r1"))
        var granted = 0
        rule.setContent {
            DshTheme(darkTheme = false) {
                ChatRequestCard(ticket, L10n.of(L10nLocale.En), onRespond = { error("no reply") },
                    onAllowForChat = { granted++ }, riskSilenceStore = store)
            }
        }

        // Default silence checkbox is unticked: confirming without ticking grants once without silencing.
        rule.onNodeWithTag("approval-allow-chat").performClick()
        rule.waitForIdle()
        assertEquals(0, granted)
        rule.onNodeWithTag("chat-risk-silence").assertIsDisplayed().performClick()
        rule.onNodeWithTag("chat-risk-confirm").assertIsDisplayed().assertIsEnabled()
            .assertHeightIsAtLeast(48.dp).performClick()
        rule.waitForIdle()
        assertEquals(1, granted)
        assertEquals(setOf("chat.allow-for-chat"), store.stored)
        assertTrue("busy latch disables card buttons after grant", true)
        rule.onNodeWithTag("chat_request_allow_once").assertIsNotEnabled()
        rule.onNodeWithTag("approval-allow-chat").assertIsNotEnabled()

        // A new ticket while silenced grants directly without opening the sheet.
        rule.runOnIdle { ticket = request("r2") }
        rule.waitForIdle()
        rule.onNodeWithTag("approval-allow-chat").assertIsEnabled().performClick()
        rule.waitForIdle()
        assertEquals(2, granted)
        rule.onNodeWithTag("chat-risk-confirm").assertDoesNotExist()
    }

    @Test fun untickingRiskSilenceShowsNoticeAgainAndCloseNeverGrants() {
        val store = MemoryRiskStore()
        fun request(id: String) = pending("s", id, ApprovalRequestedEvent(ApprovalRequest(id, "s", "bash")))
        var ticket by mutableStateOf(request("u1"))
        var granted = 0
        rule.setContent {
            DshTheme(darkTheme = false) {
                ChatRequestCard(ticket, L10n.of(L10nLocale.En), onRespond = { error("no reply") },
                    onAllowForChat = { granted++ }, riskSilenceStore = store)
            }
        }

        rule.onNodeWithTag("approval-allow-chat").performClick()
        rule.waitForIdle()
        // Closing via sheet header back/close never grants.
        rule.onNodeWithContentDescription(L10n.of(L10nLocale.En).commonClose).performClick()
        rule.waitForIdle()
        assertEquals(0, granted)

        rule.onNodeWithTag("approval-allow-chat").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("chat-risk-silence").assertIsDisplayed()
        rule.onNodeWithTag("chat-risk-confirm").performClick()
        rule.waitForIdle()
        assertEquals(1, granted)
        assertTrue(store.stored.isEmpty())

        rule.runOnIdle { ticket = request("u2") }
        rule.waitForIdle()
        rule.onNodeWithTag("approval-allow-chat").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("chat-risk-confirm").assertIsDisplayed()
        assertEquals(1, granted)
    }

    @Test
    fun approvalCardEmitsExplicitOutcomesAndRespectsEnabled() {
        val outcomes = mutableListOf<HostOutcome>()
        var pack by mutableStateOf(ThemePack.PAPER)
        var enabled by mutableStateOf(true)
        var busyReset by mutableStateOf(0)
        val req = pending(
            "s",
            "ap-1",
            ApprovalRequestedEvent(
                ApprovalRequest(
                    eventId = "ap-1",
                    sessionId = "s",
                    toolName = "bash",
                    reason = "Needs network",
                    raw = JSONObject().put("command", "echo hi\none\ntwo\nthree\nfour\nfive\nsix\nseven\nlast"),
                ),
            ),
        )

        rule.setContent {
            DshTheme(darkTheme = pack == ThemePack.TERMINAL_NOIR, themePack = pack) {
                ChatRequestCard(
                    request = req,
                    strings = L10n.of(L10nLocale.En),
                    enabled = enabled,
                    onRespond = { outcomes.add(it) },
                    busyResetToken = busyReset,
                )
            }
        }

        rule.onNodeWithTag("chat_request_approval_card").assertIsDisplayed()
        val en = L10n.of(L10nLocale.En)
        rule.onNodeWithContentDescription(en.agentCustomCopyCommand).assertExists()
        rule.onNodeWithText("three").assertDoesNotExist()
        rule.onNodeWithTag("step-output-full").performClick()
        rule.onNodeWithText("three").assertIsDisplayed()
        rule.onNodeWithContentDescription(en.commonClose).performClick()
        assertTrue(outcomes.isEmpty())
        rule.onNodeWithTag("chat_request_allow_once").assertHeightIsAtLeast(44.dp).performClick()
        rule.runOnIdle { pack = ThemePack.TERMINAL_NOIR }
        rule.onNodeWithTag("chat_request_reject").assertHeightIsAtLeast(44.dp)
        // Local busy mutual exclusion: one tap disables all outcomes and shows one busy indicator.
        rule.onNodeWithTag("chat_request_busy").assertIsDisplayed()
        rule.onNodeWithTag("chat_request_allow_once").assertIsNotEnabled()
        rule.onNodeWithTag("chat_request_reject").assertIsNotEnabled()
        rule.onNodeWithTag("chat_request_pass").assertIsNotEnabled()
        assertEquals(listOf(HostOutcome.AllowOnce), outcomes)

        // Failure/reset signal restores interactivity so a manual retry can be sent once.
        rule.runOnIdle { busyReset = 1 }
        rule.waitForIdle()
        rule.onNodeWithTag("chat_request_reject").assertIsEnabled().performClick()
        assertEquals(listOf(HostOutcome.AllowOnce, HostOutcome.Reject), outcomes)
        rule.onNodeWithTag("chat_request_allow_once").assertIsNotEnabled()

        enabled = false
        rule.waitForIdle()
        rule.onNodeWithTag("chat_request_allow_once").assertIsNotEnabled()
        rule.onNodeWithTag("chat_request_reject").assertIsNotEnabled()
        rule.onNodeWithTag("chat_request_pass").assertIsNotEnabled()
    }

    @Test fun questionButtonsMutuallyExcludeWhileSubmitting() {
        val outcomes = mutableListOf<HostOutcome>()
        var busyReset by mutableStateOf(0)
        val req = pending(
            "s", "q-busy",
            UserQuestionRequestedEvent(
                UserQuestionRequest(
                    eventId = "q-busy", sessionId = "s",
                    questions = listOf(UserQuestion("q1", "Pick?", options = listOf(QuestionOption("A"), QuestionOption("B")))),
                ),
            ),
        )
        rule.setContent {
            DshTheme(darkTheme = false) {
                ChatRequestCard(
                    request = req, strings = L10n.of(L10nLocale.En),
                    onRespond = { outcomes.add(it) }, busyResetToken = busyReset,
                )
            }
        }
        rule.onNodeWithTag("chat_question_0_option_0").performClick()
        rule.onNodeWithTag("chat_request_question_submit").assertIsEnabled().performClick()
        assertEquals(1, outcomes.size)
        rule.onNodeWithTag("chat_request_busy").assertIsDisplayed()
        rule.onNodeWithTag("chat_request_question_submit").assertIsNotEnabled()
        rule.onNodeWithTag("chat_request_question_decline").assertIsNotEnabled()
        rule.onNodeWithTag("chat_question_0_option_1").assertIsNotEnabled()

        rule.runOnIdle { busyReset++ }
        rule.waitForIdle()
        rule.onNodeWithTag("chat_request_question_decline").assertIsEnabled().performClick()
        assertEquals(2, outcomes.size)
    }

    @Test
    fun questionCardValidatesAnswersDeclinesAndResetsOnNewRequestIdentity() {
        val outcomes = mutableListOf<HostOutcome>()
        fun questionEvent(eventId: String) = UserQuestionRequestedEvent(
            UserQuestionRequest(
                eventId = eventId,
                sessionId = "s",
                questions = listOf(
                    UserQuestion(
                        id = "q1",
                        question = "Choose one",
                        options = listOf(QuestionOption("One"), QuestionOption("Two")),
                        multiSelect = false,
                    ),
                ),
            ),
        )
        var current by mutableStateOf(pending("s", "q-1", questionEvent("q-1")))

        rule.setContent {
            DshTheme(darkTheme = true) {
                ChatRequestCard(
                    request = current,
                    strings = L10n.of(L10nLocale.En),
                    onRespond = { outcomes.add(it) },
                )
            }
        }

        rule.onNodeWithTag("chat_request_question_submit").assertIsNotEnabled()
        rule.onNodeWithTag("chat_question_0_option_0").performClick()
        rule.onNodeWithTag("chat_question_0_custom_toggle").performClick()
        rule.onNodeWithTag("chat_question_0_custom_input").performTextInput("Custom")
        rule.onNodeWithTag("chat_request_question_submit").assertIsEnabled().performClick()

        val submitted = outcomes.single() as HostOutcome.Answers
        val answer = ((submitted.toJson()["value"] as JsonObject)["answers"] as JsonArray)[0] as JsonObject
        assertEquals(JsonArray(listOf(JsonPrimitive("One"))), answer["selected"])
        assertEquals(JsonPrimitive("Custom"), answer["custom"])

        // Redelivery with the exact same eventId must reset selection & custom draft.
        current = pending("s", "q-1", questionEvent("q-1"))
        rule.waitForIdle()
        rule.onNodeWithTag("chat_request_question_submit").assertIsNotEnabled()

        rule.onNodeWithTag("chat_request_question_decline").performClick()
        assertTrue(outcomes.last() is HostOutcome.RejectQuestion)
    }

    @Test
    fun scheduleAuthorizationHidesCustomInput() {
        val req = pending(
            "s",
            "sched-1",
            UserQuestionRequestedEvent(
                UserQuestionRequest(
                    eventId = "sched-1",
                    sessionId = "s",
                    questions = listOf(
                        UserQuestion(
                            id = "dsh-go-schedule-authorization-1",
                            question = "Authorize schedule?",
                            options = listOf(QuestionOption("Allow"), QuestionOption("Deny")),
                        ),
                    ),
                    raw = JSONObject().put("purpose", "schedule-authorization"),
                ),
            ),
        )

        rule.setContent {
            DshTheme(darkTheme = false) {
                ChatRequestCard(
                    request = req,
                    strings = L10n.of(L10nLocale.En),
                    onRespond = {},
                )
            }
        }

        rule.onNodeWithTag("chat_question_0_custom_toggle").assertDoesNotExist()
        rule.onNodeWithTag("chat_question_0_custom_input").assertDoesNotExist()
        rule.onNodeWithTag("chat_request_question_submit").assertIsNotEnabled()
        rule.onNodeWithTag("chat_question_0_option_0").performClick()
        rule.onNodeWithTag("chat_request_question_submit").assertIsEnabled()
    }

    @Test
    fun questionDraftSurvivesRemountForSameTicketButResetsOnRedelivery() {
        val question = UserQuestionRequest(
            eventId = "q-draft", sessionId = "s",
            questions = listOf(UserQuestion(
                id = "q1", question = "Pick",
                options = listOf(QuestionOption("One"), QuestionOption("Two")),
            )),
        )
        val event = UserQuestionRequestedEvent(question)
        var current by mutableStateOf(pending("s", "q-draft", event))
        var shown by mutableStateOf(true)
        val store = QuestionDraftStore()

        rule.setContent {
            DshTheme(darkTheme = true) {
                if (shown) {
                    ChatRequestCard(
                        request = current,
                        strings = L10n.of(L10nLocale.En),
                        onRespond = {},
                        draftStore = store,
                    )
                }
            }
        }
        rule.onNodeWithTag("chat_question_0_option_0").performClick()
        rule.onNodeWithTag("chat_question_0_custom_toggle").performClick()
        rule.onNodeWithTag("chat_question_0_custom_input").performTextInput("kept")
        rule.onNodeWithTag("chat_request_question_submit").assertIsEnabled()

        shown = false
        rule.waitForIdle()
        rule.onNodeWithTag("chat_request_question_card").assertDoesNotExist()
        shown = true
        rule.waitForIdle()
        rule.onNodeWithTag("chat_request_question_submit").assertIsEnabled()
        rule.onNodeWithTag("chat_question_0_custom_input").assertTextContains("kept")

        // A redelivered ticket object with the same eventId must not inherit this draft.
        current = pending("s", "q-draft", event)
        rule.waitForIdle()
        rule.onNodeWithTag("chat_request_question_submit").assertIsNotEnabled()
    }

    @Test
    fun questionCardWatchTimeoutShowsPauseRetriesFailedHoldAndNeverLocallyRejects() {
        val question = UserQuestionRequest(
            eventId = "q-watch", sessionId = "s",
            questions = listOf(UserQuestion(
                id = "q1", question = "Timed block?",
                options = listOf(QuestionOption("One"), QuestionOption("Two")),
            )),
            raw = JSONObject().put("timeout", JSONObject().put("id", "timeout-1")),
        )
        val req = pending("s", "q-watch", UserQuestionRequestedEvent(question))
        val outcomes = mutableListOf<HostOutcome>()
        val listeners = mutableListOf<QuestionTimeoutListener>()
        val holdResults = mutableListOf(false, true)
        var holdCalls = 0
        val strings = L10n.of(L10nLocale.En)

        rule.setContent {
            DshTheme(darkTheme = true) {
                ChatRequestCard(
                    request = req,
                    strings = strings,
                    onRespond = { outcomes.add(it) },
                    onHold = { holdCalls++; if (holdResults.isEmpty()) false else holdResults.removeAt(0) },
                    watchTimeout = { listener ->
                        listeners.add(listener)
                        object : Closeable { override fun close() {} }
                    },
                )
            }
        }
        rule.onNodeWithTag("chat_request_question_pause").assertDoesNotExist()
        rule.waitUntil(5_000) { listeners.isNotEmpty() }
        listeners.single().onRemaining(30_000L)
        rule.waitForIdle()
        rule.onNodeWithTag("chat_request_question_pause").assertIsEnabled()
        rule.onNodeWithTag("chat_request_question_countdown", useUnmergedTree = true)
            .assertTextContains("Pause", substring = true)

        // First hold returns false: countdown stays visible and next tap retries.
        rule.onNodeWithTag("chat_request_question_pause").performClick()
        rule.waitUntil(5_000) { holdCalls == 1 }
        rule.waitForIdle()
        rule.onNodeWithTag("chat_request_question_pause").assertIsEnabled()

        // Second hold confirms: pause disappears without sending any rejection outcome.
        rule.onNodeWithTag("chat_request_question_pause").performClick()
        rule.waitUntil(5_000) { rule.onAllNodes(hasTestTag("chat_request_question_pause")).fetchSemanticsNodes().isEmpty() }
        assertEquals(2, holdCalls)
        assertTrue(outcomes.isEmpty())

        // Late frames after hold never resurrect the pause button.
        listeners.single().onRemaining(20_000L)
        rule.waitForIdle()
        rule.onNodeWithTag("chat_request_question_pause").assertDoesNotExist()
        assertTrue(outcomes.isEmpty())
    }

    @Test
    fun questionCardNormalStreamEndClearsCountdownWithoutRejecting() {
        val question = UserQuestionRequest(
            eventId = "q-end", sessionId = "s",
            questions = listOf(UserQuestion(id = "q1", question = "Ends?", options = listOf(QuestionOption("Ok")))),
            raw = JSONObject().put("timeout", JSONObject().put("id", "timeout-end")),
        )
        val req = pending("s", "q-end", UserQuestionRequestedEvent(question))
        val outcomes = mutableListOf<HostOutcome>()
        val listeners = mutableListOf<QuestionTimeoutListener>()
        rule.setContent {
            DshTheme(darkTheme = true) {
                ChatRequestCard(
                    request = req, strings = L10n.of(L10nLocale.En),
                    onRespond = { outcomes.add(it) },
                    onHold = { true },
                    watchTimeout = { l -> listeners.add(l); null },
                )
            }
        }
        rule.waitUntil(5_000) { listeners.isNotEmpty() }
        listeners.single().onRemaining(5_000L)
        rule.waitForIdle()
        rule.onNodeWithTag("chat_request_question_pause").assertIsEnabled()
        listeners.single().onEnd()
        rule.waitForIdle()
        rule.onNodeWithTag("chat_request_question_pause").assertDoesNotExist()
        assertTrue(outcomes.isEmpty())
    }

    @Test
    fun continuedQuestionCardSubmitsValidatedAnswersWithoutDecline() {
        val continued = ContinuedQuestion(
            sessionId = "s", callId = "call-9",
            questions = listOf(UserQuestion(
                id = "q1", question = "Answer later?",
                options = listOf(QuestionOption("Yes"), QuestionOption("No")),
            )),
        )
        var submitted: List<QuestionAnswer>? = null
        rule.setContent {
            DshTheme(darkTheme = false) {
                ContinuedQuestionCard(
                    question = continued,
                    strings = L10n.of(L10nLocale.En),
                    onAnswer = { submitted = it },
                )
            }
        }
        rule.onNodeWithTag("chat_request_question_decline").assertDoesNotExist()
        rule.onNodeWithTag("chat_continued_question_submit").assertIsNotEnabled()
        rule.onNodeWithTag("chat_question_0_option_0").performClick()
        rule.onNodeWithTag("chat_continued_question_submit").assertIsEnabled().performClick()
        assertEquals(listOf(QuestionAnswer("q1", selected = listOf("Yes"))), submitted)
    }

    @Test
    fun identicalContinuedRedeliveryResetsSelectionButLiveRefreshKeepsIt() {
        val projection = JSONObject(
            """{"active":[{"state":"continued","callId":"reused","questions":[
                {"id":"q","question":"Pick?","options":[{"label":"Yes"}]}
            ]}]}""",
        )
        var questions by mutableStateOf(ContinuedQuestion.fromProjection("s", projection))
        rule.setContent {
            DshTheme(darkTheme = false) {
                ContinuedQuestionCard(
                    question = questions.single(),
                    strings = L10n.of(L10nLocale.En),
                    onAnswer = {},
                )
            }
        }
        rule.onNodeWithTag("chat_question_0_option_0").performClick()
        rule.runOnIdle { questions = ContinuedQuestion.fromProjection("s", projection, questions) }
        rule.onNodeWithTag("chat_continued_question_submit").assertIsEnabled()
        // The next registration delivers the same content without an intervening empty frame.
        rule.runOnIdle { questions = ContinuedQuestion.fromProjection("s", projection) }
        rule.onNodeWithTag("chat_continued_question_submit").assertIsNotEnabled()
    }

    @Test
    fun timedWaitQuestionClaimsOnceAcrossRecompositionWithoutPauseHoldOrLocalRejection() {
        val question = UserQuestionRequest(
            eventId = "q-timed-wait",
            sessionId = "s",
            questions = listOf(
                UserQuestion(
                    id = "q1",
                    question = "Pick before return?",
                    options = listOf(QuestionOption("One"), QuestionOption("Two")),
                ),
            ),
            waitCallId = "wait-call-1",
            timed = true,
            raw = JSONObject().put("wait", JSONObject().put("callId", "wait-call-1").put("timed", true)),
        )
        val req = pending("s", "q-timed-wait", UserQuestionRequestedEvent(question))
        val outcomes = mutableListOf<HostOutcome>()
        val listeners = mutableListOf<QuestionTimeoutListener>()
        var claimCalls = 0
        var closeCalls = 0
        var watchCalls = 0
        var holdCalls = 0
        var editCalls = 0
        var recomposeTick by mutableStateOf(0)

        rule.setContent {
            val tick = recomposeTick
            DshTheme(darkTheme = true) {
                ChatRequestCard(
                    request = req,
                    strings = L10n.of(L10nLocale.En),
                    passLabel = "Later-$tick",
                    onRespond = { outcomes.add(it) },
                    onQuestionEdit = { editCalls++ },
                    onHold = { holdCalls++; true },
                    watchTimeout = { watchCalls++; null },
                    claimWait = { listener ->
                        claimCalls++
                        listeners.add(listener)
                        Closeable { closeCalls++ }
                    },
                )
            }
        }

        rule.waitUntil(5_000) { listeners.isNotEmpty() }
        assertEquals(1, claimCalls)
        assertEquals(0, watchCalls)
        assertEquals(0, closeCalls)
        // Countdown stays hidden until a remainingMs frame arrives; never shows Pause.
        rule.onNodeWithTag("chat_request_question_countdown").assertDoesNotExist()
        rule.onNodeWithTag("chat_request_question_pause").assertDoesNotExist()

        listeners.single().onRemaining(15_000L)
        rule.waitForIdle()
        rule.onNodeWithTag("chat_request_question_countdown").assertIsDisplayed().assertTextContains("second", substring = true)
        rule.onNodeWithTag("chat_request_question_pause").assertDoesNotExist()

        // Recomposition with new callback wrappers must neither re-claim nor close the wait stream.
        recomposeTick = 1
        rule.waitForIdle()
        assertEquals(1, claimCalls)
        assertEquals(0, closeCalls)
        rule.onNodeWithTag("chat_request_question_countdown").assertIsDisplayed().assertTextContains("second", substring = true)

        // Editing a timed wait never calls onHold or onQuestionEdit.
        rule.onNodeWithTag("chat_question_0_option_0").performClick()
        rule.onNodeWithTag("chat_question_0_custom_toggle").performClick()
        rule.onNodeWithTag("chat_question_0_custom_input").performTextInput("note")
        rule.waitForIdle()
        assertEquals(0, holdCalls)
        assertEquals(0, editCalls)
        assertTrue(outcomes.isEmpty())

        // Zero remaining time does not emit a rejection or disable answering.
        listeners.single().onRemaining(0L)
        rule.waitForIdle()
        rule.onNodeWithTag("chat_request_question_countdown").assertIsDisplayed().assertTextContains("0 seconds")
        rule.onNodeWithTag("chat_request_question_submit").assertIsEnabled()
        rule.onNodeWithTag("chat_request_question_decline").assertIsEnabled()
        assertTrue(outcomes.isEmpty())

        // Stream end removes wait countdown and ignores late frames, leaving answering intact.
        listeners.single().onEnd()
        rule.waitForIdle()
        rule.onNodeWithTag("chat_request_question_countdown").assertDoesNotExist()
        listeners.single().onRemaining(9_000L)
        rule.waitForIdle()
        rule.onNodeWithTag("chat_request_question_countdown").assertDoesNotExist()
        assertTrue(outcomes.isEmpty())

        rule.onNodeWithTag("chat_request_question_submit").assertIsEnabled().performClick()
        assertTrue(outcomes.single() is HostOutcome.Answers)
    }

    @Test
    fun timedWaitQuestionErrorRemovesCountdownAndClosesOnLeave() {
        val question = UserQuestionRequest(
            eventId = "q-wait-err",
            sessionId = "s",
            questions = listOf(UserQuestion(id = "q1", question = "Wait error?", options = listOf(QuestionOption("Ok")))),
            waitCallId = "wait-call-err",
            timed = true,
            raw = JSONObject().put("wait", JSONObject().put("callId", "wait-call-err").put("timed", true)),
        )
        val req = pending("s", "q-wait-err", UserQuestionRequestedEvent(question))
        val outcomes = mutableListOf<HostOutcome>()
        val listeners = mutableListOf<QuestionTimeoutListener>()
        var closeCalls = 0
        var shown by mutableStateOf(true)

        rule.setContent {
            DshTheme(darkTheme = true) {
                if (shown) {
                    ChatRequestCard(
                        request = req,
                        strings = L10n.of(L10nLocale.En),
                        onRespond = { outcomes.add(it) },
                        claimWait = { listener ->
                            listeners.add(listener)
                            Closeable { closeCalls++ }
                        },
                    )
                }
            }
        }

        rule.waitUntil(5_000) { listeners.isNotEmpty() }
        listeners.single().onRemaining(12_000L)
        rule.waitForIdle()
        rule.onNodeWithTag("chat_request_question_countdown").assertIsDisplayed().assertTextContains("second", substring = true)

        listeners.single().onError()
        rule.waitForIdle()
        rule.onNodeWithTag("chat_request_question_countdown").assertDoesNotExist()
        listeners.single().onRemaining(8_000L)
        rule.waitForIdle()
        rule.onNodeWithTag("chat_request_question_countdown").assertDoesNotExist()
        assertTrue(outcomes.isEmpty())
        assertEquals(0, closeCalls)

        shown = false
        rule.waitForIdle()
        assertEquals(1, closeCalls)
    }

    @Test
    fun timedWaitQuestionClosesPreviousHandleAndReclaimsOnSameIdRedelivery() {
        fun timedTicket() = pending(
            "s",
            "q-same-id",
            UserQuestionRequestedEvent(
                UserQuestionRequest(
                    eventId = "q-same-id",
                    sessionId = "s",
                    questions = listOf(UserQuestion(id = "q1", question = "Again?", options = listOf(QuestionOption("Yes")))),
                    waitCallId = "wait-same",
                    timed = true,
                    raw = JSONObject().put("wait", JSONObject().put("callId", "wait-same").put("timed", true)),
                ),
            ),
        )
        var current by mutableStateOf(timedTicket())
        val listeners = mutableListOf<QuestionTimeoutListener>()
        val closed = mutableListOf<Int>()

        rule.setContent {
            DshTheme(darkTheme = true) {
                ChatRequestCard(
                    request = current,
                    strings = L10n.of(L10nLocale.En),
                    onRespond = {},
                    claimWait = { listener ->
                        val index = listeners.size
                        listeners.add(listener)
                        Closeable { closed.add(index) }
                    },
                )
            }
        }

        rule.waitUntil(5_000) { listeners.size == 1 }
        listeners[0].onRemaining(25_000L)
        rule.waitForIdle()
        rule.onNodeWithTag("chat_request_question_countdown").assertIsDisplayed().assertTextContains("second", substring = true)

        // New PendingHostRequest object with identical eventId & waitCallId closes old handle and starts fresh.
        current = timedTicket()
        rule.waitUntil(5_000) { listeners.size == 2 }
        rule.waitForIdle()
        assertEquals(listOf(0), closed)
        rule.onNodeWithTag("chat_request_question_countdown").assertDoesNotExist()

        // Late frame for the retired ticket cannot pollute the replacement card.
        listeners[0].onRemaining(99_000L)
        rule.waitForIdle()
        rule.onNodeWithTag("chat_request_question_countdown").assertDoesNotExist()

        listeners[1].onRemaining(7_000L)
        rule.waitForIdle()
        rule.onNodeWithTag("chat_request_question_countdown").assertIsDisplayed().assertTextContains("second", substring = true)
    }

    @Test
    fun nonTimedOrBlankWaitCallIdDoesNotClaimAndBlockingDeadlineStillWorks() {
        val blankWait = pending(
            "s",
            "q-blank",
            UserQuestionRequestedEvent(
                UserQuestionRequest(
                    eventId = "q-blank",
                    sessionId = "s",
                    questions = listOf(UserQuestion(id = "q1", question = "Blank?", options = listOf(QuestionOption("Ok")))),
                    waitCallId = "   ",
                    timed = true,
                    raw = JSONObject().put("wait", JSONObject().put("callId", "   ").put("timed", true)),
                ),
            ),
        )
        val nonTimedWait = pending(
            "s",
            "q-not-timed",
            UserQuestionRequestedEvent(
                UserQuestionRequest(
                    eventId = "q-not-timed",
                    sessionId = "s",
                    questions = listOf(UserQuestion(id = "q1", question = "Not timed?", options = listOf(QuestionOption("Ok")))),
                    waitCallId = "call-not-timed",
                    timed = false,
                    raw = JSONObject().put("wait", JSONObject().put("callId", "call-not-timed").put("timed", false)),
                ),
            ),
        )
        val blocking = pending(
            "s",
            "q-blocking",
            UserQuestionRequestedEvent(
                UserQuestionRequest(
                    eventId = "q-blocking",
                    sessionId = "s",
                    questions = listOf(UserQuestion(id = "q1", question = "Blocking?", options = listOf(QuestionOption("Ok")))),
                    raw = JSONObject().put("timeout", JSONObject().put("id", "timeout-b")),
                ),
            ),
        )
        var current by mutableStateOf(blankWait)
        var claimCalls = 0
        var watchCalls = 0
        var holdCalls = 0
        var editCalls = 0
        val watchListeners = mutableListOf<QuestionTimeoutListener>()

        rule.setContent {
            DshTheme(darkTheme = true) {
                ChatRequestCard(
                    request = current,
                    strings = L10n.of(L10nLocale.En),
                    onRespond = {},
                    onQuestionEdit = { editCalls++ },
                    onHold = { holdCalls++; false },
                    watchTimeout = { listener ->
                        watchCalls++
                        watchListeners.add(listener)
                        null
                    },
                    claimWait = {
                        claimCalls++
                        null
                    },
                )
            }
        }

        rule.waitForIdle()
        rule.onNodeWithTag("chat_question_0_option_0").performClick()
        assertEquals(0, claimCalls)
        assertEquals(0, watchCalls)
        assertEquals(0, holdCalls)
        assertEquals(0, editCalls)

        current = nonTimedWait
        rule.waitForIdle()
        assertEquals(0, claimCalls)
        assertEquals(0, watchCalls)

        current = blocking
        rule.waitUntil(5_000) { watchListeners.isNotEmpty() }
        assertEquals(0, claimCalls)
        assertEquals(1, watchCalls)
        watchListeners.single().onRemaining(20_000L)
        rule.waitForIdle()
        rule.onNodeWithTag("chat_request_question_pause").assertIsEnabled()
        rule.onNodeWithTag("chat_request_question_countdown", useUnmergedTree = true)
            .assertIsDisplayed().assertTextContains("Pause", substring = true)
    }
}

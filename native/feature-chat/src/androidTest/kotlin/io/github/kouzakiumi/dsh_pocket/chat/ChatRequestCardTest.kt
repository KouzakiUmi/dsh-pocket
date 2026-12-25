package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertExists
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10nLocale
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

    private fun pending(sessionId: String, eventId: String, event: HostEvent): PendingHostRequest {
        val ctor = PendingHostRequest::class.java.getDeclaredConstructor(
            String::class.java,
            String::class.java,
            HostEvent::class.java,
        )
        ctor.isAccessible = true
        return ctor.newInstance(sessionId, eventId, event)
    }

    @Test
    fun approvalCardEmitsExplicitOutcomesAndRespectsEnabled() {
        val outcomes = mutableListOf<HostOutcome>()
        var enabled by mutableStateOf(true)
        val req = pending(
            "s",
            "ap-1",
            ApprovalRequestedEvent(
                ApprovalRequest(
                    eventId = "ap-1",
                    sessionId = "s",
                    toolName = "bash",
                    reason = "Needs network",
                    raw = JSONObject().put("command", "echo hi"),
                ),
            ),
        )

        rule.setContent {
            DshTheme(darkTheme = false) {
                ChatRequestCard(
                    request = req,
                    strings = L10n.of(L10nLocale.En),
                    enabled = enabled,
                    onRespond = { outcomes.add(it) },
                )
            }
        }

        rule.onNodeWithTag("chat_request_approval_card").assertIsDisplayed()
        rule.onNodeWithTag("chat_request_allow_once").performClick()
        rule.onNodeWithTag("chat_request_reject").performClick()
        rule.onNodeWithTag("chat_request_pass").performClick()
        assertEquals(listOf(HostOutcome.AllowOnce, HostOutcome.Reject, HostOutcome.Pass), outcomes)

        enabled = false
        rule.waitForIdle()
        rule.onNodeWithTag("chat_request_allow_once").assertIsNotEnabled()
        rule.onNodeWithTag("chat_request_reject").assertIsNotEnabled()
        rule.onNodeWithTag("chat_request_pass").assertIsNotEnabled()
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
        rule.onNodeWithTag("chat_request_question_countdown").assertTextContains("Pause")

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
        rule.onNodeWithTag("chat_request_question_pause").assertExists()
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
}

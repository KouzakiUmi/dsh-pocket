package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10nLocale
import io.github.kouzakiumi.dsh_pocket.core.protocol.HostOutcome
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
}

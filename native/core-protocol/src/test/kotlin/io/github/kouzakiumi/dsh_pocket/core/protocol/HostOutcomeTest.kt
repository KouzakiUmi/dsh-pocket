package io.github.kouzakiumi.dsh_pocket.core.protocol

import io.github.kouzakiumi.dsh_pocket.nativeclient.ApprovalRequest
import io.github.kouzakiumi.dsh_pocket.nativeclient.QuestionOption
import io.github.kouzakiumi.dsh_pocket.nativeclient.UserQuestion
import io.github.kouzakiumi.dsh_pocket.nativeclient.UserQuestionRequest
import kotlinx.serialization.json.Json
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class HostOutcomeTest {
    private val options = listOf(QuestionOption("A"), QuestionOption("B"))
    private val request = request(
        UserQuestion("one", "?", options = options),
        UserQuestion("many", "?", options = options, multiSelect = true),
    )

    private fun request(vararg questions: UserQuestion, raw: JSONObject = JSONObject()) =
        UserQuestionRequest("event", "session", questions.toList(), raw = raw)

    private fun assertWire(expected: String, outcome: HostOutcome) =
        assertEquals(Json.parseToJsonElement(expected), outcome.toJson())

    private fun assertRejected(answers: List<QuestionAnswer>, target: UserQuestionRequest = request) {
        assertThrows(IllegalArgumentException::class.java) { HostOutcome.Answers.of(target, answers) }
    }

    @Test fun approvalOutcomes() {
        assertWire("""{"kind":"result","value":"allowed-once"}""", HostOutcome.AllowOnce)
        assertWire("""{"kind":"result","value":"rejected"}""", HostOutcome.Reject)
        assertWire("""{"kind":"next"}""", HostOutcome.Pass)
        assertTrue(listOf(HostOutcome.AllowOnce, HostOutcome.Reject, HostOutcome.Pass).all { it.forApproval })
    }

    @Test fun answersKeepQuestionOrderAndOmitAbsentCustom() {
        val outcome = HostOutcome.Answers.of(
            request,
            listOf(QuestionAnswer("many", listOf("B", "A"), "note"), QuestionAnswer("one", listOf("A"))),
        )
        assertFalse(outcome.forApproval)
        assertEquals("event", outcome.eventId)
        assertWire(
            """{"kind":"result","value":{"answers":[
                {"id":"one","selected":["A"]},
                {"id":"many","selected":["B","A"],"custom":"note"}]}}""",
            outcome,
        )
    }

    @Test fun callerMutationDoesNotChangeTheOutcome() {
        val selected = mutableListOf("A")
        val outcome = HostOutcome.Answers.of(
            request(UserQuestion("one", "?", options = options)),
            listOf(QuestionAnswer("one", selected)),
        )
        selected.add("B")
        assertWire("""{"kind":"result","value":{"answers":[{"id":"one","selected":["A"]}]}}""", outcome)
    }

    @Test fun invalidBatchesAreRefused() {
        val one = QuestionAnswer("one", listOf("A"))
        val many = QuestionAnswer("many", listOf("A"))
        assertRejected(listOf(one))
        assertRejected(listOf(one, one))
        assertRejected(listOf(one, many, one))
        assertRejected(listOf(one, QuestionAnswer("other", listOf("A"))))
        assertRejected(listOf(QuestionAnswer("one", listOf("C")), many))
        assertRejected(listOf(QuestionAnswer("one", listOf("A", "B")), many))
        assertRejected(listOf(one, QuestionAnswer("many", listOf("A", "A"))))
        assertRejected(listOf(one, QuestionAnswer("many")))
        assertRejected(listOf(one, QuestionAnswer("many", custom = "  ")))
        assertRejected(emptyList(), request())
        val duplicate = UserQuestion("one", "?", options = options)
        assertRejected(listOf(one), request(duplicate, duplicate))
    }

    @Test fun freeTextQuestionTakesCustomAnswer() {
        val outcome = HostOutcome.Answers.of(
            request(UserQuestion("free", "?")),
            listOf(QuestionAnswer("free", custom = "text")),
        )
        assertWire("""{"kind":"result","value":{"answers":[{"id":"free","selected":[],"custom":"text"}]}}""", outcome)
    }

    @Test fun scheduleAuthorizationNeedsAnExplicitChoice() {
        val id = "dsh-go-schedule-authorization-1"
        val target = request(
            UserQuestion(id, "?", options = options),
            raw = JSONObject().put("purpose", "schedule-authorization"),
        )
        assertRejected(listOf(QuestionAnswer(id, custom = "yes")), target)
        assertRejected(listOf(QuestionAnswer(id, listOf("A"), "if")), target)
        HostOutcome.Answers.of(target, listOf(QuestionAnswer(id, listOf("A"))))
    }

    @Test fun questionRejections() {
        assertWire(
            """{"kind":"rejected","error":{"name":"UserQuestionError","message":"declined"}}""",
            HostOutcome.RejectQuestion(),
        )
        assertWire(
            """{"kind":"rejected","error":{"name":"UserQuestionError",
                "message":"The user declined to answer this question.","code":"ASK_CANCELLED"}}""",
            HostOutcome.RejectQuestion.declined(),
        )
        assertEquals("ASK_TIMED_OUT", HostOutcome.RejectQuestion.timedOut().code)
        assertFalse(HostOutcome.RejectQuestion().forApproval)
        assertThrows(IllegalArgumentException::class.java) { HostOutcome.RejectQuestion(name = " ") }
        assertThrows(IllegalArgumentException::class.java) { HostOutcome.RejectQuestion(message = "") }
        assertThrows(IllegalArgumentException::class.java) { HostOutcome.RejectQuestion(code = "") }
    }

    @Test fun autoAllowNeedsTheExactGrant() {
        val approval = ApprovalRequest("event", "session", "tool")
        val grant = AutoAllowGrant("host", "session")
        assertEquals(HostOutcome.AllowOnce, autoAllowOutcome(grant, "host", approval))
        assertNull(autoAllowOutcome(null, "host", approval))
        assertNull(autoAllowOutcome(grant, "other", approval))
        assertNull(autoAllowOutcome(grant, "host", ApprovalRequest("event", "child", "tool")))
        assertNull(autoAllowOutcome(grant, "host", ApprovalRequest("", "session", "tool")))
        assertNull(autoAllowOutcome(grant, "host", approval, setOf("event")))
        assertNull(autoAllowOutcome(AutoAllowGrant("", "session"), "", approval))
    }
}

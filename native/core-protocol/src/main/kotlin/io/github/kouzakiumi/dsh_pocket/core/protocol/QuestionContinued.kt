package io.github.kouzakiumi.dsh_pocket.core.protocol

import io.github.kouzakiumi.dsh_pocket.nativeclient.UserQuestion
import io.github.kouzakiumi.dsh_pocket.nativeclient.UserQuestionRequest
import io.github.kouzakiumi.dsh_pocket.nativeclient.jArr
import io.github.kouzakiumi.dsh_pocket.nativeclient.jStr
import io.github.kouzakiumi.dsh_pocket.nativeclient.objectList
import org.json.JSONObject

/**
 * A timed `ask_user_question` call whose tool call already returned pending (or resume repair
 * recorded `TOOL_OUTCOME_UNKNOWN`), reconstructed from the Host's `userQuestions` projection.
 * Only `state == "continued"` calls belong here: they are answered via `userQuestions/answer`
 * (a steered user message), never via the retired waterfall `$events/result` ticket.
 */
class ContinuedQuestion(
    val sessionId: String,
    val callId: String,
    val questions: List<UserQuestion>,
) {
    init {
        require(sessionId.isNotBlank()) { "sessionId must not be blank" }
        require(callId.isNotBlank()) { "callId must not be blank" }
        require(questions.isNotEmpty()) { "questions must not be empty" }
    }

    /** Stable structural identity so unrelated projection refreshes do not reset card drafts. */
    val contentKey: String by lazy {
        val qs = questions.joinToString("\u0001") { q ->
            listOf(
                q.id, q.question, q.detail.orEmpty(), q.header.orEmpty(), q.multiSelect.toString(),
                q.options.joinToString("\u0002") { "${it.label}\u0003${it.description.orEmpty()}" },
            ).joinToString("\u0004")
        }
        "$sessionId\u0005$callId\u0005$qs"
    }

    override fun equals(other: Any?): Boolean = other is ContinuedQuestion && other.contentKey == contentKey
    override fun hashCode(): Int = contentKey.hashCode()

    /** Synthetic request shape so question draft validation and HostOutcome rules can be reused. */
    fun draftRequest(): UserQuestionRequest = UserQuestionRequest(
        eventId = "continued:$callId",
        sessionId = sessionId,
        questions = questions,
    )

    companion object {
        /**
         * Reads the wire `userQuestions` projection value (`{active, settled}`). Malformed items
         * are skipped and duplicate callIds collapsed so card keys stay unique.
         */
        fun fromProjection(sessionId: String, value: Any?): List<ContinuedQuestion> {
            val view = value as? JSONObject ?: return emptyList()
            val out = ArrayList<ContinuedQuestion>()
            for (item in objectList(jArr(view, "active"))) {
                if (jStr(item, "state") != "continued") continue
                val callId = jStr(item, "callId") ?: continue
                if (callId.isBlank()) continue
                val questions = objectList(jArr(item, "questions")).map { UserQuestion.fromJson(it) }
                if (questions.isEmpty()) continue
                out.add(ContinuedQuestion(sessionId, callId, questions))
            }
            return out.distinctBy { it.callId }
        }
    }
}

/** Observations of `userQuestions/watchTimeout` for one still-pending blocking question ticket. */
interface QuestionTimeoutListener {
    fun onRemaining(remainingMs: Long)

    /** The Host confirmed that the blocking deadline is permanently disabled (`{held: true}`). */
    fun onHeld()

    /** Normal one-shot stream completion: the deadline elapsed or the question is settling. */
    fun onEnd()

    /** Stream error or socket loss: keep the last observed remaining time on the device clock. */
    fun onError()
}

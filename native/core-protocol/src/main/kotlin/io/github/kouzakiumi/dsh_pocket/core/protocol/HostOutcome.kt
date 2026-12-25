package io.github.kouzakiumi.dsh_pocket.core.protocol

import io.github.kouzakiumi.dsh_pocket.nativeclient.ApprovalRequest
import io.github.kouzakiumi.dsh_pocket.nativeclient.UserQuestion
import io.github.kouzakiumi.dsh_pocket.nativeclient.UserQuestionRequest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** One answer of a question batch; [selected] holds option labels. */
data class QuestionAnswer(
    val id: String,
    val selected: List<String> = emptyList(),
    val custom: String? = null,
)

/**
 * The `outcome` member of `$events/result`, mirroring Dart `SessionApi.respondApproval`,
 * `answerQuestion` and `rejectQuestion`. The caller owns eventId, clientId and generation.
 */
sealed class HostOutcome {
    /** True for outcomes of `approval/request`, false for `user-questions/request`. */
    abstract val forApproval: Boolean

    abstract fun toJson(): JsonObject

    /** One-shot grant; the protocol has no "always allow". */
    data object AllowOnce : HostOutcome() {
        override val forApproval = true
        override fun toJson() = result(JsonPrimitive("allowed-once"))
    }

    data object Reject : HostOutcome() {
        override val forApproval = true
        override fun toJson() = result(JsonPrimitive("rejected"))
    }

    /** Leaves an approval to other connected clients. */
    data object Pass : HostOutcome() {
        override val forApproval = true
        override fun toJson() = buildJsonObject { put("kind", "next") }
    }

    /** A complete answer batch, validated against the request it was built for. */
    class Answers private constructor(
        /** The question request these answers were validated against. */
        internal val request: UserQuestionRequest,
        private val answers: List<QuestionAnswer>,
    ) : HostOutcome() {
        val eventId: String get() = request.eventId
        override val forApproval = false

        override fun toJson() = result(
            buildJsonObject {
                put(
                    "answers",
                    JsonArray(
                        answers.map { answer ->
                            buildJsonObject {
                                put("id", answer.id)
                                put("selected", JsonArray(answer.selected.map(::JsonPrimitive)))
                                answer.custom?.let { put("custom", it) }
                            }
                        },
                    ),
                )
            },
        )

        companion object {
            /**
             * Requires every question answered exactly once, with offered labels only and at
             * most one label for a single-choice question. Encodes in question order.
             * Throws [IllegalArgumentException]; messages never contain answer text.
             */
            fun of(request: UserQuestionRequest, answers: List<QuestionAnswer>): Answers {
                require(request.eventId.isNotBlank()) { "Question request has no eventId" }
                val questions = request.questions
                require(questions.all { it.id.isNotBlank() }) { "Question id is blank" }
                require(questions.isNotEmpty()) { "Question request has no questions" }
                require(questions.distinctBy { it.id }.size == questions.size) { "Question ids are not unique" }
                val byId = answers.associateBy { it.id }
                require(byId.size == answers.size && byId.keys == questions.mapTo(HashSet()) { it.id }) {
                    "Each question must be answered exactly once"
                }
                return Answers(
                    request,
                    questions.map { validated(request, it, byId.getValue(it.id)) },
                )
            }

            private fun validated(
                request: UserQuestionRequest,
                question: UserQuestion,
                answer: QuestionAnswer,
            ): QuestionAnswer {
                val selected = answer.selected.toList()
                val offered = question.options.mapTo(HashSet()) { it.label }
                require(selected.all { it in offered }) { "Selected label was not offered" }
                require(selected.distinct().size == selected.size) { "Selected labels are repeated" }
                require(question.multiSelect || selected.size <= 1) { "Question accepts one choice" }
                require(answer.custom == null || answer.custom.isNotBlank()) { "Custom answer is blank" }
                require(selected.isNotEmpty() || answer.custom != null) { "Answer is empty" }
                // Same rule as Dart QuestionCard: a schedule authorization takes an explicit choice only.
                if (request.raw.optString("purpose") == "schedule-authorization" &&
                    question.id.startsWith("dsh-go-schedule-authorization-")
                ) {
                    require(answer.custom == null) { "Schedule authorization does not accept custom text" }
                }
                return QuestionAnswer(answer.id, selected, answer.custom)
            }
        }
    }

    /** Settles a question request as rejected. */
    data class RejectQuestion(
        val name: String = "UserQuestionError",
        val message: String = "declined",
        val code: String? = null,
    ) : HostOutcome() {
        init {
            require(name.isNotBlank()) { "Error name is blank" }
            require(message.isNotBlank()) { "Error message is blank" }
            require(code == null || code.isNotBlank()) { "Error code is blank" }
        }

        override val forApproval: Boolean get() = false

        override fun toJson() = buildJsonObject {
            put("kind", "rejected")
            putJsonObject("error") {
                put("name", name)
                put("message", message)
                code?.let { put("code", it) }
            }
        }

        companion object {
            /** The person declined, as sent by Dart `ChatController.rejectQuestion`. */
            fun declined() = RejectQuestion(
                message = "The user declined to answer this question.",
                code = "ASK_CANCELLED",
            )

            /** A claimed timed wait expired locally. */
            fun timedOut() = RejectQuestion(
                message = "ask_user_question timed out before the user answered",
                code = "ASK_TIMED_OUT",
            )
        }
    }

    protected fun result(value: JsonElement): JsonObject = buildJsonObject {
        put("kind", "result")
        put("value", value)
    }
}

/**
 * The person's "allow everything in this conversation" choice. Create it only from that
 * explicit action and drop it when the person turns it off or the host or its identity changes.
 * [hostKey] must change whenever the Dart controller would reset auto mode.
 */
data class AutoAllowGrant(val hostKey: String, val sessionId: String)

/**
 * The pure part of Dart `ChatController._autoAllow`: [HostOutcome.AllowOnce] only for an
 * approval of exactly the granted host and session that has not been answered, else null.
 * The caller must pass a still-pending request and must claim its eventId before sending.
 */
fun autoAllowOutcome(
    grant: AutoAllowGrant?,
    hostKey: String,
    request: ApprovalRequest,
    answeredEventIds: Set<String> = emptySet(),
): HostOutcome? {
    if (grant == null || hostKey.isBlank() || grant.hostKey != hostKey) return null
    if (grant.sessionId.isBlank() || grant.sessionId != request.sessionId) return null
    if (request.eventId.isBlank() || request.eventId in answeredEventIds) return null
    return HostOutcome.AllowOnce
}

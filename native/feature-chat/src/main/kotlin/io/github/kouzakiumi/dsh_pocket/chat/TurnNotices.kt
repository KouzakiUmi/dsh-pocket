package io.github.kouzakiumi.dsh_pocket.chat

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.*

private val retryCount = Regex("""\((\d+)(?:/(\d+))?\)""")
private val forbidden = Regex("""\b403\b|permission[_ ](denied|error)""", RegexOption.IGNORE_CASE)
private val unavailable = Regex("""HTTP_5\d\d""")

/** Keep the original message for replay and echo matching. Structured DSH failures use their own codes. */
val NoticeChatItem.needsAgentAuthentication: Boolean
    get() = kind == "error" && failure == null && isAgentAuthenticationFailure(text)

internal fun NoticeChatItem.summary(s: L10n): String = when (kind) {
    "error" -> when (val code = failure?.code.orEmpty()) {
        "" -> if (needsAgentAuthentication) s.agentAuthenticationFailure else s.chatErrTurn
        "MISSING_CREDENTIAL" -> if (failure?.message?.startsWith("llm-pi-ai") == true)
            s.chatProviderKeyMissing else s.chatDeepSeekKeyMissing
        "AUTH" -> if (forbidden.containsMatchIn(failure?.message.orEmpty())) s.chatErrForbidden else s.chatErrApiKey
        "INVALID_CREDENTIAL" -> s.chatErrApiKey
        "QUOTA" -> s.chatErrBalance
        "ACCOUNT_QUOTA" -> s.chatErrAccountQuota
        "SIWC_SIGN_IN_REQUIRED" -> s.chatSubscriptionExpired("OpenAI")
        "subscription_sharing_usage_limit_exceeded", "RATE_LIMIT" -> s.chatErrRateLimit
        "CONTEXT_WINDOW_EXCEEDED" -> s.chatErrContextLength
        "SERVER" -> s.chatErrModelUnavailable
        "TIMEOUT" -> s.chatErrModelTimeout
        "TRANSPORT" -> s.chatErrModelConnection
        "EMPTY_RESPONSE" -> s.chatErrModelEmpty
        "CLIENT_UPGRADE_REQUIRED" -> s.chatErrEngineOutdated
        "MODEL_UNSUPPORTED" -> s.chatErrModelUnsupported
        "UNSUPPORTED_REASONING_EFFORT" -> s.chatErrReasoningEffortUnsupported
        else -> if (unavailable.matches(code)) s.chatErrModelUnavailable else s.chatErrTurn
    }
    "aborted" -> s.commonStopped
    "max-tokens" -> s.chatOutputLimitReached
    "blocked" -> s.chatTurnBlocked
    "subagent-settled" -> text.ifEmpty { s.alpha4ChildReceipt }
    "session-auto-resume" -> s.recoveryTurnContinued
    "interrupted" -> s.chatTurnEngineRestarted
    "retry" -> {
        val match = retryCount.find(text)
        val count = match?.groupValues?.get(1)?.toLongOrNull()
        val limit = match?.groupValues?.get(2)?.toLongOrNull()
        when {
            count == null -> s.chatRequestRetrying
            limit == null -> s.chatRequestRetryAttempt(count)
            else -> s.chatRequestRetryLimit(count, limit)
        }
    }
    else -> text
}

internal val NoticeChatItem.glyph: Int get() = when (kind) {
    "error" -> if (failure?.code == "MISSING_CREDENTIAL") 0xe088 else 0xe060
    "aborted" -> 0xe019
    "max-tokens" -> 0xe06d
    "blocked" -> 0xe067
    "subagent-settled" -> 0xe0c9
    "interrupted", "session-auto-resume" -> 0xe039
    "retry" -> 0xe024
    else -> 0xe062
}

class TurnAction(val label: String, val enabled: Boolean, val invoke: () -> Unit)

enum class TurnRecovery { Settings, Model, Update, Rerun, RepeatText, Continue }

data class RecoverableTurn(val notice: NoticeChatItem, val action: TurnRecovery, val prompt: String? = null)

/** Same boundary as chat_list.dart. Never replay an attachment or a turn that already did work. */
fun recoverableTurn(items: List<ChatItem>, running: Boolean, pending: Boolean, continuation: Int?,
                    startSeq: Int?, local: Boolean): RecoverableTurn? {
    if (running) return null
    val at = items.indexOfLast { it !is NoticeChatItem || it.kind !in setOf("retry", "subagent-settled") }
    val end = items.getOrNull(at) as? NoticeChatItem ?: return null
    val code = end.failure?.code.orEmpty()
    if (end.kind == "error") {
        when (code) {
            "MISSING_CREDENTIAL" -> return RecoverableTurn(end, TurnRecovery.Settings)
            "CLIENT_UPGRADE_REQUIRED" -> return RecoverableTurn(end, if (local) TurnRecovery.Update else TurnRecovery.Model)
            "MODEL_UNSUPPORTED", "UNSUPPORTED_REASONING_EFFORT", "CONTEXT_WINDOW_EXCEEDED" ->
                return RecoverableTurn(end, TurnRecovery.Model)
            "AUTH", "INVALID_CREDENTIAL", "QUOTA" -> return null
        }
        if (code.startsWith("ACCOUNT_")) return null
    } else if (end.kind != "interrupted" && end.kind != "max-tokens") return null
    if (pending) return null
    if (continuation == end.seq) return RecoverableTurn(end, TurnRecovery.Rerun)
    if (startSeq == null || startSeq >= end.seq) return null
    var worked = false
    for (i in at - 1 downTo 0) {
        when (val item = items[i]) {
            is NoticeChatItem -> if (item.kind != "retry" && item.kind != "subagent-settled") return null
            is ToolChatItem -> worked = true
            is AssistantChatItem -> if (item.text.isNotBlank()) worked = true
            is UserChatItem -> {
                if (item.seq < startSeq || item.sourceKind != "user" || item.requestId?.startsWith("peer-") == true ||
                    parsePeerDelivery(item.requestId, item.text) != null) return null
                return if (end.kind == "error" && !worked && item.images.isEmpty() &&
                    item.files.isEmpty() && item.text.isNotBlank())
                    RecoverableTurn(end, TurnRecovery.RepeatText, item.text)
                else RecoverableTurn(end, TurnRecovery.Continue)
            }
        }
    }
    return null
}

fun ChatTurnLayout.recovery(pending: Boolean, continuation: Int?, local: Boolean): RecoverableTurn? {
    val last = turns.lastOrNull()
    val action = recoverableTurn(items, running, pending, continuation, last?.startSeq, local) ?: return null
    if (action.action in setOf(TurnRecovery.RepeatText, TurnRecovery.Continue) &&
        last?.endSeq != action.notice.seq) return null
    return action
}

package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.runtime.mutableStateMapOf
import io.github.kouzakiumi.dsh_pocket.chat.RecoverableTurn
import io.github.kouzakiumi.dsh_pocket.chat.TurnRecovery
import io.github.kouzakiumi.dsh_pocket.chat.sessionTurns
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshProtocolException
import io.github.kouzakiumi.dsh_pocket.nativeclient.*
import java.util.UUID
import kotlinx.coroutines.CancellationException

internal typealias ComposerReplyPrompts = ComposerPromptLedger<Int>
internal enum class ComposerReceipt { Sending, Accepted, Unknown }

/** One host may run the same failed turn again, replacing its end or reusing its turn number. */
internal data class RecoveryTarget(
    val seq: Int, val kind: String, val turn: Int?, val start: Long?, val end: Long?,
)

internal fun RecoverableTurn.target(frame: NativeChatFrame): RecoveryTarget {
    val trace = sessionTurns(frame.artifactLog).lastOrNull()?.takeIf { it.endSeq == notice.seq }
    return RecoveryTarget(notice.seq, notice.kind, trace?.turn, trace?.start, trace?.end)
}

/** One explicit prompt per settled reply or failed ending. The login owns each ledger.
 * Never retain an answer, a form value or the ordinary draft. */
internal class ComposerPromptLedger<T : Any> {
    private data class Receipt<T>(val key: T, val request: String, val recovery: TurnRecovery?,
                                  val state: ComposerReceipt = ComposerReceipt.Sending)
    private val sent = mutableStateMapOf<String, Receipt<T>>()

    fun locked(session: String, key: T?) = key != null && sent[session]?.key == key

    fun state(session: String, key: T, recovery: TurnRecovery): ComposerReceipt? {
        val previous = sent[session]?.takeIf { it.key == key } ?: return null
        // A late directory refresh can change a text resend to an empty continuation.
        // Never replay one request ID with different semantics after a lost response.
        return if (previous.recovery == recovery) previous.state else ComposerReceipt.Accepted
    }

    fun advanced(session: String) { sent.remove(session) }

    suspend fun submit(session: String, key: T, recovery: TurnRecovery? = null, deliver: suspend (String) -> Unit): Boolean {
        val old = sent[session]?.takeIf { it.key == key }
        if (old != null && (recovery == null || old.recovery != recovery || old.state != ComposerReceipt.Unknown)) return false
        val receipt = Receipt(key, old?.request ?: UUID.randomUUID().toString(), recovery)
        sent[session] = receipt
        try {
            deliver(receipt.request)
        } catch (failure: Exception) {
            // A lost response, including cancellation while retiring the reader, is not a rejection.
            if (sent[session] === receipt) {
                if (old != null || failure is CancellationException || failure is DshProtocolException ||
                    uncertainDelivery(failure, false)) {
                    sent[session] = receipt.copy(state = ComposerReceipt.Unknown)
                } else sent.remove(session)
            }
            throw failure
        }
        if (sent[session] === receipt) sent[session] = receipt.copy(state = ComposerReceipt.Accepted)
        return true
    }

    /** Clear an uncertainty notice only with a matching durable request id. The same reply
     * remains locked if an older page is briefly shown again after reconnecting. */
    fun observed(session: String, items: List<ChatItem>, inbox: List<QueuedPrompt>): Boolean {
        val receipt = sent[session]?.takeIf { it.state == ComposerReceipt.Unknown } ?: return false
        if (items.none { it is UserChatItem && it.requestId == receipt.request } &&
            inbox.none { it.requestId == receipt.request }) return false
        sent[session] = receipt.copy(state = ComposerReceipt.Accepted)
        return true
    }
}

package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.runtime.mutableStateMapOf
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshProtocolException
import io.github.kouzakiumi.dsh_pocket.nativeclient.*
import java.util.UUID
import kotlinx.coroutines.CancellationException

/** One explicit prompt per settled reply. The login owns this ledger, not an individual
 * editor or registration. Never retain an answer, a form value or the ordinary draft. */
internal class ComposerReplyPrompts {
    private class Receipt(val seq: Int, val request: String, var unknown: Boolean = false)
    private val sent = mutableStateMapOf<String, Receipt>()

    fun locked(session: String, seq: Int?) = seq != null && sent[session]?.seq == seq

    suspend fun submit(session: String, seq: Int, deliver: suspend (String) -> Unit): Boolean {
        if (locked(session, seq)) return false
        val receipt = Receipt(seq, UUID.randomUUID().toString())
        sent[session] = receipt
        try {
            deliver(receipt.request)
        } catch (failure: Exception) {
            // A lost response, including cancellation while retiring the reader, is not a rejection.
            if (failure is CancellationException || failure is DshProtocolException || uncertainDelivery(failure, false)) {
                receipt.unknown = true
            } else if (sent[session] === receipt) sent.remove(session)
            throw failure
        }
        return true
    }

    /** Clear an uncertainty notice only with a matching durable request id. The same reply
     * remains locked if an older page is briefly shown again after reconnecting. */
    fun observed(session: String, items: List<ChatItem>, inbox: List<QueuedPrompt>): Boolean {
        val receipt = sent[session]?.takeIf { it.unknown } ?: return false
        if (items.none { it is UserChatItem && it.requestId == receipt.request } &&
            inbox.none { it.requestId == receipt.request }) return false
        receipt.unknown = false
        return true
    }
}

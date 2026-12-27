package io.github.kouzakiumi.dsh_pocket.agent

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import io.github.kouzakiumi.dsh_pocket.chat.ChatImageInput
import io.github.kouzakiumi.dsh_pocket.core.protocol.PromptMode
import java.util.UUID

/** Main-thread state for exactly one authenticated Host. The shell persists ordinary text using
 * its existing profile. Images, request identities, and permission to send never go to disk. */
class ChildDrafts(
    private val read: (String) -> String? = { null },
    private val write: (String, String) -> Unit = { _, _ -> },
) : AutoCloseable {
    private val entries = mutableMapOf<Pair<String, String>, ChildDraft>()
    private var closed = false

    internal fun entry(parent: String, child: String): ChildDraft {
        require(parent.isNotBlank() && child.isNotBlank() && child != parent)
        check(!closed)
        return entries.getOrPut(parent to child) {
            // Length-prefix even opaque IDs. A changed parent is a different address.
            val key = "dsh-child/" + parent.length + ":" + parent + child
            ChildDraft(read(key).orEmpty()) { text -> if (!closed) write(key, text) }
        }
    }

    override fun close() {
        if (closed) return
        entries.values.forEach { entry ->
            entry.save()
            entry.viewModelStore.clear()
        }
        closed = true
        entries.clear()
    }
}

internal class ChildDraft(initial: String, private val persist: (String) -> Unit) : ViewModelStoreOwner {
    override val viewModelStore = ViewModelStore()
    val id = UUID.randomUUID().toString()
    val field = TextFieldState(initial)
    private var saved = initial
    var pending by mutableStateOf<ChildInput?>(null)
        private set
    var lastReceived: String? = null
        private set
    private var sentImages = emptyList<String>()

    fun save() {
        // Never restore an ambiguous delivery as an ordinary, unsent draft after a new login.
        val text = field.text.toString().takeUnless { it == pending?.text }.orEmpty()
        if (text != saved) {
            saved = text
            persist(text)
        }
    }

    fun prepare(mode: PromptMode, tray: ChatImageInput): ChildInput {
        val text = field.text.toString()
        return pending?.takeIf { it.text == text && it.images == tray.images }
            ?: ChildInput(text, tray.images, mode)
    }

    /** Record only after the authority check and immediately before dispatch. Cancellation of a
     * visit may retire the UI while the Host is already accepting this request. */
    fun dispatch(input: ChildInput, ids: List<String>) {
        sentImages = ids
        pending = input
        save()
    }

    fun rejected(input: ChildInput) {
        if (pending !== input) return
        pending = null
        sentImages = emptyList()
        save()
    }

    fun acknowledge(requestId: String, images: ChatImageInput) {
        val attempt = pending?.takeIf { it.requestId == requestId } ?: return
        lastReceived = requestId
        if (field.text.toString() == attempt.text) field.clearText()
        sentImages.forEach(images::remove)
        rejected(attempt)
    }
}

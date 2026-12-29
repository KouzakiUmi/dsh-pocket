package io.github.kouzakiumi.dsh_pocket.agent

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.mutableStateOf
import io.github.kouzakiumi.dsh_pocket.chat.ChatDraftMedia

/** The login owns the store. Length prefixes keep opaque backend/session keys unambiguous. */
internal fun agentDraftKey(backend: String, key: String?, sessionId: String?): String {
    val conversation = key ?: sessionId?.let { "$backend/$it" }
    return "dsh-agent/${backend.length}:$backend/" + (conversation?.let { "session/$it" } ?: "new")
}

internal val AgentChat.storageKey get() = agentDraftKey(backendId, key, sessionId)

internal class AgentEditor(chat: AgentChat, saved: String?, passage: String?) {
    val visit = chat.draftKey
    var key = chat.draftOrigin
    val field = TextFieldState(listOfNotNull(saved?.takeIf { it.isNotEmpty() },
        chat.initialDraft.takeIf { it.isNotEmpty() }).joinToString("\n\n"))
    val quote = mutableStateOf(passage)
    var submitted: String? = null
    var submittedQuote: String? = null
    var submittedImages: List<String> = emptyList()
    var accepted = chat.acceptedCount
}

/** Share text persistence with main chat. Keep quoted passages, pictures and pending receipts in
 * this login only. No draft owns a grant or initiates a send. */
class AgentDrafts(
    private val read: (String) -> String? = { null },
    private val write: (String, String) -> Unit = { _, _ -> },
) : AutoCloseable {
    internal val media = ChatDraftMedia()
    internal val outbox = AgentOutbox()
    private val quotes = linkedMapOf<String, String>()
    private var active: AgentEditor? = null
    private var closed = false

    internal fun editor(chat: AgentChat): AgentEditor {
        if (closed) return AgentEditor(chat, null, null)
        active?.let {
            if (it.visit == chat.draftKey) return it
            save(it)
        }
        val key = chat.draftOrigin
        return AgentEditor(chat, read(key), quotes.remove(key)).also { active = it }
    }

    internal fun move(editor: AgentEditor, destination: String) {
        if (closed || active !== editor || editor.key == destination) return
        // A new conversation acquired its key, or a resumed conversation was re-keyed.
        write(editor.key, "")
        quotes.remove(editor.key)
        media.move(editor.key, destination)
        outbox.moved(editor.key, destination)
        editor.key = destination
        save(editor)
    }

    internal fun save(editor: AgentEditor) {
        if (closed || active !== editor) return
        quotes.remove(editor.key)
        editor.quote.value?.let { quotes[editor.key] = it }
        while (quotes.size > 30) quotes.remove(quotes.keys.first())
        write(editor.key, editor.field.text.toString())
    }

    override fun close() {
        active?.let(::save)
        closed = true
        active = null
        media.close()
        outbox.clear()
        quotes.clear()
    }
}

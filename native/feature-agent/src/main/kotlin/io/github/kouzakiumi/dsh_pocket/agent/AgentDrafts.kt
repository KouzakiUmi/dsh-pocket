package io.github.kouzakiumi.dsh_pocket.agent

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.mutableStateOf
import io.github.kouzakiumi.dsh_pocket.chat.ChatDraftMedia

/** The login owns the store. Length prefixes keep opaque backend/session keys unambiguous. */
internal fun agentDraftKey(backend: String, key: String?, sessionId: String?): String {
    val conversation = key ?: sessionId?.let { "$backend/$it" }
    return "dsh-agent/${backend.length}:$backend/" + (conversation?.let { "session/$it" } ?: "new")
}

/** Only a Host-confirmed catalog may restore persistent text. An old Host can
 * still share a draft across views of this login's verified, in-memory directory. */
private const val MEMORY_DRAFT = "dsh-agent-memory/"
internal val AgentChat.draftAccount get() = catalogScope?.let { "catalog/$it" } ?: legacyDraftScope?.let { "local/$it" }

internal fun AgentChat.draftAddress(original: String): String {
    val account = draftAccount ?: return original // standalone, unshared editor
    val directory = if (original == agentDraftKey(backendId, null, null)) originDirectory else cwd
    val folder = directory.trimEnd('/', '\\').ifEmpty { directory.take(1) }
    val key = "${account.length}:$account${folder.length}:$folder$original"
    val prefix = if (catalogScope == null) MEMORY_DRAFT else "dsh-agent-v2/"
    // ChatViewPrefs rejects keys over 512 characters. A long remote path or an
    // opaque id must not cause silent data loss, nor be truncated to another id.
    if (prefix.length + key.length <= 512 && key.none { it.isISOControl() }) return prefix + key
    val bytes = java.security.MessageDigest.getInstance("SHA-256").digest(key.toByteArray())
    return prefix + "long/" + bytes.joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
}

internal val AgentChat.storageKey get() = draftAddress(agentDraftKey(backendId, key, sessionId))

internal class AgentEditor(chat: AgentChat, saved: String?, passage: String?) {
    val visit = chat.draftKey
    val account = chat.draftAccount
    var key = chat.draftAddress(chat.draftOrigin)
    val field = TextFieldState(listOfNotNull(saved?.takeIf { it.isNotEmpty() },
        chat.initialDraft.takeIf { it.isNotEmpty() }).joinToString("\n\n"))
    val quote = mutableStateOf(passage)
    val holdFull = mutableStateOf(false)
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
    private val transient = linkedMapOf<String, String>()

    private fun takeText(key: String): String? = if (key.startsWith(MEMORY_DRAFT)) transient.remove(key) else read(key)?.takeIf { it.isNotEmpty() }
    private fun storeText(key: String, text: String) {
        if (!key.startsWith(MEMORY_DRAFT)) return write(key, text)
        transient.remove(key)
        if (text.isNotEmpty()) transient[key] = text
        while (transient.size > 30) transient.remove(transient.keys.first())
    }
    private var active: AgentEditor? = null
    private var closed = false

    internal fun editor(chat: AgentChat): AgentEditor {
        if (closed) return AgentEditor(chat, null, null)
        active?.let {
            if (it.visit == chat.draftKey && it.account == chat.draftAccount) return it
            save(it)
        }
        val origin = chat.draftAddress(chat.draftOrigin)
        val destination = chat.storageKey
        val saved = if (origin != destination) takeText(destination) else null
        // A fast create can finish before the editor's first frame. Prefer the
        // actual destination when it already had text, without consuming the source.
        val key = if (saved != null || quotes.containsKey(destination) || media.hasDraft(destination)) destination else origin
        return AgentEditor(chat, saved ?: takeText(key), quotes.remove(key)).also {
            it.key = key
            active = it
        }
    }

    internal fun move(editor: AgentEditor, destination: String) {
        if (closed || active !== editor || editor.key == destination) return
        // A new conversation acquired its key, or a resumed conversation was re-keyed.
        val previous = takeText(destination)
        val passage = quotes.remove(destination)
        val attachments = media.takeForHolding(destination)
        if (previous != null || passage != null || attachments != null) {
            // The active editor may already contain a photo being picked. Never mix
            // the two prompts, even if they have identical text or the field is empty.
            outbox.recover(destination, AgentInput(previous.orEmpty(), passage, attachments))
        }
        storeText(editor.key, "")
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
        storeText(editor.key, editor.field.text.toString())
    }

    override fun close() {
        active?.let(::save)
        closed = true
        active = null
        media.close()
        outbox.clear()
        quotes.clear()
        transient.clear()
    }
}

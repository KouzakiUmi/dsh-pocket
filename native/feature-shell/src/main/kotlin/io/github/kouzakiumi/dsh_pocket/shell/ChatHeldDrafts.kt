package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.kouzakiumi.dsh_pocket.chat.ChatDraftSubmission
import io.github.kouzakiumi.dsh_pocket.chat.ChatImageInput
import io.github.kouzakiumi.dsh_pocket.chat.QueuedChatAttachments
import io.github.kouzakiumi.dsh_pocket.chat.restoreChatDraft
import io.github.kouzakiumi.dsh_pocket.chat.withoutAppNotes
import io.github.kouzakiumi.dsh_pocket.nativeclient.ChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.QueuedPrompt
import io.github.kouzakiumi.dsh_pocket.nativeclient.UserChatItem
import io.github.kouzakiumi.dsh_pocket.settings.MediaGeneration

/** A snapshot, never a scheduled send. Only the original prompt can reuse its dispatch id. */
internal class HeldPrompt(
    val draft: ChatDraftSubmission,
    val payload: QueuedChatAttachments?,
    val generation: MediaGeneration? = null,
    val imported: Boolean = false,
    val attempt: Attempt? = null,
    withdrawing: QueuedPrompt? = null,
) {
    init { require(draft.attachments == payload?.attachments.orEmpty()) }

    var withdrawing by mutableStateOf(withdrawing)
        private set
    val uncertain get() = attempt != null || withdrawing != null
    val preview by lazy(LazyThreadSafetyMode.NONE) {
        (draft.attachments.map { it.name } + listOfNotNull(draft.quote, draft.text))
            .filter { it.isNotBlank() }.joinToString(" · ")
    }

    fun matches(submission: ChatDraftSubmission, mode: MediaGeneration?) =
        draft == submission && generation?.header == mode?.header

    fun observed(items: List<ChatItem>, inbox: List<QueuedPrompt>): Boolean {
        if (attempt?.observed(items, inbox) == true) return true
        val source = withdrawing ?: return false
        // Disappearance is ambiguous: a running turn may just have consumed this item.
        return items.any { it is UserChatItem && it.sourceKind == "user" && (
            source.requestId?.takeIf(String::isNotBlank)?.let { id -> id == it.requestId }
                ?: (source.id.isNotBlank() && source.id == it.messageId)
        ) }
    }

    fun removed() { withdrawing = null }
}

/** One authenticated login. Never evict a pending receipt or serialize attachments into preferences. */
internal class ChatDraftShelf {
    private val rows = mutableStateMapOf<String, List<HeldPrompt>>()
    private val moved = mutableStateMapOf<String, List<QueueDelivery>>()
    operator fun get(session: String) = rows[session].orEmpty()
    fun recovery(session: String) = moved[session].orEmpty()
    fun recover(session: String, value: List<QueueDelivery>) {
        if (value.isEmpty()) moved.remove(session) else moved[session] = value
    }

    fun hasRoom(payload: QueuedChatAttachments?): Boolean {
        val heldBytes = rows.values.sumOf { prompts -> prompts.sumOf { it.payload?.byteCount?.toLong() ?: 0L } }
        val movedBytes = moved.values.sumOf { prompts -> prompts.sumOf { it.payload?.byteCount?.toLong() ?: 0L } }
        return rows.values.sumOf { it.size } + moved.values.sumOf { it.size } < 30 &&
            heldBytes + movedBytes + (payload?.byteCount ?: 0) <= 32L * 1024 * 1024
    }

    fun add(session: String, row: HeldPrompt): Boolean {
        val existing = get(session)
        if (row in existing) return true
        if (!hasRoom(row.payload)) return false
        rows[session] = existing + row
        return true
    }

    fun removed(session: String, row: HeldPrompt) {
        val source = row.withdrawing ?: return
        // A retry after a lost remove reply can still see the same inbox entry.
        // Its confirmation settles only that original, not any other held text.
        val duplicates = get(session).filter { candidate ->
            val other = candidate.withdrawing
            candidate !== row && other != null && other.id == source.id && other.requestId == source.requestId &&
                candidate.draft == row.draft
        }
        for (duplicate in duplicates) remove(session, duplicate)
        row.removed()
    }

    fun remove(session: String, row: HeldPrompt) {
        val left = get(session) - row
        if (left.isEmpty()) rows.remove(session) else rows[session] = left
    }

    fun forget(session: String) {
        rows.remove(session)
        moved.remove(session)
    }
}

internal val Conversation.heldPrompts get() = shelf[id]

internal fun Conversation.pendingPrompt(draft: ChatDraftSubmission, mode: MediaGeneration?) =
    heldPrompts.firstOrNull { it.attempt != null && it.matches(draft, mode) }

/** Once the editor diverges, keep observing the old request independently of this draft. */
internal fun Conversation.detachPending() {
    val active = retry ?: return
    if (heldPrompts.any { it.attempt === active }) retry = null
}

/** Reserve the original before any prompt RPC. A retired registration can lose the response, too. */
internal fun Conversation.trackPrompt(
    draft: ChatDraftSubmission, payload: QueuedChatAttachments?, mode: MediaGeneration?, attempt: Attempt,
): Boolean = heldPrompts.any { it.attempt === attempt } || shelf.add(id,
    HeldPrompt(draft, payload, mode, draft.text == importedText, attempt))

internal fun Conversation.settlePrompt(attempt: Attempt) {
    heldPrompts.firstOrNull { it.attempt === attempt }?.let { shelf.remove(id, it) }
}

/** Resolve old and active sends independently. A late echo is never an instruction to
 * clear an edited draft, even if text matches but the quote or attachments changed. */
internal fun Conversation.resolveHeld(
    items: List<ChatItem>, inbox: List<QueuedPrompt>, tray: ChatImageInput, editorText: String = draft,
): Boolean {
    val proven = heldPrompts.filter { it.observed(items, inbox) }
    for (row in proven) {
        if (row.payload != null && row.attempt != null && inbox.any { it.requestId == row.attempt.requestId }) {
            tray.retainQueued(row.attempt.requestId, row.payload)
        }
        shelf.remove(id, row)
    }
    val active = retry?.takeIf { it.observed(items, inbox) } ?: return proven.isNotEmpty()
    val original = proven.firstOrNull { it.attempt === active }
    retry = null
    if (!tray.busy && editorText == draft && draft == active.submittedText && restoredQuote == active.submittedQuote &&
        tray.attachments.map { it.id } == active.attachments &&
        (original == null || original.generation?.header == generation?.header)) {
        active.attachments.forEach(tray::remove)
        restoredQuote = null
        generation = null
        accept(draft, prompt = true)
        draftVersion++
    }
    saveDraft()
    return true
}

internal fun Conversation.holdDraft(tray: ChatImageInput): Boolean {
    if (busy || stopping || tray.busy) return false
    val submission = ChatDraftSubmission(draft, restoredQuote, tray.attachments)
    if (draft.isBlank() && restoredQuote == null && submission.attachments.isEmpty()) return false
    if (pendingPrompt(submission, generation) == null) {
        val row = HeldPrompt(submission, tray.completedDraft(), generation, draft == importedText)
        if (!shelf.add(id, row)) return false
    }
    retry = null
    draft = ""
    restoredQuote = null
    importedText = null
    generation = null
    tray.clear()
    draftVersion++
    saveDraft()
    return true
}

internal fun Conversation.restoreHeld(row: HeldPrompt, tray: ChatImageInput): Boolean {
    if (row !in heldPrompts || generation != null || !canReturnPrompt(
            draft, restoredQuote, !tray.busy && tray.attachments.isEmpty(), retry?.submittedText != null
        )) return false
    if (row.payload != null && !tray.restoreQueued(row.payload)) return false
    draft = row.draft.text
    restoredQuote = row.draft.quote
    importedText = draft.takeIf { row.imported || row.attempt != null && it.trimStart().startsWith("/") }
    generation = row.generation
    retry = row.attempt
    // Reading an unresolved send into the editor cannot settle it.
    if (row.attempt == null) shelf.remove(id, row)
    draftVersion++
    saveDraft()
    return true
}

internal fun QueuedPrompt.withdrawalDraft(originals: QueuedChatAttachments?): HeldPrompt? {
    val parsed = restoreChatDraft(withoutAppNotes(text))
    if (parsed.text.isEmpty() && parsed.quote == null && originals == null) return null
    return HeldPrompt(parsed.copy(attachments = originals?.attachments.orEmpty()), originals,
        imported = parsed.text.trimStart().startsWith("/"), withdrawing = this)
}

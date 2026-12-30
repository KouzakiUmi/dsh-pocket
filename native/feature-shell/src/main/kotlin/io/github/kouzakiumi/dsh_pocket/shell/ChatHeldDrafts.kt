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
import io.github.kouzakiumi.dsh_pocket.nativeclient.TextPart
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
    val guideNote: String? = null,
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

    // Empty, stale and reconnecting frames cannot prove a removal. Only removed()
    // releases this lock, after the Host has positively acknowledged the queue RPC.
    fun restorable(items: List<ChatItem>, inbox: List<QueuedPrompt>) =
        withdrawing == null && !observed(items, inbox)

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

/**
 * A relay workspace upload becomes an ordinary text part with app-generated paths.
 * Keep its exact wire representation separately from the user's original. No path parsing,
 * payload bytes, thumbnails, URI grants or upload receipts belong in this index.
 */
internal class WorkspacePrompt(
    val draft: ChatDraftSubmission,
    val generation: MediaGeneration?,
    val prompt: String,
    private val ids: List<String>,
    private val rendered: String,
    private val wireParts: Int,
) {
    fun matches(item: QueuedPrompt) = item.message.source.isHuman && item.text == rendered &&
        item.message.parts.count { it !is TextPart } == wireParts

    fun attachments(id: String, images: ChatImageInput?) = images?.queuedAttachments(id, ids.size)
        ?.takeIf { payload -> payload.attachments.map { it.id } == ids }
}

/** One authenticated login. Never evict a pending receipt or serialize attachments into preferences. */
internal class ChatDraftShelf {
    // null is the unallocated composer for this login. No Host session ID (even "new")
    // can see or forget those entries. All composers still share the same memory limit.
    private val rows = mutableStateMapOf<String?, List<HeldPrompt>>()
    private val moved = mutableStateMapOf<String, List<QueueDelivery>>()
    private val uploads = linkedMapOf<Pair<String, String>, WorkspacePrompt>()

    fun rememberUpload(
        session: String, attempt: Attempt, submission: ChatDraftSubmission, generation: MediaGeneration?,
        rendered: String, wireParts: Int,
    ) {
        val key = session to attempt.requestId
        uploads[key] = WorkspacePrompt(submission.copy(attachments = emptyList()), generation, attempt.text,
            attempt.attachments, rendered, wireParts)
        while (uploads.size > 30) uploads.remove(uploads.keys.first())
    }

    fun upload(session: String, item: QueuedPrompt): WorkspacePrompt? {
        val id = item.requestId?.takeIf(String::isNotBlank) ?: return null
        return uploads[session to id]?.takeIf { it.matches(item) }
    }

    fun discardUpload(session: String, requestId: String) { uploads.remove(session to requestId) }

    fun deliveredUploads(session: String, items: List<ChatItem>, inbox: List<QueuedPrompt>) {
        if (uploads.isEmpty()) return
        val pending = inbox.mapNotNullTo(mutableSetOf()) { it.requestId }
        for (item in items) {
            if (item !is UserChatItem || item.sourceKind != "user") continue
            val id = item.requestId ?: continue
            if (id !in pending) discardUpload(session, id)
        }
    }

    operator fun get(session: String?) = rows[session].orEmpty()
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

    fun add(session: String?, row: HeldPrompt): Boolean {
        if (session == null && (row.uncertain || row.draft.quote != null)) return false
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

    fun remove(session: String?, row: HeldPrompt) {
        val left = get(session) - row
        if (left.isEmpty()) rows.remove(session) else rows[session] = left
    }

    fun forget(session: String) {
        rows.remove(session)
        moved.remove(session)
        uploads.keys.removeAll { it.first == session }
    }
}

internal val Conversation.heldPrompts get() = shelf[id]

// Reserve the original input before dispatch, but only surface it if the receipt remains unknown.
// Other unresolved sends and manually saved drafts must stay reachable throughout the write.
internal val Conversation.visibleHeldPrompts get() = when {
    sendingPrompt != null -> heldPrompts.filterNot { it.attempt === sendingPrompt }
    withdrawingPrompt != null -> heldPrompts.filterNot { it === withdrawingPrompt }
    else -> heldPrompts
}

// Follow can confirm our exact request before the POST returns. Keep the write locked, but
// retire its editor snapshot as soon as the bubble is on screen, even after a later HTTP error.
internal fun Conversation.acceptSendingEcho(tray: ChatImageInput?, editorText: String): Boolean {
    val attempt = sendingPrompt ?: return false
    val frame = session.state.value
    if (!attempt.observed(frame.items, frame.inbox)) return false
    sendingPrompt = null
    acceptReceipt(attempt, tray, editorText, fromFollow = true)
    return true
}

internal fun Conversation.pendingPrompt(draft: ChatDraftSubmission, mode: MediaGeneration?) =
    heldPrompts.firstOrNull { it.attempt != null && it.attempt === retry && it.matches(draft, mode) }

/** Once the editor diverges, keep observing the old request independently of this draft. */
internal fun Conversation.detachPending() {
    editorRevision++
    retry = null
}

/** Reserve the original before any prompt RPC. A retired registration can lose the response, too. */
internal fun Conversation.trackPrompt(
    draft: ChatDraftSubmission, payload: QueuedChatAttachments?, mode: MediaGeneration?, attempt: Attempt,
): Boolean = heldPrompts.any { it.attempt === attempt } || shelf.add(id,
    HeldPrompt(draft, payload, mode, draft.text == importedText, attempt))

internal fun Conversation.settlePrompt(attempt: Attempt) {
    heldPrompts.firstOrNull { it.attempt === attempt }?.let { shelf.remove(id, it) }
}

/** Confirming delivery never claims a later edit, even if the user typed the same body again. */
internal fun Conversation.acceptReceipt(
    attempt: Attempt, tray: ChatImageInput?, editorText: String = draft, fromFollow: Boolean = false,
): Boolean {
    val original = heldPrompts.firstOrNull { it.attempt === attempt }
    settlePrompt(attempt)
    if (retry !== attempt) return false
    retry = null
    val same = tray?.busy != true && editorText == draft && draft == attempt.submittedText &&
        restoredQuote == attempt.submittedQuote && tray?.attachments.orEmpty().map { it.id } == attempt.attachments &&
        original?.generation?.header == generation?.header
    if (same) {
        if (tray != null) attempt.attachments.forEach(tray::remove)
        restoredQuote = null
        generation = null
        accept(draft, prompt = true)
        if (fromFollow || attempt.original) draftVersion++
    } else acceptedPrompts.tryEmit(Unit)
    saveDraft()
    return same
}

/** Resolve old and active sends independently. */
internal fun Conversation.resolveHeld(
    items: List<ChatItem>, inbox: List<QueuedPrompt>, tray: ChatImageInput, editorText: String = draft,
): Boolean {
    shelf.deliveredUploads(id, items, inbox)
    val proven = heldPrompts.filter { it.observed(items, inbox) }
    for (row in proven) {
        if (row.payload != null && row.attempt != null && inbox.any { it.requestId == row.attempt.requestId }) {
            tray.retainQueued(row.attempt.requestId, row.payload)
        }
        if (row.attempt == null || row.attempt !== retry) shelf.remove(id, row)
    }
    val active = retry?.takeIf { it.observed(items, inbox) } ?: return proven.isNotEmpty()
    acceptReceipt(active, tray, editorText, fromFollow = true)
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
    val frame = session.state.value
    if (row !in heldPrompts || !row.restorable(frame.items, frame.inbox) || generation != null || !canReturnPrompt(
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

internal fun QueuedPrompt.withdrawalDraft(
    originals: QueuedChatAttachments?, workspace: WorkspacePrompt? = null,
): HeldPrompt? {
    val parsed = workspace?.draft ?: restoreChatDraft(withoutAppNotes(text))
    if (parsed.text.isEmpty() && parsed.quote == null && originals == null) return null
    return HeldPrompt(parsed.copy(attachments = originals?.attachments.orEmpty()), originals, workspace?.generation,
        imported = parsed.text.trimStart().startsWith("/"), withdrawing = this)
}

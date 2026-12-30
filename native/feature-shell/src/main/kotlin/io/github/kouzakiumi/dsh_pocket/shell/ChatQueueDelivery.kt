package io.github.kouzakiumi.dsh_pocket.shell

import io.github.kouzakiumi.dsh_pocket.chat.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

internal fun uncertainDelivery(error: Exception, attached: Boolean) =
    error is DshTransportException || error is DshCarrierLostException ||
        error is DshProtocolException || error is DshClosedException ||
        error is DshHttpException && (error.statusCode == 408 || error.statusCode in 500..599) ||
        attached && error is DshRemoteException && error.code == "RESPONSE_TOO_LARGE"

internal enum class ChatStopResult { Idle, TimedOut, Refused }

/** A lost registration is never a failed stop on which the UI may choose to steer. */
internal suspend fun stopForDelivery(
    current: () -> Boolean, stop: suspend () -> Unit, awaitIdle: suspend () -> Boolean,
): ChatStopResult {
    fun requireLive() { if (!current()) throw RetiredSessionOperation() }
    requireLive()
    try {
        stop()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        requireLive()
        if (failure is DshHttpException && failure.requiresSignIn) throw failure
        return ChatStopResult.Refused
    }
    requireLive()
    val idle = awaitIdle()
    requireLive()
    return if (idle) ChatStopResult.Idle else ChatStopResult.TimedOut
}

internal suspend fun Conversation.stopForDelivery(owner: SessionActions, current: () -> Boolean): ChatStopResult {
    stopping = true
    try {
        return stopForDelivery(current, owner.commands::cancel) {
            withTimeoutOrNull(10_000) {
                session.state.first { it.actions !== owner || !it.running }
            }?.running == false
        }
    } finally {
        stopping = false
    }
}

internal fun QueuedPrompt.inTranscript(items: List<ChatItem>): Boolean {
    val request = requestId?.takeIf(String::isNotBlank) ?: return false
    return message.source.isHuman && items.any { it is UserChatItem && it.sourceKind == "user" && it.requestId == request }
}

/** A host inbox id cannot be reused as a send id. Keep the new id only for an unresolved response. */
internal class QueueDelivery(
    val source: QueuedPrompt,
    val payload: QueuedChatAttachments?,
    val text: String = source.text,
    val attempt: Attempt = Attempt(text, payload?.attachments.orEmpty().map { it.id }),
    val mode: PromptMode = if (source.steering) PromptMode.STEER else PromptMode.QUEUE,
    val workspace: WorkspacePrompt? = null,
) {
    val display get() = workspace?.draft?.let { withQuote(it.quote, it.text) } ?: withoutAppNotes(text)
    val draft get() = workspace?.draft ?: restoreChatDraft(display)
    val preview get() = (payload?.attachments.orEmpty().map { it.name } + display).filter { it.isNotBlank() }.joinToString(" · ")

    fun delivered(items: List<ChatItem>, queue: List<QueuedPrompt>): Boolean =
        attempt.observed(items, queue) || source.inTranscript(items)

    fun retry(edited: String): QueueDelivery? {
        val body = edited.trim()
        if (body.isEmpty() && payload == null) return null
        val same = body == display.trim()
        if (same && attempt.submittedText != null) return this
        val next = when {
            same -> text
            body.isEmpty() -> ""
            else -> leadingNotes.find(text)?.value.orEmpty() + body
        }
        return QueueDelivery(source, payload, next, mode = PromptMode.QUEUE, workspace = workspace.takeIf { same })
    }

    private companion object {
        val leadingNotes = Regex("""^(?:<dsh-note>[\s\S]*?</dsh-note>\n?)+""")
    }
}

internal fun QueuedPrompt.localAttachments(images: ChatImageInput?, workspace: WorkspacePrompt?) =
    requestId?.let { id ->
        if (workspace == null) images?.queuedAttachments(id, message.parts.count { it !is TextPart })
        else workspace.attachments(id, images)
    }

internal fun QueuedPrompt.canReissue(images: ChatImageInput?, workspace: WorkspacePrompt? = null): Boolean {
    if (!message.source.isHuman || id.isBlank() || message.parts.any { it !is TextPart && it !is FilePart && it !is ImagePart }) {
        return false
    }
    val count = message.parts.count { it !is TextPart }
    if (count == 0 && workspace == null) return withoutAppNotes(text).isNotBlank()
    return localAttachments(images, workspace) != null
}

/** Capture the selected item and only the replayable next-turn items behind it. Never take a second interjection. */
internal fun queuePlan(
    queue: List<QueuedPrompt>, selected: QueuedPrompt, images: ChatImageInput?,
    original: (QueuedPrompt) -> WorkspacePrompt? = { null },
): List<QueueDelivery> {
    val at = queue.indexOf(selected)
    if (at < 0 || !selected.canReissue(images, original(selected))) return emptyList()
    return queue.drop(at).mapNotNull { item ->
        val workspace = original(item)
        if (item != selected && item.steering || !item.canReissue(images, workspace)) return@mapNotNull null
        QueueDelivery(item, item.localAttachments(images, workspace), workspace?.prompt ?: item.text, workspace = workspace)
    }
}

/** The cancel RPC acknowledges the request only. The idle event is the barrier before any later removal or resend. */
internal suspend fun moveQueued(
    plan: List<QueueDelivery>,
    takeOut: suspend (QueueDelivery) -> Boolean,
    idle: suspend () -> Boolean,
    deliver: suspend (QueueDelivery) -> Unit,
) {
    val first = plan.firstOrNull() ?: return
    if (!takeOut(first) || !idle()) return
    val moved = mutableListOf(first)
    for (next in plan.drop(1)) if (takeOut(next)) moved += next
    for (item in moved) deliver(item)
}

internal fun QueuedPrompt.canSendQueued(
    resume: Boolean?, images: ChatImageInput?, workspace: WorkspacePrompt? = null,
) = when (resume) {
    true -> message.source.isHuman && id.isNotBlank()
    false -> canReissue(images, workspace)
    null -> false
}

internal suspend fun resumeWaitingInbox(
    current: () -> Boolean, waiting: () -> Boolean, running: () -> Boolean,
    stop: suspend () -> ChatStopResult, resume: suspend () -> Unit,
): Boolean {
    if (!current() || !waiting()) return true
    if (running() && stop() != ChatStopResult.Idle) return false
    if (current() && !running() && waiting()) resume()
    return true
}

internal fun ChatHostModel.sendQueuedNow(
    chat: Conversation, owner: SessionActions, selected: QueuedPrompt, images: ChatImageInput?,
    strings: L10n, resume: Boolean, canRestore: () -> Boolean,
) = updateQueue(chat, owner, strings.stateSendFailed) {
    fun current() = selection === chat && chat.owns(owner)
    if (resume) {
        fun waiting() = selected.canSendQueued(true, images) &&
            chat.session.state.value.inbox.singleOrNull { it.id == selected.id } == selected
        val stopped = resumeWaitingInbox(::current, ::waiting, { chat.session.state.value.running },
            { chat.stopForDelivery(owner, ::current) }, owner.commands::resumeQueue)
        if (!stopped && current()) error = strings.stateChatStopFailed
        return@updateQueue
    }
    val plan = queuePlan(chat.session.state.value.inbox, selected, images) { chat.shelf.upload(chat.id, it) }
    if (plan.isEmpty() || chat.queuedRecovery.any { it.source.id == selected.id }) return@updateQueue
    suspend fun takeOut(row: QueueDelivery): Boolean {
        if (!current() || chat.session.state.value.inbox.singleOrNull { it.id == row.source.id } != row.source) return false
        val backup = row.source.withdrawalDraft(row.payload, row.workspace) ?: return false
        if (!chat.shelf.add(chat.id, backup)) {
            error = strings.chatHoldFull
            return false
        }
        try {
            owner.commands.removeQueueItem(row.source.id)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            if (!uncertainDelivery(e, row.payload != null)) chat.shelf.remove(chat.id, backup)
            if (current() && backup !in chat.heldPrompts &&
                (e !is DshRemoteException || e.code != "session/queue-item-not-found")) {
                error = strings.stateSendFailed
            }
            return false
        }
        // A replacement follow can predate the response. Retain the removed bytes in this chat only.
        chat.shelf.removed(chat.id, backup)
        if (selection === chat) {
            chat.shelf.remove(chat.id, backup)
            chat.queuedRecovery = chat.queuedRecovery + row
        }
        row.source.requestId?.let {
            images?.discardQueued(it)
            chat.shelf.discardUpload(chat.id, it)
        }
        return current()
    }
    suspend fun awaitIdle(): Boolean {
        if (!current()) return false
        if (!chat.session.state.value.running) return true
        if (chat.stopForDelivery(owner, ::current) == ChatStopResult.Idle) return true
        // The removed row stays editable. A late idle event must never resume this send.
        if (current()) error = strings.stateChatStopFailed
        return false
    }
    chat.movingQueue = true
    try {
        moveQueued(plan, ::takeOut, ::awaitIdle) { row ->
            if (!current()) return@moveQueued
            val delivered = putBack(chat, owner, row, images, strings)
            if (!delivered && current() && canRestore() && chat.draft.isEmpty() && chat.retry == null) {
                val draft = row.draft
                if (row.payload == null || images?.restoreQueued(row.payload) == true) {
                    chat.draft = draft.text
                    chat.restoredQuote = draft.quote
                    chat.generation = row.workspace?.generation
                    chat.importedText = draft.text.takeIf { it.trimStart().startsWith("/") }
                    chat.draftVersion++
                    chat.queuedRecovery = chat.queuedRecovery - row
                    // Transfer the reserved slot. An edited or held draft must not lose the reissued id.
                    if (row.attempt.submittedText != null) {
                        row.attempt.started(draft, original = true)
                        chat.retry = row.attempt
                        val tracked = chat.trackPrompt(draft.copy(attachments = row.payload?.attachments.orEmpty()),
                            row.payload, row.workspace?.generation, row.attempt)
                        if (tracked && error == strings.chatTimelineReceiptUnknown) error = null
                    }
                    chat.saveDraft()
                }
            }
        }
    } finally {
        chat.movingQueue = false
    }
}

internal fun ChatHostModel.retryQueued(
    chat: Conversation, owner: SessionActions, failed: QueueDelivery, edited: String,
    images: ChatImageInput?, strings: L10n,
) = updateQueue(chat, owner, strings.stateSendFailed) {
    val frame = chat.session.state.value
    if (failed !in chat.queuedRecovery || failed.delivered(frame.items, frame.inbox) ||
        frame.inbox.any { it.id == failed.source.id }) return@updateQueue
    val next = failed.retry(edited) ?: return@updateQueue
    if (next !== failed && failed.attempt.submittedText != null) {
        val draft = failed.draft.copy(attachments = failed.payload?.attachments.orEmpty())
        if (!chat.trackPrompt(draft, failed.payload, failed.workspace?.generation, failed.attempt)) {
            error = strings.chatHoldFull
            return@updateQueue
        }
        failed.attempt.started(draft, original = true)
    }
    chat.queuedRecovery = chat.queuedRecovery.map { if (it === failed) next else it }
    chat.movingQueue = true
    try {
        putBack(chat, owner, next, images, strings)
    } finally {
        chat.movingQueue = false
    }
}

private suspend fun ChatHostModel.putBack(
    chat: Conversation, owner: SessionActions, row: QueueDelivery, images: ChatImageInput?, strings: L10n,
): Boolean {
    fun current() = selection === chat && chat.owns(owner)
    fun observed() = chat.session.state.value.let { row.delivered(it.items, it.inbox) }
    val attempt = row.attempt
    val payload = row.payload
    val retrying = attempt.submittedText != null
    if (!current() || row !in chat.queuedRecovery) return false
    if (observed()) {
        chat.queuedRecovery = chat.queuedRecovery - row
        return true
    }
    var sending = false
    try {
        val delivery = ChatPromptDelivery(checkNotNull(carrier), owner, attempt,
            payload?.files.orEmpty(), payload?.images.orEmpty(), strings, ::current, ::observed)
        delivery.prepare()
        if (!current()) return false
        if (observed()) {
            chat.queuedRecovery = chat.queuedRecovery - row
            return true
        }
        val mode = checkNotNull(attempt.modeForDispatch(row.mode))
        sending = true
        attempt.started(ChatDraftSubmission(row.text, attachments = payload?.attachments.orEmpty()))
        chatView?.versions?.dispatch(chat.id, attempt.requestId)
        if (payload != null) images?.retainQueued(attempt.requestId, payload)
        val asFiles = delivery.deliver(mode, retrying) { rendered, parts ->
            chat.shelf.rememberUpload(chat.id, attempt, row.draft, row.workspace?.generation, rendered, parts)
        }
        if (asFiles && current()) error = strings.stateChatTextOnlyModel
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (e: Exception) {
        if (!current()) return false
        if (!observed()) {
            val uncertain = retrying || sending && uncertainDelivery(e, payload != null)
            if (!uncertain) {
                attempt.rejected()
                chatView?.versions?.reject(chat.id, attempt.requestId)
                images?.discardQueued(attempt.requestId)
                chat.shelf.discardUpload(chat.id, attempt.requestId)
            }
            error = when {
                uncertain -> strings.chatTimelineReceiptUnknown
                !sending || e is PromptStageFailure -> strings.stateAttachmentUploadFailed
                e.imagesRefused() -> strings.stateChatImageModelRequired
                else -> strings.stateSendFailed
            }
            return false
        }
    }
    if (current()) chat.queuedRecovery = chat.queuedRecovery - row
    return true
}

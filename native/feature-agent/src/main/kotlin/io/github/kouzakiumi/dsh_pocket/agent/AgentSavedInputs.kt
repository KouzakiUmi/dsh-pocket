package io.github.kouzakiumi.dsh_pocket.agent

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.chat.ChatImageInput
import io.github.kouzakiumi.dsh_pocket.chat.ChatComposerAction
import io.github.kouzakiumi.dsh_pocket.chat.ChatDraftSubmission
import io.github.kouzakiumi.dsh_pocket.core.design.DshBottomSheet
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*

internal fun DeliveryRow.matchesEditor(editor: AgentEditor, images: ChatImageInput) =
    editor.key == storage && !images.busy && editor.field.text.toString() == input.text &&
        editor.quote.value == input.quote && images.attachments.map { it.id } == input.media?.attachments.orEmpty().map { it.id }

/** Hold the whole current draft before changing the field. A receipt stays with its original input. */
internal fun AgentDrafts.holdAndReplace(
    chat: AgentChat, editor: AgentEditor, images: ChatImageInput, next: ChatDraftSubmission = ChatDraftSubmission(""),
): Boolean {
    if (images.busy || editor.key != chat.storageKey) return false
    val input = AgentInput(editor.field.text.toString(), editor.quote.value, images.completedDraft())
    val linked = outbox.linked(chat)
    val saveDraft = (input.text.isNotEmpty() || input.quote != null || input.media != null) &&
        input.snapshot() != next && linked?.input?.snapshot() != input.snapshot()
    editor.holdFull.value = saveDraft && !outbox.add(DeliveryRow(chat.storageKey, input))
    if (editor.holdFull.value) return false
    linked?.linked = false
    editor.submitted = null
    editor.submittedQuote = null
    editor.submittedImages = emptyList()
    images.attachments.forEach { images.remove(it.id) }
    editor.field.setTextAndPlaceCursorAtEnd(next.text)
    editor.quote.value = next.quote
    save(editor)
    return true
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun AgentSavedInputs(
    chat: AgentChat, s: L10n, actions: AgentScreenActions,
    drafts: AgentDrafts, editor: AgentEditor, images: ChatImageInput, notice: AgentNotice?,
) {
    val box = drafts.outbox
    val rows = box.shown(chat)
    val unknown = rows.any { it.phase == DeliveryPhase.Unknown }
    var open by remember(editor, rows.isEmpty()) { mutableStateOf(false) }
    var removing by remember(editor) { mutableStateOf<DeliveryRow?>(null) }
    var full by editor.holdFull
    val typed by remember(editor) { derivedStateOf { editor.field.text.isNotEmpty() } }
    val hasDraft = typed || editor.quote.value != null || images.attachments.isNotEmpty()
    // An approval can pause the queue for minutes. Keep its receipts reachable,
    // but never replace a pending answer with a saved prompt.
    val edit = chat.timeline.permissions.isEmpty() && chat.timeline.questions.isEmpty()
    if ((!hasDraft || !edit) && rows.isEmpty()) return
    val enabled = !images.busy && !chat.sending && !chat.configuring
    fun current() = enabled && actions.ownsComposer(chat) && !images.busy && editor.key == chat.storageKey
    if (full) AlertDialog(onDismissRequest = { full = false },
        text = { Text(s.chatHoldFull) },
        confirmButton = { TextButton({ full = false }) { Text(s.commonClose) } })
    if (rows.isNotEmpty()) {
        val label = when {
            unknown -> s.chatReceiptPending
            rows.last().phase == DeliveryPhase.Confirmed -> s.hostCardAccepted
            rows.last().phase == DeliveryPhase.Refused -> s.agentControlQueuedDropped
            rows.all { it.phase == DeliveryPhase.Queued } -> s.agentQueued
            rows.last().phase == DeliveryPhase.Withdrawn -> s.chatWithdrawn
            else -> s.chatHeldDrafts
        }
        ChatComposerAction("$label · ${rows.size}", 0xe018, Modifier.testTag("agent-held")) { open = true }
    }
    if (hasDraft && edit) ChatComposerAction(s.chatHoldDraft, null, Modifier.testTag("agent-hold"), enabled = enabled) {
        if (!current()) return@ChatComposerAction
        drafts.holdAndReplace(chat, editor, images)
    }
    if (!open || rows.isEmpty()) return
    val deleting = removing?.takeIf { it in rows && !it.canWithdraw(chat) }
    if (deleting != null) {
        AlertDialog(onDismissRequest = { removing = null }, title = { Text(s.commonDelete) },
            text = { Text(s.chatHeldLocalOnly + "\n" + deleting.input.preview, maxLines = 8, overflow = TextOverflow.Ellipsis) },
            confirmButton = { TextButton({
                    if (current() && box.has(deleting) && !deleting.checking && !deleting.canWithdraw(chat)) {
                    box.forget(deleting)
                    removing = null
                    full = false
                    if (notice != null && (deleting.rejection?.notice === notice ||
                            deleting.phase == DeliveryPhase.Unknown && notice == AgentNotice.SubmitUnsure &&
                            box.pending(chat).isEmpty())) actions.onDismissNotice()
                }
            }) { Text(s.commonDelete) } },
            dismissButton = { TextButton({ removing = null }) { Text(s.commonCancel) } })
        return
    }
    DshBottomSheet(onDismissRequest = { open = false }, title = s.chatHeldDrafts) {
        LazyColumn(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
            item {
                Text(s.chatHeldLocalOnly, style = MaterialTheme.typography.bodySmall)
                if (rows.any { it.phase == DeliveryPhase.Unknown && it.matches(chat) }) Text(s.chatReceiptHint)
                if (edit && hasDraft && rows.any {
                        it.phase in listOf(DeliveryPhase.Saved, DeliveryPhase.Refused, DeliveryPhase.Withdrawn) &&
                            !it.matchesEditor(editor, images)
                    }) Text(s.chatRestoreDraftBusy, style = MaterialTheme.typography.bodySmall)
            }
            itemsIndexed(rows) { index, row ->
                val ready = enabled && !row.checking && row.phase != DeliveryPhase.Sending
                val queued = row.phase == DeliveryPhase.Queued
                val label = when (row.phase) {
                    DeliveryPhase.Sending -> s.commonInProgress
                    DeliveryPhase.Confirmed -> s.hostCardAccepted
                    DeliveryPhase.Unknown -> s.chatReceiptPending
                    DeliveryPhase.Queued -> s.agentQueued
                    DeliveryPhase.Withdrawn -> s.chatWithdrawn
                    DeliveryPhase.Refused -> s.agentControlQueuedDropped
                    else -> s.chatHeldDrafts
                }
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                Text(row.input.preview, maxLines = 6, overflow = TextOverflow.Ellipsis)
                if (notice is AgentNotice.WithdrawFailed && notice.id == row.id) {
                    Text(s.chatWithdrawFailed, Modifier.testTag("agent-withdraw-failed-$index"),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                if (row.checking) LinearProgressIndicator(Modifier.fillMaxWidth())
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    val canWithdraw = row.canWithdraw(chat)
                    if (row.id != null && row.matches(chat) && (canWithdraw || row.phase == DeliveryPhase.Unknown)) {
                        TextButton(enabled = ready && chat.connection == AgentConnection.Connected && actions.onDelivery != null,
                            modifier = Modifier.testTag(if (queued) "agent-withdraw-$index" else "agent-check-$index"),
                            onClick = {
                                if (current() && box.has(row)) actions.onDelivery?.invoke(chat, row.id, queued)
                            }) { Text(if (queued) s.chatWithdraw else s.chatCheckDelivery) }
                    }
                    if (!canWithdraw) {
                        if (edit && actions.onRetrySend != null && row.ownsRetry(chat) && row.matchesEditor(editor, images)) {
                            TextButton(
                                enabled = ready,
                                modifier = Modifier.testTag("agent-retry-$index"),
                                onClick = {
                                    val id = row.id ?: return@TextButton
                                    if (!current() || !box.has(row) || !row.ownsRetry(chat) ||
                                        !row.matchesEditor(editor, images)) return@TextButton
                                    open = false
                                    actions.onRetrySend.invoke(id)
                                },
                            ) { Text(s.commonRetry) }
                        }
                        TextButton({ removing = row }, enabled = ready) { Text(s.commonDelete) }
                        if (edit && !queued && row.phase != DeliveryPhase.Confirmed && !row.matchesEditor(editor, images) &&
                            !(row.phase == DeliveryPhase.Unknown && hasDraft)
                        ) TextButton(enabled = ready && !hasDraft, modifier = Modifier.testTag("agent-restore-$index"), onClick = {
                            if (!current() || !box.has(row) || row.checking || editor.field.text.isNotEmpty() ||
                                editor.quote.value != null || images.attachments.isNotEmpty() ||
                                row.phase == DeliveryPhase.Queued) return@TextButton
                            val input = row.input
                            if (input.media != null && !images.restoreQueued(input.media)) return@TextButton
                            editor.field.setTextAndPlaceCursorAtEnd(input.text)
                            editor.quote.value = input.quote
                            drafts.save(editor)
                            if (row.phase != DeliveryPhase.Unknown) box.forget(row)
                            else {
                                box.unlinkPrevious(chat, row)
                                row.linked = true
                                editor.submitted = input.text
                            }
                            full = false
                            open = false
                        }) { Text(s.chatRestoreDraft) }
                    }
                }
            }
        }
    }
}

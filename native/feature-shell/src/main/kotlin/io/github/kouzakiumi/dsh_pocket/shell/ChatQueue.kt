package io.github.kouzakiumi.dsh_pocket.shell

import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.chat.ChatImageInput
import io.github.kouzakiumi.dsh_pocket.chat.LocalChatQuote
import io.github.kouzakiumi.dsh_pocket.chat.restoreChatDraft
import io.github.kouzakiumi.dsh_pocket.chat.withoutAppNotes
import io.github.kouzakiumi.dsh_pocket.core.design.DshBottomSheet
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRemoteException
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionActions
import io.github.kouzakiumi.dsh_pocket.nativeclient.*

private fun QueuedPrompt.preview(strings: L10n): String {
    val attachments = message.parts.mapNotNull {
        when (it) {
            is ImagePart -> it.attachment.name ?: strings.chatImage
            is FilePart -> it.attachment.name ?: strings.chatFile
            else -> null
        }
    }
    return (attachments + withoutAppNotes(text)).filter { it.isNotBlank() }.joinToString(" · ")
}

internal fun canReturnPrompt(draft: String, quote: String?, composerAvailable: Boolean, awaitingReceipt: Boolean) =
    draft.isEmpty() && quote == null && composerAvailable && !awaitingReceipt

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun ChatQueue(model: ChatHostModel, chat: Conversation, frame: NativeChatFrame,
                       actions: SessionActions, strings: L10n, images: ChatImageInput? = null,
                       canRestore: () -> Boolean = { false }) {
    var showQueue by remember { mutableStateOf(false) }
    val quote by rememberUpdatedState(LocalChatQuote.current)
    val available by rememberUpdatedState(canRestore)
    val context = LocalContext.current
    val recovery = chat.queuedRecovery
    val queue = remember(frame.inbox, recovery) {
        frame.inbox.filterNot { queued -> recovery.any { it.source.id == queued.id } }
    }
    val first = queue.firstOrNull()
    val held = recovery.firstOrNull()
    if (first == null && held == null) return
    val recoveryLabel = when {
        chat.stopping -> strings.chatStoppingTurn
        chat.movingQueue -> strings.chatSending
        else -> strings.chatFailedSubmission
    }
    fun label(item: QueuedPrompt) = when {
        !frame.running -> strings.chatUnsent
        item.steering -> strings.chatSteerNextStep
        else -> strings.chatQueuedAfterTurn
    }
    TextButton(onClick = { showQueue = true }, modifier = Modifier.fillMaxWidth().testTag("chat-queue")) {
        val preview = remember(first, held, strings) { held?.preview ?: first?.preview(strings).orEmpty() }
        val status = if (held != null) recoveryLabel else label(checkNotNull(first))
        Text(status + " (" + (queue.size + recovery.size) + ") · " + preview,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    if (!showQueue) return
    val enabled = !chat.busy && !chat.stopping
    var selected by remember { mutableStateOf<QueuedPrompt?>(null) }
    var failed by remember { mutableStateOf<QueueDelivery?>(null) }
    var editing by remember { mutableStateOf(false) }
    fun readyToRestore() = canReturnPrompt(chat.draft, quote ?: chat.restoredQuote, available(), chat.retry != null)
    fun submit(item: QueuedPrompt, failure: String, work: suspend () -> Unit) {
        if (!showQueue) return
        showQueue = false
        model.updateQueue(chat, actions, failure) {
            // Streaming leaves the Message intact. A splice can replace it under the same ID.
            check(chat.session.state.value.inbox.singleOrNull { it.id == item.id } == item)
            work()
        }
    }
    val recover = failed?.takeIf { it in recovery }
    if (recover != null) {
        var text by remember(recover) { mutableStateOf(recover.display) }
        AlertDialog(onDismissRequest = { failed = null },
            title = { Text(strings.chatEditFailedSubmission) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    OutlinedTextField(text, { text = it }, minLines = 2, maxLines = 8)
                    recover.payload?.attachments?.forEach { Text(it.name, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                }
            },
            confirmButton = {
                TextButton(enabled = enabled && (text.isNotBlank() || recover.payload != null),
                    modifier = Modifier.testTag("chat-queue-retry-send"), onClick = {
                        if (failed !== recover || !showQueue) return@TextButton
                        showQueue = false
                        model.retryQueued(chat, actions, recover, text, images, strings)
                    }) { Text(strings.commonSend) }
            },
            dismissButton = { TextButton(onClick = { failed = null }) { Text(strings.commonCancel) } })
        return
    }
    val target = selected?.takeIf { it in queue }
    if (target != null) {
        val original = remember(target) { target.text }
        var text by remember(target) { mutableStateOf(original) }
        AlertDialog(onDismissRequest = { selected = null },
            title = { Text(if (editing) strings.commonEdit else strings.chatWithdraw) },
            text = {
                if (editing) OutlinedTextField(text, { text = it }, minLines = 2, maxLines = 8)
                else Text(target.preview(strings), Modifier.verticalScroll(rememberScrollState()))
            },
            confirmButton = {
                TextButton(enabled = enabled && (!editing || text.isNotBlank() && text != original),
                    modifier = Modifier.testTag("chat-queue-confirm"), onClick = {
                        if (selected != target) return@TextButton
                        if (editing) {
                            val updated = text
                            submit(target, strings.chatTimelineEditFailed) {
                                actions.commands.editQueueItem(target.id, updated)
                            }
                        } else submit(target, strings.stateChatUndoFailed) {
                            val count = target.message.parts.count { it is ImagePart || it is FilePart }
                            val attachments = target.requestId?.let { images?.queuedRestore(it, count) }
                            try {
                                actions.commands.removeQueueItem(target.id)
                            } catch (e: DshRemoteException) {
                                if (e.code != "session/queue-item-not-found") throw e
                                if (model.selection === chat && chat.owns(actions)) model.error = strings.stateChatUndoTooLate
                                return@submit
                            }
                            if (model.selection !== chat || !chat.owns(actions)) return@submit
                            val draft = restoreChatDraft(withoutAppNotes(target.text))
                            val restored = readyToRestore() &&
                                (count == 0 && (draft.text.isNotEmpty() || draft.quote != null) || attachments?.invoke() == true)
                            if (restored) {
                                chat.draft = draft.text
                                chat.restoredQuote = draft.quote
                                chat.importedText = draft.text.takeIf { it.trimStart().startsWith("/") }
                                chat.draftVersion++
                            }
                            target.requestId?.let { images?.discardQueued(it) }
                            Toast.makeText(context, if (restored) strings.chatWithdrawnEditable else strings.chatWithdrawn,
                                Toast.LENGTH_SHORT).show()
                        }
                    }) { Text(if (editing) strings.commonSave else strings.chatWithdraw) }
            },
            dismissButton = { TextButton(onClick = { selected = null }) { Text(strings.commonCancel) } })
        return
    }

    DshBottomSheet(onDismissRequest = { showQueue = false }, title = strings.chatQueue) {
        LazyColumn(contentPadding = PaddingValues(horizontal = 16.dp)) {
            items(recovery) { row ->
                Text(recoveryLabel, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                Text(row.preview, maxLines = 4, overflow = TextOverflow.Ellipsis)
                if (!chat.movingQueue) TextButton(enabled = enabled && frame.inbox.none { it.id == row.source.id },
                    onClick = { failed = row }, modifier = Modifier.testTag("chat-queue-retry-${row.source.id}")) {
                    Text(strings.chatEditFailedSubmission)
                }
            }
            items(queue) { item ->
                Text(label(item), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                Text(remember(item, strings) { item.preview(strings) }, maxLines = 4, overflow = TextOverflow.Ellipsis)
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    if (item.canReissue(images)) TextButton(enabled = enabled,
                        modifier = Modifier.testTag("chat-queue-send-now-${item.id}"), onClick = {
                            if (!showQueue) return@TextButton
                            showQueue = false
                            model.sendQueuedNow(chat, actions, item, images, strings, ::readyToRestore)
                        }) { Text(if (frame.running) strings.chatSendNow else strings.commonSend) }
                    if (remember(item) { item.canEditText }) TextButton(enabled = enabled, onClick = {
                        selected = item
                        editing = true
                    }) { Text(strings.commonEdit) }
                    if (frame.running && !item.steering) TextButton(enabled = enabled, onClick = {
                        submit(item, strings.stateChatSteerFailed) {
                            check(chat.session.state.value.running)
                            actions.commands.steerQueueItem(item.id)
                        }
                    }) { Text(strings.chatSwitchToSteer) }
                    TextButton(enabled = enabled, onClick = {
                        selected = item
                        editing = false
                    }) { Text(strings.chatWithdraw) }
                }
            }
        }
    }
}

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
import io.github.kouzakiumi.dsh_pocket.chat.ChatComposerAction
import io.github.kouzakiumi.dsh_pocket.chat.ChatImageInput
import io.github.kouzakiumi.dsh_pocket.chat.ChatPendingPrompt
import io.github.kouzakiumi.dsh_pocket.chat.ChatPendingPromptHandlers
import io.github.kouzakiumi.dsh_pocket.chat.LocalChatInlineBridge
import io.github.kouzakiumi.dsh_pocket.chat.LocalChatQuote
import io.github.kouzakiumi.dsh_pocket.chat.withoutAppNotes
import io.github.kouzakiumi.dsh_pocket.core.design.DshBottomSheet
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRemoteException
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionActions
import io.github.kouzakiumi.dsh_pocket.core.protocol.HttpWsCarrier
import io.github.kouzakiumi.dsh_pocket.core.protocol.sessionReleaseAtLeast
import io.github.kouzakiumi.dsh_pocket.nativeclient.*

private fun QueuedPrompt.attachmentNames(strings: L10n): List<String> = message.parts.mapNotNull {
    when (it) {
        is ImagePart -> it.attachment.name ?: strings.chatImage
        is FilePart -> it.attachment.name ?: strings.chatFile
        else -> null
    }
}

private fun QueuedPrompt.preview(strings: L10n): String {
    val attachments = attachmentNames(strings)
    return (attachments + withoutAppNotes(text)).filter { it.isNotBlank() }.joinToString(" · ")
}

internal fun canReturnPrompt(draft: String, quote: String?, composerAvailable: Boolean, awaitingReceipt: Boolean) =
    draft.isEmpty() && quote == null && composerAvailable && !awaitingReceipt

/** Plain input for mapping native queue/recovery rows to inline prompt bubbles (JVM-testable). */
internal data class QueueInlineSource(
    val id: String,
    val text: String,
    val attachments: List<String> = emptyList(),
    val steering: Boolean = false,
    val canSendNow: Boolean = false,
    val canRetry: Boolean = false,
)

/** Order matches the queue sheet and Flutter pending rows: recovery items first, then queue. */
internal fun buildChatPendingPrompts(
    queue: List<QueueInlineSource>,
    recovery: List<QueueInlineSource>,
    running: Boolean,
    actionsEnabled: Boolean,
    recoveryLabel: String,
    strings: L10n,
): List<ChatPendingPrompt> {
    val failedRows = recovery.map { row ->
        ChatPendingPrompt(
            key = "recovery-${row.id}",
            promptId = row.id,
            text = row.text,
            attachments = row.attachments,
            label = recoveryLabel,
            failed = true,
            canEditFailed = row.canRetry,
            editFailedLabel = strings.chatEditFailedSubmission,
            actionsEnabled = actionsEnabled,
        )
    }
    val queuedRows = queue.map { item ->
        val label = when {
            !running -> strings.chatUnsent
            item.steering -> strings.chatSteerNextStep
            else -> strings.chatQueuedAfterTurn
        }
        ChatPendingPrompt(
            key = "queue-${item.id}",
            promptId = item.id,
            text = withoutAppNotes(item.text),
            attachments = item.attachments,
            label = label,
            failed = false,
            canSendNow = item.canSendNow,
            sendNowLabel = if (running) strings.chatSendNow else strings.commonSend,
            canSteer = running && !item.steering,
            steerLabel = strings.chatSwitchToSteer,
            canWithdraw = true,
            withdrawLabel = strings.chatWithdraw,
            actionsEnabled = actionsEnabled,
        )
    }
    return failedRows + queuedRows
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun ChatQueue(model: ChatHostModel, chat: Conversation, frame: NativeChatFrame,
                       actions: SessionActions, strings: L10n, images: ChatImageInput? = null,
                       canRestore: () -> Boolean = { false }) {
    val showQueueState = remember { mutableStateOf(false) }
    var showQueue by showQueueState
    val quoteState = rememberUpdatedState(LocalChatQuote.current)
    val availableState = rememberUpdatedState(canRestore)
    val context = LocalContext.current
    val recovery = remember(chat.queuedRecovery, frame.inbox, frame.artifactLog ?: frame.items) {
        chat.queuedRecovery.filterNot { it.delivered(frame.items, frame.inbox) }
    }
    val queue = remember(frame.inbox, recovery, frame.artifactLog ?: frame.items) {
        // A durable user message can beat the inbox removal. Do not show it as still withdrawable.
        frame.inbox.filterNot { queued -> queued.inTranscript(frame.items) || recovery.any { it.source.id == queued.id } }
    }
    val first = queue.firstOrNull()
    // Capabilities belong to one live registration, including reconnects on the same carrier.
    val carrier = model.carrier
    var resume by remember(actions, carrier) { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(actions, carrier, queue.isNotEmpty()) {
        if (resume != null || carrier == null || queue.isEmpty() || !chat.owns(actions)) return@LaunchedEffect
        val supported = carrier.allowsEndpoint("session/resumeQueue") &&
            sessionReleaseAtLeast(carrier.hostVersion ?: (carrier as? HttpWsCarrier)?.sessionRelease())
        if (model.owns(carrier) && chat.owns(actions)) resume = supported
    }
    val held = recovery.firstOrNull()
    val enabled = !chat.busy && !chat.stopping
    val selectedState = remember { mutableStateOf<QueuedPrompt?>(null) }
    val failedState = remember { mutableStateOf<QueueDelivery?>(null) }
    var selected by selectedState
    var failed by failedState
    var editing by remember { mutableStateOf(false) }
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
    fun readyToRestore() = canReturnPrompt(chat.draft, quoteState.value ?: chat.restoredQuote, availableState.value(), chat.retry != null)
    fun submit(item: QueuedPrompt, failure: String, work: suspend () -> Unit) {
        showQueue = false
        model.updateQueue(chat, actions, failure) {
            // Streaming leaves the Message intact. A splice can replace it under the same ID.
            check(chat.session.state.value.inbox.singleOrNull { it.id == item.id } == item)
            work()
        }
    }

    // Publish inline bubble data to the per-conversation bridge (single writer: this ChatQueue).
    val bridge = LocalChatInlineBridge.current
    val latestQueue by rememberUpdatedState(queue)
    val latestRecovery by rememberUpdatedState(recovery)
    val latestImages by rememberUpdatedState(images)
    val latestStrings by rememberUpdatedState(strings)
    val handlers = remember(model, chat, actions) {
        ChatPendingPromptHandlers(
            onSendNow = { id ->
                val item = latestQueue.firstOrNull { it.id == id } ?: return@ChatPendingPromptHandlers
                if (!chat.busy && !chat.stopping &&
                    item.canSendQueued(resume, latestImages, chat.shelf.upload(chat.id, item))) {
                    model.sendQueuedNow(chat, actions, item, latestImages, latestStrings, resume == true) {
                        canReturnPrompt(
                            chat.draft, quoteState.value ?: chat.restoredQuote,
                            availableState.value(), chat.retry != null,
                        )
                    }
                }
            },
            onSteer = { id ->
                val item = latestQueue.firstOrNull { it.id == id } ?: return@ChatPendingPromptHandlers
                if (chat.busy || chat.stopping || !chat.session.state.value.running) return@ChatPendingPromptHandlers
                model.updateQueue(chat, actions, latestStrings.stateChatSteerFailed) {
                    check(chat.session.state.value.inbox.singleOrNull { it.id == item.id } == item)
                    check(chat.session.state.value.running)
                    actions.commands.steerQueueItem(item.id)
                }
            },
            onWithdraw = { id ->
                val item = latestQueue.firstOrNull { it.id == id } ?: return@ChatPendingPromptHandlers
                failedState.value = null
                selected = item
                editing = false
            },
            onEditFailed = { id ->
                val row = latestRecovery.firstOrNull { it.source.id == id } ?: return@ChatPendingPromptHandlers
                selectedState.value = null
                failed = row
            },
        )
    }
    val prompts = if (first == null && held == null) emptyList() else {
        val queueSources = queue.map { item ->
            QueueInlineSource(
                id = item.id,
                text = withoutAppNotes(item.text),
                attachments = item.attachmentNames(strings),
                steering = item.steering,
                canSendNow = item.canSendQueued(resume, images, chat.shelf.upload(chat.id, item)),
            )
        }
        val recoverySources = recovery.map { row ->
            QueueInlineSource(
                id = row.source.id,
                text = row.display,
                attachments = row.payload?.attachments?.map { it.name }.orEmpty(),
                canRetry = !chat.movingQueue && frame.inbox.none { it.id == row.source.id },
            )
        }
        remember(queueSources, recoverySources, frame.running, enabled, recoveryLabel, strings) {
            buildChatPendingPrompts(
                queueSources, recoverySources, frame.running, enabled, recoveryLabel, strings,
            )
        }
    }
    SideEffect {
        if (bridge != null) {
            if (bridge.pendingPrompts != prompts) bridge.pendingPrompts = prompts
            if (bridge.pendingHandlers !== handlers) bridge.pendingHandlers = handlers
        }
    }
    DisposableEffect(bridge) {
        onDispose {
            if (bridge != null) {
                bridge.pendingPrompts = emptyList()
                bridge.pendingHandlers = null
            }
        }
    }

    if (first == null && held == null) return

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
                        if (failed !== recover) return@TextButton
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
        val count = target.message.parts.count { it is ImagePart || it is FilePart }
        val workspace = chat.shelf.upload(chat.id, target)
        val originals = target.localAttachments(images, workspace)
        var text by remember(target) { mutableStateOf(original) }
        AlertDialog(onDismissRequest = { selected = null },
            title = { Text(if (editing) strings.commonEdit else strings.chatWithdraw) },
            text = {
                if (editing) OutlinedTextField(text, { text = it }, minLines = 2, maxLines = 8)
                else Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(workspace?.let { target.withdrawalDraft(originals, it)?.preview } ?: target.preview(strings))
                    if ((count > 0 || workspace != null) && originals == null) Text(strings.chatWithdrawNoAttachment,
                        color = MaterialTheme.colorScheme.error)
                }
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
                        } else submit(target, strings.chatWithdrawFailed) {
                            selected = null
                            val kept = target.withdrawalDraft(originals, workspace)
                            if (kept != null && !chat.shelf.add(chat.id, kept)) {
                                model.error = strings.chatHoldFull
                                return@submit
                            }
                            chat.withdrawingPrompt = kept
                            try {
                                actions.commands.removeQueueItem(target.id)
                            } catch (e: Exception) {
                                if (kept != null && e !is kotlinx.coroutines.CancellationException) {
                                    if (!uncertainDelivery(e, count > 0 || originals != null)) chat.shelf.remove(chat.id, kept)
                                    else if (kept in chat.heldPrompts) return@submit
                                }
                                if (e !is DshRemoteException || e.code != "session/queue-item-not-found") throw e
                                if (model.selection === chat && chat.owns(actions)) model.error = strings.stateChatUndoTooLate
                                return@submit
                            } finally {
                                chat.withdrawingPrompt = null
                            }
                            if (kept != null) chat.shelf.removed(chat.id, kept)
                            if (model.selection !== chat || !chat.owns(actions)) return@submit
                            val restored = kept != null && images != null && readyToRestore() &&
                                chat.restoreHeld(kept, images)
                            target.requestId?.let {
                                images?.discardQueued(it)
                                chat.shelf.discardUpload(chat.id, it)
                            }
                            Toast.makeText(context, if (restored) strings.chatWithdrawnEditable else strings.chatWithdrawn,
                                Toast.LENGTH_SHORT).show()
                        }
                    }) { Text(if (editing) strings.commonSave else strings.chatWithdraw) }
            },
            dismissButton = { TextButton(onClick = { selected = null }) { Text(strings.commonCancel) } })
        return
    }

    // The bubbles already show each prompt and its delivery mode. Keep batch editing one tap away.
    val status = if (held != null) recoveryLabel else strings.chatQueue
    ChatComposerAction(status + " (" + (queue.size + recovery.size) + ")", 0xe018,
        Modifier.testTag("chat-queue"), alert = held != null && !chat.movingQueue && !chat.stopping) { showQueue = true }

    if (showQueue) {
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
                        if (item.canSendQueued(resume, images, chat.shelf.upload(chat.id, item))) TextButton(
                            enabled = enabled, modifier = Modifier.testTag("chat-queue-send-now-${item.id}"), onClick = {
                                if (!showQueue) return@TextButton
                                showQueue = false
                                model.sendQueuedNow(chat, actions, item, images, strings, resume == true, ::readyToRestore)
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
                        TextButton(enabled = enabled, modifier = Modifier.testTag("chat-queue-withdraw-${item.id}"),
                            onClick = {
                                selected = item
                                editing = false
                            }) { Text(strings.chatWithdraw) }
                    }
                }
            }
        }
    }
}

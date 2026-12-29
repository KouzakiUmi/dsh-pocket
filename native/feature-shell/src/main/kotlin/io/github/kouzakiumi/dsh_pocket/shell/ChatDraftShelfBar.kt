package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.chat.ChatComposerAction
import io.github.kouzakiumi.dsh_pocket.chat.ChatImageInput
import io.github.kouzakiumi.dsh_pocket.core.design.DshBottomSheet
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.NativeChatFrame

private fun HeldPrompt.label(strings: L10n, busy: Boolean) = when {
    withdrawing != null && !busy -> strings.chatWithdrawFailed
    uncertain -> strings.chatReceiptPending
    else -> strings.chatHeldDrafts
}

@Composable
internal fun NewChatDraftActions(
    model: ChatHostModel, draft: NewConversation, tray: ChatImageInput, strings: L10n, available: () -> Boolean,
) {
    val drafts = model.chatView?.drafts ?: return
    // Returning to the same unallocated draft can replace the tray after visiting a session.
    val attached = remember(draft, tray) { java.util.concurrent.atomic.AtomicBoolean(true) }
    DisposableEffect(attached) { onDispose { attached.set(false) } }
    val hasText by remember(draft) { derivedStateOf { draft.field.text.isNotBlank() } }
    val hasDraft = hasText || tray.attachments.isNotEmpty()
    fun current() = attached.get() && model.selection == null && model.newChat === draft &&
        model.chatView?.drafts === drafts && draft.editingAllowed && !tray.busy && available()
    key(draft) {
        DraftShelfControls(drafts.shelf, strings, current(), hasDraft,
            empty = !hasDraft && draft.field.text.isEmpty() && draft.generation == null,
            compact = true, current = ::current,
            hold = { if (!draft.holdDraft(drafts, tray)) model.error = strings.chatHoldFull },
            restore = { draft.restoreHeld(drafts.shelf, it, tray) })
    }
}

/** Accessible even when the reader lost its registration. Only Check touches the live reader. */
@Composable
internal fun ChatDraftShelfBar(
    model: ChatHostModel, chat: Conversation, frame: NativeChatFrame, editor: ExtensionEditor,
    tray: ChatImageInput, strings: L10n, available: Boolean, canRefresh: Boolean, compact: Boolean = false,
) {
    val hasText by remember(editor) { derivedStateOf { editor.field?.text?.isNotBlank() == true } }
    val hasDraft = hasText || chat.restoredQuote != null || tray.attachments.isNotEmpty()
    val enabled = available && !chat.busy && !chat.stopping && !tray.busy
    fun current() = enabled && model.selection === chat && !chat.busy && !chat.stopping &&
        !tray.busy && editor.field?.text?.toString() == chat.draft
    DraftShelfControls(chat.shelf, strings, enabled, hasDraft,
        empty = !hasDraft && editor.field?.text?.isEmpty() == true && chat.generation == null,
        compact = compact, current = ::current,
        hold = { if (!chat.holdDraft(tray)) model.error = strings.chatHoldFull },
        restore = { chat.restoreHeld(it, tray) }, chat = chat, frame = frame,
        checkDelivery = if (!canRefresh) null else ({
            if (chat.session.state.value.actions === frame.actions) {
                frame.actions?.let { model.reconcileReceipt(chat, it, tray, strings) }
                // Re-read this exact session via the ordinary retry path. No dispatch from recovery.
                if (chat.heldPrompts.any { it.uncertain }) model.retry(chat)
            }
        }))
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun DraftShelfControls(
    shelf: ChatDraftShelf, strings: L10n, enabled: Boolean, hasDraft: Boolean, empty: Boolean,
    compact: Boolean, current: () -> Boolean, hold: () -> Unit, restore: (HeldPrompt) -> Boolean,
    chat: Conversation? = null, frame: NativeChatFrame? = null, checkDelivery: (() -> Unit)? = null,
) {
    val rows = shelf[chat?.id]
    if (!hasDraft && rows.isEmpty()) return
    var show by remember(chat, rows.isEmpty()) { mutableStateOf(false) }
    var deleting by remember(chat, rows.isEmpty()) { mutableStateOf<HeldPrompt?>(null) }
    val recent = rows.lastOrNull { it.uncertain } ?: rows.lastOrNull()
    val label = recent?.let {
        val count = it.label(strings, chat?.busy == true) + " (" + rows.size + ")"
        if (chat == null) count else count + " · " + it.preview
    }
    fun save() { if (current()) hold() }
    if (compact) {
        if (hasDraft) ChatComposerAction(strings.chatHoldDraft, null, Modifier.testTag("chat-hold"), enabled, onClick = ::save)
        if (label != null) ChatComposerAction(label, null, Modifier.testTag("chat-held")) { show = true }
    } else Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.End) {
        if (label != null) {
            TextButton(onClick = { show = true }, modifier = Modifier.weight(1f).testTag("chat-held")) {
                Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (hasDraft) TextButton(enabled = enabled, modifier = Modifier.testTag("chat-hold"), onClick = ::save) {
            Text(strings.chatHoldDraft)
        }
    }
    if (!show || rows.isEmpty()) return
    val target = deleting?.takeIf { it in rows }
    if (target != null) {
        AlertDialog(onDismissRequest = { deleting = null }, title = { Text(strings.commonDelete) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(strings.chatHeldLocalOnly)
                    if (target.uncertain) Text(strings.chatReceiptHint)
                    Text(target.preview)
                }
            },
            confirmButton = {
                TextButton(enabled = enabled, onClick = {
                    if (current() && target in shelf[chat?.id] &&
                        (target.attempt == null || target.attempt !== chat?.retry)) {
                        shelf.remove(chat?.id, target)
                        deleting = null
                        if (shelf[chat?.id].isEmpty()) show = false
                    }
                }) { Text(strings.commonDelete) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(strings.commonCancel) } })
        return
    }
    DshBottomSheet(onDismissRequest = { show = false }, title = strings.chatHeldDrafts) {
        LazyColumn(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
            item {
                Text(strings.chatHeldLocalOnly, style = MaterialTheme.typography.bodySmall)
                if (!empty) Text(strings.chatRestoreDraftBusy, style = MaterialTheme.typography.bodySmall)
                if (recent?.uncertain == true) {
                    Text(strings.chatReceiptHint, style = MaterialTheme.typography.bodyMedium)
                    TextButton(enabled = enabled && checkDelivery != null, modifier = Modifier.testTag("chat-check-delivery"),
                        onClick = {
                            if (!current() || checkDelivery == null) return@TextButton
                            show = false
                            checkDelivery()
                        }) { Text(strings.chatCheckDelivery) }
                }
            }
            itemsIndexed(rows) { index, row ->
                HorizontalDivider()
                Text(row.label(strings, chat?.busy == true), style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary)
                Text(row.preview, maxLines = 6, overflow = TextOverflow.Ellipsis)
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(enabled = enabled && (row.attempt == null || row.attempt !== chat?.retry),
                        onClick = { deleting = row }) { Text(strings.commonDelete) }
                    TextButton(enabled = enabled && empty && row.restorable(frame?.items.orEmpty(), frame?.inbox.orEmpty()),
                        modifier = Modifier.testTag("chat-held-restore-$index"), onClick = {
                            if (current() && restore(row)) show = false
                        }) { Text(strings.chatRestoreDraft) }
                }
            }
        }
    }
}

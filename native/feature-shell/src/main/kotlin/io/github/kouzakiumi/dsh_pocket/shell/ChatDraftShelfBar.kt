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
import io.github.kouzakiumi.dsh_pocket.chat.ChatImageInput
import io.github.kouzakiumi.dsh_pocket.core.design.DshBottomSheet
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.NativeChatFrame

/** Accessible even when the reader lost its registration. Only Check touches the live reader. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun ChatDraftShelfBar(
    model: ChatHostModel, chat: Conversation, frame: NativeChatFrame, editor: ExtensionEditor,
    tray: ChatImageInput, strings: L10n, available: Boolean, canRefresh: Boolean,
) {
    val rows = chat.heldPrompts
    var show by remember(chat, rows.isEmpty()) { mutableStateOf(false) }
    var deleting by remember(chat, rows.isEmpty()) { mutableStateOf<HeldPrompt?>(null) }
    val hasText by remember(editor) { derivedStateOf { editor.field?.text?.isNotBlank() == true } }
    val hasDraft = hasText || chat.restoredQuote != null || tray.attachments.isNotEmpty()
    if (!hasDraft && rows.isEmpty()) return
    val enabled = available && !chat.busy && !chat.stopping && !tray.busy
    fun current() = enabled && model.selection === chat && !chat.busy && !chat.stopping &&
        !tray.busy && editor.field?.text?.toString() == chat.draft
    val unresolved = rows.any { it.uncertain }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.End) {
        if (rows.isNotEmpty()) {
            val label = if (unresolved) strings.chatReceiptPending else strings.chatHeldDrafts
            TextButton(onClick = { show = true }, modifier = Modifier.weight(1f).testTag("chat-held")) {
                Text(label + " (" + rows.size + ") · " + rows.last().preview, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (hasDraft) TextButton(enabled = enabled, modifier = Modifier.testTag("chat-hold"), onClick = {
            if (current() && !chat.holdDraft(tray)) model.error = strings.chatHoldFull
        }) { Text(strings.chatHoldDraft) }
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
                    if (current() && target in chat.heldPrompts) {
                        chat.shelf.remove(chat.id, target)
                        deleting = null
                        if (chat.heldPrompts.isEmpty()) show = false
                    }
                }) { Text(strings.commonDelete) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(strings.commonCancel) } })
        return
    }
    val empty = !hasDraft && editor.field?.text?.isEmpty() == true && chat.generation == null
    DshBottomSheet(onDismissRequest = { show = false }, title = strings.chatHeldDrafts) {
        LazyColumn(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
            item {
                Text(strings.chatHeldLocalOnly, style = MaterialTheme.typography.bodySmall)
                if (!empty) Text(strings.chatRestoreDraftBusy, style = MaterialTheme.typography.bodySmall)
                if (unresolved) {
                    Text(strings.chatReceiptHint, style = MaterialTheme.typography.bodyMedium)
                    TextButton(enabled = enabled && canRefresh, modifier = Modifier.testTag("chat-check-delivery"),
                        onClick = {
                            if (!current() || !canRefresh || chat.session.state.value.actions !== frame.actions) return@TextButton
                            show = false
                            frame.actions?.let { model.reconcileReceipt(chat, it, tray, strings) }
                            // Re-read this exact session via the ordinary retry path. No dispatch from recovery.
                            if (chat.heldPrompts.any { it.uncertain }) model.retry(chat)
                        }) { Text(strings.chatCheckDelivery) }
                }
            }
            itemsIndexed(rows) { index, row ->
                HorizontalDivider()
                Text(if (row.uncertain) strings.chatReceiptPending else strings.chatHeldDrafts,
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                Text(row.preview, maxLines = 6, overflow = TextOverflow.Ellipsis)
                val removing = row.withdrawing
                val stillQueued = removing != null && frame.inbox.any { it.id == removing.id }
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(enabled = enabled, onClick = { deleting = row }) { Text(strings.commonDelete) }
                    TextButton(enabled = enabled && empty && !stillQueued,
                        modifier = Modifier.testTag("chat-held-restore-$index"), onClick = {
                            if (!current() || row !in chat.heldPrompts) return@TextButton
                            val now = chat.session.state.value
                            if (row.observed(now.items, now.inbox) ||
                                removing != null && now.inbox.any { it.id == removing.id }) return@TextButton
                            if (chat.restoreHeld(row, tray)) show = false
                        }) { Text(strings.chatRestoreDraft) }
                }
            }
        }
    }
}

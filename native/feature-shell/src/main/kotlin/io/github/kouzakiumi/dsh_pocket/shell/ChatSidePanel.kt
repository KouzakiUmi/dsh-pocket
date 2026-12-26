package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.kouzakiumi.dsh_pocket.chat.ChatGlyph
import io.github.kouzakiumi.dsh_pocket.core.design.DshHoldToConfirmDialog
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.AutoAllowGrant
import kotlin.math.abs

/** Leave vertical scrolling, text selection, multi-touch and horizontal child scrollers alone. */
internal fun Modifier.openChatPanel(close: Boolean = false, action: () -> Unit) = pointerInput(close) {
    val threshold = 56.dp.toPx()
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Main)
            val change = event.changes.singleOrNull() ?: break
            if (change.id != down.id || !change.pressed || change.isConsumed) break
            val delta = change.position - down.position
            if (abs(delta.y) > maxOf(viewConfiguration.touchSlop, abs(delta.x) * .6f)) break
            if (abs(delta.x) >= threshold) {
                if ((delta.x > 0) == close) {
                    change.consume()
                    action()
                }
                break
            }
        }
    }
}

@Composable
internal fun ChatSidePanel(
    chat: Conversation?, strings: L10n, onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit,
) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        BoxWithConstraints(Modifier.fillMaxSize().openChatPanel(close = true, action = onClose)) {
            Box(Modifier.fillMaxSize().clickable(onClick = onClose, onClickLabel = strings.commonClose))
            val panelWidth = minOf((maxWidth - 56.dp).coerceAtLeast(0.dp), if (chat == null) 260.dp else 360.dp)
            Surface(Modifier.align(Alignment.CenterEnd).width(panelWidth).fillMaxHeight().testTag("chat-side-panel"),
                shape = RoundedCornerShape(topStart = 24.dp, bottomStart = 24.dp)) {
                Column(Modifier.safeDrawingPadding().padding(horizontal = 10.dp)) {
                    Row(Modifier.padding(start = 10.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(when {
                            chat == null -> strings.shellQuickPanel
                            else -> strings.shellChatDetails
                        },
                            Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                        IconButton(onClick = onClose, modifier = Modifier.testTag("close-chat-panel")) {
                            ChatGlyph(0xe002, strings.commonClose)
                        }
                    }
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                        if (chat != null) ConversationSummary(chat, strings)
                        content()
                    }
                }
            }
        }
    }
}

@Composable
private fun ConversationSummary(chat: Conversation, strings: L10n) {
    val frame by chat.session.state.collectAsStateWithLifecycle()
    val actions = frame.actions
    var confirm by remember(actions) { mutableStateOf(false) }
    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        frame.title?.let { Text(it, style = MaterialTheme.typography.titleMedium) }
        listOfNotNull(chat.chosenModel?.model, frame.cwd).forEach {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (actions != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(strings.chatAllowSessionBypass, Modifier.weight(1f))
                Switch(checked = chat.grant != null, modifier = Modifier.testTag("chat-auto-approve"),
                    onCheckedChange = { if (it) confirm = true else chat.grant = null })
            }
            if (confirm) DshHoldToConfirmDialog(
                strings.riskAllowForChatTitle, strings.riskAllowForChatBody,
                strings.riskAllowForChatAction, strings.riskAllowForChatAction, strings.commonCancel,
                onConfirm = {
                    if (chat.owns(actions)) chat.grant = AutoAllowGrant(chat.hostKey, chat.id)
                    confirm = false
                }, onDismiss = { confirm = false },
            )
        }
    }
    HorizontalDivider()
}

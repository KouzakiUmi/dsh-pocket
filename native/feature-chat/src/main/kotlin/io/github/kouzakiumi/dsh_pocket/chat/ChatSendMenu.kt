package io.github.kouzakiumi.dsh_pocket.chat

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import io.github.kouzakiumi.dsh_pocket.core.design.DshBottomSheet
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsRow
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.design.dshGlassSurface
import io.github.kouzakiumi.dsh_pocket.core.design.dshShadows
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*

/** The caller owns the captured turn/draft. Both presentations use exactly the same callbacks. */
class ChatSendMenu(
    val strings: L10n,
    val onDismiss: () -> Unit,
    val onSteer: (() -> Unit)? = null,
    val onInterrupt: (() -> Unit)? = null,
    val onQueue: (() -> Unit)? = null,
    val onDictate: (() -> Unit)? = null,
)

private class SendAction(val id: String, val glyph: Int, val title: String, val hint: String, val select: () -> Unit)

private fun ChatSendMenu.actions() = with(strings) {
    listOfNotNull(
        onSteer?.let { SendAction("steer", 0xe017, chatSteer, chatSteerHint, it) },
        onInterrupt?.let { SendAction("interrupt", 0xe019, chatInterruptAndSend, chatInterruptHint, it) },
        onQueue?.let { SendAction("queue", 0xe018, chatQueue, chatQueueHint, it) },
        onDictate?.let { SendAction("dictate", 0xe016, chatDictateMore, chatDictateMoreHint, it) },
    )
}

@Composable
fun ChatSendModeSheet(strings: L10n, onDismiss: () -> Unit, onSelect: (steer: Boolean) -> Unit) =
    ChatSendMenu(strings, onDismiss, onSteer = { onSelect(true) }, onQueue = { onSelect(false) }).Sheet()

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun ChatSendMenu.Sheet() {
    DshBottomSheet(onDismissRequest = onDismiss, title = strings.chatSendMode) {
        for (action in actions()) {
            DshSettingsRow(action.title, Modifier.testTag("send-mode-" + action.id), subtitle = action.hint,
                leading = { ChatGlyph(action.glyph) }, showChevron = false, onClick = action.select)
        }
    }
}

/** Anchor to the editor's top edge. A popup must not resize the timeline or take IME focus. */
internal class SendMenuPosition(private val gap: Int) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize,
    ): IntOffset {
        val left = if (layoutDirection == LayoutDirection.Ltr) anchorBounds.right - popupContentSize.width else anchorBounds.left
        return IntOffset(
            left.coerceIn(0, (windowSize.width - popupContentSize.width).coerceAtLeast(0)),
            (anchorBounds.top - gap - popupContentSize.height)
                .coerceIn(0, (windowSize.height - popupContentSize.height).coerceAtLeast(0)),
        )
    }
}

@Composable
internal fun ChatSendMenu.Present(dynamicToolbar: Boolean = currentChatMotion().dynamicToolbar) {
    if (!dynamicToolbar) {
        Sheet()
        return
    }
    val gap = with(LocalDensity.current) { 8.dp.roundToPx() }
    BackHandler(onBack = onDismiss)
    Popup(remember(gap) { SendMenuPosition(gap) }, onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = false, dismissOnClickOutside = true)) {
        val colors = MaterialTheme.colorScheme
        val surfaces = DshThemeTokens.surfaces
        // This Popup owns another window. It cannot sample the chat window's root layer.
        val panel = surfaces.sheet.copy(fill = surfaces.sheet.fallbackFill)
        val direction = LocalLayoutDirection.current
        val open = remember { Animatable(0f) }
        LaunchedEffect(open) { open.animateTo(1f, tween(220)) }
        Row(
            Modifier.testTag("send-mode-toolbar").semantics { contentDescription = strings.chatSendMode }
                .graphicsLayer {
                    transformOrigin = TransformOrigin(if (direction == LayoutDirection.Ltr) 1f else 0f, 1f)
                    scaleX = .88f + .12f * open.value
                    scaleY = .82f + .18f * open.value
                    alpha = open.value
                }
                .dshGlassSurface(DshThemeTokens.style.pillShape(54f), panel, blurEnabled = false)
                .padding(5.dp).preferHorizontalChild().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            for (action in actions()) {
                val tint = when (action.id) {
                    "steer" -> colors.primary
                    "interrupt" -> DshThemeTokens.colors.warning
                    else -> colors.onSurfaceVariant
                }
                Row(
                    Modifier.testTag("send-mode-" + action.id).clip(CircleShape)
                        .background(if (action.id == "steer") colors.primary.copy(alpha = .1f) else Color.Transparent)
                        .clickable(onClickLabel = action.hint, role = Role.Button, onClick = action.select)
                        .heightIn(min = 36.dp).padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    ChatGlyph(action.glyph, size = 16, color = tint)
                    Text(action.title, style = MaterialTheme.typography.labelMedium.copy(fontSize = 13.sp), maxLines = 1)
                }
            }
        }
    }
}

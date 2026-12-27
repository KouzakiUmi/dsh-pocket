package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.*

val LocalHostUiAction = compositionLocalOf<((HostUiAction) -> Unit)?> { null }

internal fun hostShortcut(event: KeyEvent, items: List<HostUiItem>): HostUiAction? {
    if (event.type != KeyEventType.KeyDown || event.nativeKeyEvent.repeatCount != 0 || event.isMetaPressed) return null
    val key = when (event.key) {
        Key.Enter -> "enter"
        Key.Spacebar -> "space"
        Key.Escape -> "escape"
        Key.Tab -> "tab"
        Key.DirectionLeft -> "left"
        Key.DirectionRight -> "right"
        Key.DirectionUp -> "up"
        Key.DirectionDown -> "down"
        else -> event.nativeKeyEvent.getUnicodeChar(0).takeIf { it in 32..126 }?.toChar()?.lowercase() ?: return null
    }
    return items.firstOrNull { item ->
        item.key == key && item.ctrl == event.isCtrlPressed && item.alt == event.isAltPressed &&
            item.shift == event.isShiftPressed
    }?.action
}

@Composable
fun Modifier.hostShortcuts(composing: () -> Boolean): Modifier {
    val fire = LocalHostUiAction.current ?: return this
    val shortcuts = LocalHostUiConfig.current.shortcuts ?: return this
    return onPreviewKeyEvent { event ->
        if (composing()) false else hostShortcut(event, shortcuts)?.let { fire(it); true } ?: false
    }
}

package io.github.kouzakiumi.dsh_pocket.terminal

import android.view.KeyEvent

/** Only consume terminal input. Leave Back, volume, system shortcuts and IME dead keys alone. */
internal fun handleTerminalHardware(
    event: KeyEvent,
    editingLine: Boolean,
    key: (TerminalKey, KeyModifiers) -> Unit,
    text: (String, KeyModifiers) -> Unit,
    copy: () -> Unit,
    paste: () -> Unit,
    submit: () -> Unit,
): Boolean {
    if (event.action != KeyEvent.ACTION_DOWN || event.isMetaPressed) return false
    val code = event.keyCode
    val modifiers = KeyModifiers(event.isCtrlPressed, event.isAltPressed, event.isShiftPressed)
    if (modifiers.ctrl && !modifiers.alt) {
        if (code == KeyEvent.KEYCODE_C && modifiers.shift) {
            if (event.repeatCount == 0) copy()
            return true
        }
        if (code == KeyEvent.KEYCODE_V) {
            if (event.repeatCount == 0) paste()
            return true
        }
    }
    val special = when (code) {
        KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> TerminalKey.ENTER
        KeyEvent.KEYCODE_ESCAPE -> TerminalKey.ESCAPE
        KeyEvent.KEYCODE_TAB -> TerminalKey.TAB
        KeyEvent.KEYCODE_DEL -> TerminalKey.BACKSPACE
        KeyEvent.KEYCODE_FORWARD_DEL -> TerminalKey.DELETE
        KeyEvent.KEYCODE_INSERT -> TerminalKey.INSERT
        KeyEvent.KEYCODE_DPAD_LEFT -> TerminalKey.LEFT
        KeyEvent.KEYCODE_DPAD_UP -> TerminalKey.UP
        KeyEvent.KEYCODE_DPAD_DOWN -> TerminalKey.DOWN
        KeyEvent.KEYCODE_DPAD_RIGHT -> TerminalKey.RIGHT
        KeyEvent.KEYCODE_MOVE_HOME -> TerminalKey.HOME
        KeyEvent.KEYCODE_MOVE_END -> TerminalKey.END
        KeyEvent.KEYCODE_PAGE_UP -> TerminalKey.PAGE_UP
        KeyEvent.KEYCODE_PAGE_DOWN -> TerminalKey.PAGE_DOWN
        in KeyEvent.KEYCODE_F1..KeyEvent.KEYCODE_F12 ->
            TerminalKey.entries[TerminalKey.F1.ordinal + code - KeyEvent.KEYCODE_F1]
        else -> null
    }
    if (editingLine && !modifiers.ctrl && !modifiers.alt) {
        when (special) {
            TerminalKey.ENTER -> {
                if (event.repeatCount == 0) submit()
                return true
            }
            null, TerminalKey.BACKSPACE, TerminalKey.DELETE, TerminalKey.LEFT, TerminalKey.RIGHT,
            TerminalKey.HOME, TerminalKey.END -> return false
            else -> Unit
        }
    }
    if (special != null) {
        key(special, modifiers)
        return true
    }
    val plain = event.metaState and (KeyEvent.META_CTRL_MASK or KeyEvent.META_ALT_MASK).inv()
    val point = event.getUnicodeChar(plain)
    if (point < 32 || !Character.isValidCodePoint(point)) return false
    text(String(Character.toChars(point)), modifiers)
    return true
}

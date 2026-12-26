package io.github.kouzakiumi.dsh_pocket.terminal

private const val ESC = "\u001b"

enum class TerminalKey(
    val label: String,
    private val normal: String,
    private val application: String = normal,
) {
    ESCAPE("Esc", ESC),
    TAB("Tab", "\t"),
    INTERRUPT("Ctrl+C", "\u0003"),
    END_OF_INPUT("Ctrl+D", "\u0004"),
    LEFT("←", "$ESC[D", "${ESC}OD"),
    UP("↑", "$ESC[A", "${ESC}OA"),
    DOWN("↓", "$ESC[B", "${ESC}OB"),
    RIGHT("→", "$ESC[C", "${ESC}OC"),
    BACKSPACE("⌫", "\u007f"),
    ENTER("⏎", "\r"),
    PIPE("|", "|"),
    TILDE("~", "~"),
    SLASH("/", "/"),
    DASH("-", "-"),
    HOME("Home", "$ESC[H", "${ESC}OH"),
    END("End", "$ESC[F", "${ESC}OF"),
    INSERT("Ins", "$ESC[2~"),
    DELETE("Del", "$ESC[3~"),
    PAGE_UP("PgUp", "$ESC[5~"),
    PAGE_DOWN("PgDn", "$ESC[6~"),
    F1("F1", "${ESC}OP"),
    F2("F2", "${ESC}OQ"),
    F3("F3", "${ESC}OR"),
    F4("F4", "${ESC}OS"),
    F5("F5", "$ESC[15~"),
    F6("F6", "$ESC[17~"),
    F7("F7", "$ESC[18~"),
    F8("F8", "$ESC[19~"),
    F9("F9", "$ESC[20~"),
    F10("F10", "$ESC[21~"),
    F11("F11", "$ESC[23~"),
    F12("F12", "$ESC[24~"),
    ;

    internal fun encode(applicationCursor: Boolean, modifiers: KeyModifiers = KeyModifiers()): String {
        if (!modifiers.any) return if (applicationCursor) application else normal
        if (this == TAB && modifiers.shift) return "$ESC[Z"
        if (this == BACKSPACE && modifiers.ctrl) return if (modifiers.alt) "$ESC\b" else "\b"
        if (normal.length == 1) return modifiers.encode(normal)
        val parameter = modifiers.parameter
        return if (normal.last() == '~') "${normal.dropLast(1)};$parameter~" else "$ESC[1;$parameter${normal.last()}"
    }
}

/** xterm's CSI modifier parameter and single-character Ctrl / Alt convention. */
internal data class KeyModifiers(val ctrl: Boolean = false, val alt: Boolean = false, val shift: Boolean = false) {
    val any: Boolean get() = ctrl || alt || shift
    val parameter: Int get() = 1 + (if (shift) 1 else 0) + (if (alt) 2 else 0) + (if (ctrl) 4 else 0)

    fun encode(text: String): String {
        if (text.isEmpty() || text.codePointCount(0, text.length) != 1) return text
        val char = text.first()
        val value = if (!ctrl) text else when (char) {
            in 'a'..'z' -> (char - '`').toChar().toString()
            in 'A'..'Z' -> (char - '@').toChar().toString()
            '@', ' ', '2' -> "\u0000"
            '[', '3' -> ESC
            '\\', '4' -> "\u001c"
            ']', '5' -> "\u001d"
            '^', '~', '6' -> "\u001e"
            '_', '-', '/', '7' -> "\u001f"
            '?', '8' -> "\u007f"
            else -> text
        }
        return if (alt) ESC + value else value
    }
}

private fun Char.terminalControl(): Boolean =
    isISOControl() || this in '\u202a'..'\u202e' || this in '\u2066'..'\u2069' || this in '\u2028'..'\u2029'

internal fun needsPasteReview(text: String) = text.length > 1024 || text.any { it.terminalControl() }

/** Make embedded key presses, line endings and direction controls visible in the confirmation. */
internal fun pastePreview(text: String): String = buildString {
    for (char in text) when (char) {
        '\n' -> append("↵\n")
        '\r' -> append("␍")
        '\t' -> append("⇥")
        else -> if (char.terminalControl()) {
            append("⟨U+").append(char.code.toString(16).uppercase().padStart(4, '0')).append('⟩')
        } else append(char)
    }
}

internal fun safePasteText(text: String): String = text
    .replace("$ESC[201~", "").replace("$ESC[200~", "")
    .replace("\u009b201~", "").replace("\u009b200~", "")
    .filter { it in "\r\n\t" || !it.terminalControl() }

internal fun encodePaste(text: String, bracketed: Boolean): String {
    val clean = safePasteText(text)
    if (clean.isEmpty()) return ""
    if (bracketed) return "$ESC[200~$clean$ESC[201~"
    return clean.replace("\r\n", "\r").replace('\n', '\r')
}

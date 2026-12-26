package io.github.kouzakiumi.dsh_pocket.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TerminalKeysTest {
    @Test fun cursorModeAndModifiersUseTheirOwnSequences() {
        assertEquals("\u001bOA", TerminalKey.UP.encode(true))
        assertEquals("\u001b[H", TerminalKey.HOME.encode(false))
        assertEquals("\u001bOF", TerminalKey.END.encode(true))
        assertEquals("\u001b[1;5D", TerminalKey.LEFT.encode(true, KeyModifiers(ctrl = true)))
        assertEquals("\u001b[Z", TerminalKey.TAB.encode(false, KeyModifiers(shift = true)))
        assertEquals("\u001b[3;4~", TerminalKey.DELETE.encode(false, KeyModifiers(alt = true, shift = true)))
        assertEquals("\u001bOP", TerminalKey.F1.encode(false))
        assertEquals("\u001b[24~", TerminalKey.F12.encode(false))
    }

    @Test fun ctrlAndAltFoldOneCodePointAndLeaveImeCommitsIntact() {
        val ctrl = KeyModifiers(ctrl = true)
        assertEquals("\u0003", ctrl.encode("c"))
        assertEquals("\u0000", ctrl.encode(" "))
        assertEquals("\u001f", ctrl.encode("/"))
        assertEquals("\u001b\u001a", ctrl.copy(alt = true).encode("Z"))
        assertEquals("\u001b🙂", KeyModifiers(alt = true).encode("🙂"))
        assertEquals("你好", ctrl.copy(alt = true).encode("你好"))
    }

    @Test fun controlAndMultilinePastesAreVisibleAndCannotEndTheBracketEarly() {
        assertFalse(needsPasteReview("echo 🙂"))
        for (value in listOf("a\rb", "a\nb", "\t", "\u001b", "\u009b", "\u202e", "x".repeat(1025))) {
            assertTrue(needsPasteReview(value))
        }
        assertEquals("a␍↵\nb⇥⟨U+001B⟩", pastePreview("a\r\nb\t\u001b"))
        assertEquals("a\rb\rc", encodePaste("a\r\nb\nc", false))
        val pasted = encodePaste("a\u001b[201~\n\u009b201~b\u0003", true)
        assertEquals("\u001b[200~a\nb\u001b[201~", pasted)
        assertEquals("", encodePaste("\u001b[201~", true))
    }
}

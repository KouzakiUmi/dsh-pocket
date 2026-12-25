package io.github.kouzakiumi.dsh_pocket.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AnsiScreenTest {
    private val screen = AnsiScreen(10, 3, scrollbackLimit = 2)

    private fun text() = screen.lines().map { it.text }

    @Test fun linesWrapAndScrollIntoABoundedHistory() {
        screen.write("one\r\ntwo\r\nthree\r\nfour\r\nfive\r\nsix")
        assertEquals(listOf("two", "three", "four", "five", "six").takeLast(5), text())
        screen.write("\r\n0123456789ab")
        assertEquals(listOf("0123456789", "ab"), text().takeLast(2))
    }

    @Test fun cursorMovementAndErasing() {
        screen.write("abcdef\u001b[4D\u001b[K")
        assertEquals("ab", text().first())
        screen.write("\u001b[2;3Hxy\u001b[1GZ")
        assertEquals("Z xy", text()[1])
        screen.write("\u001b[2J")
        assertEquals(listOf("", "", ""), text())
    }

    @Test fun escapeSequencesSplitBetweenWrites() {
        for (piece in "\u001b[31;1mred\u001b[0m plain".map { it.toString() }) screen.write(piece)
        val runs = screen.lines().first().runs
        assertEquals("red", runs[0].text)
        assertEquals(1 to true, runs[0].style.foreground to runs[0].style.bold)
        assertEquals(" plain", runs[1].text)
        screen.write("\r\u001b[38;2;1;2;3mX\u001b[38;5;200mY")
        val colored = screen.lines().first().runs
        assertEquals(TermStyle.RGB or 0x010203, colored[0].style.foreground)
        assertEquals(200, colored[1].style.foreground)
    }

    @Test fun titlesAndPrivatePrefixesAreNotShown() {
        screen.write("\u001b]0;title\u0007\u001bPdevice\u001b\\\u001b[>4;2mok")
        assertEquals("ok", text().first())
        assertEquals(TermStyle(), screen.lines().first().runs.single().style)
    }

    @Test fun theAlternateScreenRestoresTheShell() {
        screen.write("shell\u001b[?1049h\u001b[Hfull\u001b[?1h\u001b[?2004h")
        assertEquals("full", text().first())
        assertTrue(screen.applicationCursor && screen.bracketedPaste)
        screen.write("\u001b[?1049l")
        assertEquals("shell", text().first())
    }

    @Test fun wideAndCombiningCharactersTakeTheirColumns() {
        screen.write("中a\u0301")
        assertEquals("中a\u0301", text().first())
        assertEquals(3, screen.cursorColumn)
        screen.write("\rb")
        assertEquals("b a\u0301", text().first())
    }

    @Test fun onlyStatusQueriesAreAnswered() {
        val replies = mutableListOf<String>()
        screen.write("ab\u001b[6n\u001b[5n\u001b[c") { replies.add(it) }
        assertEquals(listOf("\u001b[1;3R", "\u001b[0n"), replies)
        screen.write("\u001b[6n")
        assertEquals(2, replies.size)
    }

    @Test fun resizingKeepsTheCursorLine() {
        screen.write("one\r\ntwo\r\nthree")
        screen.resize(10, 2)
        assertEquals(listOf("one", "two", "three"), text())
        assertEquals(1, screen.cursorRow)
    }
}

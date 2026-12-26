package io.github.kouzakiumi.dsh_pocket.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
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

    @Test fun decodedFramesKeepSurrogatesJoinedAndEmojiClustersInTwoCells() {
        val output = "中e\u0301👩🏽‍💻🇯🇵❤️"
        output.forEach { screen.write(it.toString()) }
        val line = screen.lines().first()
        assertEquals(output, line.text)
        assertEquals(listOf(2, 1, 2, 2, 2), line.runs.map { it.columns })
        assertEquals(9, screen.cursorColumn)
        screen.write("\r\n\uD83D")
        screen.write("\u001b[31m\uDE42")
        assertEquals("��", text()[1])
    }

    @Test fun progressUpdatesReplaceOneRowAndReuseUnchangedRows() {
        screen.write("file\r\n100% done")
        val before = screen.lines()
        screen.write("\r\u001b[2K\u001b[38:2::5:6:7;48;5;140;9mOK\u001b[0m")
        val after = screen.lines()
        assertSame(before.first(), after.first())
        assertEquals("100% done", before[1].text)
        assertEquals("OK", after[1].text)
        val style = after[1].runs.single().style
        assertEquals(TermStyle.RGB or 0x050607, style.foreground)
        assertEquals(140, style.background)
        assertTrue(style.strike)
        screen.write("\u001b[8msecret\u001b[28m!")
        assertFalse(terminalText(screen.lines()).contains("secret"))
    }

    @Test fun editingAcrossEitherHalfOfAWideGlyphLeavesNoOrphanCells() {
        screen.write("a中x\u001b[3G\u001b[X")
        assertEquals("a  x", text()[0])
        screen.write("\r\u001b[2Ka中x\u001b[2G\u001b[P")
        assertEquals("a x", text()[0])
        screen.write("\r\u001b[2Ka中x\u001b[3G\u001b[@")
        assertEquals("a   x", text()[0])
        screen.write("\r\u001b[2Kab\u001b[1G\u001b[4hY\u001b[4l")
        assertEquals("Yab", text()[0])
    }

    @Test fun wrappingReflowsHistoryAndCursorWithoutInventingNewlines() {
        val grid = AnsiScreen(6, 2)
        grid.write("old\r\nabc中12\r\nnext")
        grid.resize(4, 2)
        assertEquals(listOf("old", "abc", "中12", "next"), grid.lines().map { it.text })
        assertEquals("old\nabc中12\nnext", terminalText(grid.lines()))
        assertEquals(3 to 3, grid.cursorLine to grid.cursorColumn)
        grid.write("!")
        grid.resize(10, 4)
        assertEquals(listOf("old", "abc中12", "next!", ""), grid.lines().map { it.text })
        assertEquals(2 to 5, grid.cursorRow to grid.cursorColumn)
        grid.write("?")
        assertEquals("next!?", grid.lines()[2].text)
    }

    @Test fun alternateScreenDoesNotLeakOrClearTheShellAndRestoresItsResizedCursor() {
        val grid = AnsiScreen(8, 2)
        grid.write("old\r\none\r\nabcdef\u001b[?1049hfull\u001b[3J\u001b[?1049h")
        assertEquals(listOf("full", ""), grid.lines().map { it.text })
        grid.resize(4, 2)
        grid.write("\u001b[?1049l!")
        assertEquals("old\none\nabcdef!", terminalText(grid.lines()))
        assertEquals(1 to 3, grid.cursorRow to grid.cursorColumn)
    }

    @Test fun marginsAndOriginAreLocalAndDoNotEnterScrollback() {
        screen.write("a\r\nb\r\nc\u001b[1;2r\u001b[2;1H\n")
        assertEquals(listOf("b", "", "c"), text())
        screen.write("\u001b[2;3r\u001b[?6h\u001b[1;2HX\u001b[?25l")
        assertEquals(" X", text()[1])
        assertFalse(screen.cursorVisible)
        val replies = mutableListOf<String>()
        screen.write("\u001b[6n") { replies += it }
        assertEquals(listOf("\u001b[1;3R"), replies)
        screen.write("\u001b[?25h\u001b[?7l\u001b[10G123")
        assertTrue(screen.cursorVisible)
        assertEquals(" X       3", text()[1])
    }

    @Test fun splitStringsAndOversizedControlsDoNotEscapeIntoTheDisplay() {
        screen.write("\u001b]52;clipboard\u001b")
        screen.write("[31mhidden\u001b")
        screen.write("\\\u001b[" + "0;".repeat(40) + "31m\u001b(0lqk\u001b(B!")
        assertEquals("┌─┐!", text()[0])
        assertTrue(screen.lines().first().runs.all { it.style == TermStyle() })
    }

    @Test fun selectionIncludesEntireGraphemesAndKeepsTheOriginalSnapshot() {
        val grid = AnsiScreen(5, 3)
        grid.write("ab中e\u0301fg\r\nend")
        val range = TerminalSelection(grid.lines(), GridPoint(2, 0), GridPoint(0, 3))
        grid.write("\u001b[2J")
        assertEquals("中e\u0301fg\ne", range.text())
        assertEquals("", terminalText(grid.lines()))
    }

    @Test fun aTallReadOnlyScreenFollowsThePromptInsteadOfBlankPadding() {
        assertEquals(0, followRow(total = 24, hostRows = 24, visible = 8, cursorLine = 0))
        assertEquals(6, followRow(total = 30, hostRows = 24, visible = 8, cursorLine = 7))
        assertEquals(12, followRow(total = 30, hostRows = 24, visible = 8, cursorLine = 19))
        assertEquals(29, followRow(total = 30, hostRows = 24, visible = 8, cursorLine = 29))
        assertEquals(-1, followRow(total = 0, hostRows = 24, visible = 8, cursorLine = null))
    }
}

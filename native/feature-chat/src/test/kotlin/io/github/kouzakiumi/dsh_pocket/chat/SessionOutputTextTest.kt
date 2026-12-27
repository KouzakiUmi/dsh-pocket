package io.github.kouzakiumi.dsh_pocket.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionOutputTextTest {
    @Test fun outputMasksCredentialsSplitByColourBeforeDisplayAndCopy() {
        val output = SessionOutput.prepare("https://user:pass\u001B[31mword\u001B[0m@example.com", true)
        assertEquals("https://user:••••••••@example.com", output.plain)
        assertEquals(output.plain, output.document.renderRow(0, 0, IntArray(16)).text)
    }

    @Test fun colouredRunsUseTheSharedPaletteAndDoNotIncludeControlBytes() {
        val palette = IntArray(16) { 0xff000000.toInt() or it }
        val value = SessionOutputText.parseAnsi("\u001B]0;title\u0007\u001B[2Kplain \u001B[31mred\u001B[0m done", 0, palette)
        assertEquals("plain red done", value.text)
        val red = value.spanStyles.single()
        assertEquals(6, red.start)
        assertEquals(9, red.end)
        assertEquals(androidx.compose.ui.graphics.Color(palette[1]), red.item.color)
        val rows = SessionOutputText.prepare("\u001B[1;38;2;1;2;3mfirst\nsecond\u001B[0m\nplain", true)
        val carried = rows.renderRow(1, 0, palette).spanStyles.single().item
        assertEquals(androidx.compose.ui.graphics.Color(0xff010203), carried.color)
        assertEquals(androidx.compose.ui.text.font.FontWeight.SemiBold, carried.fontWeight)
        assertTrue(rows.renderRow(2, 0, palette).spanStyles.isEmpty())
    }

    @Test fun plainRowsBeforeALateAnsiRunUseTheirOwnBounds() {
        val doc = SessionOutputText.prepare("line\n".repeat(10000) + "\u001B[31mred", ansi = true)
        assertTrue(doc.coloured)
        assertEquals(10001, doc.rowCount)
        for (index in listOf(0, 1, 9000, 9999)) {
            assertEquals("line", doc.renderRow(index, 0, IntArray(16)).toString())
        }
    }

    @Test fun splitsLongLinesWithin4000CharsWithoutBreakingSurrogatesOrEscapes() {
        val plain = "x".repeat(9000)
        val doc = SessionOutputText.prepare(plain, ansi = false)
        assertEquals(3, doc.rowCount)
        assertEquals(4000, doc.rawRow(0).length)
        assertEquals(4000, doc.rawRow(1).length)
        assertEquals(1000, doc.rawRow(2).length)

        val emoji = "\uD83D\uDE00".repeat(3000) // 6000 UTF-16 code units
        val emojiDoc = SessionOutputText.prepare(emoji, ansi = false)
        assertEquals(2, emojiDoc.rowCount)
        assertFalse(Character.isHighSurrogate(emojiDoc.rawRow(0).last()))
        assertFalse(Character.isLowSurrogate(emojiDoc.rawRow(1).first()))

        val coloured = "\u001B[38;2;10;20;30mab".repeat(2000)
        val ansiDoc = SessionOutputText.prepare(coloured, ansi = true)
        assertTrue(ansiDoc.rowCount > 1)
        for (i in 0 until ansiDoc.rowCount) {
            val clean = SessionOutputText.stripAnsi(ansiDoc.rawRow(i))
            assertTrue(clean.chunked(2).all { it == "ab" })
        }
    }

    @Test fun countsLogicalLinesAndVisibleUtf16UnitsDuringPreparation() {
        val input = "ok\n\u001B[31mfailed\nhere\u001B[0m"
        val doc = SessionOutputText.prepare(input, true)
        assertEquals(3, doc.lines)
        assertEquals(14, doc.chars)
        val wrapped = SessionOutputText.prepare("a".repeat(8002) + "\n", false)
        assertEquals(2, wrapped.lines)
        assertEquals(8003, wrapped.chars)
        assertEquals(4, wrapped.rowCount)
        assertEquals(input.length, SessionOutputText.prepare(input, false).chars)
        assertEquals(1, SessionOutputText.prepare("", true).lines)
        assertEquals(2, SessionOutputText.prepare("\u001B]0;test\u0007ok", true).chars)
    }

    @Test fun stripsOscAndAnsiAndCarriesSgrStateAcrossRows() {
        val text = "ok\n\u001B]8;;https://example.com\u0007\u001B[31;1mfailed\nhere\u001B[0m\nafter"
        val doc = SessionOutputText.prepare(text, ansi = true)
        assertEquals(4, doc.rowCount)
        assertNull(doc.carried[0])
        assertNull(doc.carried[1])
        assertEquals("\u001B[1;31m", doc.carried[2])
        assertNull(doc.carried[3])
        assertEquals(1, doc.carried.size)
        assertTrue(doc.carried.containsKey(2))
        assertFalse(doc.carried.containsKey(0))
        assertEquals(setOf(2), doc.carried.keys)

        assertEquals("ok\nfailed\nhere\nafter", SessionOutputText.stripAnsi(text))
    }

    @Test fun carriesExtendedColorsAndResetsWithCompactIndex() {
        val text = buildString {
            append("\u001B[1;3;4;38;5;196;48;2;10;20;30mline1\n")
            append("line2\u001B[22;23;24;39mline3\n")
            append("\u001B[38;2;300;0;5mline4\n")
            append("line5\u001B[0m\n")
            append("line6")
        }
        val doc = SessionOutputText.prepare(text, ansi = true)
        assertEquals(5, doc.rowCount)
        assertEquals(5, doc.lines)
        assertNull(doc.carried[0])
        assertEquals("\u001B[1;3;4;38;5;196;48;2;10;20;30m", doc.carried[1])
        // Row 1 reset the foreground. The next foreground escape is
        // part of row 2 itself, not the prefix inherited from row 1.
        assertEquals("\u001B[48;2;10;20;30m", doc.carried[2])
        assertTrue(doc.rawRow(2).startsWith("\u001B[38;2;300;0;5m"))
        assertEquals("\u001B[38;2;300;0;5;48;2;10;20;30m", doc.carried[3])
        assertNull(doc.carried[4])
        assertEquals(3, doc.carried.size)
        assertEquals("line1\nline2line3\nline4\nline5\nline6", SessionOutputText.stripAnsi(text))
    }

    @Test fun preservesOriginalLineCountWhenRemovedOscContainsNewlines() {
        val input = "a\u001B]0;title\nwith\nbreaks\u0007b\nc"
        val doc = SessionOutputText.prepare(input, ansi = true)
        assertEquals(4, doc.lines)
        assertEquals(4, doc.chars) // "ab\nc"
        assertEquals(2, doc.rowCount)
        assertTrue(doc.carried.isEmpty())
    }

    @Test fun loneHighSurrogateBeforeAnEscapeMustNotSplitTheEscapeAtTheWrapBoundary() {
        // CSI of exactly MAX_ROW_CHARS starting at index 1: the wrap cut lands
        // on its final 'm'. The lone high surrogate at index 0 must not back
        // the cut off to 0 and force a blind cut through the sequence.
        val input = "\uD83D" + "\u001B[" + "1".repeat(3997) + "m" + "tail"
        val doc = SessionOutputText.prepare(input, ansi = true)
        assertEquals(3, doc.rowCount)
        assertEquals("\uD83D", doc.rawRow(0))
        assertEquals("\u001B[" + "1".repeat(3997) + "m", doc.rawRow(1))
        assertEquals("tail", doc.rawRow(2))
        assertEquals(input, (0 until doc.rowCount).joinToString("") { doc.rawRow(it) })
        assertEquals(
            SessionOutputText.stripAnsi(input),
            (0 until doc.rowCount).joinToString("") { SessionOutputText.stripAnsi(doc.rawRow(it)) },
        )
    }

    @Test fun keepsSurrogatePairsIntactAroundEscapesAtWrapBoundaries() {
        val emoji = "\uD83D\uDE00"
        // A complete pair ends at the cut and the escape starts right after it.
        val after = SessionOutputText.prepare("x".repeat(3998) + emoji + "\u001B[31m" + "y".repeat(5000), true)
        assertFalse(Character.isHighSurrogate(after.rawRow(0).last()))
        assertTrue(after.rawRow(1).startsWith("\u001B[31m"))
        assertEquals("\u001B[31m", after.carried[2])
        // A pair straddles the cut and moves to the next row as a whole.
        val straddle = SessionOutputText.prepare("x".repeat(3999) + emoji + "y".repeat(5000) + "\u001B[0m", true)
        assertFalse(Character.isHighSurrogate(straddle.rawRow(0).last()))
        assertFalse(Character.isLowSurrogate(straddle.rawRow(1).first()))
        // An escape straddles the cut right after a complete pair.
        val escape = SessionOutputText.prepare("x".repeat(3996) + emoji + "\u001B[38;2;1;2;3m" + "y".repeat(5000), true)
        assertFalse(Character.isHighSurrogate(escape.rawRow(0).last()))
        assertTrue(escape.rawRow(1).startsWith("\u001B[38;2;1;2;3m"))
    }

    @Test fun carriesSgrStateAcrossWrappedRowCuts() {
        val doc = SessionOutputText.prepare("\u001B[32m" + "a".repeat(9000), ansi = true)
        assertEquals(3, doc.rowCount)
        assertEquals(1, doc.lines)
        assertEquals(9000, doc.chars)
        assertEquals("\u001B[32m", doc.carried[1])
        assertEquals("\u001B[32m", doc.carried[2])
        assertEquals("a".repeat(4000), doc.rawRow(1))

        // A reset ending exactly at the wrap cut leaves nothing to carry.
        val reset = SessionOutputText.prepare("\u001B[31m" + "a".repeat(3990) + "\u001B[0m" + "b".repeat(5000), true)
        assertEquals(3, reset.rowCount)
        assertTrue(reset.carried.isEmpty())
        assertEquals("b".repeat(4000), reset.rawRow(1))
    }

    @Test fun wrappedRowsKeepCopySemantics() {
        val chunk = "\u001B[32m" + "a".repeat(120) + "\u001B[34m" + "b".repeat(120)
        val input = chunk.repeat(40) + "\n" + "x".repeat(9000)
        val doc = SessionOutputText.prepare(input, ansi = true)
        val joined = (0 until doc.rowCount).joinToString("") { doc.rawRow(it) }
        assertEquals(SessionOutputText.stripOsc(input).replace("\n", ""), joined)
        assertEquals(
            SessionOutputText.stripAnsi(input).replace("\n", ""),
            (0 until doc.rowCount).joinToString("") { SessionOutputText.stripAnsi(doc.rawRow(it)) },
        )
    }

    @Test fun wrapsAndCarriesLargeAnsiOutputWithoutLosingBoundsOrCopyText() {
        val chunk = "\u001B[32m" + "a".repeat(120) + "\u001B[34m" + "b".repeat(120) + "\n"
        val lines = 500
        val input = chunk.repeat(lines)
        val doc = SessionOutputText.prepare(input, ansi = true)
        assertEquals(lines + 1, doc.lines)
        assertEquals(lines + 1, doc.rowCount)
        assertEquals(lines * 241, doc.chars) // 240 visible chars + '\n'
        assertEquals("\u001B[34m", doc.carried[1])
        assertEquals("\u001B[34m", doc.carried[lines])
        assertEquals(lines, doc.carried.size)
        assertEquals(chunk.let(SessionOutputText::stripAnsi).repeat(lines), SessionOutputText.stripAnsi(input))
    }
}

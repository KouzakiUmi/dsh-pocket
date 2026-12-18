package io.github.kouzakiumi.dsh_pocket.nativeui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeOutputTextTest {
    @Test fun splitsLongLinesWithin4000CharsWithoutBreakingSurrogatesOrEscapes() {
        val plain = "x".repeat(9000)
        val doc = NativeOutputText.prepare(plain, ansi = false)
        assertEquals(3, doc.rowCount)
        assertEquals(4000, doc.rawRow(0).length)
        assertEquals(4000, doc.rawRow(1).length)
        assertEquals(1000, doc.rawRow(2).length)

        val emoji = "\uD83D\uDE00".repeat(3000) // 6000 UTF-16 code units
        val emojiDoc = NativeOutputText.prepare(emoji, ansi = false)
        assertEquals(2, emojiDoc.rowCount)
        assertFalse(Character.isHighSurrogate(emojiDoc.rawRow(0).last()))
        assertFalse(Character.isLowSurrogate(emojiDoc.rawRow(1).first()))

        val coloured = "\u001B[38;2;10;20;30mab".repeat(2000)
        val ansiDoc = NativeOutputText.prepare(coloured, ansi = true)
        assertTrue(ansiDoc.rowCount > 1)
        for (i in 0 until ansiDoc.rowCount) {
            val clean = NativeOutputText.stripAnsi(ansiDoc.rawRow(i))
            assertTrue(Regex("^(ab)*$").matches(clean))
        }
    }

    @Test fun countsLogicalLinesAndVisibleUtf16UnitsDuringPreparation() {
        val input = "ok\n\u001B[31mfailed\nhere\u001B[0m"
        val doc = NativeOutputText.prepare(input, true)
        assertEquals(3, doc.lines)
        assertEquals(14, doc.chars)
        val wrapped = NativeOutputText.prepare("a".repeat(8002) + "\n", false)
        assertEquals(2, wrapped.lines)
        assertEquals(8003, wrapped.chars)
        assertEquals(4, wrapped.rowCount)
        assertEquals(input.length, NativeOutputText.prepare(input, false).chars)
        assertEquals(1, NativeOutputText.prepare("", true).lines)
        assertEquals(2, NativeOutputText.prepare("\u001B]0;test\u0007ok", true).chars)
    }

    @Test fun stripsOscAndAnsiAndCarriesSgrStateAcrossRows() {
        val text = "ok\n\u001B]8;;https://example.com\u0007\u001B[31;1mfailed\nhere\u001B[0m\nafter"
        val doc = NativeOutputText.prepare(text, ansi = true)
        assertEquals(4, doc.rowCount)
        assertNull(doc.carried[0])
        assertNull(doc.carried[1])
        assertEquals("\u001B[1;31m", doc.carried[2])
        assertNull(doc.carried[3])

        assertEquals("ok\nfailed\nhere\nafter", NativeOutputText.stripAnsi(text))
    }
}

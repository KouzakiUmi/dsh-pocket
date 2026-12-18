package io.github.kouzakiumi.dsh_pocket.nativeui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeLogViewTest {
    @Test fun stripsAnsiAndClassifiesRowsLikeFlutterLogView() {
        assertEquals("ok\nhere", NativeLogText.stripAnsi("\u001B[31mok\u001B[0m\nhere"))
        assertEquals(1, NativeLogText.kindOf("[dsh-app] ready"))
        assertEquals(2, NativeLogText.kindOf("Runtime ERROR: boom"))
        assertEquals(2, NativeLogText.kindOf("Fatal exception"))
        assertEquals(0, NativeLogText.kindOf("plain line"))
        val buffer = NativeLogBuffer()
        buffer.replace(listOf("\u001B[32mplain\u001B[0m", "[dsh-app] tick", "error happened"))
        assertEquals(listOf("plain", "[dsh-app] tick", "error happened"), buffer.allRows().map { it.text })
        assertEquals(listOf(0, 1, 2), buffer.allRows().map { it.kind })
    }

    @Test fun incrementalUpdateDropsFrontAndAppendsOnlyNewRows() {
        val buffer = NativeLogBuffer()
        buffer.replace((0 until 1000).map { "line $it" })
        assertEquals(1000, buffer.visibleCount)
        assertFalse(buffer.update(false, 0, emptyList()))
        assertTrue(buffer.update(false, 2, listOf("new 1", "new 2")))
        assertEquals(1000, buffer.visibleCount)
        assertEquals("line 2", buffer.rowAtVisible(0).text)
        assertEquals("line 999", buffer.rowAtVisible(997).text)
        assertEquals("new 2", buffer.rowAtVisible(999).text)
        // A pure front trim keeps the remaining suffix.
        assertTrue(buffer.update(false, 1, emptyList()))
        assertEquals(999, buffer.visibleCount)
        assertEquals("line 3", buffer.rowAtVisible(0).text)
        // Reset replaces everything in one update.
        assertTrue(buffer.update(true, 0, listOf("only")))
        assertEquals(1, buffer.visibleCount)
        assertEquals("only", buffer.copyText())
        assertTrue(buffer.update(false, 1, emptyList()))
        assertEquals(0, buffer.visibleCount)
        assertEquals("", buffer.copyText())
    }

    @Test fun filterMatchesStrippedCaseInsensitivelyAndCopyUsesVisibleRows() {
        val buffer = NativeLogBuffer()
        buffer.replace(listOf("\u001B[32mok\u001B[0m", "Error one", "[dsh-app] boot", "another ERROR"))
        assertTrue(buffer.setFilter("ERROR"))
        assertFalse(buffer.setFilter("error"))
        assertEquals(0, buffer.visibleBefore(1))
        assertEquals(1, buffer.visibleBefore(3))
        assertEquals(2, buffer.visibleCount)
        assertEquals("Error one", buffer.rowAtVisible(0).text)
        assertEquals("another ERROR", buffer.rowAtVisible(1).text)
        assertEquals("Error one\nanother ERROR", buffer.copyText())
        // Filtering survives incremental append and front trim.
        assertTrue(buffer.update(false, 1, listOf("new error")))
        assertEquals(3, buffer.visibleCount)
        assertEquals("Error one", buffer.rowAtVisible(0).text)
        assertEquals("another ERROR", buffer.rowAtVisible(1).text)
        assertEquals("new error", buffer.rowAtVisible(2).text)
        assertTrue(buffer.setFilter(null))
        assertEquals(4, buffer.visibleCount)
    }

    @Test fun filteredTailIgnoresInvisibleUpdatesAndOnlyDropsExpiredDuplicates() {
        val buffer = NativeLogBuffer()
        buffer.replace(listOf("discard", "hit", "hit", "unrelated"))
        buffer.setFilter("HIT")
        val second = buffer.rowAtVisible(1)
        assertFalse(buffer.update(false, 1, listOf("invisible")))
        assertEquals(1, buffer.visibleBefore(1))
        assertTrue(buffer.update(false, 1, listOf("new hit")))
        assertTrue(buffer.rowAtVisible(0) === second)
        assertEquals("hit\nnew hit", buffer.copyText())
        buffer.setFilter(null)
        assertEquals("hit\nunrelated\ninvisible\nnew hit", buffer.copyText())
    }

    @Test fun ringAndVisibleRowsMatchAFullScanAcrossFilterChanges() {
        val buffer = NativeLogBuffer()
        val random = kotlin.random.Random(99)
        val sample = listOf("line", "FATAL", "\u001B[31mError\u001B[0m", "line", "消息", "")
        val expected = mutableListOf<String>()
        var term = ""
        repeat(500) { step ->
            if (step % 31 == 0) {
                term = listOf("line", "error", "消息", "", "fAtAL").random(random)
                buffer.setFilter(term)
            }
            val reset = step % 117 == 0
            val drop = random.nextInt(-1, 6)
            val removed = drop.coerceIn(0, expected.size)
            val added = List(random.nextInt(0, 7)) { sample.random(random) }
            fun hit(text: String) = text.lowercase().contains(term.lowercase())
            assertEquals(expected.take(removed).count(::hit), buffer.visibleBefore(drop))
            if (reset) expected.clear() else expected.subList(0, removed).clear()
            expected.addAll(added.map(NativeLogText::stripAnsi))
            buffer.update(reset, drop, added)
            assertEquals(expected.size, buffer.size)
            assertEquals(expected.filter(::hit).joinToString("\n"), buffer.copyText())
        }
    }
}

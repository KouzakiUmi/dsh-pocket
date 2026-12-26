package io.github.kouzakiumi.dsh_pocket.nativeui

import org.junit.Assert.*
import org.junit.Test

class NativeStartupModeModelTest {
    private val placeholder = checkNotNull(
        NativeStartupModeModel.parse(
            mapOf(
                "viewEpoch" to 1, "revision" to 0, "loaded" to true,
                "selected" to "work", "reselectWork" to true, "title" to "启动时进入",
                "rows" to listOf(
                    mapOf("id" to "work", "title" to "工作"),
                ),
                "fg" to 0xffffffffL, "muted" to 0xffaaaaaaL, "accent" to 0xff113355L,
                "divider" to 0x22000000, "track" to 0x11ffffff, "thumb" to 0x33ffffff,
            ),
        ),
    )

    @Test fun onlyTheFirstTapCanConfirmPlaceholderWork() {
        assertNull(placeholder.select(1, "work", tap = false))
        val work = checkNotNull(placeholder.select(1, "work", tap = true))
        assertEquals(1, work.revision)
        assertFalse(work.reselectWork)
        assertNull(work.select(1, "work", tap = true))
        assertFalse(work.accepts(placeholder))
        assertTrue(work.accepts(work.copy(revision = 1)))
    }

    @Test fun hidingOptionsResetsTheSequenceAndRejectsOldEvents() {
        val next = placeholder.copy(viewEpoch = 2)
        assertTrue(placeholder.copy(revision = 3).accepts(next))
        assertFalse(next.accepts(placeholder.copy(revision = 99)))
        assertNull(next.select(1, "work", tap = true))
        assertNull(next.select(2, "unknown", tap = true))
        assertNull(next.copy(loaded = false).select(2, "work", tap = true))
        assertEquals(1, next.select(2, "work", tap = true)?.revision)
    }
}

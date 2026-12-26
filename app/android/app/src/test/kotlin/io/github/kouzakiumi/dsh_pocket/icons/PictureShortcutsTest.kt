package io.github.kouzakiumi.dsh_pocket.icons

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PictureShortcutsTest {
    @Test fun anEmptyNameIsTheApps() {
        assertEquals("DSH Pocket", PictureShortcuts.label(null))
        assertEquals("DSH Pocket", PictureShortcuts.label("   "))
    }

    @Test fun namesAreOneLineAndCutByCharacter() {
        assertEquals("我的 助手", PictureShortcuts.label("  我的\n 助手 "))
        val long = "鲸".repeat(30)
        assertEquals("鲸".repeat(24), PictureShortcuts.label(long))
        // A surrogate pair is never split.
        val emoji = "🐋".repeat(30)
        assertEquals("🐋".repeat(24), PictureShortcuts.label(emoji))
    }

    @Test fun eachPictureIsItsOwnShortcut() {
        assertNotEquals(PictureShortcuts.id(1), PictureShortcuts.id(2))
        assertTrue(PictureShortcuts.id(5).startsWith(PictureShortcuts.PREFIX))
        // Older conversation pins used the chat: prefix.
        assertTrue(!PictureShortcuts.id(5).startsWith("chat:"))
    }
}

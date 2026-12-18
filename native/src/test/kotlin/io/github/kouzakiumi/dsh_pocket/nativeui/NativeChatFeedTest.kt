package io.github.kouzakiumi.dsh_pocket.nativeui

import org.junit.Assert.*
import org.junit.Test

class NativeChatFeedTest {
    private val first = NativeChatRow(true, "You", "Hello")
    private val feed = NativeChatFeed(7, NativeChatPayload(listOf(first), mapOf("subtitle" to "Live"), emptyMap()))
    private fun row(text: String) = mapOf("mine" to false, "author" to "Agent", "text" to text)
    private fun patch(revision: Int, start: Int, delete: Int, vararg rows: Any) = mapOf(
        "token" to 7, "revision" to revision, "start" to start, "delete" to delete,
        "rows" to rows.toList(), "subtitle" to "Step $revision"
    )

    @Test fun appendStreamCommitAndTrim() {
        assertTrue(feed.update(patch(1, 1, 0, row("Hi"))))
        assertTrue(feed.update(patch(2, 1, 1, row("Hi there"))))
        assertSame(first, feed.rows.first())
        assertEquals("Hi there", feed.rows.last().text)
        val stable = feed.rows
        assertTrue(feed.update(patch(3, 0, 0)))
        assertSame(stable, feed.rows)
        assertEquals("Step 3", feed.subtitle)
        assertTrue(feed.update(patch(4, 0, 1)))
        assertSame(stable.last(), feed.rows.single())
        assertTrue(feed.update(patch(5, 0, 1)))
        assertTrue(feed.rows.isEmpty())
    }

    @Test fun suffixPreservesSenderAndRejectsAmbiguousOrOversizedUpdates() {
        val append = mapOf("token" to 7, "start" to 0, "revision" to 1, "subtitle" to "Live", "append" to " 🌱")
        assertFalse(feed.update(append + ("append" to "x".repeat(16000))))
        assertFalse(feed.update(append + ("delete" to 1)))
        assertFalse(feed.update(append + ("start" to 1)))
        assertTrue(feed.update(append))
        assertEquals(first.copy(text = "Hello 🌱"), feed.rows.single())
        assertFalse(feed.update(append))
    }

    @Test fun budgetTracksOnlyCommittedTextAcrossAppendDeleteAndReplace() {
        val full = row("x".repeat(16000))
        assertTrue(feed.update(patch(1, 0, 1) + ("rows" to List(15) { full })))
        assertFalse(feed.update(patch(2, 0, 1, row("a"), false)))
        assertFalse(feed.update(patch(2, 0, 0, row("x"))))
        assertTrue(feed.update(patch(2, 0, 1, row("y".repeat(15998)))))
        val append = mapOf("token" to 7, "revision" to 3, "subtitle" to "Live", "start" to 0, "append" to "🌱")
        assertTrue(feed.update(append))
        assertFalse(feed.update(patch(4, 1, 0, row("x"))))
        assertTrue(feed.update(patch(4, 1, 1)))
        assertTrue(feed.update(patch(5, 1, 0, full)))
        assertEquals(240000, feed.rows.sumOf { it.text.length })
    }

    @Test fun crossConversationOrInvalidUpdatesAreAtomic() {
        val valid = patch(1, 1, 0, row("Second"))
        for (invalid in listOf(
            valid + ("token" to 8), valid + ("revision" to 3), valid + ("subtitle" to ""),
            valid + ("delete" to Int.MAX_VALUE), valid + ("start" to -1), patch(1, 0, 1, row("test"), false),
            patch(1, 0, 1, row("x".repeat(16001))), patch(1, 0, 1, row("x") - "mine"),
            valid + ("rows" to List(500) { row("hi") }),
            valid + ("rows" to List(15) { row("x".repeat(16000)) }),
        )) {
            assertFalse(feed.update(invalid))
            assertEquals("Live", feed.subtitle)
            assertSame(first, feed.rows.single())
        }
        assertTrue(feed.update(valid))
        assertFalse(feed.update(valid))
        assertEquals(2, feed.rows.size)
    }
}

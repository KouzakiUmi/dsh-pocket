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

    @Test fun anchorsSurviveWindowOverlapAndAppendWithoutReusingEqualTextFromAnotherMessage() {
        fun hit(id: Int) = row("same") + ("anchorId" to id)
        assertTrue(feed.update(patch(1, 0, 1, hit(1), hit(2), hit(3))))
        val before = feed.rows
        assertFalse(feed.update(patch(2, 0, 3, hit(3), hit(0))))
        assertSame(before, feed.rows)
        assertTrue(feed.update(patch(2, 0, 3, hit(3), hit(4), hit(5))))
        assertSame(before.last(), feed.rows.first())
        assertTrue(feed.rows.none { it === before[0] || it === before[1] })
        assertTrue(feed.update(mapOf(
            "token" to 7, "revision" to 3, "start" to 1, "subtitle" to "Live", "append" to " updated"
        )))
        assertEquals(listOf(3, 4, 5), feed.rows.map { it.anchorId })
        assertEquals("same updated", feed.rows[1].text)
    }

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

    @Test fun fullSpliceRetainsOnlyTheOrderedOverlapAndKeepsDuplicatesDistinct() {
        val a = row("repeat")
        val b = row("different")
        assertTrue(feed.update(patch(1, 0, 1, b, a, a, b, a, a)))
        val old = feed.rows
        val slide = patch(2, 0, 6, a, a, b, a, a, row("new"))
        assertFalse(feed.update(slide + ("rows" to listOf(a, a, b, a, a, false))))
        assertSame(old, feed.rows)
        assertTrue(feed.update(slide))
        for (i in 0 until 5) assertSame(old[i + 1], feed.rows[i])
        assertNotSame(feed.rows[0], feed.rows[1])
        assertTrue(feed.rows.none { it === old[0] })

        val shifted = feed.rows
        assertTrue(feed.update(patch(3, 0, 6, a, a, b, a, a, row("new"))))
        assertTrue(feed.rows.none { fresh -> shifted.any { it === fresh } })
        val before = feed.rows
        assertTrue(feed.update(patch(4, 0, 6, row("new") + ("author" to "Other"), a)))
        assertNotSame(before.last(), feed.rows.first())
    }

    @Test fun overlappingRepetitionsFallBackToTheLongestValidSuffix() {
        val a = row("a")
        val b = row("b")
        assertTrue(feed.update(patch(1, 0, 1, b, a, a, a, a, a)))
        val old = feed.rows
        assertTrue(feed.update(patch(2, 0, 6, a, a, a, b)))
        for (i in 0 until 3) assertSame(old[i + 3], feed.rows[i])
        assertNotSame(old.first(), feed.rows.last())
    }

    @Test fun middleSpliceAndRejectedRevisionKeepUnchangedQuoteTargets() {
        assertTrue(feed.update(patch(1, 1, 0, row("same"), row("same"))))
        val before = feed.rows
        assertTrue(feed.update(patch(2, 1, 1, row("same"))))
        assertSame(before[0], feed.rows[0])
        assertNotSame(before[1], feed.rows[1])
        assertSame(before[2], feed.rows[2])
        val accepted = feed.rows
        assertFalse(feed.update(patch(3, 0, 1, false)))
        assertSame(accepted, feed.rows)
        assertEquals(1, feed.changedFrom)
        assertEquals("Step 2", feed.subtitle)
    }

    @Test fun dropAndAppendIsAtomicAndRetainsTheCorrectDuplicate() {
        assertTrue(feed.update(patch(1, 1, 0, row("same"), row("same"), row("tail"))))
        val old = feed.rows
        val slide = mapOf("token" to 7, "revision" to 2, "subtitle" to "slide", "drop" to 2,
            "rows" to listOf(row("same")))
        for (bad in listOf(
            "start" to 0, "delete" to 1, "append" to "x", "drop" to 0, "drop" to -1,
            "drop" to 4, "drop" to "2", "rows" to emptyList<Any>(), "rows" to listOf(row("x"), false),
            "rows" to List(499) { row("overflow") }, "rows" to List(15) { row("x".repeat(16000)) },
        )) {
            assertFalse(feed.update(slide + bad))
            assertSame(old, feed.rows)
            assertEquals("Step 1", feed.subtitle)
            assertEquals(1, feed.changedFrom)
        }
        assertTrue(feed.update(slide))
        assertEquals(0, feed.changedFrom)
        assertSame(old[2], feed.rows.first())
        assertSame(old[3], feed.rows[1])
        assertNotSame(old[1], feed.rows.last())
        assertNotSame(old[2], feed.rows.last())
        assertFalse(feed.update(slide))
        assertTrue(feed.update(mapOf("token" to 7, "revision" to 3, "subtitle" to "draft",
            "start" to 2, "append" to " draft")))
        assertEquals("same draft", feed.rows.last().text)
    }

    @Test fun slideAndReplacePreservesOnlyTheRetainedMiddle() {
        assertTrue(feed.update(patch(1, 1, 0, row("same"), row("same"), row("draft"))))
        val old = feed.rows
        val slide = mapOf("token" to 7, "revision" to 2, "subtitle" to "slide", "dropAndReplace" to 2,
            "rows" to listOf(row("draft complete"), row("same")))
        for (bad in listOf(
            "drop" to 2, "start" to 0, "delete" to 0, "append" to "x",
            "dropAndReplace" to 0, "dropAndReplace" to -1, "dropAndReplace" to 3,
            "dropAndReplace" to Int.MAX_VALUE, "dropAndReplace" to "2",
            "rows" to emptyList<Any>(), "rows" to listOf(row("valid"), false),
            "rows" to List(500) { row("x") },
        )) {
            assertFalse(feed.update(slide + bad))
            assertSame(old, feed.rows)
            assertEquals("Step 1", feed.subtitle)
            assertEquals(1, feed.changedFrom)
        }
        assertTrue(feed.update(slide))
        assertEquals(0, feed.changedFrom)
        assertEquals(listOf("same", "draft complete", "same"), feed.rows.map { it.text })
        assertSame(old[2], feed.rows.first())
        assertNotSame(old[3], feed.rows[1])
        assertNotSame(old[1], feed.rows.last())
        assertFalse(feed.update(slide))
    }

    @Test fun slideAndReplaceAccountsForBothEndsOnceEvenAfterRejection() {
        val full = row("x".repeat(16000))
        assertTrue(feed.update(patch(1, 0, 1) + ("rows" to List(15) { full })))
        val old = feed.rows
        val slide = mapOf("token" to 7, "revision" to 2, "subtitle" to "slide", "dropAndReplace" to 1)
        assertFalse(feed.update(slide + ("rows" to listOf(full, full, row("x")))))
        assertSame(old, feed.rows)
        assertTrue(feed.update(slide + ("rows" to listOf(row("y".repeat(15998)), full))))
        assertSame(old[1], feed.rows.first())
        assertSame(old[13], feed.rows[12])
        assertTrue(feed.update(mapOf("token" to 7, "revision" to 3, "subtitle" to "draft",
            "start" to 13, "append" to "🌱")))
        assertEquals(240000, feed.rows.sumOf { it.text.length })
        assertFalse(feed.update(patch(4, 0, 0, row("x"))))
    }
}

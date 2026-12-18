package io.github.kouzakiumi.dsh_pocket.nativeui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class NativeChatSearchWindowTest {
    private val token = 19
    private val texts = listOf("hit one", "same hit", "plain", "hit", "same hit", "tail hit", "miss same", "HIT duplicate")
    private val authors = listOf("Codex", "You", "Agent")

    private fun rowMap(text: String, mine: Boolean = false, author: String = "Codex"): Map<String, Any> =
        mapOf("mine" to mine, "author" to author, "text" to text)

    private fun randomRow(random: Random): Map<String, Any> =
        rowMap(texts[random.nextInt(texts.size)], random.nextBoolean(), authors[random.nextInt(authors.size)])

    private fun assertMatchesFresh(state: NativeChatReaderState) {
        val expected = NativeChatReaderState.filterRows(state.rows, state.query)
        assertEquals(expected.size, state.shown.size)
        if (state.query.trim().isEmpty()) assertSame(state.rows, state.shown)
        for (i in expected.indices) assertSame(expected[i], state.shown[i])
    }

    private fun sameIdentity(a: List<NativeChatRow>, b: List<NativeChatRow>): Boolean =
        a.size == b.size && a.indices.all { a[it] === b[it] }

    private fun renderStep(feed: NativeChatFeed, state: NativeChatReaderState, random: Random) {
        val before = state.shown
        val firstVisible = if (before.isEmpty()) 0 else random.nextInt(before.size)
        val plan = state.applyRender(
            feed.rows,
            feed.subtitle,
            firstVisible,
            -random.nextInt(60),
            changedFrom = feed.changedFrom,
        )
        assertSame(state.shown, plan.shown)
        assertEquals(feed.subtitle, state.subtitle)
        assertMatchesFresh(state)
        if (state.query.isNotBlank() && sameIdentity(before, state.shown)) {
            assertSame(before, state.shown)
        }
    }

    @Test fun randomizedSlidingWindowSearchMatchesFreshFilter() {
        val random = Random(20261219)
        val initial = List(500) { i ->
            NativeChatRow(i % 2 == 0, authors[i % authors.size], texts[i % texts.size])
        }
        val feed = NativeChatFeed(token, NativeChatPayload(initial, mapOf("subtitle" to "live"), emptyMap()))
        val state = NativeChatReaderState(feed.rows, feed.subtitle)
        val queries = listOf("hit", "same", "HIT", "tail", "miss", "Codex", "You", "")
        state.applySearch(queries.first(), 0, 0)
        assertMatchesFresh(state)

        var revision = 0
        repeat(250) { step ->
            val old = feed.rows
            val patch = when (step % 5) {
                0, 1 -> {
                    val drop = random.nextInt(1, 6)
                    val replace = step % 5 == 0
                    val incoming = drop + if (replace) 1 else 0
                    val key = if (replace) "dropAndReplace" else "drop"
                    mapOf(key to drop, "rows" to List(incoming) { randomRow(random) })
                }
                2 -> mapOf(
                    "start" to old.lastIndex,
                    "append" to listOf(" hit", " same", " tail", " x", " miss", " HIT").random(random),
                )
                3 -> mapOf(
                    "start" to if (step % 17 == 3) old.lastIndex else random.nextInt(old.size),
                    "delete" to 1, "rows" to listOf(randomRow(random)),
                )
                else -> {
                    val query = queries.filterNot { it == state.query }.random(random)
                    val plan = checkNotNull(state.applySearch(query, 0, -random.nextInt(60)))
                    assertSame(state.shown, plan.shown)
                    assertMatchesFresh(state)
                    return@repeat
                }
            }
            val header = mapOf("token" to token, "revision" to ++revision, "subtitle" to "live")
            assertTrue(feed.update(header + patch))
            assertEquals(500, feed.rows.size)
            val seen = java.util.IdentityHashMap<NativeChatRow, Boolean>()
            for (row in feed.rows) assertNull(seen.put(row, true))
            renderStep(feed, state, random)
        }
    }

    @Test fun duplicateHitsSurviveHiddenUpdatesAndTailReplacement() {
        val first = NativeChatRow(false, "Codex", "same hit")
        val initial = listOf(first, first.copy(), NativeChatRow(true, "You", "plain"))
        val feed = NativeChatFeed(token, NativeChatPayload(initial, mapOf("subtitle" to "live"), emptyMap()))
        val state = NativeChatReaderState(feed.rows, feed.subtitle)
        state.applySearch("hit", 0, 0)
        val selected = state.shown
        assertSame(first, selected.first())
        assertSame(initial[1], selected.last())
        val random = Random(19)
        var revision = 0
        fun update(vararg fields: Pair<String, Any>) {
            val header = mapOf("token" to token, "revision" to ++revision, "subtitle" to "live", "start" to 2)
            assertTrue(feed.update(header + mapOf(*fields)))
            renderStep(feed, state, random)
        }
        update("append" to " still hidden")
        assertSame(selected, state.shown)
        update("delete" to 1, "rows" to listOf(rowMap("another plain")))
        assertSame(selected, state.shown)
        update("delete" to 1, "rows" to listOf(rowMap("tail hit")))
        val before = state.shown.last()
        update("delete" to 1, "rows" to listOf(rowMap("tail hit")))
        assertNotSame(before, state.shown.last())
        assertSame(feed.rows.last(), state.shown.last())
        update("delete" to 1, "rows" to listOf(rowMap("plain")))
        assertEquals(2, state.shown.size)
        selected.indices.forEach { assertSame(selected[it], state.shown[it]) }
    }
}

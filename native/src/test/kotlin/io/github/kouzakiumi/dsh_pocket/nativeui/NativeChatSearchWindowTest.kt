package io.github.kouzakiumi.dsh_pocket.nativeui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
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
        val initial = List(500) { index ->
            NativeChatRow(index % 2 == 0, authors[index % authors.size], texts[index % texts.size])
        }
        val feed = NativeChatFeed(token, NativeChatPayload(initial, mapOf("subtitle" to "live"), emptyMap()))
        val state = NativeChatReaderState(feed.rows, feed.subtitle)
        val queries = listOf("hit", "same", "HIT", "tail", "miss", "Codex", "You", "")
        var queryIndex = 0
        assertNotNull(state.applySearch(queries[queryIndex], 0, 0))
        assertMatchesFresh(state)

        var revision = 0
        val counts = IntArray(5)
        repeat(250) { step ->
            when (step % 5) {
                0 -> {
                    counts[0]++
                    val old = feed.rows
                    val drop = random.nextInt(1, minOf(6, old.size - 1))
                    revision++
                    assertTrue(
                        feed.update(
                            mapOf(
                                "token" to token,
                                "revision" to revision,
                                "subtitle" to "slide $revision",
                                "dropAndReplace" to drop,
                                "rows" to List(drop + 1) { randomRow(random) },
                            ),
                        ),
                    )
                    for (i in 0 until old.size - 1 - drop) assertSame(old[drop + i], feed.rows[i])
                    assertNotSame(old.last(), feed.rows[old.size - 1 - drop])
                    assertEquals(old.size, feed.rows.size)
                }
                1 -> {
                    counts[1]++
                    val old = feed.rows
                    val drop = random.nextInt(1, minOf(6, old.size))
                    revision++
                    assertTrue(
                        feed.update(
                            mapOf(
                                "token" to token,
                                "revision" to revision,
                                "subtitle" to "slide $revision",
                                "drop" to drop,
                                "rows" to List(drop) { randomRow(random) },
                            ),
                        ),
                    )
                    for (i in 0 until old.size - drop) assertSame(old[drop + i], feed.rows[i])
                    assertEquals(old.size, feed.rows.size)
                }
                2 -> {
                    counts[2]++
                    val suffix = listOf(" hit", " same", " tail", " x", " miss", " HIT")[random.nextInt(6)]
                    revision++
                    assertTrue(
                        feed.update(
                            mapOf(
                                "token" to token,
                                "revision" to revision,
                                "subtitle" to "append $revision",
                                "start" to feed.rows.lastIndex,
                                "append" to suffix,
                            ),
                        ),
                    )
                }
                3 -> {
                    counts[3]++
                    val index = if (step % 17 == 3) feed.rows.lastIndex else random.nextInt(feed.rows.size)
                    revision++
                    assertTrue(
                        feed.update(
                            mapOf(
                                "token" to token,
                                "revision" to revision,
                                "subtitle" to "replace $revision",
                                "start" to index,
                                "delete" to 1,
                                "rows" to listOf(randomRow(random)),
                            ),
                        ),
                    )
                }
                else -> {
                    counts[4]++
                    queryIndex = (queryIndex + 1 + random.nextInt(queries.size - 1)) % queries.size
                    val plan = checkNotNull(
                        state.applySearch(queries[queryIndex], 0, -random.nextInt(60)),
                    )
                    assertSame(state.shown, plan.shown)
                    assertMatchesFresh(state)
                }
            }
            if (step % 5 != 4) {
                val seen = java.util.IdentityHashMap<NativeChatRow, Boolean>()
                for (row in feed.rows) assertNull(seen.put(row, true))
                renderStep(feed, state, random)
            }
        }
        assertTrue(counts.all { it > 0 })
        assertTrue(feed.rows.groupBy { it.text }.values.any { it.size > 1 })
    }

    @Test fun hiddenTailChangesKeepShownAndOldTailHitRemovalUpdatesOrder() {
        val sameA = NativeChatRow(false, "Codex", "same hit")
        val sameB = sameA.copy()
        val hitTail = NativeChatRow(true, "You", "hit tail")
        val hiddenTail = NativeChatRow(false, "Codex", "plain")
        val feed = NativeChatFeed(
            token,
            NativeChatPayload(listOf(sameA, sameB, hitTail, hiddenTail), mapOf("subtitle" to "live"), emptyMap()),
        )
        assertNotSame(feed.rows[0], feed.rows[1])
        assertEquals(feed.rows[0], feed.rows[1])
        val state = NativeChatReaderState(feed.rows, feed.subtitle)
        state.applySearch("hit", 0, 0)
        val selected = state.shown
        assertEquals(3, selected.size)
        assertSame(feed.rows[0], selected[0])
        assertSame(feed.rows[1], selected[1])
        assertSame(feed.rows[2], selected[2])

        var revision = 0
        revision++
        assertTrue(
            feed.update(
                mapOf(
                    "token" to token,
                    "revision" to revision,
                    "subtitle" to "hidden append",
                    "start" to 3,
                    "append" to " still hidden",
                ),
            ),
        )
        assertEquals(3, feed.changedFrom)
        val appendPlan = state.applyRender(feed.rows, feed.subtitle, 0, -10, feed.changedFrom)
        assertSame(selected, state.shown)
        assertSame(selected, appendPlan.shown)
        assertMatchesFresh(state)

        revision++
        assertTrue(
            feed.update(
                mapOf(
                    "token" to token,
                    "revision" to revision,
                    "subtitle" to "hidden replace",
                    "start" to 3,
                    "delete" to 1,
                    "rows" to listOf(rowMap("another plain")),
                ),
            ),
        )
        assertEquals(3, feed.changedFrom)
        val replacePlan = state.applyRender(feed.rows, feed.subtitle, 0, -10, feed.changedFrom)
        assertSame(selected, state.shown)
        assertSame(selected, replacePlan.shown)
        assertMatchesFresh(state)

        val one = NativeChatRow(false, "Codex", "hit one")
        val two = NativeChatRow(true, "You", "hit two")
        val tailHit = NativeChatRow(false, "Codex", "hit tail")
        val removedFeed = NativeChatFeed(
            24,
            NativeChatPayload(listOf(one, two, tailHit), mapOf("subtitle" to "live"), emptyMap()),
        )
        val removedState = NativeChatReaderState(removedFeed.rows, removedFeed.subtitle)
        removedState.applySearch("hit", 0, 0)
        val beforeRemoval = removedState.shown
        assertEquals(3, beforeRemoval.size)
        assertSame(removedFeed.rows[2], beforeRemoval[2])
        assertTrue(
            removedFeed.update(
                mapOf(
                    "token" to 24,
                    "revision" to 1,
                    "subtitle" to "tail removed",
                    "start" to 2,
                    "delete" to 1,
                    "rows" to listOf(rowMap("plain")),
                ),
            ),
        )
        assertEquals(2, removedFeed.changedFrom)
        val afterRemoval = removedState.applyRender(
            removedFeed.rows,
            removedFeed.subtitle,
            1,
            -13,
            removedFeed.changedFrom,
        )
        assertMatchesFresh(removedState)
        assertEquals(2, removedState.shown.size)
        assertSame(beforeRemoval[0], removedState.shown[0])
        assertSame(beforeRemoval[1], removedState.shown[1])
        assertTrue(removedState.shown.none { it === tailHit })
        assertNotSame(beforeRemoval, removedState.shown)
        assertSame(removedState.shown, afterRemoval.shown)

        val replacedFeed = NativeChatFeed(
            25,
            NativeChatPayload(listOf(one, two, tailHit.copy()), mapOf("subtitle" to "live"), emptyMap()),
        )
        val replacedState = NativeChatReaderState(replacedFeed.rows, replacedFeed.subtitle)
        replacedState.applySearch("hit", 0, 0)
        val beforeReplace = replacedState.shown
        assertTrue(
            replacedFeed.update(
                mapOf(
                    "token" to 25,
                    "revision" to 1,
                    "subtitle" to "same hit replaced",
                    "start" to 2,
                    "delete" to 1,
                    "rows" to listOf(rowMap("hit tail")),
                ),
            ),
        )
        replacedState.applyRender(replacedFeed.rows, replacedFeed.subtitle, 2, -5, replacedFeed.changedFrom)
        assertMatchesFresh(replacedState)
        assertEquals(3, replacedState.shown.size)
        assertSame(beforeReplace[0], replacedState.shown[0])
        assertSame(beforeReplace[1], replacedState.shown[1])
        assertNotSame(beforeReplace[2], replacedState.shown[2])
        assertSame(replacedFeed.rows[2], replacedState.shown[2])
    }
}

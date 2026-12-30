package io.github.kouzakiumi.dsh_pocket.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatChromeAndRiskLogicTest {
    @Test fun welcomeEntranceStaggersOnlyFirstEightItemsWithinTheFirstAppearanceWindow() {
        assertEquals((0..7).map { it * 30 }, (0..7).map { welcomeEntranceDelay(it, 0) })
        assertEquals(210, welcomeEntranceDelay(7, 400))
        assertNull(welcomeEntranceDelay(8, 0))
        assertNull(welcomeEntranceDelay(0, 401))
    }

    @Test fun easeInOutCubicIsBoundedMonotoneAndSymmetric() {
        assertEquals(0f, chatEaseInOutCubic(0f), 0.0001f)
        assertEquals(1f, chatEaseInOutCubic(1f), 0.0001f)
        assertEquals(0.5f, chatEaseInOutCubic(0.5f), 0.0001f)
        assertEquals(0f, chatEaseInOutCubic(-1f), 0.0001f)
        assertEquals(1f, chatEaseInOutCubic(2f), 0.0001f)
        var previous = 0f
        for (i in 0..100) {
            val t = i / 100f
            val v = chatEaseInOutCubic(t)
            assertTrue(v >= previous)
            assertEquals(1f, v + chatEaseInOutCubic(1f - t), 0.0001f)
            previous = v
        }
    }

    @Test fun bottomVeilAlphaStopsFadeFromTransparentToSolid() {
        val stops = bottomVeilAlphaStops(0.25f)
        assertEquals(0f, stops.first().first, 0.0001f)
        assertEquals(0f, stops.first().second, 0.0001f)
        assertEquals(1f, stops.last().first, 0.0001f)
        assertEquals(1f, stops.last().second, 0.0001f)
        for (i in stops.indices) {
            val (pos, alpha) = stops[i]
            assertTrue(pos in 0f..1f && alpha in 0f..1f)
            if (i > 0) {
                assertTrue(pos >= stops[i - 1].first)
                assertTrue(alpha >= stops[i - 1].second)
            }
        }
        // Above the feather zone (positions >= 0.25) mask is fully solid.
        assertTrue(stops.filter { it.first >= 0.25f }.all { it.second == 1f })
        assertEquals(listOf(0f to 1f, 1f to 1f), bottomVeilAlphaStops(0f))

        assertEquals(0f, chatBottomSolidPx(5f, 12f), 0.001f)
        assertEquals(100f, chatBottomSolidPx(112f, 12f), 0.001f)
        assertEquals(20f, chatBottomFeatherPx(0f, 20f, 44f), 0.001f)
        assertEquals(32f, chatBottomFeatherPx(0.5f, 20f, 44f), 0.001f)
        assertEquals(44f, chatBottomFeatherPx(1f, 20f, 44f), 0.001f)
    }

    @Test fun topFadeAlphaStopsAreOpaqueAtTopAndTransparentAtBottom() {
        val stops = topFadeAlphaStops(0.5f)
        assertEquals(0f, stops.first().first, 0.0001f)
        assertEquals(1f, stops.first().second, 0.0001f)
        assertEquals(1f, stops.last().first, 0.0001f)
        assertEquals(0f, stops.last().second, 0.0001f)
        for (i in stops.indices) {
            val (pos, alpha) = stops[i]
            assertTrue(pos in 0f..1f && alpha in 0f..1f)
            if (i > 0) {
                assertTrue(pos >= stops[i - 1].first)
                assertTrue(alpha <= stops[i - 1].second)
            }
        }
        assertTrue(stops.filter { it.first <= 0.5f }.all { it.second == 1f })
    }

    @Test fun timelineEdgeMaskStopsInvertVeilAlphaForDstInFade() {
        val mask = timelineEdgeMaskStops(bottomVeilAlphaStops(0.25f))
        assertEquals(1f, mask.first().second, 0.0001f)
        assertEquals(0f, mask.last().second, 0.0001f)
        for (fraction in listOf(0f, 0.05f, 0.25f, 0.5f)) {
            val top = timelineEdgeMaskStops(topFadeAlphaStops(fraction))
            assertTrue(top.filter { it.first <= 1f - fraction }.all { it.second == 0f })
            if (fraction > 0f) assertEquals(1f, top.last().second, 0.0001f)
        }
    }

    @Test fun riskSilenceOnlyStoresRequestedIdsDeduplicatedAndSorted() {
        assertFalse(isRiskSilenced(null, "chat.allow-for-chat"))
        assertFalse(isRiskSilenced(emptyList(), "chat.allow-for-chat"))
        val once = nextSilencedRiskIds(null, "chat.allow-for-chat")
        assertEquals(listOf("chat.allow-for-chat"), once)
        assertTrue(isRiskSilenced(once, "chat.allow-for-chat"))
        val twice = nextSilencedRiskIds(once, "chat.allow-for-chat")
        assertEquals(listOf("chat.allow-for-chat"), twice)
        assertEquals(listOf("a", "chat.allow-for-chat", "z"), nextSilencedRiskIds(listOf("z", "a"), "chat.allow-for-chat"))
        assertTrue(isRiskSilenced(null, "other").not())
    }
}

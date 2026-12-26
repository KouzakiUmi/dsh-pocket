package io.github.kouzakiumi.dsh_pocket.nativeui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeChatScrollStateTest {
    private fun NativeChatScrollState.consume(
        token: Long,
        closed: Boolean = false,
        empty: Boolean = false,
        userScrolling: Boolean = false,
        follow: Boolean = true,
        atBottom: Boolean = false,
    ): Boolean = consumeBottom(token, closed, empty, userScrolling, follow, atBottom)

    @Test fun explicitJumpSurvivesLostFollowButRequiresListState() {
        val scroll = NativeChatScrollState()
        val token = scroll.armBottom(explicit = true)
        // An explicit jump to the end also applies while a search disables follow.
        assertTrue(scroll.consume(token, follow = false))

        val second = scroll.armBottom(explicit = true)
        assertFalse(scroll.consume(second, atBottom = true))
        val third = scroll.armBottom(explicit = true)
        assertFalse(scroll.consume(third, userScrolling = true))
        val fourth = scroll.armBottom(explicit = true)
        assertFalse(scroll.consume(fourth, closed = true))
        val fifth = scroll.armBottom(explicit = true)
        assertFalse(scroll.consume(fifth, empty = true))
    }

    @Test fun followBottomRequiresFollowAndOnlyRunsOnce() {
        val scroll = NativeChatScrollState()
        val token = scroll.armBottom(explicit = false)
        assertTrue(scroll.consume(token, follow = true))
        assertFalse(scroll.consume(token, follow = true))

        val lost = scroll.armBottom(explicit = false)
        assertFalse(scroll.consume(lost, follow = false))
    }

    @Test fun invalidationStopsStaleCallbackAfterSearchJumpScrollOrClose() {
        val scroll = NativeChatScrollState()
        for (reason in listOf("search", "jumpTop", "userScroll", "close")) {
            val token = scroll.armBottom(explicit = true)
            scroll.invalidate()
            assertFalse(reason, scroll.consume(token, follow = true))
        }
    }

    @Test fun staleCallbackDoesNotConsumeNewerPendingBottom() {
        val scroll = NativeChatScrollState()
        val first = scroll.armBottom(explicit = true)
        val second = scroll.armBottom(explicit = false)
        assertNotEquals(first, second)
        assertFalse(scroll.consume(first, follow = true))
        assertTrue(scroll.consume(second, follow = true))
        assertFalse(scroll.consume(second, follow = true))
    }

    @Test fun rearmingWithoutExplicitDropsTheExplicitFlag() {
        val scroll = NativeChatScrollState()
        scroll.armBottom(explicit = true)
        val token = scroll.armBottom(explicit = false)
        assertFalse(scroll.consume(token, follow = false))
    }
}

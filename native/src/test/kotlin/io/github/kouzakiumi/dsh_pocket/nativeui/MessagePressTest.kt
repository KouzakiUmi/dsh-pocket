package io.github.kouzakiumi.dsh_pocket.nativeui

import android.view.MotionEvent
import org.junit.Assert.assertEquals
import org.junit.Test

class MessagePressTest {
    private val queue = ArrayDeque<Runnable>()
    private val press = MessagePress { queue.addLast(it) }

    @Test fun postedClickUsesDownRevisionAndNextActivationUsesCurrentRevision() {
        press.handle(MotionEvent.ACTION_DOWN, 1) { true }
        val clicks = mutableListOf<Int>()
        press.handle(MotionEvent.ACTION_UP, 2) {
            queue.addLast { clicks.add(press.consume(2)) }
            true
        }
        while (queue.isNotEmpty()) queue.removeFirst().run()
        assertEquals(listOf(1), clicks)
        assertEquals(2, press.consume(2))
    }

    @Test fun dragWithoutClickReleasesBindingAndCannotClearTheNextGesture() {
        press.handle(MotionEvent.ACTION_DOWN, 1) { true }
        press.handle(MotionEvent.ACTION_UP, 1) { true }
        queue.removeFirst().run()
        assertEquals(2, press.consume(2))

        press.handle(MotionEvent.ACTION_DOWN, 2) { true }
        press.handle(MotionEvent.ACTION_UP, 2) { true }
        press.handle(MotionEvent.ACTION_DOWN, 2) { true }
        queue.removeFirst().run()
        assertEquals(2, press.consume(3))
    }

    @Test fun immediateAccessibleActionLeavesThePostedTapBoundToItsOriginalRevision() {
        val clicks = mutableListOf<Int>()
        press.handle(MotionEvent.ACTION_DOWN, 1) { true }
        press.handle(MotionEvent.ACTION_UP, 1) {
            queue.addLast { clicks.add(press.consume(2)) }
            true
        }
        press.nonTouch { clicks.add(press.consume(2)) }
        while (queue.isNotEmpty()) queue.removeFirst().run()
        assertEquals(listOf(2, 1), clicks)
    }

    @Test fun secondDownCannotRebindTheFirstPostedClick() {
        val clicks = mutableListOf<Int>()
        for (revision in 1..2) {
            press.handle(MotionEvent.ACTION_DOWN, revision) { true }
            press.handle(MotionEvent.ACTION_UP, revision) {
                queue.addLast { clicks.add(press.consume(2)) }
                true
            }
        }
        while (queue.isNotEmpty()) queue.removeFirst().run()
        assertEquals(listOf(1, 2), clicks)
        assertEquals(3, press.consume(3))
    }

    @Test fun cancellationAndSynchronousClickReleaseImmediately() {
        press.handle(MotionEvent.ACTION_DOWN, 1) { true }
        press.handle(MotionEvent.ACTION_CANCEL, 1) { true }
        assertEquals(2, press.consume(2))
        press.handle(MotionEvent.ACTION_DOWN, 2) { true }
        press.handle(MotionEvent.ACTION_UP, 2) {
            assertEquals(2, press.consume(2))
            true
        }
        assertEquals(3, press.consume(3))
    }
}

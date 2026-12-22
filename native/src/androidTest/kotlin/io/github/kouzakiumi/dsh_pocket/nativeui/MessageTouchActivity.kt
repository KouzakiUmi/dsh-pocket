@file:Suppress("DEPRECATION")

package io.github.kouzakiumi.dsh_pocket.nativeui

import android.app.Activity
import android.content.Intent
import android.os.SystemClock
import android.test.InstrumentationTestCase
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import junit.framework.Assert.assertEquals
import junit.framework.Assert.assertTrue

// Android queues a tap's performClick on the attached view's handler. A detached
// fixture would never run it, even for a valid tap.
class MessageTouchActivity : Activity()

internal fun InstrumentationTestCase.checkMessageTouch(
    root: View,
    target: View,
    calls: List<Pair<String, Map<String, Any>>>,
    method: String,
    refresh: (Int) -> Unit,
) {
    val intent = Intent(instrumentation.targetContext, MessageTouchActivity::class.java)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    val activity = instrumentation.startActivitySync(intent)
    try {
        instrumentation.runOnMainSync { activity.setContentView(root) }
        instrumentation.waitForIdleSync()
        fun gesture(
            end: Int,
            dragOut: Boolean = false,
            immediatelyAfter: () -> Unit = {},
            between: () -> Unit = {},
        ) {
            runTestOnUiThread {
                assertTrue(target.isShown && target.width > 0 && target.height > 0)
                val down = SystemClock.uptimeMillis()
                fun send(action: Int, y: Float = target.height / 2f) {
                    val event = MotionEvent.obtain(
                        down, SystemClock.uptimeMillis(), action, target.width / 2f, y, 0,
                    )
                    try {
                        assertTrue(target.dispatchTouchEvent(event))
                    } finally {
                        event.recycle()
                    }
                }
                send(MotionEvent.ACTION_DOWN)
                between()
                if (dragOut) {
                    val outside = -120f * target.resources.displayMetrics.density
                    send(MotionEvent.ACTION_MOVE, outside)
                    send(end, outside)
                } else {
                    send(end)
                }
                immediatelyAfter()
            }
            instrumentation.waitForIdleSync()
        }

        gesture(MotionEvent.ACTION_CANCEL)
        assertTrue(calls.isEmpty())
        gesture(MotionEvent.ACTION_UP) { refresh(2) }
        assertTrue("A stale tap must not act on the replacement", calls.isEmpty())
        gesture(MotionEvent.ACTION_UP)
        val expected = method to mapOf("revision" to 2)
        assertEquals(listOf(expected), calls)

        fun activateAfterRefresh(revision: Int) {
            refresh(revision)
            assertTrue(target.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null))
        }
        // Neither a completed tap nor a drag ending outside the button can
        // suppress an independent activation on the next model.
        runTestOnUiThread { activateAfterRefresh(3) }
        val third = method to mapOf("revision" to 3)
        assertEquals(listOf(expected, third), calls)
        gesture(MotionEvent.ACTION_UP, dragOut = true, immediatelyAfter = {
            assertEquals(listOf(expected, third), calls)
            activateAfterRefresh(4)
        })
        val fourth = method to mapOf("revision" to 4)
        assertEquals(listOf(expected, third, fourth), calls)
        gesture(MotionEvent.ACTION_CANCEL)
        runTestOnUiThread {
            assertTrue(target.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null))
        }
        assertEquals(listOf(expected, third, fourth, fourth), calls)
    } finally {
        instrumentation.runOnMainSync { activity.finish() }
    }
}

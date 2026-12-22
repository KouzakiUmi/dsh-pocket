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
    refresh: () -> Unit,
) {
    val intent = Intent(instrumentation.targetContext, MessageTouchActivity::class.java)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    val activity = instrumentation.startActivitySync(intent)
    try {
        instrumentation.runOnMainSync { activity.setContentView(root) }
        instrumentation.waitForIdleSync()
        fun gesture(end: Int, between: () -> Unit = {}) {
            runTestOnUiThread {
                assertTrue(target.isShown && target.width > 0 && target.height > 0)
                val down = SystemClock.uptimeMillis()
                fun send(action: Int) {
                    val event = MotionEvent.obtain(
                        down, SystemClock.uptimeMillis(), action, target.width / 2f, target.height / 2f, 0,
                    )
                    try {
                        assertTrue(target.dispatchTouchEvent(event))
                    } finally {
                        event.recycle()
                    }
                }
                send(MotionEvent.ACTION_DOWN)
                between()
                send(end)
            }
            instrumentation.waitForIdleSync()
        }

        gesture(MotionEvent.ACTION_CANCEL)
        assertTrue(calls.isEmpty())
        gesture(MotionEvent.ACTION_UP, refresh)
        assertTrue("A stale tap must not act on the replacement", calls.isEmpty())
        gesture(MotionEvent.ACTION_UP)
        val expected = method to mapOf("revision" to 2)
        assertEquals(listOf(expected), calls)

        gesture(MotionEvent.ACTION_CANCEL)
        assertEquals(listOf(expected), calls)
        runTestOnUiThread {
            assertTrue(target.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null))
        }
        assertEquals(listOf(expected, expected), calls)
    } finally {
        instrumentation.runOnMainSync { activity.finish() }
    }
}

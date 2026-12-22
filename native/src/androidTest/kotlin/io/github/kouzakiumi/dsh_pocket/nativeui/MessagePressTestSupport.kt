package io.github.kouzakiumi.dsh_pocket.nativeui

import android.os.SystemClock
import android.view.MotionEvent
import android.view.View

/** Simulate the parent intercepting a press after the underlying content changes. */
internal fun checkCancelledMessagePress(view: View, update: () -> Unit, checkRetired: () -> Unit) {
    val down = SystemClock.uptimeMillis()
    fun send(action: Int) {
        val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, view.width / 2f, view.height / 2f, 0)
        try {
            check(view.dispatchTouchEvent(event))
        } finally {
            event.recycle()
        }
    }
    send(MotionEvent.ACTION_DOWN)
    send(MotionEvent.ACTION_CANCEL)
    check(!view.isPressed)

    send(MotionEvent.ACTION_DOWN)
    update()
    checkRetired()
    send(MotionEvent.ACTION_CANCEL)
    check(!view.isPressed)
}

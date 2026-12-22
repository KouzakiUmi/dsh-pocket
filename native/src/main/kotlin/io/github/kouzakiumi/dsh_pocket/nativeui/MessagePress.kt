package io.github.kouzakiumi.dsh_pocket.nativeui

import android.view.MotionEvent

/** Bind a touch to the model shown on DOWN. Android may post performClick
 * during UP, so enqueue cleanup behind that click, even when a drag or long
 * press produced no click. Keyboard and accessibility need no grace period. */
internal class MessagePress(private val enqueue: (Runnable) -> Unit) {
    private class Press(val revision: Int)
    private var pressed: Press? = null
    // A second DOWN can arrive before Android delivers the first tap.
    private val released = ArrayDeque<Press>()

    fun handle(action: Int, revision: Int, dispatch: () -> Boolean): Boolean {
        when (action) {
            MotionEvent.ACTION_DOWN -> pressed = Press(revision)
            MotionEvent.ACTION_CANCEL -> pressed = null
        }
        val handled = dispatch()
        if (action == MotionEvent.ACTION_UP) finish()
        return handled
    }

    private fun finish() {
        val tap = pressed ?: return
        pressed = null
        released.addLast(tap)
        enqueue { released.remove(tap) }
    }

    // Accessibility and key actions may run synchronously before a touch
    // click or its cleanup gets a turn on the UI thread.
    private var independent = false

    fun nonTouch(dispatch: () -> Boolean): Boolean {
        val previous = independent
        independent = true
        return try {
            dispatch()
        } finally {
            independent = previous
        }
    }

    fun consume(current: Int): Int {
        if (independent) return current
        released.removeFirstOrNull()?.let { return it.revision }
        val revision = pressed?.revision ?: current
        pressed = null
        return revision
    }
}

package io.github.kouzakiumi.dsh_pocket.notify

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationActionsTest {
    private class Listener : NotificationActions.Listener {
        val received = mutableListOf<String>()
        override fun dispatch(action: Map<String, Any?>) = received.add(action.getValue("id") as String)
        override fun stop(host: String, sessionId: String) = received.add("$host/$sessionId")
    }

    @Test fun detachCanOnlyReleaseItsOwnNotificationButtonsAndTapsAreNeverReplayed() {
        val old = Listener()
        val active = Listener()
        val buttons = NotificationActions
        assertFalse(buttons.dispatchAction(mapOf("id" to "missing")))
        assertFalse(buttons.emitLiveStop("host", "missing"))
        try {
            buttons.attach(old)
            assertTrue(buttons.dispatchAction(mapOf("id" to "old")))
            buttons.attach(active)
            buttons.detach(old)
            assertFalse(buttons.active(old))
            assertTrue(buttons.active(active))
            assertTrue(buttons.dispatchAction(mapOf("id" to "new")))
            assertTrue(buttons.emitLiveStop("host", "session"))
            assertEquals(listOf("old"), old.received)
            assertEquals(listOf("new", "host/session"), active.received)
        } finally {
            buttons.detach(active)
            buttons.detach(old)
        }
        assertFalse(buttons.dispatchAction(mapOf("id" to "after")))
        assertFalse(buttons.emitLiveStop("host", "after"))
    }
}

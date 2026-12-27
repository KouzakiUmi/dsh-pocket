package io.github.kouzakiumi.dsh_pocket.settings

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class PluginRemovalTest {
    private data class Connection(val name: String)

    @Test fun onlyTheFullFourSecondWindowCanReleaseOneConfirmedRemoval(): Unit = runBlocking {
        val owner = Connection("office")
        val window = PluginRemovalWindow(owner)
        val timer = CompletableDeferred<Unit>()
        val waiting = async(start = CoroutineStart.UNDISPATCHED) {
            window.awaitExpiry({ window.owns(owner) }) { duration ->
                assertEquals(4_000L, duration)
                timer.await()
            }
        }
        assertFalse(waiting.isCompleted)
        timer.complete(Unit)
        assertEquals(RemovalDecision.Expired, waiting.await())
        assertNull(window.undo())
        assertNull(window.invalidate())
        assertNull(window.awaitExpiry({ true }) {})
    }

    @Test fun undoAndDisposalCloseTheWindowEvenWhenTheTimerIsAlreadyQueued(): Unit = runBlocking {
        for (undo in listOf(true, false)) {
            val window = PluginRemovalWindow(Any())
            val result = window.awaitExpiry({ true }) {
                if (undo) assertEquals(RemovalDecision.Undo, window.undo())
                else assertEquals(RemovalDecision.Invalidated, window.invalidate())
            }
            assertNull(result)
            assertNull(window.undo())
        }
    }

    @Test fun aReconnectedHostAndRevokedPermissionsCannotConsumeTheOriginalPlan(): Unit = runBlocking {
        val owner = Connection("office")
        val window = PluginRemovalWindow(owner)
        var live = owner
        val result = window.awaitExpiry({ window.owns(live) }) { live = owner.copy() }
        assertEquals(owner, live)
        assertEquals(RemovalDecision.Invalidated, result)
        assertNull(window.awaitExpiry({ true }) {})
        var allowed = true
        val next = PluginRemovalWindow(owner)
        assertEquals(RemovalDecision.Invalidated, next.awaitExpiry({ allowed }) { allowed = false })
        assertEquals(RemovalDecision.Invalidated, PluginRemovalWindow(owner).awaitExpiry({ false }) {
            fail("No timer for revoked consent")
        })
    }

    @Test fun navigationCancelsTheTimerWithoutExpiringIt(): Unit = runBlocking {
        val wait = CompletableDeferred<Unit>()
        var sent = false
        val window = PluginRemovalWindow(Any())
        val task = async(start = CoroutineStart.UNDISPATCHED) {
            sent = window.awaitExpiry({ true }) { wait.await() } == RemovalDecision.Expired
        }
        task.cancelAndJoin()
        wait.complete(Unit)
        assertFalse(sent)
    }
}

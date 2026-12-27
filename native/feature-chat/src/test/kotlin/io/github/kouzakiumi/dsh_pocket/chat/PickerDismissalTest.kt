package io.github.kouzakiumi.dsh_pocket.chat

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PickerDismissalTest {
    @Test fun anEffortCloseWaitsForConfirmationAndSettlementAndDismissesOnlyOnce() = runBlocking {
        val dismissed = CompletableDeferred<Unit>()
        var calls = 0
        val picker = PickerDismissal(this, animate = true) { calls++; dismissed.complete(Unit) }
        val confirmed = picker.afterEffort()
        assertFalse(dismissed.isCompleted)
        confirmed()
        yield()
        assertFalse(dismissed.isCompleted)
        withTimeout(3000) { dismissed.await() }
        picker.close()
        assertEquals(1, calls)
    }

    @Test fun anotherPressSupersedesAPendingCloseBeforeOrAfterTheReply() = runBlocking {
        var calls = 0
        coroutineScope {
            val picker = PickerDismissal(this, animate = true) { calls++ }
            val confirmed = picker.afterEffort()
            picker.interrupt()
            confirmed()
            val next = picker.afterEffort()
            next()
            yield()
            picker.interrupt()
        }
        assertEquals(0, calls)
    }

    @Test fun aCardClosesExactlyOnceEvenIfTheEffortReplyArrivesLater() = runBlocking {
        var calls = 0
        coroutineScope {
            val picker = PickerDismissal(this, animate = false) { calls++ }
            val confirmed = picker.afterEffort()
            picker.close()
            confirmed()
        }
        assertEquals(1, calls)
    }

    @Test fun duplicateWindowSizesUseRestoreAndSplitRoutesRemainUnselected() {
        val window = PersonalWindow(272_000, choices = listOf(WindowChoice("extended", 1_000_000),
            WindowChoice("fixed", 272_000), WindowChoice("default", 272_000)), current = "fixed")
        assertEquals(listOf("default", "extended"), window.capacities.map { it.id })
        assertTrue(window.selected(window.capacities.first()))
        assertTrue(window.copy(current = "272000").selected(window.capacities.first()))
        assertFalse(window.copy(current = "split").selected(window.capacities.first()))
        assertEquals(listOf("272K", "1M", "123456"), listOf(272_000, 1_000_000, 123_456).map(::windowNumber))
    }
}

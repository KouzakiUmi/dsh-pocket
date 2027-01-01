package io.github.kouzakiumi.dsh_pocket.runtime

import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.channels.FileChannel
import java.nio.channels.OverlappingFileLockException
import java.nio.file.StandardOpenOption.*

class RootRestartHandoffTest {
    private var time = 100L
    private val gate = RootRestartHandoff<Any> { time }
    private val source = Any()
    private val op = RootRestartHandoff.Request(null, true, false)
    private fun arm() = requireNotNull(gate.arm("run-A", source, op))
    private fun settle(code: Int = 0, clean: Boolean = true, expected: Boolean = true, failed: Boolean = false) =
        gate.settle("run-A", source, expected, code, clean, failed)

    @Test fun slowCleanExitSurvivesTheOldFlutterTimeoutAndStartsExactlyOnce() {
        val t = arm(); time += 8_000; assertFalse(gate.expire(t))
        time += 20_001; assertSame(t, arm()); assertEquals(op, t.request)
        assertEquals(RootRestartHandoff.Result.LAUNCH, settle())
        assertEquals(RootRestartHandoff.Result.STALE, settle()); assertNull(gate.pending)
    }
    @Test fun duplicateDifferentModeOrOwnerCannotReplacePendingRestart() {
        val t = arm(); assertSame(t, arm())
        assertNull(gate.arm("run-A", source, op.copy(mode="safe")))
        assertNull(gate.arm("run-B", source, op)); assertNull(gate.arm("run-A", Any(), op))
        assertEquals(RootRestartHandoff.Result.STALE, gate.settle("run-B", source, true, 0, true, false))
        assertEquals(RootRestartHandoff.Result.STALE, gate.settle("run-A", Any(), true, 0, true, false))
        assertSame(t, gate.pending)
    }
    @Test fun timeoutNeverMeansOwnershipReleasedEvenIfTimerWasDelayedBySleep() {
        var t = arm(); time = t.deadline; assertEquals(RootRestartHandoff.Result.EXPIRED, settle())
        t = arm(); time = t.deadline; assertTrue(gate.expire(t)); assertEquals(RootRestartHandoff.Result.STALE, settle()); assertNull(gate.pending)
    }
    @Test fun manualStopOrResetCancelsEvenIfOldWaitersArriveAfterNewRequest() {
        val t = arm(); gate.cancel(); assertEquals(RootRestartHandoff.Result.STALE, settle())
        time += 1; val t2 = arm(); time = t.deadline; assertFalse(gate.expire(t)); assertSame(t2, gate.pending)
    }
    @Test fun unconfirmedMarkersAndUnexpectedExitsAreNotRestartAuthority() {
        for ((code, clean, expected, failed) in listOf(
            Exit(69,false,true,false), Exit(70,true,true,false), Exit(74,true,true,false),
            Exit(0,false,true,false), Exit(0,true,false,false), Exit(0,true,true,true))) {
            arm(); assertEquals(RootRestartHandoff.Result.BLOCKED,settle(code,clean,expected,failed)); assertNull(gate.pending)
        }
    }
    private data class Exit(val code:Int,val clean:Boolean,val expected:Boolean,val failed:Boolean)

    @Test fun aStalledWriterCannotHideARealRootExitButOrdinaryUidSweepIsAwaited() {
        var joins = 0
        beforeReportingExit(true) { fail("an exited Root supervisor must not wait for its old writer") }
        beforeReportingExit(false) { joins++ }
        assertEquals(1, joins)
    }

    @Test fun anInterruptedWaitDoesNotCompleteTheStopWhileTheProcessIsStillAlive() {
        val p=ProcessBuilder("/bin/sh", "-c", "read x; exit 7").start()
        try {
            val entered=java.util.concurrent.CountDownLatch(1)
            var status:Int? = null
            val waiter=kotlin.concurrent.thread { entered.countDown(); status=waitForRealExit(p) }
            assertTrue(entered.await(3,java.util.concurrent.TimeUnit.SECONDS));waiter.interrupt()
            waiter.join(80);assertTrue(p.isAlive);assertTrue(waiter.isAlive)
            p.outputStream.close();waiter.join(3000);assertFalse(waiter.isAlive);assertEquals(7,status)
        } finally { if(p.isAlive)p.destroyForcibly() }
    }

    @Test fun coldLaunchRechecksOnlyPresentMarkersEveryFiveSecondsForAtMostTwentySeconds() {
        val absent = PersonalRootSession.Companion.MarkerState.ABSENT
        val present = PersonalRootSession.Companion.MarkerState.PRESENT
        val unknown = PersonalRootSession.Companion.MarkerState.UNKNOWN
        for (initial in listOf(absent, unknown)) {
            assertEquals(initial, checkPreviousRootSession({ initial }) { fail("unexpected retry") })
        }
        for ((retries, result) in listOf(1 to absent, 2 to unknown, 3 to absent, 4 to absent, 4 to present)) {
            val states = (List(retries) { present } + result).iterator()
            val delays = mutableListOf<Long>()
            assertEquals(result, checkPreviousRootSession(states::next) { delays.add(it) })
            assertEquals(List(retries) { 5_000L }, delays)
            assertFalse(states.hasNext())
        }
    }

    @Test fun reviewRequiresAnObservedReservationToDisappearAndNeverTreatsUnknownAsIdle() {
        val r = RootMarkerReview()
        val absent = PersonalRootSession.Companion.MarkerState.ABSENT
        val present = PersonalRootSession.Companion.MarkerState.PRESENT
        val unknown = PersonalRootSession.Companion.MarkerState.UNKNOWN
        r.begin(unknown); assertFalse(r.recheck(absent)); assertFalse(r.recheck(unknown))
        r.begin(absent); assertFalse(r.recheck(absent)); assertFalse(r.recheck(present)); assertFalse(r.recheck(unknown)); assertTrue(r.recheck(absent))
        r.begin(present); assertFalse(r.recheck(present)); assertTrue(r.recheck(absent))
    }

    @Test fun realTemporaryMarkerAndHeldKernelLockAreNeverClearedByRestart() {
        val d=Files.createTempDirectory("go-restart-jvm-"); val lock=d.resolve("engine.lock");val marker=d.resolve("personal-root-session.active")
        try {
            Files.write(marker,"fixture".toByteArray()); FileChannel.open(lock,CREATE,WRITE).use { ch->ch.lock().use {
                val inode=Files.getAttribute(lock,"unix:ino"); arm()
                try { PersonalRootSession.requireIdle(d.toFile());fail("existing reservation must block") } catch (_:IllegalStateException) {}
                assertEquals(RootRestartHandoff.Result.BLOCKED,settle(0,false)); assertTrue(Files.exists(marker))
                FileChannel.open(lock,WRITE).use { other -> try { other.tryLock();fail("lock still held") } catch (_:OverlappingFileLockException) {} }
                assertEquals(inode,Files.getAttribute(lock,"unix:ino"))
            } }
            Files.delete(marker); PersonalRootSession.requireIdle(d.toFile()); Files.createSymbolicLink(marker,d.resolve("missing"))
            try { PersonalRootSession.requireIdle(d.toFile());fail("dangling marker is not absence") } catch (_:IllegalStateException) {}
            assertTrue(Files.exists(marker,LinkOption.NOFOLLOW_LINKS))
        } finally { Files.deleteIfExists(marker);Files.deleteIfExists(lock);Files.deleteIfExists(d) }
    }
}

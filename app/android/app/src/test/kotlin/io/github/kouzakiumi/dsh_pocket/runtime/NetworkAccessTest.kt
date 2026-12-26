package io.github.kouzakiumi.dsh_pocket.runtime

import io.github.kouzakiumi.dsh_pocket.core.platform.background.NetworkAccess
import org.junit.Assert.*
import org.junit.Test

class NetworkAccessTest {
    @Test fun logsOnlyChanges() {
        val access = NetworkAccess().apply { setRun(1) }
        val watch = checkNotNull(access.startWatch())
        // The first report after registering is usually "not blocked": nothing to say.
        assertNull(access.onBlocked(watch, nowBlocked = false, inForeground = true))
        assertFalse(access.snapshot().isBlocked)

        val cut = access.onBlocked(watch, nowBlocked = true, inForeground = false)
        assertNotNull(cut)
        assertTrue(cut!!.contains("blocked this app's network"))
        assertTrue(cut.contains("app in background"))
        assertTrue(access.snapshot().isBlocked)
        // Repeated reports (another network, a capability change) stay quiet.
        assertNull(access.onBlocked(watch, nowBlocked = true, inForeground = false))

        val back = access.onBlocked(watch, nowBlocked = false, inForeground = true)
        assertNotNull(back)
        assertTrue(back!!.contains("lifted"))
        assertTrue(back.contains("app in foreground"))
        assertFalse(access.snapshot().isBlocked)
    }

    @Test fun keepsWhenTheLatestBlockStartedAfterItLifts() {
        val access = NetworkAccess().apply { setRun(1) }
        val watch = checkNotNull(access.startWatch())
        assertNull(access.snapshot().blockedAt)
        access.onBlocked(watch, nowBlocked = true, inForeground = false, now = 1_000)
        access.onBlocked(watch, nowBlocked = true, inForeground = false, now = 2_000)
        assertEquals(1_000L, access.snapshot().blockedAt)
        access.onBlocked(watch, nowBlocked = false, inForeground = true, now = 3_000)
        assertEquals(1_000L, access.snapshot().blockedAt)
        access.onBlocked(watch, nowBlocked = true, inForeground = false, now = 4_000)
        assertEquals(4_000L, access.snapshot().blockedAt)
        assertTrue(access.reset(watch))
        assertNull(access.snapshot().blockedAt)
    }

    @Test fun resetForgetsSilently() {
        val access = NetworkAccess().apply { setRun(1) }
        val watch = checkNotNull(access.startWatch())
        access.onBlocked(watch, nowBlocked = true, inForeground = false)
        access.reset(watch)
        assertFalse(access.snapshot().isBlocked)
        // A new run starts clean: the next block is news again.
        val restartedWatch = checkNotNull(access.startWatch())
        assertNotNull(access.onBlocked(restartedWatch, nowBlocked = true, inForeground = false))
    }

    @Test fun callbackAlreadyDispatchedBeforeRetirementCannotRestoreBlockedState() {
        val access = NetworkAccess().apply { setRun(1) }
        val old = checkNotNull(access.startWatch())
        // The callback owns its registration even if invocation/enqueue resumes later.
        val lateCallback = { access.onBlocked(old, true, false, 1000) }
        access.reset(old)
        assertNull(lateCallback())
        assertFalse(access.snapshot().isBlocked)
        assertNull(access.snapshot().blockedAt)
        assertFalse(access.isCurrent(old))
    }

    @Test fun oldCallbackAndOldRetirementCannotMutateTheReplacementWatch() {
        val access = NetworkAccess().apply { setRun(1) }
        val old = checkNotNull(access.startWatch())
        access.onBlocked(old, true, false, 1000)
        val current = checkNotNull(access.startWatch())
        assertFalse(access.snapshot().isBlocked)
        assertNull(access.snapshot().blockedAt)
        access.onBlocked(current, true, true, 2000)
        assertNull(access.onBlocked(old, false, false, 3000))
        assertNull(access.onBlocked(old, true, false, 4000))
        access.reset(old)
        assertTrue(access.snapshot().isBlocked)
        assertEquals(2000L, access.snapshot().blockedAt)
        assertFalse(access.isCurrent(old))
        assertTrue(access.isCurrent(current))
        assertNotNull(access.onBlocked(current, false, true, 5000))
        assertFalse(access.snapshot().isBlocked)
    }

    @Test fun registrationFailureRetiresCallbacksAndLaterRegistrationStillWorks() {
        val access = NetworkAccess().apply { setRun(1) }
        val failed = checkNotNull(access.startWatch())
        access.reset(failed)
        assertFalse(access.isCurrent(failed))
        assertNull(access.onBlocked(failed, true, false, 1000))
        val current = checkNotNull(access.startWatch())
        assertTrue(access.isCurrent(current))
        assertNotNull(access.onBlocked(current, true, false, 2000))
        assertEquals(2000L, access.snapshot().blockedAt)
    }

    @Test fun policyLineNamesEachSetting() {
        assertEquals(
            "[dsh-app] background policy: battery optimization on, data saver off, notifications on",
            NetworkAccess.policyLine(batteryExempt = false, dataSaverStatus = 1, notifications = true),
        )
        assertEquals(
            "[dsh-app] background policy: battery optimization off, data saver on, notifications off",
            NetworkAccess.policyLine(batteryExempt = true, dataSaverStatus = 3, notifications = false),
        )
        assertTrue(NetworkAccess.policyLine(true, 2, true).contains("data saver on, app exempt"))
        assertTrue(NetworkAccess.policyLine(true, 0, true).contains("data saver unknown"))
    }
}

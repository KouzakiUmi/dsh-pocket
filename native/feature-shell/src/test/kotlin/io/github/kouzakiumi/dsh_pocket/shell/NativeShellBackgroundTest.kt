package io.github.kouzakiumi.dsh_pocket.shell

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeShellBackgroundTest {
    @Test fun serviceStartsOnlyForAConnectedHiddenShell() {
        assertFalse(NativeShellBackgroundPolicy.serviceNeeded(connected = false, activityVisible = false))
        assertFalse(NativeShellBackgroundPolicy.serviceNeeded(connected = true, activityVisible = true))
        assertTrue(NativeShellBackgroundPolicy.serviceNeeded(connected = true, activityVisible = false))
    }

    @Test fun wakeLockRequiresHiddenConnectedShellAndActiveWork() {
        assertFalse(
            NativeShellBackgroundPolicy.wakeLockNeeded(
                connected = true,
                activityVisible = true,
                workActive = true,
            ),
        )
        assertFalse(
            NativeShellBackgroundPolicy.wakeLockNeeded(
                connected = true,
                activityVisible = false,
                workActive = false,
            ),
        )
        assertTrue(
            NativeShellBackgroundPolicy.wakeLockNeeded(
                connected = true,
                activityVisible = false,
                workActive = true,
            ),
        )
    }

    @Test fun keepSessionRequiresStoppedActivityAndNoExplicitRouteLeave() {
        assertTrue(shouldKeepSessionOnStop(activityStarted = false, routeLeaving = false))
        assertFalse(shouldKeepSessionOnStop(activityStarted = true, routeLeaving = false))
        assertFalse(shouldKeepSessionOnStop(activityStarted = false, routeLeaving = true))
        assertFalse(shouldKeepSessionOnStop(activityStarted = true, routeLeaving = true))
    }

    @Test fun serviceStateDeduplicatesPendingStartAndStopsPendingRequest() {
        val state = NativeShellServiceState()
        assertEquals(NativeShellServiceAction.NONE, state.onStart())
        assertEquals(NativeShellServiceAction.START_FOREGROUND, state.onActivityVisible(false))
        assertTrue(state.startRequested)
        // Duplicate hide/start calls before onStartCommand do not issue a second startForegroundService.
        assertEquals(NativeShellServiceAction.NONE, state.onActivityVisible(false))
        assertEquals(NativeShellServiceAction.NONE, state.onStart())

        // Returning to foreground cancels the pending start and clears startRequested.
        assertEquals(NativeShellServiceAction.STOP_SERVICE, state.onActivityVisible(true))
        assertFalse(state.startRequested)
        assertFalse(state.running)

        // If the stale onStartCommand still arrives later, it must not remain running.
        assertFalse(state.onServiceStarted())
        assertFalse(state.running)

        // Rapid hide again is not wedged after stopService cleared startRequested.
        assertEquals(NativeShellServiceAction.START_FOREGROUND, state.onActivityVisible(false))
        assertTrue(state.onServiceStarted())
        assertTrue(state.running)
        assertEquals(NativeShellServiceAction.STOP_SELF, state.onActivityVisible(true))
        assertEquals(NativeShellServiceAction.NONE, state.onServiceDestroyed())
        assertFalse(state.running)

        // Rapid hide before the previous stopSelf() completes restarts cleanly in onDestroy().
        assertEquals(NativeShellServiceAction.START_FOREGROUND, state.onActivityVisible(false))
        assertTrue(state.onServiceStarted())
        assertEquals(NativeShellServiceAction.STOP_SELF, state.onActivityVisible(true))
        assertEquals(NativeShellServiceAction.NONE, state.onActivityVisible(false))
        assertEquals(NativeShellServiceAction.START_FOREGROUND, state.onServiceDestroyed())
        assertTrue(state.startRequested)
        assertFalse(state.running)
    }

    @Test fun disconnectClearsWorkAndStopsRunningOrPendingService() {
        val state = NativeShellServiceState()
        state.onStart()
        state.onWorkActive(true)
        assertEquals(NativeShellServiceAction.START_FOREGROUND, state.onActivityVisible(false))
        assertTrue(state.wakeLockNeeded())

        // Disconnect while start is still pending.
        assertEquals(NativeShellServiceAction.STOP_SERVICE, state.onStop())
        assertFalse(state.connected)
        assertFalse(state.workActive)
        assertFalse(state.wakeLockNeeded())
        assertFalse(state.onServiceStarted())

        // Start failure resets pending state cleanly for future background transitions.
        state.onStart()
        assertEquals(NativeShellServiceAction.START_FOREGROUND, state.onActivityVisible(false))
        state.onStartFailed()
        assertFalse(state.startRequested)
        assertFalse(state.running)
        assertEquals(NativeShellServiceAction.START_FOREGROUND, state.onActivityVisible(false))
    }

    @Test fun backgroundWorkChangesUpdateWakeLockDemand() {
        val state = NativeShellServiceState()
        state.onStart()
        state.onActivityVisible(false)
        state.onServiceStarted()
        assertFalse(state.wakeLockNeeded())

        state.onWorkActive(true)
        assertTrue(state.wakeLockNeeded())
        state.onWorkActive(false)
        assertFalse(state.wakeLockNeeded())
    }
}

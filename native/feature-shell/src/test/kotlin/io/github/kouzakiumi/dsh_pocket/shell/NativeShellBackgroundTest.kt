package io.github.kouzakiumi.dsh_pocket.shell

import io.github.kouzakiumi.dsh_pocket.nativeclient.NativeTransportRetry
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeShellBackgroundTest {
    @Test fun backgroundGuideListsOtherBrandsAndKeepsAuthorizationSeparateFromAWorkingSignal() {
        val s = L10n.forTag("en")
        assertEquals(5, batteryGuides(s, "Pocket", null).size)
        val honor = batteryGuides(s, "Pocket", "honor")
        assertEquals(4, honor.size)
        assertTrue(honor.none { it.first == s.brandHuaweiOs })
        assertTrue(honor.all { "Pocket" in it.second })
        assertEquals(s.pluginsSamsungBatteryPath("Pocket"), AccessItem.vendorBackground.path(s, "samsung", "Pocket"))
        val active = LocalProtection(mapOf("supported" to true, "audioActive" to true,
            "locationEnabled" to true, "locationAuthorization" to "authorizedWhenInUse"))
        assertEquals(RemoteLocation.Foreground, active.permission)
        assertEquals(s.backgroundProtectionAudioActive + " · " + s.androidBackgroundProtectionNeedsAlways,
            active.description(s, active.permission))
        assertEquals(s.backgroundProtectionOff, LocalProtection(emptyMap()).description(s, null))
        assertEquals(s.backgroundProtectionReady,
            LocalProtection(mapOf("audioEnabled" to true)).description(s, null))
    }

    @Test fun remoteProtectionBalancesOnlyRealVisibilityChangesAndRetiresBeforeLastStop() {
        val events = mutableListOf<String>()
        val service = object : RemoteProtectionHost {
            override fun active(enabled: Boolean) { events += "connected=$enabled" }
            override fun visible(started: Boolean) { events += "started=$started" }
            override fun work(running: Boolean) = error("unexpected work")
            override fun preferences(audio: Boolean, location: Boolean) = error("unexpected change")
            override fun location() = RemoteLocation.Unknown
        }
        val login = RemoteProtectionBinding(service)
        listOf(false, true, true, false, false, true).forEach(login::visible)
        login.close()
        login.close()
        login.visible(true)
        assertEquals(listOf("connected=true", "started=true", "started=false", "started=true",
            "connected=false", "started=false"), events)
    }

    @Test fun openingSystemSettingsNeverCountsAsGrantingBackgroundLocation() {
        assertEquals(LocationAction.Request, RemoteLocation.Unknown.action(false, false))
        assertEquals(LocationAction.Request, RemoteLocation.Unknown.action(true, true))
        assertEquals(LocationAction.Details, RemoteLocation.Unknown.action(true, false))
        assertEquals(LocationAction.Details, RemoteLocation.Foreground.action(false, false))
        assertEquals(LocationAction.System, RemoteLocation.Disabled.action(false, false))
        assertEquals(LocationAction.Enable, RemoteLocation.Ready.action(false, false))
    }

    @Test fun backgroundRetryRequiresANewRecordInsideTheKeptSessionWindow() {
        val notice = BackgroundTransportNotice()
        val previous = NativeTransportRetry(4, 100)
        val retry = NativeTransportRetry(5, 101)
        notice.resume(retry, 102)
        assertNull(notice.pending)
        notice.hide(false, previous, 100) // Navigating away pauses the chat.
        notice.resume(retry, 102)
        assertNull(notice.pending)
        for (ignored in listOf(null, previous, retry.copy(time = 99), retry.copy(time = 103))) {
            notice.hide(true, previous, 100)
            notice.resume(ignored, 102)
            assertNull(notice.pending)
            notice.resume(retry, 102) // A late frame cannot revive an already consumed window.
            assertNull(notice.pending)
        }
        notice.hide(true, previous, 100)
        notice.resume(retry, 101)
        assertSame(retry, notice.pending)
    }

    @Test fun networkRestrictionRequiresTheSameRunAndCurrentKeptWindow() {
        val notice = BackgroundTransportNotice()
        fun engine() = ManagedEngineRun("http://127.0.0.1:2323", "fixture") { true }
        val local = engine()
        val retry = NativeTransportRetry(1, 101)
        notice.hide(true, null, 100, local)
        notice.resume(retry, 110, engine()) // Even a reused endpoint belongs to a new process.
        assertNull(notice.checking)
        assertSame(retry, notice.pending)
        notice.hide(true, null, 100, local)
        notice.resume(retry, 110, local)
        val first = checkNotNull(notice.checking)
        notice.hide(true, null, 100, local)
        notice.resume(retry, 110, local)
        notice.checked(first, 101)
        notice.checked(checkNotNull(notice.checking), 99)
        assertNull(notice.restrictedAt)
        assertSame(retry, notice.pending)
        notice.hide(true, null, 200, local)
        notice.resume(null, 210, local)
        notice.checked(checkNotNull(notice.checking), 204)
        assertEquals(204L, notice.restrictedAt)
        notice.presented(204L)
        notice.dismiss(204L)
        assertNull(notice.restrictedAt)
    }

    @Test fun retriesHiddenByServiceFailuresDoNotConsumeTheDisplayLimit() {
        val notice = BackgroundTransportNotice()
        val first = NativeTransportRetry(1, 100)
        val second = NativeTransportRetry(2, 200)
        val third = NativeTransportRetry(3, 300)
        // Neither of the first two returns composed the retry row.
        notice.hide(true, null, 100)
        notice.resume(first, 150)
        notice.hide(true, first, 200)
        notice.resume(second, 250)
        notice.presented(first) // A stale presentation cannot consume the current notice.
        notice.hide(true, second, 300)
        notice.resume(third, 350)
        assertSame(third, notice.pending)
        notice.presented(third)
        notice.hide(true, third, 400)
        val fourth = NativeTransportRetry(4, 400)
        notice.resume(fourth, 450)
        assertSame(fourth, notice.pending)
    }

    @Test fun oldDismissalCannotHideANewRetryAndEachSelectedChatShowsAtMostTwoHints() {
        val notice = BackgroundTransportNotice()
        val first = NativeTransportRetry(1, 100)
        val second = NativeTransportRetry(2, 200)
        val third = NativeTransportRetry(3, 300)
        notice.hide(true, null, 100)
        notice.resume(first, 150)
        assertSame(first, notice.pending)
        notice.presented(first)
        notice.presented(first) // Recomposition of the same row.
        notice.dismiss(first)
        assertNull(notice.pending)
        notice.hide(true, first, 200)
        notice.resume(second, 250)
        notice.dismiss(first)
        assertSame(second, notice.pending)
        notice.presented(second)
        notice.hide(true, second, 300)
        notice.resume(third, 350)
        assertNull(notice.pending)

        val replacement = BackgroundTransportNotice()
        replacement.hide(true, null, 300)
        replacement.resume(third, 350)
        assertSame(third, replacement.pending)
    }

    @Test fun serviceStartsOnlyForAConnectedHiddenShell() {
        assertFalse(NativeShellBackgroundPolicy.serviceNeeded(connected = false, activityVisible = false))
        assertFalse(NativeShellBackgroundPolicy.serviceNeeded(connected = true, activityVisible = true))
        assertTrue(NativeShellBackgroundPolicy.serviceNeeded(connected = true, activityVisible = false))
    }

    @Test fun homeDuringManagedWorkKeepsTheEngineAsSoleForegroundService() {
        val state = NativeShellServiceState()
        state.onActivityVisible(true, engineRunning = true)
        assertEquals(NativeShellServiceAction.NONE, state.onStart())
        state.onWorkActive(true)
        repeat(2) {
            assertEquals(NativeShellServiceAction.NONE, state.onActivityVisible(false, engineRunning = true))
            assertFalse(state.activityVisible)
            assertTrue(state.connected)
            assertTrue(state.workActive)
            assertFalse(state.serviceNeeded())
            assertFalse(state.wakeLockNeeded())
            assertNull(state.pendingStart)
            assertEquals(NativeShellServiceAction.NONE, state.onActivityVisible(true, engineRunning = true))
        }
    }

    @Test fun aLiveLoginCanLoseAndRegainEngineProtectionWhileStillHidden() {
        val state = NativeShellServiceState()
        state.onActivityVisible(false, engineRunning = true)
        assertEquals(NativeShellServiceAction.NONE, state.onStart())
        state.onWorkActive(true)
        assertEquals(NativeShellServiceAction.START_FOREGROUND, state.onActivityVisible(false, engineRunning = false))
        val first = checkNotNull(state.pendingStart)
        assertTrue(state.wakeLockNeeded())
        assertEquals(NativeShellServiceAction.NONE, state.onActivityVisible(false, engineRunning = true))
        assertFalse(state.onServiceStarted(first))
        assertFalse(state.wakeLockNeeded())
        assertEquals(NativeShellServiceAction.START_FOREGROUND, state.onActivityVisible(false, engineRunning = false))
        assertTrue(state.onServiceStarted(checkNotNull(state.pendingStart)))
        assertEquals(NativeShellServiceAction.STOP_SELF, state.onActivityVisible(false, engineRunning = true))
        assertEquals(NativeShellServiceAction.NONE, state.onServiceDestroyed())
        assertFalse(state.wakeLockNeeded())
        assertTrue(state.workActive)
        state.onStop()
        // The next standalone login cannot inherit the previous engine's coverage or work.
        assertEquals(NativeShellServiceAction.START_FOREGROUND, state.onStart())
        assertFalse(state.wakeLockNeeded())
    }

    @Test fun restoredEngineProtectionRetiresARejectedShellStartAndItsRetry() {
        val state = NativeShellServiceState()
        state.onStart()
        state.onActivityVisible(false)
        val rejected = checkNotNull(state.pendingStart)
        state.onStartFailed(rejected)
        assertEquals(rejected, state.failure.value)
        state.onActivityVisible(true, engineRunning = true)
        assertNull(state.failure.value)
        assertEquals(NativeShellServiceAction.NONE, state.onRetry(rejected))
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

    @Test fun serviceStateDeduplicatesAndRetiresRequestsWithoutStoppingBeforePromotion() {
        val state = NativeShellServiceState()
        assertEquals(NativeShellServiceAction.NONE, state.onStart())
        assertEquals(NativeShellServiceAction.START_FOREGROUND, state.onActivityVisible(false))
        val firstAttempt = checkNotNull(state.pendingStart)
        assertTrue(state.startRequested)
        // Duplicate hide/start calls before onStartCommand do not issue a second startForegroundService.
        assertEquals(NativeShellServiceAction.NONE, state.onActivityVisible(false))
        assertEquals(NativeShellServiceAction.NONE, state.onStart())
        assertEquals(firstAttempt, state.pendingStart)

        // Android still expects the pending command to promote before it can stop.
        assertEquals(NativeShellServiceAction.NONE, state.onActivityVisible(true))
        assertNull(state.pendingStart)
        assertFalse(state.startRequested)
        assertFalse(state.running)

        // If the stale onStartCommand still arrives later, it must not remain running.
        assertFalse(state.onServiceStarted(firstAttempt))
        assertFalse(state.running)

        // A second hide can request its own command without waiting on the first.
        assertEquals(NativeShellServiceAction.START_FOREGROUND, state.onActivityVisible(false))
        val secondAttempt = checkNotNull(state.pendingStart)
        assertNotEquals(firstAttempt, secondAttempt)
        assertTrue(state.onServiceStarted(secondAttempt))
        assertNull(state.pendingStart)
        assertTrue(state.running)
        assertEquals(NativeShellServiceAction.STOP_SELF, state.onActivityVisible(true))
        assertEquals(NativeShellServiceAction.NONE, state.onServiceDestroyed())
        assertFalse(state.running)

        // Rapid hide before the previous stopSelf() completes restarts cleanly in onDestroy().
        assertEquals(NativeShellServiceAction.START_FOREGROUND, state.onActivityVisible(false))
        val thirdAttempt = checkNotNull(state.pendingStart)
        assertNotEquals(secondAttempt, thirdAttempt)
        assertTrue(state.onServiceStarted(thirdAttempt))
        assertEquals(NativeShellServiceAction.STOP_SELF, state.onActivityVisible(true))
        assertEquals(NativeShellServiceAction.NONE, state.onActivityVisible(false))
        assertEquals(NativeShellServiceAction.START_FOREGROUND, state.onServiceDestroyed())
        assertTrue(state.startRequested)
        assertNotEquals(thirdAttempt, checkNotNull(state.pendingStart))
        assertFalse(state.running)
    }

    @Test fun immediateLogoutAndLoginRetireOnlyTheOldStartWhileAndroidDeliversBothCommands() {
        val state = NativeShellServiceState()
        state.onStart()
        state.onActivityVisible(false)
        val old = checkNotNull(state.pendingStart)
        assertEquals(NativeShellServiceAction.NONE, state.onStop())
        assertEquals(NativeShellServiceAction.START_FOREGROUND, state.onStart())
        val next = checkNotNull(state.pendingStart)
        assertFalse(state.onServiceStarted(old))
        assertEquals(next, state.pendingStart)
        assertTrue(state.onServiceStarted(next))
        assertEquals(next, state.lastPromotedAttempt)
        assertEquals(NativeShellServiceAction.STOP_SELF, state.onStop())
        assertEquals(NativeShellServiceAction.NONE, state.onServiceDestroyed())
    }

    @Test fun disconnectClearsWorkAndStopsRunningOrPendingService() {
        val state = NativeShellServiceState()
        state.onStart()
        state.onWorkActive(true)
        assertEquals(NativeShellServiceAction.START_FOREGROUND, state.onActivityVisible(false))
        val firstAttempt = checkNotNull(state.pendingStart)
        assertTrue(state.wakeLockNeeded())

        // Disconnect while start is still pending.
        assertEquals(NativeShellServiceAction.NONE, state.onStop())
        assertFalse(state.connected)
        assertFalse(state.workActive)
        assertFalse(state.wakeLockNeeded())
        assertNull(state.pendingStart)
        assertNull(state.failure.value)
        assertFalse(state.onServiceStarted(firstAttempt))

        // Start failure resets pending state without looping on duplicate hidden events.
        assertEquals(NativeShellServiceAction.START_FOREGROUND, state.onStart())
        val secondAttempt = checkNotNull(state.pendingStart)
        assertNotEquals(firstAttempt, secondAttempt)
        assertEquals(NativeShellServiceAction.NONE, state.onActivityVisible(false))
        state.onStartFailed(secondAttempt)
        assertNull(state.pendingStart)
        assertFalse(state.startRequested)
        assertFalse(state.running)
        assertEquals(secondAttempt, state.failure.value)
        assertEquals(NativeShellServiceAction.NONE, state.onActivityVisible(false))
        assertEquals(NativeShellServiceAction.NONE, state.onActivityVisible(true))
        assertEquals(secondAttempt, state.failure.value)
        assertEquals(NativeShellServiceAction.START_FOREGROUND, state.onActivityVisible(false))
        assertNull(state.failure.value)
        assertNotEquals(secondAttempt, checkNotNull(state.pendingStart))
    }

    @Test fun backgroundWorkChangesUpdateWakeLockDemand() {
        val state = NativeShellServiceState()
        state.onStart()
        assertEquals(NativeShellServiceAction.START_FOREGROUND, state.onActivityVisible(false))
        assertTrue(state.onServiceStarted(checkNotNull(state.pendingStart)))
        assertFalse(state.wakeLockNeeded())

        state.onWorkActive(true)
        assertTrue(state.wakeLockNeeded())
        state.onWorkActive(false)
        assertFalse(state.wakeLockNeeded())
    }

    @Test fun rejectedStartStaysFailedInSameHideAndAutoRetriesOnNextHide() {
        val state = NativeShellServiceState()
        assertEquals(NativeShellServiceAction.NONE, state.onStart())
        assertEquals(NativeShellServiceAction.START_FOREGROUND, state.onActivityVisible(false))
        val firstAttempt = checkNotNull(state.pendingStart)

        state.onStartFailed(firstAttempt)
        assertNull(state.pendingStart)
        assertFalse(state.startRequested)
        assertFalse(state.running)
        assertEquals(firstAttempt, state.failure.value)

        // Duplicate failure, teardown, repeated hide/start, and hidden retry do not restart in a loop.
        state.onStartFailed(firstAttempt)
        assertEquals(firstAttempt, state.failure.value)
        assertEquals(NativeShellServiceAction.NONE, state.onServiceDestroyed())
        assertEquals(NativeShellServiceAction.NONE, state.onActivityVisible(false))
        assertEquals(NativeShellServiceAction.NONE, state.onStart())
        assertEquals(NativeShellServiceAction.NONE, state.onRetry(firstAttempt))
        assertNull(state.pendingStart)
        assertEquals(firstAttempt, state.failure.value)

        // Returning to foreground keeps the failure id visible for manual retry.
        assertEquals(NativeShellServiceAction.NONE, state.onActivityVisible(true))
        assertEquals(firstAttempt, state.failure.value)

        // Leaving for background again clears the old failure and automatically issues a new attempt.
        assertEquals(NativeShellServiceAction.START_FOREGROUND, state.onActivityVisible(false))
        val secondAttempt = checkNotNull(state.pendingStart)
        assertNotEquals(firstAttempt, secondAttempt)
        assertNull(state.failure.value)
        assertTrue(state.onServiceStarted(secondAttempt))
        assertTrue(state.running)
        assertNull(state.failure.value)
    }

    @Test fun retryRequiresLiveVisibleFailureAndStopsIfStillVisibleOnStart() {
        val state = NativeShellServiceState()
        assertEquals(NativeShellServiceAction.NONE, state.onStart())
        assertEquals(NativeShellServiceAction.NONE, state.onRetry(0L))
        assertEquals(NativeShellServiceAction.NONE, state.onRetry(1L))

        assertEquals(NativeShellServiceAction.START_FOREGROUND, state.onActivityVisible(false))
        val firstAttempt = checkNotNull(state.pendingStart)
        state.onStartFailed(firstAttempt)
        assertEquals(firstAttempt, state.failure.value)

        // Manual retry is rejected while hidden or with a mismatched id.
        assertEquals(NativeShellServiceAction.NONE, state.onRetry(firstAttempt))
        assertEquals(NativeShellServiceAction.NONE, state.onActivityVisible(true))
        assertEquals(NativeShellServiceAction.NONE, state.onRetry(firstAttempt + 1L))
        assertEquals(firstAttempt, state.failure.value)

        // Valid foreground retry allocates a new attempt, clears failure, and survives duplicate resume.
        assertEquals(NativeShellServiceAction.START_FOREGROUND, state.onRetry(firstAttempt))
        val retryAttempt = checkNotNull(state.pendingStart)
        assertNotEquals(firstAttempt, retryAttempt)
        assertNull(state.failure.value)
        assertNull(state.lastPromotedAttempt)
        assertEquals(NativeShellServiceAction.NONE, state.onActivityVisible(true))
        assertEquals(retryAttempt, state.pendingStart)
        assertEquals(NativeShellServiceAction.NONE, state.onRetry(firstAttempt))
        assertEquals(NativeShellServiceAction.NONE, state.onRetry(retryAttempt))

        // If retry succeeds while still visible, it must stop immediately without keeping an idle service.
        assertFalse(state.onServiceStarted(retryAttempt))
        assertNull(state.pendingStart)
        assertEquals(retryAttempt, state.lastPromotedAttempt)
        assertFalse(state.running)
        assertNull(state.failure.value)

        // Duplicate start/fail callbacks after completion are ignored.
        assertFalse(state.onServiceStarted(retryAttempt))
        state.onStartFailed(retryAttempt)
        assertNull(state.failure.value)
        assertFalse(state.running)
        assertEquals(retryAttempt, state.lastPromotedAttempt)

        assertEquals(NativeShellServiceAction.START_FOREGROUND, state.onActivityVisible(false))
        val nextHide = checkNotNull(state.pendingStart)
        assertNotEquals(retryAttempt, nextHide)
        assertTrue(state.onServiceStarted(nextHide))
        assertEquals(nextHide, state.lastPromotedAttempt)
        assertEquals(NativeShellServiceAction.STOP_SELF, state.onStop())
        assertNull(state.lastPromotedAttempt)
    }

    @Test fun retryFailureUpdatesFailureIdAndHidingDuringRetryKeepsServiceRunning() {
        val state = NativeShellServiceState()
        state.onStart()
        assertEquals(NativeShellServiceAction.START_FOREGROUND, state.onActivityVisible(false))
        val firstAttempt = checkNotNull(state.pendingStart)
        state.onStartFailed(firstAttempt)
        assertEquals(NativeShellServiceAction.NONE, state.onActivityVisible(true))

        // First retry fails while visible: failure advances to the new attempt id and old id stops working.
        assertEquals(NativeShellServiceAction.START_FOREGROUND, state.onRetry(firstAttempt))
        val secondAttempt = checkNotNull(state.pendingStart)
        assertNotEquals(firstAttempt, secondAttempt)
        state.onStartFailed(secondAttempt)
        assertNull(state.pendingStart)
        assertFalse(state.running)
        assertNull(state.lastPromotedAttempt)
        assertEquals(secondAttempt, state.failure.value)
        assertEquals(NativeShellServiceAction.NONE, state.onRetry(firstAttempt))

        // Second retry starts while visible, then activity hides before onStartCommand arrives.
        assertEquals(NativeShellServiceAction.START_FOREGROUND, state.onRetry(secondAttempt))
        val thirdAttempt = checkNotNull(state.pendingStart)
        assertNotEquals(secondAttempt, thirdAttempt)
        assertNull(state.failure.value)
        assertEquals(NativeShellServiceAction.NONE, state.onActivityVisible(false))
        assertEquals(thirdAttempt, state.pendingStart)
        assertTrue(state.onServiceStarted(thirdAttempt))
        assertNull(state.pendingStart)
        assertTrue(state.running)
        assertNull(state.failure.value)
    }

    @Test fun disconnectAndReconnectInvalidateOldFailureAndPendingRetry() {
        val state = NativeShellServiceState()
        state.onStart()
        assertEquals(NativeShellServiceAction.START_FOREGROUND, state.onActivityVisible(false))
        val firstAttempt = checkNotNull(state.pendingStart)
        state.onStartFailed(firstAttempt)
        assertEquals(NativeShellServiceAction.NONE, state.onActivityVisible(true))

        // Disconnecting clears the recorded failure so reconnecting cannot retry an old id.
        assertEquals(NativeShellServiceAction.NONE, state.onStop())
        assertNull(state.failure.value)
        assertEquals(NativeShellServiceAction.NONE, state.onRetry(firstAttempt))
        assertEquals(NativeShellServiceAction.NONE, state.onStart())
        assertNull(state.failure.value)
        assertEquals(NativeShellServiceAction.NONE, state.onRetry(firstAttempt))

        // Disconnecting while a foreground retry is pending cancels it and ignores late callbacks.
        assertEquals(NativeShellServiceAction.START_FOREGROUND, state.onActivityVisible(false))
        val secondAttempt = checkNotNull(state.pendingStart)
        state.onStartFailed(secondAttempt)
        assertEquals(NativeShellServiceAction.NONE, state.onActivityVisible(true))
        assertEquals(NativeShellServiceAction.START_FOREGROUND, state.onRetry(secondAttempt))
        val retryAttempt = checkNotNull(state.pendingStart)
        assertEquals(NativeShellServiceAction.NONE, state.onStop())
        assertNull(state.pendingStart)
        assertNull(state.failure.value)
        assertFalse(state.onServiceStarted(retryAttempt))
        state.onStartFailed(retryAttempt)
        assertNull(state.failure.value)
        assertFalse(state.running)

        // Reconnecting while still hidden starts a fresh attempt without reusing stale ids.
        assertEquals(NativeShellServiceAction.NONE, state.onActivityVisible(false))
        assertEquals(NativeShellServiceAction.START_FOREGROUND, state.onStart())
        val reconnectAttempt = checkNotNull(state.pendingStart)
        assertNotEquals(retryAttempt, reconnectAttempt)
        assertNull(state.failure.value)
    }

    @Test fun staleAttemptCallbacksCannotClobberNewerPendingOrRunningStart() {
        val state = NativeShellServiceState()
        state.onStart()
        assertEquals(NativeShellServiceAction.START_FOREGROUND, state.onActivityVisible(false))
        val firstAttempt = checkNotNull(state.pendingStart)

        // Returning to foreground cancels firstAttempt; late failure from it must not record failure.
        assertEquals(NativeShellServiceAction.NONE, state.onActivityVisible(true))
        state.onStartFailed(firstAttempt)
        assertNull(state.failure.value)

        // A newer pending start is unaffected by stale callbacks or teardown of an unrunning service.
        assertEquals(NativeShellServiceAction.START_FOREGROUND, state.onActivityVisible(false))
        val secondAttempt = checkNotNull(state.pendingStart)
        assertNotEquals(firstAttempt, secondAttempt)
        assertFalse(state.onServiceStarted(firstAttempt))
        state.onStartFailed(firstAttempt)
        assertNull(state.lastPromotedAttempt)
        assertEquals(NativeShellServiceAction.NONE, state.onServiceDestroyed())
        assertEquals(secondAttempt, state.pendingStart)
        assertNull(state.failure.value)

        // Once secondAttempt is running, duplicate/stale start or failure callbacks keep it running.
        assertTrue(state.onServiceStarted(secondAttempt))
        assertTrue(state.running)
        assertFalse(state.onServiceStarted(secondAttempt))
        state.onStartFailed(secondAttempt)
        state.onStartFailed(firstAttempt)
        assertFalse(state.onServiceStarted(firstAttempt))
        assertEquals(secondAttempt, state.lastPromotedAttempt)
        assertTrue(state.running)
        assertNull(state.failure.value)
    }
}

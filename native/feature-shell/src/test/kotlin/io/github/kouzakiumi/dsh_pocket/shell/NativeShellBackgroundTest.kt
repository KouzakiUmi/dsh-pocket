package io.github.kouzakiumi.dsh_pocket.shell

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
}

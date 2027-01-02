package io.github.kouzakiumi.dsh_pocket.chat

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatComposerPillsLogicTest {
    @Test fun riskyPermissionPresetMatchesFullAccessAndAutoOnly() {
        assertTrue(isRiskyPermissionPreset("danger-full-access"))
        assertTrue(isRiskyPermissionPreset("auto"))
        assertFalse(isRiskyPermissionPreset("workspace-write"))
        assertFalse(isRiskyPermissionPreset("read-only"))
        assertFalse(isRiskyPermissionPreset("custom"))
        assertFalse(isRiskyPermissionPreset(""))
        assertFalse(isRiskyPermissionPreset(null))
    }
}

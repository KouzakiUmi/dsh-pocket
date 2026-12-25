package io.github.kouzakiumi.dsh_pocket.shell

import org.junit.Assert.*
import org.junit.Test

class EngineReportTest {
    @Test fun runtimeReportDoesNotCarrySessionCredentialsOrRawErrors() {
        val snapshot = mapOf(
            "phase" to "running", "mode" to "safe", "autoSafe" to true,
            "rootMaintenanceEnabled" to false, "abi" to "arm64-v8a",
            "installedVersion" to "1", "bundledVersion" to "2",
            "baseUrl" to "fixture-url", "token" to "fixture-token", "error" to "fixture-error",
        )
        val report = EngineReport.from(snapshot)
        assertEquals(EngineReport("running", "arm64-v8a", "1", "2", true, true, false), report)
        assertFalse(report.toString().contains("fixture"))
        assertTrue(runCatching { EngineReport.from(snapshot - "autoSafe") }.isFailure)
    }
}

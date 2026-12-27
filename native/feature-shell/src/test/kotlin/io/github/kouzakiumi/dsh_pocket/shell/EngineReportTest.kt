package io.github.kouzakiumi.dsh_pocket.shell

import java.io.FileNotFoundException
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class EngineReportTest {
    @Test fun pluginRestartRequiresTheReviewedLiveNormalRunAndDoesNotRetry(): Unit = runBlocking {
        val normal = EngineReport("running", null, "2", "2", false, true, false, generation = 4)
        var status = normal
        var owns = false
        var dropAfterRead = false
        var restarts = 0
        val host = object : ManagedEngineHost, EngineRecoveryHost {
            override fun read(): EngineReport {
                if (dropAfterRead) owns = false
                return status
            }
            override fun currentRun(): ManagedEngineRun? = null
            override fun observe(onChange: () -> Unit): () -> Unit = {}
            override fun automaticSafeMode(enabled: Boolean) = error("unexpected")
            override suspend fun perform(action: EngineAction, expected: EngineReport) = error("unexpected")
            override fun openEngineFiles(activity: android.app.Activity, expected: EngineReport) = false
            override suspend fun recover(expected: EngineReport, request: EngineRecovery) {
                assertEquals(normal, expected)
                assertEquals(EngineRecovery.Restart, request)
                restarts++
                error("refused")
            }
        }
        assertNull(pluginRestart(host) { owns })
        owns = true
        val restart = checkNotNull(pluginRestart(host) { owns })
        for (blocked in listOf(normal.copy(phase = "stopping"), normal.copy(maintenance = true),
            normal.copy(safe = true), normal.copy(rootProgress = RootProgress.Review))) {
            status = blocked
            assertTrue(runCatching { restart() }.isFailure)
        }
        status = normal
        dropAfterRead = true
        assertTrue(runCatching { restart() }.isFailure)
        assertEquals(0, restarts)
        dropAfterRead = false
        owns = true
        assertTrue(runCatching { restart() }.isFailure)
        assertEquals(1, restarts)
    }

    @Test fun searchableTailPreservesOrderAndOldFailuresHideOnceTheEngineStarts() {
        val all = listOf("Starting", "port", "STARTED")
        assertSame(all, filterEngineLog(all, " "))
        assertEquals(listOf("Starting", "STARTED"), filterEngineLog(all, "  Start "))
        fun visible(phase: String, message: String? = null, key: String = "failure") =
            EngineRepairPlan.from(mapOf("phase" to phase, "error" to message,
                key to mapOf("kind" to "crashedLate")), emptyList(), emptyList(), null).showFailure
        assertTrue(visible("installed"))
        assertTrue(visible("error"))
        assertFalse(visible("running"))
        assertFalse(visible("error", " start failed: already handled"))
        assertFalse(visible("installed", key = "mainFailure"))
    }

    @Test fun repairPromptIsAnEditableDraftBoundToTheCurrentSafeLogin() {
        val s = io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n.forTag("en")
        val plan = EngineRepairPlan.from(mapOf("mainFailure" to mapOf(
            "kind" to "crashedEarly", "summary" to "private", "suspects" to listOf("visible-plugin"),
        )), emptyList(), emptyList(), null)
        val request = ShellEntry.Repair("owner", plan.draft(s))
        assertTrue(request.accepts("owner", managed = true, safe = true))
        assertFalse(request.accepts("other", managed = true, safe = true))
        assertFalse(request.accepts("owner", managed = false, safe = true))
        assertFalse(request.accepts("owner", managed = true, safe = false))
        assertFalse(request.text.contains("private"))
        assertTrue(request.text.contains("visible-plugin"))
        assertTrue(mergeGuideText("existing", request.text).startsWith("existing\n\n"))
        val inbox = ShellInbox()
        val delivery = checkNotNull(inbox.offer(request))
        assertTrue(inbox.awaitingSelection)
        assertTrue(inbox.finish(delivery))
        assertFalse(inbox.finish(delivery))
    }

    @Test fun repairsAreBoundToTheReviewedPluginListAndBackupAndNeverProjectFailureDetails() {
        val backup = mapOf("at" to 7L, "available" to true, "empty" to false,
            "disable" to listOf("recent"), "enable" to listOf("working"), "patchChanged" to true)
        val restore = checkNotNull(EngineRestorePlan.from(backup))
        val hazards = listOf(EngineHazard("/root/.env", patch = false))
        val plan = EngineRepairPlan.from(mapOf(
            "mainFailure" to mapOf("kind" to "crashedEarly", "summary" to "private",
                "suspects" to listOf("old"), "recent" to listOf("old", "recent")),
            "safeReason" to "auto", "token" to "private", "tawcRecoveryAvailable" to true,
            "personalRootEnabled" to true,
        ), listOf("third-party"), hazards, restore)
        assertEquals(EngineFailureKind.Early, plan.failure)
        assertEquals(listOf("old", "recent"), plan.suspects)
        assertFalse(plan.toString().contains("private"))
        assertTrue(plan.matches(SafeRepair.Restore(restore)))
        assertFalse(plan.matches(SafeRepair.Restore(restore.copy(at = 8L))))
        assertFalse(plan.matches(SafeRepair.Restore(restore.copy(disable = listOf("another")))))
        assertTrue(plan.matches(SafeRepair.Move(hazards)))
        assertFalse(plan.matches(SafeRepair.Move(listOf(EngineHazard("/root/.dsh/.env", false)))))
        assertFalse(plan.matches(SafeRepair.Tawc))
        assertTrue(plan.matches(SafeRepair.Disable(listOf("third-party"))))
        assertFalse(plan.matches(SafeRepair.Disable(listOf("third-party", "additional"))))
        assertNull(EngineRestorePlan.from(backup + ("available" to false)))
        val active = EngineReport("running", null, "2", "2", true, true, false)
        for (request in listOf(SafeRepair.Profile(false), SafeRepair.Restore(restore), SafeRepair.Move(hazards),
            SafeRepair.Disable(plan.thirdParty))) {
            assertTrue(active.allows(request))
            assertFalse(active.copy(maintenance = true).allows(request))
            assertFalse(active.copy(phase = "stopping").allows(request))
            assertFalse(active.copy(phase = "error", rootProgress = RootProgress.Review).allows(request))
        }
    }

    @Test fun fileRecoveryRequiresTheSameInstalledRunAndCannotBypassAReviewOrMaintenanceLock() {
        val active = EngineReport.from(mapOf(
            "phase" to "running", "autoSafe" to true, "installedVersion" to "2", "bundledVersion" to "2",
            "safShareAvailable" to true, "workspaceShareEnabled" to true, "workspaceRecovery" to true,
            "engineGeneration" to 7, "rootRestartOwner" to "owner-secret", "token" to "login-secret",
        ))
        assertEquals(EngineFiles(true, true, true), active.files)
        assertEquals(7, active.generation)
        assertNotEquals(active, active.copy(generation = 8))
        assertFalse(active.toString().contains("secret"))
        assertTrue(active.allows(EngineRecovery.Restart))
        assertFalse(active.allows(EngineRecovery.CancelRestart))
        val waiting = active.copy(phase = "stopping", rootProgress = RootProgress.Waiting)
        assertTrue(waiting.allows(EngineRecovery.CancelRestart))
        assertFalse(waiting.copy(rootProgress = RootProgress.Timeout).allows(EngineRecovery.CancelRestart))
        for (request in listOf(EngineRecovery.Index, EngineRecovery.Reset(), EngineRecovery.Uninstall)) {
            assertTrue(active.allows(request))
            assertFalse(active.copy(maintenance = true).allows(request))
            assertFalse(active.copy(phase = "error", rootProgress = RootProgress.Review).allows(request))
            assertFalse(waiting.allows(request))
            assertFalse(active.copy(phase = "installing").allows(request))
        }
        val fresh = active.copy(phase = "notInstalled", installed = null, files = EngineFiles(available = true))
        assertFalse(fresh.showSharing)
        assertFalse(fresh.hasRuntime)
        assertTrue(fresh.copy(maintenance = true).allows(EngineRecovery.Maintenance))
        assertTrue(fresh.copy(files = active.files).allows(EngineRecovery.Share))
        assertFalse(active.copy(installed = "1").allows(EngineRecovery.Index))
    }

    @Test fun rootHandoffNeverRevealsItsOwnerOrOffersAnotherStartWhileReviewIsPending() {
        val raw = mapOf("phase" to "error", "autoSafe" to true, "mode" to "safe",
            "rootRestartOwner" to "private-owner", "bundledVersion" to "2", "installedVersion" to "2")
        for (progress in RootProgress.entries) {
            val report = EngineReport.from(raw + ("rootRestartStep" to progress.wire))
            assertEquals(progress, report.rootProgress)
            assertFalse(report.toString().contains("private-owner"))
            assertEquals(if (progress == RootProgress.Review) listOf(EngineAction.RECHECK) else emptyList(),
                report.actions())
            assertTrue(report.copy(maintenance = true).actions().isEmpty())
            assertFalse(report.copy(phase = "installed").finishedSetup)
            assertFalse(EngineLaunchOptions.from(raw + ("rootRestartStep" to progress.wire))
                .canChange(LaunchMethod.Root))
        }
        assertNull(EngineReport.from(raw + ("rootRestartStep" to "not-a-real-phase")).rootProgress)
    }

    @Test fun localLaunchChoicesPreserveOrdinarySettingsAndOnlyChangeWhileStopped() {
        val snapshot = mapOf<String, Any?>(
            "phase" to "installed", "mode" to "normal", "autoSafe" to true,
            "directEngineAvailable" to true, "directEngineEnabled" to true,
            "personalRootEnabled" to true, "launchSelectedMode" to "direct",
            "launchFailureReason" to "fixture-failure", "token" to "fixture-secret",
            "directEngineFallbackReason" to "fixture-unknown", "currentExecutionMode" to "fixture-mode",
        )
        val root = EngineLaunchOptions.from(snapshot)
        assertFalse(root.toString().contains("fixture"))
        assertNull(root.actual)
        assertTrue(root.canChange(LaunchMethod.Root))
        assertTrue(root.checked(LaunchMethod.Direct))
        assertFalse(root.canChange(LaunchMethod.Direct))
        assertFalse(root.returnCompatible)
        val ordinary = root.copy(root = false)
        assertTrue(ordinary.returnCompatible)
        assertTrue(ordinary.canChange(LaunchMethod.Direct))
        assertFalse(ordinary.canChange(LaunchMethod.Tawc))
        assertTrue(ordinary.copy(tawcAvailable = true).canChange(LaunchMethod.Tawc))
        assertTrue(ordinary.copy(directAvailable = false).canChange(LaunchMethod.Direct))
        assertFalse(ordinary.copy(directAvailable = false, direct = false).canChange(LaunchMethod.Direct))
        assertFalse(ordinary.copy(selected = "proot").returnCompatible)
        for (phase in listOf("running", "starting", "installing", "stopping", "unknown")) {
            val busy = ordinary.copy(engine = ordinary.engine.copy(phase = phase), tawcAvailable = true)
            assertTrue(LaunchMethod.entries.none(busy::canChange))
        }
        assertFalse(root.copy(engine = root.engine.copy(maintenance = true)).canChange(LaunchMethod.Root))
    }

    @Test fun guardianExportCopiesOnlyTheBundledFileAndAlwaysRetiresItsPrivateStagingFile(): Unit = runBlocking {
        val cache = Files.createTempDirectory("guardian-export-test-").toFile()
        val bytes = byteArrayOf(80, 75, 3, 4, 1)
        try {
            assertNull(exportGuardian(cache, { throw FileNotFoundException() }) { error("Missing asset") })
            assertNull(exportGuardian(cache, { byteArrayOf().inputStream() }) { error("Empty asset") })
            val path = exportGuardian(cache, { bytes.inputStream() }) {
                assertEquals("dsh-pocket-guardian.zip", it.name)
                assertArrayEquals(bytes, it.readBytes())
                "download"
            }
            assertEquals("download", path)
            assertTrue(runCatching {
                exportGuardian(cache, { bytes.inputStream() }) { error("Storage unavailable") }
            }.isFailure)
            assertTrue(checkNotNull(cache.list()).isEmpty())
        } finally { cache.delete() }
    }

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

    @Test fun actionsRequireStablePhaseMatchingVersionAndNoMaintenance() {
        val ready = EngineReport("installed", null, "2", "2", false, true, false)
        assertEquals(listOf(EngineAction.START, EngineAction.SAFE), ready.actions())
        assertEquals(listOf(EngineAction.START, EngineAction.NORMAL), ready.copy(safe = true).actions())
        assertEquals(listOf(EngineAction.INSTALL), ready.copy(phase = "notInstalled", installed = null).actions())
        assertEquals(listOf(EngineAction.INSTALL), ready.copy(phase = "error", installed = "1").actions())
        assertEquals(listOf(EngineAction.STOP), ready.copy(phase = "running", installed = "1").actions())
        for (phase in listOf("starting", "installing", "stopping", "unknown")) {
            assertTrue(ready.copy(phase = phase).actions().isEmpty())
        }
        assertTrue(ready.copy(bundled = null).actions().isEmpty())
        assertTrue(ready.copy(maintenance = true).actions().isEmpty())
    }
}

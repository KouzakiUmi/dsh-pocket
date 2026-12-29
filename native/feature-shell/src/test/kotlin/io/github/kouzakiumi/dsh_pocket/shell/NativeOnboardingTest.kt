package io.github.kouzakiumi.dsh_pocket.shell

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

class NativeOnboardingTest {
    @Test fun onlyARetiredNormalLocalRunCanRearmLocalSignInAndNeverRemoteRestore() {
        val intent = HomeLoginIntent()
        assertEquals(true, intent.first)
        assertEquals(true, intent.local)
        intent.consume()
        assertEquals(false, intent.first)
        assertEquals(false, intent.local)
        val normal = ManagedEngineRun("http://127.0.0.1:7000", "test") { false }
        intent.retired(normal)
        assertEquals(false, intent.first)
        assertEquals(true, intent.local)
        intent.consume()
        assertEquals(false, intent.local)
        intent.retired(normal, switching = true)
        assertEquals(false, intent.local)
        val safe = ManagedEngineRun("http://127.0.0.1:7000", "test", safeMode = true) { false }
        intent.retired(safe)
        assertEquals(false, intent.local)
        assertEquals(true, normal.acceptsLogin(automatic = true, expectedSafe = false))
        assertEquals(false, normal.acceptsLogin(automatic = false, expectedSafe = true))
        assertEquals(false, safe.acceptsLogin(automatic = false, expectedSafe = false))
        assertEquals(false, safe.acceptsLogin(automatic = true, expectedSafe = true))
        assertEquals(true, safe.acceptsLogin(automatic = false, expectedSafe = true))
    }

    @Test fun switchDirectionAndDriftMatchFlutterOnboardingSwitcher() {
        org.junit.Assert.assertTrue(onboardingSwitchForward(LaunchPage.Welcome, LaunchPage.Key))
        org.junit.Assert.assertFalse(onboardingSwitchForward(LaunchPage.Finishing, LaunchPage.Runtime))
        org.junit.Assert.assertTrue(onboardingSwitchForward(LaunchPage.Slim, LaunchPage.Slim))
        // Unlisted pages (Remote / Home) follow the forward default.
        org.junit.Assert.assertTrue(onboardingSwitchForward(LaunchPage.Remote, LaunchPage.Runtime))
        assertEquals(24f, onboardingDriftDp(forward = true, incoming = true))
        assertEquals(-24f, onboardingDriftDp(forward = true, incoming = false))
        assertEquals(-24f, onboardingDriftDp(forward = false, incoming = true))
        assertEquals(24f, onboardingDriftDp(forward = false, incoming = false))
    }

    @Test fun webConsoleOpensTheOriginalSecureSiteWithoutElevatingLinks() {
        org.junit.Assert.assertTrue(consoleUrl(REMOTE_CONSOLE))
        org.junit.Assert.assertTrue(consoleUrl("https://dsh.r2049.cn:443/app#/connect"))
        for (value in listOf("http://dsh.r2049.cn/app", "https://dsh.r2049.cn.other.invalid/",
            "https://dsh.r2049.cn:444/", "https://other@dsh.r2049.cn/", "file:///tmp/")) {
            org.junit.Assert.assertFalse(consoleUrl(value))
        }
    }

    @Test fun automaticConnectionsUseOnlyAnExplicitSavedIdentity() {
        val host = savedRemote("""{"kind":"ssh","id":"the-original-id"}""")
        org.junit.Assert.assertEquals("ssh", host?.kind)
        org.junit.Assert.assertEquals("the-original-id", host?.id)
        listOf("""{"kind":"ssh"}""", """{"kind":"computer","id":"this"}""",
            """{"kind":"relay","id":" "}""", """{"kind":"ssh","id":1}""",
            """{"kind":"local","id":"local"}""").forEach {
            org.junit.Assert.assertNull(savedRemote(it))
        }
    }

    private val fresh = EngineReport("notInstalled", null, null, "2", false, true, false)
    private val current = fresh.copy(phase = "installed", installed = "2")
    private val seen = FirstRun(welcomeSeen = true, channelsSeen = true)

    @Test fun firstObservationWaitsForTheLaunchDecisionThenFollowsOnlyLiveStatus(): Unit = runBlocking {
        val engine = SetupEngine(current)
        var decisions = 0
        lateinit var invalidate: () -> Unit
        var closed = false
        val host = object : ManagedEngineHost by engine {
            override fun readAtLaunch(): EngineReport {
                decisions++
                // The application, not the UI, accepted START while the initial report was idle.
                engine.snapshot = current.copy(phase = "starting")
                return engine.read()
            }
            override fun observe(onChange: () -> Unit): () -> Unit {
                invalidate = onChange
                return { closed = true }
            }
        }
        val setup = SetupRuntime(host, this)
        val watch = launch { setup.watch() }
        try {
            withTimeout(5_000) { while (setup.report == null) delay(5) }
            assertEquals("starting", setup.report?.phase)
            engine.snapshot = current.copy(phase = "running")
            invalidate()
            withTimeout(5_000) { while (setup.report?.phase != "running") delay(5) }
            assertEquals(1, decisions)
            assertEquals(emptyList<EngineAction>(), engine.calls)
        } finally {
            watch.cancelAndJoin()
        }
        assertEquals(true, closed)
    }

    private class SetupEngine(var snapshot: EngineReport) : RootMaintenanceHost {
        val calls = mutableListOf<EngineAction>()
        var releases = 0
        var rejectRelease = false
        var changedProfile = false
        override fun openMaintenanceFiles(activity: android.app.Activity) = false
        override suspend fun disableMaintenance(expected: EngineReport) {
            check(snapshot == expected && expected.maintenance)
            releases++
            if (!rejectRelease) snapshot = expected.copy(maintenance = false)
            if (changedProfile) snapshot = snapshot.copy(safe = !snapshot.safe)
        }
        override fun read() = snapshot
        override fun currentRun(): ManagedEngineRun? = null
        override fun observe(onChange: () -> Unit): () -> Unit = {}
        override fun automaticSafeMode(enabled: Boolean) = error("Do not change the user's mode")
        override suspend fun perform(action: EngineAction, expected: EngineReport) {
            check(expected == snapshot && action in expected.actions())
            calls.add(action)
            snapshot = when (action) {
                EngineAction.INSTALL -> expected.copy(phase = "installed", installed = expected.bundled)
                EngineAction.START -> expected.copy(phase = "running")
                EngineAction.RECHECK -> expected.copy(phase = "installed", rootProgress = null)
                else -> error("Unexpected mode change")
            }
        }
    }

    @Test fun onlyCurrentObservationsMayFailAndAHealthyReadClearsTheReadError(): Unit = runBlocking {
        val reads = Channel<CompletableDeferred<EngineReport>>(Channel.UNLIMITED)
        lateinit var invalidate: () -> Unit
        val host = object : ManagedEngineHost by SetupEngine(current) {
            override fun readAtLaunch() = read()
            override fun read(): EngineReport = runBlocking {
                val result = CompletableDeferred<EngineReport>()
                reads.send(result)
                withTimeout(5_000) { result.await() }
            }
            override fun observe(onChange: () -> Unit): () -> Unit {
                invalidate = onChange
                return {}
            }
        }
        val setup = SetupRuntime(host, this)
        val watch = launch { setup.watch() }
        try {
            withTimeout(5_000) {
                val running = current.copy(phase = "running")
                reads.receive().complete(running)
                invalidate()
                val broken = reads.receive()
                assertEquals(running, setup.report)
                broken.completeExceptionally(IllegalStateException("temporary"))
                invalidate()
                val retry = reads.receive()
                assertEquals(true, setup.failed)
                assertEquals(null, setup.report)
                retry.complete(running)
                invalidate()
                val stale = reads.receive()
                assertEquals(false, setup.failed)
                assertEquals(running, setup.report)
                setup.retireReport()
                stale.completeExceptionally(IllegalStateException("retired"))
                invalidate()
                val replacement = reads.receive()
                assertEquals(false, setup.failed)
                assertEquals(null, setup.report)
                replacement.complete(current)
            }
        } finally { watch.cancelAndJoin() }
    }

    @Test fun reviewDuringSetupDoesNotTurnARecheckIntoAnAutomaticStart(): Unit = runBlocking {
        val review = current.copy(phase = "error", rootProgress = RootProgress.Review)
        val host = SetupEngine(review)
        val setup = coroutineScope {
            val runtime = SetupRuntime(host, this)
            runtime.resumeSetup(review, LaunchPage.Finishing, false, true, false, true)
            repeat(2) { runtime.ensure(retry = true, start = false, recheck = review) }
            runtime
        }
        setup.resumeAfterInstall()
        assertEquals(false, setup.active)
        assertEquals(false, setup.failed)
        assertEquals(current, setup.report)
        assertEquals(listOf(EngineAction.RECHECK), host.calls)
        coroutineScope {
            SetupRuntime(host, this).ensure(retry = true, start = false, recheck = review)
        }
        assertEquals(listOf(EngineAction.RECHECK), host.calls)
    }

    @Test fun safeUpgradesMustUnpackOnceBeforeOfferingBothManualStartOptions(): Unit = runBlocking {
        suspend fun launch(snapshot: EngineReport, auto: Boolean = true, declined: Boolean = false): SetupEngine {
            val engine = SetupEngine(snapshot)
            val page = seen.copy(localDeclined = declined).initialPage(snapshot, modelAccess = true, workOnly = true)
            coroutineScope {
                val runtime = SetupRuntime(engine, this)
                repeat(2) {
                    runtime.resumeSetup(snapshot, page, choosing = snapshot.installed == null,
                        beside = false, declined = declined, autoStart = auto)
                }
            }
            return engine
        }
        val old = fresh.copy(installed = "1", safe = true)
        val updated = launch(old)
        assertEquals(listOf(EngineAction.INSTALL), updated.calls)
        assertEquals(current.copy(safe = true), updated.snapshot)
        assertEquals(LaunchPage.Home, seen.initialPage(updated.snapshot, true, true))
        assertEquals(listOf(EngineAction.START, EngineAction.NORMAL), updated.snapshot.actions())
        assertEquals(listOf(EngineAction.INSTALL), launch(old.copy(safe = false), auto = false).calls)
        assertEquals(listOf(EngineAction.INSTALL, EngineAction.START), launch(old.copy(safe = false)).calls)
        assertEquals(emptyList<EngineAction>(), launch(old.copy(maintenance = true)).calls)
        assertEquals(emptyList<EngineAction>(), launch(old.copy(phase = "installing")).calls)
        assertEquals(emptyList<EngineAction>(), launch(old, declined = true).calls)
        assertEquals(emptyList<EngineAction>(), launch(fresh).calls)
        assertEquals(emptyList<EngineAction>(), launch(current.copy(safe = true)).calls)
        assertEquals(emptyList<EngineAction>(), launch(current).calls)
    }

    @Test fun onlyExplicitMaintenanceReleaseMayUnpackAndStartAfterTheLockClears(): Unit = runBlocking {
        suspend fun leave(engine: SetupEngine, expected: EngineReport, start: Boolean): SetupEngine {
            coroutineScope {
                val runtime = SetupRuntime(engine, this)
                repeat(2) { runtime.ensure(retry = true, start = start, release = expected) }
            }
            return engine
        }
        val old = fresh.copy(installed = "1", maintenance = true)
        val exit = leave(SetupEngine(old), old, false)
        assertEquals(emptyList<EngineAction>(), exit.calls)
        assertEquals(1, exit.releases)
        assertEquals(old.copy(maintenance = false), exit.snapshot)
        val restart = leave(SetupEngine(old), old, true)
        assertEquals(1, restart.releases)
        assertEquals(listOf(EngineAction.INSTALL, EngineAction.START), restart.calls)
        val safe = current.copy(maintenance = true, safe = true)
        val safeRestart = leave(SetupEngine(safe), safe, true)
        assertEquals(listOf(EngineAction.START), safeRestart.calls)
        assertEquals(true, safeRestart.snapshot.safe)
        val refused = leave(SetupEngine(old).apply { rejectRelease = true }, old, true)
        assertEquals(emptyList<EngineAction>(), refused.calls)
        assertEquals(true, refused.snapshot.maintenance)
        val changed = leave(SetupEngine(old).apply { changedProfile = true }, old, true)
        assertEquals(emptyList<EngineAction>(), changed.calls)
        assertEquals(1, changed.releases)
        val stale = leave(SetupEngine(safe), old, true)
        assertEquals(0, stale.releases)
        assertEquals(emptyList<EngineAction>(), stale.calls)
    }

    @Test fun welcomeAndSourceNoticesAreIndependentAcrossLaunches() {
        assertEquals(LaunchPage.Welcome, FirstRun().beforeLogin())
        assertEquals(LaunchPage.Channels, FirstRun(welcomeSeen = true).beforeLogin())
        assertEquals(LaunchPage.Home, seen.beforeLogin())
        assertEquals(LaunchPage.Welcome, FirstRun().initialPage(fresh, false, false))
        assertEquals(LaunchPage.Channels, FirstRun().initialPage(current, true, false))
        assertEquals(LaunchPage.Runtime, FirstRun().initialPage(fresh.copy(phase = "installing"), false, false))
        assertEquals(LaunchPage.Channels, FirstRun(localDeclined = true).initialPage(fresh, false, false))
    }

    @Test fun resumeUnderstandsAllLegacyStepsAndOnlySkipsSlimForWorkOnly() {
        for (step in SetupStep.entries) assertEquals(step, SetupStep.parse(step.wire))
        assertEquals(null, SetupStep.parse("unknown"))
        for ((step, expected) in listOf(
            SetupStep.Slim to LaunchPage.Slim, SetupStep.Appearance to LaunchPage.Appearance,
            SetupStep.Access to LaunchPage.Access, SetupStep.Connect to LaunchPage.Key,
            SetupStep.Finishing to LaunchPage.Finishing,
        )) {
            assertEquals(expected, seen.copy(step = step).initialPage(fresh, false, false))
        }
        assertEquals(LaunchPage.Appearance, seen.copy(step = SetupStep.Slim).initialPage(current, true, true))
        val connect = seen.copy(step = SetupStep.Connect)
        assertEquals(LaunchPage.Home, connect.initialPage(current, true, false))
        assertEquals(LaunchPage.Finishing, connect.copy(keySkipped = true).initialPage(fresh, false, false))
    }

    @Test fun remoteChoiceUpgradeAndCurrentFailureDoNotRepeatFirstSetup() {
        assertEquals(LaunchPage.Home, seen.copy(localDeclined = true).initialPage(fresh, false, false))
        assertEquals(LaunchPage.Runtime, seen.copy(localDeclined = true)
            .initialPage(fresh.copy(phase = "installing"), false, false))
        val upgrade = current.copy(phase = "error", installed = "1")
        assertEquals(LaunchPage.Runtime, seen.copy(step = SetupStep.Access).initialPage(upgrade, true, false))
        assertEquals(LaunchPage.Key, seen.initialPage(current.copy(phase = "error", safe = true), false, false))
        assertEquals(LaunchPage.Home, seen.copy(keySkipped = true).initialPage(current, false, false))
    }

    @Test fun originalAccessOrderAndSkippedChoicesSurvivePermissionIntents() {
        assertEquals(241L, voiceSetupMb)
        val voice = AccessWalk.parse("""{"features":["voice"],"skipped":["mic"]}""")
        assertEquals(AccessWalk(setOf(AccessFeature.voice), setOf(AccessItem.mic)), voice)
        assertEquals(listOf(AccessItem.mic), voice?.items("vivo"))
        val all = AccessWalk(AccessFeature.entries.toSet(), setOf(AccessItem.battery))
        assertEquals(AccessItem.entries, all.items("vivo"))
        assertEquals(all, AccessWalk.parse(all.record()))
        val pending = all.copy(mountsPending = true)
        assertEquals(pending, AccessWalk.parse(pending.record()))
        assertEquals(false, AccessWalk.parse("""{"features":["files"]}""")?.mountsPending)
        assertEquals(listOf(AccessItem.notifications, AccessItem.accessibility),
            AccessWalk(setOf(AccessFeature.phone)).items("huawei"))
        assertEquals(listOf(AccessItem.notifications, AccessItem.battery, AccessItem.vendorBackground),
            AccessWalk(setOf(AccessFeature.background)).items("oppo"))
        assertEquals(null, AccessWalk.parse("[]"))
        assertEquals(emptySet<AccessFeature>(), AccessWalk.parse("""{"features":["unknown"]}""")?.features)
    }

    @Test fun runtimeRecommendationsIncludeUnpackMarginAndRespectMemoryBoundary() {
        fun from(free: Int) = SetupFootprint.from(mapOf(
            "device" to mapOf("memoryMb" to 5120, "freeStorageMb" to free),
            "manifest" to mapOf("uncompressedBytes" to 200L * 1048576)))
        assertEquals(false, from(230).suggestRemote)
        assertEquals(true, from(229).lowStorage)
        assertEquals(250L, from(229).roundedRequired)
        assertEquals(true, from(230).copy(memory = 5119).suggestRemote)
        assertEquals(false, SetupFootprint.from(emptyMap()).suggestRemote)
        assertEquals(false, current.copy(installed = "1").finishedSetup)
        assertEquals(true, current.finishedSetup)
    }

    @Test fun stepsAndKeyMatchFirstRun() {
        val pages = listOf(LaunchPage.Runtime, LaunchPage.Slim, LaunchPage.Appearance, LaunchPage.Access, LaunchPage.Key)
        assertEquals((1..5).toList(), pages.map { setupStepIndex(it, true, true) })
        assertEquals(0, setupStepIndex(LaunchPage.Runtime, false, false))
        assertEquals("sk-123", normalizeSetupKey(" sk-\n 1\t23 "))
    }
}

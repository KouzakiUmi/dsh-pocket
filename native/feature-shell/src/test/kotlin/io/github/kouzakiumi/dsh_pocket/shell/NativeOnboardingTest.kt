package io.github.kouzakiumi.dsh_pocket.shell

import org.junit.Assert.assertEquals
import org.junit.Test

class NativeOnboardingTest {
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

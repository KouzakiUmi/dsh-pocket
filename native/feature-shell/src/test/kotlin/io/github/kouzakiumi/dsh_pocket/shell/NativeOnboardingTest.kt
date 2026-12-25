package io.github.kouzakiumi.dsh_pocket.shell

import org.junit.Assert.assertEquals
import org.junit.Test

class NativeOnboardingTest {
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
}

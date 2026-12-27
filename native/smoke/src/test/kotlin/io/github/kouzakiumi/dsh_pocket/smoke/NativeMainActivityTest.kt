package io.github.kouzakiumi.dsh_pocket.smoke

import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import io.github.kouzakiumi.dsh_pocket.shell.NativeMainActivity
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class NativeMainActivityTest {
    // A stuck launch can block Compose's own idle timeout. Capture thread stacks
    // before Gradle terminates the worker, without logging Intents or view state.
    @get:Rule(order = 0) val diagnostics: TestWatcher = object : TestWatcher() {
        private var watchdog: Thread? = null
        override fun starting(description: Description) {
            watchdog = kotlin.concurrent.thread(isDaemon = true, name = "smoke-watchdog") {
                try { Thread.sleep(45_000) } catch (_: InterruptedException) { return@thread }
                for ((thread, stack) in Thread.getAllStackTraces()) {
                    if (thread.name == "main" || thread.name.contains("Test worker") ||
                        stack.any { it.className.startsWith("io.github.kouzakiumi.") }
                    ) {
                        System.err.println("Stalled launcher ${thread.name} ${thread.state}\n" + stack.take(48).joinToString("\n"))
                    }
                }
            }
        }

        override fun finished(description: Description) {
            watchdog?.interrupt()
        }
    }

    @get:Rule(order = 1) val compose = createAndroidComposeRule<NativeMainActivity>()

    @Test fun dismissingTheOnlySettingsEntryKeepsFirstRunAndDoesNotStackSettingsUnderIt() {
        compose.waitUntil(5_000) { compose.onAllNodes(hasTestTag("open-chats")).fetchSemanticsNodes().isNotEmpty() }
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitUntil(5_000) { compose.onAllNodes(hasTestTag("notice-Welcome")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("open-chats").assertDoesNotExist()
        compose.onNodeWithTag("engine-token").assertDoesNotExist()
        compose.activityRule.scenario.onActivity { activity ->
            // A pushed login would still have NavHost's callback back to the settings root.
            assertFalse(activity.onBackPressedDispatcher.hasEnabledCallbacks())
        }
    }

    @Test fun typedRouteCanChangeAppearanceWithoutFlutter() {
        compose.waitUntil(5_000) {
            compose.onAllNodes(hasTestTag("theme-mode")).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("theme-mode").performClick()
        compose.onNodeWithTag("mode-dark").performClick().assertIsSelected()
        compose.onNodeWithTag("mode-light").performClick().assertIsSelected()
    }
}

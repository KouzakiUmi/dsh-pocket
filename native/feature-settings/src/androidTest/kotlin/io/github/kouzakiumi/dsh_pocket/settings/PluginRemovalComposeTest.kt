package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class PluginRemovalComposeTest {
    @get:Rule val compose = createComposeRule()
    private val labels = L10n.forTag("en")
    private data class Host(val id: String)
    private val host = mutableStateOf(Host("office"), referentialEqualityPolicy())
    private val visible = mutableStateOf(true)
    private val results = mutableListOf<String>()

    private fun show() {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            DshTheme(darkTheme = false) {
                if (visible.value) PluginRemoval(
                    labels, "example", host.value, current = { true },
                    onUndo = { results += "undo" }, onExpired = { results += "elapsed" },
                    onInvalidated = { results += "expired-host" },
                )
            }
        }
        compose.mainClock.advanceTimeBy(100)
        compose.onNodeWithText(labels.pluginsUninstalledNamed("example")).assertExists()
        compose.onNodeWithTag("plugin-removal-undo").assert(hasText(labels.shellUndo))
    }

    @Test fun undoIsStillAvailableNearExpiryAndNeverEmitsTheElapsedAction() {
        show()
        compose.mainClock.advanceTimeBy(3_600)
        compose.onNodeWithTag("plugin-removal-undo").performClick()
        compose.mainClock.advanceTimeBy(1_000)
        compose.onNodeWithTag("plugin-removal-undo").assertDoesNotExist()
        compose.runOnIdle { assertEquals(listOf("undo"), results) }
    }

    @Test fun expiryWaitsForTheWholeWindowAndOnlyRunsOnce() {
        show()
        compose.mainClock.advanceTimeBy(3_600)
        compose.runOnIdle { assertTrue(results.isEmpty()) }
        compose.mainClock.advanceTimeBy(5_000)
        compose.runOnIdle { assertEquals(listOf("elapsed"), results) }
        compose.onNodeWithTag("plugin-removal-undo").assertDoesNotExist()
    }

    @Test fun anEqualButNewHostInvalidatesTheOldNotice() {
        show()
        compose.runOnIdle { host.value = Host("office") }
        compose.mainClock.advanceTimeBy(5_000)
        compose.runOnIdle { assertEquals(listOf("expired-host"), results) }
    }

    @Test fun leavingThePageRetiresTheNoticeWithoutSending() {
        show()
        compose.runOnIdle { visible.value = false }
        compose.mainClock.advanceTimeBy(5_000)
        compose.runOnIdle { assertTrue(results.isEmpty()) }
    }
}

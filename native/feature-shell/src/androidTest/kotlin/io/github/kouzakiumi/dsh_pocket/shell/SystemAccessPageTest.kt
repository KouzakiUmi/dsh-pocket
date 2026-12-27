package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.FlutterSharedPrefsStore
import io.github.kouzakiumi.dsh_pocket.phoneui.PhoneDevice
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

class SystemAccessPageTest {
    @get:Rule val compose = createComposeRule()
    private val s = L10n.forTag("en")
    private val store = FlutterSharedPrefsStore(InstrumentationRegistry.getInstrumentation().targetContext,
        "test_system_access_settings")
    private val opens = CopyOnWriteArrayList<Triple<AccessItem, Boolean, Boolean>>()
    private var generation by mutableIntStateOf(0)
    private var revision by mutableIntStateOf(0)
    @Volatile private var readings = AccessReadings("xiaomi", "Pocket", PhoneDevice(restricted = "guarded"),
        AccessItem.entries.filter { it.vendorKey == null }.associateWith { false })

    @After fun cleanup() { store.clear() }

    private fun display() {
        store.clear()
        compose.setContent {
            DshTheme(darkTheme = false) {
                key(generation) {
                    SystemAccessContent(s, {}, store, revision, { readings }) { row, first, details ->
                        opens.add(Triple(row, first, details))
                    }
                }
            }
        }
        awaitTag("access-files.storage")
    }

    private fun awaitTag(tag: String) = compose.waitUntil(5_000) {
        compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
    }

    private fun row(tag: String): SemanticsNodeInteraction {
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasTestTag(tag))
        return compose.onNodeWithTag(tag)
    }

    @Test fun disclosureCanBeCancelledAndTheGuideRereadsOnReturnWithoutEnablingPhoneControl() {
        display()
        row("access-phone.accessibility").performClick()
        row("access-open").performClick()
        awaitTag("access-agree")
        compose.onNodeWithText(s.commonCancel).performClick()
        compose.runOnIdle {
            assertTrue(opens.isEmpty())
            assertFalse(store.contains("phone_disclosure_v1"))
        }
        row("access-open").performClick()
        awaitTag("access-agree")
        compose.onNodeWithTag("access-agree").performClick()
        compose.waitUntil(5_000) { opens.size == 1 }
        assertEquals(Triple(AccessItem.accessibility, true, false), opens.single())
        assertEquals(setOf("phone_disclosure_v1"), store.keys())
        compose.runOnIdle {
            readings = readings.copy(device = PhoneDevice(restricted = "acknowledged"))
            revision++
        }
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText(s.accessOpenAppInfo).fetchSemanticsNodes().isNotEmpty()
        }
        row("access-open").performClick()
        compose.waitUntil(5_000) { opens.size == 2 }
        assertEquals(Triple(AccessItem.accessibility, false, true), opens.last())
        compose.runOnIdle {
            readings = readings.copy(granted = readings.granted + (AccessItem.accessibility to true))
            revision++
        }
        awaitTag("access-files.storage")
        row("access-phone.accessibility").assertHasNoClickAction()
            .assert(hasAnyDescendant(hasText(s.accessStateOn)))
    }

    @Test fun vendorVisitNeedsAnExplicitAckAndCanBeReopenedAfterReentry() {
        display()
        row("access-background.autostart").performClick()
        row("access-open").performClick()
        compose.waitUntil(5_000) { opens.size == 1 }
        row("access-skip").performClick()
        row("access-background.autostart").assertTextContains(s.accessStateUnknown).performClick()
        row("access-open").performClick()
        compose.waitUntil(5_000) { opens.size == 2 }
        row("access-open").assertTextContains(s.accessItsSet).performClick()
        awaitTag("access-files.storage")
        assertEquals(listOf("autostart"), store.stringList("system_access_visited"))
        compose.runOnIdle { generation++ }
        awaitTag("access-files.storage")
        row("access-background.autostart").assertTextContains(s.accessStateVisited).performClick()
        row("access-open").assertTextContains(s.accessOpenSettings)
        assertEquals(2, opens.size)
    }
}

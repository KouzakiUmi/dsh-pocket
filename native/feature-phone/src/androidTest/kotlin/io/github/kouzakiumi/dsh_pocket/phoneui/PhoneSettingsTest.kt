package io.github.kouzakiumi.dsh_pocket.phoneui

import android.app.Activity
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class PhoneSettingsTest {
    @get:Rule val compose = createComposeRule()
    private val host = FakeHost()

    private fun show(page: String) {
        compose.setContent {
            DshTheme(darkTheme = false) {
                PhoneSettings(L10n.of(L10nLocale.En), host, page, onBack = {})
            }
        }
    }

    @Test fun masterSwitchWaitsForDisclosureAndWritesOnlyAfterConsent() {
        show("phone")
        compose.onNodeWithTag("phone-master").assertIsEnabled().performClick()
        compose.onNodeWithTag("phone-dialog-cancel").performClick()
        compose.runOnIdle { assertTrue(host.changes.isEmpty()) }
        compose.onNodeWithTag("phone-master").performClick()
        compose.onNodeWithTag("phone-dialog-confirm").performClick()
        compose.runOnIdle { assertEquals(listOf(PhoneChange.Master(true, consent = true)), host.changes) }
    }

    @Test fun restrictedHelpOffersTheRightManualRouteAndNeverChangesPermissions() {
        val s = L10n.of(L10nLocale.En)
        host.status = host.status.copy(enabled = true, device = PhoneDevice("Redmi", 33, true, "guarded"))
        show("phone")
        compose.onNodeWithTag("phone-screen-read").assertDoesNotExist()
        compose.onNodeWithTag("phone-restricted").performScrollTo().performClick()
        compose.onNodeWithText(s.phoneRestrictedAdvancedStep).assertExists()
        compose.onNodeWithTag("phone-rom-Huawei").performScrollTo().performClick()
        compose.onNodeWithText(s.phoneRestrictedHuaweiAccessibility).assertExists()
        compose.onNodeWithText(s.phoneRestrictedAdvancedStep).assertDoesNotExist()
        compose.onNodeWithTag("phone-restricted-info").performScrollTo().performClick()
        compose.onNodeWithTag("phone-restricted-accessibility").performScrollTo().performClick()
        compose.runOnIdle {
            assertEquals(listOf(Destination.AppDetails, Destination.Accessibility), host.opened)
            assertTrue(host.changes.isEmpty())
        }
        compose.runOnIdle {
            assertTrue(host.events.tryEmit(PhoneEvent.Status(host.status.copy(
                statusRevision = 2, a11y = Accessibility(true, false)))))
        }
        compose.onNodeWithText(s.phoneRestrictedDone(s.phoneRestrictedAccessibility)).assertExists()
    }

    @Test fun pendingHoldIsRetiredWhenAnotherSessionBecomesBusy() {
        show("phone-unlocks")
        compose.onNodeWithTag("phone-unlock-systemPages").performClick()
        compose.onNodeWithTag("phone-dialog-confirm").performClick()
        compose.onNodeWithTag("phone-lift-hold").assertExists()
        compose.runOnIdle {
            val active = host.status.copy(statusRevision = 2, tasks = listOf(PhoneTask(17, "other", pendingCalls = 1)))
            assertTrue(host.events.tryEmit(PhoneEvent.Status(active)))
        }
        compose.onNodeWithTag("phone-lift-hold").assertDoesNotExist()
        compose.onNodeWithTag("phone-unlock-systemPages").assertIsNotEnabled()
        compose.runOnIdle { assertTrue(host.changes.isEmpty()) }
    }

    private class FakeHost : PhoneSettingsHost {
        var status = PhoneStatus(1, false, 1, emptyList(), PhoneTask(0))
        val events = MutableSharedFlow<PhoneEvent>(extraBufferCapacity = 1)
        val changes = mutableListOf<PhoneChange>()
        val opened = mutableListOf<Destination>()
        override val skills: PhoneSkillsHost get() = error("unused")
        override val checks: PhoneChecksHost get() = error("unused")
        override suspend fun attach(activity: Activity) = Unit
        override fun events() = events
        override suspend fun read() = PhoneSnapshot(
            status, EngineState("installed", false),
            PhoneOptions(false, true, true, 0.7f, false, true, false, false, false),
            Policies(emptyList(), emptyList(), "ask", false, emptyList(), emptyMap()),
        )
        override suspend fun history() = emptyList<PhoneLog>()
        override suspend fun shell(): AndroidShell = error("unused")
        override suspend fun apply(change: PhoneChange): PhoneResult {
            changes += change
            if (change is PhoneChange.Master) status = status.copy(enabled = change.enabled, statusRevision = 2)
            return PhoneResult(true)
        }
        override fun open(activity: Activity, destination: Destination) = opened.add(destination)
        override fun preview(taskId: Long) = emptyFlow<PreviewFrame>()
        override fun retire() = Unit
    }
}

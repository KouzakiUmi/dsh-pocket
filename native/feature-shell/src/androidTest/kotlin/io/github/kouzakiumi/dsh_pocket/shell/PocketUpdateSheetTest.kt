package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** Only records the chosen action. Never constructs an updater, requests access or launches an installer. */
class PocketUpdateSheetTest {
    @get:Rule val compose = createComposeRule()
    private val s = L10n.forTag("en")
    private val offer = PocketRelease("v2.3.26+52", "2.3.26", 52, "### 中文\n说明\n### English\nNotes",
        UpdateAsset("dsh-pocket-2.3.26-arm64.apk", "af".repeat(32), 80))
    private val state = mutableStateOf(PocketUpdateStatus(loaded = true, offer = offer, current = InstalledPocket("2.3.25", 51)))
    private val actions = mutableListOf<UpdateAction>()
    private var closed = 0

    private fun show(canInstall: Boolean = true) {
        compose.setContent {
            DshTheme(darkTheme = false) {
                PocketUpdateSheet(state.value, s, canInstall, null, { closed++ }) { action, _ -> actions += action }
            }
        }
    }

    @Test fun releaseNotesUseTheAppLocaleAndBackgroundDoesNotCancel() {
        show()
        compose.onNodeWithText("DSH Pocket 2.3.26+52").assertExists()
        compose.onNodeWithText("Notes").assertExists()
        compose.onNodeWithText("说明").assertDoesNotExist()
        compose.onNodeWithText(s.updateSkipVersion).performClick()
        compose.runOnIdle { state.value = state.value.copy(task = UpdateTask.Downloading, received = 20, total = 80) }
        compose.onNodeWithText(s.updateDownloadingPercent(25)).assertExists()
        compose.onNodeWithText(s.updateDownloadInBackground).performClick()
        compose.runOnIdle {
            assertEquals(1, closed)
            assertEquals(listOf(UpdateAction.Skip), actions)
        }
        compose.onNodeWithText(s.updateCancelDownload).performClick()
        compose.runOnIdle { assertEquals(listOf(UpdateAction.Skip, UpdateAction.Cancel), actions) }
    }

    @Test fun permissionAndInstallRequireSeparateClicksAndAnUnknownReceiptDisablesBoth() {
        state.value = state.value.copy(task = UpdateTask.Permission, ready = File("fixture.apk"))
        show()
        compose.onNodeWithText(s.updateOpenPermissionSettings).performClick()
        compose.runOnIdle { state.value = state.value.copy(task = UpdateTask.Ready) }
        compose.onNodeWithText(s.commonInstall).performClick()
        compose.runOnIdle { state.value = state.value.copy(receipt = UpdateReceipt("unknown")) }
        compose.onNodeWithText(s.commonInstall).assertDoesNotExist()
        compose.onNodeWithText(s.updateOpenPermissionSettings).assertDoesNotExist()
        compose.onNodeWithText(s.selfUpdateEndWaiting).assertDoesNotExist()
        compose.onNodeWithText(s.selfUpdateReadResult).performClick()
        compose.runOnIdle {
            assertEquals(listOf(UpdateAction.Permission, UpdateAction.Install, UpdateAction.Result), actions)
        }
    }

    @Test fun aConflictingSignatureOffersNoRetryAndReadOnlyBuildsOnlyOfferTheReleasePage() {
        state.value = state.value.failed(UpdateIssue.Signature)
        show()
        compose.onNodeWithText(s.commonRetry).assertDoesNotExist()
        compose.onNodeWithText(s.commonInstall).assertDoesNotExist()
        compose.onNodeWithText(s.updateOpenReleasePage).performClick()
        compose.runOnIdle { assertEquals(listOf(UpdateAction.Page), actions) }
    }

    @Test fun noInstallOrDownloadOnIsolatedBuild() {
        show(canInstall = false)
        compose.onNodeWithText(s.updateOpenReleasePage).assertExists()
        compose.onNodeWithText(s.updateSkipVersion).assertDoesNotExist()
        compose.onNodeWithText(s.updateUpdateNow).assertDoesNotExist()
    }
}

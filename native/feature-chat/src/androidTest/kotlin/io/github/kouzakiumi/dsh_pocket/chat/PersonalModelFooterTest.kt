package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.runtime.*
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.ModelInfo
import io.github.kouzakiumi.dsh_pocket.core.protocol.ProviderGroup
import io.github.kouzakiumi.dsh_pocket.nativeclient.ModelSelection
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class PersonalModelFooterTest {
    @get:Rule val rule = createComposeRule()
    private val en = L10n.of(L10nLocale.En)
    private val model = ModelInfo("p", "m", "Model")
    private val host = object : ChatModelExtras {
        override var local = true
        var window = PersonalWindow(272_000, true, listOf(WindowChoice("fixed", 272_000),
            WindowChoice("extended", 500_000), WindowChoice("default", 272_000)),
            current = "fixed", revision = "r1", scope = "paired-routes")
        var mode: ModelTeamMode? = ModelTeamMode(true, false)
        val windowReads = mutableListOf<String>()
        val teamReads = mutableListOf<String>()
        val windowWrites = mutableListOf<String>()
        val teamWrites = mutableListOf<Boolean>()
        var default: TeamDefault? = null
        val defaultWrites = mutableListOf<Boolean>()
        var failDefaultRead = false
        var failWindowRead = false
        var failTeamRead = false

        override suspend fun readTeamDefault(sessionId: String): TeamDefault? {
            check(!failDefaultRead)
            return default
        }

        override suspend fun setTeamDefault(sessionId: String, shown: TeamDefault, enabled: Boolean): TeamDefault {
            assertEquals("root", sessionId)
            assertEquals(default, shown)
            defaultWrites += enabled
            return shown.copy(enabled = enabled, revision = shown.revision + 1).also { default = it }
        }
        var holdWrite: CompletableDeferred<Unit>? = null
        var holdTeam: CompletableDeferred<Unit>? = null
        var failWindow = false
        var ignoreTeam = false

        override suspend fun readWindow(provider: String, model: String): PersonalWindow {
            windowReads += model
            check(!failWindowRead)
            return if (model == "m") window else PersonalWindow(tokens = 1_000_000, image = false)
        }

        override suspend fun chooseWindow(provider: String, model: String, shown: PersonalWindow, id: String): PersonalWindow {
            windowWrites += id
            assertEquals(window, shown)
            holdWrite?.let { withContext(NonCancellable) { it.await() } }
            check(!failWindow)
            window = shown.copy(current = id, tokens = shown.choices.single { it.id == id }.tokens, revision = "r2")
            return window
        }

        override suspend fun readTeam(sessionId: String): ModelTeamMode? {
            teamReads += sessionId
            check(!failTeamRead)
            holdTeam?.let { withContext(NonCancellable) { it.await() } }
            return mode.takeIf { sessionId == "root" }
        }

        override suspend fun setTeam(sessionId: String, shown: ModelTeamMode, enabled: Boolean): ModelTeamMode {
            assertEquals("root", sessionId)
            assertEquals(mode, shown)
            teamWrites += enabled
            if (!ignoreTeam) mode = shown.copy(enabled = enabled)
            return checkNotNull(mode)
        }
    }
    private var session by mutableStateOf<String?>("root")
    private var active by mutableStateOf(model)
    private var enabled by mutableStateOf(true)
    private var refreshing by mutableStateOf(false)
    private fun open() {
        rule.setContent {
            DshTheme(darkTheme = false) { PersonalModelFooter(host, session, active, en, enabled && !refreshing, refreshing) }
        }
    }
    private fun chip(id: String) = rule.onNodeWithTag(ChatModelSheetTags.window(id))
    private fun team() = rule.onNodeWithTag(ChatModelSheetTags.Team)
    private fun verify() = rule.onNodeWithTag(ChatModelSheetTags.VerifyAgain)
    private fun retry(name: String) = rule.onNodeWithText("$name · ${en.chatReadFailed} · ${en.commonRetry}")

    @Test fun failedInitialReadsNameEachFeatureAndRetryIndependentlyWithoutReportingAWrite() {
        host.failWindowRead = true
        host.failTeamRead = true
        host.failDefaultRead = true
        open()
        verify().assertDoesNotExist()
        rule.onNodeWithText(en.pickerVerifyAgain, substring = true).assertDoesNotExist()
        host.failWindowRead = false
        retry(en.engineModelContextLength).performClick()
        chip("default").assertIsSelected().assertIsEnabled()
        assertEquals(listOf("root"), host.teamReads)
        host.failTeamRead = false
        retry(en.catalogAgentTeam).performClick()
        team().assertIsOn().assertIsEnabled()
        host.failDefaultRead = false
        retry(en.catalogAgentTeam + " · " + en.featuresNewChatDefault).performClick()
        // The host does not expose a default. No empty or broken row should remain.
        rule.onNodeWithTag(ChatModelSheetTags.TeamDefault).assertDoesNotExist()
        rule.onNodeWithText(en.chatReadFailed, substring = true).assertDoesNotExist()
        assertEquals(listOf("m", "m"), host.windowReads)
        assertEquals(listOf("root", "root"), host.teamReads)
        assertEquals(emptyList<String>(), host.windowWrites)
        assertEquals(emptyList<Boolean>(), host.teamWrites)
        assertEquals(emptyList<Boolean>(), host.defaultWrites)
    }

    @Test fun windowFailureKeepsTheActiveCardSelectedAndOtherModelsAvailable() {
        host.failWindowRead = true
        val selected = mutableListOf<ModelSelection>()
        val groups = listOf(ProviderGroup("p", "Provider", listOf(model, ModelInfo("p", "next", "Next"))))
        rule.setContent {
            DshTheme(darkTheme = false) {
                CompositionLocalProvider(LocalChatModelExtras provides host) {
                    ModelPickerBody(groups, ModelSelection("p", "m"), canReselect = false, selecting = null,
                        query = "", strings = en, sessionId = null, readOnly = false, onQueryChange = {},
                        onSelect = { selected += it }, onEffort = {}, onReselect = {}, onManage = {}, interruptClose = {})
                }
            }
        }
        retry(en.engineModelContextLength).assertExists()
        rule.onNodeWithTag(ChatModelSheetTags.modelRow("p", "m")).assertIsSelected()
        rule.onNodeWithTag(ChatModelSheetTags.modelRow("p", "next")).assertIsEnabled().performClick()
        assertEquals(listOf(ModelSelection("p", "next")), selected)
    }

    @Test fun failedTeamHistoryPreflightIsAReadAndRetryDoesNotToggleTheTeam() {
        open()
        team().assertIsOn()
        host.failTeamRead = true
        team().performClick()
        team().assertIsOn().assertIsNotEnabled()
        verify().assertDoesNotExist()
        host.failTeamRead = false
        retry(en.catalogAgentTeam).performClick()
        team().assertIsOn().assertIsEnabled()
        assertEquals(emptyList<Boolean>(), host.teamWrites)
    }

    @Test fun equalFixedSizeRestoresDefaultOnceAndReadOnlyRefreshDoesNotInterruptAWrite() {
        open()
        rule.onNodeWithText(en.pickerSupportsImage, substring = true).assertExists()
        rule.onNodeWithText(en.pickerPairedRoutes).assertExists()
        chip("fixed").assertDoesNotExist()
        chip("default").assertIsSelected().performClick()
        chip("default").assertIsSelected().performClick()
        val hold = CompletableDeferred<Unit>()
        host.holdWrite = hold
        val action = checkNotNull(chip("extended").fetchSemanticsNode().config[SemanticsActions.OnClick].action)
        rule.runOnIdle { action(); action(); enabled = false }
        chip("extended").assertIsNotSelected().assertIsNotEnabled()
        chip("default").assertIsSelected()
        rule.runOnIdle { hold.complete(Unit) }
        chip("extended").assertIsSelected().assertIsNotEnabled()
        enabled = true
        chip("extended").assertIsEnabled()
        rule.runOnIdle {
            assertEquals(listOf("default", "extended"), host.windowWrites)
            assertEquals(listOf("m"), host.windowReads)
            assertEquals(listOf("root"), host.teamReads)
        }
    }

    @Test fun failedSaveKeepsLastConfirmedSizeUntilExplicitReadAndNeverReplaysTheWrite() {
        host.failWindow = true
        open()
        chip("extended").performClick()
        chip("default").assertIsSelected().assertIsNotEnabled()
        chip("extended").assertIsNotSelected().assertIsNotEnabled()
        host.failWindowRead = true
        verify().performClick()
        rule.onNodeWithText(en.pickerVerifyAgain, substring = true).assertExists()
        host.failWindowRead = false
        host.window = host.window.copy(tokens = 500_000, current = "extended", revision = "r2")
        verify().performClick()
        chip("extended").assertIsSelected().assertIsEnabled()
        verify().assertDoesNotExist()
        assertEquals(listOf("extended"), host.windowWrites)
        assertEquals(listOf("m", "m", "m"), host.windowReads)
        assertEquals(listOf("root"), host.teamReads)
    }

    @Test fun oldConfirmationCannotReplaceTheNewModelsCapabilities() {
        val hold = CompletableDeferred<Unit>()
        host.holdWrite = hold
        open()
        chip("extended").performClick().assertIsNotEnabled()
        active = model.copy(id = "other")
        chip("extended").assertDoesNotExist()
        rule.runOnIdle { hold.complete(Unit) }
        rule.onNodeWithText(en.pickerContextWindow("1M") + " · " + en.pickerTextInput).assertExists()
        chip("default").assertDoesNotExist()
        verify().assertDoesNotExist()
        assertEquals(listOf("m", "other"), host.windowReads)
    }

    @Test fun remoteWindowIsInformationalAndNewChatHasNoTeamControl() {
        host.local = false
        session = null
        open()
        rule.onNodeWithText(en.pickerContextWindow("272K"), substring = true).assertExists()
        chip("default").assertDoesNotExist()
        team().assertDoesNotExist()
        assertEquals(emptyList<String>(), host.teamReads)
        assertEquals(emptyList<String>(), host.windowWrites)
    }

    @Test fun traeWebChangesReloadAnIdleWindowWithoutCancellingOrReplayingAPendingSave() {
        active = model.copy(provider = "trae")
        host.window = PersonalWindow(1_000_000, choices = listOf(WindowChoice("regular", 256_000),
            WindowChoice("max", 1_000_000)), current = "max", revision = "r1", scope = "max-mode")
        open()
        chip("max").assertIsSelected()
        rule.onNodeWithText(en.pickerMaxModeScope).assertExists()
        refreshing = true
        chip("regular").assertIsNotEnabled()
        host.window = host.window.copy(tokens = 256_000, current = "regular", revision = "r2")
        refreshing = false
        chip("regular").assertIsSelected()
        val hold = CompletableDeferred<Unit>()
        host.holdWrite = hold
        chip("max").performClick().assertIsNotEnabled()
        active = active.copy(name = "Updated")
        chip("regular").assertIsSelected().assertIsNotEnabled()
        rule.runOnIdle { hold.complete(Unit) }
        chip("max").assertIsSelected().assertIsEnabled()
        assertEquals(listOf("m", "m"), host.windowReads)
        assertEquals(listOf("max"), host.windowWrites)
        assertEquals(listOf("root"), host.teamReads)
    }

    @Test fun oneDistinctSizeIsInformationOnlyAndUnverifiedHistoryDisablesTheSwitch() {
        host.window = host.window.copy(choices = host.window.choices.filter { it.id != "extended" })
        host.mode = ModelTeamMode(true, null)
        open()
        chip("default").assertDoesNotExist()
        rule.onNodeWithText(en.pickerContextWindow("272K"), substring = true).assertExists()
        team().assertIsNotEnabled()
    }

    @Test fun disableUsesFreshHistoryAndWaitsForExplicitConfirmation() {
        open()
        team().assertIsOn()
        host.mode = ModelTeamMode(true, true)
        team().performClick()
        rule.onNodeWithText(en.pickerTeamDisableNote).assertExists()
        rule.onNodeWithText(en.commonCancel).performClick()
        team().assertIsOn().assertIsEnabled()
        assertEquals(emptyList<Boolean>(), host.teamWrites)
        team().performClick()
        rule.onNode(hasText(en.pickerTeamDisable) and hasClickAction()).performClick()
        team().assertIsOff().performClick()
        team().assertIsOn()
        assertEquals(listOf(false, true), host.teamWrites)
    }

    @Test fun changingNewChatTeamDefaultIsIndependentOfTheCurrentRootMode() {
        host.default = TeamDefault(false, 1, true)
        open()
        team().assertIsOn()
        val next = rule.onNodeWithTag(ChatModelSheetTags.TeamDefault)
        next.assertIsOff().performClick()
        next.assertIsOn()
        team().assertIsOn().performClick()
        team().assertIsOff()
        next.assertIsOn()
        rule.runOnIdle {
            assertEquals(listOf(true), host.defaultWrites)
            assertEquals(listOf(false), host.teamWrites)
            session = null
        }
        next.assertDoesNotExist()
    }

    @Test fun ignoredTeamWriteLeavesTheOriginalValueAndRequiresManualRead() {
        host.ignoreTeam = true
        open()
        team().performClick()
        team().assertIsOn().assertIsNotEnabled()
        verify().performClick()
        team().assertIsOn().assertIsEnabled()
        verify().assertDoesNotExist()
        assertEquals(listOf(false), host.teamWrites)
    }

    @Test fun leavingDuringPreflightDoesNotWriteToTheOldRootOrOfferAToggleForAChild() {
        open()
        team().assertIsOn()
        val hold = CompletableDeferred<Unit>()
        host.holdTeam = hold
        team().performClick().assertIsNotEnabled()
        rule.runOnIdle { host.holdTeam = null; session = "child" }
        team().assertDoesNotExist()
        rule.runOnIdle { hold.complete(Unit) }
        team().assertDoesNotExist()
        verify().assertDoesNotExist()
        assertEquals(emptyList<Boolean>(), host.teamWrites)
    }
}

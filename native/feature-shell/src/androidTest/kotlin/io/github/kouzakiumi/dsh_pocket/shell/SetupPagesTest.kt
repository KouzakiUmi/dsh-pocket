package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import io.github.kouzakiumi.dsh_pocket.chat.ChatPreferences
import io.github.kouzakiumi.dsh_pocket.chat.ChatTableTint
import io.github.kouzakiumi.dsh_pocket.chat.LocalChatPreferences
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsScaffold
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.design.FeatureKind
import io.github.kouzakiumi.dsh_pocket.core.design.FeatureEmptyView
import io.github.kouzakiumi.dsh_pocket.core.design.LocalFeatureTileStyle
import io.github.kouzakiumi.dsh_pocket.core.design.FeatureTile
import io.github.kouzakiumi.dsh_pocket.core.design.TileStyle
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.phoneModeAutoUnlockNote
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonCancel
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonFailedTryAgain
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.FlutterSharedPrefsStore
import io.github.kouzakiumi.dsh_pocket.phoneui.Confirmation
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.performScrollTo

class SetupPagesTest {
    @get:Rule val compose = createComposeRule()
    private val strings = L10n.forTag("en")
    private fun click(tag: String) = compose.onNodeWithTag(tag).performScrollTo().performClick()

    @Test fun localHomeWaitsForTheRunAndRetriesRejectedLoginWithoutMountingSettings() {
        val starting = EngineReport("starting", "arm64", "2", "2", false, true, false)
        var report by mutableStateOf<EngineReport?>(null)
        var first by mutableStateOf(true)
        var connecting by mutableStateOf(false)
        var rejected by mutableStateOf(false)
        var attempts = 0
        compose.setContent {
            DshTheme(darkTheme = false) {
                ManagedHomeLogin(strings, first, report, active = false, failed = false,
                    connecting = connecting, loginFailed = rejected, connect = {
                        attempts++
                        first = false
                        connecting = true
                        rejected = false
                    }, chooseControls = {}) {
                    SideEffect { fail("Normal startup must not open engine settings") }
                }
            }
        }
        compose.onNodeWithTag("home-login-progress").assertIsDisplayed()
        compose.runOnIdle { report = starting }
        compose.onNodeWithTag("home-login-controls").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(0, attempts)
            report = starting.copy(phase = "running")
        }
        compose.onNodeWithTag("home-login-progress").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(1, attempts)
            connecting = false
            rejected = true
        }
        compose.onNodeWithTag("home-login-retry").assertIsDisplayed()
        compose.runOnIdle { report = starting.copy(phase = "running", generation = 2) }
        compose.runOnIdle { assertEquals(1, attempts) }
        compose.onNodeWithTag("home-login-retry").performClick()
        compose.runOnIdle { assertEquals(2, attempts) }
        compose.onNodeWithTag("home-login-retry").assertDoesNotExist()
    }

    @Test fun localHomeKeepsManualAndRecoveryChoicesEvenWhenTheRuntimeChanges() {
        val normal = EngineReport("running", "arm64", "2", "2", false, true, false)
        val cases = listOf(normal.copy(phase = "installed"), normal.copy(phase = "error"),
            normal.copy(safe = true), normal.copy(maintenance = true), normal.copy(rootProgress = RootProgress.Review),
            normal) // Returning from the remote picker or signing out.
        var index by mutableIntStateOf(0)
        var settled by mutableStateOf(false)
        compose.setContent {
            DshTheme(darkTheme = false) {
                key(index) {
                    ManagedHomeLogin(strings, index != cases.lastIndex, if (settled) normal else cases[index],
                        active = false, failed = false, connecting = false, loginFailed = false,
                        connect = { fail("Wait for the user's start or sign-in choice") }, chooseControls = {}) {
                        androidx.compose.material3.Text("Manual controls")
                    }
                }
            }
        }
        for (i in cases.indices) {
            compose.runOnIdle { index = i; settled = false }
            compose.onNodeWithText("Manual controls").assertIsDisplayed()
            compose.runOnIdle { settled = true }
            compose.onNodeWithText("Manual controls").assertIsDisplayed()
        }
    }

    @Test fun embeddedEngineBackAndArrowReturnToSettingsOnceAndDoNotLoop() {
        var settings by mutableStateOf(false)
        var remote by mutableStateOf(false)
        var opens by mutableIntStateOf(0)
        var exits = 0
        var modal by mutableStateOf(true)
        lateinit var back: androidx.activity.OnBackPressedDispatcher
        val report = EngineReport("installed", "arm64", "2", "2", false, true, false)
        compose.setContent {
            DshTheme(darkTheme = false) {
                val holder = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
                back = checkNotNull(androidx.activity.compose.LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
                androidx.activity.compose.BackHandler { exits++ }
                if (settings) androidx.activity.compose.BackHandler { settings = false }
                else holder.SaveableStateProvider("login") {
                    val home = androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(SignedOutPage.InitialEngine) }
                    if (remote) androidx.activity.compose.BackHandler { remote = false }
                    else SignedOutEngine(strings, home, report, connecting = false,
                        loginFailed = false, readFailed = false, remoteLost = true,
                        settings = { opens++; settings = true }, remote = { remote = true }, signIn = { fail() }) { leave ->
                        androidx.compose.material3.TextButton(onClick = leave) { androidx.compose.material3.Text("Engine arrow") }
                        androidx.activity.compose.BackHandler(modal) { modal = false }
                    }
                }
            }
        }
        fun pressBack() {
            compose.runOnIdle { back.onBackPressed() }
            compose.waitForIdle()
        }
        pressBack()
        compose.onNodeWithText("Engine arrow").assertIsDisplayed()
        assertEquals(0, opens)
        pressBack()
        assertEquals(1, opens)
        assertTrue(settings)
        pressBack()
        compose.onNodeWithText(strings.desktopWindowTrayTip).assertIsDisplayed()
        compose.onNodeWithText(strings.remoteErrSignIn).assertDoesNotExist()
        compose.onNodeWithTag("home-remote-host").performScrollTo().performClick()
        compose.runOnIdle { assertTrue(remote) }
        pressBack()
        compose.onNodeWithTag("home-local-controls").performClick()
        compose.runOnIdle { remote = true }
        pressBack()
        compose.onNodeWithText("Engine arrow").performClick()
        compose.onNodeWithTag("home-settings").assertExists()
        assertEquals(1, opens)
        assertEquals(0, exits)
        pressBack()
        assertEquals(1, exits)
    }

    @Test fun backDismissesCandidatesAndArgumentHintsBeforeLeavingTheConversation() {
        var left = false
        var stage by mutableIntStateOf(0)
        lateinit var back: androidx.activity.OnBackPressedDispatcher
        compose.setContent {
            back = checkNotNull(androidx.activity.compose.LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
            androidx.activity.compose.BackHandler { left = true }
            if (stage < 2) {
                val kind = if (stage == 0) "empty" else "hint"
                PaletteView(listOf(mapOf("kind" to kind, "title" to "Preview") to null),
                    dismiss = { stage++ }) { _, _ -> fail("Back must not pick a command") }
            }
        }
        for (next in 1..2) {
            compose.onNodeWithTag("composer-candidates").assertExists()
            compose.runOnIdle { back.onBackPressed() }
            compose.runOnIdle { assertEquals(next, stage); assertFalse(left) }
        }
        compose.onNodeWithTag("composer-candidates").assertDoesNotExist()
        compose.runOnIdle { back.onBackPressed(); assertTrue(left) }
    }

    @Test fun tableTintPreviewFollowsTheSelectedRadioRow() {
        compose.setContent {
            var choice by remember { mutableStateOf(ChatTableTint.Follow) }
            DshTheme(darkTheme = false) {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    TableTintSection(strings, choice, true) { choice = it }
                }
            }
        }
        compose.onNodeWithTag("table-tint-follow").assertIsSelected()
        click("table-tint-fill")
        compose.onNodeWithTag("table-tint-follow").assertIsNotSelected()
        compose.onNodeWithTag("table-tint-fill").assertIsSelected()
        click("table-tint-none")
        compose.onNodeWithTag("table-tint-none").assertIsSelected()
    }

    @Test fun slimModeSwitchShowsCommunityAndTogglesSimpleMode() {
        var simple by mutableStateOf(false)
        compose.setContent {
            DshTheme(darkTheme = false) {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    SlimModeSection(strings, shown = !simple, enabled = true) { shown -> simple = !shown }
                }
            }
        }
        compose.onNodeWithText(strings.slimTitle).assertIsDisplayed()
        compose.onNodeWithTag("switch-slim-community").assertIsOn().performClick()
        compose.runOnIdle { assertTrue(simple) }
        compose.onNodeWithTag("switch-slim-community").assertIsOff()
    }

    @Test fun featureEmptyViewsFollowTheSharedStyleAndRetainDisabledWorkspaceActions() {
        var available by mutableStateOf(false)
        var opens = 0
        compose.setContent {
            DshTheme(darkTheme = false) {
                val style = if (available) TileStyle.geometric else TileStyle.glassy
                CompositionLocalProvider(LocalFeatureTileStyle provides style) {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        FeatureEmptyView(FeatureKind.subagents, strings.botsNoSubagents, compact = true)
                        FeatureEmptyView(FeatureKind.workspace, strings.remoteWorkspaceEmpty,
                            message = strings.remoteWorkspaceEmptyHint, enabled = available,
                            action = strings.remoteWorkspaceAdd to { opens += 1 })
                    }
                }
            }
        }
        compose.onNodeWithText(strings.botsNoSubagents).assertExists()
        compose.onNodeWithText(strings.remoteWorkspaceAdd).assertIsNotEnabled()
        compose.runOnIdle { available = true }
        compose.onNodeWithText(strings.remoteWorkspaceAdd).performScrollTo().assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(1, opens) }
    }

    @Test fun desktopIconGridKeepsTheSelectedAliasAndRequiresAnImageBeforePinning() {
        var pins = 0
        val host = object : PictureShortcutHost {
            override val images = listOf("mist", "night", "frost", "ink").associateWith { android.R.drawable.ic_menu_gallery }
            override fun install() = Unit
            override fun entry(): android.content.ComponentName = error("No launcher operation during preview")
            override fun current() = "mist"
            override suspend fun select(id: String) = id
            override suspend fun pinPicture(
                label: String, bitmap: android.graphics.Bitmap, onPinned: android.content.IntentSender,
            ): PicturePinResult {
                pins++
                return PicturePinResult.Asked
            }
        }
        compose.setContent { DshTheme(darkTheme = false) { LauncherSettings(strings, host) {} } }
        compose.waitUntil(5_000) {
            compose.onAllNodes(hasTestTag("app-icon-mist") and isSelected()).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("app-icon-night").performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodes(hasTestTag("app-icon-night") and isSelected()).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText(strings.iconShortcutRow).performScrollTo().performClick()
        compose.onNodeWithTag("shortcut-pick").assertExists()
        compose.onNodeWithTag("shortcut-name").performTextReplacement("My app")
        compose.onNodeWithTag("shortcut-add").assertIsNotEnabled()
        compose.onNodeWithTag("shortcut-settings").assertDoesNotExist()
        compose.onNodeWithContentDescription(strings.commonClose).performClick()
        compose.onNodeWithTag("app-icon-night").assertIsSelected()
        compose.runOnIdle { assertEquals(0, pins) }
    }

    @Test fun pickerUsesTheSameThreeSetsAsTheFeatureCardsAndCanSwitchWhileDark() {
        compose.setContent {
            var choice by remember { mutableStateOf(TileStyle.duotone) }
            DshTheme(darkTheme = choice != TileStyle.duotone) {
                Column {
                    TileStylePicker(strings, choice, true) { choice = it }
                    androidx.compose.foundation.layout.Row {
                        for (kind in FeatureKind.entries) FeatureTile(kind, 20.dp, choice)
                    }
                }
            }
        }
        for (style in TileStyle.entries) {
            compose.onNodeWithTag("tile-style-" + style.name).performClick().assertIsSelected()
        }
    }

    @Test fun logSearchFollowsNewRowsAndCloseRestoresTheOriginalView() {
        val stream = kotlinx.coroutines.flow.MutableStateFlow(listOf("startup", "ready"))
        compose.setContent { DshTheme(darkTheme = false) { EngineLogCard(stream, strings) } }
        compose.onNodeWithTag("engine-log-search").performClick()
        compose.onNodeWithTag("engine-log-filter").performTextInput("START")
        compose.onNodeWithText("ready").assertDoesNotExist()
        compose.onNodeWithText("startup").assertExists()
        stream.value = stream.value + "restart"
        compose.waitUntil(5_000) { compose.onAllNodesWithText("restart").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("engine-log-close").performClick()
        compose.onNodeWithText("ready").assertExists()
    }

    @Test fun longLogSwipesAndEdgeFlingsStayInsideTheLogButTheRestOfThePageScrolls() {
        val stream = kotlinx.coroutines.flow.MutableStateFlow(List(120) { "line-$it" })
        lateinit var page: LazyListState
        compose.setContent {
            DshTheme(darkTheme = false) {
                page = rememberLazyListState(initialFirstVisibleItemIndex = 1)
                DshSettingsScaffold(title = "Engine", listState = page, showLargeTitle = false) {
                    item { Spacer(Modifier.fillMaxWidth().height(300.dp)) }
                    item { EngineLogCard(stream, strings) }
                    item { Spacer(Modifier.fillMaxWidth().height(1400.dp)) }
                }
            }
        }
        compose.waitUntil(5_000L) { compose.onAllNodesWithText("line-119").fetchSemanticsNodes().isNotEmpty() }
        fun position() = compose.runOnIdle { page.firstVisibleItemIndex to page.firstVisibleItemScrollOffset }
        val initial = position()
        val log = compose.onNodeWithTag("engine-log-lines")
        // The newest line is at the bottom. Swiping further up must not scroll the outer page.
        log.performTouchInput { swipeUp(durationMillis = 110) }
        assertEquals(initial, position())
        compose.onNodeWithText("line-119").assertIsDisplayed()
        log.performTouchInput { swipeDown() }
        compose.onNodeWithText("line-119").assertIsNotDisplayed()
        assertEquals(initial, position())
        log.performScrollToIndex(119)
        compose.onNodeWithText("line-0").assertIsDisplayed()
        log.performTouchInput { swipeDown(durationMillis = 110) }
        assertEquals(initial, position())
        compose.onNodeWithText("line-0").assertIsDisplayed()
        // Start on the card header, outside the scrolling list. The page can move freely.
        compose.onNodeWithTag("engine-log-card").performTouchInput { swipeDown(startY = 12f) }
        assertNotEquals(initial, position())
    }

    @Test fun aShortLogStillLetsThePageScrollAndCopyAllUsesTheLatestSnapshot() {
        val stream = kotlinx.coroutines.flow.MutableStateFlow(listOf("ready"))
        lateinit var page: LazyListState
        compose.setContent {
            DshTheme(darkTheme = false) {
                page = rememberLazyListState()
                DshSettingsScaffold(title = "Engine", listState = page, showLargeTitle = false) {
                    item { EngineLogCard(stream, strings) }
                    item { Spacer(Modifier.fillMaxWidth().height(1400.dp)) }
                }
            }
        }
        stream.value = stream.value + "[redacted]"
        compose.waitUntil(5_000L) { compose.onAllNodesWithText("[redacted]").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("engine-log-copy").performClick()
        compose.runOnIdle {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val clipboard = checkNotNull(context.getSystemService(android.content.ClipboardManager::class.java))
            assertEquals("ready\n[redacted]", clipboard.primaryClip?.getItemAt(0)?.text?.toString())
        }
        compose.onNodeWithTag("engine-log-lines").performTouchInput { swipeUp() }
        compose.runOnIdle { assertTrue(page.firstVisibleItemIndex > 0 || page.firstVisibleItemScrollOffset > 0) }
    }

    @Test fun liveTailFollowsAtTheBottomButLeavesHistoryInPlaceWhenTheRingRotates() {
        val stream = kotlinx.coroutines.flow.MutableStateFlow(List(120) { "record-$it" })
        compose.setContent { DshTheme(darkTheme = true) { EngineLogCard(stream, strings) } }
        compose.waitUntil(5_000L) { compose.onAllNodesWithText("record-119").fetchSemanticsNodes().isNotEmpty() }
        stream.value = stream.value + "record-120"
        compose.waitUntil(5_000L) { compose.onAllNodesWithText("record-120").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("record-120").assertIsDisplayed()
        val log = compose.onNodeWithTag("engine-log-lines")
        log.performScrollToIndex(40)
        val anchor = compose.onNodeWithText("record-80").assertIsDisplayed()
        val before = anchor.fetchSemanticsNode().boundsInRoot
        stream.value = stream.value.drop(15) + List(23) { "repeat" }
        compose.waitUntil(5_000L) {
            compose.onAllNodesWithText(strings.phoneLogLineCount(129L)).fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals(before, anchor.assertIsDisplayed().fetchSemanticsNode().boundsInRoot)
        log.performScrollToIndex(0)
        stream.value = stream.value + "latest"
        compose.waitUntil(5_000L) { compose.onAllNodesWithText("latest").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("latest").assertIsDisplayed()
    }

    @Test fun changingTheChosenAppRequiresConfirmingAgainAndDoesNotSend() {
        val targets = listOf(RouteTarget("First", "test.one"), RouteTarget("Second", "test.two"))
        var selected: String? = null
        var prepared: PreparedPhoneRoute? = null
        val review = PhoneRouteReview("Summary", "rev", targets, { true }, {}) { target ->
            selected = target.packageName
            PreparedPhoneRoute("b".repeat(32), { true }) {}
        }
        compose.setContent {
            DshTheme(darkTheme = false) {
                PhoneRouteReviewDialog(strings, { review }, { true }, {}) { prepared = it }
            }
        }
        compose.onNodeWithTag("route-prepare").assertIsNotEnabled()
        click("route-app-test.one")
        click("route-check")
        compose.onNodeWithTag("route-prepare").assertIsEnabled()
        click("route-app-test.two")
        compose.onNodeWithTag("route-prepare").assertIsNotEnabled()
        click("route-check")
        compose.onNodeWithTag("route-prepare").performClick()
        compose.runOnIdle {
            assertEquals("test.two", selected)
            assertFalse(checkNotNull(prepared).sending)
        }
    }

    @Test fun safeModeOffersCancelDirectStartAndAnExplicitChoiceToMovePreflightFiles() {
        val move = SafeRepair.Move(listOf(EngineHazard("/root/.env", false)))
        val actions = mutableListOf<EngineRecovery>()
        var cancelled = false
        compose.setContent {
            DshTheme(darkTheme = false) {
                SafeRepairDialog(strings, move, dismiss = { cancelled = true }, confirm = { actions.add(it) })
            }
        }
        compose.onNodeWithText("/root/.env", substring = true).assertExists()
        compose.onNodeWithText(strings.commonCancel).performClick()
        compose.runOnIdle { assertTrue(cancelled && actions.isEmpty()) }
        compose.onNodeWithTag("engine-safe-direct").performClick()
        compose.runOnIdle { assertEquals(listOf(SafeRepair.Profile(true)), actions) }
        compose.onNodeWithTag("engine-repair-confirm").performClick()
        compose.runOnIdle { assertEquals(listOf(SafeRepair.Profile(true), move), actions) }
    }

    @Test fun localRecoveryRequiresExplicitChoicesAndNeverOpensFilesWhenNoScopeIsShared() {
        val report = EngineReport("installed", null, "2", "2", false, true, false,
            files = EngineFiles(available = true))
        val changes = mutableListOf<EngineRecovery>()
        val fake = object : EngineRecoveryHost {
            override suspend fun recover(expected: EngineReport, request: EngineRecovery) = error("No real operation")
            override fun openEngineFiles(activity: android.app.Activity, expected: EngineReport) =
                error("No documents scope")
        }
        compose.setContent {
            DshTheme(darkTheme = false) {
                var ask by remember { mutableStateOf<EngineRecovery?>(null) }
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    EngineFileSettings(fake, strings, report, true, { ask = it }, { changes.add(it) })
                }
                ask?.let { action ->
                    EngineRecoveryDialog(strings, report, action, dismiss = { ask = null }) {
                        changes.add(it)
                        ask = null
                    }
                }
            }
        }
        click("saf-open-documents-ui")
        compose.onNodeWithText(strings.fileSharingMountGuideEnableFirst, substring = true).assertExists()
        compose.onNodeWithText(strings.commonClose).performClick()
        for (tag in listOf("saf-root-maintenance", "workspace-recovery", "engine-uninstall", "engine-reset")) {
            click(tag)
            compose.onNodeWithText(strings.commonCancel).performClick()
        }
        assertTrue(changes.isEmpty())
        click("engine-reset")
        compose.onNodeWithTag("engine-keep-ui").assertIsOn()
        compose.onNodeWithTag("engine-keep-plugins").assertIsOff()
        click("engine-keep-plugins")
        compose.onNodeWithText(strings.phoneResetBodyChatsWorkspaces).assertExists()
        compose.onNodeWithTag("engine-reset-confirm").performClick()
        compose.runOnIdle { assertEquals(listOf(EngineRecovery.Reset(true, true)), changes) }
    }

    @Test fun diagnosticsRetryAndEvictedPhoneCounterCannotExportAnotherRecord() {
        val id = "ac079df0-aab0-4a9b-95f7-85628e82d333-7"
        val host = object : PhoneTraceHost {
            var reads = 0
            val attempts = mutableListOf<String>()
            override suspend fun phoneTraces(): List<PhoneTraceEntry> {
                if (++reads == 1) error("Busy")
                return listOf(PhoneTraceEntry.from(mapOf(
                    "trace_id" to id, "task_id" to 7L, "start_ms" to 100, "end_ms" to 500,
                    "completed" to true, "call_count" to 2, "calls_truncated" to false, "waits_truncated" to false,
                )))
            }
            override suspend fun phoneTrace(id: String): PhoneTraceReport? {
                attempts.add(id)
                return null
            }
        }
        compose.setContent { DshTheme(darkTheme = false) { PhoneTracePage(host, strings, null) {} } }
        click("trace-retry")
        click("trace-copy-0")
        compose.onNodeWithText(strings.commonFailedTryAgain).assertExists()
        compose.runOnIdle { assertEquals(listOf(id), host.attempts) }
    }

    @Test fun diagnosticsWaitsForDeliberateLaunchChangesAndGuardianCancelNeverTouchesRuntime() {
        val engine = object : EngineLaunchHost {
            @Volatile var value = EngineLaunchOptions(
                EngineReport("installed", "arm64", "1", "1", false, true, false),
                root = true, direct = true, tawc = false, directAvailable = true, tawcAvailable = false,
                actual = null, selected = "direct", failed = true, fallback = null,
            )
            val writes = java.util.concurrent.CopyOnWriteArrayList<Pair<LaunchMethod, Boolean>>()
            override fun launchOptions() = value
            override fun changeLaunch(expected: EngineLaunchOptions, method: LaunchMethod, enabled: Boolean): EngineLaunchOptions {
                check(expected == value && expected.canChange(method))
                writes.add(method to enabled)
                value = when (method) {
                    LaunchMethod.Root -> value.copy(root = enabled)
                    LaunchMethod.Direct -> value.copy(direct = enabled)
                    LaunchMethod.Tawc -> error("Unavailable")
                }
                return value
            }
            override fun read() = value.engine
            override fun observe(onChange: () -> Unit): () -> Unit = {}
            override fun currentRun(): ManagedEngineRun? = null
            override fun automaticSafeMode(enabled: Boolean) = error("Recovery is independent")
            override suspend fun perform(action: EngineAction, expected: EngineReport) = error("Never launch")
        }
        compose.setContent {
            DshTheme(darkTheme = false) {
                io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsScaffold(title = "Test") {
                    item { EngineLaunchSection(engine, strings) }
                }
            }
        }
        fun waitFor(tag: String) = compose.waitUntil(5_000L) {
            compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
        }
        waitFor("personal-root-enabled")
        compose.onNodeWithTag("ordinary-direct-enabled").assertIsNotEnabled()
        compose.onNodeWithTag("return-compatible").assertDoesNotExist()
        click("export-root-guardian")
        compose.onNodeWithTag("export-root-confirm").assertExists()
        compose.onNodeWithText(strings.commonCancel).performClick()
        assertTrue(engine.writes.isEmpty())
        click("personal-root-enabled")
        waitFor("return-compatible")
        compose.onNodeWithTag("ordinary-direct-enabled").assertIsEnabled()
        compose.onNodeWithTag("tawc-engine").assertIsNotEnabled()
        click("return-compatible")
        compose.waitUntil(5_000L) { engine.writes.size == 2 }
        assertEquals(listOf(LaunchMethod.Root to false, LaunchMethod.Direct to false), engine.writes.toList())
    }

    private class MaintenanceEngine : RootMaintenanceHost, EngineRecoveryHost {
        @Volatile var snapshot = EngineReport("installed", "arm64", "2", "2", true, true, true)
        val calls = java.util.concurrent.CopyOnWriteArrayList<String>()
        override fun read() = snapshot
        override fun observe(onChange: () -> Unit): () -> Unit = {}
        override fun currentRun(): ManagedEngineRun? = null
        override fun automaticSafeMode(enabled: Boolean) = error("Never change automatic recovery")
        override fun openMaintenanceFiles(activity: android.app.Activity): Boolean = false
        override fun openEngineFiles(activity: android.app.Activity, expected: EngineReport) = false
        override suspend fun recover(expected: EngineReport, request: EngineRecovery) {
            check(expected == snapshot && expected.allows(request) && request == EngineRecovery.CancelRestart)
            calls.add("cancel")
            snapshot = expected.copy(phase = "installed", rootProgress = null)
        }
        override suspend fun disableMaintenance(expected: EngineReport) {
            check(expected == snapshot && expected.maintenance)
            calls.add("disable")
            snapshot = expected.copy(maintenance = false)
        }
        override suspend fun perform(action: EngineAction, expected: EngineReport) {
            check(expected == snapshot && action in expected.actions())
            calls.add(action.name)
            snapshot = if (action == EngineAction.RECHECK) expected.copy(phase = "installed", rootProgress = null)
                else expected.copy(phase = "running")
        }
    }

    @Test fun reviewRequiresExplicitRecheckBeforeTheTwoManualStartChoices() {
        val engine = MaintenanceEngine()
        engine.snapshot = engine.snapshot.copy(phase = "error", rootProgress = RootProgress.Review, maintenance = false)
        compose.setContent { DshTheme(darkTheme = false) { EngineStatus(engine, strings, back = {}) } }
        compose.waitUntil(5_000L) {
            compose.onAllNodesWithTag("engine-recheck").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("engine-capsule-start").assertDoesNotExist()
        click("engine-recheck")
        compose.waitUntil(5_000L) { engine.calls.isNotEmpty() && engine.snapshot.rootProgress == null }
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag("engine-capsule-start"))
        compose.onNodeWithTag("engine-capsule-start").assertIsEnabled()
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag("engine-normal"))
        compose.onNodeWithTag("engine-normal").assertIsEnabled()
        assertEquals(listOf("RECHECK"), engine.calls.toList())
    }

    private fun showMaintenance(): MaintenanceEngine {
        val engine = MaintenanceEngine()
        compose.setContent { DshTheme(darkTheme = false) { EngineStatus(engine, strings, back = {}) } }
        compose.waitUntil(5_000L) {
            compose.onAllNodesWithTag("root-maintenance-banner").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("engine-capsule-start").assertDoesNotExist()
        assertTrue(engine.calls.isEmpty())
        return engine
    }

    @Test fun maintenanceExitOnlyKeepsSafeModeAndBothManualActions() {
        val engine = showMaintenance()
        click("root-maintenance-banner-exit-only")
        compose.waitUntil(5_000L) {
            compose.onAllNodesWithTag("engine-capsule-start").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("engine-capsule-start").assertIsEnabled()
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag("engine-normal"))
        compose.onNodeWithTag("engine-normal").assertIsEnabled()
        compose.onNodeWithTag("root-maintenance-banner").assertDoesNotExist()
        assertEquals(listOf("disable"), engine.calls.toList())
        assertTrue(engine.snapshot.safe)
    }

    @Test fun maintenanceRestartKeepsTheSafeProfileAndWaitsForTheLockToClear() {
        val engine = showMaintenance()
        click("root-maintenance-banner-exit")
        compose.waitUntil(5_000L) { engine.calls.size == 2 }
        assertEquals(listOf("disable", "START"), engine.calls.toList())
        assertTrue(engine.snapshot.safe)
    }

    @Test fun confirmedSetupResumesOnlyAfterDisclosureAndDoesNotApplyAnUnselectedMode() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "test-setup-" + java.util.UUID.randomUUID()
        try {
            val store = FlutterSharedPrefsStore(app, name)
            val first = OnboardingPrefs(store)
            val walk = AccessWalk(setOf(AccessFeature.voice, AccessFeature.phone), setOf(AccessItem.mic))
            assertTrue(first.saveStep(SetupStep.Access))
            assertTrue(store.putString(AccessWalk.key, walk.record()))
            assertNull(first.resumeAccess())
            assertTrue(runCatching { first.chooseAccess(walk, Confirmation.Always) }.isFailure)
            assertTrue(store.putBoolean("phone_disclosure_v1", true))
            assertTrue(runCatching { first.chooseAccess(walk, null) }.isFailure)
            assertFalse(store.contains("phone_confirm_pending"))
            assertFalse(store.contains("onboarding_wants_voice"))
            first.chooseAccess(walk, Confirmation.Ask)
            val again = OnboardingPrefs(FlutterSharedPrefsStore(app, name))
            assertEquals(walk, again.resumeAccess())
            assertEquals(Confirmation.Ask.wire, store.string("phone_confirm_pending"))
            assertEquals(true, store.boolean("onboarding_wants_voice"))
            again.finishAccess()
            assertNull(first.resumeAccess())
            assertEquals(SetupStep.Connect, first.read().step)
            assertFalse(store.contains("phone_storage"))
        } finally {
            app.deleteSharedPreferences(name)
        }
    }

    @Test fun bothNoticesAndTheOptionalSlimSelectionRequireConfirmation() {
        var saved: Boolean? = null
        compose.setContent {
            var page by remember { mutableIntStateOf(0) }
            DshTheme(darkTheme = false) {
                when (page) {
                    0 -> WelcomeNotice(strings, false, true) { page++ }
                    1 -> ChannelsNotice(strings, true) { page++ }
                    else -> OnboardingScaffold { SlimOptions(strings, true) { saved = it } }
                }
            }
        }
        for (tag in listOf("notice-Welcome", "notice-Channels", "slim-light", "slim-continue", "slim-community"))
            click(tag)
        compose.runOnIdle { assertNull(saved) }
        click("slim-confirm")
        compose.runOnIdle { assertEquals(true, saved) }
    }

    @Test fun lowMemoryOnlyRecommendsRemoteAndManualChoiceWins() {
        val selections = mutableListOf<String>()
        compose.setContent {
            DshTheme(darkTheme = false) {
                var choice by remember { mutableStateOf<Boolean?>(null) }
                OnboardingScaffold {
                    RuntimeChoice(strings, SetupFootprint(4000, null, null), false, true, choice, { choice = it },
                        local = { selections.add("local") }, remote = { selections.add("remote") })
                }
            }
        }
        click("runtime-continue")
        click("runtime-option-local")
        click("runtime-continue")
        compose.runOnIdle { assertEquals(listOf("remote", "local"), selections) }
    }

    @Test fun returningFromRemoteDoesNotTurnContinueIntoAnEngineInstall() {
        var remotePage by mutableStateOf(false)
        var opened = 0
        compose.setContent {
            DshTheme(darkTheme = false) {
                var choice by remember { mutableStateOf<Boolean?>(null) }
                if (!remotePage) OnboardingScaffold {
                    RuntimeChoice(strings, null, false, true, choice, { choice = it },
                        local = { error("must not start a local installation") },
                        remote = { opened++; remotePage = true })
                }
            }
        }
        click("runtime-option-remote")
        click("runtime-continue")
        compose.onNodeWithTag("runtime-continue").assertDoesNotExist()
        compose.runOnIdle { remotePage = false }
        click("runtime-continue")
        compose.runOnIdle { assertEquals(2, opened) }
    }

    @Test fun keyFormRequiresExplicitSaveAndTrimsWhitespace() {
        val events = mutableListOf<Pair<SetupConnection, String?>>()
        compose.setContent {
            DshTheme(darkTheme = false) {
                OnboardingScaffold { SetupConnect(strings, false, false) { mode, value -> events.add(mode to value) } }
            }
        }
        click("setup-key-open")
        compose.onNodeWithTag("setup-key-save").assertIsNotEnabled()
        compose.onNodeWithTag("setup-key").performScrollTo().performTextInput(" sk-1 2 ")
        compose.runOnIdle { assertTrue(events.isEmpty()) }
        click("setup-key-save")
        compose.runOnIdle { assertEquals(listOf(SetupConnection.ApiKey to "sk-12"), events) }
    }

    @Test fun clearingTheSetupKeyAndSkippingDoesNotSendTheDraft() {
        val events = mutableListOf<Pair<SetupConnection, String?>>()
        compose.setContent {
            DshTheme(darkTheme = false) {
                OnboardingScaffold { SetupConnect(strings, false, false) { mode, value -> events.add(mode to value) } }
            }
        }
        click("setup-key-open")
        compose.onNodeWithTag("setup-key-paste", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("setup-key").performScrollTo().performTextInput("sample")
        compose.onNodeWithTag("setup-key-visible", useUnmergedTree = true).performClick()
        compose.onNodeWithTag("setup-key-clear", useUnmergedTree = true).performClick()
        compose.onNodeWithTag("setup-key-save").assertIsNotEnabled()
        compose.onNodeWithTag("setup-key").performTextInput("unsaved")
        click("setup-key-later")
        compose.runOnIdle { assertEquals(listOf(SetupConnection.Skip to null), events) }
    }

    @Test fun phoneModeHasNoDefaultAndAutomaticModeDisclosesItsLimitsBeforeConfirmation() {
        var saved: Confirmation? = null
        compose.setContent {
            DshTheme(darkTheme = false) {
                SetupPhoneMode(strings, dismiss = {}) { saved = it }
            }
        }
        compose.onNodeWithTag("phone-mode-confirm").assertIsNotEnabled()
        compose.onNodeWithTag("phone-mode-ask").performClick()
        compose.onNodeWithTag("phone-mode-auto-note").assertDoesNotExist()
        compose.onNodeWithTag("phone-mode-auto").performClick()
        compose.onNodeWithText(strings.phoneModeAutoUnlockNote, substring = true).assertExists()
        compose.runOnIdle { assertNull(saved) }
        compose.onNodeWithTag("phone-mode-confirm").performClick()
        compose.runOnIdle { assertEquals(Confirmation.Always, saved) }
    }

    @Test fun settingSearchRevealsOnceAcrossRecycledRowsAndCanRevealAgainOnANewVisit() {
        lateinit var list: LazyListState
        var visit by mutableIntStateOf(0)
        var fallback by mutableStateOf(true)
        var mounts = 0
        compose.setContent {
            DshTheme(darkTheme = false) {
                list = rememberLazyListState()
                key(visit) {
                    val request = rememberSettingFocus("detail")
                    CompositionLocalProvider(LocalSettingFocus provides request) {
                        val expanded = LocalSettingFocus.current?.target == "detail"
                        LazyColumn(Modifier.fillMaxWidth().requiredHeight(180.dp), state = list) {
                            item { Spacer(Modifier.height(120.dp)) }
                            if (expanded) item("detail") {
                                // Performance settings can substitute the parent switch for a disabled effect.
                                val anchor = if (fallback) request?.copy(target = "parent") else request
                                CompositionLocalProvider(LocalSettingFocus provides anchor) {
                                    DisposableEffect(Unit) { mounts++; onDispose {} }
                                    Spacer(settingFocus(if (fallback) "parent" else "detail").fillMaxWidth().height(120.dp))
                                }
                            }
                            items(30) { Spacer(Modifier.height(80.dp)) }
                        }
                    }
                }
            }
        }
        compose.runOnIdle {
            assertTrue(list.firstVisibleItemScrollOffset > 0)
            list.requestScrollToItem(20)
        }
        compose.runOnIdle {
            assertEquals(20, list.firstVisibleItemIndex)
            list.requestScrollToItem(0)
        }
        compose.runOnIdle {
            assertTrue(mounts >= 2)
            assertEquals(0, list.firstVisibleItemScrollOffset)
            fallback = false
        }
        compose.runOnIdle {
            assertEquals(0, list.firstVisibleItemScrollOffset)
            visit++
        }
        compose.runOnIdle { assertTrue(list.firstVisibleItemScrollOffset > 0) }
    }

    @Test fun launcherSettingsRendersWithIconShortcutFocusAnchor() {
        val host = object : PictureShortcutHost {
            override val images = listOf("mist", "night", "frost", "ink").associateWith { android.R.drawable.ic_menu_gallery }
            override fun install() = Unit
            override fun entry(): android.content.ComponentName = error("No launcher operation during preview")
            override fun current() = "mist"
            override suspend fun select(id: String) = id
            override suspend fun pinPicture(
                label: String, bitmap: android.graphics.Bitmap, onPinned: android.content.IntentSender,
            ): PicturePinResult = PicturePinResult.Asked
        }
        compose.setContent {
            DshTheme(darkTheme = false) {
                CompositionLocalProvider(LocalSettingFocus provides rememberSettingFocus("iconShortcutRow")) {
                    LauncherSettings(strings, host) {}
                }
            }
        }
        compose.onNodeWithText(strings.iconShortcutRow).performScrollTo().assertIsDisplayed()
    }

    @Test fun waitingForRootRestartOffersOneCancelActionAndNeverStartsAgain() {
        val engine = MaintenanceEngine()
        engine.snapshot = engine.snapshot.copy(phase = "stopping", rootProgress = RootProgress.Waiting, maintenance = false)
        compose.setContent { DshTheme(darkTheme = false) { EngineStatus(engine, strings, back = {}) } }
        compose.waitUntil(5_000L) {
            compose.onAllNodesWithTag("engine-cancel-restart").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onAllNodesWithText(strings.rootRestartCancel).assertCountEquals(1)
        compose.onAllNodesWithText(strings.rootRestartWaiting).assertCountEquals(1)
        compose.onNodeWithTag("engine-capsule-stop").assertDoesNotExist()
        click("engine-cancel-restart")
        compose.waitUntil(5_000L) { engine.calls.isNotEmpty() && engine.snapshot.rootProgress == null }
        assertEquals(listOf("cancel"), engine.calls.toList())
    }

    @Test fun outdatedRuntimeKeepsItsUpdateConfirmationAndReportsBothVersions() {
        val engine = MaintenanceEngine()
        engine.snapshot = engine.snapshot.copy(installed = "1", maintenance = false)
        compose.setContent { DshTheme(darkTheme = false) { EngineStatus(engine, strings, back = {}) } }
        compose.waitUntil(5_000L) {
            compose.onAllNodesWithTag("engine-capsule-install").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onAllNodesWithText(strings.commonUpdate).assertCountEquals(1)
        compose.onNodeWithTag("engine-capsule-start").assertDoesNotExist()
        click("engine-capsule-install")
        compose.onNodeWithTag("engine-action-confirm").assertExists()
        compose.onNodeWithText(strings.commonCancel).performClick()
        assertTrue(engine.calls.isEmpty())
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(strings.pluginsBundledVersion))
        compose.onNodeWithText(strings.pluginsBundledVersion).assertExists()
        compose.onNodeWithText(strings.hubPluginInstalledVersion).assertExists()
    }

    @Test fun engineHeroShowsVersionsAndOneSetOfConfirmedRunningControls() {
        val host = object : EngineSettingsHost {
            override fun read() = EngineReport(
                "running", "arm64-v8a", "1.2.3", "1.2.3", false, true, false,
                dshVersion = "0.2.1", nodeVersion = "22.11.0", endpointAuthority = "127.0.0.1:3080",
            )
            override fun observe(onChange: () -> Unit): () -> Unit = {}
            override fun automaticSafeMode(enabled: Boolean) = Unit
            override suspend fun perform(action: EngineAction, expected: EngineReport) = Unit
        }
        compose.setContent { DshTheme(darkTheme = false) { EngineStatus(host, strings, back = {}) } }
        compose.waitUntil(5_000L) {
            compose.onAllNodesWithTag("engine-hero").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("engine-hero").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("engine-hero-title").assertTextEquals(strings.phoneEngineLocal)
        compose.onNodeWithText("v0.2.1").assertExists()
        compose.onNodeWithText("v22.11.0").assertExists()
        compose.onNodeWithTag("engine-hero-dsh").assertExists()
        compose.onNodeWithTag("engine-hero-node").assertExists()
        compose.onNodeWithTag("engine-capsule-start").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithTag("engine-capsule-stop").performScrollTo().assertIsEnabled()
        compose.onNodeWithTag("engine-capsule-restart").performScrollTo().assertIsNotEnabled()
        compose.onAllNodesWithText(strings.commonStop).assertCountEquals(1)
        compose.onNodeWithTag("engine-stop").assertDoesNotExist()
        compose.onNodeWithTag("engine-start").assertDoesNotExist()
        compose.onNodeWithTag("engine-phase").assertDoesNotExist()
        compose.onNodeWithTag("engine-refresh").assertIsEnabled()
        click("engine-capsule-stop")
        compose.onNodeWithTag("engine-action-confirm").assertExists()
        compose.onNodeWithText(strings.commonCancel).performClick()
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(strings.commonVersion))
        compose.onAllNodesWithText("1.2.3").assertCountEquals(1)
        compose.onNodeWithText(strings.pluginsBundledVersion).assertDoesNotExist()
    }

    @Test fun engineHeroRingStaysStillWhenTheAnimationPreferenceIsOff() {
        val host = object : EngineSettingsHost {
            override fun read() = EngineReport("starting", "arm64", "1", "1", false, true, false)
            override fun observe(onChange: () -> Unit): () -> Unit = { }
            override fun automaticSafeMode(enabled: Boolean) = Unit
            override suspend fun perform(action: EngineAction, expected: EngineReport) = Unit
        }
        compose.setContent {
            DshTheme(darkTheme = false) {
                CompositionLocalProvider(LocalChatPreferences provides ChatPreferences(animations = false)) {
                    EngineStatus(host, strings, back = {})
                }
            }
        }
        compose.waitUntil(5_000L) {
            compose.onAllNodesWithTag("engine-hero-ring").fetchSemanticsNodes().isNotEmpty()
        }
        val ring = compose.onNodeWithTag("engine-hero-ring").assertIsDisplayed()
        val before = ring.captureToImage().toPixelMap()
        compose.mainClock.advanceTimeBy(550L)
        val after = ring.captureToImage().toPixelMap()
        assertEquals(before.width, after.width)
        assertEquals(before.height, after.height)
        assertTrue((0 until before.height).all { y ->
            (0 until before.width).all { x -> before[x, y] == after[x, y] }
        })
    }

    @Test fun engineDownStartIsUniqueAndKeepsTheSeparateSafeModeChoice() {
        val performed = java.util.concurrent.CopyOnWriteArrayList<String>()
        val host = object : EngineSettingsHost {
            override fun read() = EngineReport(
                "installed", "arm64-v8a", "1.0.0", "1.0.0", false, true, false,
                dshVersion = "0.2.1-rc.2", nodeVersion = null,
            )
            override fun observe(onChange: () -> Unit): () -> Unit = {}
            override fun automaticSafeMode(enabled: Boolean) = Unit
            override suspend fun perform(action: EngineAction, expected: EngineReport) {
                performed.add(action.name)
            }
        }
        compose.setContent { DshTheme(darkTheme = false) { EngineStatus(host, strings, back = {}) } }
        compose.waitUntil(5_000L) {
            compose.onAllNodesWithTag("engine-hero").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("v0.2.1-rc.2").assertExists()
        compose.onNodeWithText("—").assertExists()
        compose.onNodeWithTag("engine-start").assertDoesNotExist()
        compose.onAllNodesWithText(strings.phoneEngineStart).assertCountEquals(1)
        compose.onNodeWithTag("engine-safe").assertIsEnabled()
        compose.onNodeWithTag("engine-capsule-start").performScrollTo().assertIsEnabled().performClick()
        compose.waitUntil(5_000L) { performed.contains("START") }
        assertEquals(listOf("START"), performed.toList())
    }
}

package io.github.kouzakiumi.dsh_pocket.chat

import android.view.KeyEvent
import android.view.View
import androidx.activity.ComponentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import io.github.kouzakiumi.dsh_pocket.core.design.DshBeat
import io.github.kouzakiumi.dsh_pocket.core.design.DshFeedback
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.design.LocalDshFeedback
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10nLocale
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.activityWaitingAnswer
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.agentLiveWaiting
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.shellChatArchived
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.WorkspacePrefs
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentLiveSession
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentSessionSummary
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshHttpException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRemoteException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshTransportException
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionProjections
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionSummary
import io.github.kouzakiumi.dsh_pocket.core.protocol.Workspace
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class ChatHomeShellTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val labels = ChatHomeLabels.from(L10n.of(L10nLocale.Zh))
    private val now = Instant.parse("2026-12-24T12:00:00Z")
    private val events = mutableListOf<String>()
    private var width by mutableStateOf(400)
    private var height by mutableStateOf(800)
    private lateinit var state: ChatHomeShellState

    private fun session(id: String, title: String) = SessionSummary(
        sessionId = id,
        updatedAt = now,
        running = false,
        blank = false,
        agentAvailable = true,
        projections = SessionProjections(1, JsonObject(mapOf("title" to JsonPrimitive(title)))),
    )

    private val sessions = listOf(session("a", "Alpha"), session("b", "Beta"))
    private val workspaces = listOf(Workspace("w", "/tmp/w", "Work", listOf("b")))

    @Composable
    private fun Shell(
        rows: List<SessionSummary> = sessions,
        status: ChatHomeStatus = ChatHomeStatus.Ready,
        folders: List<Workspace> = workspaces,
        manage: (() -> Unit)? = null,
        prefs: WorkspacePrefs = WorkspacePrefs(),
        onSelect: ((String?) -> Unit)? = null,
        onWorkspaceLongPress: ((Workspace) -> Unit)? = null,
        host: Boolean = false,
        web: Boolean = false,
        pending: Set<String> = emptySet(),
        unread: Set<String>? = null,
        current: String? = "a",
        add: (() -> Unit)? = null,
        leading: (@Composable (() -> Unit) -> Unit)? = null,
        actions: ChatDrawerActions? = null,
        agent: ChatAgentDrawerSource? = null,
        retained: ChatHomeShellState? = null,
    ) {
        DeviceConfigurationOverride(
            DeviceConfigurationOverride.ForcedSize(DpSize(width.dp, height.dp)),
        ) {
            DshTheme(darkTheme = false) {
                state = retained ?: rememberChatHomeShellState()
                ChatHomeShell(
                    sessions = rows,
                    labels = labels,
                    onOpenSession = { events += "open:$it" },
                    onNewSession = { events += "new:$it" },
                    onOpenSettings = { events += "settings" },
                    state = state,
                    workspaces = folders,
                    prefs = prefs,
                    onWorkspaceSelected = onSelect,
                    onWorkspaceLongPress = onWorkspaceLongPress,
                    onManageWorkspaces = manage,
                    currentSessionId = current,
                    pendingIds = pending,
                    unreadIds = unread,
                    onAddWorkspace = add,
                    hostLabel = "Work laptop",
                    hostKind = "computer",
                    hostStatus = "Connected",
                    onSwitchHost = if (host) ({ events += "switch" }) else null,
                    onHostDetails = if (host) ({ events += "details" }) else null,
                    onOpenLibrary = if (host) ({ events += "library" }) else null,
                    onOpenFeatures = if (host) ({ events += "features" }) else null,
                    webMode = web,
                    onSwitchWeb = if (web) ({ events += "web" }) else null,
                    onSettingsSearch = if (host) ({ events += "search-settings" }) else null,
                    status = status,
                    onRetry = { events += "retry" },
                    now = now,
                    zone = ZoneOffset.UTC,
                    leading = leading,
                    drawerActions = actions,
                    engineChosenId = agent?.backendId,
                    agentSessions = agent,
                ) { openDrawer ->
                    Column(Modifier.fillMaxSize().testTag("body")) {
                        Button(openDrawer, Modifier.testTag("menu")) { Text("menu") }
                        var count by remember { mutableIntStateOf(0) }
                        Button({ count++ }, Modifier.testTag("count")) { Text("$count") }
                    }
                }
            }
        }
    }

    private fun tag(value: String) = compose.onNodeWithTag(value)

    @Test fun engineBarSwitchesCapsulesWithoutClosingDrawerShowsDotsAndHidesFilters() {
        var chosen by mutableStateOf<String?>("claude")
        val picked = mutableListOf<String?>()
        val eventsList = mutableListOf<String>()
        val options = listOf(
            ChatEngineOption(null, "dsh", "DSH"),
            ChatEngineOption("claude", "claude", "Claude"),
            ChatEngineOption("codex", "codex", "Codex"),
        )
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(DpSize(1100.dp, 800.dp))) {
                DshTheme(darkTheme = false) {
                    ChatHomeShell(
                        sessions = listOf(session("a", "Alpha")), labels = labels, onOpenSession = { eventsList += "open:$it" },
                        onNewSession = {}, onOpenSettings = {}, workspaces = emptyList(), currentSessionId = "a",
                        onManageWorkspaces = {}, engineOptions = options, engineChosenId = chosen,
                        engineTones = mapOf("claude" to ChatEngineTone.Busy, "codex" to ChatEngineTone.Warn),
                        engineChannelChip = if (chosen != null) ({
                            androidx.compose.material3.Text(
                                "channel:$chosen",
                                modifier = androidx.compose.ui.Modifier.testTag("home-engine-channel"),
                            )
                        }) else null,
                        onSelectEngine = { id -> picked += id; chosen = id },
                        onManageEngines = { eventsList += "manage" },
                    ) { }
                }
            }
        }
        compose.waitForIdle()
        tag(ChatHomeTags.EngineBar).assertIsDisplayed()
        tag(ChatHomeTags.engine("claude")).assertIsSelected()
        row("a").assertDoesNotExist()
        tag(ChatHomeTags.NewChat).assertIsNotEnabled()
        tag("home-engine-channel").assertIsDisplayed()
        // External engine chosen: status filter capsules yield to the agent list (sessions_drawer.dart).
        tag(ChatHomeTags.filter(ChatHomeFilter.All)).assertDoesNotExist()
        compose.onNodeWithTag(ChatHomeTags.engineTone("claude"), useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag(ChatHomeTags.engineTone("codex"), useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag(ChatHomeTags.engineTone("dsh"), useUnmergedTree = true).assertDoesNotExist()

        tag(ChatHomeTags.engine("codex")).performClick()
        compose.waitForIdle()
        tag(ChatHomeTags.Sidebar).assertIsDisplayed()
        tag(ChatHomeTags.EngineBar).assertIsDisplayed()
        tag(ChatHomeTags.engine("codex")).assertIsSelected()
        org.junit.Assert.assertEquals(listOf<String?>("codex"), picked)

        tag(ChatHomeTags.engine("dsh")).performClick()
        compose.waitForIdle()
        tag(ChatHomeTags.engine("dsh")).assertIsSelected()
        row("a").assertIsDisplayed()
        tag(ChatHomeTags.filter(ChatHomeFilter.All)).assertIsDisplayed()
        org.junit.Assert.assertEquals(listOf<String?>("codex", null), picked)
        org.junit.Assert.assertTrue(eventsList.isEmpty())

        tag(ChatHomeTags.EngineManage).performClick()
        compose.waitForIdle()
        org.junit.Assert.assertEquals(listOf("manage"), eventsList)
    }

    @Test fun selectedEngineFollowsChangesInBothDirectionsButManualScrollingSurvivesStatusUpdates() {
        var chosen by mutableStateOf<String?>("codex")
        var busy by mutableStateOf(false)
        val options = listOf(
            ChatEngineOption(null, "dsh", "DSH"),
            ChatEngineOption("claude", "claude", "Claude"),
            ChatEngineOption("acp:pi", "acp:pi", "Pi"),
            ChatEngineOption("acp:agy", "acp:agy", "Antigravity"),
            ChatEngineOption("codex", "codex", "Codex"),
        )
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(DpSize(360.dp, 800.dp))) {
                DshTheme(darkTheme = false) {
                    CompositionLocalProvider(
                        LocalDensity provides Density(LocalDensity.current.density, 1.9f),
                        LocalChatPreferences provides ChatPreferences(animations = false),
                    ) {
                        ChatHomeShell(
                            sessions = sessions, labels = labels, onOpenSession = {}, onNewSession = {},
                            onOpenSettings = {}, engineOptions = options, engineChosenId = chosen,
                            engineTones = if (busy) mapOf("codex" to ChatEngineTone.Busy) else emptyMap(),
                            onManageEngines = {}, onSelectEngine = { chosen = it },
                        ) { open -> Button(open, Modifier.testTag("menu")) { Text("menu") } }
                    }
                }
            }
        }
        tag("menu").performClick()
        fun fullyShown(id: String?) {
            val chip = tag(ChatHomeTags.engine(id)).assertIsDisplayed().assertIsSelected().fetchSemanticsNode()
            assertEquals(chip.size.width.toFloat(), chip.boundsInRoot.width, 2f)
            assertTrue(chip.boundsInRoot.right <= tag(ChatHomeTags.EngineManage).fetchSemanticsNode().boundsInRoot.left + 1f)
        }
        fullyShown("codex")
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNode(
            hasText("Codex") and hasAnyAncestor(hasTestTag(ChatHomeTags.engine("codex"))),
            useUnmergedTree = true,
        ).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val measured = layouts.single()
        assertTrue(measured.lineCount == 1 && !measured.isLineEllipsized(0))
        assertTrue(measured.getLineRight(0) - measured.getLineLeft(0) <= measured.size.width + 1f)
        assertTrue(measured.getLineBottom(0) <= measured.size.height + 1f)
        compose.runOnIdle { chosen = null }
        fullyShown(null)
        compose.runOnIdle { chosen = "codex" }
        fullyShown("codex")
        tag(ChatHomeTags.engine(null)).assertIsDisplayed()
        tag(ChatHomeTags.engine("claude")).performScrollTo().assertIsDisplayed()
        compose.runOnIdle { busy = true }
        tag(ChatHomeTags.engine("claude")).assertIsDisplayed()
        tag(ChatHomeTags.engine(null)).assertIsDisplayed()
        tag(ChatHomeTags.engine("codex")).assertIsNotDisplayed()
    }

    @Test fun cachedSignInMissingStillSwitchesInTheCompactDrawer() {
        var chosen by mutableStateOf<String?>(null)
        val selected = mutableListOf<String?>()
        val beats = mutableListOf<DshBeat>()
        val feedback = object : DshFeedback {
            override fun emit(beat: DshBeat, haptic: Boolean, sound: Boolean) { beats += beat }
        }
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(DpSize(400.dp, 800.dp))) {
                DshTheme(darkTheme = false) {
                    CompositionLocalProvider(
                        LocalChatPreferences provides ChatPreferences(animations = false),
                        LocalDshFeedback provides feedback,
                    ) {
                        ChatHomeShell(
                            sessions = sessions, labels = labels, onOpenSession = {}, onNewSession = {},
                            onOpenSettings = {},
                            engineOptions = listOf(
                                ChatEngineOption(null, "dsh", "DSH"),
                                ChatEngineOption("codex", "codex", "Codex", signInMissing = true),
                            ),
                            engineChosenId = chosen, engineTones = mapOf("codex" to ChatEngineTone.Busy),
                            onManageEngines = { events += "manage" },
                            onSelectEngine = { selected += it; chosen = it },
                        ) { open -> Button(open, Modifier.testTag("menu")) { Text("menu") } }
                    }
                }
            }
        }
        tag("menu").performClick()
        val option = tag(ChatHomeTags.engine("codex"))
        option.assertHeightIsEqualTo(32.dp)
        tag(ChatHomeTags.EngineManage).assertWidthIsEqualTo(40.dp)
        compose.onNodeWithTag(ChatHomeTags.engineTone("codex"), useUnmergedTree = true)
            .assertWidthIsEqualTo(6.dp).assertHeightIsEqualTo(6.dp)
        option.performClick()
        option.assertIsSelected()
        tag(ChatHomeTags.Sidebar).assertIsDisplayed()
        option.performClick() // Already selected: no repeated select or haptic.
        compose.runOnIdle {
            assertEquals(listOf<String?>("codex"), selected)
            assertEquals(listOf(DshBeat.Tick), beats)
            assertEquals(emptyList<String>(), events)
        }
    }

    @Test fun drawerEmptyPlacementMatchesGeneralBiasAndFilterTopInset() {
        var filter by mutableStateOf(ChatHomeFilter.All)
        var filterTopPx by mutableStateOf(0f)
        lateinit var home: ChatHomeShellState
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(DpSize(1100.dp, 800.dp))) {
                DshTheme(darkTheme = false) {
                    home = rememberChatHomeShellState()
                    val px56 = with(LocalDensity.current) { 56.dp.toPx() }
                    SideEffect {
                        home.filter = filter
                        filterTopPx = px56
                    }
                    ChatHomeShell(
                        sessions = emptyList(), labels = labels, onOpenSession = {}, onNewSession = {},
                        onOpenSettings = {}, state = home, workspaces = emptyList(), currentSessionId = null,
                        status = ChatHomeStatus.Ready, onManageWorkspaces = {},
                    ) { }
                }
            }
        }
        compose.waitForIdle()
        val slot = tag(ChatHomeTags.SessionList).fetchSemanticsNode().boundsInRoot
        val general = tag(ChatHomeTags.EmptyContent).fetchSemanticsNode().boundsInRoot
        // Alignment(0, -0.4) places child top at 30% of the free vertical space.
        val expectedTop = slot.top + (slot.height - general.height) * 0.3f
        org.junit.Assert.assertEquals(expectedTop.toDouble(), general.top.toDouble(), 2.0)
        compose.runOnIdle { filter = ChatHomeFilter.Running; home.filter = ChatHomeFilter.Running }
        compose.waitForIdle()
        val slotAfter = tag(ChatHomeTags.SessionList).fetchSemanticsNode().boundsInRoot
        val filtered = tag(ChatHomeTags.EmptyContent).fetchSemanticsNode().boundsInRoot
        val expectedFilterTop = slotAfter.top + filterTopPx
        org.junit.Assert.assertEquals(expectedFilterTop.toDouble(), filtered.top.toDouble(), 2.0)
    }

    private fun drawerActions() = object : ChatDrawerActions {
        override val strings = L10n.of(L10nLocale.Zh)
        override val folders = ChatFolderStore(ChatFolderLayout(listOf(
            ChatFolder("work", "Work", sessions = listOf("b"), collapsed = true))))
        override fun current() = true
        override fun group(id: String) = id
        override fun closeSelected(ids: Set<String>) = Unit
        override fun newChat(folderId: String) = Unit
        override fun refresh() = Unit
        override suspend fun firstEvent(id: String): Instant? = null
        override suspend fun pin(id: String, pinned: Boolean): String? { events += "pin:$id"; return null }
        override suspend fun archive(id: String): String? { events += "archive:$id"; return null }
        override suspend fun deletionSupported() = false
        override suspend fun delete(id: String): String? = error("unsupported")
    }

    private fun agentSource(load: suspend () -> List<AgentSessionSummary>) = ChatAgentDrawerSource(
        Any(), "claude", null, L10n.of(L10nLocale.Zh), active = { true }, load = load,
        onResume = { events += "resume:" + it.id }, onNew = { events += "create" },
    )

    @Test fun endingVisibleSessionsPinsMatchingProjectAndEngineBeforeConfirmation() {
        val rows = listOf("one", "two", "other", "later").map {
            AgentSessionSummary(it, it, if (it == "other") "/other" else "/project", now)
        }
        val sessions = rows.map {
            AgentLiveSession("claude/" + it.id, "claude", it.id, it.cwd, "idle", title = it.title, instanceId = it.id)
        }
        var agent by mutableStateOf(agentSource { rows }.copy(
            workspace = "/project", loadAll = { rows },
            live = sessions.take(3) + sessions[0].copy(key = "codex/one", backendId = "codex"),
            onCloseAllLive = { confirmed -> events += confirmed.map { it.key } },
        ))
        compose.setContent { Shell(host = true, agent = agent) }
        openDrawer()
        tag("home-agent-session-other").assertDoesNotExist()
        tag("home-agent-end-all").performClick()
        compose.runOnIdle { agent = agent.copy(live = sessions) }
        tag("home-agent-end-all-confirm").performClick()
        assertEquals(listOf("claude/one", "claude/two"), recorded())
        tag("home-agent-scope-all").performClick()
        tag("home-agent-session-other").assertIsDisplayed()
        tag(ChatHomeTags.Search).performTextInput("other")
        tag("home-agent-end-all").assertDoesNotExist()
    }

    @Test fun agentSearchStaysInThisEngineAndRetriesOnlyTheFailedVisit() {
        val agent = agentSource {
            listOf(AgentSessionSummary("saved", "Project", "/elsewhere", now))
        }.copy(current = AgentSessionSummary("here", "Project", "/srv/report"),
            onRetryCurrent = { events += "retry" })
        compose.setContent { Shell(host = true, agent = agent) }
        openDrawer()
        tag(ChatHomeTags.Library).assertDoesNotExist()
        tag("home-agent-session-saved").assertIsDisplayed()
        tag(ChatHomeTags.Search).performTextInput("REPort")
        tag("home-agent-session-saved").assertDoesNotExist()
        tag("home-agent-session-here").performClick()
        assertEquals(listOf("retry"), recorded())
    }

    @Test fun agentDrawerUsesItsOwnRowsAndNewChatAndDoesNotPollWhileClosedOrOnLiveUpdates() {
        val actions = drawerActions()
        var reads = 0
        var agent by mutableStateOf(agentSource {
            reads++
            listOf(AgentSessionSummary("saved", "History", "/srv/project", now))
        }.copy(current = AgentSessionSummary("here", "Current", "/srv/project")))
        compose.setContent {
            Shell(host = true, status = ChatHomeStatus.Failed, agent = agent, actions = actions,
                leading = { Text("Bot", Modifier.testTag("bot")) })
        }
        compose.runOnIdle { assertEquals(0, reads) }
        openDrawer()
        row("a").assertDoesNotExist()
        tag("bot").assertDoesNotExist()
        tag("home-view-options").assertDoesNotExist()
        compose.onNodeWithText(labels.loadFailed).assertDoesNotExist()
        tag("home-agent-session-here").assertIsSelected()
        tag("home-agent-session-saved").assertIsDisplayed()
        compose.runOnIdle {
            agent = agent.copy(live = listOf(AgentLiveSession("claude/saved", "claude", "saved", "/srv/project", "running")))
        }
        compose.runOnIdle {
            agent = agent.copy(pending = agent.strings.activityWaitingAnswer,
                live = listOf(agent.live.single().copy(status = "requires-action")))
        }
        compose.onNodeWithContentDescription(agent.strings.activityWaitingAnswer).assertIsDisplayed()
        compose.onNodeWithContentDescription(agent.strings.agentLiveWaiting).assertIsDisplayed()
        tag("home-agent-session-here").performClick()
        compose.runOnIdle { assertEquals(false, state.overlayVisible) }
        assertEquals(emptyList<String>(), recorded())
        openDrawer()
        tag("home-agent-session-saved").performClick()
        openDrawer()
        tag(ChatHomeTags.NewChat).performClick()
        compose.runOnIdle {
            assertEquals(1, reads)
            assertEquals(false, state.overlayVisible)
            assertEquals(listOf("resume:saved", "create"), events)
        }
    }

    @Test fun aVisitChangeDuringHistoryReadUsesTheNewCallbacksWithoutReloading() {
        val gate = CompletableDeferred<Unit>()
        val rows = listOf(AgentSessionSummary("one", "First", "/p"), AgentSessionSummary("two", "Second", "/p"))
        var reads = 0
        var visit = 1
        var agent by mutableStateOf(agentSource {
            reads++
            gate.await()
            rows
        }.copy(current = rows.first(), sameVisit = { visit == 1 }))
        compose.setContent { Shell(host = true, agent = agent) }
        openDrawer()
        compose.runOnIdle {
            assertEquals(1, reads)
            visit = 2
            agent = agent.copy(current = rows.last(), sameVisit = { visit == 2 },
                onResume = { events += "latest:" + it.id }, onNew = { events += "new:two" },
                saveSnapshot = { events += "saved:two" })
        }
        compose.runOnIdle { gate.complete(Unit) }
        tag("home-agent-session-two").assertIsSelected()
        tag("home-agent-session-one").performClick()
        openDrawer()
        tag(ChatHomeTags.NewChat).performClick()
        compose.runOnIdle {
            assertEquals(1, reads)
            assertEquals(listOf("saved:two", "latest:one", "new:two"), events)
        }
    }

    @Test fun agentDrawerRetiresDelayedRepliesAndOldButtonsEvenWhenBackendAndIdMatch() {
        val gate = CompletableDeferred<Unit>()
        var started = false
        var agent by mutableStateOf(agentSource {
            started = true
            withContext(NonCancellable) { gate.await() }
            listOf(AgentSessionSummary("same", "Previous login", "/one"))
        })
        compose.setContent { Shell(agent = agent) }
        openDrawer()
        compose.runOnIdle {
            assertEquals(true, started)
            agent = agentSource { listOf(AgentSessionSummary("same", "Next login", "/two")) }
        }
        compose.onNodeWithText("Next login").assertIsDisplayed()
        val old = checkNotNull(tag("home-agent-session-same").fetchSemanticsNode().config[SemanticsActions.OnClick].action)
        compose.runOnIdle { gate.complete(Unit) }
        compose.onNodeWithText("Previous login").assertDoesNotExist()
        compose.runOnIdle {
            agent = agent.copy(workspace = "/three/", load = { listOf(
                AgentSessionSummary("same", "New folder", "/three"), AgentSessionSummary("out", "Wrong folder", "/two"),
            ) })
        }
        compose.onNodeWithText("New folder").assertIsDisplayed()
        tag("home-agent-session-out").assertDoesNotExist()
        compose.runOnIdle { old() }
        assertEquals(emptyList<String>(), recorded())
        tag("home-agent-session-same").performClick()
        assertEquals(listOf("resume:same"), recorded())
    }

    @Test fun returningFromManagementReusesTheNewLocalSnapshotWhileTheAgentIsBusy() {
        val delayed = CompletableDeferred<Unit>()
        var stored: List<AgentSessionSummary>? = null
        var reads = 0
        var agent by mutableStateOf(agentSource {
            reads++
            delayed.await()
            throw DshRemoteException("agent-backends/busy", "serialized")
        }.copy(readSnapshot = { stored }, onAttachOnly = {}))
        compose.setContent { Shell(host = true, agent = agent) }
        compose.runOnIdle {
            assertEquals(0, reads)
            stored = listOf(AgentSessionSummary("saved", "Read in management", ""))
            agent = agent.copy(current = AgentSessionSummary("here", "Now", ""), running = true,
                live = listOf(AgentLiveSession("claude/live", "claude", "live", "/work", "running", instanceId = "i")))
        }
        openDrawer()
        val saved = tag("home-agent-session-saved")
        val top = saved.assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top
        tag("home-agent-session-here").assertIsSelected()
        tag("home-agent-session-live").assertIsDisplayed()
        compose.runOnIdle { assertEquals(1, reads); delayed.complete(Unit) }
        tag("home-agent-retry").assertDoesNotExist()
        assertEquals(top, saved.fetchSemanticsNode().boundsInRoot.top, 1f)
        assertTrue(recorded().isEmpty())
    }

    @Test fun busyHistoryKeepsItsSnapshotAndRefreshesOnceWhenThePromptEnds() {
        var reads = 0
        var agent by mutableStateOf(agentSource {
            if (++reads == 1) throw DshRemoteException("agent-backends/failed", "busy during prompt")
            listOf(AgentSessionSummary("after", "After", ""))
        }.copy(current = AgentSessionSummary("here", "Now", ""), running = true,
            snapshot = listOf(AgentSessionSummary("saved", "Saved", ""))))
        compose.setContent { Shell(host = true, agent = agent) }
        openDrawer()
        tag("home-agent-session-here").assertIsSelected()
        tag("home-agent-session-saved").assertIsDisplayed()
        tag("home-agent-retry").assertDoesNotExist()
        compose.runOnIdle { assertEquals(1, reads); agent = agent.copy(running = false) }
        compose.waitUntil(5_000) { reads == 2 }
        tag("home-agent-session-after").assertIsDisplayed()
        tag("home-agent-session-saved").assertDoesNotExist()
        assertEquals(emptyList<String>(), recorded())
    }

    @Test fun liveApprovalBeforeTheFirstTimelineFrameKeepsTheCurrentRowAndRefreshesOnlyOnce() {
        var reads = 0
        val current = AgentSessionSummary("s", "Current", "/work")
        val waiting = AgentLiveSession("claude/s", "claude", "s", "/work", "requires-action")
        var agent by mutableStateOf(agentSource {
            if (++reads == 1) throw DshRemoteException("agent-backends/busy", "waiting")
            listOf(AgentSessionSummary("after", "After", "/work"))
        }.copy(current = current, live = listOf(waiting)))
        compose.setContent { Shell(host = true, agent = agent) }
        openDrawer()
        tag("home-agent-session-s").assertIsSelected()
        tag("home-agent-retry").assertDoesNotExist()
        compose.runOnIdle { assertEquals(1, reads); agent = agent.copy(live = emptyList()) }
        compose.waitUntil(5_000) { reads == 2 }
        tag("home-agent-session-after").assertIsDisplayed()
        assertTrue(recorded().isEmpty())
    }

    @Test fun transientHistoryReadsKeepRowPositionsAndOnlyManualRefreshOffersInlineRetry() {
        val first = CompletableDeferred<Unit>()
        val saved = AgentSessionSummary("saved", "Saved", "/work")
        var reads = 0
        val agent = agentSource {
            when (++reads) {
                1 -> { first.await(); throw DshTransportException("timed out") }
                2 -> throw DshHttpException(503, "unavailable")
                else -> listOf(saved.copy(title = "Updated"))
            }
        }.copy(current = AgentSessionSummary("here", "Working", "/work"), running = true, snapshot = listOf(saved))
        compose.setContent { Shell(host = true, agent = agent) }
        openDrawer()
        val old = tag("home-agent-session-saved")
        val top = old.assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top
        compose.runOnIdle { first.complete(Unit) }
        tag("home-agent-retry").assertDoesNotExist()
        tag("home-agent-refresh-retry").assertDoesNotExist()
        assertEquals(top, old.fetchSemanticsNode().boundsInRoot.top, 1f)
        tag(ChatHomeTags.SessionList).performTouchInput { swipeDown() }
        compose.waitUntil(5_000) { reads == 2 }
        tag("home-agent-retry").assertDoesNotExist()
        tag("home-agent-session-here").assertIsSelected()
        val retry = tag("home-agent-refresh-retry").assertIsDisplayed()
        assertEquals(top, old.fetchSemanticsNode().boundsInRoot.top, 1f)
        retry.performClick()
        tag("home-agent-refresh-retry").assertDoesNotExist()
        compose.onNodeWithText("Updated").assertIsDisplayed()
        compose.runOnIdle { assertEquals(3, reads) }
        assertTrue(recorded().isEmpty())
    }

    @Test fun refusingHistoryHidesCachedAndAttachedRowsEvenWhileWorking() {
        val first = CompletableDeferred<Unit>()
        val agent = agentSource {
            first.await()
            throw DshHttpException(403, "forbidden")
        }.copy(current = AgentSessionSummary("here", "Working", ""), running = true,
            snapshot = listOf(AgentSessionSummary("saved", "Saved", "")))
        compose.setContent { Shell(host = true, agent = agent) }
        openDrawer()
        tag("home-agent-session-here").assertIsSelected()
        tag("home-agent-session-saved").assertExists()
        compose.runOnIdle { first.complete(Unit) }
        tag("home-agent-retry").assertIsDisplayed()
        tag("home-agent-session-here").assertDoesNotExist()
        tag("home-agent-session-saved").assertDoesNotExist()
        tag("home-agent-refresh-retry").assertDoesNotExist()
        assertTrue(recorded().isEmpty())
    }

    @Test fun agentHistoryCanRetryWithoutFallingBackToDsh() {
        var reads = 0
        val agent = agentSource {
            if (++reads == 1) throw DshRemoteException("offline", "offline")
            listOf(AgentSessionSummary("saved", "Back online", ""))
        }
        compose.setContent { Shell(agent = agent) }
        openDrawer()
        row("a").assertDoesNotExist()
        tag("home-agent-retry").performClick()
        compose.onNodeWithText("Back online").assertIsDisplayed()
        compose.runOnIdle { assertEquals(2, reads) }
        assertEquals(emptyList<String>(), recorded())
    }

    @Test fun draftFolderPickerOffersCountsAndClearingWithoutCreatingOrEditingFolders() {
        val actions = drawerActions()
        val folders = actions.folders.layout.folders
        var selected by mutableStateOf<String?>(null)
        compose.setContent {
            DshTheme(darkTheme = false) {
                ChatMoveFolderSheet(actions.strings, folders, setOf(selected), true,
                    onDismiss = { events += "close" }) { selected = it?.id }
            }
        }
        tag("home-new-folder").assertDoesNotExist()
        tag("home-move-out").assertDoesNotExist()
        compose.onNodeWithText("1").assertExists()
        tag("home-move-to-work").performClick()
        compose.runOnIdle { assertEquals("work", selected) }
        tag("home-move-out").performClick()
        compose.runOnIdle {
            assertNull(selected)
            assertEquals(folders, actions.folders.layout.folders)
        }
    }

    @Test fun allExcludesCollapsedChildrenAndMovingIntoAFolderCanBeUndone() {
        val actions = drawerActions()
        compose.setContent { Shell(host = true, actions = actions) }
        openDrawer()
        row("b").assertDoesNotExist()
        tag("home-view-options").performClick()
        tag("home-multi-select").performClick()
        tag("home-select-all").performClick()
        row("a").assertIsSelected()
        tag("home-batch-delete").assertIsNotEnabled()
        tag("home-batch-move").performClick()
        tag("home-move-to-work").performClick()
        compose.runOnIdle { assertEquals(listOf("a", "b"), actions.folders.layout.folders.single().sessions) }
        tag("home-undo").performClick()
        compose.runOnIdle { assertEquals(listOf("b"), actions.folders.layout.folders.single().sessions) }
        tag("home-folder-work").performClick()
        row("b").assertExists()
        assertEquals(emptyList<String>(), recorded())
    }

    @Test fun aLongPressCanStartABatchWithoutOpeningTheConversation() {
        val actions = drawerActions()
        compose.setContent { Shell(host = true, actions = actions) }
        openDrawer()
        row("a").performSemanticsAction(SemanticsActions.OnLongClick)
        tag("home-multi-select").performClick()
        tag("home-folder-work").performClick()
        row("b").performClick()
        tag("home-batch-pin").performClick()
        compose.waitForIdle()
        assertEquals(listOf("pin:b", "pin:a"), recorded())
        tag("home-select-all").assertDoesNotExist()
    }
    private fun row(id: String) = tag(ChatHomeTags.session(id))
    private fun openDrawer() {
        tag("menu").performClick()
        compose.waitForIdle()
    }
    private fun recorded() = compose.runOnIdle { events.toList() }
    private fun back() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    @Test fun cancellingSearchRestoresTheLoginDrawerAfterDisposalButChoosingASessionClearsIt() {
        val login = ChatHomeShellState()
        var mounted by mutableStateOf(true)
        compose.setContent { if (mounted) Shell(host = true, retained = login) }
        openDrawer()
        tag(ChatHomeTags.Library).performClick()
        compose.runOnIdle { mounted = false }
        compose.waitForIdle()
        compose.runOnIdle { mounted = true }
        tag(ChatHomeTags.Sidebar).assertIsDisplayed()
        tag(ChatHomeTags.Library).performClick()
        compose.runOnIdle { mounted = false }
        compose.waitForIdle()
        compose.runOnIdle { login.dismissOverlay(); mounted = true }
        tag(ChatHomeTags.Sidebar).assertIsNotDisplayed()
        compose.runOnIdle { assertEquals(false, login.overlayVisible) }
    }

    @Test fun hiveMemberCannotConsumeTheRootDrawersReturnAfterBothChatPagesAreDisposed() {
        val login = ChatHomeShellState()
        val member = object : LifecycleOwner { override val lifecycle = LifecycleRegistry(this) }
        var page by mutableIntStateOf(1)
        var selected by mutableStateOf("a")
        lateinit var origin: Lifecycle
        compose.setContent {
            when (page) {
                1 -> {
                    origin = LocalLifecycleOwner.current.lifecycle
                    Shell(host = true, current = selected, retained = login)
                }
                2 -> CompositionLocalProvider(LocalLifecycleOwner provides member) {
                    Shell(host = true, current = selected, retained = login)
                }
                else -> Unit
            }
        }
        openDrawer()
        tag(ChatHomeTags.Host).performClick()
        compose.runOnIdle {
            login.rememberDrawerReturn(origin)
            page = 0
        }
        compose.waitForIdle()
        compose.runOnIdle {
            member.lifecycle.currentState = Lifecycle.State.RESUMED
            selected = "b"
            page = 2
        }
        tag(ChatHomeTags.Sidebar).assertIsNotDisplayed()
        openDrawer()
        tag(ChatHomeTags.Library).performClick()
        compose.runOnIdle { login.dismissOverlay(); page = 0 }
        compose.waitForIdle()
        compose.runOnIdle {
            member.lifecycle.currentState = Lifecycle.State.DESTROYED
            page = 1
        }
        row("b").assertIsDisplayed().assertIsSelected()
        back()
        tag(ChatHomeTags.Sidebar).assertIsNotDisplayed()
        compose.runOnIdle { page = 0 }
        compose.waitForIdle()
        compose.runOnIdle { page = 1 }
        tag(ChatHomeTags.Sidebar).assertIsNotDisplayed()
    }

    @Test fun compactOpensASessionAndClosesTheDrawer() {
        compose.setContent { Shell() }
        row("a").assertIsNotDisplayed()
        openDrawer()
        row("a").assertIsDisplayed().assertIsSelected()
        compose.runOnIdle { assertEquals(true, state.overlayVisible) }
        row("b").performClick()
        row("b").assertIsNotDisplayed()
        compose.runOnIdle { assertEquals(false, state.overlayVisible) }
        assertEquals(listOf("open:b"), recorded())
    }

    @Test fun leadingRowReplacesEmptyListAndClosesOnlyOnTap() {
        compose.setContent {
            Shell(rows = emptyList(), leading = { close ->
                Button({ close(); events += "leading" }, Modifier.testTag("leading")) { Text("DS Bot") }
            })
        }
        openDrawer()
        tag("leading").assertIsDisplayed()
        compose.onNodeWithText(labels.noChats).assertDoesNotExist()
        compose.runOnIdle { state.filter = ChatHomeFilter.Running }
        tag("leading").assertDoesNotExist()
        compose.runOnIdle { state.filter = ChatHomeFilter.All }
        tag("leading").performClick()
        tag("leading").assertIsNotDisplayed()
        assertEquals(listOf("leading"), recorded())
    }

    @Test fun archiveCanBeUndoneFromTheChatAfterClosingTheDrawer() {
        val actions = drawerActions()
        compose.setContent { Shell(host = true, actions = actions) }
        openDrawer()
        row("a").performSemanticsAction(SemanticsActions.OnLongClick)
        tag("session-archive").performScrollTo().performClick()
        row("a").assertDoesNotExist()
        compose.onNodeWithText(actions.strings.shellChatArchived("Alpha")).assertIsDisplayed()
        back()
        tag(ChatHomeTags.Sidebar).assertDoesNotExist()
        tag("home-undo").assertIsDisplayed().performClick()
        compose.mainClock.advanceTimeBy(4500)
        openDrawer()
        row("a").assertIsDisplayed()
        assertEquals(emptyList<String>(), recorded())
    }

    @Test fun switchingEnginesKeepsArchiveUndoAndCommitsOnlyAfterExpiry() {
        val actions = drawerActions()
        val source = agentSource { emptyList() }
        var agent by mutableStateOf<ChatAgentDrawerSource?>(null)
        compose.setContent { Shell(host = true, actions = actions, agent = agent) }
        openDrawer()
        fun archiveAndSwitch() {
            row("a").performSemanticsAction(SemanticsActions.OnLongClick)
            tag("session-archive").performScrollTo().performClick()
            compose.runOnIdle { agent = source }
            tag("home-undo").assertIsDisplayed()
            assertTrue(recorded().isEmpty())
        }
        archiveAndSwitch()
        tag("home-undo").performClick()
        compose.mainClock.advanceTimeBy(4500)
        compose.runOnIdle { agent = null }
        row("a").assertIsDisplayed()
        archiveAndSwitch()
        compose.mainClock.advanceTimeBy(4500)
        tag("home-undo").assertDoesNotExist()
        assertEquals(listOf("archive:a"), recorded())
    }

    @Test fun cancelledMenuCannotActOnASecondMenuForTheSameChat() {
        val actions = drawerActions()
        compose.setContent { Shell(host = true, actions = actions) }
        openDrawer()
        row("a").performSemanticsAction(SemanticsActions.OnLongClick)
        val archive = checkNotNull(tag("session-archive").fetchSemanticsNode().config[SemanticsActions.OnClick].action)
        val pin = checkNotNull(tag("session-pin").fetchSemanticsNode().config[SemanticsActions.OnClick].action)
        tag("session-cancel").performScrollTo().performClick()
        row("a").performSemanticsAction(SemanticsActions.OnLongClick)
        compose.runOnIdle { archive(); pin() }
        compose.mainClock.advanceTimeBy(4500)
        tag("session-cancel").assertExists()
        assertEquals(emptyList<String>(), recorded())
    }

    @Test fun backClosesTheDrawer() {
        compose.setContent { Shell() }
        openDrawer()
        row("a").assertIsDisplayed()
        back()
        row("a").assertIsNotDisplayed()
    }

    @Test fun horizontalDragOpensThenClosesWithoutSelectingARow() {
        compose.setContent { Shell(host = true) }
        tag("body").performTouchInput { swipeRight() }
        tag(ChatHomeTags.Sidebar).assertIsDisplayed().performTouchInput { swipeLeft() }
        tag(ChatHomeTags.Sidebar).assertIsNotDisplayed()
        assertEquals(emptyList<String>(), recorded())
    }

    @Test fun newChatAndSettings() {
        compose.setContent { Shell() }
        openDrawer()
        tag(ChatHomeTags.NewChat).performClick()
        openDrawer()
        tag(ChatHomeTags.Settings).performClick()
        assertEquals(listOf("new:null", "settings"), recorded())
    }

    @Test fun searchFiltersAndClears() {
        compose.setContent { Shell() }
        openDrawer()
        tag(ChatHomeTags.Search).performTextInput("bet")
        row("b").assertIsDisplayed()
        row("a").assertDoesNotExist()
        tag(ChatHomeTags.Search).performTextInput("zzz")
        compose.onNodeWithText(labels.noMatches).assertIsDisplayed()
        compose.onNodeWithContentDescription(labels.clearSearch).performClick()
        row("a").assertIsDisplayed()
    }

    @Test fun workspaceScopesTheListAndNewChat() {
        compose.setContent { Shell() }
        openDrawer()
        tag(ChatHomeTags.Workspace).performClick()
        compose.onNodeWithText("Work").performClick()
        row("a").assertDoesNotExist()
        row("b").assertIsDisplayed()
        tag(ChatHomeTags.NewChat).performClick()
        assertEquals(listOf("new:w"), recorded())
    }

    @Test fun emptyWorkspaceManagementClosesTheCompactDrawerWithoutOpeningAnotherChat() {
        compose.setContent { Shell(folders = emptyList(), manage = { events += "manage" }) }
        openDrawer()
        row("a").assertIsDisplayed().assertIsSelected()
        tag(ChatHomeTags.Workspace).performClick()
        tag(ChatHomeTags.ManageWorkspaces).performClick()
        tag(ChatHomeTags.Sidebar).assertDoesNotExist()
        compose.runOnIdle { assertNull(state.workspaceId) }
        openDrawer()
        row("a").assertIsDisplayed().assertIsSelected()
        assertEquals(listOf("manage"), recorded())
    }

    @Test fun firstWorkspaceCanBeAddedFromTheDrawerWithoutOpeningAnotherChat() {
        compose.setContent { Shell(folders = emptyList(), add = { events += "add" }, manage = { events += "manage" }) }
        openDrawer()
        row("a").assertIsDisplayed().assertIsSelected()
        tag(ChatHomeTags.Workspace).performClick()
        tag(ChatHomeTags.ManageWorkspaces).assertDoesNotExist()
        tag(ChatHomeTags.AddWorkspace).performClick()
        tag("home-workspace-options").assertDoesNotExist()
        row("a").assertIsDisplayed().assertIsSelected()
        compose.runOnIdle { assertNull(state.workspaceId) }
        assertEquals(listOf("add"), recorded())
    }

    @Test fun longPressOpensTheWorkspaceItselfWithoutSelectingItOrSwitchingChats() {
        compose.setContent { Shell(onWorkspaceLongPress = { events += "menu:${it.path}" }) }
        openDrawer()
        row("a").assertIsDisplayed().assertIsSelected()
        tag(ChatHomeTags.Workspace).performClick()
        tag("home-workspace-w").performSemanticsAction(SemanticsActions.OnLongClick)
        tag("home-workspace-options").assertIsDisplayed()
        tag(ChatHomeTags.Sidebar).assertExists()
        compose.runOnIdle { assertNull(state.workspaceId) }
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        tag("home-workspace-options").assertDoesNotExist()
        row("a").assertIsDisplayed().assertIsSelected()
        assertEquals(listOf("menu:/tmp/w"), recorded())
    }

    @Test fun workspaceMenuReportsOnlyChosenFiltersAndKeepsSessionPinsSeparate() {
        val folders = workspaces + Workspace("p", "/tmp/p", "Pinned folder", listOf("a"))
        val prefs = WorkspacePrefs(pinned = listOf("p"), groups = mapOf("w" to "Team", "p" to "Team"))
        compose.setContent {
            Shell(folders = folders, prefs = prefs, onSelect = {
                events += "filter:$it"
                if (it != "p") state.workspaceId = it
            })
        }
        openDrawer()
        tag(ChatHomeTags.Workspace).performClick()
        tag("home-workspace-section-0").assertTextEquals(labels.pinned)
        tag("home-workspace-section-1").assertTextEquals("Team")
        tag("home-workspace-w").performClick()
        row("a").assertDoesNotExist()
        row("b").assertIsDisplayed()
        tag(ChatHomeTags.Workspace).performClick()
        tag("home-workspace-w").assertIsSelected()
        // A retired owner can refuse a selection without the menu changing the active filter.
        tag("home-workspace-p").performClick()
        row("a").assertDoesNotExist()
        row("b").assertIsDisplayed()
        tag(ChatHomeTags.Workspace).performClick()
        tag("home-workspace-all").performClick()
        row("a").assertIsDisplayed().assertIsSelected()
        assertEquals(listOf("filter:w", "filter:p", "filter:null"), recorded())
    }

    @Test fun wideWindowKeepsTheListAndContentState() {
        compose.setContent { Shell() }
        tag("count").performClick()
        compose.runOnIdle { width = 1000 }
        row("a").assertIsDisplayed()
        tag("count").assertTextEquals("1")
        compose.runOnIdle { assertEquals(true, state.sidebarPersistent) }
        openDrawer()
        compose.runOnIdle { assertEquals(false, state.overlayVisible) }
        row("b").performClick()
        row("b").assertIsDisplayed()
        compose.runOnIdle { width = 400 }
        row("a").assertIsNotDisplayed()
        tag("count").assertTextEquals("1")
    }

    @Test fun searchAndWorkspaceSurviveRecreation() {
        val restoration = StateRestorationTester(compose)
        restoration.setContent { Shell() }
        compose.runOnIdle {
            assertNull(state.workspaceId)
            state.workspaceId = "w"
        }
        openDrawer()
        tag(ChatHomeTags.Search).performTextInput("Be")
        restoration.emulateSavedInstanceStateRestore()
        compose.runOnIdle {
            assertEquals("w", state.workspaceId)
            assertEquals("Be", state.search.text.toString())
        }
    }

    @Test fun loadingAndFailedStates() {
        var status by mutableStateOf(ChatHomeStatus.Loading)
        compose.setContent { Shell(rows = emptyList(), status = status) }
        openDrawer()
        compose.onNodeWithText(labels.loading).assertIsDisplayed()
        compose.runOnIdle { status = ChatHomeStatus.Failed }
        compose.onNodeWithText(labels.loadFailed).assertIsDisplayed()
        compose.onNodeWithText(labels.retry).performClick()
        compose.runOnIdle { status = ChatHomeStatus.Ready }
        compose.onNodeWithText(labels.noChats).assertIsDisplayed()
        assertEquals(listOf("retry"), recorded())
    }

    @Test fun searchKeepsTheDrawerUntilSelectionWhileTheIdentityBarClosesIt() {
        compose.setContent { Shell(host = true) }
        openDrawer()
        tag(ChatHomeTags.Search).assertDoesNotExist()
        tag(ChatHomeTags.Library).assertIsDisplayed().performClick()
        tag(ChatHomeTags.Sidebar).assertIsDisplayed()
        tag(ChatHomeTags.HostDetails).performClick()
        tag(ChatHomeTags.Sidebar).assertIsNotDisplayed()
        openDrawer()
        tag(ChatHomeTags.Features).performClick()
        tag(ChatHomeTags.Sidebar).assertIsNotDisplayed()
        openDrawer()
        tag(ChatHomeTags.Host).performClick()
        tag(ChatHomeTags.Sidebar).assertIsDisplayed()
        tag(ChatHomeTags.Settings).performSemanticsAction(SemanticsActions.OnLongClick)
        tag(ChatHomeTags.Sidebar).assertIsNotDisplayed()
        openDrawer()
        tag(ChatHomeTags.Settings).performClick()
        assertEquals(listOf("library", "details", "features", "switch", "search-settings", "settings"),
            recorded())
    }

    @Test fun brandKeepsWebSwitchAndNewChatWithoutTheRedundantAgentShortcut() {
        compose.setContent { Shell(host = true, web = true) }
        openDrawer()
        tag("home-agents").assertDoesNotExist()
        tag(ChatHomeTags.NewChat).assertIsDisplayed()
        tag(ChatHomeTags.WebSwitch).assertIsDisplayed().performClick()
        tag(ChatHomeTags.Sidebar).assertIsNotDisplayed()
        assertEquals(listOf("web"), recorded())
    }

    @Test fun workspaceSelectorKeepsTheOriginalCompactHeight() {
        compose.setContent { Shell() }
        openDrawer()
        assertWorkspaceSelectorHeight()
    }

    @Test fun shortDrawerKeepsTheWorkspaceSelectorVisibleBesideViewOptions() {
        height = 400
        val actions = drawerActions()
        compose.setContent { Shell(host = true, actions = actions) }
        openDrawer()
        tag("home-view-options").assertIsDisplayed()
        assertWorkspaceSelectorHeight()
    }

    private fun assertWorkspaceSelectorHeight() {
        val selector = tag(ChatHomeTags.Workspace).assertIsDisplayed().assertHeightIsEqualTo(36.dp)
        // ForcedSize can change the drawer's density. Check the clipped height in that same layout.
        val node = selector.fetchSemanticsNode()
        val visibleHeight = with(node.layoutInfo.density) { node.boundsInRoot.height.toDp() }
        assertEquals(36f, visibleHeight.value, 0.5f)
    }

    @Test fun filtersKeepTheirSelectionWhenRequestsClearAndOnlyCountVisibleRows() {
        var pending by mutableStateOf(setOf("a", "outside"))
        val rows = listOf(sessions.first().copy(running = true), sessions.last())
        compose.setContent { Shell(rows = rows, pending = pending, unread = setOf("b", "gone")) }
        openDrawer()
        tag(ChatHomeTags.filter(ChatHomeFilter.Running)).performClick()
        row("a").assertIsDisplayed()
        row("b").assertDoesNotExist()
        val waiting = tag(ChatHomeTags.filter(ChatHomeFilter.Pending))
        waiting.assertTextEquals("${labels.pending} 1").performClick()
        row("a").assertIsDisplayed()
        compose.runOnIdle { pending = emptySet() }
        waiting.assertIsSelected()
        compose.onNodeWithText(labels.noPending).assertIsDisplayed()
        tag(ChatHomeTags.filter(ChatHomeFilter.Unread)).assertTextEquals("${labels.unread} 1").performClick()
        row("a").assertDoesNotExist()
        row("b").assertIsDisplayed()
        tag(ChatHomeTags.filter(ChatHomeFilter.All)).performClick()
        row("a").assertIsDisplayed().assertIsSelected()
        assertEquals(emptyList<String>(), recorded())
    }

    @Test fun closedDrawerTracksActivityAndTheViewedChatCountsAsSeen() {
        var rows by mutableStateOf(sessions)
        var current by mutableStateOf("a")
        compose.setContent { Shell(rows = rows, current = current) }
        compose.runOnIdle { rows = sessions.map { it.copy(updatedAt = now.plusSeconds(1)) } }
        openDrawer()
        tag(ChatHomeTags.filter(ChatHomeFilter.Unread)).performClick()
        row("b").assertIsDisplayed().performClick()
        compose.runOnIdle { current = "b" }
        openDrawer()
        tag(ChatHomeTags.filter(ChatHomeFilter.Unread)).assertIsSelected()
        compose.onNodeWithText(labels.noUnread).assertIsDisplayed()
        assertEquals(listOf("open:b"), recorded())
    }

    @Test fun shortWorkspacePickerCoversTheContentAndSystemBackKeepsTheDrawerOpen() {
        val folders = listOf(Workspace("one", "/tmp/one", "One", emptyList()))
        compose.setContent { Shell(folders = folders, onSelect = { events += "select:$it" }) }
        openDrawer()
        val content = compose.runOnIdle { compose.activity.findViewById<View>(android.R.id.content) }
        tag(ChatHomeTags.Workspace).performClick()
        val picker = tag("home-workspace-picker").assertIsDisplayed()
        val bounds = picker.fetchSemanticsNode().boundsInRoot
        compose.runOnIdle {
            assertTrue("Picker $bounds must cover ${content.width} x ${content.height}",
                bounds.width >= content.width && bounds.height >= content.height)
        }
        tag("home-workspace-one").assertIsDisplayed()
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        picker.assertDoesNotExist()
        row("a").assertIsDisplayed().assertIsSelected()
        assertEquals(emptyList<String>(), recorded())
    }

    @Test fun workspacePickerKeepsItsFrameDuringVerticalDragsAndDismissesWithoutChangingFilter() {
        val folders = (1..40).map { Workspace("w$it", "/tmp/w$it", "Folder $it", emptyList()) }
        compose.setContent { Shell(folders = folders, onSelect = { events += "select:$it" }) }
        openDrawer()
        tag(ChatHomeTags.Workspace).performClick()
        val picker = tag("home-workspace-picker").assertIsDisplayed()
        val bounds = picker.fetchSemanticsNode().boundsInRoot
        val list = tag("home-workspace-options")
        val top = list.fetchSemanticsNode().boundsInRoot.top
        list.performTouchInput { swipeDown() }
        tag("home-workspace-all").assertIsDisplayed()
        list.performTouchInput { swipeUp() }
        tag("home-workspace-all").assertIsNotDisplayed()
        list.performScrollToNode(hasTestTag("home-workspace-w40"))
        tag("home-workspace-w40").assertIsDisplayed()
        list.performTouchInput { swipeDown() }
        assertEquals(bounds, picker.fetchSemanticsNode().boundsInRoot)
        assertEquals(top, list.fetchSemanticsNode().boundsInRoot.top, 1f)
        compose.onNodeWithContentDescription(labels.close).performClick()
        picker.assertDoesNotExist()
        row("a").assertIsDisplayed().assertIsSelected()
        assertEquals(emptyList<String>(), recorded())
    }

    @Test fun searchableWorkspaceSheetMatchesPinnedGroupAndRoutesAdd() {
        val folders = ('a'..'e').map { Workspace("$it", "/tmp/$it", "Folder $it", emptyList()) }
        val prefs = WorkspacePrefs(pinned = listOf("e"), groups = mapOf("e" to "Team"))
        compose.setContent { Shell(folders = folders, prefs = prefs, add = { events += "add" }) }
        openDrawer()
        tag(ChatHomeTags.Workspace).performClick()
        tag("home-workspace-search").performTextInput("teAm")
        tag("home-workspace-all").assertDoesNotExist()
        tag("home-workspace-a").assertDoesNotExist()
        tag("home-workspace-options").performScrollToNode(hasTestTag("home-workspace-e"))
        tag("home-workspace-e").performClick()
        compose.runOnIdle { assertEquals("e", state.workspaceId) }
        tag(ChatHomeTags.Workspace).performClick()
        tag("home-workspace-search").performTextInput("unknown")
        compose.onNodeWithText(labels.noResults).assertIsDisplayed()
        tag("home-workspace-options").performScrollToNode(hasTestTag(ChatHomeTags.AddWorkspace))
        tag(ChatHomeTags.AddWorkspace).performClick()
        tag("home-workspace-search").assertDoesNotExist()
        assertEquals(listOf("add"), recorded())
    }

    @Test fun landscapeScrollsControlsAwayAndKeepsIdentityReachable() {
        width = 720
        height = 330
        compose.setContent { Shell(host = true) }
        openDrawer()
        tag(ChatHomeTags.Settings).assertIsDisplayed()
        tag(ChatHomeTags.SessionList).performScrollToNode(hasTestTag(ChatHomeTags.session("b")))
        row("b").assertIsDisplayed()
        tag(ChatHomeTags.Settings).assertIsDisplayed()
        row("b").performClick()
        assertEquals(listOf("open:b"), recorded())
    }
}

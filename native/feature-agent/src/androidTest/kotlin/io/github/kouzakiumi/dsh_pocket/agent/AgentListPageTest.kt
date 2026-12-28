package io.github.kouzakiumi.dsh_pocket.agent

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class AgentListPageTest {
    @get:Rule val compose = createComposeRule()
    private val strings = L10n.of(L10nLocale.Zh)
    private val host = AgentTestHost()
    private val events = mutableListOf<String>()
    private var state by mutableStateOf(AgentUiState())
    @After fun closeHost() = host.close()

    private fun show(initial: AgentUiState) {
        state = initial
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(DpSize(320.dp, 680.dp))) {
                DshTheme(darkTheme = true) {
                    AgentScreen(state, strings, AgentScreenActions(
                        controls = AgentControlActions(), activity = host.controller.activity,
                        onNew = { events += "new:$it" },
                        onHistory = { events += "history:$it" },
                        onSignIn = { events += "login:${it.id}" },
                        onBackendSettings = { events += "settings:${it.id}" },
                        onAttach = { events += "attach:${it.key}" },
                        onResume = { row, backend -> events += "resume:$backend/${row.id}" },
                        onFilterHistory = { _, all -> events += "filter:$all" },
                    ))
                }
            }
        }
    }

    private fun node(tag: String) = compose.onNodeWithTag(tag)
    private fun find(tag: String): SemanticsNodeInteraction {
        node("agent-list").performScrollToNode(hasTestTag(tag))
        return node(tag)
    }

    @Test fun pendingDecisionsStayVisibleAndLiveDuplicatesCanBeToldApart() {
        val rows = (1..9).map {
            AgentLiveSession("codex/$it", "codex", "$it", "/work/project-$it",
                if (it > 5) "requires-action" else "idle")
        }
        show(AgentUiState(live = rows))
        node(AgentTags.live("codex/6")).assertTextContains("#1", substring = true)
            .assertTextContains("project-6", substring = true)
        node(AgentTags.live("codex/9")).assertTextContains(strings.agentLiveWaiting)
            .assertTextContains("#4", substring = true).performClick()
        node(AgentTags.live("codex/1")).assertDoesNotExist()
        node("agent-list-sessions").performClick()
        find(AgentTags.live("codex/5")).performClick()
        node("agent-list-sessions").performClick()
        node(AgentTags.live("codex/5")).assertDoesNotExist()
        assertEquals(listOf("attach:codex/9", "attach:codex/5"), events)
    }

    @Test fun foldOnlyConfirmedAbsencesAndKeepLoginAndHistoryWithinReach() {
        val normal = (1..9).map { AgentBackendInfo("engine$it", "Agent $it", false, true) }
        val extras = listOf(
            AgentBackendInfo("claude", "Claude Code", false, true, auth = "missing", resumable = true),
            AgentBackendInfo("probe", "Probe", true, false, hint = "detection timed out"),
            AgentBackendInfo("missing", "Not here", true, false),
        )
        show(AgentUiState(backends = normal + extras))
        node(AgentTags.backend("engine9")).assertDoesNotExist()
        node(AgentTags.backend("missing")).assertDoesNotExist()
        find(AgentTags.newChat("claude")).assertIsNotEnabled()
        find("agent-sign-in-claude").performClick()
        find(AgentTags.history("claude")).performClick()
        find(AgentTags.backend("probe")).assertExists()
        node(AgentTags.newChat("probe")).assertDoesNotExist()
        find("agent-list-available").performClick()
        find(AgentTags.newChat("engine9")).performClick()
        find("agent-list-missing").performClick()
        find("agent-settings-missing").performClick()
        node(AgentTags.newChat("missing")).assertDoesNotExist()
        assertEquals(listOf("login:claude", "history:claude", "new:engine9", "settings:missing"), events)
    }

    @Test fun equalDetectionRefreshInvalidatesOldActionsAndKeepsSessionLogin() {
        val backend = AgentBackendInfo("claude", "Claude", false, true, auth = "missing", loginInSession = true)
        show(AgentUiState(backends = listOf(backend), detection = 1))
        val tag = AgentTags.newChat("claude")
        val old = checkNotNull(node(tag).fetchSemanticsNode().config[SemanticsActions.OnClick].action)
        compose.runOnIdle { state = state.copy(backends = listOf(backend.copy()), detection = 2) }
        compose.runOnIdle { old() }
        node(tag).performClick()
        compose.runOnIdle { state = state.copy(listFailed = true) }
        node(tag).assertIsNotEnabled()
        assertEquals(listOf("new:claude"), events)
    }

    @Test fun historySearchKeepsOriginalIdentityAndWorkspaceActions() {
        val saved = (1..24).map { AgentSessionSummary("s$it", "Untitled", "/repo/dir-$it") }
        show(AgentUiState(history = AgentHistory("codex", loading = false, sessions = saved,
            workspace = "/repo/dir-1", allFolders = true)))
        node(AgentTags.HistoryAll).assertIsSelected()
        node("agent-history-search").performTextInput("dir-24")
        node(AgentTags.saved("s1")).assertDoesNotExist()
        node(AgentTags.saved("s24")).assertTextContains("#24", substring = true).performClick()
        node(AgentTags.HistoryWorkspace).performClick()
        assertEquals(listOf("resume:codex/s24", "filter:false"), events)
    }

    @Test fun unsupportedHistoryExplainsTheUnavailableFeatureWithoutRetryOrScopeControls() {
        show(AgentUiState(history = AgentHistory("codex", loading = false, unsupported = true,
            workspace = "/repo", allFolders = false)))
        compose.onNodeWithText(strings.agentBackendHistoryUnsupported).assertIsDisplayed()
        node(AgentActivityTags.Retry).assertDoesNotExist()
        node(AgentTags.HistoryWorkspace).assertDoesNotExist()
        assertEquals(emptyList<String>(), events)
    }

    @Test fun ambiguousHistoryOffersRetryInsteadOfAnUnsafeResume() {
        val row = AgentSessionSummary("s", "title", "/work")
        show(AgentUiState(history = AgentHistory("codex", loading = false, sessions = listOf(row, row))))
        node(AgentTags.saved("s")).assertDoesNotExist()
        node(AgentActivityTags.Retry).performClick()
        assertEquals(listOf("history:codex"), events)
    }
}

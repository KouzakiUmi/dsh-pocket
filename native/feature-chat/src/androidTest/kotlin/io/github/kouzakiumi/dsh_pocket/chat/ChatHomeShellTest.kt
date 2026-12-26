package io.github.kouzakiumi.dsh_pocket.chat

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10nLocale
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.WorkspacePrefs
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionProjections
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionSummary
import io.github.kouzakiumi.dsh_pocket.core.protocol.Workspace
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class ChatHomeShellTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val labels = ChatHomeLabels.from(L10n.of(L10nLocale.Zh))
    private val now = Instant.parse("2026-12-24T12:00:00Z")
    private val events = mutableListOf<String>()
    private var width by mutableStateOf(400)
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
    ) {
        DeviceConfigurationOverride(
            DeviceConfigurationOverride.ForcedSize(DpSize(width.dp, 800.dp)),
        ) {
            DshTheme(darkTheme = false) {
                state = rememberChatHomeShellState()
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
                    onManageWorkspaces = manage,
                    currentSessionId = "a",
                    status = status,
                    onRetry = { events += "retry" },
                    now = now,
                    zone = ZoneOffset.UTC,
                ) { openDrawer ->
                    Column {
                        Button(openDrawer, Modifier.testTag("menu")) { Text("menu") }
                        var count by remember { mutableIntStateOf(0) }
                        Button({ count++ }, Modifier.testTag("count")) { Text("$count") }
                    }
                }
            }
        }
    }

    private fun tag(value: String) = compose.onNodeWithTag(value)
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

    @Test fun compactOpensASessionAndClosesTheDrawer() {
        compose.setContent { Shell() }
        row("a").assertIsNotDisplayed()
        openDrawer()
        row("a").assertIsDisplayed().assertIsSelected()
        row("b").performClick()
        row("b").assertIsNotDisplayed()
        assertEquals(listOf("open:b"), recorded())
    }

    @Test fun backClosesTheDrawer() {
        compose.setContent { Shell() }
        openDrawer()
        row("a").assertIsDisplayed()
        back()
        row("a").assertIsNotDisplayed()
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

    @Test fun firstWorkspaceCanBeAddedFromTheDrawerWithoutOpeningAnotherChat() {
        compose.setContent { Shell(folders = emptyList(), manage = { events += "manage" }) }
        openDrawer()
        tag(ChatHomeTags.Workspace).performClick()
        tag(ChatHomeTags.ManageWorkspaces).performClick()
        assertEquals(listOf("manage"), recorded())
        row("a").assertIsDisplayed().assertIsSelected()
        compose.runOnIdle { assertNull(state.workspaceId) }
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
}

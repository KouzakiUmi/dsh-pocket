package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import io.github.kouzakiumi.dsh_pocket.chat.ChatStripAutoApproveChip
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.NativeChatProgress
import io.github.kouzakiumi.dsh_pocket.nativeclient.NativeProgressGoal
import io.github.kouzakiumi.dsh_pocket.nativeclient.NativeProgressTodo
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import kotlinx.coroutines.awaitCancellation
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class SessionProgressDockTest {
    @get:Rule val rule = createComposeRule()
    private val s = L10n.of(L10nLocale.En)
    private val goal = NativeProgressGoal("goal", 1, "fix login", "active", 1, 4, null)
    private val todos = listOf(NativeProgressTodo("done", "completed"), NativeProgressTodo("focus", "in_progress"))
    private val carrier = ProgressPageCarrier()
    private var progress by mutableStateOf(NativeChatProgress())
    private var running by mutableStateOf(false)
    private var folded by mutableStateOf(true)
    private var openedTrajectory = 0

    private fun show() {
        val client = SessionProgressClient(PresetHost(carrier) { true }, "s")
        rule.setContent {
            DshTheme(darkTheme = false) {
                SessionProgressDockContent(
                    s, "s", client, progress, null, if (running) DockActivity(s.activityWriting) else null,
                    folded, onFold = { folded = it },
                    onTrajectory = { openedTrajectory++ },
                    reducedMotion = true,
                )
            }
        }
    }

    @Test fun readOnlyOrRetiredSessionNeverStartsWorktree() {
        rule.setContent {
            val child = rememberWorktreeSession(carrier, "child", s, readOnly = true) { true }
            val stale = rememberWorktreeSession(carrier, "old", s, readOnly = false) { false }
            check(child == null && stale == null)
        }
        rule.runOnIdle {
            assertEquals(0, carrier.links)
            assertEquals(emptyList<String>(), carrier.calls)
        }
    }

    @Test fun worktreeSlotOpensSharedSheetAndDisappearsWhenInactive() {
        val host = PresetHost(object : DshCarrier by carrier {
            override fun allowsEndpoint(endpoint: String) = endpoint != "worktreeUi/revisit"
        }) { true }
        val client = SessionProgressClient(host, "s")
        var update: ((WorktreeReading) -> Unit)? = null
        var follows = 0
        lateinit var session: WorktreeSession
        fun snapshot(tree: String) = WorktreeReading(
            Json.parseToJsonElement("""{"checkout":{},"worktree":$tree}""").jsonObject)
        rule.setContent {
            DshTheme(darkTheme = false) {
                val scope = rememberCoroutineScope()
                val tree = remember {
                    WorktreeSession(WorktreeClient(host, "s"), scope, available = { true }, follow = {
                        follows++
                        update = it
                        it(snapshot("""{"missing":{}}"""))
                        awaitCancellation()
                    })
                }
                LaunchedEffect(tree) {
                    session = tree
                    tree.watch()
                }
                SessionProgressDockContent(s, "s", client, progress, null, null, false, {}, {}, worktree = tree)
                if (tree.opened) WorktreeSheet(tree, s)
            }
        }
        rule.onNodeWithTag("progress-worktree").assertIsDisplayed().performClick()
        rule.onNodeWithTag("worktree-Restore").assertExists()
        rule.runOnIdle { session.close() }
        rule.onNodeWithTag("worktree-Restore").assertDoesNotExist()
        rule.onNodeWithTag("progress-worktree").assertIsDisplayed()
        rule.runOnIdle {
            assertEquals(1, follows)
            checkNotNull(update)(snapshot("{}"))
        }
        rule.onNodeWithTag("progress-worktree").assertDoesNotExist()
    }

    @Test fun packedActivityImagesMatchTheOriginalManifestAndFrameGrid() {
        val assets = InstrumentationRegistry.getInstrumentation().targetContext.assets
        for ((index, expected) in listOf(44, 48, 66).withIndex()) {
            val sheet = ProgressSprites.load(assets, index + 2)
            assertEquals(expected, sheet.frames)
            assertEquals(if (index == 2) 100 else 101, sheet.frameMs)
            assertEquals(100, sheet.frameSize.width)
            assertEquals(80, sheet.frameSize.height)
            assertEquals(8, sheet.columns)
            assertEquals(((expected - 1) % 8) * 100, sheet.origin(expected - 1).x)
            assertEquals(((expected - 1) / 8) * 80, sheet.origin(expected - 1).y)
        }
    }

    @Test fun foldedTapSpreadsAndChecklistOpensInPlaceThenSingleFinishedListStaysVisible() {
        progress = NativeChatProgress(todos = todos, planPending = true)
        running = true
        show()
        rule.onNodeWithContentDescription(s.chatDockFolded(2L)).performClick()
        rule.onNodeWithTag("progress-plan").assertDoesNotExist()
        rule.onNodeWithTag("progress-activity").performClick()
        rule.onNodeWithContentDescription(s.chatTodoSemantics("1/2", s.chatTodoCurrent("focus"))).performClick()
        rule.onNodeWithContentDescription(s.chatTodoItemSemantics("focus", s.commonInProgress)).assertIsDisplayed()
        rule.onNodeWithTag("progress-todos").performClick()
        rule.onNodeWithTag("progress-checklist").assertDoesNotExist()
        rule.onNodeWithContentDescription(s.chatDockFold).performClick()
        rule.onNodeWithTag("progress-deck").assertIsDisplayed()
        rule.runOnIdle {
            assertEquals(1, openedTrajectory)
            assertEquals(emptyList<String>(), carrier.calls)
            running = false
            progress = NativeChatProgress(todos = listOf(todos.first()))
        }
        rule.onNodeWithTag("progress-deck").assertDoesNotExist()
        rule.onNodeWithContentDescription(s.chatTodoSemantics("1/1", s.chatTodoAllDone)).assertIsDisplayed()
        rule.runOnIdle { progress = NativeChatProgress() }
        rule.onNodeWithTag("progress-todos").assertDoesNotExist()
    }

    @Test fun disarmedGoalUsesOneReadPerRevisionOrTurnAndClearStaysHiddenUntilLogCatchesUp() {
        progress = NativeChatProgress(goal = goal)
        show()
        val label = s.chatGoalStateSemantics(goal.objective, s.commonPaused)
        rule.onNodeWithContentDescription(label).assertIsDisplayed()
        rule.runOnIdle { progress = progress.copy(goal = goal.copy(rounds = 3)) }
        rule.runOnIdle {
            assertEquals(listOf("goals/get"), carrier.calls)
            running = true
        }
        rule.onNodeWithTag("progress-deck").performClick()
        rule.onNodeWithTag("progress-dock-goal").performClick()
        rule.onNodeWithText(s.chatResumeGoal).assertIsDisplayed()
        rule.onNodeWithText(s.chatPauseGoal).assertDoesNotExist()
        rule.onNodeWithText(s.chatClearGoal).performScrollTo().performClick()
        rule.runOnIdle {
            assertEquals(listOf("goals/get", "goals/get"), carrier.calls)
            assertEquals(0, carrier.writes.size)
        }
        rule.onNodeWithText(s.commonClear).performClick()
        rule.onNodeWithTag("progress-dock-goal").assertDoesNotExist()
        rule.runOnIdle {
            assertEquals(listOf("goals/clear"), carrier.writes)
            progress = progress.copy(goal = goal.copy(rounds = 4))
        }
        rule.onNodeWithTag("progress-dock-goal").assertDoesNotExist()
        rule.runOnIdle { progress = progress.copy(goal = goal.copy(id = "another", phase = "blocked")) }
        rule.onNodeWithContentDescription(s.chatGoalStateSemantics(goal.objective, s.chatGoalBlocked)).assertIsDisplayed()
    }

    @Test fun nextRevisionRetiresAnOpenConfirmationAndCompletingTheGoalRemovesItsCard() {
        progress = NativeChatProgress(goal = goal.copy(phase = "paused"))
        show()
        rule.onNodeWithTag("progress-dock-goal").performClick()
        rule.onNodeWithText(s.chatClearGoal).performScrollTo().performClick()
        rule.onNodeWithText(s.chatClearGoalTitle).assertIsDisplayed()
        rule.runOnIdle { progress = progress.copy(goal = goal.copy(revision = 2, phase = "blocked")) }
        rule.onNodeWithText(s.chatClearGoalTitle).assertDoesNotExist()
        rule.onNodeWithTag("progress-dock-goal").assertIsDisplayed()
        rule.runOnIdle { progress = progress.copy(goal = goal.copy(revision = 3, phase = "complete")) }
        rule.onNodeWithTag("progress-dock-goal").assertDoesNotExist()
        rule.runOnIdle { assertEquals(0, carrier.calls.size) }
    }

    @Test fun dockAccessoryRemainsDirectlyClickableWhenFoldedAndSpread() {
        val client = SessionProgressClient(PresetHost(carrier) { true }, "s")
        var disabled = 0
        progress = NativeChatProgress(todos = todos)
        running = true
        folded = true
        rule.setContent {
            DshTheme(darkTheme = false) {
                SessionProgressDockContent(
                    s, "s", client, progress, null, DockActivity(s.activityWriting),
                    folded, onFold = { folded = it },
                    onTrajectory = { openedTrajectory++ },
                    reducedMotion = true,
                    accessory = { ChatStripAutoApproveChip(s, onDisable = { disabled++ }) },
                )
            }
        }
        rule.onNodeWithTag("progress-deck").assertIsDisplayed()
        rule.onNodeWithTag("chat-revoke-approval").assertIsDisplayed().performClick()
        rule.runOnIdle {
            assertEquals(1, disabled)
            assertEquals(true, folded)
        }
        rule.onNodeWithTag("progress-deck").assertIsDisplayed().performClick()
        rule.onNodeWithTag("chat-revoke-approval").assertIsDisplayed().performClick()
        rule.runOnIdle {
            assertEquals(2, disabled)
            assertEquals(false, folded)
        }
    }
}

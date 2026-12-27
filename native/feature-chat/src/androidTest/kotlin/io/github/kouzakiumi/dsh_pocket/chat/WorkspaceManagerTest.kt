package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.WorkspacePrefs
import io.github.kouzakiumi.dsh_pocket.core.protocol.Workspace
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class WorkspaceManagerTest {
    @get:Rule val compose = createComposeRule()

    private val strings = L10n.of(L10nLocale.En)
    private val alpha = Workspace("a", "/root/alpha", "Alpha", listOf("chat"))
    private val beta = Workspace("b", "/root/beta", "Beta", emptyList())
    private var rows by mutableStateOf(listOf(alpha, beta))
    private var enabled by mutableStateOf(true)
    private var visible by mutableStateOf(true)
    private var browsed = 0
    private val edits = mutableListOf<WorkspaceEdit>()

    private fun show(result: suspend (WorkspaceEdit) -> String? = { null }) {
        compose.setContent {
            DshTheme(darkTheme = false) {
                if (visible) WorkspaceManager(
                    workspaces = rows, strings = strings, enabled = enabled,
                    onDismiss = { visible = false },
                    onBrowse = { browsed++ },
                    onEdit = { edits.add(it); result(it) },
                )
            }
        }
    }

    private fun node(tag: String) = compose.onNodeWithTag("workspace-$tag")

    private fun clickLater(tag: String) =
        checkNotNull(node(tag).fetchSemanticsNode().config[SemanticsActions.OnClick].action)

    @Test fun singleWorkspaceMenuRetiresConfirmationWhenTheSameIdGetsAnotherPath() {
        val changes = mutableListOf<String>()
        compose.setContent {
            DshTheme(darkTheme = false) {
                if (visible) WorkspaceManager(
                    rows, strings, enabled, { visible = false }, {}, { edits += it; null },
                    initialWorkspace = alpha, initialChatCount = 1,
                    onPinWorkspace = { row, _ -> changes += row.workspaceId },
                )
            }
        }
        node("actions").assertExists()
        node("rename-b").assertDoesNotExist()
        compose.onNodeWithText(strings.remoteWorkspaceChatCount(1L)).assertExists()
        val oldPin = clickLater("pin-a")
        node("remove-a").performScrollTo().performClick()
        val oldRemove = clickLater("confirm-remove")
        compose.runOnIdle { rows = listOf(alpha.copy(path = "/other"), beta) }
        node("actions").assertDoesNotExist()
        node("confirm-remove").assertDoesNotExist()
        compose.runOnIdle {
            rows = listOf(alpha, beta)
            oldPin()
            oldRemove()
        }
        compose.waitForIdle()
        assertTrue(edits.isEmpty())
        assertTrue(changes.isEmpty())
    }

    @Test fun localWorkspacePinsAndGroupsNeverIssueHostEditsOrChangeMoveAnchors() {
        var prefs by mutableStateOf(WorkspacePrefs(groups = mapOf("b" to "Work", "missing" to "Gone")))
        val changes = mutableListOf<String>()
        compose.setContent {
            DshTheme(darkTheme = false) {
                WorkspaceManager(
                    rows, strings, enabled, {}, {}, onEdit = { edits.add(it); null },
                    prefs = prefs,
                    onPinWorkspace = { row, pinned ->
                        changes += "pin:${row.workspaceId}:$pinned"
                        prefs = prefs.setPinned(row.workspaceId, pinned)
                    },
                    onGroupWorkspace = { row, group ->
                        changes += "group:${row.workspaceId}:$group"
                        prefs = prefs.setGroup(row.workspaceId, group)
                    },
                )
            }
        }
        node("group-a").performClick()
        node("group-choice-0").assertTextEquals("Work")
        node("group-choice-1").assertDoesNotExist()
        node("group-choice-0").performClick()
        node("group-a").assertTextEquals("Work")
        node("pin-a").performClick()
        node("unpin-a").performClick()
        node("group-a").assertTextEquals("Work").performClick()
        node("group-name").performTextReplacement(" ")
        node("confirm-group").assertIsNotEnabled()
        node("group-name").performTextReplacement("Work")
        node("confirm-group").assertIsNotEnabled()
        val name = "花".repeat(23) + "🌱"
        node("group-name").performTextReplacement(name + "x")
        node("confirm-group").assertIsNotEnabled()
        node("group-name").performTextReplacement(" $name ")
        val confirm = clickLater("confirm-group")
        compose.runOnIdle { confirm(); confirm() }
        // The old editor's IME window may still be animating after the retained
        // confirmation. Reopen the enabled row by its actual accessibility action.
        node("group-name").assertDoesNotExist()
        node("group-a").assertTextEquals(name).assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
        node("ungroup").performScrollTo().assertIsDisplayed().performClick()
        node("group-a").assertTextEquals(strings.remoteWorkspaceGroup)
        node("list").performScrollToNode(hasTestTag("workspace-pin-b"))
        node("pin-b").performClick()
        node("up-b").assertIsEnabled()
        node("down-b").assertIsNotEnabled()
        compose.runOnIdle {
            assertTrue(edits.isEmpty())
            assertEquals(listOf("group:a:Work", "pin:a:true", "pin:a:false", "group:a:$name",
                "group:a:null", "pin:b:true"), changes)
        }
    }

    @Test fun anOldGroupConfirmationCannotAffectAnIdenticalRowAfterRemoval() {
        val changes = mutableListOf<String?>()
        compose.setContent {
            DshTheme(darkTheme = false) {
                WorkspaceManager(rows, strings, enabled, {}, {}, { null },
                    onGroupWorkspace = { _, group -> changes += group })
            }
        }
        node("group-a").performClick()
        node("group-name").performTextInput("Personal")
        val confirm = clickLater("confirm-group")
        compose.runOnIdle { rows = listOf(beta) }
        node("confirm-group").assertDoesNotExist()
        compose.runOnIdle { rows = listOf(alpha, beta) }
        node("group-a").performClick()
        compose.runOnIdle { confirm() }
        node("confirm-group").assertIsNotEnabled()
        node("cancel-group").performClick()
        compose.runOnIdle { assertTrue(changes.isEmpty()) }
    }

    @Test fun emptyListOffersBrowseAndCorrectableManualPathWithoutReplayingFailure() {
        rows = emptyList()
        show { if (edits.size == 1) strings.remoteWorkspaceErrInvalidPath else null }
        compose.onNodeWithText(strings.remoteWorkspaceEmpty).assertIsDisplayed()
        node("browse").performClick()
        compose.runOnIdle { assertEquals(1, browsed) }
        node("add").performClick()
        node("path").performTextReplacement("relative")
        node("confirm-add").assertIsNotEnabled()
        node("path").performTextReplacement(" /root/missing ")
        node("confirm-add").performClick()
        node("error").assertTextEquals(strings.remoteWorkspaceErrInvalidPath)
        node("path").assert(hasText(" /root/missing "))
        node("path").performTextReplacement("/root/project")
        node("error").assertDoesNotExist()
        node("confirm-add").performClick()
        node("path").assertDoesNotExist()
        compose.runOnIdle {
            assertEquals(listOf(WorkspaceEdit.Add("/root/missing"), WorkspaceEdit.Add("/root/project")), edits)
        }
        // The manager waits for its owner's feed instead of inserting a guessed row.
        compose.onNodeWithText(strings.remoteWorkspaceEmpty).assertExists()
    }

    @Test fun renameRejectsBlankUnchangedAndOverlongTitlesAndSubmitsOnceWhileTheFeedUpdates() {
        val reply = CompletableDeferred<String?>()
        val title = "树".repeat(79) + "🌱"
        show { reply.await() }
        node("rename-a").performClick()
        node("name").assert(hasText("Alpha"))
        node("confirm-rename").assertIsNotEnabled()
        node("name").performTextReplacement("   ")
        node("confirm-rename").assertIsNotEnabled()
        node("name").performTextReplacement(title + "x")
        node("confirm-rename").assertIsNotEnabled()
        node("name").performTextReplacement(" $title ")
        node("confirm-rename").assertIsEnabled()
        val confirm = clickLater("confirm-rename")
        compose.runOnIdle { confirm(); confirm() }
        node("confirm-rename").assertIsNotEnabled()
        compose.runOnIdle {
            assertEquals(listOf(WorkspaceEdit.Rename(alpha, title)), edits)
            rows = listOf(alpha.copy(title = title), beta)
        }
        node("confirm-rename").assertIsNotEnabled()
        compose.runOnIdle { reply.complete(null) }
        node("name").assertDoesNotExist()
        compose.onNodeWithText(title).assertExists()
        compose.runOnIdle { assertEquals(1, edits.size) }
    }

    @Test fun changedAndRemovedRowsRetireOldConfirmationsEvenAfterAnIdenticalRowReturns() {
        show()
        node("remove-a").performClick()
        compose.onNodeWithText(strings.remoteWorkspaceRemoveBody).assertIsDisplayed()
        val remove = clickLater("confirm-remove")
        compose.runOnIdle { rows = listOf(alpha.copy(path = "/root/other"), beta) }
        node("confirm-remove").assertDoesNotExist()
        node("rename-a").performClick()
        node("name").performTextReplacement("New name")
        val rename = clickLater("confirm-rename")
        compose.runOnIdle { rows = listOf(beta) }
        node("confirm-rename").assertDoesNotExist()
        compose.runOnIdle { rows = listOf(alpha, beta) }

        node("remove-a").performClick()
        compose.runOnIdle { remove(); rename() }
        node("confirm-remove").assertIsEnabled()
        node("cancel").performClick()
        compose.runOnIdle { assertTrue(edits.isEmpty()) }
        node("remove-a").performClick()
        node("confirm-remove").performClick()
        compose.runOnIdle { assertEquals(listOf(WorkspaceEdit.Remove(alpha)), edits) }
    }

    @Test fun longListScrollsAndMoveFollowsTheHostOrderAndEnabledState() {
        val middle = List(25) { Workspace("w$it", "/root/$it", "Folder $it", emptyList()) }
        rows = listOf(alpha) + middle + beta
        enabled = false
        show { strings.commonFailedTryAgain }
        node("add").assertIsNotEnabled()
        node("rename-a").assertIsNotEnabled()
        compose.runOnIdle { enabled = true }
        node("up-a").assertIsNotEnabled()
        val staleMove = clickLater("down-a")
        node("list").performScrollToNode(hasTestTag("workspace-up-b"))
        node("down-b").assertIsNotEnabled()
        node("up-b").assertIsDisplayed().performClick()
        node("error").assertTextEquals(strings.commonFailedTryAgain)
        compose.runOnIdle { rows = listOf(beta) + middle + alpha }
        compose.runOnIdle { staleMove() }
        node("list").performScrollToNode(hasTestTag("workspace-down-a"))
        node("down-a").assertIsNotEnabled()
        node("close").performClick()
        node("manager").assertDoesNotExist()
        compose.runOnIdle { assertEquals(listOf(WorkspaceEdit.Move(beta, up = true)), edits) }
    }
}

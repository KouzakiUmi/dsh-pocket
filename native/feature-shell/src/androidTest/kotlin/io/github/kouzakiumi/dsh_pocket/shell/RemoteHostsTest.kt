package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsRow
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsScaffold
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.relay.WorkspaceBackupPage
import io.github.kouzakiumi.dsh_pocket.computer.ComputerBookmark
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class RemoteHostsTest {
    @get:Rule val compose = createComposeRule()
    private val s = L10n.forTag("en")

    @Test fun choosePairedComputerEditAndPairAreSeparateActions() {
        val actions = mutableListOf<Pair<String?, Boolean>>()
        compose.setContent {
            DshTheme(darkTheme = false) {
                RemoteComputerRows(s, listOf(ComputerBookmark("a", "Desk", "desk:1000")), false,
                    true, null, {}, { id, edit -> actions += id to edit })
            }
        }
        compose.onNodeWithText("desk:1000").assertIsDisplayed()
        compose.onNodeWithTag("remote-computer-edit-a").performClick()
        compose.onNodeWithTag("remote-computer-a").performClick()
        compose.onNodeWithTag("remote-computer").performClick()
        compose.runOnIdle { assertEquals(listOf("a" to true, "a" to false, null to false), actions) }
    }

    @Test fun topBackFromConversationBackupKeepsDirectoryAtMoreWithoutAnotherSwipe() {
        compose.setContent {
            DshTheme(darkTheme = false) {
                val history = rememberSaveableStateHolder()
                var backup by remember { mutableStateOf(false) }
                Box(Modifier.height(420.dp)) {
                    RemoteDirectoryFrame(history, !backup) {
                        DshSettingsScaffold(s.commonRemoteHost) {
                            item { DshSettingsRow(s.remoteRelaySignInTitle, Modifier.testTag("sign-in")) }
                            items(18) { DshSettingsRow("SSH $it") }
                            item("more") { RemoteDirectoryMore(s, true, true, { backup = true }, {}, {}) }
                        }
                    }
                    if (backup) WorkspaceBackupPage(null, s, { backup = false }, current = { backup })
                }
            }
        }
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag("remote-session-backup"))
        compose.onNodeWithTag("remote-session-backup").performScrollTo().performClick()
        compose.onNodeWithTag("backup-page").assertIsDisplayed()
        compose.onNodeWithContentDescription(s.commonBack).performClick()
        compose.onNodeWithTag("remote-session-backup").assertIsDisplayed()
        compose.onNodeWithTag("sign-in").assertDoesNotExist()
    }
}

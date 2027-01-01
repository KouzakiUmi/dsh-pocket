package io.github.kouzakiumi.dsh_pocket.shell

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.DshBottomSheet
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsRow
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsScaffold
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsSection
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.relay.WorkspaceBackupPage
import io.github.kouzakiumi.dsh_pocket.computer.ComputerBookmark
import io.github.kouzakiumi.dsh_pocket.ssh.SshBookmark
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test

class RemoteHostsTest {
    @get:Rule val compose = createComposeRule()
    private val s = L10n.forTag("en")

    @Test fun pluginSettingsShareTheActivityWindowAndBackRestoresTheCatalogueScroll() {
        lateinit var back: androidx.activity.OnBackPressedDispatcher
        lateinit var catalogue: android.view.View
        lateinit var plugin: android.view.View
        lateinit var scroll: androidx.compose.foundation.lazy.LazyListState
        compose.setContent {
            DshTheme(darkTheme = false) {
                var open by remember { mutableStateOf(false) }
                scroll = rememberLazyListState()
                back = checkNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
                val page: (@Composable () -> Unit)? = if (!open) null else ({
                    plugin = LocalView.current.rootView
                    BackHandler { open = false }
                    DshSettingsScaffold("Plugin", onNavigateBack = { open = false }, backContentDescription = s.commonBack) {
                        item { DshSettingsRow("Plugin settings", Modifier.testTag("fixture-form")) }
                    }
                })
                PluginEntryHost(page) {
                    catalogue = LocalView.current.rootView
                    DshSettingsScaffold("Catalogue", listState = scroll, listModifier = Modifier.testTag("fixture-list")) {
                        items(40) { index ->
                            DshSettingsRow("Entry $index", Modifier.testTag("fixture-entry-$index"), onClick = { open = true })
                        }
                    }
                }
            }
        }
        compose.onNodeWithTag("fixture-list").performScrollToIndex(18)
        val before = compose.runOnIdle { scroll.firstVisibleItemIndex to scroll.firstVisibleItemScrollOffset }
        compose.onNodeWithTag("fixture-entry-19").assertIsDisplayed().performClick()
        compose.onNodeWithTag("fixture-form").assertIsDisplayed()
        compose.onNodeWithTag("fixture-list").assertDoesNotExist()
        compose.onAllNodes(isDialog()).assertCountEquals(0)
        compose.runOnIdle {
            assertSame(catalogue, plugin)
            back.onBackPressed()
        }
        compose.onNodeWithTag("shell-plugin-page").assertDoesNotExist()
        compose.onNodeWithTag("fixture-entry-19").assertIsDisplayed()
        compose.runOnIdle { assertEquals(before, scroll.firstVisibleItemIndex to scroll.firstVisibleItemScrollOffset) }
    }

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

    @Test fun hostChooserRowsKeepExistingHostsVisibleWhileLoadingAndShowRetryOnlyWhenDone() {
        val loading = mutableStateOf(true)
        val hosts = mutableStateOf<List<SshBookmark>?>(listOf(SshBookmark("s1", "Lab", "lab:22")))
        val computers = listOf(ComputerBookmark("c1", "Desk", "desk:1000"))
        val relays = listOf(HostChooserRelayItem("r1", "Office", true))
        var reloads = 0
        compose.setContent {
            DshTheme(darkTheme = false) {
                DshSettingsSection {
                    HostChooserRows(
                        s = s,
                        profile = null,
                        available = true,
                        computers = computers,
                        hosts = hosts.value,
                        relaySignedIn = true,
                        relayHosts = relays,
                        relayBusy = false,
                        loading = loading.value,
                        reload = { reloads++ },
                        choose = { _, _ -> },
                    )
                }
            }
        }
        compose.onNodeWithTag("switcher-loading").assertIsDisplayed()
        compose.onNodeWithTag("switcher-computer-c1").assertIsDisplayed()
        compose.onNodeWithTag("switcher-ssh-s1").assertIsDisplayed()
        compose.onNodeWithTag("switcher-relay-r1").assertIsDisplayed()
        compose.onNodeWithText(s.commonRetry).assertDoesNotExist()
        compose.runOnIdle {
            loading.value = false
            hosts.value = null
        }
        compose.onNodeWithTag("switcher-loading").assertDoesNotExist()
        compose.onNodeWithText(s.commonRetry).assertIsDisplayed().performClick()
        compose.onNodeWithTag("switcher-computer-c1").assertIsDisplayed()
        compose.onNodeWithTag("switcher-relay-r1").assertIsDisplayed()
        compose.runOnIdle { assertEquals(1, reloads) }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test fun hostChooserDismissGuardBlocksHideWhileConnectingAndAllowsAfterward() {
        val available = mutableStateOf(true)
        var dismissed = 0
        compose.setContent {
            DshTheme(darkTheme = false) {
                val scope = rememberCoroutineScope()
                val canDismiss by rememberUpdatedState(available.value)
                val sheet = rememberModalBottomSheetState(
                    skipPartiallyExpanded = true,
                    confirmValueChange = { it != SheetValue.Hidden || canDismiss },
                )
                DshBottomSheet(
                    onDismissRequest = { if (canDismiss) dismissed++ else scope.launch { sheet.show() } },
                    modifier = Modifier.testTag("host-switcher"),
                    title = s.remoteSwitchHost,
                    closeContentDescription = s.commonClose,
                    sheetState = sheet,
                ) {
                    Column(Modifier.height(240.dp).testTag("switcher-body")) {
                        Text(s.commonThisPhone)
                    }
                }
            }
        }
        compose.onNodeWithTag("switcher-body").assertIsDisplayed()
        compose.runOnIdle { available.value = false }
        compose.onNodeWithTag("switcher-body").performTouchInput { swipeDown() }
        compose.waitForIdle()
        compose.onNodeWithTag("switcher-body").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(0, dismissed)
            available.value = true
        }
        compose.onNodeWithTag("switcher-body").performTouchInput { swipeDown() }
        compose.waitUntil(5_000) { dismissed == 1 }
    }
}

package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.runtime.*
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class WorkspaceImportPaneTest {
    @get:Rule val compose = createComposeRule()
    private val s = L10n.of(L10nLocale.En)
    private var calls = 0
    private var refreshes = 0
    private var opened: String? = null
    private var ready by mutableStateOf(true)

    private fun show(
        account: Boolean = true,
        run: suspend (suspend (WorkspaceImportStep) -> Unit) -> WorkspaceImportResult,
    ) {
        compose.setContent {
            DshTheme(darkTheme = false) {
                WorkspaceImportPane(s, WorkspaceImportLimits(123, 50, account), ready = { ready }, onDismiss = {},
                    onAuthRequired = {}, onImported = { refreshes++ }, canOpen = { it == "first" },
                    onOpen = { opened = it }, execute = { file, progress ->
                        assertNull(file)
                        calls++
                        run(progress)
                    })
            }
        }
    }

    private fun node(name: String) = compose.onNodeWithTag("workspace-import-$name")

    @Test fun zipOnlyHostNeverOffersAccountOrStartsAutomatically() {
        show(account = false) { error("unexpected") }
        node("account").assertDoesNotExist()
        node("archive").assertIsEnabled()
        compose.runOnIdle { assertEquals(0, calls) }
    }

    @Test fun cancelAfterProgressStopsTheOriginalPostAndKeepsThePartialImportWarning() {
        val ended = CompletableDeferred<Unit>()
        show { progress ->
            try {
                progress(WorkspaceImportStep.Download(1_048_576, null))
                awaitCancellation()
            } finally { ended.complete(Unit) }
        }
        val click = checkNotNull(node("account").fetchSemanticsNode().config[SemanticsActions.OnClick].action)
        compose.runOnIdle { click(); click() }
        compose.onNodeWithText(s.dsImportDownloading("1.0", "?")).assertExists()
        compose.onNodeWithText(s.dsImportKeepsWritten).assertExists()
        node("cancel").performClick()
        compose.waitUntil(3_000) { ended.isCompleted }
        compose.onNodeWithText(s.dsImportCancelled).assertExists()
        compose.runOnIdle { assertEquals(1, calls); assertEquals(0, refreshes) }
    }

    @Test fun onlyTheConfirmedFirstImportedSessionCanOpenAndOnlyWhileCurrent() {
        show {
            WorkspaceImportResult.Done("w", "/a", listOf("first", "second"), 5, 2,
                listOf(WorkspaceImportResult.Skip("bad", null, "private")), null)
        }
        node("account").performClick()
        compose.onNodeWithText(s.dsImportDone(2L)).assertExists()
        compose.onNodeWithText(s.dsImportSkipped(1L)).assertExists()
        compose.onNodeWithText(s.dsImportOmitted(2L)).assertExists()
        val click = checkNotNull(node("open").fetchSemanticsNode().config[SemanticsActions.OnClick].action)
        compose.runOnIdle {
            assertEquals(1, refreshes)
            assertNull(opened)
            ready = false
            click()
            assertNull(opened)
            ready = true
        }
        node("open").performClick()
        compose.runOnIdle { assertEquals("first", opened) }
    }
}

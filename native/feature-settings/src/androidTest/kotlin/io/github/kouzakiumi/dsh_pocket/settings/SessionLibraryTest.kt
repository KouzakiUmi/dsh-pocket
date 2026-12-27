package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10nLocale
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshMuxFrameHandler
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshMuxLink
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshMuxLossHandler
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshMuxOptions
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRpcResult
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionProjections
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionSummary
import java.time.Instant
import kotlin.time.Duration
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class SessionLibraryTest {

    @get:Rule
    val rule = createComposeRule()

    private val en = L10n.of(L10nLocale.En)

    private fun summary(id: String, title: String, running: Boolean = false) = SessionSummary(
        sessionId = id,
        updatedAt = Instant.ofEpochMilli(1000L),
        running = running,
        blank = false,
        agentAvailable = true,
        cwd = "/repo",
        projections = SessionProjections(1, buildJsonObject { put("title", title) }),
    )

    private class StubCarrier : DshCarrier {
        override val kind: String = "stub"
        override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult =
            DshRpcResult.Ok(buildJsonObject { put("items", kotlinx.serialization.json.JsonArray(emptyList())) })

        override suspend fun openLink(options: DshMuxOptions): DshMuxLink = object : DshMuxLink {
            override fun start(onFrame: DshMuxFrameHandler, onLost: DshMuxLossHandler) = Unit
            override fun open(streamId: String, endpoint: String, payload: JsonObject) = Unit
            override fun sendItem(streamId: String, value: JsonElement?) = Unit
            override fun endUplink(streamId: String) = Unit
            override fun cancel(streamId: String) = Unit
            override suspend fun close(code: Int, reason: String) = Unit
        }
    }

    @Test
    fun searchFilterRunningArchiveConfirmAndRestoreOpenFlow() {
        val archivedCalls = mutableListOf<Pair<String, Boolean>>()
        val restoredCalls = mutableListOf<Pair<String, Boolean>>()
        val opened = mutableListOf<String>()
        var state by mutableStateOf(
            SessionLibraryState(
                sessions = listOf(
                    summary("s-run", "Running chat", running = true),
                    summary("s-arch", "Old archived"),
                ),
                archivedIds = setOf("s-arch"),
            ),
        )

        rule.setContent {
            DshTheme(darkTheme = false) {
                SessionLibraryContent(
                    state = state,
                    strings = en,
                    onBack = {},
                    onQueryChange = { q -> state = state.copy(query = q) },
                    onFilterChange = { f -> state = state.copy(filter = f) },
                    onRetry = {},
                    onOpenActiveSession = { id -> opened.add(id) },
                    onArchive = { id, stop -> archivedCalls.add(id to stop) },
                    onRestore = { id, openAfter -> restoredCalls.add(id to openAfter) },
                    onDismissActionError = { state = state.copy(actionError = null) },
                )
            }
        }

        rule.onNodeWithTag("session-library-prompt").assertIsDisplayed()
        rule.onNodeWithTag(SessionLibraryTags.Search).performTextInput("a")
        // Running session requires confirmation before archiving with stopActivity = true.
        rule.onNodeWithTag(SessionLibraryTags.action("s-run")).performClick()
        rule.onNodeWithTag(SessionLibraryTags.ArchiveConfirmDialog).assertIsDisplayed()
        rule.onNodeWithTag(SessionLibraryTags.ArchiveConfirmButton).performClick()
        assertEquals(listOf("s-run" to true), archivedCalls)

        // Tapping an archived session prompts Restore and open instead of opening directly.
        rule.onNodeWithTag(SessionLibraryTags.row("s-arch")).performClick()
        rule.onNodeWithTag(SessionLibraryTags.RestoreOpenDialog).assertIsDisplayed()
        rule.onNodeWithTag(SessionLibraryTags.RestoreOpenButton).performClick()
        assertEquals(listOf("s-arch" to true), restoredCalls)
        assertEquals(emptyList<String>(), opened)

        // Filter chip narrows to archived only.
        rule.onNodeWithTag(SessionLibraryTags.SearchClear).performClick()
        rule.onNodeWithTag(SessionLibraryTags.FilterArchived).performClick()
        rule.waitForIdle()
        rule.onNodeWithTag(SessionLibraryTags.row("s-arch")).assertIsDisplayed()
        rule.onNodeWithTag(SessionLibraryTags.row("s-run")).assertDoesNotExist()

        // Search input filters cleanly.
        rule.onNodeWithTag(SessionLibraryTags.Search).performTextInput("nomatch")
        rule.waitForIdle()
        rule.onNodeWithTag(SessionLibraryTags.Empty).assertIsDisplayed()
    }

    @Test
    fun archivedDeleteRequiresASecondConfirmationAndDoesNotSurviveAnInventoryReset() {
        val archived = summary("arch", "Archived")
        val deleted = mutableListOf<String>()
        var state by mutableStateOf(SessionLibraryState(
            sessions = listOf(archived), archivedIds = setOf("arch"), filter = SessionLibraryFilter.Archived,
        ))
        rule.setContent {
            DshTheme(darkTheme = false) {
                SessionLibraryContent(
                    state, en, {}, {}, {}, {}, {}, { _, _ -> }, { _, _ -> }, {},
                    checkDeletion = { true }, onDelete = { row, _ -> deleted += row.sessionId },
                )
            }
        }
        fun ask() {
            rule.onNodeWithTag(SessionLibraryTags.row("arch")).performClick()
            rule.onNodeWithTag("session-library-delete").performClick()
            rule.onNodeWithTag("session-library-delete-confirm").assertIsDisplayed()
            assertEquals(emptyList<String>(), deleted)
        }
        ask()
        rule.runOnIdle { state = state.copy(epoch = 2) }
        rule.onNodeWithTag("session-library-delete-confirm").assertDoesNotExist()
        ask()
        rule.onNodeWithTag("session-library-delete-confirm").performClick()
        assertEquals(listOf("arch"), deleted)
    }

    @Test
    fun sessionLibraryMountsAndDisposesCleanly() {
        var visible by mutableStateOf(true)
        rule.setContent {
            DshTheme(darkTheme = false) {
                if (visible) {
                    SessionLibrary(
                        carrier = StubCarrier(),
                        strings = en,
                        onBack = { visible = false },
                        onOpenSession = {},
                    )
                }
            }
        }
        rule.onNodeWithTag(SessionLibraryTags.Root).assertIsDisplayed()
        visible = false
        rule.waitForIdle()
    }
}

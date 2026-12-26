package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class SessionArtifactsTest {
    @get:Rule val compose = createComposeRule()
    private val strings = L10n.forTag("en")
    private val groups = listOf(ArtifactTurn(3, 17, true, listOf(SessionArtifact("out/report.txt", "Q3 summary"))))

    private class Host(private val readable: Boolean = true) : DshCarrier {
        override val kind = "fixture"
        override fun allowsEndpoint(endpoint: String) = readable
        val calls = CopyOnWriteArrayList<Triple<String, String, String>>()
        override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("unexpected follow")
        override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
            calls += Triple(endpoint, args.getValue("workspaceFileScopeId").jsonPrimitive.content,
                args.getValue("path").jsonPrimitive.content)
            check(endpoint == "workspaceFiles/read")
            return DshRpcResult.Ok(Json.parseToJsonElement("""{"text":"report body","lines":1,"eof":true}"""))
        }
        override fun equals(other: Any?) = other is Host
        override fun hashCode() = 1
    }

    private fun waitFor(matcher: SemanticsMatcher) {
        compose.waitUntil(5_000) { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun emptyAndDeliveredRowsUseTheSessionScopeAndBackReturnsToTheList() {
        val host = Host()
        val loaded = mutableStateOf(emptyList<ArtifactTurn>())
        compose.setContent {
            DshTheme(darkTheme = false) {
                SessionArtifactsContent(WorkspaceFileOwner(host, "s"), "/work", loaded.value, strings, { true }, {})
            }
        }
        compose.onNodeWithTag("artifacts-empty").assertExists()
        compose.runOnIdle { loaded.value = groups }
        compose.onNodeWithText(strings.featuresArtifactsTotal(1L)).assertExists()
        compose.onNodeWithTag("artifact-turn-17").assertExists()
        compose.onNodeWithTag("artifact-17-0").assert(hasText("Q3 summary")).performClick()
        waitFor(hasText("report body"))
        assertEquals(listOf(Triple("workspaceFiles/read", "s", "out/report.txt")), host.calls)
        compose.onNodeWithContentDescription(strings.commonBack).performClick()
        waitFor(hasTestTag("artifact-17-0-actions"))
    }

    @Test fun staleMenuCannotReadFromAnEquivalentReconnectedHostOrARetiredSession() {
        val old = Host()
        val next = Host()
        val owner = mutableStateOf(WorkspaceFileOwner(old, "s"))
        val active = AtomicBoolean(true)
        compose.setContent {
            DshTheme(darkTheme = false) {
                SessionArtifactsContent(owner.value, "/work", groups, strings, active::get, {})
            }
        }
        compose.onNodeWithTag("artifact-17-0-actions").performScrollTo().performClick()
        waitFor(hasTestTag("artifact-preview"))
        compose.onNodeWithTag("artifact-share").assertExists()
        compose.onNodeWithTag("artifact-save").assertExists()
        compose.onNodeWithTag("artifact-copy").assertExists()
        compose.runOnIdle { owner.value = WorkspaceFileOwner(next, "s") }
        compose.onNodeWithTag("artifact-preview").assertDoesNotExist()
        compose.runOnIdle { active.set(false) }
        compose.onNodeWithTag("artifact-17-0").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("workspace-refresh").assertDoesNotExist()
        assertTrue(old.calls.isEmpty())
        assertTrue(next.calls.isEmpty())
    }

    @Test fun malformedSelectionsAndOrdinaryChatLinksCannotRequestTextPreviews() {
        val host = Host()
        val back = AtomicBoolean()
        val chat = mutableStateOf(false)
        compose.setContent {
            DshTheme(darkTheme = false) {
                if (chat.value) {
                    WorkspaceBrowser(host, "s", strings, { back.set(true) }, renderMarkdown = null, initialFile = "out/report.txt")
                } else {
                    val invalid = listOf(ArtifactTurn(1, 2, true, listOf(SessionArtifact("../secrets.txt"))))
                    SessionArtifactsContent(WorkspaceFileOwner(host, "s"), "/work", invalid, strings, { true }, {})
                }
            }
        }
        compose.onNodeWithTag("artifact-2-0").assertIsNotEnabled()
        compose.onNodeWithTag("artifact-2-0-actions").assertIsNotEnabled()
        compose.runOnIdle { chat.value = true }
        compose.waitUntil(5_000) { back.get() }
        assertTrue(host.calls.isEmpty())
    }

    @Test fun aHostWithoutReadPermissionOnlyOffersCopyPath() {
        val host = Host(readable = false)
        compose.setContent {
            DshTheme(darkTheme = false) {
                SessionArtifactsContent(WorkspaceFileOwner(host, "s"), "/work", groups, strings, { true }, {})
            }
        }
        compose.onNodeWithTag("artifact-17-0").performClick()
        waitFor(hasTestTag("artifact-copy"))
        compose.onNodeWithTag("artifact-preview").assertDoesNotExist()
        compose.onNodeWithTag("artifact-open").assertDoesNotExist()
        compose.onNodeWithTag("artifact-save").assertDoesNotExist()
        compose.onNodeWithTag("artifact-share").assertDoesNotExist()
        assertTrue(host.calls.isEmpty())
    }
}

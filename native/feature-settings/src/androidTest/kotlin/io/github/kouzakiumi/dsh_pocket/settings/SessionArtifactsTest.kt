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
import kotlinx.coroutines.awaitCancellation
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
        val cancelled = AtomicBoolean()
        override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("unexpected follow")
        override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
            calls += Triple(endpoint, args.getValue("workspaceFileScopeId").jsonPrimitive.content,
                args.getValue("path").jsonPrimitive.content)
            if (endpoint == "workspaceFiles/stat") return DshRpcResult.Ok(Json.parseToJsonElement(
                """{"version":"v","bytes":2}"""))
            if (endpoint == "workspaceFiles/readBytes") {
                try {
                    awaitCancellation()
                } finally {
                    cancelled.set(true)
                }
            }
            check(endpoint == "workspaceFiles/read")
            return DshRpcResult.Ok(Json.parseToJsonElement("""{"text":"report body","lines":1,"eof":true}"""))
        }
        override fun equals(other: Any?) = other is Host
        override fun hashCode() = 1
    }

    private fun waitFor(matcher: SemanticsMatcher) {
        compose.waitUntil(5_000) { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun twoDownloadsAreIndependentAndCancellingOneDoesNotPublishOrCancelTheOther() {
        // Both fake streams wait forever before producing bytes. Never touch the device's public storage.
        val host = Host()
        val group = ArtifactTurn(2, 19, true, listOf(SessionArtifact("first.pdf"), SessionArtifact("second.pdf")))
        compose.setContent {
            DshTheme(darkTheme = false) {
                SessionArtifactsContentBody(WorkspaceFileOwner(host, "s"), "/work", listOf(group),
                    strings, { true }, {}, null, "local:", null, group)
            }
        }
        for (index in 0..1) {
            compose.onNodeWithTag("artifact-19-$index-actions").assertIsEnabled().performClick()
            waitFor(hasTestTag("artifact-save"))
            compose.onNodeWithTag("artifact-save").assert(hasText(strings.chatSaveToDownloads))
                .performScrollTo().performClick()
            compose.waitUntil(5_000) { host.calls.count { it.first == "workspaceFiles/readBytes" } == index + 1 }
            compose.onNodeWithTag("artifact-19-$index-actions").assertIsNotEnabled()
        }
        compose.onAllNodesWithText(strings.chatSavingToDownloads).assertCountEquals(2)
        compose.onAllNodesWithText(strings.commonCancel)[0].performClick()
        waitFor(hasText(strings.commonCancelled))
        compose.onNodeWithText(strings.chatSavingToDownloads).assertExists()
        compose.onNodeWithText(strings.commonCancel).performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText(strings.commonCancelled).fetchSemanticsNodes().size == 2 }
        assertEquals(listOf("first.pdf", "second.pdf"),
            host.calls.filter { it.first == "workspaceFiles/readBytes" }.map { it.third })
    }

    @Test fun deliveredCardExpandsAfterFourAndLongPressReusesTheScopedActionsWithoutReading() {
        val host = Host()
        val group = ArtifactTurn(2, 19, true, (1..5).map { SessionArtifact("out/art-$it.txt") })
        compose.setContent {
            DshTheme(darkTheme = false) {
                SessionArtifactsContentBody(WorkspaceFileOwner(host, "s"), "/work", listOf(group),
                    strings, { true }, {}, null, "local:", null, group)
            }
        }
        compose.onNodeWithText(strings.chatDeliveredFiles(5)).assertExists()
        compose.onNodeWithTag("artifact-19-4").assertDoesNotExist()
        compose.onNodeWithTag("chat-artifacts-expand-19").performClick()
        compose.onNodeWithTag("artifact-19-4").assertExists()
        compose.onNodeWithTag("artifact-19-0").performTouchInput { longClick() }
        waitFor(hasText(strings.chatCopyPath))
        compose.runOnIdle { assertTrue(host.calls.isEmpty()) }
    }

    @Test fun cancellingAnImagePreviewRetiresTheDownloadAndOffersRetry() {
        val host = Host()
        val images = listOf(ArtifactTurn(3, 17, true, listOf(SessionArtifact("out/photo.png"))))
        compose.setContent {
            DshTheme(darkTheme = false) {
                SessionArtifactsContent(WorkspaceFileOwner(host, "s"), "/work", images, strings, { true }, {})
            }
        }
        compose.onNodeWithTag("artifact-17-0").performClick()
        compose.waitUntil(5_000) { host.calls.any { it.first == "workspaceFiles/readBytes" } }
        compose.onNodeWithTag("artifact-cancel").performClick()
        waitFor(hasTestTag("workspace-retry"))
        compose.onNodeWithTag("workspace-save").assertIsNotEnabled()
        compose.onNodeWithText(strings.commonCancelled).assertExists()
        assertTrue(host.cancelled.get())
        assertEquals(listOf("workspaceFiles/stat", "workspaceFiles/readBytes"), host.calls.map { it.first })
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
        compose.onNodeWithTag("artifact-save-as").assertExists()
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
        compose.onNodeWithTag("artifact-save-as").assertDoesNotExist()
        compose.onNodeWithTag("artifact-share").assertDoesNotExist()
        assertTrue(host.calls.isEmpty())
    }
}

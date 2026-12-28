package io.github.kouzakiumi.dsh_pocket.settings

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.ui.test.*
import androidx.compose.ui.semantics.SemanticsActions
import androidx.core.app.ActivityOptionsCompat
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import java.io.ByteArrayOutputStream
import java.util.Base64
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import org.junit.Assert.*
import androidx.compose.ui.test.junit4.createComposeRule
import io.github.kouzakiumi.dsh_pocket.chat.ChatMediaResult
import io.github.kouzakiumi.dsh_pocket.chat.ChatMediaCost
import io.github.kouzakiumi.dsh_pocket.chat.ChatMediaFile
import io.github.kouzakiumi.dsh_pocket.chat.ChatMediaProvenance
import io.github.kouzakiumi.dsh_pocket.chat.ChatMediaRequest
import io.github.kouzakiumi.dsh_pocket.chat.LocalMediaCard
import io.github.kouzakiumi.dsh_pocket.chat.rememberChatImageInput
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.botsFileCount
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.botsFolderCount
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonRetry
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonDetails
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.mediaOriginalPrompt
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.mediaCostEstimate
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.mediaNotGenerated
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.mediaPartial
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.mediaEdit
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.viewArtifactChanged
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.ToolStatus
import kotlin.time.Duration
import kotlinx.serialization.json.*
import org.junit.Rule
import org.junit.Test

class WorkspaceBrowserTest {
    @get:Rule val compose = createComposeRule()

    @Test fun opensOneTextPageAndReturnsToTheListing() {
        val carrier = object : DshCarrier {
            override val kind = "fixture"
            override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("unexpected follow")
            override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?) =
                DshRpcResult.Ok(Json.parseToJsonElement(when (endpoint) {
                    "workspaceFiles/list" -> """{"entries":[{"name":"notes","type":"file"}]}"""
                    "workspaceFiles/read" -> """{"text":"example","lines":1,"eof":true}"""
                    else -> error(endpoint)
                }))
        }
        compose.setContent { DshTheme(darkTheme = false) { WorkspaceBrowser(carrier, "a", L10n.forTag("en")) {} } }
        fun waitFor(matcher: SemanticsMatcher) = compose.waitUntil(5_000) {
            compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()
        }
        waitFor(hasTestTag("file-notes"))
        compose.onNodeWithTag("file-notes").performClick()
        waitFor(hasText("example"))
        compose.onNodeWithText("Next").assertIsNotEnabled()
        compose.onNodeWithContentDescription("Back").performClick()
        waitFor(hasTestTag("file-notes"))
    }

    private val strings = L10n.forTag("en")

    private class Host(val respond: suspend (String, JsonObject) -> String) : DshCarrier {
        override val kind = "fixture"
        val calls = CopyOnWriteArrayList<String>()
        override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("unexpected follow")
        override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
            calls += endpoint
            return DshRpcResult.Ok(Json.parseToJsonElement(respond(endpoint, args)))
        }
        // Reconnects may have the same configuration and session id.
        override fun equals(other: Any?) = other is Host
        override fun hashCode() = 1
    }

    private fun awaitNode(matcher: SemanticsMatcher) {
        compose.waitUntil(5_000) { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun detailTabUsesTheHostBackActionAndKeepsItsOwnSearchAndFileMenu() {
        val navigation = WorkspaceBrowserNavigation()
        var exits = 0
        val host = Host { endpoint, _ ->
            when (endpoint) {
                "workspaceFiles/list" -> """{"entries":[{"name":"notes","type":"file"}]}"""
                "workspaceFiles/read" -> """{"text":"example","lines":1,"eof":true}"""
                else -> error(endpoint)
            }
        }
        compose.setContent {
            DshTheme(darkTheme = true) {
                WorkspaceBrowser(host, "s", strings, { exits++ }, renderMarkdown = null,
                    sessionFiles = { listOf("notes") }, navigation = navigation)
            }
        }
        awaitNode(hasTestTag("file-notes"))
        compose.onNodeWithTag("workspace-embedded").assertExists()
        compose.onNodeWithTag("dsh-settings-large-title").assertDoesNotExist()
        compose.onNodeWithContentDescription("Back").assertDoesNotExist()
        compose.onNodeWithTag("workspace-refresh").assertIsEnabled()
        compose.onNodeWithTag("workspace-search").assertExists()
        compose.onNodeWithTag("workspace-menu-notes").assertHasClickAction()
        compose.onNodeWithTag("file-notes").performClick()
        awaitNode(hasText("example"))
        compose.runOnIdle { navigation.back { exits++ } }
        awaitNode(hasTestTag("file-notes"))
        assertEquals(0, exits)
        compose.runOnIdle { navigation.back { exits++ } }
        assertEquals(1, exits)
    }

    @Test fun pullRefreshesTheOpenDirectoryEvenWhenTheHostHasNoWatch() {
        val count = AtomicInteger()
        val host = Host { endpoint, args ->
            assertEquals("workspaceFiles/list", endpoint)
            assertEquals(JsonPrimitive("."), args["path"])
            """{"entries":[{"name":"dir-${count.incrementAndGet()}","type":"directory"}]}"""
        }
        compose.setContent { DshTheme(false) { WorkspaceBrowser(host, "s", strings) {} } }
        awaitNode(hasTestTag("file-dir-1"))
        compose.onNodeWithTag("workspace-pull").performTouchInput { swipeDown(startY = height * .35f) }
        awaitNode(hasTestTag("file-dir-2"))
        compose.onNodeWithTag("file-dir-1").assertDoesNotExist()
        compose.onNodeWithTag("file-dir-2").performSemanticsAction(SemanticsActions.OnLongClick)
        compose.onNodeWithTag("workspace-share").assertDoesNotExist()
        compose.onNodeWithTag("workspace-open-with").assertDoesNotExist()
    }

    @Test fun visibleImageShowsTimeAndCountsAndLongPressPinsTheThumbnailRevision() {
        val png = ByteArrayOutputStream().also {
            Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it)
        }.toByteArray()
        val data = Base64.getEncoder().encodeToString(png)
        var version = "1:2:${png.size}:1700000000000000000:3"
        val host = Host { endpoint, args ->
            assertEquals(JsonPrimitive("s"), args["workspaceFileScopeId"])
            when (endpoint) {
                "workspaceFiles/list" -> """{"entries":[{"name":"src","type":"directory"},{"name":"icon.png","type":"file","size":${png.size}}]}"""
                "workspaceFiles/stat" -> {
                    assertEquals(JsonPrimitive("icon.png"), args["path"])
                    """{"bytes":${png.size},"version":"$version"}"""
                }
                "workspaceFiles/readBytes" -> """{"version":"$version","data":"$data","eof":true}"""
                else -> error(endpoint)
            }
        }
        compose.setContent { DshTheme(false) { WorkspaceBrowser(host, "s", strings) {} } }
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag("workspace-thumbnail-icon.png", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("workspace-counts").assertTextContains(strings.botsFolderCount(1), substring = true)
            .assertTextContains(strings.botsFileCount(1), substring = true)
        compose.onNodeWithTag("file-icon.png").assertTextContains("${png.size} B · ", substring = true)
            .performSemanticsAction(SemanticsActions.OnLongClick)
        compose.onNodeWithTag("workspace-open-with").assertExists()
        compose.runOnIdle { version = "replacement" }
        compose.onNodeWithTag("workspace-share").performClick()
        awaitNode(hasText(strings.viewArtifactChanged))
        assertEquals(1, host.calls.count { it == "workspaceFiles/readBytes" })
    }

    @Test fun generatedGalleryDetailsUseTheSelectedImageAndOnlyItsVerifiedWorkspaceAction() {
        val png = ByteArrayOutputStream().also {
            Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it)
        }.toByteArray()
        val source = Base64.getEncoder().encodeToString(png)
        val first = "batch/cat-1.png"
        val second = "batch/cat-2.png"
        val result = ChatMediaResult(false, ToolStatus.SUCCEEDED, listOf(first, second),
            prompt = "draw a cat", revised = "a kitten on the windowsill",
            request = ChatMediaRequest(label = "Seedream 5.0", amount = 3, ratio = "3:4"),
            fileInfo = mapOf(first to ChatMediaFile(1024, 1024), second to ChatMediaFile(1536, 2048)),
            cost = ChatMediaCost(0.6, "CNY"), provenance = ChatMediaProvenance(c2pa = true, implicitLabel = true))
        val host = Host { endpoint, args ->
            if (endpoint == "settings/describe") "{}" else {
                assertTrue(args.getValue("path").jsonPrimitive.content in result.files)
                assertEquals("s", args.getValue("workspaceFileScopeId").jsonPrimitive.content)
                when (endpoint) {
                    "workspaceFiles/stat" -> """{"version":"v1","bytes":${png.size}}"""
                    "workspaceFiles/readBytes" -> """{"version":"v1","data":"$source","eof":true}"""
                    else -> error(endpoint)
                }
            }
        }
        val opened = mutableListOf<String>()
        compose.setContent {
            DshTheme(darkTheme = false) {
                WithGeneratedMedia(host, "s", strings, rememberChatImageInput("s") { error("unexpected attachment") },
                    current = { true }, canCompose = { false }, openFile = { opened += it },
                    revise = { _, _ -> error("revise") }, regenerate = { error("send") }, reuse = { error("reuse") }) {
                    val render = checkNotNull(LocalMediaCard.current)
                    render(result)
                }
            }
        }
        awaitNode(hasContentDescription("cat-2.png"))
        compose.onNodeWithTag("generated-media-grid").assertIsDisplayed()
        compose.onNodeWithText(strings.mediaNotGenerated).assertIsDisplayed().assertHasNoClickAction()
        compose.onNodeWithText(strings.mediaPartial(2, 3), substring = true).assertExists()
        compose.onNodeWithContentDescription("cat-2.png").performClick()
        awaitNode(hasTestTag("chat-media-viewer"))
        compose.onNodeWithText(strings.commonDetails).performClick()
        awaitNode(hasTestTag("generated-media-file"))
        compose.onNodeWithText("Seedream 5.0").assertExists()
        compose.onNodeWithText("1536 × 2048").assertExists()
        compose.onNodeWithText("1024 × 1024").assertDoesNotExist()
        compose.onNodeWithText(strings.mediaCostEstimate("¥0.60")).assertExists()
        compose.onNodeWithText("C2PA · Embedded").assertExists()
        compose.onNodeWithText(strings.mediaOriginalPrompt("draw a cat")).assertExists()
        compose.onNodeWithTag("generated-media-description").assertTextEquals("a kitten on the windowsill")
        compose.onNodeWithTag("generated-media-file").performScrollTo().performClick()
        compose.onNodeWithTag("chat-media-viewer").assertDoesNotExist()
        compose.runOnIdle { assertEquals(listOf(second), opened) }
    }

    @Test fun generatedVideoDetailsRoundTheClipAndRetireAnOldFileTapWhenTheSameSessionReconnects() {
        val selected = mutableStateOf<DshCarrier>(Host { _, _ -> "{}" }, referentialEqualityPolicy())
        val path = "out/clip.mp4"
        val result = ChatMediaResult(true, ToolStatus.SUCCEEDED, listOf("../bad.mp4", path),
            fileInfo = mapOf(path to ChatMediaFile(1920, 1080, 79.9)))
        val opened = mutableListOf<String>()
        compose.setContent {
            DshTheme(darkTheme = false) {
                WithGeneratedMedia(selected.value, "s", strings, rememberChatImageInput("s") { error("attachment") },
                    current = { true }, canCompose = { false }, openFile = { opened += it },
                    revise = { _, _ -> error("revise") }, regenerate = { error("send") }, reuse = { error("reuse") }) {
                    val render = checkNotNull(LocalMediaCard.current)
                    render(result)
                }
            }
        }
        compose.onNodeWithTag("generated-media-more").performClick()
        compose.onNodeWithText(strings.commonDetails).performScrollTo().performClick()
        awaitNode(hasTestTag("generated-media-file"))
        compose.onNodeWithText("1:20").assertExists()
        compose.onNodeWithText("1920 × 1080").assertExists()
        compose.onNodeWithText("clip.mp4").assertExists()
        compose.onNodeWithText("bad.mp4", substring = true).assertDoesNotExist()
        val tap = checkNotNull(compose.onNodeWithTag("generated-media-file").fetchSemanticsNode()
            .config[SemanticsActions.OnClick].action)
        compose.runOnIdle { selected.value = Host { _, _ -> error("no stale file read") } }
        compose.onNodeWithTag("generated-media-file").assertDoesNotExist()
        compose.runOnIdle {
            tap()
            assertTrue(opened.isEmpty())
        }
    }

    @Test fun viewerChecksThumbnailRevisionBeforeReadingAndEditingTheSelectedImage() {
        val image = ByteArrayOutputStream().also {
            Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it)
        }.toByteArray()
        val base64 = Base64.getEncoder().encodeToString(image)
        val path = "out/result.png"
        val host = Host { endpoint, args ->
            assertEquals(path, args.getValue("path").jsonPrimitive.content)
            assertEquals("s", args.getValue("workspaceFileScopeId").jsonPrimitive.content)
            when (endpoint) {
                "workspaceFiles/stat" -> """{"version":"new","bytes":${image.size}}"""
                "workspaceFiles/readBytes" -> """{"version":"new","data":"$base64","eof":true}"""
                else -> error(endpoint)
            }
        }
        val media = ChatMediaResult(false, ToolStatus.SUCCEEDED, listOf(path))
        val revisions = mutableMapOf(path to WorkspaceFileStat(null, "old", null))
        val actions = mutableListOf<String>()
        compose.setContent {
            DshTheme(darkTheme = false) {
                ChatMediaViewer(host, "s", media, path, strings, { true }, { actions += "dismiss" },
                    onEdit = { actions += it }, revisions = revisions)
            }
        }
        awaitNode(hasText(strings.viewArtifactChanged))
        assertEquals(listOf("workspaceFiles/stat"), host.calls.toList())
        compose.onNodeWithText(strings.mediaEdit).assertIsNotEnabled()
        compose.onNodeWithText(strings.commonRetry).performClick()
        awaitNode(hasTestTag("media-image"))
        compose.onNodeWithText(strings.mediaEdit).performClick()
        compose.runOnIdle {
            assertEquals("new", revisions[path]?.version)
            assertEquals(listOf("dismiss", path), actions)
        }
    }

    @Test fun viewerDismissesOnReconnectEvenIfBothCarriersAndSessionIdsCompareEqual() {
        val first = Host { _, _ -> """{"version":"new"}""" }
        val other = Host { _, _ -> error("must not load old selection on another host") }
        val selected = mutableStateOf<DshCarrier>(first, referentialEqualityPolicy())
        val path = "out/movie.mp4"
        val media = ChatMediaResult(true, ToolStatus.SUCCEEDED, listOf(path))
        val revisions = mutableMapOf(path to WorkspaceFileStat(null, "old", null))
        val dismissed = AtomicInteger()
        compose.setContent {
            DshTheme(darkTheme = false) {
                ChatMediaViewer(selected.value, "same", media, path, strings, { true },
                    { dismissed.incrementAndGet() }, revisions = revisions)
            }
        }
        awaitNode(hasText(strings.viewArtifactChanged))
        compose.runOnIdle { selected.value = other }
        compose.onNodeWithTag("chat-media-viewer").assertDoesNotExist()
        compose.runOnIdle {
            assertEquals(1, dismissed.get())
            selected.value = Host { _, _ -> error("must stay closed") }
        }
        compose.onNodeWithTag("chat-media-viewer").assertDoesNotExist()
        assertEquals(1, dismissed.get())
        assertTrue(other.calls.isEmpty())
    }

    @Test fun pagesPinTheFirstRevisionWhenGoingBackAndRetryStartsAtOne() {
        val reads = CopyOnWriteArrayList<Int>()
        val host = Host { endpoint, args ->
            when (endpoint) {
                "workspaceFiles/list" -> """{"entries":[{"name":"log","type":"file"}]}"""
                "workspaceFiles/read" -> {
                    val offset = args.getValue("range").jsonObject.getValue("offset").jsonPrimitive.int
                    reads += offset
                    when (reads.size) {
                        1 -> """{"text":"first","lines":1,"eof":false,"version":"v1"}"""
                        2 -> """{"text":"second","lines":1,"eof":true,"version":"v1"}"""
                        3 -> """{"text":"stale","lines":1,"eof":true,"version":"v2"}"""
                        else -> """{"text":"fresh","lines":1,"eof":true,"version":"v2"}"""
                    }
                }
                else -> error(endpoint)
            }
        }
        compose.setContent { DshTheme(darkTheme = false) { WorkspaceBrowser(host, "s", strings) {} } }
        awaitNode(hasTestTag("file-log"))
        compose.onNodeWithTag("file-log").performClick()
        awaitNode(hasText("first"))
        compose.onNodeWithTag("workspace-next").performClick()
        awaitNode(hasText("second"))
        compose.onNodeWithTag("workspace-previous").performClick()
        awaitNode(hasTestTag("workspace-retry"))
        compose.onNodeWithText("stale").assertDoesNotExist()
        compose.onNodeWithTag("workspace-retry").performClick()
        awaitNode(hasText("fresh"))
        assertEquals(listOf(1, 2, 1, 1), reads.toList())
    }

    @Test fun workspaceSearchOpensRelativeHitAndTogglesMarkdownAndSource() {
        val host = Host { endpoint, args ->
            when (endpoint) {
                "workspaceFiles/list" -> """{"entries":[]}"""
                "workspaceFiles/search" -> throw DshHttpException(404, "older host")
                "fileReferences/list" -> {
                    assertEquals(JsonPrimitive("s"), args["agentId"])
                    assertEquals(JsonPrimitive("guide"), args["query"])
                    """[{"kind":"file","path":"docs/guide.md"},{"kind":"file","path":"../escape"}]"""
                }
                "workspaceFiles/read" -> {
                    assertEquals(JsonPrimitive("docs/guide.md"), args["path"])
                    """{"text":"# Guide","lines":1,"eof":true,"version":"v1"}"""
                }
                else -> error(endpoint)
            }
        }
        compose.setContent {
            DshTheme(darkTheme = false) {
                WorkspaceBrowser(host, "s", strings, {}, renderMarkdown = { text -> Text(text.removePrefix("# ")) })
            }
        }
        awaitNode(hasTestTag("workspace-search"))
        compose.onNodeWithTag("workspace-upload").assertDoesNotExist()
        compose.onNodeWithTag("workspace-search").performTextReplacement("guide")
        awaitNode(hasTestTag("file-docs/guide.md"))
        compose.onNodeWithTag("file-../escape").assertDoesNotExist()
        compose.onNodeWithTag("file-docs/guide.md").performScrollTo().performClick()
        awaitNode(hasText("Guide"))
        compose.onNodeWithTag("workspace-source").performClick()
        compose.onNodeWithText("# Guide").assertExists()
        compose.onNodeWithContentDescription("Back").performClick()
        awaitNode(hasTestTag("file-docs/guide.md"))
        compose.onNodeWithTag("workspace-search").assertTextContains("guide")
    }

    @Test fun tsvPreviewRendersRowsAndPreservesSource() {
        val host = Host { endpoint, _ ->
            when (endpoint) {
                "workspaceFiles/list" -> """{"entries":[{"name":"data.tsv","type":"file"}]}"""
                "workspaceFiles/read" -> """{"text":"key\tvalue\na\t12","lines":2,"eof":true}"""
                else -> error(endpoint)
            }
        }
        compose.setContent { DshTheme(darkTheme = false) { WorkspaceBrowser(host, "s", strings) {} } }
        awaitNode(hasTestTag("file-data.tsv"))
        compose.onNodeWithTag("file-data.tsv").performClick()
        awaitNode(hasTestTag("workspace-table-0"))
        compose.onNodeWithText("value").assertExists()
        compose.onNodeWithTag("workspace-source").performClick()
        compose.onNodeWithText("key\tvalue\na\t12").assertExists()
    }

    @Test fun delayedFirstHostReadCannotReplaceASecondHostWithSameId() {
        val pending = CompletableDeferred<Unit>()
        val delayed = CompletableDeferred<Unit>()
        val resumed = CompletableDeferred<Unit>()
        val original = Host { endpoint, _ ->
            check(endpoint == "workspaceFiles/list")
            pending.complete(Unit)
            withContext(NonCancellable) { delayed.await(); resumed.complete(Unit) }
            """{"entries":[{"name":"old","type":"file"}]}"""
        }
        val replacement = Host { _, _ -> """{"entries":[{"name":"new","type":"file"}]}""" }
        val active = mutableStateOf<DshCarrier>(original, referentialEqualityPolicy())
        try {
            compose.setContent {
                DshTheme(darkTheme = false) {
                    WorkspaceBrowser(active.value, "s", strings, onBack = {}, renderMarkdown = { Text(it) })
                }
            }
            compose.waitUntil(5_000) { pending.isCompleted }
            compose.runOnIdle { active.value = replacement }
            awaitNode(hasTestTag("file-new"))
            delayed.complete(Unit)
            compose.waitUntil(5_000) { resumed.isCompleted }
            compose.onNodeWithTag("file-old").assertDoesNotExist()
            compose.onNodeWithTag("file-new").assertExists()
            compose.waitUntil(5_000) { "workspaceFiles/stat" in replacement.calls }
            assertEquals(listOf("workspaceFiles/list", "workspaceFiles/stat"), replacement.calls.toList())
        } finally {
            delayed.complete(Unit)
        }
    }

    @Test fun safPickerResultAfterSwitchDoesNotReadEitherHost() {
        val first = Host { endpoint, _ ->
            when (endpoint) {
                "workspaceFiles/list" -> """{"entries":[{"name":"file.txt","type":"file"}]}"""
                "workspaceFiles/stat" -> """{"version":"v1"}"""
                "workspaceFiles/read" -> """{"text":"notes","lines":1,"eof":true}"""
                else -> error(endpoint)
            }
        }
        val second = Host { _, _ -> """{"entries":[{"name":"other","type":"file"}]}""" }
        val active = mutableStateOf<DshCarrier>(first, referentialEqualityPolicy())
        val pending = AtomicInteger(-1)
        val registry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(
                requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?,
            ) {
                val intent = input as Intent
                assertEquals(Intent.ACTION_CREATE_DOCUMENT, intent.action)
                assertEquals("file.txt", intent.getStringExtra(Intent.EXTRA_TITLE))
                pending.set(requestCode)
            }
        }
        val owner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry: ActivityResultRegistry = registry
        }
        compose.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                DshTheme(darkTheme = false) { WorkspaceBrowser(active.value, "s", strings) {} }
            }
        }
        awaitNode(hasTestTag("file-file.txt"))
        compose.waitUntil(5_000) { "workspaceFiles/stat" in first.calls }
        compose.onNodeWithTag("file-file.txt").performClick()
        awaitNode(hasText("notes"))
        compose.onNodeWithTag("workspace-save").performClick()
        compose.waitUntil(5_000) { pending.get() != -1 }
        compose.runOnIdle { active.value = second }
        awaitNode(hasTestTag("file-other"))
        compose.waitUntil(5_000) { "workspaceFiles/stat" in second.calls }
        compose.runOnIdle {
            registry.dispatchResult(pending.get(), Activity.RESULT_OK, Intent().setData(Uri.parse("content://test/old")))
        }
        compose.waitForIdle()
        assertEquals(listOf("workspaceFiles/list", "workspaceFiles/stat", "workspaceFiles/read"), first.calls.toList())
        assertEquals(listOf("workspaceFiles/list", "workspaceFiles/stat"), second.calls.toList())
        compose.onNodeWithTag("file-other").assertExists()
    }
}

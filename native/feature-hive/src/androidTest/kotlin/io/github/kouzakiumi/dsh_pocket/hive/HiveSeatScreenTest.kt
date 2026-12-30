package io.github.kouzakiumi.dsh_pocket.hive

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.junit4.StateRestorationTester
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10nLocale
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.sessionModelDormant
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.roomAbout
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.agentControlModeCodexPhone
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentFeedLink
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentPush
import kotlin.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** Drive the real route from feed frames, including a room seat that has no live session yet. */
class HiveSeatScreenTest {
    @get:Rule val rule = createComposeRule()
    private val strings = L10n.of(L10nLocale.En)
    private val host = Host()
    private val opened = mutableListOf<String>()
    private val fresh = mutableListOf<String>()

    private class Host : HiveTransport {
        val calls = mutableListOf<Pair<String, JsonObject>>()
        lateinit var finishWork: () -> Unit
        var boardScenario = false
        var idleNode = "phone"
        var noRoomMode = false
        var model = "first"
        var effort = "low"
        override val pushes = emptyFlow<AgentPush>()
        override suspend fun stopDsh(sessionId: String) = error("wrong session")
        override suspend fun close() = Unit

        override suspend fun link(node: String, onFrame: (JsonElement) -> Unit): AgentFeedLink =
            AgentFeedLink("node", { raw ->
                val frame = raw.jsonArray
                if (frame.first().jsonPrimitive.content == "open") {
                    val channel = frame[1]
                    if (frame[2].jsonPrimitive.content == "node/hive") {
                        finishWork = {
                            onFrame(Json.parseToJsonElement("""["data",$channel,[
                                [2,{"here":{"id":"phone","name":"Device","sessions":[
                                    {"key":"codex/one","agent":"codex","room":"r","seat":"s","busy":false}
                                ]}}]
                            ]]"""))
                        }
                    }
                    val entries = when (frame[2].jsonPrimitive.content) {
                        "node/hive" -> """
                            [1,{"room":"r","here":{"id":"phone","name":"Device",
                            "agents":[{"id":"codex","label":"Codex"},{"id":"dsh","label":"DSH"}],
                            "files":{"maxFiles":2,"maxFileBytes":1024,"maxMessageBytes":1024},
                            "sessions":[{"key":"codex/one","agent":"codex","room":"r","seat":"s",
                            "busy":true,"label":"Member","mode":"auto","asks":[
                            {"id":"a","kind":"permission","title":"Check","options":[
                                {"id":"yes","kind":"allow-once","label":"Allow"},
                                {"id":"no","kind":"reject","label":"Deny"}]},
                            {"id":"b","kind":"permission","title":"Read","options":[
                                {"id":"ok","kind":"allow-once","label":"Allow"}]},
                            {"id":"q","kind":"question","title":"Which?","free":true}]}]}}]
                        """
                        "node/t/r" -> """
                            [1,{"id":"o","at":[1],"by":"you","say":"Inspect","open":{"title":"Work"}}],
                            [2,{"id":"s","at":[2],"seat":{"id":"s","agent":"codex","node":"phone","name":"Member","mode":"auto"}}],
                            [3,{"id":"d","at":[3],"seat":{"id":"d","agent":"dsh","node":"$idleNode","name":"Idle","mode":"default"}}],
                            [4,{"id":"add","at":[4],"add":{"id":"task","title":"Read"}}],
                            [5,{"id":"question","at":[5],"on":"add","change":{"state":"need","who":"s","question":"Why?"}}],
                            [6,{"id":"note","at":[6],"by":"s","say":"Note","files":[
                                {"id":"f","name":"note.txt","host":"phone","size":2,"mediaType":"text/plain"}]}]
                        """
                        else -> ""
                    }
                    val extra = if (boardScenario && frame[2].jsonPrimitive.content == "node/t/r") """
                        ,[7,{"id":"next","at":[7],"add":{"id":"free","title":"Plan","details":"Compare approaches","steps":["Check","Write"]}}],
                        [8,{"id":"other","at":[8],"add":{"id":"run","title":"Inspect"}}],
                        [9,{"id":"running","at":[9],"on":"other","change":{"state":"doing","who":"s"}}]
                    """ else ""
                    onFrame(Json.parseToJsonElement("""["data",$channel,[$entries$extra]]"""))
                }
            }, {})

        override suspend fun request(op: String, args: JsonObject, timeout: Duration): JsonElement {
            calls.add(op to args)
            if (noRoomMode && op == "room-seat-mode") {
                throw io.github.kouzakiumi.dsh_pocket.core.protocol.DshRemoteException(
                    "agent-backends/unknown-op", "older host")
            }
            return when (op) {
                "capabilities" -> Json.parseToJsonElement("""
                    {"models":{"current":"$model","options":[{"id":"first"},{"id":"next"}]},
                     "effort":{"current":"$effort","levels":[{"id":"low"},{"id":"high"}]}}
                """)
                "model" -> {
                    model = args.getValue("model").jsonPrimitive.content
                    Json.parseToJsonElement("""{"kind":"switched"}""")
                }
                "effort" -> {
                    effort = args.getValue("effort").jsonPrimitive.content
                    buildJsonObject {}
                }
                "list" -> Json.parseToJsonElement("""
                    {"live":[{"key":"codex/one","backendId":"codex","instanceId":"instance","activeTurn":{"turnToken":7}}]}
                """)
                "cancel" -> Json.parseToJsonElement("""{"outcome":"confirmed"}""")
                "room-open" -> Json.parseToJsonElement("""{"room":"new-room"}""")
                "room-file" -> Json.parseToJsonElement("""{"name":"note.txt","size":2,"mediaType":"text/plain","data":"SGk="}""")
                "room-assign", "mode", "room-say", "room-seat-mode", "room-stop", "room-add", "room-answer", "ask-answer" -> buildJsonObject {}
                else -> error(op)
            }
        }
    }

    private fun show(enter: Boolean = true, initialRoom: String? = null) {
        val client = HiveWatchClient(host, CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate))
        rule.setContent {
            DshTheme(darkTheme = false) {
                CompositionLocalProvider(LocalHiveWorkspacePicker provides { _, select, _ ->
                    LaunchedEffect(Unit) { select("/work") }
                }) {
                    HiveConnected(client, strings, {}, onOpenMemberChat = { opened.add(it.key) }, initialRoom = initialRoom,
                        onNewMemberChat = { fresh.add(it) })
                }
            }
        }
        rule.waitForIdle()
        if (enter) enterRoom()
    }

    private fun enterRoom() {
        // Bring the horizontal room shelf into the vertical viewport before touching its card.
        node(HiveRoomTags.RoomList).performScrollTo().assertIsDisplayed()
        node(HiveRoomTags.roomItem("r")).assertIsDisplayed().performClick()
        node(HiveRoomTags.Timeline).assertExists()
        if (rule.onAllNodesWithTag("hive-dock-folded").fetchSemanticsNodes().isNotEmpty()) {
            node("hive-dock-folded").performClick()
        }
    }

    private fun node(tag: String) = rule.onNodeWithTag(tag)
    private fun click(tag: String) { node(tag).performScrollTo().performClick() }
    // The IME resizes this sheet while the seat and starter chips move. Activate
    // the displayed chip itself and verify each transition before using its dependent row.
    private fun toggleSetup(tag: String, selected: Boolean) {
        val chip = node(tag).performScrollTo().assertIsDisplayed().assertIsEnabled()
        if (selected) chip.assertIsNotSelected() else chip.assertIsSelected()
        chip.performSemanticsAction(SemanticsActions.OnClick)
        if (selected) chip.assertIsSelected() else chip.assertIsNotSelected()
    }
    private fun sheet(tag: String): SemanticsNodeInteraction {
        node("hive-member-sheet").performScrollToNode(hasTestTag(tag))
        return node(tag)
    }

    @Test
    fun dormantMemberOnMapCanOpenANewConversationWithoutOpeningAnotherMembersSession() {
        show(enter = false)
        node(HiveCanvasTags.cell("0/dsh")).performScrollTo().assertIsDisplayed().performClick()
        node("hive-map-chat").assertDoesNotExist()
        node("hive-map-new-chat").performScrollTo().performClick()
        rule.runOnIdle {
            assertEquals(listOf("dsh"), fresh)
            assertTrue(opened.isEmpty())
            assertTrue(host.calls.isEmpty())
        }
    }

    @Test
    fun crossDeviceSwitchHonoursLegacyOptOutThenSavesToTheSamePreference() {
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val name = "hive-test-" + java.util.UUID.randomUUID()
        val prefs = io.github.kouzakiumi.dsh_pocket.core.platform.storage.FlutterSharedPrefsStore(context, name)
        val restore = StateRestorationTester(rule)
        try {
            assertTrue(prefs.putBoolean("hive_across", false))
            restore.setContent {
                DshTheme(darkTheme = false) {
                    val mesh = rememberHiveAcross(prefs)
                    if (mesh.loaded && !mesh.saving) HiveAcrossRow(mesh, strings)
                }
            }
            fun ready() {
                rule.waitUntil(5_000) { rule.onAllNodesWithTag("hive-across").fetchSemanticsNodes().size == 1 }
            }
            ready()
            node("hive-across").assertIsOff().performClick()
            rule.waitUntil(5_000) { prefs.boolean("hive_across") == true }
            ready()
            restore.emulateSavedInstanceStateRestore()
            ready()
            node("hive-across").assertIsOn().performClick()
            rule.waitUntil(5_000) { prefs.boolean("hive_across") == false }
            ready()
            node("hive-across").assertIsOff()
        } finally {
            context.deleteSharedPreferences(name)
        }
    }

    @Test
    fun backClosesRoomDetailsFirstAndMemberShortcutKeepsTheRecipient() {
        show()
        node("hive-side-show").performClick()
        node("hive-side").assertExists()
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
            .sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
        rule.waitUntil(5_000) { rule.onAllNodesWithTag("hive-side").fetchSemanticsNodes().isEmpty() }
        node(HiveRoomTags.Timeline).assertExists()
        node("hive-members-key").performClick()
        node("hive-side-to-d").performScrollTo().performClick()
        node("hive-recipient-clear").assertTextContains("Idle", substring = true)
        node("hive-members-key").performTouchInput { longClick() }
        node("hive-to-all").performClick()
        node("hive-recipient-clear").assertDoesNotExist()
        node("hive-side-show").performClick()
        node("hive-side-list").performScrollToNode(hasTestTag("hive-side-seat-s"))
        node("hive-side-seat-s").performClick()
        node("hive-side").assertDoesNotExist()
        rule.runOnIdle { assertEquals(listOf("codex/one"), opened) }
    }

    @Test
    fun backUnwindsDetailsThenBoardAndLiveCardBeforeLeavingTheRoom() {
        show()
        fun back() {
            androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
                .sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
            rule.waitForIdle()
        }
        node(HiveRoomTags.TabBoard).performClick()
        node(HiveRoomTags.Board).assertExists()
        node("hive-side-show").performClick()
        node("hive-side").assertIsDisplayed()
        back()
        node("hive-side").assertDoesNotExist()
        node(HiveRoomTags.Board).assertExists()
        back()
        node(HiveRoomTags.Board).assertDoesNotExist()
        node("hive-live-toggle").performClick()
        node(HiveRoomTags.MemberStrip).assertExists()
        node(HiveRoomTags.Back).performClick()
        node(HiveRoomTags.MemberStrip).assertDoesNotExist()
        node(HiveRoomTags.Timeline).assertExists()
        back()
        node(HiveRoomTags.RoomList).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun restoresTheRoomAfterMemberChatWithoutPersistingMessageDrafts() {
        val restore = StateRestorationTester(rule)
        restore.setContent {
            val client = androidx.compose.runtime.remember {
                HiveWatchClient(host, CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate))
            }
            DshTheme(darkTheme = false) { HiveConnected(client, strings, {}) }
        }
        rule.waitForIdle()
        enterRoom()
        node(HiveRoomTags.ComposerInput).performTextInput("draft")
        restore.emulateSavedInstanceStateRestore()
        rule.waitForIdle()
        node(HiveRoomTags.Timeline).assertExists()
        node(HiveRoomTags.ComposerSend).assertIsNotEnabled()
    }

    @Test
    fun roomAttachmentPickerAndPreviewAreScopedToCurrentRoom() {
        show()
        node("hive-attach").performClick()
        node("hive-pictures").assertExists()
        node("hive-files").assertExists()
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
            .sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
        rule.waitUntil(5_000) { rule.onAllNodesWithTag("hive-files").fetchSemanticsNodes().isEmpty() }
        node("hive-attach").assertExists()
        node(HiveRoomTags.Timeline).performScrollToNode(hasTestTag("hive-document-note.txt"))
        node("hive-document-note.txt").performClick()
        rule.waitUntil(5_000) { rule.onAllNodesWithText("Hi").fetchSemanticsNodes().isNotEmpty() }
        node("hive-file-close").performScrollTo().performClick()
        node(HiveRoomTags.Timeline).assertExists()
        rule.runOnIdle {
            assertEquals("room-file", host.calls.single().first)
            assertEquals(Json.parseToJsonElement("""{"room":"r","file":"f"}"""), host.calls.single().second)
        }
    }

    @Test
    fun homeOpensMessagesAndKeepsPerRoomDraftOnReturn() {
        show(enter = false)
        node("hive-home").assertExists()
        node(HiveRoomTags.Composer).assertDoesNotExist()
        enterRoom()
        node(HiveRoomTags.Timeline).assertExists()
        node(HiveRoomTags.ComposerInput).performTextInput("Draft")
        node(HiveRoomTags.Back).performClick()
        node("hive-home").assertExists()
        enterRoom()
        node(HiveRoomTags.ComposerInput).assertTextContains("Draft")
        node(HiveRoomTags.ComposerSend).performClick()
        rule.runOnIdle {
            assertEquals("room-say", host.calls.single().first)
            assertEquals(JsonPrimitive("r"), host.calls.single().second["room"])
        }
    }

    @Test
    fun missingDeepLinkCannotAddressAnotherAnnouncedRoom() {
        show(enter = false, initialRoom = "late")
        node(HiveRoomTags.Loading).assertExists()
        node(HiveRoomTags.ComposerInput).assertDoesNotExist()
        node(HiveRoomTags.ComposerSend).assertDoesNotExist()
        node(HiveRoomTags.manage("s")).assertDoesNotExist()
        rule.runOnIdle { assertTrue(host.calls.isEmpty()) }
    }

    @Test
    fun orderedRoomSetupSendsConfirmedModesAndOnlyTheChosenStarters() {
        show(enter = false)
        node("hive-create-room").performClick()
        node("hive-work-text").performTextInput("review")
        node("hive-work-title").assertDoesNotExist()
        node("hive-pick-dsh").assertIsSelected()
        toggleSetup("hive-pick-codex", false)
        node("hive-first-codex").assertDoesNotExist()
        toggleSetup("hive-pick-codex", true)
        toggleSetup("hive-first-codex", true)
        toggleSetup("hive-first-dsh", false)
        toggleSetup("hive-work-each", true)
        node("hive-first-dsh").assertDoesNotExist()
        toggleSetup("hive-work-split", true)
        click("hive-pick-mode-codex")
        click("hive-mode-full-access")
        node("hive-risk-cancel").performClick()
        node("hive-pick-mode-codex").assertTextContains("Auto", substring = true)
        click("hive-pick-mode-codex")
        click("hive-mode-full-access")
        node("hive-risk-confirm").performClick()
        click("hive-work-cwd")
        node("hive-work-cwd").assertTextContains("work")
        // The keyboard can still be moving the sheet. Wait for the asynchronous submit to dismiss it.
        node("hive-work-submit").performScrollTo().assertIsEnabled()
            .performSemanticsAction(SemanticsActions.OnClick)
        rule.waitUntil(5_000) {
            rule.onAllNodesWithTag("hive-work-submit").fetchSemanticsNodes().isEmpty()
        }
        rule.runOnIdle {
            val sent = host.calls.single { it.first == "room-open" }
            assertEquals(Json.parseToJsonElement("""
                {"text":"review","cwd":"/work","agents":["dsh","codex"],
                "first":["codex"],"modes":{"codex":"full-access","dsh":"default"}}
            """), sent.second)
        }
    }

    @Test
    fun eachModeCanStartWithOneMemberAndNoSplitStarter() {
        show(enter = false)
        node("hive-create-room").performClick()
        node("hive-work-text").performTextInput("independent")
        toggleSetup("hive-work-each", true)
        toggleSetup("hive-pick-dsh", false)
        node("hive-work-each").assertIsSelected()
        node("hive-first-codex").assertDoesNotExist()
        click("hive-work-submit")
        rule.waitUntil(5_000) { rule.onAllNodesWithTag("hive-work-submit").fetchSemanticsNodes().isEmpty() }
        rule.runOnIdle {
            val sent = host.calls.single { it.first == "room-open" }
            assertEquals(Json.parseToJsonElement("""
                {"text":"independent","agents":["codex"],"each":true,"modes":{"codex":"auto"}}
            """), sent.second)
        }
    }

    @Test
    fun liveMemberReadsBackModelAndEffortBeforeChangingRoomPermission() {
        show()
        node("hive-live-toggle").performClick()
        click(HiveRoomTags.manage("s"))
        sheet("hive-model-next").performClick()
        sheet("hive-model-next").assertIsSelected()
        sheet("hive-effort-high").performClick()
        sheet("hive-effort-high").assertIsSelected()
        sheet("hive-member-mode").performClick()
        click("hive-mode-full-access")
        rule.runOnIdle { assertFalse(host.calls.any { it.first == "room-seat-mode" }) }
        node("hive-risk-confirm").performClick()
        rule.runOnIdle {
            val writes = host.calls.filterNot { it.first == "capabilities" }
            assertEquals(listOf("model", "effort", "room-seat-mode"), writes.map { it.first })
            assertEquals(JsonPrimitive("codex/one"), writes[0].second["key"])
            assertEquals(JsonPrimitive("codex/one"), writes[1].second["key"])
            assertEquals(Json.parseToJsonElement("""{"room":"r","seat":"s","mode":"full-access"}"""), writes[2].second)
        }
    }

    @Test
    fun memberShortcutsOpenOnlyTheRequestedPanelAndReturnToTheMemberList() {
        show()
        node("hive-members-key").performClick()
        click("hive-side-mode-s")
        node("hive-mode-auto").assertIsSelected().assertTextContains(strings.agentControlModeCodexPhone)
        node("hive-member-refresh").assertDoesNotExist()
        click("hive-mode-auto")
        rule.runOnIdle { assertTrue(host.calls.isEmpty()) }
        click("hive-side-model-s")
        node("hive-member-mode").assertDoesNotExist()
        sheet("hive-model-next").performClick()
        sheet("hive-model-next").assertIsSelected()
        rule.runOnIdle {
            assertEquals(listOf("model"), host.calls.map { it.first }.filterNot { it == "capabilities" })
        }
    }

    @Test
    fun memberPermissionFailureStaysInTheModeSheetForExplicitRetry() {
        host.noRoomMode = true
        show()
        node("hive-members-key").performClick()
        click("hive-side-mode-s")
        click("hive-mode-read-only")
        node("hive-seat-mode-error").assertExists()
        rule.runOnIdle {
            assertEquals("room-seat-mode", host.calls.single().first)
            host.noRoomMode = false
        }
        click("hive-mode-read-only")
        node("hive-seat-mode-sheet").assertDoesNotExist()
        node("hive-members-panel").assertExists()
        rule.runOnIdle {
            assertEquals(listOf("room-seat-mode", "room-seat-mode"), host.calls.map { it.first })
            assertTrue(host.calls.all { it.second["mode"] == JsonPrimitive("read-only") })
        }
    }

    @Test
    fun offlineMemberCanReceiveADirectedRoomNoteButCannotOpenALocalSession() {
        host.idleNode = "desk"
        show()
        node("hive-members-key").performClick()
        node("hive-side-seat-d").performScrollTo().assertIsNotEnabled()
        node("hive-side-mode-d").assertDoesNotExist()
        click("hive-side-to-d")
        node("hive-recipient-clear").assertTextContains("Idle", substring = true)
        node(HiveRoomTags.ComposerInput).performTextInput("when back")
        node(HiveRoomTags.ComposerSend).assertIsEnabled().performClick()
        node("hive-recipient-clear").assertTextContains("Idle", substring = true)
        rule.runOnIdle {
            val (op, args) = host.calls.single()
            assertEquals("room-say", op)
            assertEquals(JsonPrimitive("d"), args["to"])
            assertEquals(JsonPrimitive("when back"), args["text"])
            assertTrue(fresh.isEmpty())
            assertTrue(opened.isEmpty())
        }
    }

    @Test
    fun tappingAnIdleMemberOpensTheRightBackendAndLeavesTheRoomIntact() {
        show()
        node("hive-members-key").performClick()
        click("hive-side-seat-d")
        node("hive-member-sheet").assertDoesNotExist()
        node("hive-members-panel").assertDoesNotExist()
        node(HiveRoomTags.Timeline).assertExists()
        rule.runOnIdle {
            assertEquals(listOf("dsh"), fresh)
            assertTrue(opened.isEmpty())
            assertTrue(host.calls.isEmpty())
        }
    }

    @Test
    fun dormantSeatCanReceiveDirectedWorkWithoutOpeningOrBorrowingAnotherSession() {
        show()
        node("hive-members-key").performClick()
        node("hive-side-seat-d").performScrollTo().performSemanticsAction(SemanticsActions.OnLongClick)
        rule.onNodeWithText(strings.sessionModelDormant).assertExists()
        node("hive-member-chat").assertDoesNotExist()
        sheet("hive-member-mode").performClick()
        node("hive-mode-danger-full-access").assertDoesNotExist()
        click("hive-mode-default")
        sheet("hive-member-say").performClick()
        node("hive-recipient-clear").assertTextContains("Idle", substring = true)
        node(HiveRoomTags.ComposerInput).performTextInput("for one")
        node(HiveRoomTags.ComposerSend).performClick()
        node("hive-recipient-clear").assertTextContains("Idle", substring = true).performClick()
        node("hive-recipient-clear").assertDoesNotExist()
        node("hive-members-key").performClick()
        node("hive-side-seat-d").performScrollTo().performSemanticsAction(SemanticsActions.OnLongClick)
        sheet("hive-member-task").performClick()
        node("hive-seat-d").assertIsSelected()
        node("hive-work-text").performTextInput("own task")
        click("hive-work-submit")
        rule.runOnIdle {
            assertEquals(listOf("room-say", "room-add"), host.calls.map { it.first })
            assertTrue(host.calls.all { it.second["to"] == JsonPrimitive("d") })
            assertTrue(opened.isEmpty())
            assertTrue(fresh.isEmpty())
        }
    }

    @Test
    fun stopAndPrivateChatUseOnlyTheDirectSeatAndKeepRoomStopSeparate() {
        show()
        node("hive-live-toggle").performClick()
        click(HiveRoomTags.manage("s"))
        sheet("hive-member-chat").performClick()
        click(HiveRoomTags.stopMember("codex/one"))
        node("hive-stop-confirm").performClick()
        node(HiveRoomTags.StopRoom).performClick()
        node("hive-stop-confirm").performClick()
        rule.runOnIdle {
            assertEquals(listOf("codex/one"), opened)
            assertEquals(listOf("list", "cancel", "room-stop"), host.calls.map { it.first }.filterNot { it == "capabilities" })
            assertEquals(Json.parseToJsonElement("""{"key":"codex/one","target":{"instanceId":"instance","turnToken":7}}"""),
                host.calls.single { it.first == "cancel" }.second)
            assertEquals(Json.parseToJsonElement("""{"room":"r"}"""), host.calls.last().second)
        }
    }

    @Test
    fun completedWorkRetiresThePendingRoomStopWithoutPausingTheNextTurn() {
        show()
        node(HiveRoomTags.StopRoom).performClick()
        node("hive-stop-confirm").assertIsDisplayed()
        rule.runOnIdle { host.finishWork() }
        node("hive-stop-confirm").assertDoesNotExist()
        node(HiveRoomTags.StopRoom).assertDoesNotExist()
        node(HiveRoomTags.Timeline).assertExists()
        rule.runOnIdle { assertTrue(host.calls.none { it.first == "room-stop" }) }
    }

    @Test
    fun boardExpandsOneTaskAssignsOnlyIdleMembersAndKeepsInlineMessagesSeparateFromRoomDraft() {
        host.boardScenario = true
        show()
        node(HiveRoomTags.TabBoard).performClick()
        fun board(tag: String) {
            node(HiveRoomTags.Board).performScrollToNode(hasTestTag(tag))
            click(tag)
        }
        board(HiveRoomTags.task("free"))
        rule.onNodeWithText("Compare approaches").assertExists()
        node("hive-assign-free-s").assertDoesNotExist()
        click("hive-assign-free-d")
        board(HiveRoomTags.task("run"))
        node("hive-task-detail-free").assertDoesNotExist()
        node("hive-task-note-run").performScrollTo().performTextInput("details")
        click("hive-task-note-run-send")
        board("hive-board-add")
        node("hive-board-new").performTextInput(" follow up ")
        click("hive-board-new-send")
        rule.runOnIdle {
            assertEquals(listOf("room-assign", "room-say", "room-add"), host.calls.map { it.first })
            assertEquals(Json.parseToJsonElement("""{"room":"r","task":"free","to":"d"}"""),
                host.calls.first().second)
            assertEquals(JsonPrimitive("s"), host.calls[1].second["to"])
            assertEquals(JsonPrimitive(strings.roomAbout("Inspect", "details")), host.calls[1].second["text"])
            assertEquals(Json.parseToJsonElement("""{"room":"r","title":"follow up"}"""), host.calls.last().second)
        }
    }

    @Test
    fun openTaskQuestionAcceptsFreeTextOnlyOnceAtTheDisplayedRevision() {
        show()
        node("hive-room-question").assertExists()
        node(HiveRoomTags.TabBoard).performClick()
        node("hive-room-question").assertDoesNotExist()
        node("hive-task-answer-task").performScrollTo().performTextInput("because")
        click("hive-task-send-task")
        node("hive-task-send-task").assertIsNotEnabled()
        rule.runOnIdle {
            assertEquals("room-answer", host.calls.single().first)
            assertEquals(Json.parseToJsonElement("""{"room":"r","task":"task","text":"because"}"""),
                host.calls.single().second)
        }
    }

    @Test
    fun unsupportedRoomModeOnlyAppliesToTheDirectAskingSessionAndThePendingOneTimeOption() {
        host.noRoomMode = true
        show(enter = false)
        click("hive-allow-room-a")
        node("hive-risk-confirm").performClick()
        rule.runOnIdle {
            assertEquals(listOf("room-seat-mode", "mode", "ask-answer"), host.calls.map { it.first })
            assertEquals(Json.parseToJsonElement("""{"key":"codex/one","mode":"full-access"}"""),
                host.calls[1].second)
            assertEquals(Json.parseToJsonElement("""{"key":"codex/one","ask":"a","option":"yes"}"""),
                host.calls.last().second)
        }
    }

    @Test
    fun asksCanOpenTheMemberAndRejectWithReasonWithoutChangingTheRoomMode() {
        show(enter = false)
        click("hive-ask-open-a")
        rule.runOnIdle { assertEquals(listOf("codex/one"), opened) }
        click("hive-allow-room-a")
        node("hive-risk-cancel").performClick()
        click("hive-reject-reason-a")
        node(HiveRoomTags.askFreeText("a")).performScrollTo().performTextInput("  why  ")
        click(HiveRoomTags.askSubmit("a"))
        rule.runOnIdle {
            val answer = host.calls.single()
            assertEquals("ask-answer", answer.first)
            assertEquals(Json.parseToJsonElement("""
                {"key":"codex/one","ask":"a","option":"no","text":"why"}
            """), answer.second)
        }
    }

    @Test
    fun approveOnceSkipsQuestionsAndDisablesAnsweredOptionsUntilTheFeedCatchesUp() {
        show(enter = false)
        click("hive-approve-once")
        node(HiveRoomTags.askOption("a", "yes")).assertIsNotEnabled()
        node(HiveRoomTags.askOption("b", "ok")).assertIsNotEnabled()
        node(HiveRoomTags.askFreeText("q")).assertDoesNotExist()
        click("hive-asks-more")
        node(HiveRoomTags.askFreeText("q")).performScrollTo().performTextInput("custom")
        click(HiveRoomTags.askSubmit("q"))
        node(HiveRoomTags.askSubmit("q")).assertIsNotEnabled()
        rule.runOnIdle {
            val answers = host.calls.filter { it.first == "ask-answer" }.map { it.second }
            assertEquals(listOf("a", "b", "q"), answers.map { it.getValue("ask").jsonPrimitive.content })
            assertEquals(JsonPrimitive("custom"), answers.last()["text"])
            assertTrue(answers.all { it["key"] == JsonPrimitive("codex/one") })
        }
    }
}

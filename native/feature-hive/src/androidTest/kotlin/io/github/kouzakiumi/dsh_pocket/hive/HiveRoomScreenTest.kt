package io.github.kouzakiumi.dsh_pocket.hive

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.chat.ChatScreenTags
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10nLocale
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonClose
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.agentCustomCopyCommand
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.hiveAllDone
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.hiveViewOf
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class HiveRoomScreenTest {

    @get:Rule
    val rule = createComposeRule()

    private val en = L10n.of(L10nLocale.En)

    private fun buildHost(): HiveHostView {
        val log = HiveRoomLog().apply {
            know(HiveRoomRecord.fromJson(Json.parseToJsonElement("""{"id":"r1","at":[1],"time":100,"by":"you","open":{"title":"Release room"},"say":"Kick off"}"""))!!)
            know(HiveRoomRecord.fromJson(Json.parseToJsonElement("""{"id":"r2","at":[2],"time":110,"by":"host","seat":{"id":"s1","agent":"dsh","node":"host-a","label":"DSH","name":"Lemon"}}"""))!!)
            know(HiveRoomRecord.fromJson(Json.parseToJsonElement("""{"id":"r3","at":[3],"time":120,"by":"s1","add":{"id":"t1","title":"Ship build","steps":["build","verify"]}}"""))!!)
            know(HiveRoomRecord.fromJson(Json.parseToJsonElement("""{"id":"r4","at":[4],"time":130,"by":"s1","on":"r3","change":{"state":"need","who":"s1","step":1,"question":"Approve tag?","options":["Ship","Hold"]}}"""))!!)
        }
        val here = Json.parseToJsonElement(
            """
            {
              "id": "host-a",
              "name": "Phone",
              "sessions": [
                {
                  "key": "dsh/1",
                  "agent": "dsh",
                  "label": "Lemon",
                  "busy": true,
                  "waiting": true,
                  "room": "room-1",
                  "seat": "s1",
                  "asks": [
                    {
                      "id": "ask-1",
                      "kind": "question",
                      "title": "Confirm",
                      "text": "Proceed?",
                      "free": true,
                      "options": [{"id": "yes", "label": "Yes", "kind": "choice"}]
                    }
                  ]
                }
              ]
            }
            """.trimIndent(),
        ).jsonObject
        return HiveHostView.fromJson(here = here, rooms = mapOf("room-1" to log))
    }

    @Test
    fun heldKeySlidesToMemberWithoutOpeningSideAndOutsideReleaseDoesNotRetarget() {
        val picked = mutableListOf<String?>()
        var state by mutableStateOf(HiveRoomScreenState(
            host = buildHost(), selectedRoomId = "room-1", activeTab = HiveRoomTab.Timeline,
        ))
        rule.setContent {
            DshTheme(darkTheme = false) {
                HiveRoomScreen(state, en, HiveRoomCallbacks(
                    onSelectRecipient = { _, id -> picked.add(id); state = state.copy(recipient = id) },
                    onClearRecipient = { picked.add(null); state = state.copy(recipient = null) },
                ))
            }
        }
        val key = rule.onNodeWithTag("hive-members-key")
        key.performTouchInput {
            down(center)
            advanceEventTime(250)
            moveTo(center + Offset(0f, 78f * density))
            up()
        }
        rule.onNodeWithTag("hive-side").assertDoesNotExist()
        rule.onNodeWithTag("hive-dial").assertDoesNotExist()
        rule.runOnIdle { assertEquals(listOf("s1"), picked) }
        key.performTouchInput {
            down(center)
            advanceEventTime(250)
            moveTo(center + Offset(-240f, 280f) * density)
            up()
        }
        rule.onNodeWithTag("hive-side").assertDoesNotExist()
        rule.onNodeWithTag("hive-dial").assertDoesNotExist()
        rule.runOnIdle { assertEquals(listOf("s1"), picked) }
        key.performTouchInput { longClick() }
        rule.onNodeWithTag("hive-to-all").performClick()
        rule.runOnIdle { assertEquals(listOf("s1", null), picked) }
        rule.onNodeWithTag(HiveRoomTags.Timeline).performTouchInput { swipeLeft() }
        rule.onNodeWithTag("hive-side").assertIsDisplayed().performTouchInput { swipeRight() }
        rule.onNodeWithTag("hive-side").assertDoesNotExist()
    }

    @Test
    fun narrowRoomKeepsMessageWidthAndDraftAcrossRepeatedSwipes() {
        val host = buildHost()
        val log = HiveRoomLog().apply {
            host.rooms.getValue("room-1").all.take(2).forEach { know(it) }
            know(checkNotNull(HiveRoomRecord.fromJson(Json.parseToJsonElement(
                """{"id":"answer","at":[3],"time":130,"by":"s1","say":"This member response spans multiple lines on a narrow screen. Ensure line breaks do not shift."}"""
            ))))
        }
        val state = HiveRoomScreenState(host = host.copy(rooms = mapOf("room-1" to log), sessions = emptyList()),
            selectedRoomId = "room-1", recipient = "s1", messageDraft = "Still here")
        val binding = HiveFiles(HiveAttachmentLimits(2, 1024, 2048), emptyList(), { true }, {}, { error("Unexpected download") })
        rule.setContent {
            DshTheme(darkTheme = false) {
                CompositionLocalProvider(LocalHiveFiles provides binding) {
                    HiveRoomScreen(state, en, HiveRoomCallbacks(onSendMessage = { _, _ -> }), Modifier.width(320.dp))
                }
            }
        }
        val recipient = rule.onNodeWithTag("hive-recipient-clear").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val input = rule.onNodeWithTag(HiveRoomTags.ComposerInput).fetchSemanticsNode().boundsInRoot
        assertTrue(recipient.bottom <= input.top + 1f)
        rule.onNodeWithTag("hive-attach").assertIsDisplayed()
        rule.onNodeWithTag(HiveRoomTags.ComposerSend).assertIsDisplayed()
        fun messageSize() = rule.onNodeWithTag(HiveRoomTags.record("answer"), useUnmergedTree = true)
            .fetchSemanticsNode().size
        val size = messageSize()
        repeat(3) {
            rule.onNodeWithTag(HiveRoomTags.Timeline).performTouchInput { swipeLeft() }
            rule.onNodeWithTag("hive-side").assertIsDisplayed()
            assertEquals(size, messageSize())
            rule.onNodeWithTag("hive-side").performTouchInput { swipeRight() }
            rule.onNodeWithTag("hive-side").assertDoesNotExist()
            assertEquals(size, messageSize())
            rule.onNodeWithTag(HiveRoomTags.ComposerInput).assertTextContains("Still here")
        }
    }

    @Test
    fun olderMessagesStayInPlaceAndNewContentCanBeReachedWithoutLosingTheDraft() {
        val seed = buildHost()
        fun history(count: Int): HiveHostView {
            val log = HiveRoomLog().apply {
                seed.rooms.getValue("room-1").all.take(2).forEach { know(it) }
                repeat(count) { index ->
                    know(checkNotNull(HiveRoomRecord.fromJson(Json.parseToJsonElement(
                        """{"id":"line$index","at":[${index + 3}],"time":${120 + index},"by":"s1","say":"A message from the room, number $index"}"""
                    ))))
                }
            }
            return seed.copy(rooms = mapOf("room-1" to log), sessions = emptyList())
        }
        var state by mutableStateOf(HiveRoomScreenState(host = history(50),
            selectedRoomId = "room-1", messageDraft = "My next reply"))
        rule.setContent {
            DshTheme(darkTheme = true) {
                HiveRoomScreen(state, en, HiveRoomCallbacks(onSendMessage = { _, _ -> }))
            }
        }
        val jump = rule.onNodeWithTag(ChatScreenTags.JumpToBottom)
        rule.onNodeWithTag(HiveRoomTags.record("line49")).assertIsDisplayed()
        jump.assertDoesNotExist()
        rule.onNodeWithTag(HiveRoomTags.Timeline).performTouchInput { swipeDown() }
        jump.assertIsDisplayed()
        rule.runOnIdle { state = state.copy(host = history(52)) }
        rule.onNodeWithTag("chat-unread-count").assertIsDisplayed()
        rule.onNodeWithText("2").assertIsDisplayed()
        jump.performClick()
        rule.onNodeWithTag(HiveRoomTags.record("line51")).assertIsDisplayed()
        jump.assertDoesNotExist()
        rule.onNodeWithTag(HiveRoomTags.ComposerInput).assertTextContains("My next reply")
    }

    @Test
    fun dialOverflowKeepsSelectedMemberAndLeadsToFullRoster() {
        val seats = (1..6).map { HiveRoomSeat("s" + it, "dsh", "host", "DSH", "Seat " + it) }
        val choices = hiveDialChoices(seats, "s6", "All", "More")
        assertEquals(listOf("All", "Seat 1", "Seat 2", "Seat 6", "More"), choices.map { it.label })
        assertEquals(true, choices.last().more)
        val ring = HiveDialRing(choices.size, 2f)
        choices.indices.forEach { assertEquals(it, ring.hit(ring.offset(it))) }
        assertEquals(null, ring.hit(Offset.Zero))
    }

    @Test
    fun madePreviewsUseTheProductExtensionAndNeverRenderBinaryAsSourceCode() {
        fun kind(name: String, body: String) = HiveDownload(name, "application/octet-stream", body.encodeToByteArray())
            .preview(HiveDocument.Made("t1", "v1", HiveRoomMade("out/" + name, body.length.toLong(), true)))
        assertEquals(HivePreview.Markdown, kind("readme.MD", "# Notes"))
        assertEquals(HivePreview.Text, kind("config.toml", "open = true"))
        assertEquals(HivePreview.Binary, kind("data.bin", "a\u0000b"))
        assertEquals(HivePreview.Image, kind("logo.webp", "image"))
    }

    @Test
    fun theTrayOnlyRemovesTheRequestedFileAndAttachmentOnlySendUsesTheExistingDraft() {
        val first = HiveUpload("plan.txt", "text/plain", "one".encodeToByteArray())
        val second = HiveUpload("review.txt", "text/plain", "two".encodeToByteArray())
        var uploads by mutableStateOf(listOf(first, second))
        val sent = mutableListOf<String>()
        val state = HiveRoomScreenState(host = buildHost(), selectedRoomId = "room-1")
        rule.setContent {
            val binding = HiveFiles(null, uploads, { true }, { uploads = it }, { error("Unexpected download") })
            DshTheme(darkTheme = false) {
                CompositionLocalProvider(LocalHiveFiles provides binding) {
                    HiveRoomScreen(state, en, HiveRoomCallbacks(
                        onSendMessage = { _, text -> sent.add(text); uploads = emptyList() },
                    ))
                }
            }
        }
        rule.onNodeWithText("plan.txt").performClick()
        rule.runOnIdle { assertEquals(listOf(first, second), uploads) }
        rule.onNodeWithTag("hive-remove-0").performClick()
        rule.runOnIdle { assertEquals(listOf(second), uploads) }
        rule.onNodeWithTag(HiveRoomTags.ComposerSend).performClick()
        rule.onNodeWithTag("hive-tray").assertDoesNotExist()
        rule.runOnIdle { assertEquals(listOf(""), sent) }
    }

    @Test
    fun fourthTaskProductOpensInTheFullListAndCanRetryOrCopyItsPath() {
        val made = (1..4).map { HiveRoomMade("out/item$it.toml", 6, true) }
        val task = buildHost().rooms.getValue("room-1").view().tasks.getValue("t1").copy(
            state = HiveRoomTaskState.Done, made = made,
        )
        var calls = 0
        val binding = HiveFiles(null, emptyList(), { true }, {}, { product ->
            calls++
            if (calls == 1) error("Offline")
            HiveDownload(product.name, "application/octet-stream", "x=true".encodeToByteArray())
        })
        rule.setContent {
            DshTheme(darkTheme = false) {
                CompositionLocalProvider(LocalHiveFiles provides binding) { HiveMadeChips(task, en, 3) }
            }
        }
        rule.onNodeWithTag("hive-document-item4.toml").assertDoesNotExist()
        rule.onNodeWithTag("hive-made-more-t1").performClick()
        rule.onNodeWithTag("hive-document-item4.toml").performScrollTo().performClick()
        rule.onNodeWithTag("hive-file-retry").performScrollTo().performClick()
        rule.onNodeWithText("x=true").assertIsDisplayed()
        rule.onNodeWithTag("hive-copy-made").performClick()
        rule.onNodeWithTag("hive-file-close").performClick()
        rule.runOnIdle { assertEquals(2, calls) }
    }

    @Test
    fun idlePeerNeedsItsOwnDirectRouteAndCanBeOpenedFromMembersOrTheTimeline() {
        val primary = buildHost()
        val log = primary.rooms.getValue("room-1")
        log.know(HiveRoomRecord.fromJson(Json.parseToJsonElement("""
            {"id":"r5","at":[5],"time":140,"seat":{"id":"s2","agent":"dsh","node":"desktop","name":"Peer"}}
        """))!!)
        log.know(HiveRoomRecord.fromJson(Json.parseToJsonElement("""
            {"id":"r6","at":[6],"time":150,"by":"s2","say":"Review complete"}
        """))!!)
        val desktop = primary.copy(id = "desktop", sessions = emptyList(), agents = listOf(HiveHostAgent("dsh", "DSH")))
        val host = primary.copy(neighbours = listOf(desktop))
        val seat = log.view().seats.getValue("s2")
        var profiles by mutableStateOf(emptyMap<String, String>())
        val opened = mutableListOf<Pair<String, HiveRoomSeat>>()
        val callbacks = HiveRoomCallbacks(
            onOpenMemberChat = { error("Must not borrow a session") },
            onPeerChat = { _, _ -> error("The peer has no live session") },
            onManageMember = { _, _ -> error("A tap is not a member menu request") },
            onNewSeatChat = { room, target -> opened.add(room to target) },
        )
        rule.setContent {
            DshTheme(darkTheme = false) {
                CompositionLocalProvider(LocalHiveProfiles provides profiles) {
                    HiveRoomScreen(HiveRoomScreenState(host = host, selectedRoomId = "room-1"), en, callbacks)
                }
            }
        }
        rule.onNodeWithTag("hive-members-key").performClick()
        rule.onNodeWithTag("hive-side-seat-s2").performScrollTo().assertIsNotEnabled()
        rule.runOnIdle { profiles = mapOf("desktop" to "ssh.saved") }
        rule.onNodeWithTag("hive-side-seat-s2").performScrollTo().performClick()
        rule.onNodeWithTag(HiveRoomTags.Timeline).performScrollToNode(hasTestTag("hive-line-member-r6"))
        rule.onNodeWithTag("hive-line-member-r6").performClick()
        rule.runOnIdle {
            assertEquals(listOf("room-1" to seat, "room-1" to seat), opened)
            for (wrong in listOf(desktop.copy(rooms = emptyMap()), desktop.copy(agents = emptyList()))) {
                assertEquals(null, host.copy(neighbours = listOf(wrong)).memberAction("room-1", seat, profiles, callbacks))
            }
        }
    }

    @Test
    fun remoteMemberOnlyOpensTheDirectProfilesOwnBoundSessionEvenWhenKeysMatch() {
        val primary = buildHost()
        val log = primary.rooms.getValue("room-1")
        log.know(HiveRoomRecord.fromJson(Json.parseToJsonElement("""
            {"id":"r5","at":[5],"time":140,"seat":{"id":"s2","agent":"dsh","node":"desktop","name":"Peer"}}
        """))!!)
        log.know(HiveRoomRecord.fromJson(Json.parseToJsonElement("""
            {"id":"r6","at":[6],"time":150,"by":"s2","say":"Review complete"}
        """))!!)
        val session = primary.sessions.single().copy(seat = "s2", label = "Peer", asks = emptyList(), waiting = false)
        val desktop = primary.copy(id = "desktop", sessions = listOf(session))
        val host = primary.copy(neighbours = listOf(desktop))
        val seat = log.view().seats.getValue("s2")
        var profiles by mutableStateOf(emptyMap<String, String>())
        val opened = mutableListOf<Pair<String, HiveHostSession>>()
        val callbacks = HiveRoomCallbacks(
            onOpenMemberChat = { error("Must not borrow the primary session with the same key") },
            onPeerChat = { node, target -> opened.add(node to target) },
        )
        rule.setContent {
            DshTheme(darkTheme = false) {
                CompositionLocalProvider(LocalHiveProfiles provides profiles) {
                    HiveRoomScreen(HiveRoomScreenState(host = host, selectedRoomId = "room-1"), en, callbacks)
                }
            }
        }
        rule.onNodeWithTag("hive-members-key").performClick()
        rule.onNodeWithTag("hive-side-seat-s2").performScrollTo().assertIsNotEnabled()
        rule.runOnIdle { profiles = mapOf("desktop" to "ssh.saved") }
        rule.onNodeWithTag("hive-side-seat-s2").performScrollTo().performClick()
        rule.onNodeWithTag(HiveRoomTags.Timeline).performScrollToNode(hasTestTag("hive-line-member-r6"))
        rule.onNodeWithTag("hive-line-member-r6").performClick()
        rule.runOnIdle {
            assertEquals(listOf("desktop" to session, "desktop" to session), opened)
            for (wrong in listOf(desktop.copy(rooms = emptyMap()),
                desktop.copy(sessions = listOf(session.copy(room = "another"))),
                desktop.copy(sessions = listOf(session, session)))) {
                assertEquals(null, host.copy(neighbours = listOf(wrong)).memberAction("room-1", seat, profiles, callbacks))
            }
        }
    }

    @Test
    fun indirectQuestionsStayPrivateAndReconnectingRetiresTheOldPermissionDialog() {
        val host = buildHost()
        val room = host.rooms.getValue("room-1")
        room.know(HiveRoomRecord.fromJson(Json.parseToJsonElement("""
            {"id":"r5","at":[5],"time":140,"seat":{"id":"s2","agent":"codex","node":"desk","name":"Dev"}}
        """))!!)
        val peer = HiveHostView.fromJson(Json.parseToJsonElement("""
            {"id":"desk","name":"Desktop","sessions":[{"key":"codex/1","room":"room-1","seat":"s2",
              "waiting":true,"asks":[{"id":"peer","kind":"permission","title":"Private command",
                "text":"details\none\ntwo\nprivate line\nfour\nfive\nsix\nseven\nlast","options":[
                {"id":"once","kind":"allow-once"},{"id":"reject","kind":"reject"}]}]}]}
        """).jsonObject, rooms = mapOf("room-1" to room))
        val peerAsk = peer.sessions.single().asks.single()
        val state = HiveRoomScreenState(host.copy(neighbours = listOf(peer)), selectedRoomId = "room-1")
        val opened = mutableListOf<String>()
        val grants = mutableListOf<HiveAskKey>()
        val answers = mutableListOf<HiveRoomAskAnswer>()
        var owners by mutableStateOf(emptyMap<String, HiveConnection>())
        rule.setContent {
            CompositionLocalProvider(LocalHiveAskOwners provides owners) {
                DshTheme(darkTheme = false) {
                    HiveRoomScreen(state, en, HiveRoomCallbacks(
                        onAnswerAsk = { answers.add(it) },
                        onOpenMemberChat = { error("Peer opened on the local host") },
                        onPeerChat = { node, session -> opened.add("$node/" + session.key) },
                        onAllowInRoom = { node, key, ask -> grants.add(HiveAskKey(node, key, ask)) },
                    ))
                }
            }
        }
        val held = rule.onNodeWithTag("hive-held-codex/1")
        held.assertExists()
        rule.onNodeWithText("Private command").assertDoesNotExist()
        rule.onNodeWithText("details").assertDoesNotExist()
        rule.runOnIdle { owners = mapOf("desk" to HiveConnection("desk")) }
        held.assertDoesNotExist()
        rule.onNodeWithText("Private command").assertExists()
        fun click(tag: String) { rule.onNodeWithTag(tag).performScrollTo().performClick() }
        rule.onNodeWithContentDescription(en.agentCustomCopyCommand).assertDoesNotExist()
        click("step-output-full")
        rule.onNodeWithText("private line").assertIsDisplayed()
        rule.onNode(hasContentDescription(en.commonClose) and hasAnyAncestor(hasTestTag("step-output-reader"))).performClick()
        rule.runOnIdle { assertTrue(answers.isEmpty() && grants.isEmpty()) }
        click("hive-ask-open-peer")
        click("hive-allow-room-peer")
        rule.onNodeWithTag("hive-risk-confirm").assertExists()
        rule.runOnIdle { owners = mapOf("desk" to HiveConnection("desk")) }
        rule.onNodeWithTag("hive-risk-confirm").assertDoesNotExist()
        click("hive-allow-room-peer")
        rule.onNodeWithTag("hive-risk-confirm").performClick()
        click("hive-reject-reason-peer")
        rule.onNodeWithTag(HiveRoomTags.askFreeText("peer")).performScrollTo().performTextInput("  Unsafe  ")
        click(HiveRoomTags.askSubmit("peer"))
        rule.runOnIdle {
            assertEquals(listOf("desk/codex/1"), opened)
            assertEquals(listOf(HiveAskKey("desk", "codex/1", peerAsk)), grants)
            assertEquals(listOf(HiveRoomAskAnswer("desk", "codex/1", "peer", "reject", "Unsafe", true)), answers)
        }
    }

    @Test
    fun roomTimelineResolvesBothEndpointsAcrossDevicesAndKeepsPrivateTalkOutOfTheChronicle() {
        val host = buildHost()
        val room = host.rooms.getValue("room-1")
        room.know(HiveRoomRecord.fromJson(Json.parseToJsonElement("""
            {"id":"r5","at":[5],"time":140,"seat":{"id":"s2","agent":"codex","node":"desk","label":"Codex"}}
        """))!!)
        val peer = HiveHostView.fromJson(Json.parseToJsonElement("""
            {"id":"desk","sessions":[{"key":"codex/remote","room":"room-1","seat":"s2"}]}
        """).jsonObject, talk = listOf(HiveHostTalk(170, "codex/remote", "dsh/1@host-a", "answer", "Yes", "q@host-a")))
        val ask = HiveHostTalk(150, "dsh/1", "codex/remote@desk", "ask", "Review?", "q@host-a")
        val latest = host.copy(neighbours = listOf(peer), talk = listOf(ask, ask, ask.copy(to = "codex/remote@other")))
        val events = room.view().lines(latest, "room-1").filter { it.memberChat }
        assertEquals(listOf("Review?", "Yes"), events.map { it.text })
        assertEquals("s1", events.last().quoteSender)
        assertEquals("Review?", events.last().quote)
        assertEquals(false, room.view().roomHistory().any { it.memberChat || it.privateChat })
        assertEquals(false, room.view().lines(latest.copy(neighbours = listOf(peer, peer)), "room-1").any { it.memberChat })
    }

    @Test
    fun eachModeLabelsEveryTaskViewWithoutMutatingTheHostSnapshot() {
        val split = buildHost().rooms.getValue("room-1").view()
        val each = split.copy(each = true)
        assertEquals(en.hiveViewOf("Lemon"), each.forDisplay(en).tasks.getValue("t1").title)
        assertEquals("Ship build", each.tasks.getValue("t1").title)
        assertEquals("Ship build", split.forDisplay(en).tasks.getValue("t1").title)
    }

    @Test
    fun chronicleGroupsBurstsNewestFirstAndKeepsStepsOutOfTheChat() {
        fun line(id: String, at: Long, kind: String? = null) = HiveLine(id, at, "s1", "Words", event = kind)
        val history = listOf(
            line("hello", 1), line("again", 300_001),
            line("later", 600_002), line("claim", 600_003, "doing"),
            line("step", 600_005, "step"), line("done", 600_010, "done"),
            line("private", 600_011).copy(privateChat = true),
            line("peer", 600_012).copy(memberChat = true),
        )
        val groups = history.chronicle()
        assertEquals(listOf(listOf("claim", "step", "done"), listOf("later"), listOf("hello", "again")),
            groups.map { group -> group.map { it.id } })
        assertEquals(listOf("done"), groups.first().listed().map { it.id })
    }

    @Test
    fun chronicleDrawsTalkAndWorkOnTheAxisWithARealIdleGapAndNoStepCard() {
        val view = buildHost().rooms.getValue("room-1").view()
        val groups = listOf(HiveLine("talk", 1, "s1", "hello"),
            HiveLine("step", 1_800_001, "s1", "detail", event = "step")).chronicle()
        rule.setContent {
            DshTheme(darkTheme = false) {
                androidx.compose.foundation.layout.Column {
                    groups.forEachIndexed { index, burst ->
                        ChronicleEntry(burst, groups.axis(index, groups.size), view, en, 1_800_001)
                    }
                }
            }
        }
        rule.onNodeWithTag("hive-work-mark-step").assertIsDisplayed()
        rule.onNodeWithTag("hive-chronicle-gap-step").assertIsDisplayed()
        rule.onNodeWithTag("hive-chronicle-card-step").assertDoesNotExist()
        rule.onNodeWithTag("hive-talk-ring-talk").assertIsDisplayed()
        rule.onNodeWithTag("hive-chronicle-card-talk").assertIsDisplayed()
        rule.onNodeWithTag("hive-chronicle-gap-talk").assertDoesNotExist()
    }

    @Test
    fun keyboardSendsTheCurrentDraftAndOtherReplacesTheQuestionChoices() {
        val sent = mutableListOf<Pair<String, String>>()
        val answers = mutableListOf<String>()
        var state by mutableStateOf(HiveRoomScreenState(host = buildHost().copy(sessions = emptyList()),
            selectedRoomId = "room-1", recipient = "s1"))
        rule.setContent {
            DshTheme(darkTheme = false) {
                HiveRoomScreen(state, en, HiveRoomCallbacks(
                    onMessageDraftChange = { _, text -> state = state.copy(messageDraft = text) },
                    onSendMessage = { room, text ->
                        sent.add(room to text)
                        state = state.copy(messageDraft = "")
                    },
                    onAnswerTask = { _, _, answer -> answers.add(answer) },
                ))
            }
        }
        rule.onNodeWithTag("hive-live-toggle").assertDoesNotExist()
        rule.onNodeWithTag("hive-task-other-t1").performScrollTo().performClick()
        rule.onNodeWithTag(HiveRoomTags.taskOption("t1", 0)).assertDoesNotExist()
        rule.onNodeWithTag("hive-task-answer-t1").performScrollTo().performTextInput("  check again  ")
        rule.onNodeWithTag("hive-task-answer-t1").performImeAction()
        rule.onNodeWithTag(HiveRoomTags.ComposerInput).performTextInput("Next")
        rule.onNodeWithTag(HiveRoomTags.ComposerInput).performImeAction()
        rule.onNodeWithTag(HiveRoomTags.ComposerInput).performImeAction()
        rule.onNodeWithTag("hive-recipient-clear").assertExists()
        rule.runOnIdle {
            assertEquals(listOf("check again"), answers)
            assertEquals(listOf("room-1" to "Next"), sent)
        }
    }

    @Test
    fun fiveCompletedTasksKeepStopOnlyDuringRealWorkAndNeverUnmountTheDraft() {
        val seed = buildHost()
        val worker = seed.sessions.single().copy(waiting = false, asks = emptyList())
        fun snapshot(done: Boolean, busy: Boolean, finished: Boolean = false): HiveHostView {
            val log = HiveRoomLog()
            seed.rooms.getValue("room-1").all.take(2).forEach { log.know(it) }
            fun add(id: String, at: Int, fields: String) {
                log.know(checkNotNull(HiveRoomRecord.fromJson(Json.parseToJsonElement(
                    """{"id":"$id","at":[$at],"time":$at,"by":"s1",$fields}"""
                ))))
            }
            for (i in 1..5) {
                add("a$i", i * 3, """"add":{"id":"t$i","title":"Work $i"}""")
                if (done) {
                    add("c$i", i * 3 + 1, """"on":"a$i","change":{"state":"doing","who":"s1"}""")
                    add("d$i", i * 3 + 2, """"on":"c$i","change":{"state":"done"}""")
                }
            }
            if (finished) add("summary", 18, """"finished":5""")
            return seed.copy(rooms = mapOf("room-1" to log), sessions = listOf(worker.copy(busy = busy)))
        }
        var state by mutableStateOf(HiveRoomScreenState(host = snapshot(false, false),
            selectedRoomId = "room-1", messageDraft = "Keep"))
        rule.setContent {
            DshTheme(darkTheme = false) {
                HiveRoomScreen(state, en, HiveRoomCallbacks(onSendMessage = { _, _ -> }, onStopRoom = {}))
            }
        }
        rule.onNodeWithTag(HiveRoomTags.StopRoom).assertDoesNotExist()
        rule.runOnIdle { state = state.copy(host = snapshot(true, true)) }
        rule.onNodeWithTag(HiveRoomTags.StopRoom).assertIsDisplayed()
        rule.onNodeWithText(en.hiveAllDone).assertDoesNotExist()
        rule.onNodeWithTag("hive-side-show").performClick()
        rule.onNodeWithTag("hive-side-list").performScrollToNode(hasTestTag("hive-side-stop"))
        rule.onNodeWithTag("hive-side-stop").assertIsDisplayed()
        rule.runOnIdle { state = state.copy(host = snapshot(true, false, finished = true)) }
        rule.onNodeWithTag("hive-side-stop").assertDoesNotExist()
        rule.onNodeWithTag("hive-side").performTouchInput { swipeRight() }
        rule.onNodeWithTag(HiveRoomTags.StopRoom).assertDoesNotExist()
        rule.onNodeWithText("5/5").assertIsDisplayed()
        rule.onNodeWithText(en.hiveAllDone).assertIsDisplayed()
        rule.onNodeWithTag(HiveRoomTags.ComposerInput).assertTextContains("Keep")
        rule.runOnIdle { state = state.copy(host = snapshot(true, true, finished = true)) }
        rule.onNodeWithTag(HiveRoomTags.StopRoom).assertIsDisplayed()
    }

    @Test
    fun seventyOneTasksAndSevenWorkersStayReachableWhenTheLastWorkerLeaves() {
        val seed = buildHost()
        val log = seed.rooms.getValue("room-1")
        for (i in 2..7) log.know(HiveRoomRecord.fromJson(Json.parseToJsonElement("""
            {"id":"seat$i","at":[${10 + i}],"time":150,"seat":{"id":"s$i","agent":"dsh","node":"host-a","name":"Agent $i"}}
        """))!!)
        for (i in 2..71) log.know(HiveRoomRecord.fromJson(Json.parseToJsonElement("""
            {"id":"work$i","at":[${20 + i}],"time":170,"by":"s1","add":{"id":"task$i","title":"Work $i"}}
        """))!!)
        val host = seed.copy(sessions = (1..7).map { i ->
            seed.sessions.single().copy(key = "dsh/$i", seat = "s$i", waiting = false, asks = emptyList())
        })
        var state by mutableStateOf(HiveRoomScreenState(host = host, selectedRoomId = "room-1"))
        rule.setContent {
            DshTheme(darkTheme = false) {
                HiveRoomScreen(state, en, HiveRoomCallbacks(
                    onSelectTab = { state = state.copy(activeTab = it) },
                    onMessageDraftChange = { _, text -> state = state.copy(messageDraft = text) },
                    onSendMessage = { _, _ -> },
                ))
            }
        }
        val foldedInitially = rule.onAllNodesWithTag("hive-dock-folded").fetchSemanticsNodes().isNotEmpty()
        if (!foldedInitially) rule.onNodeWithTag("hive-dock-fold").performClick()
        rule.onNodeWithTag("hive-dock-folded").performTouchInput { swipeUp() }.performClick()
        rule.onNodeWithTag(HiveRoomTags.ComposerInput).performClick().performTextInput("Keep")
        rule.onNodeWithTag(HiveRoomTags.TabBoard).assertIsDisplayed().performClick()
        rule.onNodeWithTag(HiveRoomTags.Board).performScrollToNode(hasTestTag(HiveRoomTags.task("task71")))
        rule.onNodeWithTag(HiveRoomTags.task("task71")).assertIsDisplayed()
        rule.onNodeWithTag("hive-live-toggle").assertIsDisplayed().performClick()
        rule.onNodeWithTag(HiveRoomTags.Board).assertDoesNotExist()
        rule.onNodeWithTag(HiveRoomTags.member("dsh/7")).performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("hive-dock-fold").performClick()
        rule.onNodeWithTag(HiveRoomTags.MemberStrip).assertDoesNotExist()
        rule.onNodeWithTag("hive-dock-folded").performClick()
        rule.onNodeWithTag(HiveRoomTags.TabBoard).performClick()
        rule.runOnIdle { state = state.copy(host = host.copy(sessions = emptyList())) }
        rule.onNodeWithTag("hive-live-toggle").assertDoesNotExist()
        rule.onNodeWithTag(HiveRoomTags.TabTimeline).assertIsDisplayed().performClick()
        rule.onNodeWithTag(HiveRoomTags.Board).assertDoesNotExist()
        rule.runOnIdle {
            assertEquals("Keep", state.messageDraft)
            state = state.copy(host = host)
        }
        if (foldedInitially) rule.onNodeWithTag("hive-dock-fold").performClick()
    }

    @Test
    fun roomDockKeepsTalkAndDraftMountedWhileAnsweringAsksTasksAndStoppingMembers() {
        val host = buildHost()
        val openedMembers = mutableListOf<String>()
        val stoppedMembers = mutableListOf<String>()
        val stoppedRooms = mutableListOf<String>()
        val askAnswers = mutableListOf<HiveRoomAskAnswer>()
        val taskAnswers = mutableListOf<Triple<String, String, String>>()
        val selectedRooms = mutableListOf<String>()
        var retried = 0

        var state by mutableStateOf(
            HiveRoomScreenState(
                host = host,
                selectedRoomId = "room-1",
                messageDraft = "Draft",
                error = "Feed lagged",
            ),
        )

        rule.setContent {
            DshTheme(darkTheme = false) {
                HiveRoomScreen(
                    state = state,
                    strings = en,
                    callbacks = HiveRoomCallbacks(
                        onSelectRoom = { id ->
                            selectedRooms.add(id)
                            state = state.copy(selectedRoomId = id)
                        },
                        onSelectTab = { tab -> state = state.copy(activeTab = tab) },
                        onBack = { state = state.copy(selectedRoomId = null, activeTab = HiveRoomTab.Timeline) },
                        onSendMessage = { _, _ -> },
                        onOpenMemberChat = { session -> openedMembers.add(session.key) },
                        onStopMember = { key -> stoppedMembers.add(key) },
                        onStopRoom = { id -> stoppedRooms.add(id) },
                        onAnswerAsk = { answer -> askAnswers.add(answer) },
                        onAnswerTask = { roomId, taskId, ans -> taskAnswers.add(Triple(roomId, taskId, ans)) },
                        onRetry = { retried += 1 },
                    ),
                )
            }
        }

        rule.onNodeWithTag(HiveRoomTags.Canvas).assertDoesNotExist()
        rule.onNodeWithTag(HiveRoomTags.Timeline).assertIsDisplayed()
        rule.onNodeWithTag(HiveRoomTags.Error).assertIsDisplayed()
        rule.onNodeWithTag(HiveRoomTags.Retry).performClick()
        rule.onNodeWithTag(HiveRoomTags.StopRoom).performClick()
        if (rule.onAllNodesWithTag("hive-dock-folded").fetchSemanticsNodes().isNotEmpty()) {
            rule.onNodeWithTag("hive-dock-folded").performClick()
        }
        rule.onNodeWithTag("hive-live-toggle").performClick()
        rule.onNodeWithTag(HiveRoomTags.member("dsh/1")).performScrollTo().performClick()
        rule.onNodeWithTag(HiveRoomTags.stopMember("dsh/1")).performScrollTo().performClick()
        rule.onNodeWithTag("hive-live-toggle").performClick()
        assertEquals(1, retried)
        assertEquals(listOf("room-1"), stoppedRooms)
        assertEquals(listOf("dsh/1"), openedMembers)
        assertEquals(listOf("dsh/1"), stoppedMembers)

        // Answer ask via option and via free text.
        rule.onNodeWithTag(HiveRoomTags.askOption("ask-1", "yes")).performScrollTo().performClick()
        rule.onNodeWithTag(HiveRoomTags.askFreeText("ask-1")).performScrollTo().performTextInput("Custom")
        rule.onNodeWithTag(HiveRoomTags.askSubmit("ask-1")).performScrollTo().performClick()
        assertEquals(
            listOf(
                HiveRoomAskAnswer("host-a", "dsh/1", "ask-1", optionId = "yes", deny = false),
                HiveRoomAskAnswer("host-a", "dsh/1", "ask-1", text = "Custom"),
            ),
            askAnswers,
        )

        // Opening a task list no longer replaces the room.
        rule.onNodeWithTag(HiveRoomTags.TabBoard).performClick()
        rule.onNodeWithTag(HiveRoomTags.Board).assertIsDisplayed()
        rule.onNodeWithTag(HiveRoomTags.Timeline).assertExists()
        rule.runOnIdle { assertEquals("Draft", state.messageDraft) }
        rule.onNodeWithTag(HiveRoomTags.taskOption("t1", 0)).performScrollTo().assertIsDisplayed().performClick()
        assertEquals(listOf(Triple("room-1", "t1", "Ship")), taskAnswers)

        rule.onNodeWithTag(HiveRoomTags.TabTimeline).performClick()
        rule.onNodeWithTag(HiveRoomTags.Board).assertDoesNotExist()
        rule.onNodeWithTag(HiveRoomTags.Timeline).assertIsDisplayed()
        rule.onNodeWithTag(HiveRoomTags.Back).performClick()
        rule.onNodeWithTag(HiveRoomTags.RoomList).performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag(HiveRoomTags.roomItem("room-1")).performClick()
        assertEquals(listOf("room-1"), selectedRooms)
        rule.onNodeWithTag(HiveRoomTags.Timeline).assertIsDisplayed()
        rule.onNodeWithTag(HiveRoomTags.record("r1")).assertIsDisplayed()
    }

    @Test
    fun roomRendersWithTerminalNoirAndPaperThemePacks() {
        var pack by mutableStateOf(io.github.kouzakiumi.dsh_pocket.core.design.ThemePack.TERMINAL_NOIR)
        var dark by mutableStateOf(true)
        val state = HiveRoomScreenState(
            host = buildHost(),
            selectedRoomId = "room-1",
            activeTab = HiveRoomTab.Timeline,
        )
        rule.setContent {
            DshTheme(darkTheme = dark, themePack = pack) {
                HiveRoomScreen(state, en, HiveRoomCallbacks(onSendMessage = { _, _ -> }))
            }
        }
        rule.onNodeWithTag(HiveRoomTags.TopBar).assertIsDisplayed()
        rule.onNodeWithTag(HiveRoomTags.record("r1")).assertIsDisplayed()
        rule.onNodeWithTag(HiveRoomTags.Composer).assertIsDisplayed()

        rule.runOnIdle {
            pack = io.github.kouzakiumi.dsh_pocket.core.design.ThemePack.PAPER
            dark = false
        }
        rule.onNodeWithTag(HiveRoomTags.TopBar).assertIsDisplayed()
        rule.onNodeWithTag(HiveRoomTags.record("r1")).assertIsDisplayed()
        rule.onNodeWithTag(HiveRoomTags.Composer).assertIsDisplayed()
    }
}

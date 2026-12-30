package io.github.kouzakiumi.dsh_pocket.hive

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshMuxFrameHandler
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshMuxLink
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshMuxLossHandler
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshMuxOptions
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRpcResult
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.time.Duration
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class HiveRouteTest {

    @get:Rule
    val rule = createComposeRule()

    private val en = L10n.of(L10nLocale.En)

    private class StubCarrier : DshCarrier {
        override val kind: String = "stub"
        override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult =
            DshRpcResult.Ok(JsonObject(emptyMap()))

        override suspend fun openLink(options: DshMuxOptions): DshMuxLink = object : DshMuxLink {
            override fun start(onFrame: DshMuxFrameHandler, onLost: DshMuxLossHandler) = Unit
            override fun open(streamId: String, endpoint: String, payload: JsonObject) = Unit
            override fun sendItem(streamId: String, value: JsonElement?) = Unit
            override fun endUplink(streamId: String) = Unit
            override fun cancel(streamId: String) = Unit
            override suspend fun close(code: Int, reason: String) = Unit
        }
    }

    /** Both authenticated hosts intentionally issue the same session key and both request IDs. */
    private class AskingHost(private val id: String, private val delayRoom: Boolean = false) : DshCarrier by StubCarrier() {
        @Volatile private var deferred: JsonObject? = null
        fun revealRoom() { emit(checkNotNull(deferred)) }
        val roomReady: Boolean get() = deferred != null
        val writes = CopyOnWriteArrayList<JsonObject>()
        @Volatile private var roomChannel: JsonElement? = null
        private lateinit var emit: (JsonObject) -> Unit

        fun pauseRoom() {
            val channel = checkNotNull(roomChannel)
            emit(Json.parseToJsonElement("""{"frames":[["data",$channel,[
                [4,{"id":"paused","at":[4],"by":"you","paused":true}]
            ]]]}""").jsonObject)
        }

        override suspend fun openLink(options: DshMuxOptions): DshMuxLink = object : DshMuxLink {
            lateinit var frames: DshMuxFrameHandler
            override fun start(onFrame: DshMuxFrameHandler, onLost: DshMuxLossHandler) { frames = onFrame }
            override fun open(streamId: String, endpoint: String, payload: JsonObject) {
                emit = { value -> frames(buildJsonObject {
                    put("type", "item")
                    put("streamId", streamId)
                    put("value", value)
                }) }
                emit(buildJsonObject { put("node", id) })
            }
            override fun sendItem(streamId: String, value: JsonElement?) = Unit
            override fun endUplink(streamId: String) = Unit
            override fun cancel(streamId: String) = Unit
            override suspend fun close(code: Int, reason: String) = Unit
        }

        override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
            val request = args.getValue("request").jsonObject
            when (request.getValue("op").jsonPrimitive.content) {
                "ask-answer", "room-seat-mode", "room-say" -> writes.add(request)
                "frames" -> for (raw in request.getValue("frames").jsonArray) {
                    val frame = raw.jsonArray
                    if (frame[0].jsonPrimitive.content != "open") continue
                    if (frame[2].jsonPrimitive.content == "$id/t/r") roomChannel = frame[1]
                    val data = when (frame[2].jsonPrimitive.content) {
                        "$id/hive" -> """
                            [1,{"room":"r","here":{"id":"$id","name":"$id","agents":[{"id":"codex"}],
                            "sessions":[{"key":"codex/1","room":"r","seat":"$id","waiting":true,"asks":[
                            {"id":"a","kind":"permission","title":"Allow?","options":[
                                {"id":"once","kind":"allow-once","label":"Yes"}]},
                            {"id":"q","kind":"question","title":"How?","free":true}]}]}}]
                        """
                        "$id/t/r" -> """
                            [1,{"id":"room","at":[1],"open":{"title":"Work"}}],
                            [2,{"id":"a","at":[2],"seat":{"id":"phone","agent":"codex","node":"phone"}}],
                            [3,{"id":"b","at":[3],"seat":{"id":"desk","agent":"codex","node":"desk"}}]
                        """
                        else -> continue
                    }
                    val response = Json.parseToJsonElement("""{"frames":[["data",${frame[1]},[$data]]]}""").jsonObject
                    if (delayRoom && frame[2].jsonPrimitive.content == "$id/t/r") deferred = response else emit(response)
                }
            }
            return DshRpcResult.Ok(Json.parseToJsonElement("""{"ok":true,"result":{}}"""))
        }
    }

    @Test
    fun deepLinkFollowsTheDirectRoomCopyAndKeepsTheRecipientWhenItsHostGoesAway() {
        val phone = AskingHost("phone", delayRoom = true)
        val desk = AskingHost("desk")
        var online by mutableStateOf(true)
        lateinit var active: HiveNetwork
        rule.setContent {
            val network = HiveNetwork.rememberFor(phone, across = true, profile = "local.local")
            active = network
            network.Maintain(keepAlive = true)
            if (online) LaunchedEffect(network) { network.follow(desk, "computer.test") { online } }
            CompositionLocalProvider(LocalHiveNetwork provides network) {
                DshTheme(darkTheme = false) { HiveRoute(phone, en, {}, initialRoom = "r") }
            }
        }
        rule.waitUntil(10_000) {
            phone.roomReady && rule.onAllNodesWithTag(HiveRoomTags.ComposerInput).fetchSemanticsNodes().size == 1
        }
        val input = rule.onNodeWithTag(HiveRoomTags.ComposerInput)
        val send = rule.onNodeWithTag(HiveRoomTags.ComposerSend)
        input.performTextInput("First on desktop")
        send.assertIsEnabled().performClick()
        rule.waitUntil(10_000) { desk.writes.size == 1 }
        assertTrue(phone.writes.isEmpty())
        rule.onNodeWithTag("hive-members-key").performClick()
        rule.onNodeWithTag("hive-side-to-desk").performScrollTo().performClick()
        input.performTextInput("Keep this directed")
        rule.runOnIdle { phone.revealRoom() }
        rule.waitUntil(10_000) { active.primary?.source?.value?.rooms?.get("r")?.size == 3 }
        rule.runOnIdle { online = false }
        rule.waitUntil(10_000) {
            active.direct("desk") == null && rule.onAllNodesWithTag("hive-recipient-clear").fetchSemanticsNodes().size == 1
        }
        input.assertTextContains("Keep this directed")
        send.assertIsEnabled().performClick()
        rule.waitUntil(10_000) { phone.writes.size == 1 }
        assertEquals(Json.parseToJsonElement(
            """{"op":"room-say","room":"r","text":"Keep this directed","to":"desk"}"""), phone.writes.single())
        assertEquals(1, desk.writes.size)
    }

    @Test
    fun directHostsWithIdenticalKeysAnswerSeparatelyAcrossOverviewAndRoom() {
        val phone = AskingHost("phone")
        val desk = AskingHost("desk")
        var online by mutableStateOf(true)
        rule.setContent {
            val network = HiveNetwork.rememberFor(phone, across = true, profile = null)
            network.Maintain(keepAlive = true)
            if (online) LaunchedEffect(network) { network.follow(desk, "computer.test") { online } }
            CompositionLocalProvider(LocalHiveNetwork provides network) {
                DshTheme(darkTheme = false) {
                    network.primary?.let { HiveConnected(it, en, {}) }
                }
            }
        }
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("hive-approve-once").fetchSemanticsNodes().size == 1 }
        rule.onNodeWithTag("hive-approve-once").performScrollTo().performClick()
        rule.waitUntil(10_000) { phone.writes.isNotEmpty() && desk.writes.isNotEmpty() }
        val permission = Json.parseToJsonElement("""{"op":"ask-answer","key":"codex/1","ask":"a","option":"once"}""")
        assertEquals(permission, phone.writes.single())
        assertEquals(permission, desk.writes.single())
        rule.onNodeWithTag(HiveRoomTags.RoomList).performScrollTo()
        rule.onNodeWithTag(HiveRoomTags.roomItem("r")).performClick()
        rule.onNodeWithTag("hive-held-codex/1").assertDoesNotExist()
        rule.onNodeWithTag("hive-asks-more").performScrollTo().performClick()
        val once = rule.onAllNodesWithTag(HiveRoomTags.askOption("a", "once"))
        once[0].assertIsNotEnabled()
        once[1].assertIsNotEnabled()
        val fields = rule.onAllNodesWithTag(HiveRoomTags.askFreeText("q"))
        fields[1].performScrollTo().performTextInput("Only the desktop")
        rule.onAllNodesWithTag(HiveRoomTags.askSubmit("q"))[1].performScrollTo().performClick()
        rule.waitUntil(10_000) { desk.writes.size == 2 }
        assertEquals(Json.parseToJsonElement("""{"op":"ask-answer","key":"codex/1","ask":"q","text":"Only the desktop"}"""),
            desk.writes.last())
        fields[1].assertIsNotEnabled()
        fields[0].assertIsEnabled()
        rule.runOnIdle { online = false }
        rule.waitUntil(10_000) { fields.fetchSemanticsNodes().size == 1 }
        fields[0].performScrollTo().performTextInput("Only the phone")
        rule.onNodeWithTag(HiveRoomTags.askSubmit("q")).performScrollTo().performClick()
        rule.waitUntil(10_000) { phone.writes.size == 2 }
        assertEquals("Only the phone", phone.writes.last().getValue("text").jsonPrimitive.content)
        assertEquals(2, desk.writes.size)
    }

    @Test
    fun sharedRoomStillWaitingKeepsTheSameWatchesAfterLeavingAndReleasesThemOnPause() {
        val phone = AskingHost("phone")
        val desk = AskingHost("desk")
        var visible by mutableStateOf(true)
        lateinit var network: HiveNetwork
        rule.setContent {
            val active = HiveNetwork.rememberFor(phone, across = true, profile = null)
            network = active
            active.Maintain(keepAlive = false)
            if (active.showing) LaunchedEffect(active) { active.follow(desk, "computer.test") { true } }
            if (visible) active.watch(full = true)
        }
        rule.waitUntil(10_000) {
            network.direct("desk")?.client?.source?.value?.rooms?.get("r")?.size == 3 &&
                network.primary?.view?.value?.relayNeed() == HiveRelayNeed.Hold
        }
        val primary = checkNotNull(network.primary)
        val peer = checkNotNull(network.direct("desk"))
        rule.runOnIdle { visible = false }
        rule.runOnIdle {
            assertTrue(network.showing)
            assertSame(primary, network.primary)
            assertSame(peer, network.direct("desk"))
            desk.pauseRoom()
        }
        rule.waitUntil(10_000) { network.primary == null && network.direct("desk") == null }
    }

    @Test
    fun disabledForwardingKeepsOnlyTheSelectedLoginAndPhoneUntilLeaving() {
        val desk = AskingHost("desk")
        val phone = AskingHost("phone")
        val other = AskingHost("other")
        var visible by mutableStateOf(true)
        lateinit var network: HiveNetwork
        rule.setContent {
            val active = HiveNetwork.rememberFor(desk, across = false, profile = "computer.desk")
            network = active
            active.Maintain(keepAlive = false)
            if (active.showing) LaunchedEffect(active) {
                active.follow(other, "computer.other") { true }
                active.follow(phone, "local.local") { true }
            }
            if (visible) active.watch(full = true)
        }
        rule.waitUntil(10_000) {
            network.primary?.view?.value?.neighbours?.map { it.id } == listOf("phone")
        }
        rule.runOnIdle {
            assertEquals(mapOf("desk" to "computer.desk", "phone" to "local.local"), network.profiles)
            visible = false
        }
        rule.waitUntil(10_000) { network.primary == null && network.direct("phone") == null }
    }

    @Test
    fun overviewKeepsPeerAsksRoomActivityAndPlaybackOnTheSameCells() {
        val room = HiveRoomLog()
        fun add(n: Int, fields: String) {
            room.know(checkNotNull(HiveRoomRecord.fromJson(Json.parseToJsonElement(
                """{"id":"$n","at":[$n],"time":$n,$fields}""",
            ))))
        }
        add(1, """"by":"you","open":{"title":"Feature"}""")
        add(2, """"seat":{"id":"s","agent":"codex","node":"h"}""")
        add(3, """"by":"you","say":"Hi","to":["s"]""")
        add(4, """"by":"you","add":{"id":"t","title":"Review","steps":["read","reply"]}""")
        add(5, """"by":"s","task":"t","on":"4","change":{"state":"doing","who":"s"}""")
        add(6, """"by":"s","task":"t","on":"5","change":{"step":1}""")
        add(7, """"by":"s","task":"t","on":"6","change":{"state":"done","result":"yes"}""")
        val peer = HiveHostView.empty.copy(id = "there", agents = listOf(HiveHostAgent("dsh", "DSH")))
        val host = HiveHostView.fromJson(Json.parseToJsonElement("""
            {"id":"h","agents":[{"id":"codex"}],
             "sessions":[{"key":"codex/chat","room":"r","seat":"s","busy":true}]}
        """).jsonObject, rooms = mapOf("r" to room), neighbours = listOf(peer),
            talk = listOf(HiveHostTalk(8, "dsh/direct@there", "codex/chat", "ask", "Ready?", "one@there")))
        val model = host.overview(emptySet())
        assertEquals(listOf("you", "0/codex", "1/dsh"), model.canvas.cells.map { it.id })
        assertEquals(setOf("you"), model.mates("0/codex"))
        assertEquals(HiveCellStatus.Asked, model.members.first().status)
        assertEquals(listOf("0/codex"), model.activity.first().to)
        assertEquals("1/dsh", model.activity.first().cell)
        assertEquals(listOf(8L, 7L, 3L), model.listed.map { it.time })
        assertEquals(Long.MIN_VALUE, model.frameAt(0))
        assertEquals(2L, model.frameAt(2)) // the unlisted seat event
        assertEquals(8L, model.frameAt(100))
        val past = host.overview(emptySet(), until = 6)
        assertEquals(HiveCellStatus.Busy, past.members.first().status)
        assertEquals("reply", past.activity.first().text)
        val view = past.rooms.getValue("r")
        val job = view.tasks.getValue("t")
        assertEquals("Review", view.taskLabel(job, en))
        assertEquals(en.hiveViewOf("Codex"), view.copy(each = true).taskLabel(job, en))
        assertEquals("Review", job.title)
        assertEquals(listOf(5L, 3L), past.listed.map { it.time })
    }

    @Test
    fun sameBackendInTwoRoomsNeverReceivesAnotherSeatsDirectedMessage() {
        fun room(title: String, name: String, word: String, time: Long) = HiveRoomLog().apply {
            // Seat and record identifiers are only unique within a room.
            for (json in listOf(
                """{"id":"open","at":[1],"time":1,"open":{"title":"$title"}}""",
                """{"id":"seat","at":[2],"time":2,"seat":{"id":"s","agent":"codex","node":"h","name":"$name"}}""",
                """{"id":"note","at":[3],"time":$time,"by":"you","say":"$word","to":["s"]}""",
            )) know(checkNotNull(HiveRoomRecord.fromJson(Json.parseToJsonElement(json))))
        }
        val rooms = mapOf(
            "verify" to room("VerifyTogether", "Sirocco", "CheckTwo", 10),
            "review" to room("LocalReview", "Spinel", "FollowUp", 20),
        )
        val host = HiveHostView.fromJson(Json.parseToJsonElement("""
            {"id":"h","agents":[{"id":"codex"}],"sessions":[{"key":"codex/a","room":"review","seat":"s"}]}
        """).jsonObject, rooms = rooms)
        val first = host.overview(emptySet())
        assertEquals("Spinel", first.members.single().name)
        assertEquals(listOf("FollowUp"), first.recent("0/codex").map { it.text })
        assertEquals(listOf("FollowUp", "CheckTwo"), first.recent("you").map { it.text })
        assertEquals("Sirocco", first.activity.last().recipient)
        assertEquals(false, "0/codex" in first.activity.last().to)
        val second = host.sessions.single().copy(key = "codex/b", room = "verify")
        val both = host.copy(sessions = host.sessions + second).overview(emptySet())
        assertEquals(listOf("CheckTwo"), both.recent("0/codex/b").map { it.text })
        assertEquals(listOf("FollowUp"), both.recent("0/codex").map { it.text })
        assertEquals(2, both.activity.map { it.id }.distinct().size)
        assertEquals(emptyList<String>(), host.overview(emptySet(), 15).recent("0/codex").map { it.text })
    }

    @Test
    fun busyWhileWaitingIsCountedAndConcurrentSessionsStayDistinct() {
        val host = HiveHostView.fromJson(Json.parseToJsonElement("""
            {"id":"local","agents":[{"id":"codex"},{"id":"dsh"}],"sessions":[
                {"key":"codex/r1","room":"r","seat":"one","busy":true,"waiting":true},
                {"key":"codex/other","busy":true},{"key":"codex/idle"},
                {"key":"dsh/paused","waiting":true}]}
        """).jsonObject)
        val live = host.overview(emptySet())
        assertEquals(listOf("0/codex", "0/codex/other", "0/dsh"), live.members.map { it.id })
        assertEquals(listOf("Codex", "Codex", "DSH"), live.members.map { it.name })
        assertEquals(2, live.members.count { it.busy })
        assertEquals(2, live.members.count { it.waiting })
        assertEquals(2, live.canvas.cells.count { it.busy })
        assertEquals(0, host.overview(emptySet(), 100L).members.count { it.busy || it.waiting })
    }

    @Test
    fun entryDiffersBetweenAgentListAndHostSheetAndPrioritizesQuestions() {
        val empty = HiveHostView.empty.copy(id = "local")
        val idle = empty.copy(agents = listOf(HiveHostAgent("codex", "Codex")))
        val active = HiveHostView.fromJson(Json.parseToJsonElement("""
            {"id":"local","agents":[{"id":"codex"}],"sessions":[{"key":"codex/a","busy":true}]}
        """).jsonObject)
        assertEquals(en.hiveSubtitle, empty.entryStatus(en))
        assertEquals(en.hiveCountsQuiet(1, 1), idle.entryStatus(en))
        assertEquals(en.hiveCounts(1, 1, 1), active.entryStatus(en))
        val question = HiveRoomLog()
        for (json in listOf(
            """{"id":"a","at":[1],"time":10,"add":{"id":"t","title":"Review"}}""",
            """{"id":"b","at":[2],"time":20,"task":"t","on":"a","change":{"state":"need","question":"Ready?"}}""",
        )) question.know(checkNotNull(HiveRoomRecord.fromJson(Json.parseToJsonElement(json))))
        val newer = HiveRoomLog().apply {
            know(checkNotNull(HiveRoomRecord.fromJson(Json.parseToJsonElement(
                """{"id":"c","at":[3],"time":30,"by":"you","say":"Latest"}""",
            ))))
        }
        val waiting = idle.copy(rooms = mapOf("new" to newer, "question" to question))
        assertEquals(en.hiveWaitsOn("Review"), waiting.entryStatus(en))
        var current by mutableStateOf(empty)
        var opens = 0
        rule.setContent {
            DshTheme(darkTheme = false) { HiveEntryCard(current, en) { opens++ } }
        }
        rule.onNodeWithTag("hive-entry-card").assertDoesNotExist()
        rule.runOnIdle { current = idle }
        rule.onNodeWithText(en.hiveSubtitle, useUnmergedTree = true).assertIsDisplayed()
        rule.runOnIdle { current = waiting }
        rule.onNodeWithText(en.hiveWaitsOn("Review"), useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithTag("hive-entry-card").performClick()
        rule.runOnIdle { assertEquals(1, opens) }
    }

    @Test
    fun selectedSeatReachesModelAndModeWithoutOpeningMemberMenu() {
        val room = HiveRoomLog()
        for (json in listOf(
            """{"id":"open","at":[1],"time":1,"open":{"title":"Review"}}""",
            """{"id":"seat","at":[2],"time":2,"seat":{"id":"worker","agent":"codex","node":"local"}}""",
        )) room.know(checkNotNull(HiveRoomRecord.fromJson(Json.parseToJsonElement(json))))
        val host = HiveHostView.fromJson(Json.parseToJsonElement("""
            {"id":"local","agents":[{"id":"codex"}],
             "sessions":[{"key":"codex/task","room":"r","seat":"worker","busy":true}]}
        """).jsonObject, rooms = mapOf("r" to room))
        val commands = HiveMapActions({ it.canSpeak(host, emptySet()) }, { _, _ -> }, null)
        val opened = mutableListOf<Triple<String, String, HiveSeatPanel>>()
        var selected by mutableStateOf<String?>(null)
        rule.setContent {
            DshTheme(darkTheme = false) {
                CompositionLocalProvider(LocalHiveMapActions provides commands) {
                    HiveHome(HiveRoomScreenState(host = host, selectedCellId = selected), en,
                        HiveRoomCallbacks(onSelectCell = { selected = it },
                            onManageMember = { _, _ -> error("Member menu opened") },
                            onManageSeat = { id, seat, panel -> opened.add(Triple(id, seat, panel)) },
                        ), rememberScrollState())
                }
            }
        }
        rule.onNodeWithTag(HiveCanvasTags.cell("0/codex")).performScrollTo().performClick()
        rule.onNodeWithTag("hive-map-model").performScrollTo().performClick()
        rule.onNodeWithTag("hive-map-mode").performScrollTo().performClick()
        rule.runOnIdle {
            assertEquals(listOf(Triple("r", "worker", HiveSeatPanel.Model), Triple("r", "worker", HiveSeatPanel.Mode)), opened)
        }
    }

    @Test
    fun newRoomRequiresAnAllowedAgentAndKeepsPickOrder() {
        val host = HiveHostView.empty.copy(id = "local",
            agents = listOf("codex", "dsh", "hidden").map { HiveHostAgent(it, it) })
        val sent = mutableListOf<Pair<String, List<String>>>()
        rule.setContent {
            DshTheme(darkTheme = false) {
                HiveWorkSheet(HiveWorkTarget("local"), host, setOf("hidden"), en, true, {}) {
                    sent.add(it.text to checkNotNull(it.setup).seats.map { pick -> pick.candidate.agent })
                }
            }
        }
        rule.onNodeWithTag("hive-pick-hidden").assertDoesNotExist()
        rule.onNodeWithTag("hive-work-submit").assertIsNotEnabled()
        rule.onNodeWithTag("hive-work-text").performTextInput("  review  ")
        rule.onNodeWithTag("hive-pick-dsh").assertIsSelected().performScrollTo().performClick()
        rule.onNodeWithTag("hive-pick-codex").assertIsSelected().performScrollTo().performClick()
        rule.onNodeWithTag("hive-work-submit").assertIsNotEnabled()
        rule.onNodeWithTag("hive-pick-dsh").performScrollTo().performClick()
        rule.onNodeWithTag("hive-pick-codex").performScrollTo().performClick()
        rule.onNodeWithTag("hive-work-submit").performScrollTo().performClick()
        rule.runOnIdle { assertEquals(listOf("review" to listOf("dsh", "codex")), sent) }
    }

    @Test
    fun hiveRouteMountsAndDisposesCleanly() {
        var visible by mutableStateOf(true)
        val carrier = StubCarrier()
        rule.setContent {
            DshTheme(darkTheme = false) {
                if (visible) {
                    HiveRoute(
                        carrier = carrier,
                        strings = en,
                        onBack = { visible = false },
                    )
                }
            }
        }
        rule.onNodeWithTag(HiveRoomTags.Root).assertIsDisplayed()
        rule.onNodeWithTag(HiveRoomTags.Back).performClick()
        rule.waitForIdle()
    }

    @Test
    fun roomComposerEmitsDraftAndDisablesWhileSending() {
        val log = HiveRoomLog().apply {
            know(
                HiveRoomRecord.fromJson(
                    Json.parseToJsonElement("""{"id":"r1","at":[1],"time":1,"by":"you","open":{"title":"Ops"},"say":"hi"}"""),
                )!!,
            )
        }
        val host = HiveHostView.fromJson(
            here = Json.parseToJsonElement("""{"id":"h1","name":"Phone","sessions":[]}""").jsonObject,
            rooms = mapOf("room-1" to log),
        )
        val sent = mutableListOf<Pair<String, String>>()
        var state by mutableStateOf(
            HiveRoomScreenState(host = host, selectedRoomId = "room-1"),
        )
        rule.setContent {
            DshTheme(darkTheme = false) {
                HiveRoomScreen(
                    state = state,
                    strings = en,
                    callbacks = HiveRoomCallbacks(
                        onMessageDraftChange = { _, text -> state = state.copy(messageDraft = text) },
                        onSendMessage = { roomId, text -> sent.add(roomId to text) },
                    ),
                )
            }
        }

        rule.onNodeWithTag(HiveRoomTags.Composer).assertIsDisplayed()
        rule.onNodeWithTag(HiveRoomTags.ComposerSend).assertIsNotEnabled()
        rule.onNodeWithTag(HiveRoomTags.ComposerInput).performTextInput("Check CI")
        rule.waitForIdle()
        rule.onNodeWithTag(HiveRoomTags.ComposerSend).assertIsEnabled().performClick()
        assertEquals(listOf("room-1" to "Check CI"), sent)
        // Keep the button enabled between edits. A real pointer-up must deliver the
        // replacement, not the first text for which the action became enabled.
        rule.onNodeWithTag(HiveRoomTags.ComposerInput).performTextReplacement("Next draft")
        rule.onNodeWithTag(HiveRoomTags.ComposerSend).performTouchInput { click() }
        rule.runOnIdle { assertEquals(listOf("room-1" to "Check CI", "room-1" to "Next draft"), sent) }

        state = state.copy(sending = true)
        rule.waitForIdle()
        rule.onNodeWithTag(HiveRoomTags.ComposerSend).assertIsNotEnabled()
    }
}

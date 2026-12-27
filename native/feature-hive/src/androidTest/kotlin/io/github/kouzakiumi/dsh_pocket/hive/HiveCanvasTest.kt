package io.github.kouzakiumi.dsh_pocket.hive

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.click
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class HiveCanvasTest {

    @get:Rule
    val rule = createComposeRule()

    private val labels = HiveCanvasLabels(
        emptyTitle = "No hive devices",
        canvasDescription = "Hive map",
        statusLabel = { status -> status.name },
        deviceDescription = { device, count -> "${device.name}, $count agents" },
        cellDescription = { cell, status -> "${cell.label}, $status" },
        selectedSuffix = "selected",
    )

    @Test
    fun emptyHiveRendersCallerSuppliedEmptyState() {
        rule.setContent {
            DshTheme(darkTheme = false) {
                HiveCanvas(
                    state = HiveCanvasState(),
                    labels = labels,
                    modifier = Modifier.size(360.dp, 300.dp),
                )
            }
        }

        rule.onNodeWithTag(HiveCanvasTags.Root).assertIsDisplayed()
        rule.onNodeWithTag(HiveCanvasTags.Empty).assertIsDisplayed()
        rule.onNodeWithText("No hive devices").assertIsDisplayed()
    }

    @Test
    fun populatedHiveExposesAccessibilityAndHandlesTapAndLongPress() {
        val selectedCells = mutableListOf<String?>()
        val selectedDevices = mutableListOf<Int>()
        val longPressed = mutableListOf<String>()
        var state by mutableStateOf(
            HiveCanvasState(
                devices = listOf(
                    HiveCanvasDevice(id = "d1", name = "Phone", online = true, cellIds = listOf("c1", "c2")),
                    HiveCanvasDevice(id = "d2", name = "Desktop", online = false, cellIds = listOf("c3")),
                ),
                cells = listOf(
                    HiveCanvasCell(id = "c1", deviceIndex = 0, label = "A", status = HiveCellStatus.Busy, progress = 0.6f),
                    HiveCanvasCell(id = "c2", deviceIndex = 0, label = "B", status = HiveCellStatus.Waiting),
                    HiveCanvasCell(id = "c3", deviceIndex = 1, label = "C", status = HiveCellStatus.Offline),
                ),
                links = listOf(HiveCanvasLink(0, 1, active = true)),
                pulses = listOf(HiveCanvasPulse(id = "p1", fromCellId = "c1", toCellId = "c3", progress = 0.4f)),
                selectedCellId = "c1",
            ),
        )

        rule.setContent {
            DshTheme(darkTheme = true) {
                HiveCanvas(
                    state = state,
                    labels = labels,
                    modifier = Modifier.size(390.dp, 340.dp),
                    onSelectCell = { id ->
                        selectedCells.add(id)
                        state = state.copy(selectedCellId = id)
                    },
                    onSelectDevice = { index -> selectedDevices.add(index) },
                    onLongPressCell = { id -> longPressed.add(id) },
                )
            }
        }

        rule.onNodeWithTag(HiveCanvasTags.Root).assertIsDisplayed()
        rule.onNodeWithTag(HiveCanvasTags.cell("c1"))
            .assertIsDisplayed()
            .assertIsSelected()
            .assertContentDescriptionEquals("A, Busy, selected")
        rule.onNodeWithTag(HiveCanvasTags.cell("c2")).performClick()
        assertEquals(listOf<String?>("c2"), selectedCells)

        rule.onNodeWithTag(HiveCanvasTags.cell("c2")).performTouchInput { longClick() }
        assertEquals(listOf("c2"), longPressed)

        rule.onNodeWithTag(HiveCanvasTags.device("d1"))
            .assertIsDisplayed()
            .assertContentDescriptionEquals("Phone, 2 agents")
            .performClick()
        assertEquals(listOf(0), selectedDevices)
    }

    @Test
    fun mapStaysInteractiveThroughSelectionAndOnlyEntersADirectSessionOnSecondTap() {
        val peer = HiveHostView.fromJson(Json.parseToJsonElement("""
            {"id":"peer","name":"Office","agents":[{"id":"codex"}],"sessions":[{"key":"codex/s","busy":true}]}
        """).jsonObject)
        val phone = HiveHostView.fromJson(Json.parseToJsonElement("""
            {"id":"phone","name":"Phone","agents":[{"id":"codex"},{"id":"dsh"}],
             "sessions":[{"key":"codex/s","busy":true},{"key":"codex/extra","busy":true}]}
        """).jsonObject, neighbours = listOf(peer, HiveHostView.empty.copy(id = "none", name = "Empty")))
        val opened = mutableListOf<String>()
        val fresh = mutableListOf<String>()
        val commands = HiveMapActions({ true }, { _, _ -> }, { fresh.add(it.agent) })
        val strings = L10n.of(L10nLocale.En)
        var selected by mutableStateOf<String?>(null)
        rule.setContent {
            DshTheme(darkTheme = false) {
                CompositionLocalProvider(LocalHiveMapActions provides commands) {
                    HiveHome(HiveRoomScreenState(host = phone, selectedCellId = selected), strings,
                        HiveRoomCallbacks(onSelectCell = { selected = it }, onOpenMemberChat = { opened.add(it.key) }),
                        rememberScrollState())
                }
            }
        }
        fun cell(id: String) = rule.onNodeWithTag(HiveCanvasTags.cell(id))
        cell("0/codex").performScrollTo().performClick()
        rule.onNodeWithTag("hive-map-chat").assertExists()
        cell("0/codex/extra").performClick()
        cell("0/codex/extra").assertIsSelected().performClick()
        rule.runOnIdle { assertEquals(listOf("codex/extra"), opened) }
        cell("1/codex").performClick()
        cell("1/codex").assertIsSelected()
        rule.runOnIdle { assertEquals("1/codex", selected) }
        rule.onNodeWithTag("hive-map-chat").assertDoesNotExist()
        rule.onNodeWithTag("hive-map-new-chat").assertDoesNotExist()
        cell("1/codex").performClick()
        rule.runOnIdle { assertEquals(null, selected) }
        rule.onNodeWithTag("hive-map-panel").assertDoesNotExist()
        cell("you").performClick()
        rule.onNodeWithTag("hive-map-input").assertDoesNotExist()
        cell("you").performClick()
        cell("empty-device:2").performClick()
        rule.onNodeWithText(strings.hiveNoAgents).assertIsDisplayed()
        rule.onNodeWithTag(HiveCanvasTags.device("phone")).performClick()
        rule.onNodeWithTag("hive-roster-0/dsh").performScrollTo().performClick()
        cell("0/dsh").performClick()
        rule.runOnIdle {
            assertEquals(listOf("codex/extra"), opened)
            assertEquals(listOf("dsh"), fresh)
        }
        rule.onNodeWithTag("hive-map-handle").performTouchInput { swipeDown(durationMillis = 95) }
        rule.onNodeWithTag("hive-map-panel").assertDoesNotExist()
    }

    @Test
    fun mapShowsOnlyFreshCaptionsAndClearsThemOnSeek() {
        val history = HiveCanvasSignal("old", "a", emptyList(), "Already known", note = true)
        val update = HiveCanvasSignal("fresh", "a", emptyList(), "Current step", note = true)
        var state by mutableStateOf(HiveCanvasState(
            devices = listOf(HiveCanvasDevice("one", "Phone", cellIds = listOf("a"))),
            cells = listOf(HiveCanvasCell("a", 0, "A")),
            signals = listOf(history),
        ))
        rule.setContent {
            DshTheme(darkTheme = false) { HiveCanvas(state, labels, Modifier.size(360.dp, 300.dp)) }
        }
        rule.onNodeWithTag("hive-caption-a").assertDoesNotExist()
        rule.runOnIdle { state = state.copy(signals = listOf(update, history)) }
        rule.onNodeWithText("Current step").assertIsDisplayed()
        rule.runOnIdle { state = state.copy(signals = listOf(history), scrubbing = true) }
        rule.onNodeWithTag("hive-caption-a").assertDoesNotExist()
        rule.runOnIdle { state = state.copy(scrubbing = false) }
        rule.onNodeWithTag("hive-caption-a").assertDoesNotExist()
    }

    @Test
    fun peerChatRequiresItsOwnDirectProfileAndNeverUsesLocalKey() {
        val log = HiveRoomLog()
        for (json in listOf(
            """{"id":"o","at":[1],"time":1,"open":{"title":"Peer"}}""",
            """{"id":"s","at":[2],"time":2,"seat":{"id":"seat","agent":"codex","node":"peer"}}""",
        )) log.know(checkNotNull(HiveRoomRecord.fromJson(Json.parseToJsonElement(json))))
        val peer = HiveHostView.fromJson(Json.parseToJsonElement("""
            {"id":"peer","agents":[{"id":"codex"},{"id":"dsh"}],
             "sessions":[{"key":"codex/same","room":"r","seat":"seat","busy":true}]}
        """).jsonObject, rooms = mapOf("r" to log))
        val host = HiveHostView.fromJson(Json.parseToJsonElement("""
            {"id":"local","agents":[{"id":"codex"}],"sessions":[{"key":"codex/same","busy":true}]}
        """).jsonObject, neighbours = listOf(peer)).withNeighbourRooms()
        val commands = mutableListOf<String>()
        val actions = HiveMapActions({ false }, { _, _ -> }, { error("Unexpected local new chat") },
            newPeerChat = { commands.add(it.node + "/" + it.agent) })
        val strings = L10n.of(L10nLocale.En)
        var selected by mutableStateOf<String?>(null)
        var profiles by mutableStateOf(mapOf("local" to "local"))
        rule.setContent {
            DshTheme(darkTheme = false) {
                CompositionLocalProvider(LocalHiveMapActions provides actions, LocalHiveProfiles provides profiles) {
                    HiveHome(HiveRoomScreenState(host = host, selectedCellId = selected), strings,
                        HiveRoomCallbacks(onSelectCell = { selected = it },
                            onOpenMemberChat = { error("Unexpected local session") },
                            onPeerChat = { node, session -> commands.add(node + "/" + session.key) },
                        ), rememberScrollState())
                }
            }
        }
        val remote = rule.onNodeWithTag(HiveCanvasTags.cell("1/codex"))
        remote.performScrollTo().performClick()
        rule.onNodeWithTag("hive-map-chat").assertDoesNotExist()
        rule.runOnIdle { profiles = profiles + ("peer" to "computer:paired") }
        rule.onNodeWithTag("hive-map-chat").performScrollTo().performClick()
        remote.performClick()
        rule.onNodeWithTag(HiveCanvasTags.cell("1/dsh")).performClick()
        rule.onNodeWithTag("hive-map-new-chat").performScrollTo().performClick()
        rule.runOnIdle { profiles = emptyMap() }
        rule.onNodeWithTag("hive-map-new-chat").assertDoesNotExist()
        rule.runOnIdle { assertEquals(listOf("peer/codex/same", "peer/codex/same", "peer/dsh"), commands) }
    }

    @Test
    fun hourHistogramExcludesFutureAndExpiredEventsAndReplayCannotSend() {
        val now = System.currentTimeMillis()
        val bins = hiveHourBins(listOf(now, now + 1, now - 3_599_999, now - 3_600_000), now)
        assertEquals(44, bins.size)
        assertEquals(1, bins.first())
        assertEquals(1, bins.last())
        assertEquals(2, bins.sum())
        val phone = HiveHostView.empty.copy(id = "phone", agents = listOf(HiveHostAgent("dsh", "DSH")),
            talk = listOf(HiveHostTalk(now - 10, "dsh/a", "dsh/b", "note", "new", null)))
        var selected by mutableStateOf<String?>(null)
        val sent = mutableListOf<Pair<String, String>>()
        val commands = HiveMapActions({ true }, { cell, words ->
            sent.add(cell.id to words)
            if (sent.size == 1) error("Offline")
        }, {})
        val strings = L10n.of(L10nLocale.En)
        rule.setContent {
            DshTheme(darkTheme = false) {
                CompositionLocalProvider(LocalHiveMapActions provides commands) {
                    HiveHome(HiveRoomScreenState(host = phone, selectedCellId = selected), strings,
                        HiveRoomCallbacks(onSelectCell = { selected = it }), rememberScrollState())
                }
            }
        }
        rule.onNodeWithTag("hive-seek").performScrollTo().performTouchInput { click(center) }
        rule.onNodeWithTag("hive-live").assertExists()
        val dsh = rule.onNodeWithTag(HiveCanvasTags.cell("0/dsh"))
        dsh.performScrollTo().performClick()
        rule.onNodeWithTag("hive-map-input").assertDoesNotExist()
        rule.onNodeWithTag("hive-map-new-chat").assertDoesNotExist()
        rule.onNodeWithTag("hive-map-close").performClick()
        rule.onNodeWithTag("hive-live").performScrollTo().performClick()
        dsh.performClick()
        val input = rule.onNodeWithTag("hive-map-input")
        input.performScrollTo().performTextInput("  Go  ")
        input.performImeAction()
        input.assertTextContains("  Go  ")
        rule.onNodeWithTag("hive-map-send").performScrollTo().performClick()
        rule.runOnIdle { assertEquals(listOf("0/dsh" to "Go", "0/dsh" to "Go"), sent) }
    }
}

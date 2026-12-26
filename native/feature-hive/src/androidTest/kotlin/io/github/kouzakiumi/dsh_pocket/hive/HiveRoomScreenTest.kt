package io.github.kouzakiumi.dsh_pocket.hive

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10nLocale
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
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
    fun roomTabsCallbacksAsksTasksAndStopsWorkEndToEnd() {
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
                activeTab = HiveRoomTab.Board,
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

        rule.onNodeWithTag(HiveRoomTags.Canvas).assertIsDisplayed()
        rule.onNodeWithTag(HiveRoomTags.Error).assertIsDisplayed()
        rule.onNodeWithTag(HiveRoomTags.Retry).performClick()
        rule.onNodeWithTag(HiveRoomTags.StopRoom).performClick()
        rule.onNodeWithTag(HiveRoomTags.member("dsh/1")).performClick()
        rule.onNodeWithTag(HiveRoomTags.stopMember("dsh/1")).performClick()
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
                HiveRoomAskAnswer("dsh/1", "ask-1", optionId = "yes", deny = false),
                HiveRoomAskAnswer("dsh/1", "ask-1", text = "Custom"),
            ),
            askAnswers,
        )

        // Task board option click.
        rule.onNodeWithTag(HiveRoomTags.Board).assertIsDisplayed()
        rule.onNodeWithTag(HiveRoomTags.taskOption("t1", 0)).performScrollTo().assertIsDisplayed().performClick()
        assertEquals(listOf(Triple("room-1", "t1", "Ship")), taskAnswers)

        // Switch to Rooms tab and pick room.
        rule.onNodeWithTag(HiveRoomTags.TabRooms).performClick()
        rule.waitForIdle()
        rule.onNodeWithTag(HiveRoomTags.RoomList).assertIsDisplayed()
        rule.onNodeWithTag(HiveRoomTags.roomItem("room-1")).performClick()
        assertEquals(listOf("room-1"), selectedRooms)

        // Switch to Timeline tab and verify record renders.
        rule.onNodeWithTag(HiveRoomTags.TabTimeline).performClick()
        rule.waitForIdle()
        rule.onNodeWithTag(HiveRoomTags.Timeline).assertIsDisplayed()
        rule.onNodeWithTag(HiveRoomTags.record("r1")).assertIsDisplayed()
    }
}

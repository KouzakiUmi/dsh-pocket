package io.github.kouzakiumi.dsh_pocket.shell

import io.github.kouzakiumi.dsh_pocket.nativeclient.ModelSelection
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class BotDetailsTest {
    private fun obj(raw: String) = Json.parseToJsonElement(raw).jsonObject
    private val state = obj("""{"bots":[{"id":"a","name":"Ada","sessionId":"p","effort":"high"},{"id":"b"},{"id":"c"}],
        "rooms":[{"id":"r","admin":"b","members":["a","b"],"relayLimitDefault":12}]}""")
    private val room = BotProfile(state.addressFor("r", true)!!, state)
    private val bot = BotProfile(state.addressFor("a", false)!!, state)

    @Test fun roomHeaderPrioritizesApprovalThenSpeakerWorkDiscussionPauseAndIdle() {
        val strings = L10n.forTag("zh")
        val address = room.address
        val paused = obj("""{"bots":[{"id":"a","name":"Ada"}],
            "rooms":[{"id":"r","members":["a","b"],"paused":[{"id":"p"}]}]}""")
        val work = obj("""{"rooms":{"r":[{"botId":"a","tool":"apply_patch"}]}}""")
        val ticket = obj("""{"id":"t","sessionId":"child","roomId":"r","botId":"a","answerable":true}""")
        val busy = JsonObject(paused + ("work" to work))
        val waiting = JsonObject(paused + ("work" to JsonObject(work + ("approvals" to JsonArray(listOf(ticket))))))
        assertEquals(BotStatus(strings.botsMemberNeedsApproval, warning = true),
            waiting.botStatus(address, strings, "a", true))
        assertEquals(BotStatus(strings.botsNamedSpeaking("Ada"), busy = true), busy.botStatus(address, strings, "a", true))
        assertEquals(BotStatus(strings.botsNamedActivity("Ada", strings.botsToolWorkingEdit), busy = true),
            busy.botStatus(address, strings, null, true))
        assertEquals(BotStatus(strings.botsDiscussing, busy = true), paused.botStatus(address, strings, null, true))
        assertEquals(BotStatus(strings.commonPaused, warning = true), paused.botStatus(address, strings, null, false))
        assertEquals(BotStatus(strings.botsMemberCount(2)), state.botStatus(address, strings, null, false))
        assertEquals(strings.botsToolApprovalRun("Ada"), botToolLabel("pwsh", strings, "Ada"))
        assertEquals(strings.botsToolApprovalWork("Ada"), botToolLabel("other", strings, "Ada"))
    }

    @Test fun stalePartAndRenamedBotInvalidateOldEditorAndEffortClearsExplicitly() {
        val model = ModelSelection("host", "writer")
        assertEquals(obj("""{"id":"a","model":"host/writer","effort":""}"""), bot.model(state, model))
        val stale = obj("""{"bots":[{"id":"a","sessionId":"next","name":"Ada"}]}""")
        assertTrue(runCatching { bot.model(stale, model) }.isFailure)
        val renamed = obj("""{"bots":[{"id":"a","sessionId":"p","name":"Updated"}]}""")
        assertFalse(bot.matches(renamed, "name"))
    }

    @Test fun relayResetUsesExplicitNullAndMembershipDoesNotDropBelowTwo() {
        assertEquals("update-room" to obj("""{"id":"r","relayLimit":null}"""),
            room.update(state, "relayLimit", relayValue("")))
        assertEquals(JsonPrimitive(200), relayValue("200"))
        for (bad in listOf("0", "+2", "201", "1.5")) assertTrue(runCatching { relayValue(bad) }.isFailure)
        assertTrue(runCatching { room.update(state, "remove", JsonArray(listOf(JsonPrimitive("a")))) }.isFailure)
        assertEquals(listOf("b", "a"), room.item.orderedMembers(state).map { it.textValue("id") })
        assertEquals("update-room" to obj("""{"id":"r","add":["c"]}"""),
            room.update(state, "add", JsonArray(listOf(JsonPrimitive("c")))))
    }

    @Test fun photosRejectExternalInputsAndFoldersDeduplicateByExactHostPath() {
        assertNull(decodeBotPhoto("https://server/photo.png"))
        assertNull(decodeBotPhoto("data:image/png;base64,!!"))
        assertArrayEquals(byteArrayOf(1, 2), decodeBotPhoto("data:image/png;base64,AQI="))
        val folders = obj("""{"folders":[{"path":"/repo"},{"path":"/repo"},{"path":""}]}""")
        assertEquals(1, folders.folders().size)
        assertEquals(31L, obj("""{"input":2,"cacheRead":3,"cacheWrite":6,"output":20,"calls":45}""").totals())
    }

    @Test fun creationOmitsEmptyOverridesAndLimitsRoomMembershipToTwelveDistinctBots() {
        assertEquals(obj("""{"name":"Ada","color":"blue","model":"local/writer"}"""),
            newBotPayload(" Ada ", " ", "", "blue", ModelSelection("local", "writer")))
        assertTrue(runCatching { newBotPayload(" ", "", "", "blue", null) }.isFailure)
        assertTrue(runCatching { newRoomPayload("", listOf("a", "a")) }.isFailure)
        assertTrue(runCatching { newRoomPayload("", (1..13).map { it.toString() }) }.isFailure)
        assertEquals(obj("""{"members":["b","a"],"greet":true}"""), newRoomPayload(" ", listOf("b", "a")))
    }

    @Test fun homeRespectsMainOrderBeforeRecentMessagesAndCreationTimes() {
        val team = obj("""{"mainBotIds":["z","c"],"bots":[{"id":"a","createdAt":3},{"id":"b","createdAt":9},
            {"id":"c"},{"id":"z"}]}""")
        val inbox = BotInbox()
        fun ids() = team.sortedConversations(false, inbox).map { it.textValue("id") }
        assertEquals(listOf("z", "c", "b", "a"), ids())
        inbox.start("boot", 0)
        inbox.accept(obj("""{"kind":"message","seq":2,"botId":"a","time":10}"""), null)
        assertEquals(listOf("z", "c", "a", "b"), ids())
    }
}

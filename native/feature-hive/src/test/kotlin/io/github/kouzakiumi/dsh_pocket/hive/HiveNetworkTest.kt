package io.github.kouzakiumi.dsh_pocket.hive

import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

class HiveNetworkTest {
    private val phone = HiveHostView.empty.copy(id = "phone")
    private val desktop = HiveHostView.fromJson(Json.parseToJsonElement("""
        {"id":"desk","sessions":[{"key":"codex/b","room":"one","seat":"b","busy":true}]}
    """).jsonObject)
    private val busy = desktop.sessions.single()
    private fun log(vararg rows: String) = HiveRoomLog().apply {
        for (row in rows) know(checkNotNull(HiveRoomRecord.fromJson(Json.parseToJsonElement(row))))
    }
    private val a = """{"id":"a","at":[1],"seat":{"id":"a","node":"phone","agent":"codex"}}"""
    private val b = """{"id":"b","at":[2],"seat":{"id":"b","node":"desk","agent":"codex"}}"""
    private val start = """{"id":"start","at":[3],"by":"you","say":"review"}"""
    private val task = """{"id":"add","at":[4],"by":"a","add":{"id":"task","title":"review"}}"""
    private val done = """{"id":"done","at":[5],"by":"a","on":"add","change":{"state":"done"}}"""
    private val finish = """{"id":"finish","at":[6],"by":"a","finished":1}"""
    private val reply = """{"id":"reply","at":[7],"by":"b","to":["you"],"say":"ready"}"""
    private val paused = """{"id":"stop","at":[8],"by":"you","paused":true}"""

    @Test
    fun onlyActiveSharedRoomsKeepTheRelayAliveAfterLeavingTheMap() {
        val here = phone.copy(rooms = mapOf("one" to log(a, start)))
        fun need(other: HiveHostView, vararg rows: String) = here.copy(neighbours = listOf(
            other.copy(rooms = mapOf("one" to log(b, *rows))),
        )).relayNeed()
        assertEquals(HiveRelayNeed.None, here.copy(rooms = mapOf("one" to log(a, start, task))).relayNeed())
        val idle = desktop.copy(sessions = emptyList())
        assertEquals(HiveRelayNeed.Grace, need(idle))
        assertEquals(HiveRelayNeed.Hold, need(idle, task))
        assertEquals(HiveRelayNeed.Hold, need(idle, task, done))
        assertEquals(HiveRelayNeed.Grace, need(idle, task, done, finish))
        assertEquals(HiveRelayNeed.None, need(idle, task, done, finish, reply))
        assertEquals(HiveRelayNeed.Hold, need(desktop, reply))
        assertEquals(HiveRelayNeed.Hold, need(desktop.copy(sessions = listOf(busy.copy(busy = false, waiting = true))), reply))
        assertEquals(HiveRelayNeed.None, need(desktop, task, paused))
        assertEquals(HiveRelayNeed.None, need(desktop.copy(sessions = listOf(busy.copy(room = "two"))), reply))
    }

    @Test
    fun directQuestionTracksTheCorrectHostUntilItsOwnAnswer() {
        val ask = HiveHostTalk(1, "dsh/a", "room/one/b@desk", "ask", "Review?", "q@phone")
        val answer = HiveHostTalk(2, "codex/b", "dsh/a@phone", "answer", "Ready", "q@phone")
        fun need(question: HiveHostTalk = ask, peer: HiveHostView = desktop) =
            phone.copy(talk = listOf(question), neighbours = listOf(peer)).relayNeed()
        assertEquals(HiveRelayNeed.Hold, need())
        assertEquals(HiveRelayNeed.Hold, need(ask.copy(to = "codex@desk")))
        assertEquals(HiveRelayNeed.Hold, need(ask.copy(to = "codex/b@desk")))
        assertEquals(HiveRelayNeed.Grace, need(ask.copy(to = "codex/other@desk")))
        assertEquals(HiveRelayNeed.None, need(ask.copy(to = "codex/b")))
        assertEquals(HiveRelayNeed.None, need(ask.copy(to = "codex/b@missing")))
        assertEquals(HiveRelayNeed.None, need(peer = desktop.copy(talk = listOf(answer))))
        assertEquals(HiveRelayNeed.None, need(peer = desktop.copy(talk = listOf(answer.copy(kind = "noAnswer")))))
        assertEquals(HiveRelayNeed.Hold, need(ask.copy(ask = "q"),
            desktop.copy(talk = listOf(answer.copy(ask = "q")))))
    }

    @Test
    fun oneGraceWindowSurvivesDuplicateUpdatesButIsCancelledByAnActiveWorker() = runBlocking {
        val held = mutableListOf<Boolean>()
        flowOf(HiveRelayNeed.Grace, HiveRelayNeed.Grace).retainRelay(1) { held.add(it) }
        assertEquals(listOf(true, false), held)
        held.clear()
        flowOf(HiveRelayNeed.Grace, HiveRelayNeed.Hold, HiveRelayNeed.None)
            .retainRelay(15_000) { held.add(it) }
        assertEquals(listOf(true, true, false), held)
    }
}

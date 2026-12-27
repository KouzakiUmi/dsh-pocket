package io.github.kouzakiumi.dsh_pocket.hive

import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentFeedLink
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class HiveMeshTest {
    private class TestMesh {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val mesh = HiveMesh()
        fun peer(id: String, channel: Int = 0) = Peer(id, channel)
        inner class Peer(id: String, var channel: Int = 0) {
            val frames = mutableListOf<JsonArray>()
            val link = AgentFeedLink(id, { frames.add(it.jsonArray) }, {})
            init { mesh.join(link, scope, { ++channel }) { error("failed $id") } }
            fun send(json: String) = mesh.receive(link, Json.parseToJsonElement(json).jsonArray)
            fun received(kind: String) = frames.filter { it.first().jsonPrimitive.content == kind }
            fun leave() = mesh.leave(link)
        }
    }

    private fun checkMesh(body: TestMesh.() -> Unit) {
        val links = TestMesh()
        try { links.body() } finally { links.scope.cancel() }
    }

    @Test
    fun temporaryLossDoesNotEndTheRoomFeedOrAdvancePastUnacknowledgedMessages() = checkMesh {
        val reader = peer("reader")
        val desk = peer("desk", 100)
        assertTrue(reader.send("""["open",17,"desk/to/reader",{}]"""))
        assertEquals("""["open",101,"desk/to/reader",{}]""", desk.received("open").single().toString())
        assertTrue(desk.send("""["data",101,[[4,"a",{"b":"old"}],[5,"b",{"b":"recent"}]],{"epoch":"first","floor":3}]"""))
        assertEquals(1, reader.received("data").size)
        desk.leave()
        assertEquals(1, reader.received("data").size)
        reader.send("""["ack",17,"first",4]""")
        reader.send("""["ack",17,"first",6]""")
        reader.send("""["ack",17,"old",5]""")
        val resumed = peer("desk", 200)
        assertEquals("""["open",201,"desk/to/reader",{"epoch":"first","after":5,"mark":"recent","done":4}]""",
            resumed.received("open").single().toString())
        desk.send("""["data",101,[[6,"late"]]]""")
        assertEquals(1, reader.received("data").size)
        resumed.send("""["data",201,[[6,"c",{"b":"new"}]]]""")
        assertEquals("""["data",17,[[6,"c",{"b":"new"}]]]""", reader.received("data").last().toString())
        reader.send("""["ack",17,"first",6]""")
        assertEquals("""["ack",201,"first",6]""", resumed.received("ack").single().toString())
        resumed.send("""["data",201,null]""")
        assertEquals("""["data",17,null]""", reader.received("data").last().toString())
        resumed.leave()
        assertTrue(peer("desk").received("open").isEmpty())
    }

    @Test
    fun subscriptionCanWaitForReciprocalCardsSwitchToDirectAndReturnToTheRelay() = checkMesh {
        val reader = peer("reader")
        val bridge = peer("bridge", 10)
        reader.send("""["open",8,"desk/t/r",{"epoch":"e","after":1}]""")
        assertTrue(reader.received("data").isEmpty())
        bridge.send("""["node","bridge",1,["desk"],"boot"]""")
        assertTrue(bridge.received("open").isEmpty())
        bridge.send("""["node","desk",1,["bridge"],"other"]""")
        assertEquals("""["open",11,"desk/t/r",{"epoch":"e","after":1}]""", bridge.received("open").single().toString())
        val desk = peer("desk", 30)
        assertEquals("""["close",11]""", bridge.received("close").single().toString())
        assertEquals(1, desk.received("open").size)
        assertFalse(bridge.send("""["data",11,[[2,"stale"]]]"""))
        assertTrue(reader.received("data").isEmpty())
        desk.send("""["data",31,[[2,"hi",{"b":"now"}]]]""")
        reader.send("""["ack",8,"e",2]""")
        desk.leave()
        assertEquals("""["open",12,"desk/t/r",{"epoch":"e","after":2,"mark":"now","done":2}]""",
            bridge.received("open").last().toString())
        reader.send("""["close",8]""")
        assertEquals("""["close",12]""", bridge.received("close").last().toString())
        assertTrue(peer("desk").received("open").isEmpty())
    }

    @Test(timeout = 5_000)
    fun resumedPresenceNeedsAConfirmedHeadButDoesNotWaitForANewRoster() = runBlocking {
        val links = TestMesh()
        try {
            val reader = links.peer("reading")
            val owner = links.peer("publisher", 50)
            links.mesh.identify(owner.link, Json.parseToJsonElement("""
                {"id":"desk","agents":[{"id":"codex"}]}
            """).jsonObject)
            reader.send("""["open",4,"publisher/hive",{"epoch":"first","after":6,"done":6}]""")
            val requested = async(start = CoroutineStart.UNDISPATCHED) {
                links.mesh.awaitAgents(reader.link, listOf("codex@desk"), setOf("desk"))
            }
            assertFalse(requested.isCompleted)
            owner.send("""["data",51,[],{"head":6}]""")
            requested.await()
        } finally {
            links.scope.cancel()
        }
    }

    @Test
    fun privateFeedsRemainDeniedAndCancelledReadsDoNotReviveAfterReconnection() = checkMesh {
        val reader = peer("reader")
        reader.send("""["open",1,"desk/session/codex/private",{}]""")
        assertEquals("""["data",1,null]""", reader.received("data").single().toString())
        reader.send("""["open",2,"desk/hive",{}]""")
        reader.send("""["close",2]""")
        reader.send("""["open",3,"desk/talk",{}]""")
        reader.leave()
        assertTrue(peer("desk").received("open").isEmpty())
    }
}

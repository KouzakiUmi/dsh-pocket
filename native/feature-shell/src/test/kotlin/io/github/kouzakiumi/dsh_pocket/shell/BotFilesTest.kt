package io.github.kouzakiumi.dsh_pocket.shell

import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import kotlin.time.Duration
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class BotFilesTest {
    private fun obj(raw: String) = Json.parseToJsonElement(raw).jsonObject

    @Test fun completenessIsHostMetadataAndNeverInferredFromLength() {
        assertEquals(BotPost("hello", true), botPost(obj("""{"text":"hello","whole":true}""")))
        assertEquals(BotPost("🌟", false), botPost(obj("""{"text":"🌟","whole":false}""")))
        assertEquals(BotPost("same", null), botPost(JsonPrimitive("same")))
        assertNull(botPost(obj("""{"text":"x","whole":"true"}""")).complete)
        assertTrue(runCatching { botPost(obj("""{"whole":true}""")) }.isFailure)
    }

    @Test fun longPostUsesTheExactFileAndDiscardsLateReads(): Unit = runBlocking {
        val room = BotAddress("r", true, null, listOf("a", "b"))
        val row = obj("""{"kind":"bot","whole":{"length":99,"file":{"id":"file","stamp":5}}}""")
        var active = true
        var reads = 0
        val client = BotClient(object : DshCarrier {
            override val kind = "fixture"
            override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("unexpected")
            override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
                assertEquals("dsBot/call", endpoint)
                assertEquals(obj("""{"endpoint":"file-text","payload":{"file":{"id":"file","stamp":5}}}"""), args)
                if (++reads == 2) active = false
                return DshRpcResult.Ok(obj("""{"ok":true,"value":{"text":"actual","whole":true}}"""))
            }
        }) { true }
        assertEquals("actual", client.readPost(room, row) { active }.text)
        assertTrue(runCatching { client.readPost(room, row) { active } }.isFailure)
        assertTrue(runCatching { client.readPost(room, row) { active } }.isFailure)
        assertEquals(2, reads)
    }

    @Test fun mentionOnlyMatchesTheCurrentWordAndRejectsEmailAddresses() {
        assertEquals(BotMention(3, 6, "Bo"), activeMention("hi @Bob after", 6))
        assertNull(activeMention("a@b", 3))
        assertNull(activeMention("x.@b", 4))
        assertNull(activeMention("@Ada ", 5))
        assertNull(activeMention("@" + "x".repeat(41), 42))
        assertEquals(BotMention(0, 1, ""), activeMention("@", 1))
    }
}

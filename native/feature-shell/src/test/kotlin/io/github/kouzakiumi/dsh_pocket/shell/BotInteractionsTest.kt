package io.github.kouzakiumi.dsh_pocket.shell

import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import kotlin.time.Duration
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class BotInteractionsTest {
    private fun obj(text: String) = Json.parseToJsonElement(text).jsonObject
    private val bot = BotAddress("a", false, "p", emptyList())
    private val entry = obj("""{"scope":"group","text":"keep","topic":"plan"}""")
    private val snapshot = BotMemoryView(null, listOf(entry))

    @Test fun ownHostApprovalExcludesPluginTicketsRoomWorkAndReusedIdentities() {
        val state = obj("""{"bots":[{"id":"a","sessionId":"p","createdAt":44}],
            "work":{"approvals":[
                {"botId":"a","sessionId":"p","id":"own"},
                {"botId":"a","sessionId":"p","id":"plugin","answerable":true},
                {"botId":"a","sessionId":"p","id":"hidden","roomId":"g"},
                {"botId":"b","sessionId":"p","id":"other"},
                {"botId":"a","sessionId":"old","id":"old"}
            ]}}""")
        val current = checkNotNull(state.addressFor("a", false))
        assertEquals("own", current.hostApprovals(state).single().textValue("id"))
        assertEquals("plugin", current.approvals(state).single().textValue("id"))
        assertTrue(current.copy(createdAt = JsonPrimitive(43)).hostApprovals(state).isEmpty())
        assertTrue(current.copy(room = true).hostApprovals(state).isEmpty())
        assertTrue(bot.hostApprovals(state).isEmpty())
    }

    @Test fun groupMemoryUsesTheExactEntryAndDeletedItemsDoNotNeedEditCapability() {
        val room = BotAddress("r", true, null, listOf("a"))
        val forget = BotMemoryChange(entry, null)
        assertEquals("memory-forget", forget.endpoint)
        assertEquals(obj("""{"roomId":"r","scope":"group","text":"keep","topic":"plan"}"""),
            forget.payload(room, snapshot, false))
        val edit = BotMemoryChange(entry, "new")
        assertTrue(runCatching { edit.payload(room, snapshot, false) }.isFailure)
        assertEquals("new", edit.payload(room, snapshot, true).textValue("next"))
        val ambiguous = BotMemoryView(null, listOf(entry, entry))
        assertTrue(runCatching { forget.payload(room, ambiguous, true) }.isFailure)
        assertTrue(runCatching { BotMemoryChange(null, "a".repeat(301)).payload(bot, snapshot, true) }.isFailure)
    }

    @Test fun noWriteAfterRestartReadOnlyPartChangeOrMemoryReplacement() = runBlocking {
        val expected = obj("""{"api":1,"boot":"b","capabilities":["memory-edit"]}""")
        var hello = expected
        var state = obj("""{"bots":[{"id":"a","sessionId":"p"}]}""")
        var memory = buildJsonObject { put("entries", JsonArray(snapshot.entries)) }
        val writes = mutableListOf<String>()
        val client = BotClient(object : DshCarrier {
            override val kind = "fixture"
            override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("unexpected")
            override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
                assertEquals("dsBot/call", endpoint)
                val value = when (val method = checkNotNull(args.textValue("endpoint"))) {
                    "hello" -> hello
                    "state" -> state
                    "memory-view" -> memory
                    else -> { writes.add(method); JsonNull }
                }
                return DshRpcResult.Ok(buildJsonObject { put("ok", true); put("value", value) })
            }
        }) { true }
        suspend fun add() = runCatching {
            client.changeBotMemory(bot, expected, snapshot, BotMemoryChange(null, "new"), "en") { true }
        }
        hello = obj("""{"api":1,"boot":"c","capabilities":["memory-edit"]}""")
        assertTrue(add().exceptionOrNull() is BotProcessChanged)
        hello = expected
        val before = state
        state = JsonObject(before + ("readOnly" to JsonPrimitive("locked")))
        assertTrue(add().isFailure)
        state = obj("""{"bots":[{"id":"a","sessionId":"q"}]}""")
        assertTrue(add().isFailure)
        state = before
        add().getOrThrow()
        memory = obj("""{"entries":[]}""")
        assertTrue(add().isFailure)
        assertEquals(listOf("memory-add"), writes)
    }

    @Test fun questionTakesPrecedenceAndReplyIsBoundToCurrentPartAndView() {
        val state = obj("""{"bots":[{"id":"a","sessionId":"p"}],
            "views":{"p":{"id":"v","view":{"type":"confirm","id":"ok"}}}}""")
        val question = obj("""{"p":{"id":"q"}}""")
        assertTrue(bot.pending(JsonObject(state + ("questions" to question)))!!.question)
        assertNull(bot.copy(part = "old").pending(state))
        val view = checkNotNull(bot.pending(state))
        assertEquals("dismiss-view" to obj("""{"sessionId":"p"}"""), view.request(bot, null))
        assertEquals("view-reply" to obj("""{"sessionId":"p","viewId":"v","action":"ok","values":{"confirmed":false}}"""),
            view.request(bot, obj("""{"confirmed":false}""")))
    }

    @Test fun formulasAndUnknownInputsCannotBeSubmittedAsPartialForms() {
        for (node in listOf("""{"type":"text","text":{"=":"expr"}}""", """{"type":"slider"}""")) {
            val raw = obj("""{"id":"v","view":{"type":"stack","children":[$node,{"type":"submit","id":"go"}]}}""")
            assertNull(parseBotView(raw))
            assertTrue(runCatching { BotPending(false, raw).request(bot, obj("{}")) }.isFailure)
        }
    }

    @Test fun transientRefreshFailureDoesNotLockLoadedBotSessionOrThreadComposer() {
        assertTrue(botSessionWritable(hasData = true, hasInfo = true, readOnly = null, busy = false, fatalProblem = null, handshake = true))
        assertFalse(botSessionWritable(hasData = false, hasInfo = true, readOnly = null, busy = false, fatalProblem = null, handshake = true))
        assertFalse(botSessionWritable(hasData = true, hasInfo = false, readOnly = null, busy = false, fatalProblem = null, handshake = true))
        assertFalse(botSessionWritable(hasData = true, hasInfo = true, readOnly = "locked", busy = false, fatalProblem = null, handshake = true))
        assertFalse(botSessionWritable(hasData = true, hasInfo = true, readOnly = null, busy = true, fatalProblem = null, handshake = true))
        assertFalse(botSessionWritable(hasData = true, hasInfo = true, readOnly = null, busy = false, fatalProblem = "fatal", handshake = true))
        assertFalse(botSessionWritable(hasData = true, hasInfo = true, readOnly = null, busy = false, fatalProblem = null, handshake = false))

        assertTrue(botThreadCanWrite(loaded = true, writable = true))
        assertFalse(botThreadCanWrite(loaded = false, writable = true))
        assertFalse(botThreadCanWrite(loaded = true, writable = false))
    }
}

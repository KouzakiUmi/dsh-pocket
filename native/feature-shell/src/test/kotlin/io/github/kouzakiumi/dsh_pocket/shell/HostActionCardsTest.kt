package io.github.kouzakiumi.dsh_pocket.shell

import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.AssistantChatItem
import kotlin.time.Duration
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class HostActionCardsTest {
    private val reply = AssistantChatItem("a7", "action-card", "", seq = 7, messageId = "uuid")
    private val proposal = """{"cardId":"uuid","action":"enable_official_plugin","details":{"name":"pkg"}}"""
    private val receipt = """{"cardId":"uuid","action":"enable_official_plugin","phase":"enabled"}"""

    private inner class Host : DshCarrier {
        override val kind = "fixture"
        val writes = mutableListOf<JsonObject>()
        var reply: String? = null
        var decision = ""
        var data = proposal
        override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("unexpected")
        override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
            if (endpoint == "session/projections") {
                assertEquals("s", args.getValue("request").jsonObject.getValue("sessionId").jsonPrimitive.content)
                return DshRpcResult.Ok(Json.parseToJsonElement(
                    """{"asOfSeq":7,"values":{"actionCards":{"proposals":{"uuid":$data},"decisions":{$decision}}}}"""))
            }
            assertEquals("actionCards/act", endpoint)
            writes += args
            return DshRpcResult.Ok(Json.parseToJsonElement(reply ?: throw DshTransportException("lost")))
        }
    }

    @Test fun onlyDurableIdsAndMatchingProposalsCanAct() = runBlocking {
        val h = Host()
        val cards = HostActionCards(h, "s", false) { true }
        assertNull(AssistantChatItem("a1","action-card","",seq=1,interrupted=true,messageId="uuid").actionCardId)
        assertNull(AssistantChatItem("a1","action-card","",messageId="uuid").actionCardId)
        assertNull(AssistantChatItem("a1","hello","",seq=1,messageId="uuid").actionCardId)
        assertEquals("uuid", reply.actionCardId)
        h.data = proposal.replace("uuid", "other")
        cards.refresh(7)
        assertNull(cards.proposal("uuid"))
        h.data = proposal
        cards.refresh(7, true)
        val card = checkNotNull(cards.proposal("uuid"))
        cards.act(card, "approve", reply) { true }
        cards.act(card, "enable", reply) { false }
        assertTrue(h.writes.isEmpty())
        cards.act(card, "enable", reply) { true }
        cards.act(card, "enable", reply) { true }
        assertEquals("unconfirmed", cards.responses["uuid"]?.status)
        assertEquals(Json.parseToJsonElement("""{"agentId":"s","cardId":"uuid","verb":"enable"}"""), h.writes.single())
        h.decision = """"uuid":$receipt"""
        cards.refresh(7, true)
        assertTrue(checkNotNull(cards.proposal("uuid")).verbs.isEmpty())
        assertNull(cards.responses["uuid"])
        assertEquals(1, h.writes.size)
    }

    @Test fun relayCannotApproveBuildsOrCreatePagesAndReceiptsMustMatchBothIdAndAction() = runBlocking {
        val h = Host()
        h.decision = """"uuid":{"cardId":"uuid","action":"enable_official_plugin","phase":"failed","data":{"pendingBuilds":["one"]}}"""
        val cards = HostActionCards(h, "s", true) { true }
        cards.refresh(7)
        val card = checkNotNull(cards.proposal("uuid"))
        assertEquals(listOf("approve", "dismiss"), card.verbs)
        cards.act(card, "approve", reply) { true }
        assertTrue(h.writes.isEmpty())
        h.reply = """{"status":"settled","decision":$receipt}""".replace("uuid", "other")
        cards.act(card, "dismiss", reply) { true }
        assertEquals("unconfirmed", cards.responses["uuid"]?.status)
        assertEquals("dismiss", h.writes.single().getValue("verb").jsonPrimitive.content)
        val page = card.copy(action = "create_personalized_page", slot = "page", phase = null)
        assertNull(page.settled(Json.parseToJsonElement(receipt).jsonObject))
        assertFalse(page.allowed("create", true))
        assertFalse(page.copy(slot = "other").allowed("create", false))
        assertEquals("page", page.args("s", "create").getValue("payload").jsonObject.getValue("slot").jsonPrimitive.content)
    }
}

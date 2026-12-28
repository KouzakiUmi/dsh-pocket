package io.github.kouzakiumi.dsh_pocket.settings.share

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.ImageAttachment
import kotlin.time.Duration
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class ShareStoredSessionTest {
    private val strings = L10n.forTag("en")

    private class Host : DshCarrier {
        override val kind = "http"
        var current = true
        var child = false
        var gap = false
        var retiredAt: String? = null
        var forbidden: String? = null
        val requests = mutableListOf<String>()

        override fun allowsEndpoint(endpoint: String) = endpoint != forbidden
        override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("No second follow")
        override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
            requests.add(endpoint)
            if (retiredAt == endpoint) current = false
            val request = args["request"] as? JsonObject
            val json = when (endpoint) {
                "session/list" -> """{"items":[{"sessionId":"other","origin":"${if (child) "subagent" else "main"}"}]}"""
                "session/projections" -> {
                    assertEquals("other", request?.str("sessionId"))
                    """{"asOfSeq":1,"values":{"title":"Other chat"}}"""
                }
                "session/events" -> {
                    assertEquals(Json.parseToJsonElement("""{"kind":"session","sessionId":"other"}"""), request?.get("address"))
                    assertEquals(JsonPrimitive(1), request?.get("throughSeq"))
                    if (request?.get("beforeSeq") == null) {
                        """{"records":[{"event":{"seq":1,"time":80,"type":"user/message","data":{
                            "role":"user","source":{"kind":"user"},"content":[{"type":"text","text":"last"},
                            {"type":"image","attachment":{"attachmentId":"owned","mediaType":"image/png"}}]}}}],"hasMore":true}"""
                    } else {
                        assertEquals(JsonPrimitive(1), request["beforeSeq"])
                        """{"records":[{"event":{"seq":${if (gap) 1 else 0},"time":20,"type":"user/message","data":{
                            "role":"user","source":{"kind":"user"},"content":[{"type":"text","text":"first"}]}}}],"hasMore":false}"""
                    }
                }
                "session/attachment" -> {
                    assertEquals("other", request?.str("sessionId"))
                    """{"data":"AQI=","attachment":{"attachmentId":"owned"}}"""
                }
                else -> error("Unexpected request")
            }
            return DshRpcResult.Ok(Json.parseToJsonElement(json))
        }
    }

    @Test fun readsUnselectedChatAtOneCutWithoutChangingTheActiveChat() = runBlocking {
        val host = Host()
        val source = ShareStoredSession(host, "other") { host.current }
        val chat = source.read(strings)
        assertEquals(listOf("first", "last"), chat.entries.map { it.text })
        assertEquals("Other chat", chat.title)
        assertTrue(runCatching { source.image(ImageAttachment("foreign", "image/png")) }.isFailure)
        assertArrayEquals(byteArrayOf(1, 2), source.image(chat.entries.last().references.single()))
        assertEquals(listOf("session/list", "session/projections", "session/events", "session/events", "session/attachment"),
            host.requests)
    }

    @Test fun rejectsChildMissingPrefixDeniedEndpointAndHostReplacement() = runBlocking {
        for (host in listOf(Host().apply { child = true }, Host().apply { gap = true },
            Host().apply { retiredAt = "session/list" }, Host().apply { forbidden = "session/events" })) {
            val source = ShareStoredSession(host, "other") { host.current }
            assertTrue(runCatching { source.read(strings) }.isFailure)
            if (!host.gap) assertFalse("session/events" in host.requests)
        }
    }
}

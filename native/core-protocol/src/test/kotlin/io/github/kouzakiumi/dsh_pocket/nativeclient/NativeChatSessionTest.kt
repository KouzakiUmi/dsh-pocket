package io.github.kouzakiumi.dsh_pocket.nativeclient

import io.github.kouzakiumi.dsh_pocket.core.protocol.RetiredSessionOperation
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.TimeUnit

class NativeChatSessionTest {
    private fun message(seq: Int, text: String) = JSONObject().put("event", JSONObject()
        .put("type", "user/message").put("seq", seq).put("time", 5L)
        .put("data", JSONObject().put("role", "user").put("source", JSONObject().put("kind", "user"))
            .put("content", JSONArray().put(JSONObject().put("type", "text").put("text", text)))))

    @Test(timeout = 30_000) fun typedHistoryPreservesOversizeMessagesAndRetiresActionsInBackground() = runBlocking {
        MockWebServer().use { server ->
            val peer = SessionPeer(server)
            NativeChatSession("s", server.url("/").toString(), "test=fixture") { true }.use { chat ->
                peer.ready()
                val follow = peer.follow("s")
                val text = "界".repeat(66_000)
                peer.item(follow, JSONObject().put("type", "snapshot").put("header", JSONObject().put("id", "s"))
                    .put("cursor", 2).put("hasMore", true).put("records", JSONArray().put(message(2, text))))
                val first = withTimeout(5_000) { chat.state.first { it.phase == NativeChatFrame.Phase.READY } }
                assertEquals(text, (first.items.single() as UserChatItem).text)
                val actions = checkNotNull(first.actions)
                assertEquals("/api/remote.mux", server.takeRequest(5, TimeUnit.SECONDS)?.path)
                val page = async(start = CoroutineStart.UNDISPATCHED) { chat.loadEarlier(actions, 2) }
                val request = withContext(Dispatchers.IO) { checkNotNull(server.takeRequest(5, TimeUnit.SECONDS)) }
                assertEquals("/api/session/page", request.path)
                val id = JSONObject(request.body.readUtf8()).getString("rpcId")
                val value = JSONObject().put("records", JSONArray().put(message(1, "earlier"))).put("hasMore", false)
                server.enqueue(MockResponse().setBody(JSONObject().put("type", "server-response").put("rpcId", id)
                    .put("result", JSONObject().put("ok", true).put("value", value)).toString()))
                assertTrue(page.await())
                assertEquals(listOf("u1", "u2"), chat.state.value.items.map { it.key })
                assertEquals(1, first.items.size)
                assertFalse(chat.state.value.hasMore)
                chat.foreground(false)
                assertNull(chat.state.value.actions)
                assertTrue(runCatching { actions.commands.cancel() }.exceptionOrNull() is RetiredSessionOperation)
                assertEquals(2, server.requestCount)
            }
        }
    }
}

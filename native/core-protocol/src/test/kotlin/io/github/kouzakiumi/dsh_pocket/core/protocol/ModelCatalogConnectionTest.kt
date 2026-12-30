package io.github.kouzakiumi.dsh_pocket.core.protocol

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelCatalogConnectionTest {
    @Test(timeout = 15_000)
    fun deliveryNeverBorrowsAnIdleCatalogConnectionOrRetriesALostCancel(): Unit = runBlocking {
        MockWebServer().use { server ->
            val drops = java.util.concurrent.atomic.AtomicBoolean()
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    if (request.sequenceNumber > 0 || drops.get()) {
                        return MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST)
                    }
                    val id = JSONObject(request.body.clone().readUtf8()).getString("rpcId")
                    val value = if (request.path == "/api/agentBackends/call")
                        """{"ok":true,"result":{"accepted":true,"outcome":"confirmed"}}""" else "{}"
                    return MockResponse().setBody(
                        """{"type":"server-response","rpcId":"$id","result":{"ok":true,"value":$value}}""",
                    )
                }
            }
            val cookie = "dsh-auth-test=delivery"
            val carrier = HttpWsCarrier(server.url("/").toString(), cookie)
            val channel = AgentSocketChannel(carrier)
            val agent = AgentOperations(channel)
            val target = AgentTurnTarget("instance", 3L)
            try {
                carrier.call("settings/describe")
                assertTrue(agent.submit("acp:pi/first", "hello", "m1", instanceId = "instance").accepted)
                agent.cancel("acp:pi/first", target)
                carrier.call("session/prompt")
                carrier.call("session/cancel")
                drops.set(true)
                val failure = runCatching { agent.cancel("acp:pi/first", target) }.exceptionOrNull()
                assertTrue(failure is DshTransportException)
                assertEquals(6, server.requestCount)
                val calls = List(6) { checkNotNull(server.takeRequest(1, TimeUnit.SECONDS)) }
                assertTrue(calls.all { it.sequenceNumber == 0 && it.getHeader("Cookie") == cookie })
                val commands = calls.filter { it.path == "/api/agentBackends/call" }.map {
                    JSONObject(it.body.readUtf8()).getJSONObject("payload").getJSONObject("args").getJSONObject("request")
                }
                assertEquals(listOf("submit", "cancel", "cancel"), commands.map { it.getString("op") })
                assertEquals("m1", commands.first().getJSONObject("input").getString("clientMessageId"))
                for (request in commands.drop(1)) {
                    assertEquals(3, request.getJSONObject("target").getInt("turnToken"))
                    assertEquals("instance", request.getJSONObject("target").getString("instanceId"))
                }
            } finally {
                channel.close()
                carrier.close()
            }
        }
    }

    @Test(timeout = 15_000)
    fun catalogRetryBypassesBothExpiredIdleConnectionsOnTheSameLogin(): Unit = runBlocking {
        MockWebServer().use { server ->
            val bothInFlight = CountDownLatch(2)
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val value = when (request.path) {
                        "/api/settings/describe" -> {
                            // Neither HTTP/1.1 connection can return to the pool before both exist.
                            bothInFlight.countDown()
                            if (!bothInFlight.await(5, TimeUnit.SECONDS)) return MockResponse().setResponseCode(504)
                            """{"namespaces":[]}"""
                        }
                        "/api/models/catalog" -> {
                            // Every pooled connection fails on reuse, even if the retry picks the other one.
                            if (request.sequenceNumber > 0) {
                                return MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST)
                            }
                            """{"groups":[{"id":"local","models":[{"id":"one"}]}]}"""
                        }
                        else -> return MockResponse().setResponseCode(404)
                    }
                    val id = JSONObject(request.body.clone().readUtf8()).getString("rpcId")
                    return MockResponse().setBody(
                        """{"type":"server-response","rpcId":"$id","result":{"ok":true,"value":$value}}""",
                    )
                }
            }
            val cookie = "dsh-auth-test=fixture"
            val carrier = HttpWsCarrier(server.url("/").toString(), cookie)
            try {
                withTimeout(10_000) {
                    val warm = List(2) { async { carrier.call("settings/describe") } }.awaitAll()
                    assertTrue(warm.all { it is DshRpcResult.Ok })
                    assertEquals("one", SessionDirectory.from(carrier).listModels().models.single().id)
                }
                assertEquals(4, server.requestCount)
                val requests = List(4) { checkNotNull(server.takeRequest(1, TimeUnit.SECONDS)) }
                assertEquals(listOf(0, 0, 1, 0), requests.map { it.sequenceNumber })
                assertEquals(List(2) { "/api/settings/describe" } + List(2) { "/api/models/catalog" }, requests.map { it.path })
                val ids = requests.map {
                    assertEquals(cookie, it.getHeader("Cookie"))
                    JSONObject(it.body.readUtf8()).getString("rpcId")
                }
                assertEquals(4, ids.distinct().size)
            } finally {
                carrier.close()
            }
        }
    }
}

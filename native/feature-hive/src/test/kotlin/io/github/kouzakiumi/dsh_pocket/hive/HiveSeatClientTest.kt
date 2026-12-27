package io.github.kouzakiumi.dsh_pocket.hive

import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import kotlin.time.Duration
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class HiveSeatClientTest {
    private class Host(agent: String = "codex", node: String = "phone") : HiveTransport {
        var view = seatHost(agent, node)
        val calls = mutableListOf<Pair<String, JsonObject>>()
        val dshStops = mutableListOf<String>()
        var reply: (String, JsonObject) -> JsonElement? = { _, _ -> buildJsonObject {} }
        fun member(local: Boolean = false) = HiveSeatClient(this, checkNotNull(view.seatTarget("r", "s")), local) { view }

        override val pushes = emptyFlow<AgentPush>()
        override suspend fun link(node: String, onFrame: (JsonElement) -> Unit): AgentFeedLink? = null
        override suspend fun close() = Unit
        override suspend fun stopDsh(sessionId: String) { dshStops.add(sessionId) }
        override suspend fun request(op: String, args: JsonObject, timeout: Duration): JsonElement? {
            calls.add(op to args)
            return reply(op, args)
        }
    }

    private fun caps(model: String = "first", effort: String? = "low") = Json.parseToJsonElement("""
        {"models":{"current":"$model","options":[{"id":"first"},{"id":"next"}]},
         "effort":{"current":${effort?.let { JsonPrimitive(it) } ?: JsonNull},"levels":[{"id":"low"},{"id":"high"}]}}
    """)

    @Test(timeout = 30_000)
    fun modelAndEffortRequireMatchingReadbackAndNeverChangeDefaults(): Unit = runBlocking {
        val host = Host()
        var model = "first"
        var effort: String? = "low"
        host.reply = { op, args ->
            assertEquals(JsonPrimitive("codex/one"), args["key"])
            when (op) {
                "capabilities" -> caps(model, effort)
                "model" -> {
                    model = args.getValue("model").jsonPrimitive.content
                    Json.parseToJsonElement("""{"kind":"switched"}""")
                }
                "effort" -> {
                    effort = args.getValue("effort").jsonPrimitive.contentOrNull
                    buildJsonObject {}
                }
                else -> error(op)
            }
        }
        val member = host.member()
        val first = member.read()
        val next = member.change(first, HiveSeatChoice.Model("next"))
        assertNull(next.issue)
        assertEquals("next", next.catalog?.caps?.model)
        val high = member.change(checkNotNull(next.catalog), HiveSeatChoice.Effort("high"))
        assertNull(high.issue)
        assertEquals("high", high.catalog?.caps?.effort)
        val reset = member.change(checkNotNull(high.catalog), HiveSeatChoice.Effort(null))
        assertNull(reset.issue)
        assertNull(checkNotNull(reset.catalog).caps.effort)
        assertEquals(JsonNull, host.calls.last { it.first == "effort" }.second["effort"])
        assertEquals(listOf("model", "effort", "effort"), host.calls.map { it.first }.filterNot { it == "capabilities" })
        assertTrue(runCatching { member.change(first, HiveSeatChoice.Model("not-offered")) }.isFailure)
        assertTrue(runCatching { host.member().change(first, HiveSeatChoice.Model("next")) }.isFailure)
    }

    @Test(timeout = 30_000)
    fun refusedUnconfirmedAndUnavailableReadbackAreDistinctAndWritesDoNotReplay(): Unit = runBlocking {
        for (scenario in listOf("refused", "ignored", "read-lost", "effort-changed-model")) {
            val host = Host()
            var written = false
            host.reply = { op, _ ->
                when (op) {
                    "capabilities" -> when {
                        written && scenario == "read-lost" -> throw DshTransportException("late")
                        written && scenario == "effort-changed-model" -> caps("next", "high")
                        else -> caps()
                    }
                    "model", "effort" -> {
                        assertFalse(written)
                        written = true
                        buildJsonObject { put("kind", if (scenario == "refused") "refused" else "switched") }
                    }
                    else -> error(op)
                }
            }
            val member = host.member()
            val result = member.change(member.read(), if (scenario == "effort-changed-model") {
                HiveSeatChoice.Effort("high")
            } else HiveSeatChoice.Model("next"))
            assertTrue(written)
            assertEquals(when (scenario) {
                "refused" -> HiveSeatIssue.Refused
                "effort-changed-model" -> HiveSeatIssue.EffortUnconfirmed
                else -> HiveSeatIssue.ModelUnconfirmed
            }, result.issue)
            if (scenario == "read-lost") assertNull(result.catalog)
        }
    }

    @Test(timeout = 30_000)
    fun agyUsesDirectoryIntersectionLegacyEffortsAndRejectsStaleRouteWithoutSending(): Unit = runBlocking {
        val host = Host("acp:agy")
        var channel: String? = null
        host.reply = { op, args ->
            when (op) {
                "capabilities" -> Json.parseToJsonElement("""
                    {"models":{"current":"other","options":[{"id":"model-low"},{"id":"other"}]}}
                """)
                "channels" -> if (channel == null) Json.parseToJsonElement("""{"channels":[],"targets":[]}""") else {
                    Json.parseToJsonElement("""
                        {"targets":[{"backend":"acp:agy","active":"$channel"}],
                         "channels":[{"id":"$channel","name":"Changed","transport":"gateway",
                         "models":["unavailable"],"modelSlots":{"default":"model-low"}}]}
                    """)
                }
                "agy-models" -> Json.parseToJsonElement("""{"models":[{"id":"model","efforts":["low","high"]},{"id":"unavailable"}]}""")
                "list" -> {
                    assertEquals(Json.parseToJsonElement("""{"only":[]}"""), args)
                    Json.parseToJsonElement("""{"live":[{"key":"acp:agy/one","backendId":"acp:agy","viaGateway":false}]}""")
                }
                else -> error(op)
            }
        }
        val member = host.member()
        val initial = member.read()
        assertEquals("other", initial.caps.model)
        assertEquals(listOf("model-low"), initial.choices.map { it.id })
        assertEquals(listOf("unavailable"), initial.unavailable.map { it.id })
        channel = "replacement"
        val result = member.change(initial, HiveSeatChoice.Model("model-low"))
        assertEquals(HiveSeatIssue.Refused, result.issue)
        val latest = checkNotNull(result.catalog)
        assertTrue(latest.restart)
        assertEquals("Changed", latest.channelName)
        assertTrue(latest.choices.isEmpty())
        assertEquals(listOf("model-low", "unavailable"), latest.unavailable.map { it.id })
        assertFalse(host.calls.any { it.first == "model" })
    }

    @Test(timeout = 30_000)
    fun modelAlreadyAppliedDuringRefreshIsConfirmedWithoutSendingAnotherWrite(): Unit = runBlocking {
        val host = Host()
        host.reply = { _, _ -> caps() }
        val member = host.member()
        val before = member.read()
        host.reply = { _, _ -> caps("next") }
        val result = member.change(before, HiveSeatChoice.Model("next"))
        assertNull(result.issue)
        assertEquals("next", result.catalog?.caps?.model)
        assertEquals(listOf("capabilities", "capabilities"), host.calls.map { it.first })
    }

    @Test(timeout = 30_000)
    fun sessionReplacementDuringPreflightStopsDispatchEvenWhenRoomAndAgentAreUnchanged(): Unit = runBlocking {
        val host = Host()
        val member = host.member()
        host.reply = { _, _ -> caps() }
        val first = member.read()
        host.reply = { _, _ ->
            host.view = host.view.copy(sessions = listOf(host.view.sessions.single().copy(key = "codex/two")))
            caps()
        }
        val failed = runCatching { member.change(first, HiveSeatChoice.Model("next")) }
        assertTrue(failed.exceptionOrNull() is DshClosedException)
        assertTrue(runCatching { member.setMode("read-only") }.isFailure)
        assertTrue(host.calls.all { it.first == "capabilities" })
    }

    @Test(timeout = 30_000)
    fun roomModeUsesRealSeatEvenWhenDormantOrRemoteButSessionControlsDoNot(): Unit = runBlocking {
        val host = Host(node = "desk")
        val member = host.member()
        assertTrue(runCatching { member.read() }.isFailure)
        assertTrue(runCatching { member.stop() }.isFailure)
        assertTrue(runCatching { member.setMode("full-access") }.isFailure)
        member.setMode("full-access", riskAccepted = true)
        assertEquals("room-seat-mode", host.calls.single().first)
        assertEquals(Json.parseToJsonElement("""{"room":"r","seat":"s","mode":"full-access"}"""), host.calls.single().second)
        val dsh = Host("dsh")
        dsh.view = dsh.view.copy(sessions = emptyList())
        assertTrue(runCatching { dsh.member().setMode("danger-full-access", true) }.isFailure)
        assertTrue(runCatching { dsh.member(local = true).setMode("danger-full-access") }.isFailure)
        dsh.member(local = true).setMode("danger-full-access", true)
        assertEquals("room-seat-mode", dsh.calls.single().first)
    }

    @Test(timeout = 30_000)
    fun stopPinsOnlyTheMatchingTurnAndNeverCancelsANeighbourOrAnotherRoom(): Unit = runBlocking {
        val host = Host()
        var token = 3
        host.reply = { op, _ ->
            when (op) {
                "list" -> Json.parseToJsonElement("""
                    {"live":[{"key":"codex/other","backendId":"codex","instanceId":"other","activeTurn":{"turnToken":9}},
                             {"key":"codex/one","backendId":"codex","instanceId":"one","activeTurn":{"turnToken":$token}}]}
                """)
                "cancel" -> Json.parseToJsonElement("""{"outcome":"confirmed"}""")
                else -> error(op)
            }
        }
        val stop = host.member().prepareStop()
        assertEquals(listOf("list"), host.calls.map { it.first })
        token = 4
        stop.send()
        assertEquals(listOf("list", "cancel"), host.calls.map { it.first })
        assertEquals(Json.parseToJsonElement("""{"key":"codex/one","target":{"instanceId":"one","turnToken":3}}"""),
            host.calls.last().second)
        host.reply = { _, _ -> Json.parseToJsonElement("""{"live":[{"key":"codex/one","backendId":"codex"}]}""") }
        assertTrue(runCatching { host.member().stop() }.isFailure)
        assertEquals(1, host.calls.count { it.first == "cancel" })
    }

    @Test(timeout = 30_000)
    fun builtInDshUsesOnlyItsOwnSessionCancelEndpoint(): Unit = runBlocking {
        val calls = mutableListOf<Pair<String, JsonObject>>()
        val carrier = object : DshCarrier {
            override val kind = "test"
            override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
                calls.add(endpoint to args)
                return DshRpcResult.Ok(null)
            }
            override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("unexpected attach")
        }
        val transport = AgentSocketHiveTransport(carrier)
        val host = seatHost("dsh")
        try {
            HiveSeatClient(transport, checkNotNull(host.seatTarget("r", "s")), false) { host }.stop()
            assertEquals("session/cancel", calls.single().first)
            assertEquals(Json.parseToJsonElement("""{"request":{"sessionId":"one"}}"""), calls.single().second)
        } finally {
            transport.close()
        }
    }
}

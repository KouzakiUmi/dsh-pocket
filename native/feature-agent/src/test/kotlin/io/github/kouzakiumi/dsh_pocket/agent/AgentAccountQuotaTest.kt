package io.github.kouzakiumi.dsh_pocket.agent

import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentAccountQuota
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentChannel
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentOperations
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentSessionCapabilities
import java.time.Instant
import kotlin.time.Duration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentAccountQuotaTest {
    private fun json(raw: String) = Json.parseToJsonElement(raw)
    private val chat = AgentChat("codex", key = "codex/thread", instanceId = "process",
        connection = AgentConnection.Connected,
        capabilities = AgentSessionCapabilities.fromJson(json("""{"accountQuota":true}""")))

    @Test fun onlyLiveSupportedAttachmentsWithTheMatchingKeyAndCapabilityOfferAnOnDemandRead() {
        for (backend in listOf("codex", "claude", "acp:agy")) {
            val live = chat.copy(backendId = backend, key = "$backend/thread")
            assertTrue(live.hasUsageInfo)
            assertFalse(live.copy(sessionId = "other").hasUsageInfo)
            assertFalse(live.copy(key = "$backend/").hasUsageInfo)
            assertFalse(live.copy(capabilities = AgentSessionCapabilities()).hasUsageInfo)
        }
        assertFalse(chat.copy(instanceId = null).hasUsageInfo)
        assertFalse(chat.copy(backendId = "claude").hasUsageInfo)
        assertFalse(chat.copy(backendId = "acp:custom", key = "acp:custom/thread").hasUsageInfo)
        assertFalse(chat.copy(backendId = "claude@other", key = "claude@other/thread").hasUsageInfo)
        assertFalse(chat.copy(connection = AgentConnection.Ended).hasUsageInfo)
        assertFalse(chat.copy(capabilities = AgentSessionCapabilities(account = true)).hasUsageInfo)
    }

    @Test fun subscriptionLabelsAndReadingsAreScopedToTheSelectedCli() {
        val input = json("""{"kind":"ok","buckets":[
            {"label":"Claude Sonnet","windows":[{"name":"seven_day","utilization":0.2}]},
            {"label":"Gemini","windows":[{"name":"five_hour","utilization":0}]},
            {"label":"Claude / GPT","windows":[{"name":"seven_day","remainingAmount":4}]},
            {"label":"PRIVATE","windows":[{"name":"seven_day","utilization":1}]},
            {"label":"#8","windows":[{"name":"five_hour","utilization":0.8}]},
            {"label":"Claude","windows":[{"name":"unknown","utilization":1}],"balance":"100","unlimited":true}]}""")
        val claude = AgentAccountQuota.fromJson(input, "claude")
        assertEquals(listOf("Claude Sonnet", "#2", "#4", "#8"), claude.buckets.map { it.label })
        val agy = AgentAccountQuota.fromJson(input, "acp:agy")
        assertEquals(listOf("#1", "Gemini", "Claude / GPT", "#4", "#8"), agy.buckets.map { it.label })
        assertTrue((claude.buckets + agy.buckets).all { it.balance == null && !it.unlimited })
        assertEquals(AgentAccountQuota.Status.Unsupported, AgentAccountQuota.fromJson(input, "acp:custom").status)
        assertFalse(AgentAccountQuota.fromJson(input, "codex").buckets.any { it.windows.any { w -> w.remainingAmount != null } })
    }

    @Test fun antigravityCountsStaySeparateFromUtilizationAndUnknownValues() {
        val input = json("""{"kind":"ok","buckets":[{"label":"Gemini","windows":[
            {"name":"five_hour","utilization":0.25},{"name":"seven_day","remainingAmount":0,"resetsAt":1800000000000}]}]}""")
        val windows = AgentAccountQuota.fromJson(input, "acp:agy").buckets.single().windows
        assertEquals(AgentAccountQuota.Window("five_hour", 0.25, null), windows.first())
        assertEquals(AgentAccountQuota.Window("seven_day", null, Instant.ofEpochMilli(1800000000000L), 0L), windows.last())
        for (bad in listOf("null", "-1", "true", "\"5\"", "2.5", "9007199254740992", "0,\"utilization\":0.1")) {
            val invalid = json("""{"kind":"ok","buckets":[{"windows":[
                {"name":"five_hour","remainingAmount":$bad},{"name":"seven_day"}]}]}""")
            assertEquals(AgentAccountQuota.Status.Unavailable, AgentAccountQuota.fromJson(invalid, "acp:agy").status)
        }
    }

    @Test fun agyQuotaCanFinishItsReadOnlyProbesAndLateResultsNeverReopenThePanel() = runBlocking {
        val live = chat.copy(backendId = "acp:agy", key = "acp:agy/thread")
        val state = MutableStateFlow(AgentUiState(chat = live))
        val pending = CompletableDeferred<JsonElement>()
        val actions = AgentActivityController(AgentOperations(object : AgentChannel {
            override suspend fun request(op: String, args: JsonObject, timeout: Duration): JsonElement {
                assertEquals("account-quota", op)
                assertEquals(json("""{"key":"acp:agy/thread","instanceId":"process"}"""), args)
                assertTrue(timeout.inWholeSeconds >= 20)
                return pending.await()
            }
        }), this, state) {}
        fun shown() = checkNotNull(state.value.chat)
        actions.open(live, AgentPanel.Usage)
        val first = async(start = CoroutineStart.UNDISPATCHED) { actions.quota(shown()) }
        actions.open(shown(), null)
        pending.complete(json("""{"kind":"ok","buckets":[{"label":"Gemini","windows":[{"name":"five_hour","remainingAmount":7}]}]}"""))
        assertNull(first.await())
        assertNull(shown().activity.panel)
        actions.open(shown(), AgentPanel.Usage)
        assertEquals(7L, actions.quota(shown())?.value?.buckets?.single()?.windows?.single()?.remainingAmount)
    }

    @Test fun preservesZeroAndIgnoresMalformedReadingsAndPrivateLabels() {
        val result = AgentAccountQuota.fromJson(json("""{"kind":"ok","buckets":[
            {"label":"PRIVATE","balance":"PRIVATE","windows":[{"name":"five_hour","utilization":0,"resetsAt":1800000000000},
            {"name":"seven_day","utilization":1.25}]},
            {"label":"codex_spark","balance":"4.5","windows":[{"utilization":"0.4"}]}]}"""))
        assertEquals(AgentAccountQuota.Status.Reported, result.status)
        assertEquals(AgentAccountQuota.Window("five_hour", 0.0, Instant.ofEpochMilli(1800000000000L)),
            result.buckets.first().windows.single())
        assertEquals("4.5", result.buckets.last().balance)
        assertTrue(result.buckets.last().windows.isEmpty())
        assertFalse(result.toString().contains("PRIVATE"))
        assertEquals(AgentAccountQuota.Status.Unavailable, AgentAccountQuota.fromJson(
            json("""{"kind":"ok","buckets":[{"windows":[{"utilization":-1}]}]}""")).status)
        assertTrue(AgentAccountQuota.fromJson(json("""{"kind":"denied","buckets":[{"balance":"4"}]}""")).buckets.isEmpty())
    }

    @Test fun lateReadsCannotCrossAttachmentOrPanelReplacement() = runBlocking {
        val state = MutableStateFlow(AgentUiState(chat = chat))
        val reply = CompletableDeferred<JsonElement>()
        val calls = mutableListOf<Pair<String, JsonObject>>()
        val actions = AgentActivityController(AgentOperations(object : AgentChannel {
            override suspend fun request(op: String, args: JsonObject, timeout: Duration): JsonElement {
                calls += op to args
                return reply.await()
            }
        }), this, state) {}
        assertNull(actions.quota(chat))
        assertTrue(calls.isEmpty())
        actions.open(chat, AgentPanel.Usage)
        val shown = checkNotNull(state.value.chat)
        val pending = async(start = CoroutineStart.UNDISPATCHED) { actions.quota(shown) }
        assertEquals("account-quota", calls.single().first)
        assertEquals(json("""{"key":"codex/thread","instanceId":"process"}"""), calls.single().second)
        state.value = state.value.copy(chat = shown.copy(instanceId = "replacement"))
        reply.complete(json("""{"kind":"ok","buckets":[{"balance":"10"}]}"""))
        assertNull(pending.await())
        state.value = state.value.copy(chat = shown)
        actions.open(shown, null)
        assertNull(actions.quota(shown))
        assertEquals(1, calls.size)
    }

    @Test fun quickReopensReuseOnlyThisAccountAndManualRefreshBypassesTheSnapshot() = runBlocking {
        val state = MutableStateFlow(AgentUiState(chat = chat))
        var reads = 0
        val actions = AgentActivityController(AgentOperations(object : AgentChannel {
            override suspend fun request(op: String, args: JsonObject, timeout: Duration): JsonElement {
                reads++
                return json("""{"kind":"ok","buckets":[{"balance":"$reads"}]}""")
            }
        }), this, state) {}
        fun shown() = checkNotNull(state.value.chat)
        actions.open(shown(), AgentPanel.Usage)
        val first = actions.quota(shown())
        actions.open(shown(), null)
        actions.open(shown(), AgentPanel.Usage)
        assertEquals(first, actions.quota(shown()))
        assertEquals(1, reads)
        assertEquals("2", actions.quota(shown(), refresh = true)?.value?.buckets?.single()?.balance)
        actions.invalidateQuota()
        assertNull(shown().activity.panel)
        actions.open(shown(), AgentPanel.Usage)
        assertEquals("3", actions.quota(shown())?.value?.buckets?.single()?.balance)
        val timeline = AgentTimeline()
        timeline.apply(listOf(Json.parseToJsonElement("""{"type":"account.changed"}""") as JsonObject))
        val next = shown().copy(timeline = timeline.snapshot()).reconcileActivity(shown())
        assertNull(next.activity.panel)
        state.value = state.value.copy(chat = next)
        actions.open(shown(), AgentPanel.Usage)
        assertEquals("4", actions.quota(shown())?.value?.buckets?.single()?.balance)
    }
}

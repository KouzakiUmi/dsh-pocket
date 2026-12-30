package io.github.kouzakiumi.dsh_pocket.agent

import io.github.kouzakiumi.dsh_pocket.core.platform.storage.PrefsStore
import io.github.kouzakiumi.dsh_pocket.chat.AgentQuotaScope
import io.github.kouzakiumi.dsh_pocket.chat.AgentQuotaSnapshotStore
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
import kotlinx.coroutines.withTimeout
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
        val started = CompletableDeferred<Unit>()
        val calls = mutableListOf<Pair<String, JsonObject>>()
        val actions = AgentActivityController(AgentOperations(object : AgentChannel {
            override suspend fun request(op: String, args: JsonObject, timeout: Duration): JsonElement {
                calls += op to args
                started.complete(Unit)
                return reply.await()
            }
        }), this, state) {}
        assertNull(actions.quota(chat))
        assertTrue(calls.isEmpty())
        actions.open(chat, AgentPanel.Usage)
        val shown = checkNotNull(state.value.chat)
        val pending = async(start = CoroutineStart.UNDISPATCHED) { actions.quota(shown) }
        withTimeout(5_000) { started.await() }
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

    @Test fun concurrentQuotaReadsShareOneFlightAndForegroundFalseKeepsSnapshot() = runBlocking {
        val state = MutableStateFlow(AgentUiState(chat = chat))
        val gate = CompletableDeferred<JsonElement>()
        var reads = 0
        val actions = AgentActivityController(AgentOperations(object : AgentChannel {
            override suspend fun request(op: String, args: JsonObject, timeout: Duration): JsonElement {
                reads++
                return gate.await()
            }
        }), this, state) {}
        fun shown() = checkNotNull(state.value.chat)
        actions.open(shown(), AgentPanel.Usage)
        val first = async(start = CoroutineStart.UNDISPATCHED) { actions.quota(shown()) }
        val second = async(start = CoroutineStart.UNDISPATCHED) { actions.quota(shown()) }
        gate.complete(json("""{"kind":"ok","buckets":[{"balance":"9"}]}"""))
        assertEquals("9", first.await()?.value?.buckets?.single()?.balance)
        assertEquals("9", second.await()?.value?.buckets?.single()?.balance)
        assertEquals(1, reads)
        actions.foreground(false)
        actions.foreground(true)
        assertEquals("9", actions.peekQuota(shown())?.value?.buckets?.single()?.balance)
        actions.open(shown(), AgentPanel.Usage)
        assertEquals("9", actions.quota(shown())?.value?.buckets?.single()?.balance)
        assertEquals(1, reads)
    }

    @Test fun diskQuotaSnapshotServesWarmOpenWithZeroRpc() = runBlocking {
        AgentQuotaSnapshotStore.clearMemory()
        val prefs = object : PrefsStore {
            val values = mutableMapOf<String, String>()
            override fun string(key: String) = values[key]
            override fun putString(key: String, value: String): Boolean {
                values[key] = value
                return true
            }
            override fun remove(key: String) = values.remove(key) != null
            override fun contains(key: String) = key in values
            override fun keys() = values.keys
            override fun value(key: String) = error("unexpected read")
            override fun snapshot() = error("unexpected snapshot")
            override fun boolean(key: String) = error("unexpected read")
            override fun long(key: String) = error("unexpected read")
            override fun double(key: String) = error("unexpected read")
            override fun stringList(key: String) = error("unexpected read")
            override fun putBoolean(key: String, value: Boolean) = error("unexpected write")
            override fun putLong(key: String, value: Long) = error("unexpected write")
            override fun putDouble(key: String, value: Double) = error("unexpected write")
            override fun putStringList(key: String, value: List<String>) = error("unexpected write")
            override fun clear() = error("unexpected clear")
            override fun changes(keys: Set<String>?) = error("unexpected listener")
        }
        val now = Instant.now()
        val store = AgentQuotaSnapshotStore(prefs, "local.local")
        val live = chat.copy(instanceId = "3aee4768-d3f7-486e-a15a-000000000001",
            quotaScope = "a32e169c-a4bb-4133-a9b7-7564ecf94509")
        val identity = checkNotNull(AgentQuotaScope.from(live.backendId, live.instanceId, live.quotaScope))
        val saved = AgentAccountQuota(
            AgentAccountQuota.Status.Reported,
            listOf(AgentAccountQuota.Bucket("codex", emptyList(), "5.5", false)),
        )
        store.save(identity, saved, now)
        AgentQuotaSnapshotStore.clearMemory()
        var reads = 0
        val state = MutableStateFlow(AgentUiState(chat = live))
        val actions = AgentActivityController(AgentOperations(object : AgentChannel {
            override suspend fun request(op: String, args: JsonObject, timeout: Duration): JsonElement {
                assertEquals(json("\"${live.quotaScope}\""), args["quotaScope"])
                reads++
                return json("""{"kind":"ok","buckets":[{"balance":"6.0"}]}""")
            }
        }), this, state) {}.also { it.quotaSnapshots = store }
        fun shown() = checkNotNull(state.value.chat)
        actions.open(shown(), AgentPanel.Usage)
        assertEquals("5.5", actions.quota(shown())?.value?.buckets?.single()?.balance)
        assertEquals(0, reads)
        assertEquals("5.5", actions.peekQuota(shown())?.value?.buckets?.single()?.balance)
        assertEquals("6.0", actions.quota(shown(), refresh = true)?.value?.buckets?.single()?.balance)
        assertEquals(1, reads)

        // Stale disk snapshot is still readable via loadCachedQuota with 0 RPC.
        val staleAt = now.minusSeconds(600)
        val stale = AgentAccountQuota(
            AgentAccountQuota.Status.Reported,
            listOf(AgentAccountQuota.Bucket("codex", emptyList(), "4.2", false)),
        )
        store.save(identity, stale, staleAt)
        AgentQuotaSnapshotStore.clearMemory()
        var reply = """{"kind":"ok","buckets":[{"balance":"7.0"}]}"""
        val freshActions = AgentActivityController(AgentOperations(object : AgentChannel {
            override suspend fun request(op: String, args: JsonObject, timeout: Duration): JsonElement {
                reads++
                return json(reply)
            }
        }), this, state) {}.also { it.quotaSnapshots = store }
        val loadedStale = freshActions.loadCachedQuota(shown())
        assertEquals("4.2", loadedStale?.value?.buckets?.single()?.balance)
        assertFalse(checkNotNull(loadedStale).isFresh(now))
        assertEquals(1, reads)
        assertEquals("7.0", freshActions.quota(shown())?.value?.buckets?.single()?.balance)
        assertEquals(2, reads)

        // Replaying a trimmed log must not decide which account owns the snapshot.
        val active = shown()
        for (other in listOf(active.copy(instanceId = "3aee4768-d3f7-486e-a15a-000000000002"),
            active.copy(quotaScope = "b32e169c-a4bb-4133-a9b7-7564ecf94509"),
            active.copy(quotaScope = null))) {
            state.value = state.value.copy(chat = other)
            assertNull(freshActions.loadCachedQuota(shown()))
        }
        state.value = state.value.copy(chat = active)
        reply = """{"kind":"unavailable"}"""
        assertEquals(AgentAccountQuota.Status.Unavailable, freshActions.quota(shown(), refresh = true)?.value?.status)
        assertEquals("7.0", freshActions.peekQuota(shown())?.value?.buckets?.single()?.balance)
        for (status in listOf("denied", "signed-out", "api", "unsupported", "auth")) {
            store.save(identity, saved, now)
            reply = """{"kind":"$status"}"""
            assertEquals(AgentAccountQuota.fromJson(json(reply)), freshActions.quota(shown(), refresh = true)?.value)
            assertNull(freshActions.peekQuota(shown()))
            AgentQuotaSnapshotStore.clearMemory()
            assertNull(freshActions.loadCachedQuota(shown()))
        }
    }

    @Test fun contextInventoryLaneHistoryAndFinishedTaskOutputReuseCacheAndInvalidateProperly() = runBlocking {
        val live = chat.copy(
            capabilities = AgentSessionCapabilities.fromJson(
                json("""{"accountQuota":true,"context":true,"tasks":true,"subagentHistory":true,"mcpToggle":true}"""),
            ),
            timeline = AgentTimelineSnapshot(
                tasks = listOf(
                    AgentTask(id = "done", description = "Build", status = "completed"),
                    AgentTask(id = "run", description = "Serve", status = "running"),
                ),
            ),
        )
        val state = MutableStateFlow(AgentUiState(chat = live))
        val calls = mutableMapOf<String, Int>()
        val actions = AgentActivityController(AgentOperations(object : AgentChannel {
            override suspend fun request(op: String, args: JsonObject, timeout: Duration): JsonElement {
                val count = (calls[op] ?: 0) + 1
                calls[op] = count
                return when (op) {
                    "context" -> json("""{"used":$count,"max":100}""")
                    "inventory" -> json("""{"mcpServers":[{"name":"srv","status":"connected"}],"skills":[{"name":"skill-$count"}]}""")
                    "task-output" -> json("""{"text":"out-$count"}""")
                    "mcp-toggle" -> json("""{"ok":true}""")
                    else -> json("""{"ok":true}""")
                }
            }
        }), this, state) {}
        fun shown() = checkNotNull(state.value.chat)

        // Context cache & refresh
        actions.open(shown(), AgentPanel.Usage)
        assertEquals(1L, actions.context(shown())?.used)
        assertEquals(1L, actions.peekContext(shown())?.used)
        assertEquals(1L, actions.context(shown())?.used)
        assertEquals(1, calls["context"])
        assertEquals(2L, actions.context(shown(), refresh = true)?.used)
        assertEquals(2, calls["context"])
        state.value = state.value.copy(chat = shown().copy(capabilities = shown().capabilities.copy(model = "different")))
        assertNull(actions.peekContext(shown()))
        assertEquals(3L, actions.context(shown())?.used)

        // Inventory cache, refresh & invalidation on MCP toggle
        val inv1 = checkNotNull(actions.inventory(shown()))
        assertEquals(inv1, actions.peekInventory(shown()))
        assertEquals(inv1, actions.inventory(shown()))
        assertEquals(1, calls["inventory"])
        assertTrue(actions.server(shown(), inv1, inv1.servers.single(), reconnect = false))
        assertNull(actions.peekInventory(shown()))
        assertEquals(listOf("skill-2"), actions.inventory(shown())?.skills?.map { it.name })
        assertEquals(2, calls["inventory"])

        // Finished task output cached; live task output not cached
        val doneTask = shown().timeline.tasks.first { !it.live }
        val runTask = shown().timeline.tasks.first { it.live }
        actions.open(shown(), AgentPanel.Output(doneTask.ref))
        assertEquals("out-1", actions.output(shown(), doneTask))
        assertEquals("out-1", actions.peekTaskOutput(doneTask))
        assertEquals("out-1", actions.output(shown(), doneTask))
        assertEquals(1, calls["task-output"])
        assertEquals("out-2", actions.output(shown(), doneTask, refresh = true))
        assertEquals(2, calls["task-output"])
        actions.open(shown(), AgentPanel.Output(runTask.ref))
        assertNull(actions.peekTaskOutput(runTask))
        assertEquals("out-3", actions.output(shown(), runTask))
        assertEquals("out-4", actions.output(shown(), runTask))
        assertEquals(4, calls["task-output"])

        // Lane history cache
        val lane = AgentLane(callId = "c1", agentId = "a1", description = "helper")
        assertNull(actions.peekLaneHistory(lane))
        val savedLane = AgentLaneHistory()
        actions.saveLaneHistory(lane, savedLane)
        assertTrue(actions.peekLaneHistory(lane) === savedLane)
    }
}

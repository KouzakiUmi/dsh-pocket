package io.github.kouzakiumi.dsh_pocket.nativeclient

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class NativeChatProgressTest {
    @Test fun actionCardDecisionsRefreshTheProjectionEvenWhenWrappedAsPluginEvents() {
        val fold = NativeProgressFold(SessionProjections(0, JSONObject()))
        fold.append(event(1, "plugin", """{"type":"other"}"""))
        assertEquals(-1, fold.value.actionCardSeq)
        fold.append(event(2, "action-cards/decision"))
        assertEquals(2, fold.value.actionCardSeq)
        fold.append(event(3, "plugin:action-cards/decision"))
        assertEquals(3, fold.value.actionCardSeq)
        fold.append(event(5, "plugin", """{"type":"plugin:action-cards/decision"}"""))
        fold.append(event(4, "action-cards/decision"))
        assertEquals(5, fold.value.actionCardSeq)
    }

    @Test fun sessionModeFoldIgnoresOlderAndEmptyPermissionEventsAndKeepsTheAgentPreset() {
        val progress = NativeProgressFold(SessionProjections(12, JSONObject(
            """{"permissions":{"currentValue":"read-only"},"agentPreset":"minimal","plan":{"active":true}}""")))
        progress.append(event(11, "permission/preset", """{"preset":"auto"}"""))
        progress.append(event(12, "plan/mode", """{"active":false}"""))
        assertEquals("read-only", progress.value.permissionPreset)
        assertTrue(progress.value.planActive)
        progress.append(event(13, "permission/preset", """{"preset":"workspace-write"}"""))
        progress.append(event(14, "permission/preset", """{"preset":""}"""))
        progress.append(event(15, "plan/mode", """{"active":false}"""))
        assertEquals("workspace-write", progress.value.permissionPreset)
        assertEquals("minimal", progress.value.agentPreset)
        assertFalse(progress.value.planActive)
    }

    @Test fun usageAcceptsANewerSeedOnlyForKeysThatHaveNotAdvancedAndRetiresLaterCuts() {
        val usage = UsageTracker()
        fun block(seq: Int, values: String) = SessionProjections(seq, JSONObject(values))
        val first = checkNotNull(usage.state.value.seed)
        usage.baseline(block(5, """{"contextPressure":{"pressureTokens":100,"contextWindow":200}}"""))
        assertEquals(.5, usage.state.value.usage.fraction!!, 0.0)
        usage.change(9, listOf("tokenUsage" to JSONObject("""{"outputTokens":24,"cacheReadTokens":8}""")))
        usage.change(7, listOf("contextPressure" to JSONObject("""{"projectedTokens":150,"contextWindow":200}""")))
        assertEquals(.75, usage.state.value.usage.fraction!!, 0.0)
        usage.seed(first, block(8, """{"tokenUsage":{"outputTokens":9},"contextPressure":{"projectedTokens":300,
            "contextWindow":200},"contextBreakdown":{"systemTokens":20,"toolsTokens":15,"messageTokens":265}}"""))
        val loaded = usage.state.value.usage
        assertEquals(24L, loaded.output)
        assertEquals(1.0, loaded.fraction!!, 0.0)
        assertEquals(20L, loaded.systemTokens)
        assertEquals(265L, loaded.messageTokens)
        usage.baseline(null)
        assertEquals(loaded, usage.state.value.usage)
        val cold = checkNotNull(usage.state.value.seed)
        usage.baseline(block(1, "{}"))
        usage.seed(cold, block(30, """{"tokenUsage":{"outputTokens":42}}"""))
        assertEquals(SessionUsage(), usage.state.value.usage)
        usage.change(2, listOf("sessionStats" to JSONObject("""{"turns":10}""")))
        assertEquals(10L, usage.state.value.usage.turns)
        usage.retire()
        usage.change(20, listOf("sessionStats" to JSONObject("""{"turns":25}""")))
        assertNull(usage.state.value.usage.turns)
    }

    @Test fun failedUsageReadOffersAnExplicitFreshTicket() {
        val tracker = UsageTracker()
        tracker.failed(0)
        assertTrue(tracker.state.value.failed)
        tracker.retry()
        assertEquals(1L, tracker.state.value.seed)
        tracker.seed(0, SessionProjections(3, JSONObject("""{"sessionStats":{"turns":8}}""")))
        assertNull(tracker.state.value.usage.turns)
    }

    @Test(timeout = 20_000) fun timelineUsesTheSharedControlCutWithAnIndependentSequenceAndAnExplicitClear() = runBlocking {
        MockWebServer().use { server ->
            val peer = SessionPeer(server)
            NativeChatSession("s", server.url("/").toString(), "fixture=true") { true }.use { chat ->
                peer.ready()
                val follow = peer.follow("s")
                val control = peer.next()
                assertEquals("session/control", control.getString("endpoint"))
                val id = control.getString("streamId")
                peer.item(follow, JSONObject("""{"type":"snapshot","header":{"id":"s"},"cursor":4,
                    "projections":{"asOfSeq":4,"values":{"timeline":{"activeTreeId":"initial"}}}}"""))
                val ready = withTimeout(5000) { chat.state.first { it.actions != null } }
                val actions = checkNotNull(ready.actions)
                assertEquals("\"initial\"", ready.progress.timeline?.value?.get("activeTreeId").toString())
                assertNull(actions.timeline.value)
                fun set(session: String, seq: Int, tree: String) = JSONObject("""{"type":"projection",
                    "sessionId":"$session","seq":$seq,"key":"timeline","value":{"activeTreeId":"$tree"}}""")
                peer.item(id, set("s", 80, "too-early"))
                peer.item(id, JSONObject("""{"type":"baseline","value":{"projections":{"s":{"asOfSeq":6,
                    "values":{"timeline":{"activeTreeId":"baseline"}}}}}}"""))
                withTimeout(5000) { actions.timeline.first { it?.asOfSeq == 6 } }
                peer.item(id, set("other", 90, "wrong"))
                peer.item(id, JSONObject("""{"type":"projection","sessionId":"s","seq":25,"key":"plan","value":{}}"""))
                peer.item(id, JSONObject("""{"type":"projection","sessionId":"s","seq":7,
                    "changes":[{"key":"timeline","val":{"activeTreeId":"next"}},
                    {"key":"tokenUsage","val":{"outputTokens":111}},
                    {"key":"contextPressure","val":{"pressureTokens":50,"contextWindow":200}}]}"""))
                val next = withTimeout(5000) { actions.timeline.first { it?.asOfSeq == 7 } }
                val usage = withTimeout(5000) { actions.usage.first { it.usage.output == 111L } }
                assertEquals(.25, usage.usage.fraction!!, 0.0)
                assertEquals("\"next\"", next?.value?.get("activeTreeId").toString())
                peer.item(id, JSONObject("""{"type":"projection","sessionId":"s","seq":8,"key":"timeline","value":null}"""))
                peer.item(id, set("s", 8, "duplicate"))
                peer.item(id, set("s", 7, "late"))
                peer.item(follow, JSONObject("""{"type":"event","event":{"seq":5,"type":"turn/start","data":{"turn":1}}}"""))
                withTimeout(5000) { chat.state.first { it.running } }
                assertEquals(8, actions.timeline.value?.asOfSeq)
                assertNull(actions.timeline.value?.value)
                // Follow has the newer seed (4). A fresh but older control cut must yield to it.
                peer.item(id, JSONObject("""{"type":"baseline","value":{"projections":{"s":{"asOfSeq":2,
                    "values":{"timeline":{"activeTreeId":"old"}}}}}}"""))
                withTimeout(5000) { actions.timeline.first { it == null } }
                peer.item(id, set("s", 9, "new"))
                withTimeout(5000) { actions.timeline.first { it?.asOfSeq == 9 } }
                // A non-resident session retires that value and asks for a new cold read.
                peer.item(id, JSONObject("""{"type":"baseline","value":{"projections":{}}}"""))
                val cold = withTimeout(5000) { actions.timeline.first { it?.needsSeed == true } }
                assertNull(cold?.value)
                assertEquals(1, peer.receivedFrames.count { it.optString("endpoint") == "session/control" })
                assertEquals(1, peer.receivedFrames.count { it.optString("endpoint") == "session/follow" })
                chat.foreground(false)
                assertNull(actions.timeline.value)
                assertEquals(SessionUsage(), actions.usage.value.usage)
                assertNull(chat.state.value.progress.timeline)
            }
        }
    }

    private fun event(seq: Int, type: String, data: String = "{}") =
        SessionLogEvent.fromJson(JSONObject().put("seq", seq).put("type", type).put("time", 1000L * seq)
            .put("data", JSONObject(data)))

    private val goal = """{"goal":{"id":"g","revision":2,"objective":"Fix login","phase":"active",
        "maxGoalRounds":5},"roundsStarted":1}"""

    private fun seed(log: ChatTranscript, values: String, vararg events: SessionLogEvent) {
        val projections = SessionProjections(4, JSONObject(values))
        log.apply(SessionSnapshotEvent("s", SessionHeader.fromJson(JSONObject().put("id", "s")), 4,
            events.toList(), false, projections, null))
    }

    @Test fun liveClockUsesTheFastestRecentLogEdgeAndRateNeverReplaysHistory() {
        var now = 8100L
        val pulse = NativeRunPulse { now }
        fun frame() = pulse.project(NativeChatProgress())
        fun chunk(index: Int, value: StreamChunk) =
            pulse.chunk(AssistantChunkEvent("a", 1, index, 6000, value))
        pulse.logEvent(event(4, "turn/start"))
        pulse.logEvent(event(6, "step/start"))
        pulse.logEvent(event(3, "tool/result"))
        pulse.logEvent(event(4000, "step/end"))
        assertEquals(2100L, frame().clockSkewMs)
        chunk(0, TextDeltaChunk(0, " a "))
        chunk(1, ReasoningDeltaChunk(0, "中"))
        chunk(1, ReasoningDeltaChunk(0, "duplicate"))
        chunk(2, ToolCallDeltaChunk(0, "call", argumentsDelta = "b"))
        val old = checkNotNull(frame().rate)
        assertEquals(2.4, old.tokensPerSecond(now, false), .001)
        assertEquals(0.0, old.tokensPerSecond(now, true), .001)
        assertEquals(1.2, old.tokensPerSecond(now + 1000, false), .001)
        assertEquals(0.0, old.tokensPerSecond(now + 1201, false), .001)
        pulse.reset(true)
        chunk(2, TextDeltaChunk(0, "resync"))
        assertNull(frame().rate)
        now += 200
        chunk(3, TextDeltaChunk(0, "again"))
        assertEquals(3.0, checkNotNull(frame().rate).tokensPerSecond(now, false), .001)
        assertEquals(2.4, old.tokensPerSecond(now, false), .001)
        pulse.logEvent(event(7, "turn/start"))
        assertNull(frame().rate)
    }

    @Test fun rateCalibratesPerAttemptAndTheNextBurstKeepsOnlyTheSessionScale() {
        var now = 12_000L
        val pulse = NativeRunPulse { now }
        fun rate() = checkNotNull(pulse.project(NativeChatProgress()).rate).tokensPerSecond(now, false)
        pulse.chunk(AssistantChunkEvent("one", 1, 0, 1, TextDeltaChunk(0, "中".repeat(100))))
        assertEquals(120.0, rate(), .001)
        pulse.chunk(AssistantChunkEvent("one", 1, 1, 2, UsageChunk(TokenUsage(0, 600))))
        assertEquals(210.0, rate(), .001)
        pulse.end("one")
        now += 1250
        pulse.chunk(AssistantChunkEvent("two", 1, 0, 3, TextDeltaChunk(0, "中")))
        pulse.chunk(AssistantChunkEvent("two", 1, 1, 4, UsageChunk(TokenUsage(0, 300))))
        assertEquals(2.1, rate(), .001)
    }

    @Test fun retryFlavorAccumulatesOnlyTheCurrentStepAndDoesNotNeedTheRawFailure() {
        val log = ChatTranscript()
        seed(log, "{}", event(3, "step/start"), event(4, "llm/retry",
            """{"retry":1,"failure":{"message":"Rate Limit hit","diagnostics":"private"}}"""))
        assertTrue(log.progress.rateLimited)
        assertEquals("Rate Limit hit", log.events.last().traceInput()?.retryFailure)
        log.apply(event(5, "llm/retry"))
        assertEquals(2, log.progress.retry)
        assertTrue(log.progress.rateLimited)
        log.apply(event(6, "step/start"))
        assertNull(log.progress.retry)
        assertFalse(log.progress.rateLimited)
        log.apply(event(7, "llm/retry", """{"failure":{"message":"限流"}}"""))
        assertTrue(log.progress.rateLimited)
        log.apply(event(8, "turn/end"))
        assertFalse(log.progress.rateLimited)
    }

    @Test fun compactionCanSpanASnapshotOrRunOutsideATurnAndMustNotSurviveTurnEnd() {
        val log = ChatTranscript()
        seed(log, "{}", event(4, "compaction/start"))
        assertEquals(4000L, log.progress.compactingSince)
        assertFalse(log.running)
        log.apply(event(5, "compaction/end"))
        assertNull(log.progress.compactingSince)
        log.apply(event(6, "turn/start"))
        log.apply(event(7, "compaction/start"))
        assertEquals(7000L, log.progress.compactingSince)
        log.apply(event(8, "turn/end"))
        assertNull(log.progress.compactingSince)
        log.apply(event(9, "compaction/start"))
        seed(log, "{}")
        assertNull(log.progress.compactingSince)
    }

    @Test fun pluginMessageIdsComeFromTheLogAndNeverFromRowKeys() {
        val log = ChatTranscript()
        seed(log, "{}", event(1, "user/message",
            """{"role":"user","id":"prompt-id","source":{"kind":"user"},"content":[{"type":"text","text":"hello"}]}"""),
            event(2, "assistant/message",
            """{"turn":1,"step":1,"message":{"role":"assistant","source":{"kind":"model"},"id":"reply-id","content":[{"type":"text","text":"answer"}]}}"""))
        assertEquals("prompt-id", log.items.filterIsInstance<UserChatItem>().single().messageId)
        assertEquals("reply-id", log.items.filterIsInstance<AssistantChatItem>().single().messageId)
    }

    @Test fun foldHonoursEachSeedAndKeepsFinishedTodosUntilTheNextTurn() {
        val log = ChatTranscript()
        seed(log, """{"goal":$goal,"plan":{"pending":true}}""",
            event(1, "goal/change", """{"operation":"clear"}"""),
            event(2, "plan/mode", """{"active":true}"""),
            event(3, "todo/write", """{"todos":[{"content":"done","status":"completed"}]}"""))
        val start = log.progress
        assertEquals(2L, start.goal?.revision)
        assertTrue(start.planPending)
        assertFalse(start.planActive)
        assertEquals("done", start.todos.single().content)
        log.apply(event(5, "plan/mode", """{"active":true}"""))
        log.apply(event(6, "turn/end"))
        assertTrue(log.progress.planActive)
        assertFalse(log.progress.planPending)
        assertEquals(start.todos, log.progress.todos)
        log.apply(event(7, "turn/start"))
        assertTrue(log.progress.todos.isEmpty())
        assertEquals(7000L, log.progress.turnStartedAt)
        log.apply(event(8, "step/start"))
        log.apply(event(9, "llm/retry", """{"retry":2}"""))
        assertEquals(8000L, log.progress.stepStartedAt)
        assertEquals(2, log.progress.retry)
        log.apply(event(10, "turn/end"))
        assertNull(log.progress.turnStartedAt)
        assertNull(log.progress.stepStartedAt)
        assertNull(log.progress.retry)
        // Null seeds are authoritative even with older events still visible.
        seed(log, """{"goal":null,"todos":null}""",
            event(1, "goal/change", goal), event(2, "todo/write", """{"todos":[{"content":"hidden"}]}"""))
        assertNull(log.progress.goal)
        assertTrue(log.progress.todos.isEmpty())
        assertEquals("done", start.todos.single().content)
    }

    @Test fun scrollbackAndCorrectionsRebuildOnlyFromTheOrderedLogAndRoundsNeverCrossGoals() {
        val log = ChatTranscript()
        fun round(id: String, n: Int) = """{"source":{"kind":"goal","goalId":"$id","round":$n}}"""
        seed(log, "{}", event(4, "user/message", round("g", 3)))
        assertNull(log.progress.goal)
        log.prependHistory(HistoryPage(listOf(event(1, "goal/change", goal)), false))
        val saved = log.progress
        assertEquals(3L, saved.goal?.rounds)
        log.apply(event(5, "user/message", round("g", 2)))
        log.apply(event(6, "user/message", round("other", 4)))
        log.apply(event(7, "goal/change", """{"goal":{"phase":"blocked"}}"""))
        assertSame(saved, log.progress)
        log.apply(event(8, "todo/write", """{"todos":[{"content":"first"}]}"""))
        assertEquals("first", log.progress.todos.single().content)
        log.apply(event(8, "todo/write", """{"todos":[{"content":"corrected"}]}"""))
        assertEquals("corrected", log.progress.todos.single().content)
        log.apply(event(9, "goal/change", """{"operation":"clear"}"""))
        assertNull(log.progress.goal)
        assertEquals("Fix login", saved.goal?.objective)
    }

    @Test(timeout = 20_000) fun theExistingFollowAndHostEventsDriveOnlyTheLiveMainChat() = runBlocking {
        MockWebServer().use { server ->
            val peer = SessionPeer(server)
            NativeChatSession("s", server.url("/").toString(), "fixture=true") { true }.use { chat ->
                peer.ready()
                val follow = peer.follow("s")
                val host = peer.receivedFrames.first().getString("streamId")
                peer.item(follow, JSONObject("""{"type":"snapshot","header":{"id":"s"},"cursor":4,
                    "projections":{"asOfSeq":4,"values":{"goal":$goal}}}"""))
                val ready = withTimeout(5000) { chat.state.first { it.phase == NativeChatFrame.Phase.READY } }
                assertEquals("Fix login", ready.progress.goal?.objective)
                assertEquals(0L, ready.directoryRevision)
                fun edge(id: String) = JSONObject("""{"type":"emit","event":"goal/activation-changed",
                    "args":[{"sessionId":"$id","goal":{"id":"g","revision":2,"activation":"disarmed"}}]}""")
                peer.item(host, edge("another"))
                peer.item(follow, JSONObject("""{"type":"event","event":{"seq":5,"type":"todo/write",
                    "time":5,"data":{"todos":[{"content":"work","status":"in_progress"}]}}}"""))
                val working = withTimeout(5000) { chat.state.first { it.progress.todos.isNotEmpty() } }
                assertNull(working.goalActivation)
                peer.item(host, edge("s"))
                val paused = withTimeout(5000) { chat.state.first { it.goalActivation != null } }
                assertEquals("disarmed", paused.goalActivation?.activation)
                assertEquals(ready.cordisRevision, paused.cordisRevision)
                for ((i, name) in listOf("dynamic-package", "dynamic-retract", "request-run", "request-run-resolved").withIndex()) {
                    peer.item(host, JSONObject("""{"type":"emit","event":"cordis/$name","args":[]}"""))
                    val updated = withTimeout(5000) { chat.state.first { it.cordisRevision == ready.cordisRevision + i + 1 } }
                    assertSame(paused.actions, updated.actions)
                    assertEquals(ready.directoryRevision, updated.directoryRevision)
                }
                for ((i, name) in listOf("added", "status", "removed").withIndex()) {
                    peer.item(host, JSONObject("""{"type":"emit","event":"api-session/$name","args":["child",true]}"""))
                    val updated = withTimeout(5000) { chat.state.first { it.directoryRevision == ready.directoryRevision + i + 1 } }
                    assertEquals(ready.cordisRevision + 4L, updated.cordisRevision)
                }
                assertEquals(2L, paused.goalActivation?.revision)
                assertEquals(1, peer.receivedFrames.count { it.optString("endpoint") == "session/follow" })
                peer.item(follow, JSONObject("""{"type":"event","event":{"seq":6,"type":"turn/start",
                    "time":6,"data":{"turn":1}}}"""))
                val running = withTimeout(5000) { chat.state.first { it.running } }
                assertNull(running.goalActivation)
                assertTrue(running.progress.todos.isEmpty())
                chat.foreground(false)
                assertNull(chat.state.value.progress.goal)
            }
        }
    }
}

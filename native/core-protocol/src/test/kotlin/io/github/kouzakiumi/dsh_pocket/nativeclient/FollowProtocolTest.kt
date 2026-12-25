package io.github.kouzakiumi.dsh_pocket.nativeclient

import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/// Conformance tests for the Kotlin session/follow protocol and transcript
/// projection, replaying the same captured fixtures as the Dart client tests.
class FollowProtocolTest {
    private fun fixtureFile(name: String): File {
        System.getenv("DSH_NATIVE_FIXTURES")?.let { dir ->
            val candidate = File(dir, name)
            if (candidate.isFile) return candidate
        }
        var dir: File? = File("").absoluteFile
        while (dir != null) {
            val candidate = File(dir, "packages/dsh_client/test/fixtures/$name")
            if (candidate.isFile) return candidate
            dir = dir.parentFile
        }
        throw IllegalStateException("fixture not found: $name")
    }

    private fun frameObjects(name: String): List<JSONObject> =
        fixtureFile(name).readLines().filter { it.isNotBlank() }.map { JSONObject(it) }

    private fun follow(name: String, sessionId: String = "s"): List<DshEvent> =
        frameObjects(name).map { parseFollowFrame(sessionId, it) }

    private fun toolRows(t: ChatTranscript): List<ToolChatItem> =
        t.items.filterIsInstance<ToolChatItem>()

    private fun toolValues(t: ChatTranscript): List<List<Any?>> = toolRows(t).map {
        listOf(it.callId, it.name, it.arguments, it.resultText, it.status)
    }

    @Test
    fun followReplyOkFramesAndTranscript() {
        val frames = follow("follow_reply_ok.jsonl")
        val snapshot = frames.first() as SessionSnapshotEvent
        assertEquals(4, snapshot.cursor)
        assertEquals(4, snapshot.header.version)
        assertEquals("standard", snapshot.header.agentPreset)
        assertEquals(listOf(0, 1, 2, 3, 4), snapshot.events.map { it.seq })
        assertTrue(snapshot.events[0] is PermissionPresetChangedEvent)
        assertTrue(snapshot.events[1] is SandboxModeChangedEvent)
        assertEquals("ask", (snapshot.events[2] as ApprovalPolicyChangedEvent).policy)
        assertEquals("user", (snapshot.events[3] as TitleChangedEvent).sourceKind)
        assertEquals("high", (snapshot.events[4] as ModelSelectedEvent).selection!!.reasoningEffort)
        assertEquals(0, snapshot.assistantRevision ?: -1)
        assertNull(snapshot.activeAttempt)
        assertEquals("workspace-write", snapshot.projections.permissionPreset)
        assertEquals("Probe session", snapshot.projections.title)

        val log = frames.filterIsInstance<SessionLogEvent>()
        assertEquals((5..18).toList(), log.map { it.seq })
        val users = log.filterIsInstance<UserMessageEvent>()
        assertEquals(3, users.size)
        assertTrue(users[0].isHumanPrompt)
        assertEquals("Reply with exactly the word OK and nothing else.", users[0].message.text)
        assertTrue(users[0].requestId!!.startsWith("req-"))
        assertEquals("runtime-context", users[1].message.source.kind)
        assertEquals("skill-catalog", users[2].message.source.kind)

        val assistant = log.filterIsInstance<AssistantMessageEvent>().single()
        assertEquals("OK", assistant.message.text)
        assertEquals("deepseek-flash", assistant.message.source.model)
        assertEquals(2, assistant.usage!!.outputTokens)
        assertTrue(!assistant.interrupted)
        val replayed = assistant.chunks.mapNotNull { it.chunk as? TextDeltaChunk }.joinToString("") { it.text }
        assertEquals("OK", replayed)

        assertTrue(log.filterIsInstance<TurnEndedEvent>().single().reason.isCompleted)
        val header = log.first { it.type == "request/header" }
        assertTrue(header is UnknownEvent)
        assertTrue((header as UnknownEvent).isKnownType)

        val stream = frames.filterIsInstance<AssistantStreamEvent>()
        val start = stream.first() as AssistantStreamStarted
        assertEquals(14, start.startedAfterSeq)
        assertEquals(1, start.revision)
        assertEquals(stream.indices.map { it + 1 }, stream.map { it.revision })
        val chunks = stream.filterIsInstance<AssistantChunkEvent>()
        assertEquals(chunks.indices.toList(), chunks.map { it.index })
        assertEquals("OK", chunks.mapNotNull { it.chunk as? TextDeltaChunk }.single().text)
        assertEquals("stop", chunks.mapNotNull { it.chunk as? FinishChunk }.single().reason)
        assertTrue(chunks.mapNotNull { it.chunk as? UsageChunk }.single().usage.inputTokens > 0)
        val end = stream.last() as AssistantStreamEnded
        assertTrue(end.committed)
        assertEquals("assistant/message", end.committedEventType)
        assertEquals(16, end.committedSeq)

        val transcript = ChatTranscript()
        frames.forEach { transcript.apply(it) }
        assertEquals(2, transcript.items.size)
        val user = transcript.items[0] as UserChatItem
        assertEquals("Reply with exactly the word OK and nothing else.", user.text)
        assertTrue(user.requestId!!.startsWith("req-"))
        val reply = transcript.items[1] as AssistantChatItem
        assertEquals("OK", reply.text)
        assertTrue(!reply.streaming)
        assertEquals(2, reply.usage!!.outputTokens)
        assertTrue(!transcript.running)
        assertEquals("Probe session", transcript.title)
        assertEquals(18, transcript.cursor)

        val verbose = ChatTranscript(showSyntheticUserMessages = true)
        frames.forEach { verbose.apply(it) }
        assertEquals(3, verbose.items.filterIsInstance<UserChatItem>().size)
    }

    @Test
    fun liveDraftStreamsThenDurableMessageReplacesIt() {
        val transcript = ChatTranscript()
        val events = follow("follow_reply_ok.jsonl")
        val durableIndex = events.indexOfFirst { it is AssistantMessageEvent }
        events.take(durableIndex).forEach { transcript.apply(it) }
        assertTrue(transcript.running)
        val draft = transcript.items.last() as AssistantChatItem
        assertTrue(draft.id.startsWith("d"))
        assertEquals("OK", draft.text)
        assertEquals("m1.1", draft.key)
        events.drop(durableIndex).forEach { transcript.apply(it) }
        val replies = transcript.items.filterIsInstance<AssistantChatItem>()
        assertEquals(1, replies.size)
        assertEquals("a16", replies.single().id)
        assertEquals("m1.1", replies.single().key)
    }

    @Test
    fun onlyLatestDraftForStepOwnsSharedRowKey() {
        val t = ChatTranscript()
        for (id in listOf("first", "second")) {
            t.apply(AssistantStreamStarted(id, 1, turn = 1, step = 1, startedAfterSeq = 0))
            t.apply(AssistantChunkEvent(id, 1, 0, 0L, TextDeltaChunk(0, id)))
        }
        assertEquals(listOf("dfirst", "m1.1"), t.items.map { it.key })
        val durable = follow("follow_reply_ok.jsonl").filterIsInstance<AssistantMessageEvent>().single()
        t.apply(durable)
        t.apply(AssistantStreamStarted("later", 2, turn = 1, step = 1, startedAfterSeq = 16))
        t.apply(AssistantChunkEvent("later", 2, 0, 0L, TextDeltaChunk(0, "later")))
        assertEquals(listOf("m1.1", "dlater"), t.items.map { it.key })
    }

    @Test
    fun followWithoutAssistantStreamCarriesNoStreamFrames() {
        val plain = follow("follow_reply_ok_no_assistant_stream.jsonl")
        assertTrue(plain.filterIsInstance<AssistantStreamEvent>().isEmpty())
        assertNull((plain.first() as SessionSnapshotEvent).assistantRevision)
        assertEquals(1, plain.filterIsInstance<AssistantMessageEvent>().size)
    }

    @Test
    fun blankSessionSnapshotThenTitleAndModelEvents() {
        val frames = follow("follow_blank_session.jsonl")
        val snapshot = frames.first() as SessionSnapshotEvent
        assertEquals(2, snapshot.cursor)
        assertEquals(listOf(0, 1, 2), snapshot.events.map { it.seq })
        val transcript = ChatTranscript()
        frames.forEach { transcript.apply(it) }
        assertEquals("Probe session", transcript.title)
        assertEquals(0, transcript.oldestSeq)
        assertEquals(4, transcript.newestSeq)
        val selection = frames.filterIsInstance<ModelSelectedEvent>().single().selection!!
        assertEquals("high", selection.reasoningEffort)
        assertTrue(transcript.items.isEmpty())
    }

    @Test
    fun approvalWithResync() {
        val frameJson = frameObjects("follow_approval_with_resync.jsonl")
        val events = frameJson.map { parseFollowFrame("s", it) }
        val snapshots = events.filterIsInstance<SessionSnapshotEvent>()
        assertEquals(2, snapshots.size)
        val resync = snapshots[1]
        assertEquals(17, resync.cursor)
        assertEquals(76, resync.assistantRevision ?: -1)
        val attempt = resync.activeAttempt!!
        assertEquals(75, attempt.nextIndex)
        assertEquals(12, attempt.startedAfterSeq)
        assertTrue(attempt.chunks.first().chunk is BlockStartChunk)
        assertEquals(74, attempt.chunks.mapNotNull { it.chunk as? ReasoningDeltaChunk }.size)
        val afterResync = events.dropWhile { it !== resync }.drop(1).first() as AssistantChunkEvent
        assertEquals(attempt.nextIndex, afterResync.index)
        assertEquals(resync.assistantRevision!! + 1, afterResync.revision)
        assertEquals(
            listOf("fallback", "provider"),
            resync.events.filterIsInstance<TitleChangedEvent>().map { it.sourceKind },
        )

        val call = events.filterIsInstance<ToolCallEvent>().single()
        assertEquals("bash", call.name)
        assertEquals("danger-full-access", call.decodedArguments!!.optString("sandbox_permissions"))
        val asked = events.filterIsInstance<ApprovalAskedEvent>().single()
        assertEquals(call.callId, asked.callId)
        assertEquals("bash", asked.toolName)
        assertEquals(ApprovalOutcome.ALLOWED_ONCE, events.filterIsInstance<ApprovalDecidedEvent>().single().outcome)
        val result = events.filterIsInstance<ToolResultEvent>().single()
        assertEquals(call.callId, result.callId)
        assertTrue(!result.isError)
        assertEquals("hi\n", result.message.text)
        val assistant = events.filterIsInstance<AssistantMessageEvent>().first()
        assertEquals(call.callId, assistant.message.toolCalls.single().id)
        assertTrue(assistant.message.reasoning.isNotEmpty())
        val toolDeltas = events.filterIsInstance<AssistantChunkEvent>()
            .mapNotNull { it.chunk as? ToolCallDeltaChunk }
            .joinToString("") { it.argumentsDelta }
        assertTrue(toolDeltas.contains("\"sandbox_permissions\": \"danger-full-access\""))

        val transcript = ChatTranscript()
        val resyncIndex = events.indexOfLast { it is SessionSnapshotEvent }
        events.take(resyncIndex).forEach { transcript.apply(it) }
        assertEquals("This is a test of", transcript.title)
        val resyncParsed = parseFollowFrame("s", frameJson[resyncIndex], isResync = true) as SessionSnapshotEvent
        transcript.apply(resyncParsed)
        assertEquals("Testing approval UI with bash echo", transcript.title)
        val draft = transcript.items.last() as AssistantChatItem
        assertTrue(draft.streaming)
        assertTrue(draft.reasoning.startsWith("The user"))

        val callIndex = events.indexOfFirst { it is ToolCallEvent }
        events.drop(resyncIndex + 1).take(callIndex - resyncIndex).forEach { transcript.apply(it) }
        val request = ApprovalRequest(
            eventId = "evt-1",
            sessionId = "s",
            toolName = "bash",
            callId = call.callId,
            reason = "escalate sandbox to danger-full-access: protocol capture test",
        )
        transcript.apply(ApprovalRequestedEvent(request))
        var tool = toolRows(transcript).single()
        assertEquals(ToolStatus.AWAITING_APPROVAL, tool.status)
        assertSame(request, tool.pendingApproval)
        assertEquals(listOf("evt-1"), transcript.pendingApprovals.keys.toList())

        transcript.apply(HostRequestCancelledEvent("evt-1"))
        events.drop(callIndex + 1).forEach { transcript.apply(it) }
        tool = toolRows(transcript).single()
        assertEquals(ToolStatus.SUCCEEDED, tool.status)
        assertEquals(ApprovalOutcome.ALLOWED_ONCE, tool.approvalOutcome)
        assertEquals("hi\n", tool.resultText)
        assertNull(tool.pendingApproval)
        assertEquals(
            listOf(UserChatItem::class, AssistantChatItem::class, ToolChatItem::class, AssistantChatItem::class),
            transcript.items.map { it::class },
        )
        assertEquals("hi", (transcript.items.last() as AssistantChatItem).text)
        assertTrue(!transcript.running)
    }

    @Test
    fun cancelledTurnShowsInterruptedPrefixAndStopNotice() {
        val events = follow("follow_cancel.jsonl")
        val assistant = events.filterIsInstance<AssistantMessageEvent>().single()
        assertTrue(assistant.interrupted)
        assertNull(assistant.usage)
        assertTrue(assistant.message.text.startsWith("one two three"))
        assertTrue(events.filterIsInstance<TurnEndedEvent>().single().reason.isAborted)
        assertEquals("user", events.filterIsInstance<TurnEndedEvent>().single().reason.cancelCause)
        assertTrue(events.filterIsInstance<AssistantStreamEnded>().single().committed)

        val transcript = ChatTranscript()
        events.forEach { transcript.apply(it) }
        val reply = transcript.items.filterIsInstance<AssistantChatItem>().single()
        assertTrue(reply.interrupted)
        assertTrue(reply.text.startsWith("one two three"))
        val notice = transcript.items.last() as NoticeChatItem
        assertEquals("aborted", notice.kind)
        assertEquals("Count from 1 to 80 in words", transcript.title)
    }

    @Test
    fun toolCallIdentityKeepsSuccessiveNativeCallsWithReusedProviderId() {
        val frameJson = frameObjects("follow_tool_call_identity.jsonl")
        val sessionId = "tool-call-identity-fixture"
        val frames = frameJson.map { parseFollowFrame(sessionId, it) }
        val snapshot = frames.last() as SessionSnapshotEvent
        val calls = snapshot.events.filterIsInstance<ToolCallEvent>()
        val results = snapshot.events.filterIsInstance<ToolResultEvent>()
        assertEquals(listOf(10, 15), calls.map { it.seq })
        assertEquals(listOf(10, 15), results.map { it.callSeq })
        val expected: List<List<Any?>> = listOf(
            listOf("toolcall0", "fixture_probe", "{\"label\":\"A\"}", "result-A", ToolStatus.SUCCEEDED),
            listOf("toolcall0", "fixture_probe", "{\"label\":\"B\"}", "result-B", ToolStatus.SUCCEEDED),
        )

        val t = ChatTranscript()
        val starts = ArrayList<Int>()
        val dispatchKeys = ArrayList<String>()
        val resultKeys = ArrayList<String>()
        var first: ToolChatItem? = null
        for (frame in frames.dropLast(1)) {
            t.apply(frame)
            if (frame is AssistantMessageEvent && frame.message.toolCalls.isNotEmpty()) {
                starts.add(toolRows(t).size)
            }
            if (frame is ToolCallEvent) dispatchKeys.add(toolRows(t).last().key)
            if (frame is ToolResultEvent) {
                resultKeys.add(toolRows(t).last().key)
                if (frame.seq == results.first().seq) first = toolRows(t).single()
            }
        }
        assertEquals(expected, toolValues(t))
        assertSame(first, toolRows(t).first())
        assertEquals(listOf(1, 2), starts)
        assertEquals(dispatchKeys, resultKeys)
        assertEquals(2, toolRows(t).map { it.key }.toSet().size)

        val cold = ChatTranscript().also { it.apply(snapshot) }
        assertEquals(toolRows(t).map { it.key }, toolRows(cold).map { it.key })
        assertEquals(snapshot.cursor, t.cursor)
        assertEquals(snapshot.events.map { it.seq }, t.events.map { it.seq })

        val secondResync = parseFollowFrame(sessionId, frameJson.last(), isResync = true)
        val resync = ChatTranscript().also {
            it.apply(parseFollowFrame(sessionId, frameJson.first()))
            it.apply(secondResync)
        }
        assertEquals(expected, toolValues(cold))
        assertEquals(expected, toolValues(resync))
        assertEquals(2, toolRows(cold).map { it.key }.toSet().size)
        assertEquals(toolRows(resync).map { it.key }, toolRows(cold).map { it.key })
        assertEquals(snapshot.cursor, resync.cursor)

        val records = frameJson.last().getJSONArray("records")
        for (legacy in listOf(false, true)) {
            val lt = ChatTranscript()
            for (i in 0 until records.length()) {
                val record = records.getJSONObject(i)
                val wire = JSONObject(record.getJSONObject("event").toString())
                val seq = if (wire.has("seq")) wire.optInt("seq", -1) else -1
                if (seq > results.first().seq) break
                if (legacy) {
                    wire.remove("sourceEventSeqs")
                    wire.remove("surfaceOp")
                }
                lt.apply(SessionLogEvent.fromJson(wire))
            }
            assertEquals(listOf(expected.first()), toolValues(lt))
        }
        val standalone = ToolChatItem(callId = "legacy", name = "read", arguments = "{}", status = ToolStatus.RUNNING)
        assertEquals("tlegacy", standalone.key)
    }

    @Test
    fun inboxSeededSteeringFirstAndLiveSplices() {
        fun message(id: String, text: String, rpcId: String): JSONObject = JSONObject()
            .put("id", id)
            .put("role", "user")
            .put("content", JSONArray().put(JSONObject().put("type", "text").put("text", text)))
            .put("source", JSONObject().put("kind", "user").put("rpcId", rpcId))

        fun splice(seq: Int, target: String, start: Int, removed: Int, inserted: List<JSONObject>): InboxSplicedEvent {
            val insertedJson = JSONArray()
            inserted.forEach { insertedJson.put(it) }
            val wire = JSONObject()
                .put("seq", seq)
                .put("time", 1792700000000L + seq)
                .put("type", "agent/inbox/spliced")
                .put(
                    "data",
                    JSONObject()
                        .put("target", target)
                        .put("start", start)
                        .put("removedCount", removed)
                        .put("inserted", insertedJson),
                )
            return SessionLogEvent.fromJson(wire) as InboxSplicedEvent
        }

        val base = follow("follow_reply_ok.jsonl").first() as SessionSnapshotEvent
        val seededInbox = JSONObject()
            .put("next-turn", JSONArray().put(message("q1", "之后再做", "r1")))
            .put("next-step", JSONArray().put(message("s1", "用 pnpm", "r2")))
        val seeded = SessionSnapshotEvent(
            sessionId = base.sessionId,
            header = base.header,
            cursor = 10,
            events = emptyList(),
            hasMore = false,
            projections = SessionProjections(10, JSONObject().put("inbox", seededInbox)),
            assistantRevision = base.assistantRevision,
        )
        val t = ChatTranscript().also { it.apply(seeded) }
        assertEquals(
            listOf(
                listOf("s1", true, "r2", "用 pnpm"),
                listOf("q1", false, "r1", "之后再做"),
            ),
            t.inbox.map { listOf(it.id, it.steering, it.requestId, it.text) },
        )

        val emptyInbox = SessionProjections(
            10,
            JSONObject().put(
                "inbox",
                JSONObject().put("next-turn", JSONArray()).put("next-step", JSONArray()),
            ),
        )
        val live = ChatTranscript().also {
            it.apply(
                SessionSnapshotEvent(
                    sessionId = seeded.sessionId,
                    header = seeded.header,
                    cursor = seeded.cursor,
                    events = emptyList(),
                    hasMore = seeded.hasMore,
                    projections = emptyInbox,
                    assistantRevision = seeded.assistantRevision,
                ),
            )
        }
        val queue = splice(11, "next-turn", 0, 0, listOf(message("q1", "a", "r1")))
        live.apply(queue)
        live.apply(splice(12, "next-turn", 1, 0, listOf(message("q2", "b", "r2"))))
        assertEquals(listOf("q1", "q2"), live.inbox.map { it.id })

        // updateQueue steer: removed from next-turn, appended to next-step.
        live.apply(splice(13, "next-turn", 0, 1, emptyList()))
        live.apply(splice(14, "next-step", 0, 0, listOf(message("q1", "a", "r1"))))
        assertEquals(
            listOf(listOf("q1", true), listOf("q2", false)),
            live.inbox.map { listOf(it.id, it.steering) },
        )

        // A replay of an already-applied splice changes nothing.
        live.apply(queue)
        assertEquals(listOf("q1", "q2"), live.inbox.map { it.id })

        // The turn claims the steering message.
        live.apply(splice(15, "next-step", 0, 1, emptyList()))
        assertEquals(listOf("q2"), live.inbox.map { it.id })
    }

    @Test
    fun subagentSettledNoticeAndUnknownHostFrames() {
        val record = JSONObject(
            """
            {
              "seq": 1,
              "time": 1,
              "type": "user/message",
              "data": {
                "id": "notice",
                "role": "user",
                "source": {"kind": "subagent-settled", "form": "notice", "summary": "Worker finished.", "senderSessionId": "child"},
                "content": [
                  {"type": "text", "text": "Worker finished."},
                  {"type": "text", "text": "Its closing message:"},
                  {"type": "text", "text": "The migration is complete."}
                ]
              }
            }
            """.trimIndent(),
        )
        val snapshot = SessionSnapshotEvent.fromJson(
            "s",
            JSONObject()
                .put("type", "snapshot")
                .put("header", JSONObject().put("id", "s").put("createdAt", 0))
                .put("cursor", 1)
                .put("records", JSONArray().put(JSONObject().put("type", "event").put("event", record)))
                .put("hasMore", false),
        )
        for (event in listOf(SessionLogEvent.fromJson(record), snapshot)) {
            val transcript = ChatTranscript().also { it.apply(event) }
            val receipt = transcript.items.single() as NoticeChatItem
            assertEquals("subagent-settled", receipt.kind)
            assertEquals("Worker finished.", receipt.text)
            assertEquals("child", receipt.senderSessionId)
            assertEquals("Its closing message:\n\nThe migration is complete.", receipt.details)
        }

        assertTrue(parseFollowFrame("s", "not json") is UnknownFrameEvent)
        val emptyEvent = SessionLogEvent.fromJson(JSONObject())
        assertTrue(emptyEvent is UnknownEvent)
        assertEquals(-1, emptyEvent.seq)
        val unknown = parseFollowFrame("s", JSONObject().put("type", "future-frame"))
        assertTrue(unknown is UnknownFrameEvent)

        val approval = parseHostEvent(
            JSONObject(
                """
                {"type":"waterfall","event":"approval/request","eventId":"e1","agentId":"a1",
                 "request":{"toolName":"bash","callId":"c1","reason":"why","displayReason":{"en":"Allow?","zh":"允许？"}}}
                """.trimIndent(),
            ),
        ) as ApprovalRequestedEvent
        assertEquals("bash", approval.request.toolName)
        assertEquals("a1", approval.request.sessionId)
        assertEquals("允许？", approval.request.describe("zh"))
        assertEquals("Allow?", approval.request.describe())
        val cancelled = parseHostEvent(JSONObject().put("type", "cancel").put("eventId", "e1"))
        assertTrue(cancelled is HostRequestCancelledEvent)
        val status = parseHostEvent(
            JSONObject().put("type", "emit").put("event", "api-session/status")
                .put("args", JSONArray().put("s1").put(true)),
        ) as SessionStatusEvent
        assertEquals("s1", status.sessionId)
        assertTrue(status.running)
        assertNotNull(parseHostEvent("garbage"))
    }
}
